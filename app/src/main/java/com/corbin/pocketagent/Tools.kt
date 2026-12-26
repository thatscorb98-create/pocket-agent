package com.corbin.pocketagent

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    suspend fun uploadFile(field: String, file: File): String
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
    suspend fun uploadFile(field: String, file: File): String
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

    // One WebView, many helpers: run browser commands one at a time so two helpers cannot trip over each other.
    private val lock = Mutex()

    suspend fun open(url: String): PageInfo = lock.withLock {
        val h = host
        if (h != null) {
            if (h is TakeoverHost) h.awaitTurn()
            return@withLock try {
                withContext(Dispatchers.Main) {
                    withTimeoutOrNull(60_000) { h.load(url) }
                } ?: PageInfo(url, "", "", "Timed out after 60 seconds waiting for the page to load.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PageInfo(url, "", "", "Could not open the page: ${e.message ?: "unknown error"}")
            }
        }
        val launcher = launch
            ?: return@withLock PageInfo(url, "", "", "The in-app browser is not ready. Go back to the chat and try again.")
        val deferred = CompletableDeferred<PageInfo>()
        synchronized(this) { initialWaiter = deferred }
        main.post { launcher(url) }
        val result = withTimeoutOrNull(60_000) { deferred.await() }
        synchronized(this) { if (initialWaiter === deferred) initialWaiter = null }
        result ?: PageInfo(url, "", "", "Timed out after 60 seconds waiting for the browser to open.")
    }

    /** Opens saved local HTML in the browser card. Never requires an internet request. */
    suspend fun openHtml(displayUrl: String, html: String): PageInfo = lock.withLock {
        val h = host
        if (h != null) {
            if (h is TakeoverHost) h.awaitTurn()
            if (h is HtmlPreviewHost) {
                return@withLock try {
                    withContext(Dispatchers.Main) {
                        withTimeoutOrNull(30_000) { h.loadHtml(displayUrl, html) }
                    } ?: PageInfo(displayUrl, "", "", "Timed out waiting for the demo page to open.")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    PageInfo(displayUrl, "", "", "Could not open the demo page: ${e.message ?: "unknown error"}")
                }
            }
        }
        val launcher = previewLauncher
            ?: return@withLock PageInfo(displayUrl, "", "", "The in-chat browser is not ready. Go back to the chat and try again.")
        val deferred = CompletableDeferred<PageInfo>()
        synchronized(this) { initialWaiter = deferred }
        main.post { launcher(displayUrl, html) }
        val result = withTimeoutOrNull(30_000) { deferred.await() }
        synchronized(this) { if (initialWaiter === deferred) initialWaiter = null }
        result ?: PageInfo(displayUrl, "", "", "Timed out waiting for the demo page to open.")
    }

    /** MainActivity sets this to open the chat browser card with local HTML. */
    @Volatile
    var previewLauncher: ((String, String) -> Unit)? = null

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

    private suspend fun command(timeoutMs: Long, block: suspend (WebHost) -> String): String = lock.withLock {
        val h = host ?: return@withLock "Error: the browser is not open. Call open_url first."
        if (h is TakeoverHost) h.awaitTurn()
        try {
            withContext(Dispatchers.Main) {
                withTimeoutOrNull(timeoutMs) { block(h) }
            } ?: "Error: the browser did not answer in time."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "Error: ${e.message ?: "browser command failed"}"
        }
    }

    suspend fun readPage(): String = command(25_000) { it.readPage() }
    suspend fun click(target: String): String = command(55_000) { it.click(target) }
    suspend fun typeInto(field: String, text: String): String = command(30_000) { it.typeInto(field, text) }
    suspend fun scroll(direction: String): String = command(15_000) { it.scroll(direction) }
    suspend fun waitFor(ms: Long?, text: String?): String = command(25_000) { it.waitFor(ms, text) }
    suspend fun goBack(): String = command(50_000) { it.goBack() }
    suspend fun describe(): String = command(25_000) { it.describe() }
    suspend fun uploadFile(field: String, file: File): String = command(35_000) { it.uploadFile(field, file) }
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
    override suspend fun uploadFile(field: String, file: File): String = BrowserBridge.uploadFile(field, file)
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

/** Posts an Android notification ("Rook" channel). Implemented in MainActivity (asks permission first). */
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
    private val web: WebOps = BrowserWeb,
    private val team: TeamOps? = null,
    private val delegation: DelegationOps? = null,
    private val agentName: String = "main",
    private val depth: Int = 0,
    private val phone: PhoneOps = PhoneBridge,
    private val jobs: JobOps = JobBridge,
    private val timers: TimerOps = TimerBridge,
    private val background: Boolean = false,
    private val onFileMade: ((File) -> Unit)? = null,
    private val imageBytes: (suspend (String) -> ByteArray)? = null,
    private val imageEditBytes: (suspend (String, ByteArray, String, Int, Int) -> ByteArray)? = null,
    private val gmailOps: GmailOps = RealGmailOps,
    private val calendarOps: CalendarOps = RealCalendarOps,
    private val driveOps: DriveOps = RealDriveOps,
    private val contactOps: ContactOps = RealContactOps,
    private val automationOps: AutomationToolOps = RealAutomationOps,
    private val visionOps: VisionOps = RealVisionOps,
    private val skillOps: SkillOps = RealSkillOps,
    private val onSkillUsed: ((String) -> Unit)? = null,
    /** Adds one per-bot Library row: botId, kind, title, ref, preview, at. Null in pure tests and read-only helpers. */
    private val libraryAdd: ((Long, String, String, String, String, Long) -> Long)? = null,
    private val cloudOps: CloudOps? = null,
    private val lrwStore: LrwStore? = null,
    private val incognito: () -> Boolean = { false },
    private val locationQuery: (String) -> String = { it }
) {
    private val lrwTools: LrwToolbox = LrwToolbox(
        store = lrwStore ?: LrwStore(java.io.File(files.docsDir.parentFile ?: files.docsDir, "lrw"), incognito),
        files = files,
        incognito = incognito,
        locationQuery = locationQuery
    )

    suspend fun run(call: ToolCall): ToolResult {
        val a = call.args
        return try {
            if (background && call.name in BACKGROUND_BLOCKED) {
                val why = if (call.name == "make_file") {
                    "Error: make_file is not allowed in a scheduled job. A file made with the app closed cannot be handed to Corbin. Use make_file in chat instead."
                } else {
                    "Error: ${call.name} is not allowed in a scheduled job. A scheduled job may use web, memory and readable file tools only; it may not use screen control, the microphone or the chat."
                }
                return ToolResult(why, false)
            }
            if (lrwTools.handles(call.name)) {
                val r = lrwTools.run(call)
                if (r != null) return r
            }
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
                "upload_file" -> {
                    val path = a.optString("path", a.optString("name", "")).trim()
                    val field = a.optString("field", "").trim()
                    if (path.isEmpty()) {
                        ToolResult("Error: upload_file needs a path (file name) from write_file or list_files.", false)
                    } else {
                        val clean = files.sanitize(path)
                        val file = if (clean != null) files.find(clean) else null
                        if (file == null) ToolResult("Error: no file named $path. Use write_file or list_files first.", false)
                        else webResult(web.uploadFile(field, file))
                    }
                }
                "spawn_agent" -> {
                    val name = a.optString("name", "").trim()
                    val brief = a.optString("brief", "").trim()
                    if (name.isEmpty() || brief.isEmpty()) {
                        ToolResult("Error: spawn_agent needs name and brief.", false)
                    } else if (depth >= AgentTeam.MAX_DEPTH) {
                        ToolResult("Error: helper depth limit reached (max ${AgentTeam.MAX_DEPTH} levels). A helper at this level cannot spawn more helpers.", false)
                    } else if (team == null) {
                        ToolResult("Error: helpers are not available here.", false)
                    } else {
                        val r = team.spawn(agentName, depth, name, brief)
                        ToolResult(r, !r.startsWith("Error"))
                    }
                }
                "send_message" -> {
                    val to = a.optString("agent", a.optString("to", "")).trim()
                    val text = a.optString("text", "").trim()
                    if (to.isEmpty() || text.isEmpty()) {
                        ToolResult("Error: send_message needs agent and text.", false)
                    } else if (team == null) {
                        ToolResult("Error: helpers are not available here.", false)
                    } else {
                        val r = team.send(agentName, to, text)
                        ToolResult(r, !r.startsWith("Error"))
                    }
                }
                "read_inbox" -> {
                    if (team == null) {
                        ToolResult("Error: helpers are not available here.", false)
                    } else {
                        val wait = if (a.has("wait_ms")) a.optLong("wait_ms", 0L).coerceIn(0L, 15_000L) else 0L
                        val r = team.readInbox(agentName, wait)
                        ToolResult(r, !r.startsWith("Error"))
                    }
                }
                "delegate_to_bot" -> {
                    if (memory.isIncognito()) {
                        ToolResult("Error: delegation is off in Abliterated mode. Nothing was handed out.", false)
                    } else if (delegation == null) {
                        ToolResult("Error: bot delegation is not available in this chat.", false)
                    } else {
                        val bot = a.optString("bot", a.optString("name", a.optString("agent", a.optString("to", "")))).trim()
                        val task = a.optString("task", a.optString("brief", "")).trim()
                        if (bot.isEmpty()) ToolResult("Error: say which bot should take the piece (bot name or id).", false)
                        else if (task.isEmpty()) ToolResult("Error: say what the piece is in plain words (task).", false)
                        else {
                            val text = a.optString("text", a.optString("input", a.optString("context", a.optString("notes", ""))))
                            val files = DelegationRules.filesFrom(a)
                            val wait = if (a.has("wait")) a.optBoolean("wait", true) else true
                            val parent = a.optString("parent_id", a.optString("parentId", ""))
                            val r = delegation.delegate(bot, task, text, files, wait, parent)
                            ToolResult(r, !r.startsWith("Error"))
                        }
                    }
                }
                "join_delegations" -> {
                    if (memory.isIncognito()) {
                        ToolResult("Error: delegation is off in Abliterated mode. Nothing was joined.", false)
                    } else if (delegation == null) {
                        ToolResult("Error: bot delegation is not available in this chat.", false)
                    } else {
                        val ids = mutableListOf<String>()
                        val arr = a.optJSONArray("ids")
                        if (arr != null) {
                            for (i in 0 until arr.length()) arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { ids.add(it) }
                        } else {
                            a.optString("ids", "").split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach { ids.add(it) }
                        }
                        val waitMs = if (a.has("wait_ms")) a.optLong("wait_ms", DelegationRules.JOIN_TIMEOUT_MS).coerceIn(0L, 120_000L) else DelegationRules.JOIN_TIMEOUT_MS
                        val r = delegation.join(ids, waitMs)
                        ToolResult(r, !r.startsWith("Error"))
                    }
                }
                "use_skill" -> {
                    val name = a.optString("name", a.optString("skill", "")).trim()
                    if (name.isEmpty()) {
                        ToolResult("Error: use_skill needs a skill name.", false)
                    } else if (memory.isIncognito()) {
                        ToolResult("Skills are off in Abliterated mode. Nothing is read or written.", false)
                    } else {
                        val list = skillOps.list(memory.botId)
                        val skill = SkillRules.match(list, name)
                        if (skill == null) {
                            val names = if (list.isEmpty()) "none saved" else list.joinToString(", ") { it.name }
                            ToolResult("Error: no skill named '$name'. Skills for this bot: $names.", false)
                        } else {
                            onSkillUsed?.invoke(skill.name)
                            ToolResult(SkillRules.formatForTurn(skill), true)
                        }
                    }
                }
                "save_skill" -> {
                    val name = a.optString("name", "").trim()
                    val whenToUse = a.optString("when", a.optString("when_to_use", "")).trim()
                    val steps = a.optString("steps", "").trim()
                    if (memory.isIncognito()) {
                        ToolResult("Not saved: Abliterated mode writes nothing to any bot's skills.", false)
                    } else {
                        val r = skillOps.save(memory.botId, name, whenToUse, steps)
                        ToolResult(r, !r.startsWith("Error"))
                    }
                }
                "list_skills" -> {
                    if (memory.isIncognito()) {
                        ToolResult("Skills are off in Abliterated mode. Nothing is read or written.", false)
                    } else {
                        val list = skillOps.list(memory.botId)
                        val r = if (list.isEmpty()) "No skills saved for this bot."
                        else list.joinToString("\n") { "- ${it.name}: ${it.whenToUse}" }
                        ToolResult(r, true)
                    }
                }
                "remember" -> {
                    val r = memory.remember(a.optString("text", ""))
                    ToolResult(r, !r.startsWith("Nothing") && !r.startsWith("Not saved"))
                }
                "recall" -> {
                    val r = memory.recallText(a.optString("query", ""))
                    ToolResult(r, true)
                }
                "save_result" -> {
                    val text = a.optString("text", a.optString("result", "")).trim()
                    val rawTitle = a.optString("title", "").trim()
                    if (text.isEmpty()) {
                        ToolResult("Error: save_result needs text.", false)
                    } else if (memory.isIncognito()) {
                        ToolResult("Not saved: Abliterated mode records nothing in any bot's Library.", false)
                    } else {
                        val adder = libraryAdd
                        if (adder == null) {
                            ToolResult("Error: the Library is not available here.", false)
                        } else {
                            val title = rawTitle.ifBlank { LibraryRules.titleFromText(text) }
                            adder(memory.botId, LibraryRules.RESULT, title, text, LibraryRules.previewLine(text), System.currentTimeMillis())
                            try { SyncHooks.saved() } catch (e: Exception) { }
                            ToolResult("Saved result \"$title\" in this bot's Library.", true)
                        }
                    }
                }
                "make_file" -> {
                    val name = a.optString("name", a.optString("file", "")).trim()
                    val format = a.optString("format", a.optString("type", "")).trim()
                    val rawContent = a.opt("content")
                    val content = when (rawContent) {
                        null -> ""
                        is String -> rawContent
                        else -> rawContent.toString()
                    }
                    if (name.isEmpty() || format.isEmpty()) {
                        ToolResult("Error: make_file needs name, format (pdf, docx, csv, txt, md, xlsx or pptx) and content.", false)
                    } else {
                        val made = withContext(Dispatchers.IO) { files.makeFile(name, format, content) }
                        if (made.ok && made.file != null) {
                            try {
                                onFileMade?.invoke(made.file)
                            } catch (e: Exception) {
                            }
                        }
                        ToolResult(made.message, made.ok)
                    }
                }
                "make_image" -> {
                    val prompt = a.optString("prompt", a.optString("text", a.optString("description", ""))).trim()
                    val rawName = a.optString("name", a.optString("file", "")).trim()
                    val sourceRaw = a.optString("source", a.optString("image", "")).trim()
                    if (prompt.isEmpty()) {
                        ToolResult("Error: make_image needs a prompt that describes the picture, or an edit instruction with a source picture.", false)
                    } else {
                        val isEdit = sourceRaw.isNotEmpty()
                        val (width, height) = ImageRequests.sizeFor(prompt)
                        val verb = if (isEdit) "edit" else "make"
                        val step = if (isEdit) "image edit" else "image generation"
                        var sourceFile: File? = null
                        var sourceMime = ""
                        if (isEdit) {
                            val clean = files.sanitize(sourceRaw)
                            sourceFile = if (clean != null) files.find(clean) else null
                            val ext = sourceFile?.extension?.lowercase(java.util.Locale.US).orEmpty()
                            if (sourceFile == null) {
                                return ToolResult("Error: could not edit the picture. Failing step: source picture. No file named $sourceRaw in Rook's files folder. Use list_files to see what exists.", false)
                            }
                            if (ext !in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")) {
                                return ToolResult("Error: could not edit the picture. Failing step: source picture. $sourceRaw is not a picture file.", false)
                            }
                            sourceMime = ImageGen.mimeForName(sourceRaw)
                        }
                        val bytes = try {
                            withContext(Dispatchers.IO) {
                                if (isEdit) {
                                    val src = sourceFile!!.readBytes()
                                    if (src.isEmpty()) throw ModelException("That source picture is empty.")
                                    if (src.size > 8 * 1024 * 1024) throw ModelException("That source picture is too large to edit (over 8 MB).")
                                    if (imageEditBytes != null) imageEditBytes.invoke(prompt, src, sourceMime, width, height)
                                    else ImageGen.edit(prompt, src, sourceMime, width, height)
                                } else if (imageBytes != null) {
                                    imageBytes.invoke(prompt)
                                } else {
                                    ImageGen.fetch(prompt, width = width, height = height)
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if (e.message == ImageGen.REFUSED_LINE) return ToolResult(ImageGen.REFUSED_LINE, false)
                            return ToolResult("Error: could not $verb the picture. Failing step: $step. ${e.message ?: "unknown error"}", false)
                        }
                        val defaultName = ImageRequests.fileNameFor(prompt, isEdit, sourceFile?.name)
                        val made = withContext(Dispatchers.IO) { files.saveImageBytes(rawName.ifBlank { defaultName }, bytes) }
                        if (made.ok && made.file != null) {
                            try {
                                onFileMade?.invoke(made.file)
                            } catch (e: Exception) {
                            }
                        }
                        ToolResult(made.message, made.ok)
                    }
                }
                "write_file" -> {
                    val r = files.write(a.optString("name", ""), a.optString("text", ""))
                    ToolResult(r, !r.startsWith("Error"))
                }
                "list_files" -> ToolResult(files.list(), true)
                "share_file" -> shareFile(a.optString("name", ""))
                "attach_files" -> attachFiles()
                "notify" -> {
                    val r = notifier(a.optString("title", "Rook"), a.optString("text", ""))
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
                "read_screen" -> phoneResult(phone.readScreen())
                "tap_text" -> {
                    val t = a.optString("text", "").trim()
                    if (t.isEmpty()) ToolResult("Error: tap_text needs text to tap.", false)
                    else phoneResult(phone.tapText(t))
                }
                "tap_xy" -> {
                    val x = intArg(a, "x")
                    val y = intArg(a, "y")
                    if (x == null || y == null) ToolResult("Error: tap_xy needs x and y as numbers.", false)
                    else phoneResult(phone.tapXy(x, y))
                }
                "swipe" -> {
                    val dir = a.optString("direction", "").trim()
                    if (dir.isEmpty()) ToolResult("Error: swipe needs a direction (up, down, left or right).", false)
                    else phoneResult(phone.swipe(dir))
                }
                "back" -> phoneResult(phone.back())
                "home" -> phoneResult(phone.home())
                "recents" -> phoneResult(phone.recents())
                "open_app" -> {
                    val name = a.optString("name", "").trim()
                    if (name.isEmpty()) ToolResult("Error: open_app needs an app name.", false)
                    else phoneResult(phone.openApp(name))
                }
                "schedule_job" -> {
                    val whenText = a.optString("when", a.optString("time", "")).trim()
                    val what = a.optString("what", "").trim()
                    if (whenText.isEmpty() || what.isEmpty()) {
                        ToolResult("Error: schedule_job needs when (for example \"in 20 minutes\") and what (a plain instruction).", false)
                    } else if (memory.isIncognito()) {
                        ToolResult("Not scheduled: Abliterated mode never schedules a job and never writes one.", false)
                    } else {
                        val r = jobs.schedule(whenText, what)
                        ToolResult(r, r.startsWith("Scheduled ") || r.startsWith("Not scheduled") == false && !r.startsWith("Error") && !r.startsWith("You already"))
                    }
                }
                "set_timer", "add_timer" -> {
                    val whenText = a.optString("when", a.optString("time", "")).trim()
                    val what = a.optString("what", a.optString("text", a.optString("message", ""))).trim()
                    if (whenText.isEmpty() || what.isEmpty()) {
                        ToolResult("Error: set_timer needs when (for example \"at 3pm\" or \"in 20 minutes\") and what (the reminder text).", false)
                    } else if (memory.isIncognito()) {
                        ToolResult("Not saved: Abliterated mode never sets timers. Switch to Normal to set one.", false)
                    } else {
                        val r = timers.add(whenText, what)
                        ToolResult(r, !r.startsWith("Error") && !r.startsWith("Not saved"))
                    }
                }
                "list_timers" -> {
                    val r = timers.list()
                    ToolResult(r, !r.startsWith("Error"))
                }
                "cancel_timer", "delete_timer" -> {
                    val arg = a.optString("id", a.optString("name", a.optString("text", a.optString("timer", "")))).trim()
                    if (arg.isEmpty()) {
                        ToolResult("Error: cancel_timer needs the timer id, for example 3.", false)
                    } else if (memory.isIncognito()) {
                        ToolResult("Abliterated mode: nothing changed. Timers are off in Abliterated mode.", false)
                    } else {
                        val r = timers.cancel(arg)
                        ToolResult(r, !r.startsWith("Error"))
                    }
                }
                "read_sheet" -> {
                    val name = a.optString("name", a.optString("file", "")).trim()
                    if (name.isEmpty()) ToolResult("Error: read_sheet needs a file name, for example book.xlsx.", false)
                    else {
                        val clean = files.sanitize(name)
                        val file = if (clean != null) files.find(clean) else null
                        if (file == null) ToolResult("Error: no file named $name in Rook's files folder. Use list_files to see what exists.", false)
                        else {
                            try {
                                val ext = file.extension.lowercase(java.util.Locale.US)
                                if (ext == "json" || ext == "yaml" || ext == "yml" || ext == "pptx") {
                                    val parsed = withContext(Dispatchers.IO) { DataReaders.readFile(file) }
                                    ToolResult("File: ${file.name}\n${parsed.summary}\n${parsed.text.take(14000)}", true)
                                } else {
                                    val sheets = withContext(Dispatchers.IO) { SheetReader.readFile(file) }
                                    val maxRows = intArg(a, "max_rows") ?: SheetReader.PREVIEW_ROWS
                                    val text = sheets.joinToString("\n\n") { sh ->
                                        "Sheet: ${sh.name} (${SheetReader.dimensions(sh.rows)})\n" + SheetReader.toMarkdown(sh.rows, maxRows.coerceIn(1, 100))
                                    }.take(14000)
                                    ToolResult("File: ${file.name}\n${DataReaders.summaryRows(sheets)}\n$text", true)
                                }
                            } catch (e: Exception) {
                                ToolResult("Error: ${e.message ?: "could not read that sheet"}", false)
                            }
                        }
                    }
                }
                "summarize_sheet" -> {
                    val name = a.optString("name", a.optString("file", "")).trim()
                    if (name.isEmpty()) ToolResult("Error: summarize_sheet needs a file name, for example book.xlsx.", false)
                    else if (memory.isIncognito()) ToolResult("Error: Sheet summary uses the Normal mode model. Switch to Normal mode, or use read_sheet to read the table here.", false)
                    else {
                        val clean = files.sanitize(name)
                        val file = if (clean != null) files.find(clean) else null
                        if (file == null) ToolResult("Error: no file named $name in Rook's files folder. Use list_files to see what exists.", false)
                        else {
                            val r = visionOps.summarizeSheet(file)
                            ToolResult(r, !r.startsWith("Error"))
                        }
                    }
                }
                "read_image" -> {
                    val name = a.optString("name", a.optString("file", "")).trim()
                    if (name.isEmpty()) ToolResult("Error: read_image needs a picture file name from Rook's files folder or the chat attachment.", false)
                    else {
                        val clean = files.sanitize(name)
                        val file = if (clean != null) files.find(clean) else null
                        if (file == null) ToolResult("Error: no picture named $name in Rook's files folder. Use list_files to see what exists.", false)
                        else {
                            val q = a.optString("question", "").trim().ifEmpty {
                                "Describe what is really in this picture for Corbin. Say what objects, people, text or scene you see."
                            }
                            val r = visionOps.readImage(file, q)
                            ToolResult(r, !r.startsWith("Error"))
                        }
                    }
                }
                "extract_text" -> {
                    val name = a.optString("name", a.optString("file", "")).trim()
                    if (name.isEmpty()) ToolResult("Error: extract_text needs a picture or screenshot file name from Rook's files folder.", false)
                    else {
                        val clean = files.sanitize(name)
                        val file = if (clean != null) files.find(clean) else null
                        if (file == null) ToolResult("Error: no picture named $name in Rook's files folder. Use list_files to see what exists.", false)
                        else {
                            val r = visionOps.extractText(file)
                            ToolResult(r, !r.startsWith("Error"))
                        }
                    }
                }
                "drive_list" -> {
                    val r = driveOps.listFolder(a.optString("folder", "").trim())
                    ToolResult(r, !r.startsWith("Error"))
                }
                "drive_search" -> {
                    val name = a.optString("name", "").trim()
                    if (name.isEmpty()) ToolResult("Error: drive_search needs a name.", false)
                    else {
                        val r = driveOps.search(name)
                        ToolResult(r, !r.startsWith("Error"))
                    }
                }
                "drive_read" -> {
                    val id = a.optString("id", "").trim()
                    if (id.isEmpty()) ToolResult("Error: drive_read needs a file id from drive_list or drive_search.", false)
                    else {
                        val r = driveOps.readText(id)
                        ToolResult(r, !r.startsWith("Error"))
                    }
                }
                "drive_download" -> {
                    val id = a.optString("id", "").trim()
                    if (id.isEmpty()) ToolResult("Error: drive_download needs a file id.", false)
                    else {
                        try {
                            val (name, bytes) = driveOps.download(id)
                            val made = files.saveSharedBytes(name, bytes)
                            if (made.ok && made.file != null) {
                                try { onFileMade?.invoke(made.file) } catch (e: Exception) { }
                                ToolResult("Saved ${made.file.name} (${bytes.size} bytes) to Rook's Files.", true)
                            } else ToolResult(made.message, false)
                        } catch (e: Exception) {
                            ToolResult("Error: ${e.message ?: "Could not download that Drive file."}", false)
                        }
                    }
                }
                "drive_upload" -> {
                    val name = a.optString("name", "").trim()
                    val file = files.find(name)
                    if (file == null) ToolResult("Error: no file named $name in Rook's files folder.", false)
                    else if (memory.isIncognito()) ToolResult("Not uploaded: Abliterated mode never writes to Google Drive.", false)
                    else {
                        val bytes = withContext(Dispatchers.IO) { file.readBytes() }
                        if (bytes.size > 25 * 1024 * 1024) ToolResult("Error: that file is too large to upload (over 25 MB).", false)
                        else {
                            val req = ApprovalRequest("drive_upload", "Upload a file to Google Drive", file.name, "${bytes.size} bytes", a.toString())
                            val gate = ApprovalBridge.request(req)
                            val allowed = if (gate != null) gate else isConfirmed(asker("Upload ${file.name} to Google Drive? Reply YES to upload, or NO to cancel."))
                            if (!allowed) ToolResult("Denied: file not uploaded to Google Drive.", false)
                            else {
                                val r = driveOps.upload(file.name, bytes)
                                ToolResult(r, !r.startsWith("Error"))
                            }
                        }
                    }
                }
                "drive_create_folder" -> {
                    val name = a.optString("name", "").trim()
                    if (name.isEmpty()) ToolResult("Error: drive_create_folder needs a folder name.", false)
                    else if (memory.isIncognito()) ToolResult("Not created: Abliterated mode never writes to Google Drive.", false)
                    else {
                        val req = ApprovalRequest("drive_create_folder", "Create a Google Drive folder", name, "New folder in My Drive", a.toString())
                        val gate = ApprovalBridge.request(req)
                        val allowed = if (gate != null) gate else isConfirmed(asker("Create the Google Drive folder \"$name\"? Reply YES to create, or NO to cancel."))
                        if (!allowed) ToolResult("Denied: Google Drive folder not created.", false)
                        else {
                            val r = driveOps.createFolder(name)
                            ToolResult(r, !r.startsWith("Error"))
                        }
                    }
                }
                "drive_share_link" -> {
                    val id = a.optString("id", "").trim()
                    if (id.isEmpty()) ToolResult("Error: drive_share_link needs a file id.", false)
                    else {
                        val r = driveOps.shareLink(id)
                        ToolResult(r, !r.startsWith("Error"))
                    }
                }
                "gmail_search" -> {
                    val r = gmailOps.search(a.optString("query", "").trim(), (intArg(a, "max") ?: 8).coerceIn(1, 20))
                    ToolResult(r, !r.startsWith("Error"))
                }
                "gmail_read" -> {
                    val id = a.optString("id", "").trim()
                    if (id.isEmpty()) ToolResult("Error: gmail_read needs a message id from gmail_search.", false)
                    else {
                        val r = gmailOps.read(id)
                        ToolResult(r, !r.startsWith("Error"))
                    }
                }
                "gmail_send" -> {
                    val to = a.optString("to", "").trim()
                    val subject = a.optString("subject", "").trim()
                    val body = a.optString("body", a.optString("text", "")).trim()
                    val bad = GmailRules.validateDraft(to, subject, body)
                    if (bad != null) ToolResult("Error: $bad", false)
                    else {
                        val preview = GmailRules.draftPreview(to, subject, body)
                        val req = ApprovalTexts.email(to, subject, body, a.toString())
                        val gate = ApprovalBridge.request(req)
                        val allowed = if (gate != null) gate else isConfirmed(asker("Send this email? Reply YES to send, or NO to cancel.\n\n$preview"))
                        if (!allowed) {
                            val msg = if (gate != null) "Denied: email not sent. Corbin cancelled the approval card."
                            else "Not sent: Corbin did not confirm the email draft."
                            ToolResult(msg, false)
                        } else {
                            val r = gmailOps.send(to, subject, body)
                            ToolResult(r, !r.startsWith("Error"))
                        }
                    }
                }
                "gmail_draft" -> {
                    val to = a.optString("to", "").trim()
                    val subject = a.optString("subject", "").trim()
                    val body = a.optString("body", a.optString("text", "")).trim()
                    val bad = GmailRules.validateDraft(to, subject, body)
                    if (bad != null) ToolResult("Error: $bad", false)
                    else {
                        val r = gmailOps.draft(to, subject, body)
                        ToolResult(r, !r.startsWith("Error"))
                    }
                }
                "calendar_list" -> {
                    val r = calendarOps.phoneList(intArg(a, "days") ?: 7)
                    ToolResult(r, !r.startsWith("Error"))
                }
                "calendar_create" -> {
                    val title = a.optString("title", "").trim()
                    val startRaw = a.optString("start", "")
                    val endRaw = a.optString("end", "")
                    val startMs = CalendarRules.parseDateTime(startRaw)
                    val endMs = CalendarRules.parseDateTime(endRaw)
                    val err = CalendarRules.validate(title, startMs, endMs, startRaw, endRaw)
                    if (err != null) ToolResult("Error: $err", false)
                    else {
                        val gate = ApprovalBridge.request(ApprovalTexts.calendarEvent("calendar_create", "Create calendar event: $title", title, "$startRaw to $endRaw", a.toString()))
                        if (gate == false) ToolResult("Denied: calendar event not created.", false)
                        else {
                            val r = calendarOps.phoneCreate(title, startMs!!, endMs!!, a.optString("location", ""), a.optString("description", ""))
                            ToolResult(r, !r.startsWith("Error"))
                        }
                    }
                }
                "calendar_update" -> {
                    val id = a.optLong("id", -1L)
                    val title = a.optString("title", "").trim()
                    val startRaw = a.optString("start", "")
                    val endRaw = a.optString("end", "")
                    val startMs = CalendarRules.parseDateTime(startRaw)
                    val endMs = CalendarRules.parseDateTime(endRaw)
                    val err = CalendarRules.validate(title, startMs, endMs, startRaw, endRaw)
                    if (id <= 0) ToolResult("Error: calendar_update needs the phone event id (a number) from calendar_list.", false)
                    else if (err != null) ToolResult("Error: $err", false)
                    else {
                        val gate = ApprovalBridge.request(ApprovalTexts.calendarEvent("calendar_update", "Update calendar event #$id: $title", title, "$startRaw to $endRaw", a.toString()))
                        if (gate == false) ToolResult("Denied: calendar event not updated.", false)
                        else {
                            val r = calendarOps.phoneUpdate(id, title, startMs!!, endMs!!, a.optString("location", ""), a.optString("description", ""))
                            ToolResult(r, !r.startsWith("Error"))
                        }
                    }
                }
                "calendar_delete" -> {
                    val id = a.optLong("id", -1L)
                    if (id <= 0) ToolResult("Error: calendar_delete needs the phone event id (a number) from calendar_list.", false)
                    else {
                        val gate = ApprovalBridge.request(ApprovalTexts.calendarEvent("calendar_delete", "Delete calendar event #$id", "Event #$id", "The event will be removed from the phone calendar.", a.toString()))
                        if (gate == false) ToolResult("Denied: calendar event not deleted.", false)
                        else {
                            val r = calendarOps.phoneDelete(id)
                            ToolResult(r, !r.startsWith("Error"))
                        }
                    }
                }
                "gcal_list" -> {
                    val r = calendarOps.googleList(intArg(a, "days") ?: 7)
                    ToolResult(r, !r.startsWith("Error"))
                }
                "gcal_create" -> {
                    val title = a.optString("title", "").trim()
                    val startRaw = a.optString("start", "")
                    val endRaw = a.optString("end", "")
                    val startMs = CalendarRules.parseDateTime(startRaw)
                    val endMs = CalendarRules.parseDateTime(endRaw)
                    val err = CalendarRules.validate(title, startMs, endMs, startRaw, endRaw)
                    if (err != null) ToolResult("Error: $err", false)
                    else {
                        val gate = ApprovalBridge.request(ApprovalTexts.calendarEvent("gcal_create", "Create Google Calendar event: $title", title, "$startRaw to $endRaw", a.toString()))
                        if (gate == false) ToolResult("Denied: Google Calendar event not created.", false)
                        else {
                            val r = calendarOps.googleCreate(title, startMs!!, endMs!!, a.optString("location", ""), a.optString("description", ""))
                            ToolResult(r, !r.startsWith("Error"))
                        }
                    }
                }
                "gcal_update" -> {
                    val id = a.optString("id", "").trim()
                    val title = a.optString("title", "").trim()
                    val startRaw = a.optString("start", "")
                    val endRaw = a.optString("end", "")
                    val startMs = CalendarRules.parseDateTime(startRaw)
                    val endMs = CalendarRules.parseDateTime(endRaw)
                    val err = CalendarRules.validate(title, startMs, endMs, startRaw, endRaw)
                    if (id.isEmpty()) ToolResult("Error: gcal_update needs the Google event id from gcal_list.", false)
                    else if (err != null) ToolResult("Error: $err", false)
                    else {
                        val gate = ApprovalBridge.request(ApprovalTexts.calendarEvent("gcal_update", "Update Google Calendar event: $title", title, "$startRaw to $endRaw", a.toString()))
                        if (gate == false) ToolResult("Denied: Google Calendar event not updated.", false)
                        else {
                            val r = calendarOps.googleUpdate(id, title, startMs!!, endMs!!, a.optString("location", ""), a.optString("description", ""))
                            ToolResult(r, !r.startsWith("Error"))
                        }
                    }
                }
                "gcal_delete" -> {
                    val id = a.optString("id", "").trim()
                    if (id.isEmpty()) ToolResult("Error: gcal_delete needs the Google event id from gcal_list.", false)
                    else {
                        val gate = ApprovalBridge.request(ApprovalTexts.calendarEvent("gcal_delete", "Delete Google Calendar event", "Event $id", "The event will be removed from Google Calendar.", a.toString()))
                        if (gate == false) ToolResult("Denied: Google Calendar event not deleted.", false)
                        else {
                            val r = calendarOps.googleDelete(id)
                            ToolResult(r, !r.startsWith("Error"))
                        }
                    }
                }
                "search_contacts" -> {
                    val r = contactOps.search(a.optString("query", "").trim())
                    ToolResult(r, !r.startsWith("Error"))
                }
                "send_sms" -> {
                    val to = a.optString("to", a.optString("number", "")).trim()
                    val message = a.optString("message", a.optString("text", "")).trim()
                    val bad = ContactsRules.validateMessage(to, message)
                    if (bad != null) ToolResult("Error: $bad", false)
                    else {
                        val gate = ApprovalBridge.request(ApprovalTexts.sms(to, message, a.toString()))
                        val allowed = if (gate != null) gate else isConfirmed(asker("Send this SMS? Reply YES to send, or NO to cancel.\n\n" + ContactsRules.confirmationText("", to, message)))
                        if (!allowed) {
                            val msg = if (gate != null) "Denied: SMS not sent. Corbin cancelled the approval card."
                            else "Not sent: Corbin did not confirm the SMS."
                            ToolResult(msg, false)
                        } else {
                            val r = contactOps.sendSms(to, message)
                            ToolResult(r, !r.startsWith("Error"))
                        }
                    }
                }
                "open_sms_draft" -> {
                    val to = a.optString("to", a.optString("number", "")).trim()
                    val message = a.optString("message", a.optString("text", "")).trim()
                    val bad = ContactsRules.validateMessage(to, message)
                    if (bad != null) ToolResult("Error: $bad", false)
                    else {
                        val gate = ApprovalBridge.request(ApprovalTexts.smsDraft(to, message, a.toString()))
                        if (gate == false) ToolResult("Denied: SMS draft not opened.", false)
                        else ToolResult(contactOps.openSmsDraft(to, message), true)
                    }
                }
                "share_message" -> {
                    val text = a.optString("text", "").trim()
                    if (text.isEmpty()) ToolResult("Error: share_message needs text.", false)
                    else {
                        val gate = ApprovalBridge.request(ApprovalTexts.share(text, a.toString()))
                        if (gate == false) ToolResult("Denied: text not shared.", false)
                        else ToolResult(contactOps.shareText(text), true)
                    }
                }
                "create_task" -> {
                    val title = a.optString("title", "").trim()
                    val kind = a.optString("kind", AutomationKind.PAGE).trim().lowercase().ifEmpty { AutomationKind.PAGE }
                    val source = a.optString("source", a.optString("url", "")).trim()
                    val instruction = a.optString("instruction", a.optString("what", "")).trim()
                    val everyRaw = a.opt("every_minutes") ?: a.opt("minutes")
                    val every = when (everyRaw) {
                        is Number -> everyRaw.toLong()
                        is String -> everyRaw.trim().toLongOrNull() ?: 0L
                        else -> 0L
                    }
                    val invalid = AutomationRules.validate(title, kind, source, instruction, every)
                    if (invalid != null) ToolResult("Error: $invalid", false)
                    else if (memory.isIncognito()) ToolResult("Not created: Abliterated mode never creates tasks and never writes one.", false)
                    else {
                        val r = automationOps.create(title, kind, source, instruction, every)
                        ToolResult(r, r.startsWith("Created"))
                    }
                }
                "list_tasks" -> {
                    val r = automationOps.list()
                    ToolResult(r, !r.startsWith("Error"))
                }
                "pause_task", "resume_task", "run_task_now", "delete_task", "task_history" -> {
                    val id = a.optLong("id", (a.optString("id", "").toLongOrNull() ?: -1L))
                    if (id <= 0) ToolResult("Error: ${call.name} needs a task id (a number) from list_tasks.", false)
                    else {
                        if (call.name == "delete_task") {
                            val gate = ApprovalBridge.request(ApprovalTexts.deleteTask("task #$id", a.toString()))
                            if (gate == false) return ToolResult("Denied: task #$id was not deleted.", false)
                        }
                        val r = when (call.name) {
                            "pause_task" -> automationOps.pause(id)
                            "resume_task" -> automationOps.resume(id)
                            "run_task_now" -> automationOps.runNow(id)
                            "delete_task" -> automationOps.delete(id)
                            else -> automationOps.history(id)
                        }
                        ToolResult(r, !r.startsWith("Error"))
                    }
                }
                "github_list_repos" -> withGitHub { c -> c.listRepos(intArg(a, "limit") ?: 20) }
                "github_read_file" -> withGitHub { c ->
                    c.readFile(a.optString("owner", "").trim(), a.optString("repo", "").trim(), a.optString("path", "").trim(), a.optString("ref", "").trim())
                }
                "github_list_issues" -> withGitHub { c ->
                    c.listIssues(a.optString("owner", "").trim(), a.optString("repo", "").trim(), a.optString("state", "open").trim(), intArg(a, "limit") ?: 10)
                }
                "github_read_issue" -> withGitHub { c ->
                    c.readIssue(a.optString("owner", "").trim(), a.optString("repo", "").trim(), intArg(a, "number") ?: 0)
                }
                "github_read_pull" -> withGitHub { c ->
                    c.readPull(a.optString("owner", "").trim(), a.optString("repo", "").trim(), intArg(a, "number") ?: 0)
                }
                "github_create_issue" -> {
                    val owner = a.optString("owner", "").trim()
                    val repo = a.optString("repo", "").trim()
                    val title = a.optString("title", "").trim()
                    val body = a.optString("body", a.optString("text", "")).trim()
                    if (owner.isEmpty() || repo.isEmpty() || title.isEmpty()) ToolResult("Error: github_create_issue needs owner, repo and title.", false)
                    else {
                        val req = ApprovalTexts.github("github_create_issue", "Create issue in $owner/$repo: $title", "$owner/$repo", "Title: $title\n$body", a.toString())
                        val gate = ApprovalBridge.request(req)
                        if (gate == null) ToolResult("Error: the approval card is not ready. Go back to the chat and try again.", false)
                        else if (!gate) ToolResult("Denied: issue not created.", false)
                        else withGitHub { c -> c.createIssue(owner, repo, title, body) }
                    }
                }
                "github_comment" -> {
                    val owner = a.optString("owner", "").trim()
                    val repo = a.optString("repo", "").trim()
                    val number = intArg(a, "number") ?: 0
                    val body = a.optString("body", a.optString("text", "")).trim()
                    if (owner.isEmpty() || repo.isEmpty() || number <= 0 || body.isEmpty()) ToolResult("Error: github_comment needs owner, repo, number and body.", false)
                    else {
                        val req = ApprovalTexts.github("github_comment", "Comment on #$number in $owner/$repo", "$owner/$repo", body, a.toString())
                        val gate = ApprovalBridge.request(req)
                        if (gate == null) ToolResult("Error: the approval card is not ready. Go back to the chat and try again.", false)
                        else if (!gate) ToolResult("Denied: comment not posted.", false)
                        else withGitHub { c -> c.comment(owner, repo, number, body) }
                    }
                }
                "github_close_issue" -> {
                    val owner = a.optString("owner", "").trim()
                    val repo = a.optString("repo", "").trim()
                    val number = intArg(a, "number") ?: 0
                    if (owner.isEmpty() || repo.isEmpty() || number <= 0) ToolResult("Error: github_close_issue needs owner, repo and number.", false)
                    else {
                        val req = ApprovalTexts.github("github_close_issue", "Close issue #$number in $owner/$repo", "$owner/$repo", "The issue state changes to closed.", a.toString())
                        val gate = ApprovalBridge.request(req)
                        if (gate == null) ToolResult("Error: the approval card is not ready. Go back to the chat and try again.", false)
                        else if (!gate) ToolResult("Denied: issue not closed.", false)
                        else withGitHub { c -> c.closeIssue(owner, repo, number) }
                    }
                }
                "mcp_list_tools" -> {
                    val cfg = McpStore.config()
                    if (cfg.url.isBlank()) ToolResult("No MCP server is set. Open Tools > Connectors and add one.", false)
                    else {
                        val r = withContext(kotlinx.coroutines.Dispatchers.IO) { McpClient(cfg.url, McpRules.parseHeaders(cfg.headers)).listTools() }
                        ToolResult(r.text, r.ok)
                    }
                }
                "mcp_call" -> {
                    val toolName = a.optString("name", a.optString("tool", "")).trim()
                    val cfg = McpStore.config()
                    if (toolName.isEmpty()) ToolResult("Error: mcp_call needs name and arguments.", false)
                    else if (cfg.url.isBlank()) ToolResult("No MCP server is set. Open Tools > Connectors and add one.", false)
                    else {
                        val arguments = a.optJSONObject("arguments") ?: try { org.json.JSONObject(a.optString("arguments", "{}")) } catch (e: Exception) { org.json.JSONObject() }
                        val callOk = if (McpRules.isWrite(toolName)) {
                            val req = ApprovalTexts.mcp(toolName, "Arguments: " + arguments.toString().take(400), a.toString())
                            val gate = ApprovalBridge.request(req)
                            gate == true
                        } else true
                        if (!callOk) ToolResult("Denied: MCP tool $toolName was not called.", false)
                        else {
                            val r = withContext(kotlinx.coroutines.Dispatchers.IO) { McpClient(cfg.url, McpRules.parseHeaders(cfg.headers)).callTool(toolName, arguments) }
                            ToolResult(r.text, r.ok)
                        }
                    }
                }
                "cloud_run" -> {
                    val task = a.optString("task", a.optString("what", "")).trim()
                    if (task.isEmpty()) ToolResult("Error: cloud_run needs task text.", false)
                    else if (memory.isIncognito()) ToolResult(CloudRules.ABLITERATED_LINE, false)
                    else {
                        val req = ApprovalRequest(
                            tool = "cloud_run",
                            action = "Run a task on the cloud computer",
                            target = "GitHub Actions · ${CloudRules.REPO_NAME} (private)",
                            detail = task,
                            argsJson = a.toString()
                        )
                        val gate = ApprovalBridge.request(req)
                        if (gate == null) ToolResult("Error: the approval card is not ready. Go back to the chat and try again.", false)
                        else if (!gate) ToolResult("Denied: the cloud task was not sent.", false)
                        else {
                            val ops = cloudOps ?: RealCloudOps(files, { memory.isIncognito() }, { f -> onFileMade?.invoke(f) })
                            val outcome = withContext(Dispatchers.IO) {
                                ops.run(task) { label -> CloudBridge.progress?.invoke(label) }
                            }
                            when (outcome) {
                                is CloudOutcome.Done -> {
                                    val head = "Cloud task done. Result file: ${outcome.savedFile?.name ?: "saved"} (${outcome.savedFile?.length() ?: 0} bytes).\n"
                                    ToolResult(head + outcome.text.take(4000), true)
                                }
                                is CloudOutcome.Failed -> {
                                    val tail = if (outcome.logTail.isNotBlank()) "\nLast lines of the log:\n" + outcome.logTail.take(2000) else ""
                                    val plain = "Cloud task failed: " + outcome.message + tail
                                    CloudBridge.notice?.invoke(plain)
                                    ToolResult(plain, false)
                                }
                            }
                        }
                    }
                }
                "request_payment" -> {
                    val what = a.optString("what", a.optString("item", "")).trim()
                    val amount = a.optString("amount", "").trim()
                    val url = a.optString("url", "").trim()
                    if (what.isEmpty() || amount.isEmpty() || !(url.startsWith("http://") || url.startsWith("https://"))) {
                        ToolResult("Error: request_payment needs what, amount and an http(s) url.", false)
                    } else {
                        val req = ApprovalTexts.payment(what, amount, url, a.toString())
                        val gate = ApprovalBridge.request(req)
                        if (gate == null) ToolResult("Error: the approval card is not ready. Go back to the chat and try again.", false)
                        else if (!gate) ToolResult("Denied: payment cancelled. Nothing was opened and no money moved.", false)
                        else {
                            var launched = false
                            try { BrowserBridge.launch?.invoke(url); launched = true } catch (e: Exception) { launched = false }
                            if (!launched) ToolResult("Rook cannot pay itself, and no browser was available to open $url. Open the payment page yourself.", false)
                            else ToolResult("Rook cannot pay itself. Opened the payment page in the browser so Corbin can pay. Rook did not pay and stores no card number.", true)
                        }
                    }
                }
                else -> ToolResult(
                    "Error: unknown tool '${call.name}'. Available tools: open_url, read_page, click, type_into, upload_file, scroll, wait_for, go_back, describe_screen, spawn_agent, send_message, read_inbox, delegate_to_bot, join_delegations, remember, recall, make_file, make_image, write_file, list_files, share_file, attach_files, notify, ask, set_timer, list_timers, cancel_timer, schedule_job, read_screen, tap_text, tap_xy, swipe, back, home, recents, open_app, read_sheet, summarize_sheet, read_image, extract_text, gmail_search, gmail_read, gmail_send, gmail_draft, calendar_list, calendar_create, calendar_update, calendar_delete, gcal_list, gcal_create, gcal_update, gcal_delete, drive_list, drive_search, drive_read, drive_download, drive_upload, drive_create_folder, drive_share_link, search_contacts, send_sms, open_sms_draft, share_message, create_task, list_tasks, pause_task, resume_task, run_task_now, delete_task, task_history, use_skill, save_skill, list_skills, github_list_repos, github_read_file, github_list_issues, github_read_issue, github_read_pull, github_create_issue, github_comment, github_close_issue, mcp_list_tools, mcp_call, request_payment, cloud_run, web_search, stripe_payment_link, stripe_list_payments, stripe_get_payment, stripe_refund, mail_inbox, mail_read, mail_draft, mail_send, lrw_workspace_read, lrw_save_lead, lrw_make_demo, lrw_open_demo, lrw_save_draft, lrw_note.",
                    false
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolResult("Error: ${e.message ?: "tool failed"}", false)
        }
    }

    /** Runs a read-only GitHub call when a token is saved; otherwise returns one plain line. */
    private suspend fun withGitHub(block: suspend (GitHubClient) -> String): ToolResult {
        val token = GitHubSession.token()
        if (token.isNullOrBlank()) return ToolResult("GitHub is not connected. Open Tools > Connectors and tap Connect GitHub.", false)
        val r = withContext(kotlinx.coroutines.Dispatchers.IO) { block(GitHubClient(token, base = GitHubSession.apiBase)) }
        val bad = r.startsWith("Error") || r.startsWith("GitHub is unreachable") || r.startsWith("GitHub error") || r.startsWith("GitHub is not connected")
        return ToolResult(r, !bad)
    }

    /** True when Corbin's answer to a confirmation card is a clear yes. */
    private fun isConfirmed(answer: String?): Boolean {
        val a = answer?.trim()?.lowercase().orEmpty()
        if (a.isEmpty()) return false
        val first = a.split(Regex("[\\s.,!]+")).firstOrNull().orEmpty()
        return first in setOf("yes", "y", "ok", "okay", "send", "confirm", "confirmed", "sure")
    }

    private fun webResult(text: String): ToolResult {
        val bad = text.startsWith("Error") || text.startsWith("The browser is not") || text.startsWith("Timed out")
        return ToolResult(text, !bad)
    }

    private fun phoneResult(text: String): ToolResult {
        val bad = text.startsWith("Error") || text.startsWith("Nothing changed") || text.startsWith("Screen control is off")
        return ToolResult(text, !bad)
    }

    private fun intArg(a: org.json.JSONObject, key: String): Int? {
        return when (val v = a.opt(key)) {
            is Number -> v.toInt()
            is String -> v.trim().toIntOrNull()
            else -> null
        }
    }

    private suspend fun openUrl(raw: String): ToolResult {
        val url = raw.trim()
        if (url.isEmpty()) return ToolResult("Error: open_url needs a url argument.", false)
        val full = if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
        val info = web.open(full)
        return if (info.error != null) {
            ToolResult(BrowserRules.loadFailed(full, info.error), false)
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

    companion object {
        val BACKGROUND_BLOCKED = setOf(
            "read_screen", "tap_text", "tap_xy", "swipe", "back", "home", "recents", "open_app",
            "schedule_job", "set_timer", "add_timer", "cancel_timer", "delete_timer", "ask", "attach_files", "share_file", "notify", "make_file", "make_image",
            "spawn_agent", "send_message", "read_inbox", "delegate_to_bot", "join_delegations",
            "gmail_send", "gmail_draft", "send_sms", "open_sms_draft", "share_message",
            "calendar_create", "calendar_update", "calendar_delete",
            "gcal_create", "gcal_update", "gcal_delete",
            "create_task", "pause_task", "resume_task", "run_task_now", "delete_task", "save_skill",
            "github_create_issue", "github_comment", "github_close_issue", "mcp_call", "request_payment", "cloud_run"
        )
    }
}
