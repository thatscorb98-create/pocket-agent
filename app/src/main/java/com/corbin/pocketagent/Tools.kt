package com.corbin.pocketagent

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** What the browser reports back to the agent after a page loads. */
data class PageInfo(
    val url: String,
    val title: String,
    val text: String,
    val error: String?
)

/**
 * Connects the agent loop (in MainActivity) to BrowserActivity.
 * The agent calls open(); MainActivity launches the browser; BrowserActivity calls deliver().
 */
object BrowserBridge {
    @Volatile
    var launch: ((String) -> Unit)? = null

    private var waiter: CompletableDeferred<PageInfo>? = null
    private val main = Handler(Looper.getMainLooper())

    suspend fun open(url: String): PageInfo {
        val launcher = launch
            ?: return PageInfo(url, "", "", "The in-app browser is not ready. Go back to the chat and try again.")
        val deferred = CompletableDeferred<PageInfo>()
        waiter = deferred
        main.post { launcher(url) }
        val result = withTimeoutOrNull(25_000) { deferred.await() }
        if (waiter === deferred) waiter = null
        return result ?: PageInfo(url, "", "", "Timed out after 25 seconds waiting for the page to load.")
    }

    fun deliver(info: PageInfo) {
        val d = waiter
        waiter = null
        if (d != null && !d.isCompleted) d.complete(info)
    }
}

/** Opens the Android share sheet with a file. Implemented in MainActivity. */
object ShareBridge {
    @Volatile
    var launch: ((File) -> String)? = null

    private val main = Handler(Looper.getMainLooper())

    suspend fun share(file: File): String {
        val l = launch ?: return "Sharing is not ready. Go back to the chat and try again."
        val deferred = CompletableDeferred<String>()
        main.post { deferred.complete(l(file)) }
        return withTimeoutOrNull(5_000) { deferred.await() } ?: "Sharing timed out."
    }
}

/** Posts an Android notification ("Fixer" channel). Implemented in MainActivity (asks permission first). */
object NotifyBridge {
    @Volatile
    var post: (suspend (String, String) -> String)? = null

    suspend fun notify(title: String, text: String): String {
        val p = post ?: return "Notifications are not ready. Go back to the chat and try again."
        return p(title, text)
    }
}

/** One file Corbin picked and handed to the model. */
data class Attachment(
    val name: String,
    val mime: String,
    val text: String? = null,
    val base64: String? = null
)

/** A pending ask() question: the UI shows a card, Corbin answers, the tool gets the answer. */
class AskRegistry {
    private val pending = LinkedHashMap<Long, CompletableDeferred<String>>()
    private var nextId = 1L

    @Synchronized
    fun create(): Long {
        val id = nextId++
        pending[id] = CompletableDeferred()
        return id
    }

    suspend fun await(id: Long): String? {
        val d = synchronized(this) { pending[id] } ?: return null
        return try {
            d.await()
        } catch (e: CancellationException) {
            throw e
        } finally {
            synchronized(this) { pending.remove(id) }
        }
    }

    fun answer(id: Long, text: String): Boolean {
        val d = synchronized(this) { pending.remove(id) } ?: return false
        return d.complete(text)
    }

    fun cancelAll() {
        val all = synchronized(this) { pending.values.toList().also { pending.clear() } }
        for (d in all) {
            if (!d.isCompleted) d.completeExceptionally(CancellationException("ask cancelled"))
        }
    }
}

object AskBridge {
    @Volatile
    var show: ((Long, String) -> Unit)? = null
    val registry = AskRegistry()

    suspend fun ask(question: String): String? {
        val id = registry.create()
        val h = show
        if (h == null) {
            registry.answer(id, "")
            return null
        }
        h(id, question)
        return registry.await(id)
    }
}

/** Lets a tool open the same file picker that the Attach button uses. */
object AttachBridge {
    @Volatile
    var pick: (suspend () -> Attachment?)? = null

    suspend fun pickFile(): Attachment? = pick?.invoke()
}

data class ToolResult(val text: String, val ok: Boolean, val attachments: List<Attachment> = emptyList())

/** Runs the agent's tools against memory, the app's files, the browser, notifications and Corbin. */
class ToolRunner(
    private val memory: MemoryService,
    private val files: FileStore,
    private val browser: suspend (String) -> PageInfo = { BrowserBridge.open(it) },
    private val asker: suspend (String) -> String? = { AskBridge.ask(it) },
    private val notifier: suspend (String, String) -> String = { t, b -> NotifyBridge.notify(t, b) },
    private val sharer: suspend (File) -> String = { f -> ShareBridge.share(f) },
    private val picker: suspend () -> Attachment? = { AttachBridge.pickFile() }
) {
    suspend fun run(call: ToolCall): ToolResult {
        val a = call.args
        return try {
            when (call.name) {
                "open_url" -> openUrl(a.optString("url", ""))
                "remember" -> {
                    val r = memory.remember(a.optString("text", ""))
                    ToolResult(r, !r.startsWith("Nothing") && !r.startsWith("Not saved"))
                }
                "recall" -> {
                    val r = memory.recallText(a.optString("query", ""))
                    ToolResult(r, true)
                }
                "write_file" -> {
                    val r = files.write(a.optString("name", ""), a.optString("text", ""))
                    ToolResult(r, !r.startsWith("Error"))
                }
                "list_files" -> ToolResult(files.list(), true)
                "share_file" -> shareFile(a.optString("name", ""))
                "attach_files" -> attachFiles()
                "notify" -> {
                    val r = notifier(a.optString("title", "Fixer"), a.optString("text", ""))
                    ToolResult(r, !r.startsWith("Notification permission") && !r.startsWith("Notifications are not"))
                }
                "ask" -> {
                    val q = a.optString("text", "").trim()
                    if (q.isEmpty()) {
                        ToolResult("Error: ask needs a text argument.", false)
                    } else {
                        val ans = asker(q)
                        if (ans == null) ToolResult("Corbin did not answer.", false)
                        else ToolResult("Corbin answered: $ans", true)
                    }
                }
                else -> ToolResult(
                    "Error: unknown tool '${call.name}'. Available tools: open_url, remember, recall, write_file, list_files, share_file, attach_files, notify, ask.",
                    false
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolResult("Error: ${e.message ?: "tool failed"}", false)
        }
    }

    private suspend fun openUrl(raw: String): ToolResult {
        val url = raw.trim()
        if (url.isEmpty()) return ToolResult("Error: open_url needs a url argument.", false)
        val full = if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
        val info = browser(full)
        return if (info.error != null) {
            ToolResult("Error: ${info.error}", false)
        } else {
            ToolResult("URL: ${info.url}\nTitle: ${info.title}\nVisible text:\n${info.text.take(2000)}", true)
        }
    }

    private suspend fun shareFile(raw: String): ToolResult {
        val clean = files.sanitize(raw)
        if (clean == null) return ToolResult("Error: share_file needs a file name, for example notes.txt.", false)
        val file = files.find(clean) ?: return ToolResult("Error: no file named $clean. Use list_files to see what exists.", false)
        val r = sharer(file)
        return ToolResult(r, !r.startsWith("Could not") && !r.startsWith("Sharing is not"))
    }

    private suspend fun attachFiles(): ToolResult {
        val picked = picker()
        if (picked == null) return ToolResult("Corbin did not pick a file.", false)
        val body = when {
            picked.text != null -> "Attached ${picked.name} (${picked.mime}). Text:\n${picked.text.take(8000)}"
            picked.base64 != null -> "Attached image ${picked.name} (${picked.mime}). The image is included with this message."
            else -> "Attached ${picked.name}."
        }
        return ToolResult(body, true, listOf(picked))
    }
}
