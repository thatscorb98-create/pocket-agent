package com.corbin.pocketagent

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** What the browser reports back to the agent after a page loads. */
data class PageInfo(
    val url: String,
    val title: String,
    val text: String,
    val error: String?
)

/** The web page a BrowserActivity is showing, as the agent can use it. Implemented by BrowserActivity. */
interface WebHost {
    suspend fun load(url: String): PageInfo
    suspend fun readPage(): String
    suspend fun click(target: String): String
    suspend fun typeInto(field: String, text: String): String
    suspend fun scroll(direction: String): String
    suspend fun waitFor(ms: Long?, text: String?): String
    suspend fun goBack(): String
    suspend fun describe(): String
    fun closeBrowser()
}

/** Tool-facing web operations, so the tool runner can be tested with a fake browser. */
interface WebOps {
    suspend fun open(url: String): PageInfo
    suspend fun readPage(): String
    suspend fun click(target: String): String
    suspend fun typeInto(field: String, text: String): String
    suspend fun scroll(direction: String): String
    suspend fun waitFor(ms: Long?, text: String?): String
    suspend fun goBack(): String
    suspend fun describe(): String
}

/**
 * Connects the agent loop (in MainActivity) to BrowserActivity.
 * The first open() launches the browser; after that, BrowserActivity registers itself as [host]
 * and every web tool talks to that same WebView (cookies stay in the app's own store).
 */
object BrowserBridge {
    @Volatile
    var launch: ((String) -> Unit)? = null

    @Volatile
    var host: WebHost? = null

    private var initialWaiter: CompletableDeferred<PageInfo>? = null
    private val main = Handler(Looper.getMainLooper())

    suspend fun open(url: String): PageInfo {
        val h = host
        if (h != null) {
            return try {
                withContext(Dispatchers.Main) {
                    withTimeoutOrNull(35_000) { h.load(url) }
                } ?: PageInfo(url, "", "", "Timed out after 35 seconds waiting for the page to load.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PageInfo(url, "", "", "Could not open the page: ${e.message ?: "unknown error"}")
            }
        }
        val launcher = launch
            ?: return PageInfo(url, "", "", "The in-app browser is not ready. Go back to the chat and try again.")
        val deferred = CompletableDeferred<PageInfo>()
        synchronized(this) { initialWaiter = deferred }
        main.post { launcher(url) }
        val result = withTimeoutOrNull(35_000) { deferred.await() }
        synchronized(this) { if (initialWaiter === deferred) initialWaiter = null }
        return result ?: PageInfo(url, "", "", "Timed out after 35 seconds waiting for the browser to open.")
    }

    /** BrowserActivity calls this when its WebView has loaded the first page. */
    fun deliverInitial(info: PageInfo) {
        val d = synchronized(this) { val x = initialWaiter; initialWaiter = null; x }
        if (d != null && !d.isCompleted) d.complete(info)
    }

    /** BrowserActivity calls this when it goes away. */
    fun hostGone(h: WebHost) {
        if (host === h) host = null
    }

    fun closeBrowser() {
        val h = host ?: return
        main.post { h.closeBrowser() }
    }

    private suspend fun command(timeoutMs: Long, block: suspend (WebHost) -> String): String {
        val h = host ?: return "Error: the browser is not open. Call open_url first."
        return try {
            withContext(Dispatchers.Main) {
                withTimeoutOrNull(timeoutMs) { block(h) }
            } ?: "Error: the browser did not answer in time."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "Error: ${e.message ?: "browser command failed"}"
        }
    }

    suspend fun readPage(): String = command(15_000) { it.readPage() }
    suspend fun click(target: String): String = command(20_000) { it.click(target) }
    suspend fun typeInto(field: String, text: String): String = command(15_000) { it.typeInto(field, text) }
    suspend fun scroll(direction: String): String = command(10_000) { it.scroll(direction) }
    suspend fun waitFor(ms: Long?, text: String?): String = command(18_000) { it.waitFor(ms, text) }
    suspend fun goBack(): String = command(20_000) { it.goBack() }
    suspend fun describe(): String = command(15_000) { it.describe() }
}

/** The real browser behind the WebOps tools. */
object BrowserWeb : WebOps {
    override suspend fun open(url: String): PageInfo = BrowserBridge.open(url)
    override suspend fun readPage(): String = BrowserBridge.readPage()
    override suspend fun click(target: String): String = BrowserBridge.click(target)
    override suspend fun typeInto(field: String, text: String): String = BrowserBridge.typeInto(field, text)
    override suspend fun scroll(direction: String): String = BrowserBridge.scroll(direction)
    override suspend fun waitFor(ms: Long?, text: String?): String = BrowserBridge.waitFor(ms, text)
    override suspend fun goBack(): String = BrowserBridge.goBack()
    override suspend fun describe(): String = BrowserBridge.describe()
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

/** Runs the agent's tools against memory, files, the in-app browser, notifications and Corbin. */
class ToolRunner(
    private val memory: MemoryService,
    private val files: FileStore,
    private val asker: suspend (String) -> String? = { AskBridge.ask(it) },
    private val notifier: suspend (String, String) -> String = { t, b -> NotifyBridge.notify(t, b) },
    private val sharer: suspend (File) -> String = { f -> ShareBridge.share(f) },
    private val picker: suspend () -> Attachment? = { AttachBridge.pickFile() },
    private val web: WebOps = BrowserWeb
) {
    suspend fun run(call: ToolCall): ToolResult {
        val a = call.args
        return try {
            when (call.name) {
                "open_url" -> openUrl(a.optString("url", ""))
                "read_page" -> webResult(web.readPage())
                "click" -> {
                    val t = a.optString("target", a.optString("text", "")).trim()
                    if (t.isEmpty()) ToolResult("Error: click needs a target (link or button text, label or id).", false)
                    else webResult(web.click(t))
                }
                "type_into" -> {
                    val field = a.optString("field", a.optString("name", "")).trim()
                    val text = a.optString("text", "")
                    if (field.isEmpty()) ToolResult("Error: type_into needs a field (label, name or id) and text.", false)
                    else webResult(web.typeInto(field, text))
                }
                "scroll" -> webResult(web.scroll(a.optString("direction", "down")))
                "wait_for" -> {
                    val text = a.optString("text", "").trim().takeIf { it.isNotEmpty() }
                    val ms = if (a.has("ms")) a.optLong("ms", 0L).coerceIn(0L, 10_000L) else null
                    if (text == null && ms == null) ToolResult("Error: wait_for needs text or ms.", false)
                    else webResult(web.waitFor(ms, text))
                }
                "go_back" -> webResult(web.goBack())
                "describe_screen" -> webResult(web.describe())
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
                    "Error: unknown tool '${call.name}'. Available tools: open_url, read_page, click, type_into, scroll, wait_for, go_back, describe_screen, remember, recall, write_file, list_files, share_file, attach_files, notify, ask.",
                    false
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolResult("Error: ${e.message ?: "tool failed"}", false)
        }
    }

    private fun webResult(text: String): ToolResult {
        val bad = text.startsWith("Error") || text.startsWith("The browser is not") || text.startsWith("Timed out")
        return ToolResult(text, !bad)
    }

    private suspend fun openUrl(raw: String): ToolResult {
        val url = raw.trim()
        if (url.isEmpty()) return ToolResult("Error: open_url needs a url argument.", false)
        val full = if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
        val info = web.open(full)
        return if (info.error != null) {
            ToolResult("Error: ${info.error}", false)
        } else {
            ToolResult("URL: ${info.url}\nTitle: ${info.title}\nVisible text:\n${info.text.take(1200)}", true)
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
