package com.corbin.pocketagent

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

class FeaturesV140Test {
    private val utc: TimeZone = TimeZone.getTimeZone("UTC")

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long {
        val c = Calendar.getInstance(utc, Locale.US)
        c.clear(); c.set(y, mo - 1, d, h, mi, 0)
        return c.timeInMillis
    }

    // ---- scheduling maths ----

    @Test
    fun fiveMinuteFloorIsEnforcedForRepeatingRoutines() {
        assertNotNull(RoutineRules.validate("A", "do it", "MINUTES", 4, 9, 0, "", ""))
        assertNull(RoutineRules.validate("A", "do it", "MINUTES", 5, 9, 0, "", ""))
        val now = at(2026, 6, 1, 10, 0)
        assertEquals(now + 5 * 60_000L, RoutineRules.nextRun("MINUTES", now, 1, 0, 0, utc))
        assertEquals(now + 20 * 60_000L, RoutineRules.nextRun("MINUTES", now, 20, 0, 0, utc))
        assertEquals(now + 60 * 60_000L, RoutineRules.nextRun("HOURLY", now, 0, 0, 0, utc))
    }

    @Test
    fun dailyRunsTodayIfTimeAheadElseTomorrow() {
        val morning = at(2026, 6, 1, 7, 0)
        assertEquals(at(2026, 6, 1, 8, 30), RoutineRules.nextRun("DAILY", morning, 0, 8, 30, utc))
        val evening = at(2026, 6, 1, 9, 0)
        assertEquals(at(2026, 6, 2, 8, 30), RoutineRules.nextRun("DAILY", evening, 0, 8, 30, utc))
    }

    @Test
    fun weekdayRunsSkipSaturdayAndSunday() {
        // Friday June 5 2026, 09:00 -> next weekday 08:00 is Monday June 8.
        val friday = at(2026, 6, 5, 9, 0)
        assertEquals(at(2026, 6, 8, 8, 0), RoutineRules.nextRun("WEEKDAYS", friday, 0, 8, 0, utc))
        // Monday 07:00 -> same day 08:00.
        assertEquals(at(2026, 6, 8, 8, 0), RoutineRules.nextRun("WEEKDAYS", at(2026, 6, 8, 7, 0), 0, 8, 0, utc))
    }

    @Test
    fun delayedRunIsMarkedLateAndOnTimeIsNot() {
        val due = at(2026, 6, 1, 8, 0)
        assertTrue(RoutineRules.isLate(due, due + 10 * 60_000L))
        assertFalse(RoutineRules.isLate(due, due + 30_000L))
    }

    // ---- trigger guard and watch limit ----

    @Test
    fun triggerGuardBlocksSecondFireInsideTenMinutes() {
        val now = at(2026, 6, 1, 12, 0)
        assertTrue(RoutineRules.allowTrigger(0, now))
        assertTrue(RoutineRules.allowTrigger(now - 10 * 60_000L, now))
        assertFalse(RoutineRules.allowTrigger(now - 9 * 60_000L, now))
        assertFalse(RoutineRules.allowTrigger(now - 60_000L, now))
    }

    @Test
    fun watchLimitIsFiveAndWatchMinimumIsFifteenMinutes() {
        val watches = (1..5).map { Routine(id = it.toLong(), name = "W$it", what = "check", trigger = "WATCH", everyMinutes = 15, watchUrl = "https://example.com/$it") }
        val err = RoutineRules.validate("W6", "check", "WATCH", 15, 0, 0, "", "https://example.com/6", watches)
        assertTrue(err!!.contains("at most 5"))
        val short = RoutineRules.validate("W1", "check", "WATCH", 10, 0, 0, "", "https://example.com/1", emptyList())
        assertTrue(short!!.contains("15 minutes"))
        assertNull(RoutineRules.validate("W1", "check", "WATCH", 15, 0, 0, "", "https://example.com/1", emptyList()))
    }

    @Test
    fun gmailRoutineStaysOffWhenGmailIsNotConnected() = runBlocking {
        val store = FakeRoutineStore()
        val sched = RoutineScheduler(store, FakeWork(), clock = { 1_000_000L }, zone = utc, gmailReady = { false })
        val msg = sched.save(Routine(0, "Mail", "summarise", "GMAIL", filter = "from:boss@example.com"))
        assertTrue(msg.contains("Gmail is not connected"))
        assertTrue(msg.contains("stays off"))
        assertFalse(msg.contains("\n"))
        assertTrue(store.routines().isEmpty())
    }

    // ---- pause/resume/delete/run now ----

    @Test
    fun pauseCancelsWorkResumeSchedulesAgain() = runBlocking {
        val store = FakeRoutineStore()
        val work = FakeWork()
        var now = 1_000_000L
        val sched = RoutineScheduler(store, work, clock = { now }, zone = utc)
        sched.save(Routine(0, "Check", "look at it", "MINUTES", everyMinutes = 5))
        val r = store.routines().single()
        assertTrue(r.enabled)
        assertTrue(work.once.containsKey("routine_${r.id}"))
        assertTrue(sched.pause(r).startsWith("Paused"))
        assertFalse(store.routines().single().enabled)
        assertTrue(work.cancelled.contains("routine_${r.id}"))
        assertFalse(work.once.containsKey("routine_${r.id}"))
        now += 60_000L
        assertTrue(sched.resume(r).startsWith("Resumed"))
        val after = store.routines().single()
        assertTrue(after.enabled)
        assertEquals(now + 5 * 60_000L, after.nextRunAt)
        assertTrue(work.once.containsKey("routine_${after.id}"))
        assertTrue(sched.delete(after).startsWith("Deleted"))
        assertTrue(store.routines().isEmpty())
    }

    @Test
    fun noFiveJobCapAndWarningAppearsOverTenActive() = runBlocking {
        val store = FakeRoutineStore()
        val work = FakeWork()
        val sched = RoutineScheduler(store, work, clock = { 1_000_000L }, zone = utc)
        for (i in 1..11) {
            val msg = sched.save(Routine(0, "R$i", "do $i", "MINUTES", everyMinutes = 5))
            assertTrue(msg.startsWith("Saved routine"))
            if (i > 10) assertTrue(msg.contains("More than 10 routines are on"))
            else assertFalse(msg.contains("More than 10"))
        }
        assertEquals(11, store.routines().size)
        assertEquals(11, work.once.size)
    }

    // ---- run writes into the bot's own chat ----

    @Test
    fun runWritesNormalTurnIntoBotChatAndHistoryRow() = runBlocking {
        val store = FakeRoutineStore()
        val work = FakeWork()
        val now = 2_000_000L
        val sched = RoutineScheduler(store, work, clock = { now }, zone = utc)
        sched.save(Routine(0, "News", "tell me the news", "MINUTES", everyMinutes = 5, botId = 7))
        val r = store.routines().single()
        val engine = RoutineEngine(store, work, clock = { now + 5 * 60_000L }, zone = utc, runModel = { "All quiet today." })
        val out = engine.execute(r.id, now = now + 5 * 60_000L)
        assertTrue((out as RoutineEngine.Outcome.Done).ran)
        val msgs = store.recentMessagesForBot(7, 10)
        assertEquals(2, msgs.size)
        assertEquals("user", msgs[0].role)
        assertTrue(msgs[0].content.contains("News"))
        assertEquals("assistant", msgs[1].role)
        assertTrue(msgs[1].content.contains("All quiet today."))
        val run = store.routineRuns(20).single()
        assertEquals("All quiet today.", run.result)
        assertEquals(7L, run.botId)
        assertFalse(run.late)
        assertNotNull(work.once["routine_${r.id}"])
        // Durable turn in the bot's memory as well
        assertEquals(2, store.recentMessagesForBot(7, 40).size)
    }

    @Test
    fun watchFiresOnlyAfterARealChangeAndPostsOneLine() = runBlocking {
        val store = FakeRoutineStore()
        val work = FakeWork()
        var now = 3_000_000L
        val sched = RoutineScheduler(store, work, clock = { now }, zone = utc)
        sched.save(Routine(0, "Page", "summarise", "WATCH", everyMinutes = 15, watchUrl = "https://example.com/p", watchNeedle = "Price"))
        val r = store.routines().single()
        var page = "Price: 10"
        val engine = RoutineEngine(store, work, clock = { now }, zone = utc, runModel = { "Price went up." }, watchFetch = { PageInfo("https://example.com/p", "", page, null) })
        // First look is only a baseline.
        var out = engine.execute(r.id, now = now) as RoutineEngine.Outcome.Done
        assertFalse(out.ran)
        assertTrue(store.routineRuns(20).isEmpty())
        // No change: no fire.
        now += 15 * 60_000L
        out = engine.execute(r.id, now = now) as RoutineEngine.Outcome.Done
        assertFalse(out.ran)
        // Real change: fire once with one trigger line + one turn.
        page = "Price: 12"
        now += 15 * 60_000L
        out = engine.execute(r.id, now = now) as RoutineEngine.Outcome.Done
        assertTrue(out.ran)
        val msgs = store.recentMessagesForBot(1, 10)
        assertEquals(3, msgs.size)
        assertTrue(msgs[0].content.startsWith("Trigger:"))
        assertTrue(msgs[0].content.contains("fired"))
        assertEquals(1, store.routineRuns(20).size)
        assertEquals("Price: 12", store.routines().single().lastSnapshot)
        // Immediately changed again inside 10 minutes: guard blocks.
        page = "Price: 13"
        out = engine.execute(r.id, force = false, now = now + 60_000L) as RoutineEngine.Outcome.Done
        assertFalse(out.ran)
        assertEquals(1, store.routineRuns(20).size)
    }

    // ---- suggestions ----

    @Test
    fun suggestionAtMostOnePerDayAndNoneInAbliterated() {
        val store = FakeRoutineStore()
        val now = at(2026, 6, 1, 12, 0)
        // Repeated request three times.
        store.addBotMessage(1, "user", "check the chess news please", now - 3000)
        store.addBotMessage(1, "user", "check the chess news please", now - 2000)
        store.addBotMessage(1, "user", "check the chess news please", now - 1000)
        assertNull(SuggestionRules.pick(store, 1, now, abliterated = true))
        val first = SuggestionRules.pick(store, 1, now)
        assertNotNull(first)
        assertTrue(first!!.text.contains("3 times"))
        assertTrue(first.text.contains("\n").not())
        assertTrue(first.payload.contains("DAILY"))
        store.addSuggestion(Suggestion(0, first.text, first.kind, first.payload, "pending", now))
        // Same day: no second suggestion.
        assertNull(SuggestionRules.pick(store, 1, now + 60_000L))
        // Next day: allowed again.
        assertNotNull(SuggestionRules.pick(store, 1, now + 24 * 60 * 60_000L))
    }

    @Test
    fun failingRoutineTwiceProducesSuggestion() {
        val store = FakeRoutineStore()
        val now = at(2026, 6, 1, 12, 0)
        val id = store.addRoutine(Routine(0, "Broken", "do it", "MINUTES", everyMinutes = 5))
        store.addRoutineRun(RoutineRun(0, id, "Broken", 1, now - 2000, now - 1000, false, "", "Error: model failed", false))
        store.addRoutineRun(RoutineRun(0, id, "Broken", 1, now - 4000, now - 3000, false, "", "Error: timeout", false))
        val d = SuggestionRules.pick(store, 1, now)
        assertNotNull(d)
        assertTrue(d!!.text.contains("Broken"))
        assertTrue(d.text.contains("failed twice"))
        assertTrue(d.payload.contains("do it"))
    }

    // ---- Abliterated ----

    @Test
    fun abliteratedRunsNothingSavesNothingAndWaitsForNormal() = runBlocking {
        val store = FakeRoutineStore()
        val work = FakeWork()
        var now = 4_000_000L
        val sched = RoutineScheduler(store, work, clock = { now }, zone = utc)
        sched.save(Routine(0, "Quiet", "do it", "MINUTES", everyMinutes = 5))
        val r = store.routines().single()
        var modelCalls = 0
        val engine = RoutineEngine(store, work, clock = { now + 5 * 60_000L }, zone = utc, abliterated = { true }, runModel = { modelCalls++; "should not run" })
        val due = now + 5 * 60_000L
        val out = engine.execute(r.id, now = due)
        assertTrue(out is RoutineEngine.Outcome.Waiting)
        assertEquals(0, modelCalls)
        assertTrue(store.routineRuns(20).isEmpty())
        assertTrue(store.recentMessagesForBot(1, 20).isEmpty())
        // Nothing was saved: still one routine, unchanged.
        assertEquals(1, store.routines().size)
        assertEquals(r.nextRunAt, store.routines().single().nextRunAt)
        // Scheduler refuses writes while Abliterated is on.
        val blocked = RoutineScheduler(store, work, clock = { due }, zone = utc, abliterated = { true })
        assertTrue(blocked.save(Routine(0, "New", "x", "MINUTES", everyMinutes = 5)).startsWith("Not saved: Abliterated"))
        assertTrue(store.routines().none { it.name == "New" })
        // Later in Normal, the waiting routine runs and is marked late with the real time.
        val normal = RoutineEngine(store, work, clock = { due + 30 * 60_000L }, zone = utc, runModel = { modelCalls++; "Ran later." })
        val ok = normal.execute(r.id, now = due + 30 * 60_000L) as RoutineEngine.Outcome.Done
        assertTrue(ok.ran)
        assertEquals(1, modelCalls)
        val run = store.routineRuns(20).single()
        assertTrue(run.late)
        assertEquals(due + 30 * 60_000L, run.ranAt)
        assertEquals(due, run.scheduledAt)
    }
}

class FakeWork : RoutineWorkOps {
    val once = linkedMapOf<String, Pair<Long, Long>>()
    val cancelled = mutableSetOf<String>()
    override fun enqueueOnce(uniqueName: String, routineId: Long, delayMs: Long, force: Boolean) {
        once[uniqueName] = routineId to delayMs
        cancelled.remove(uniqueName)
    }
    override fun cancel(uniqueName: String) {
        cancelled.add(uniqueName)
        once.remove(uniqueName)
    }
}

class FakeRoutineStore : RoutineStore {
    private val rs = mutableListOf<Routine>()
    private val runs = mutableListOf<RoutineRun>()
    private val sugs = mutableListOf<Suggestion>()
    private val msgs = mutableListOf<Triple<Long, String, String>>()
    private val opens = mutableListOf<Pair<String, Long>>()
    private var nextId = 1L
    private var nextRunId = 1L

    override fun routines(): List<Routine> = rs.toList()
    override fun routine(id: Long): Routine? = rs.firstOrNull { it.id == id }
    override fun addRoutine(r: Routine): Long {
        val id = if (r.id > 0) r.id else nextId++
        rs.removeAll { it.id == id }
        rs.add(r.copy(id = id))
        return id
    }
    override fun updateRoutine(r: Routine) { rs.removeAll { it.id == r.id }; rs.add(r) }
    override fun deleteRoutine(id: Long) { rs.removeAll { it.id == id }; runs.removeAll { it.routineId == id } }
    override fun setRoutineEnabled(id: Long, enabled: Boolean) { replace(id) { it.copy(enabled = enabled) } }
    override fun updateRoutineNext(id: Long, nextRunAt: Long) { replace(id) { it.copy(nextRunAt = nextRunAt) } }
    override fun setRoutineSnapshot(id: Long, snapshot: String) { replace(id) { it.copy(lastSnapshot = snapshot) } }
    override fun setRoutineTriggerAt(id: Long, at: Long) { replace(id) { it.copy(lastTriggerAt = at) } }
    private fun replace(id: Long, f: (Routine) -> Routine) {
        val i = rs.indexOfFirst { it.id == id }
        if (i >= 0) rs[i] = f(rs[i])
    }
    override fun addRoutineRun(run: RoutineRun): Long {
        val id = nextRunId++
        runs.add(run.copy(id = id))
        return id
    }
    override fun routineRuns(limit: Int): List<RoutineRun> = runs.sortedWith(compareByDescending<RoutineRun> { it.ranAt }.thenByDescending { it.id }).take(limit)
    override fun routineRunsFor(routineId: Long, limit: Int): List<RoutineRun> = routineRuns(limit).filter { it.routineId == routineId }
    override fun unshownRoutineRuns(): List<RoutineRun> = runs.filter { !it.shown }.sortedBy { it.id }
    override fun markRoutineRunShown(id: Long) { val i = runs.indexOfFirst { it.id == id }; if (i >= 0) runs[i] = runs[i].copy(shown = true) }
    override fun markRoutineRunsShownForBot(botId: Long) { for (i in runs.indices) if (runs[i].botId == botId) runs[i] = runs[i].copy(shown = true) }
    override fun suggestions(): List<Suggestion> = sugs.sortedByDescending { it.id }
    override fun addSuggestion(s: Suggestion): Long {
        val id = nextId++
        sugs.add(s.copy(id = id))
        return id
    }
    override fun setSuggestionStatus(id: Long, status: String) { val i = sugs.indexOfFirst { it.id == id }; if (i >= 0) sugs[i] = sugs[i].copy(status = status) }
    override fun suggestionMadeSince(since: Long): Boolean = sugs.any { it.createdAt >= since }
    override fun recentUserTexts(botId: Long, limit: Int): List<String> = msgs.filter { it.first == botId && it.second == "user" }.map { it.third }.takeLast(limit)
    override fun openTasksForBot(botId: Long): List<TaskItem> = emptyList()
    override fun recordFileOpen(name: String, at: Long) { opens.add(name to at) }
    override fun fileOpenCount(name: String, since: Long): Int = opens.count { it.first == name && it.second >= since }
    override fun botName(id: Long): String = if (id == 1L) "Rook" else "Bot $id"
    override fun addBotMessage(botId: Long, role: String, content: String, at: Long) { msgs.add(Triple(botId, role, content)) }
    override fun recentMessagesForBot(botId: Long, limit: Int): List<ChatMessage> = msgs.filter { it.first == botId }.takeLast(limit).map { ChatMessage(it.second, it.third) }
}
