package com.corbin.pocketagent

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

class JobsShareTest {
    private fun tempDir(): File = Files.createTempDirectory("fixer-jobs-test").toFile()

    private fun call(name: String, args: String = "{}"): ToolCall = ToolCall(name, JSONObject(args))

    private fun fixedNow(hour: Int, minute: Int): Long {
        val cal = Calendar.getInstance(TimeZone.getDefault(), Locale.US)
        cal.set(2026, Calendar.DECEMBER, 24, hour, minute, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private class FakeWork : WorkOps {
        val once = mutableListOf<Triple<String, Long, Long>>()
        val periodic = mutableListOf<Triple<String, Long, Long>>()
        val cancelled = mutableListOf<String>()
        override fun enqueueOnce(uniqueName: String, jobId: Long, delayMs: Long) {
            once.add(Triple(uniqueName, jobId, delayMs))
        }
        override fun enqueuePeriodic(uniqueName: String, jobId: Long, intervalMinutes: Long, delayMs: Long) {
            periodic.add(Triple(uniqueName, intervalMinutes, delayMs))
        }
        override fun cancel(uniqueName: String) {
            cancelled.add(uniqueName)
        }
    }

    private class FakeJobStore : JobStore {
        private val jobs = mutableListOf<ScheduledJob>()
        private val results = mutableListOf<JobResult>()
        private var seq = 0L
        private var rseq = 0L
        override fun addJob(uniqueName: String, whenText: String, what: String, runAt: Long, periodic: Boolean, intervalMinutes: Long, nextRunAt: Long, at: Long): Long {
            val id = ++seq
            jobs.add(ScheduledJob(id, uniqueName, whenText, what, runAt, periodic, intervalMinutes, nextRunAt, true, at))
            return id
        }
        override fun activeJobs(): List<ScheduledJob> =
            jobs.filter { it.active }.sortedWith(compareByDescending<ScheduledJob> { it.createdAt }.thenByDescending { it.id })
        override fun job(id: Long): ScheduledJob? = jobs.firstOrNull { it.id == id }
        override fun activeCount(): Int = jobs.count { it.active }
        override fun updateNextRun(id: Long, nextRunAt: Long) {
            val i = jobs.indexOfFirst { it.id == id }
            if (i >= 0) jobs[i] = jobs[i].copy(nextRunAt = nextRunAt)
        }
        override fun deactivateJob(id: Long) {
            val i = jobs.indexOfFirst { it.id == id }
            if (i >= 0) jobs[i] = jobs[i].copy(active = false)
        }
        override fun addResult(jobId: Long, jobText: String, resultText: String, at: Long): Long {
            val id = ++rseq
            results.add(JobResult(id, jobId, jobText, resultText, at, false, false))
            return id
        }
        override fun pendingResults(): List<JobResult> = results.filter { !it.delivered }.sortedWith(compareBy<JobResult> { it.createdAt }.thenBy { it.id })
        override fun result(id: Long): JobResult? = results.firstOrNull { it.id == id }
        override fun markResultDelivered(id: Long) {
            val i = results.indexOfFirst { it.id == id }
            if (i >= 0) results[i] = results[i].copy(delivered = true)
        }
        override fun markResultNotified(id: Long) {
            val i = results.indexOfFirst { it.id == id }
            if (i >= 0) results[i] = results[i].copy(notified = true)
        }
    }

    private class FakeJobs(var result: String = "Scheduled job #1: test.") : JobOps {
        val calls = mutableListOf<Pair<String, String>>()
        override suspend fun schedule(whenText: String, what: String): String {
            calls.add(whenText to what)
            return result
        }
    }

    private class FakeWeb : WebOps {
        override suspend fun open(url: String): PageInfo = PageInfo(url, "Title", "Visible text", null)
        override suspend fun readPage(): String = "Page"
        override suspend fun click(target: String): String = "Clicked"
        override suspend fun typeInto(field: String, text: String): String = "Typed"
        override suspend fun scroll(direction: String): String = "Scrolled"
        override suspend fun waitFor(ms: Long?, text: String?): String = "Waited"
        override suspend fun goBack(): String = "Went back"
        override suspend fun describe(): String = "Described"
        override suspend fun uploadFile(field: String, file: File): String = "Uploaded"
    }

    // ---- Time phrase parsing ----

    @Test
    fun parsesInMinutesForOneTimeJob() {
        val now = fixedNow(8, 0)
        val p = TimePhrase.parse("in 20 minutes", now) as WhenParse.Ok
        assertEquals(now + 20 * 60_000L, p.runAt)
        assertFalse(p.periodic)
        assertEquals("in 20 minutes", p.normalized)
    }

    @Test
    fun rejectsOneTimeShorterThanFifteenMinutesInRelease() {
        val now = fixedNow(8, 0)
        assertEquals(JobRules.MIN_ONCE_DELAY_MS, 15 * 60_000L)
        assertTrue(TimePhrase.parse("in 14 minutes", now) is WhenParse.Error)
        assertTrue(TimePhrase.parse("in 15 minutes", now) is WhenParse.Ok)
        assertTrue((TimePhrase.parse("in 5 minutes", now) as WhenParse.Error).message.contains("15 minutes"))
    }

    @Test
    fun testBuildAllowsShortWait() {
        val now = fixedNow(8, 0)
        val p = TimePhrase.parse("in 1 minutes", now, fastTest = true) as WhenParse.Ok
        assertEquals(now + 60_000L, p.runAt)
        assertTrue(TimePhrase.parse("in 10 seconds", now, fastTest = true) is WhenParse.Error)
        assertTrue(TimePhrase.parse("in 20 seconds", now, fastTest = true) is WhenParse.Ok)
    }

    @Test
    fun parsesTodayClockTime() {
        val now = fixedNow(8, 0)
        val p = TimePhrase.parse("today 09:00", now) as WhenParse.Ok
        assertEquals(fixedNow(9, 0), p.runAt)
        assertFalse(p.periodic)
        assertEquals("today 09:00", p.normalized)
        val past = TimePhrase.parse("today 08:00", now) as WhenParse.Error
        assertTrue(past.message.contains("already passed"))
        assertTrue(TimePhrase.parse("today 25:00", now) is WhenParse.Error)
    }

    @Test
    fun parsesEveryDayClockTimePeriodic() {
        val now = fixedNow(7, 0)
        val p = TimePhrase.parse("every day 08:00", now) as WhenParse.Ok
        assertEquals(fixedNow(8, 0), p.runAt)
        assertTrue(p.periodic)
        assertEquals(24 * 60L, p.intervalMinutes)
        assertEquals("every day 08:00", p.normalized)
        val later = TimePhrase.parse("every day 08:00", fixedNow(9, 0)) as WhenParse.Ok
        assertEquals(8, Calendar.getInstance().apply { timeInMillis = later.runAt }.get(Calendar.HOUR_OF_DAY))
        assertTrue(later.runAt > fixedNow(9, 0))
        assertTrue(later.runAt < fixedNow(9, 0) + 24 * 60 * 60_000L)
    }

    @Test
    fun periodicMinimumIsFifteenMinutes() {
        val now = fixedNow(8, 0)
        val ok = TimePhrase.parse("every 15 minutes", now) as WhenParse.Ok
        assertTrue(ok.periodic)
        assertEquals(15L, ok.intervalMinutes)
        val bad = TimePhrase.parse("every 10 minutes", now) as WhenParse.Error
        assertTrue(bad.message.contains("15 minutes"))
        val hours = TimePhrase.parse("every 2 hours", now) as WhenParse.Ok
        assertEquals(120L, hours.intervalMinutes)
    }

    @Test
    fun unreadableTimeGivesPlainHelp() {
        val e = TimePhrase.parse("sometime later", fixedNow(8, 0)) as WhenParse.Error
        assertTrue(e.message.contains("in 20 minutes"))
        assertTrue(TimePhrase.parse("", fixedNow(8, 0)) is WhenParse.Error)
    }

    // ---- 5 job cap, unique names, cancel ----

    @Test
    fun fiveActiveJobsAllowedAndSixthRefusedInOnePlainLine() = runBlocking {
        val store = FakeJobStore()
        val work = FakeWork()
        var now = fixedNow(8, 0)
        val scheduler = JobScheduler(store, work, clock = { now }, fastTest = false)
        for (i in 1..5) {
            val r = scheduler.schedule("in 20 minutes", "job $i")
            assertTrue(r.startsWith("Scheduled job #$i"))
            now += 1000
        }
        assertEquals(5, work.once.size)
        assertEquals(5, work.once.map { it.first }.distinct().size)
        val sixth = scheduler.schedule("in 20 minutes", "job 6")
        assertTrue(sixth.startsWith("You already have 5 active jobs. Cancel one before you add another."))
        assertEquals(5, store.activeCount())
        assertEquals(5, work.once.size)
        assertFalse(sixth.contains("\n"))
    }

    @Test
    fun periodicJobUsesPeriodicWorkAndCancelDeactivatesIt() = runBlocking {
        val store = FakeJobStore()
        val work = FakeWork()
        val scheduler = JobScheduler(store, work, clock = { fixedNow(7, 0) })
        val r = scheduler.schedule("every day 08:00", "daily report")
        assertTrue(r.contains("repeats every 1440 minutes"))
        assertEquals(1, work.periodic.size)
        assertEquals(1440L, work.periodic[0].second)
        val job = store.activeJobs().first()
        val c = scheduler.cancel(job)
        assertTrue(c.startsWith("Cancelled job"))
        assertTrue(work.cancelled.contains(job.uniqueName))
        assertEquals(0, store.activeCount())
    }

    @Test
    fun scheduledListIsNewestFirstAndResultsStayUntilDelivered() {
        val store = FakeJobStore()
        val a = store.addJob("u1", "in 20 minutes", "old job", 1000, false, 0, 1000, 10)
        val b = store.addJob("u2", "every day 08:00", "new job", 2000, true, 1440, 2000, 20)
        store.addResult(a, "old job", "result a", 30)
        val rid = store.addResult(b, "new job", "result b", 40)
        assertEquals(listOf("new job", "old job"), store.activeJobs().map { it.what })
        assertEquals(2, store.pendingResults().size)
        store.markResultDelivered(rid)
        assertEquals(1, store.pendingResults().size)
        assertEquals("result b", store.result(rid)!!.resultText)
        assertNotNull(store.job(b))
    }

    // ---- schedule_job tool, abliterated, background caps ----

    @Test
    fun scheduleJobToolRoutesAndValidatesArgs() = runBlocking {
        val root = tempDir()
        val memory = MemoryService(InMemoryBackend())
        val files = FileStore(File(root, "docs"), File(root, "tmp")) { false }
        val jobs = FakeJobs()
        val tools = ToolRunner(memory, files, jobs = jobs)
        val bad = tools.run(call("schedule_job", """{"when":"in 20 minutes"}"""))
        assertFalse(bad.ok)
        assertTrue(jobs.calls.isEmpty())
        val ok = tools.run(call("schedule_job", """{"when":"in 20 minutes","what":"Open example.com"}"""))
        assertTrue(ok.ok)
        assertEquals(listOf("in 20 minutes" to "Open example.com"), jobs.calls)
        val unknown = tools.run(call("nope"))
        assertTrue(unknown.text.contains("schedule_job"))
    }

    @Test
    fun abliteratedNeverSchedulesAJobAndWritesNothing() = runBlocking {
        val root = tempDir()
        val backend = InMemoryBackend()
        val memory = MemoryService(backend, incognito = { true })
        val files = FileStore(File(root, "docs"), File(root, "tmp")) { true }
        val jobs = FakeJobs()
        val tools = ToolRunner(memory, files, jobs = jobs)
        val r = tools.run(call("schedule_job", """{"when":"in 20 minutes","what":"Open example.com"}"""))
        assertFalse(r.ok)
        assertTrue(r.text.startsWith("Not scheduled: Abliterated mode never schedules a job and never writes one."))
        assertTrue(jobs.calls.isEmpty())
        assertTrue(backend.facts().isEmpty())
        assertTrue(backend.openTasks().isEmpty())
        assertTrue(backend.recentMessages(10).isEmpty())
    }

    @Test
    fun jobToolRefusalFromPermissionIsReportedPlainly() = runBlocking {
        val root = tempDir()
        val memory = MemoryService(InMemoryBackend())
        val files = FileStore(File(root, "docs"), File(root, "tmp")) { false }
        JobBridge.scheduleFn = { _, _ -> "Scheduled job #1: x. Runs in 20 minutes." }
        JobBridge.permissionFn = { false }
        try {
            val r = JobBridge.schedule("in 20 minutes", "x")
            assertTrue(r.contains("Notification permission is off"))
            assertTrue(r.contains("wait inside the app"))
        } finally {
            JobBridge.scheduleFn = null
            JobBridge.permissionFn = null
        }
    }

    @Test
    fun scheduledJobMayNotUseScreenMicChatOrNestedJobs() = runBlocking {
        val root = tempDir()
        val memory = MemoryService(InMemoryBackend())
        val files = FileStore(File(root, "docs"), File(root, "tmp")) { false }
        val phone = FakePhone()
        val tools = ToolRunner(memory, files, web = FakeWeb(), phone = phone, jobs = FakeJobs(), background = true)
        for (name in listOf("read_screen", "tap_text", "tap_xy", "swipe", "back", "home", "recents", "open_app", "ask", "attach_files", "schedule_job", "notify", "spawn_agent", "send_message", "read_inbox")) {
            val r = tools.run(call(name, """{"text":"x","name":"Settings","what":"x","when":"in 20 minutes","agent":"main"}"""))
            assertFalse("$name should be blocked", r.ok)
            assertTrue(r.text.contains("not allowed in a scheduled job"))
        }
        assertTrue(phone.calls.isEmpty())
        // Web, memory and file tools still work in a scheduled job.
        assertTrue(tools.run(call("open_url", """{"url":"https://example.com"}""")).ok)
        assertTrue(tools.run(call("read_page")).ok)
        assertTrue(tools.run(call("remember", """{"text":"job fact"}""")).ok)
        assertTrue(tools.run(call("write_file", """{"name":"job.txt","text":"hello"}""")).ok)
        assertTrue(tools.run(call("list_files")).text.contains("job.txt"))
    }

    @Test
    fun jobWorkerPromptAndCapsAreFiveStepsAndNinetySeconds() {
        assertEquals(5, JobRules.MAX_STEPS)
        assertEquals(90_000L, JobRules.TIME_CAP_MS)
        val prompt = AgentPrompt.jobPrompt("Open example.com")
        assertTrue(prompt.contains("at most 5 tool steps and 90 seconds"))
        assertTrue(prompt.contains("Screen control, the microphone, chat ask cards and helper agents are not allowed"))
        assertTrue(prompt.contains("Do not schedule another job"))
    }

    @Test
    fun jobRunnerPassesFiveStepCapAndCutsAtTimeCap() = runBlocking {
        var seenSteps = 0
        val ok = JobRunner(timeCapMs = 5_000).run { steps ->
            seenSteps = steps
            "Done."
        }
        assertEquals("Done.", ok)
        assertEquals(5, seenSteps)
        val late = JobRunner(timeCapMs = 1_000).run {
            delay(3_000)
            "Too late."
        }
        assertTrue(late.contains("ran out of time after 1 seconds"))
        val blank = JobRunner(timeCapMs = 5_000).run { "  " }
        assertTrue(blank.contains("no answer"))
    }

    // ---- background web ----

    @Test
    fun backgroundWebReadsPagesAndRefusesInteractiveTools() = runBlocking {
        val web = BackgroundWeb { url -> PageInfo(url, "Example", "Hello world. Contact us.", null) }
        val open = web.open("https://example.com")
        assertEquals("Example", open.title)
        val page = web.readPage()
        assertTrue(page.contains("Hello world."))
        assertEquals(page, web.describe())
        assertTrue(web.click("More").startsWith("Error:"))
        assertTrue(web.typeInto("q", "x").startsWith("Error:"))
        assertTrue(web.uploadFile("f", File("x")).startsWith("Error:"))
        assertTrue(web.goBack().startsWith("Error:"))
        assertTrue(web.waitFor(null, "Hello").startsWith("Found text"))
        assertTrue(web.waitFor(null, "missing").startsWith("Error:"))
        assertTrue(web.scroll("down").contains("Hello world."))
        val empty = BackgroundWeb { url -> PageInfo(url, "", "", "HTTP 500") }
        assertTrue(empty.open("https://x").error != null)
    }

    @Test
    fun backgroundHtmlToTextDropsScriptsAndDecodesEntities() {
        val html = "<html><head><title>My Page</title><script>alert('bad')</script></head><body><h1>Hello &amp; welcome</h1><p>Line one.</p><p>Line two &lt;3</p></body></html>"
        val text = BackgroundWeb.htmlToText(html)
        assertTrue(text.contains("Hello & welcome"))
        assertTrue(text.contains("Line one."))
        assertTrue(text.contains("Line two <3"))
        assertFalse(text.contains("alert"))
        assertEquals("a & b < c > d", BackgroundWeb.decodeEntities("a &amp; b &lt; c &gt; d"))
    }

    // ---- job text and notification body ----

    @Test
    fun notificationBriefUsesAtMostTwoSentencesAndOneShortLine() {
        assertEquals("First sentence. Second sentence.", JobText.brief("First sentence. Second sentence. Third sentence."))
        assertEquals("Only one.", JobText.brief("Only one."))
        assertEquals("The example.com page title is Example Domain.", JobText.brief("The example.com page title is Example Domain."))
        assertEquals("Finished.", JobText.brief("   "))
        val long = JobText.brief("A".repeat(400))
        assertTrue(long.length <= 220)
        val short = JobText.shortLine("Open example.com and tell me what the page says in a very long instruction that will not fit", 20)
        assertTrue(short.startsWith("Open example.com"))
        assertTrue(short.endsWith("\u2026"))
        assertTrue(short.length <= 20)
        assertFalse(JobText.shortLine("line one\nline two", 20).contains("\n"))
    }

    // ---- attachment types ----

    @Test
    fun attachmentKindsCoverPhotoPdfTextAndOther() {
        assertEquals(AttachmentKind.IMAGE, AttachmentRules.kind("image/png", "shot.png"))
        assertEquals(AttachmentKind.IMAGE, AttachmentRules.kind("image/jpeg", "photo"))
        assertEquals(AttachmentKind.IMAGE, AttachmentRules.kind("application/octet-stream", "screenshot.webp"))
        assertEquals(AttachmentKind.PDF, AttachmentRules.kind("application/pdf", "doc.pdf"))
        assertEquals(AttachmentKind.PDF, AttachmentRules.kind("application/octet-stream", "doc.pdf"))
        assertEquals(AttachmentKind.TEXT, AttachmentRules.kind("text/plain", "notes.txt"))
        assertEquals(AttachmentKind.TEXT, AttachmentRules.kind("text/markdown", "readme.md"))
        assertEquals(AttachmentKind.TEXT, AttachmentRules.kind("text/csv", "data.csv"))
        assertEquals(AttachmentKind.TEXT, AttachmentRules.kind("application/octet-stream", "data.csv"))
        assertEquals(AttachmentKind.OTHER, AttachmentRules.kind("application/zip", "archive.zip"))
        assertEquals(AttachmentKind.OTHER, AttachmentRules.kind("application/msword", "letter.doc"))
    }

    @Test
    fun attachmentCapsAreSensible() {
        assertEquals(1280, AttachmentRules.MAX_IMAGE_SIDE)
        assertEquals(20L * 1024L * 1024L, AttachmentRules.MAX_IMAGE_BYTES)
        assertEquals(3, AttachmentRules.MAX_PDF_PAGES)
        assertEquals(1280 to 960, AttachmentRules.fit(4000, 3000))
        assertEquals(720 to 1280, AttachmentRules.fit(720, 1280))
        assertEquals(400 to 300, AttachmentRules.fit(400, 300))
        assertEquals(2, AttachmentRules.sampleSize(5000, 4000))
        assertEquals(1, AttachmentRules.sampleSize(1000, 1000))
        assertEquals("Tell me what is in this image.", AttachmentRules.defaultPrompt(AttachmentKind.IMAGE))
        assertEquals("Read this PDF and tell me what it says.", AttachmentRules.defaultPrompt(AttachmentKind.PDF))
        assertEquals("Read this file and tell me what it says.", AttachmentRules.defaultPrompt(AttachmentKind.TEXT))
        assertTrue(AttachmentRules.tooLargeMessage().contains("too large"))
    }

    @Test
    fun imageVisionUsesGeminiOnlyWhenNvidiaModelCannotTakeImages() {
        val all = Endpoints.normalAll("gem-key", "nv-key")
        assertTrue(all[0].supportsImages)
        assertFalse(all[1].supportsImages)
        val forImage = Endpoints.forAttachments(all, hasImages = true)
        assertEquals(1, forImage.size)
        assertEquals("gemini", forImage[0].provider)
        assertEquals(2, Endpoints.forAttachments(all, hasImages = false).size)
        assertTrue(Endpoints.nvidia("nv-key", "meta/llama-3.2-90b-vision-instruct")!!.supportsImages)
        assertFalse(Endpoints.nvidia("nv-key", "qwen/qwen4-35b-a3b")!!.supportsImages)
        val noVision = listOf(Endpoints.nvidia("nv-key", "qwen/qwen4-35b-a3b")!!)
        assertTrue(Endpoints.forAttachments(noVision, hasImages = true).isEmpty())
        assertTrue(Endpoints.custom("https://host/v1", "k", "vision-model")!!.supportsImages)
    }

    private class FakePhone : PhoneOps {
        val calls = mutableListOf<String>()
        override fun isEnabled(): Boolean = true
        override suspend fun readScreen(): String { calls.add("read_screen"); return "screen" }
        override suspend fun tapText(text: String): String { calls.add("tap_text"); return "tapped" }
        override suspend fun tapXy(x: Int, y: Int): String { calls.add("tap_xy"); return "tapped" }
        override suspend fun swipe(direction: String): String { calls.add("swipe"); return "swiped" }
        override suspend fun back(): String { calls.add("back"); return "back" }
        override suspend fun home(): String { calls.add("home"); return "home" }
        override suspend fun recents(): String { calls.add("recents"); return "recents" }
        override suspend fun openApp(name: String): String { calls.add("open_app"); return "opened" }
    }
}
