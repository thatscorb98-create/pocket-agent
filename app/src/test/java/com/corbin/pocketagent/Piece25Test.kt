package com.corbin.pocketagent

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
import java.util.TimeZone

/** Piece 25: timers/alarms/reminders pure rules and team-helper retry rules. */
class Piece25Test {
    private val utc: TimeZone = TimeZone.getTimeZone("UTC")

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int = 0): Long {
        val c = Calendar.getInstance(utc)
        c.clear()
        c.set(y, mo - 1, d, h, mi, s)
        return c.timeInMillis
    }

    private fun local(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int = 0): Pair<Int, Int> {
        val c = Calendar.getInstance(TimeZone.getDefault())
        c.clear()
        c.set(y, mo - 1, d, h, mi, s)
        return c.get(Calendar.HOUR_OF_DAY) to c.get(Calendar.MINUTE)
    }

    private fun ok(raw: String, now: Long): TimerParse.Ok {
        val p = TimerRules.parseWhen(raw, now, utc)
        assertTrue("expected ok for '$raw' but got $p", p is TimerParse.Ok)
        return p as TimerParse.Ok
    }

    private fun err(raw: String, now: Long): String {
        val p = TimerRules.parseWhen(raw, now, utc)
        assertTrue("expected error for '$raw' but got $p", p is TimerParse.Error)
        return (p as TimerParse.Error).message
    }

    // ---- Alarm parsing and next-fire ----

    @Test
    fun inMinutesIsOneShot() {
        val now = at(2026, 12, 26, 10, 0)
        val p = ok("in 20 minutes", now)
        assertEquals("once", p.kind)
        assertEquals(now + 20 * 60_000L, p.fireAt)
        assertEquals("in 20 minutes", p.normalized)
        assertEquals(p.fireAt, TimerRules.nextFire(p.kind, now, p.fireAt, p.intervalMinutes, p.hour, p.minute, p.dayOfWeek, utc))
    }

    @Test
    fun atTimeIsNextOccurrenceTodayOrTomorrow() {
        val morning = at(2026, 12, 26, 10, 0)
        val p = ok("at 3pm", morning)
        assertEquals("once", p.kind)
        assertEquals(at(2026, 12, 26, 15, 0), p.fireAt)
        val evening = at(2026, 12, 26, 16, 0)
        val q = ok("at 3pm", evening)
        assertEquals(at(2026, 12, 27, 15, 0), q.fireAt)
        val r = ok("at 15:30", evening)
        assertEquals(at(2026, 12, 27, 15, 30), r.fireAt)
    }

    @Test
    fun todayTomorrowAndExactDate() {
        val now = at(2026, 12, 26, 10, 0)
        assertEquals(at(2026, 12, 26, 18, 45), ok("today 18:45", now).fireAt)
        assertEquals(at(2026, 12, 27, 8, 0), ok("tomorrow at 8am", now).fireAt)
        assertEquals(at(2026, 12, 31, 23, 59), ok("2026-12-31 23:59", now).fireAt)
        assertTrue(err("today 09:00", now).contains("already passed"))
        assertTrue(err("2026-12-25 09:00", now).contains("already passed"))
        assertTrue(err("tomorrow at 25:00", now).contains("not valid"))
        assertTrue(err("whenever", now).contains("could not read"))
    }

    @Test
    fun repeatingSchedulesParse() {
        val now = at(2026, 12, 26, 10, 0)
        val daily = ok("daily at 8am", now)
        assertEquals("daily", daily.kind)
        assertEquals(8, daily.hour); assertEquals(0, daily.minute)
        assertEquals(at(2026, 12, 27, 8, 0), TimerRules.nextFire("daily", now, 0, 0, 8, 0, 0, utc))

        val weekdays = ok("weekdays at 8am", now)
        assertEquals("weekdays", weekdays.kind)
        val nextWeekday = TimerRules.nextFire("weekdays", now, 0, 0, 8, 0, 0, utc)
        assertTrue(nextWeekday > now)
        val c = Calendar.getInstance(utc).apply { timeInMillis = nextWeekday }
        assertTrue(c.get(Calendar.DAY_OF_WEEK) !in setOf(Calendar.SATURDAY, Calendar.SUNDAY))
        assertEquals(8, c.get(Calendar.HOUR_OF_DAY))

        val weekly = ok("every monday at 9:00", now)
        assertEquals("weekly", weekly.kind)
        assertEquals(1, weekly.dayOfWeek)
        val nextMonday = TimerRules.nextFire("weekly", now, 0, 0, 9, 0, 1, utc)
        val mc = Calendar.getInstance(utc).apply { timeInMillis = nextMonday }
        assertEquals(Calendar.MONDAY, mc.get(Calendar.DAY_OF_WEEK))
        assertEquals(9, mc.get(Calendar.HOUR_OF_DAY))

        val minutes = ok("every 30 minutes", now)
        assertEquals("minutes", minutes.kind)
        assertEquals(30L, minutes.intervalMinutes)
        assertEquals(now + 30 * 60_000L, TimerRules.nextFire("minutes", now, 0, 30, 0, 0, 0, utc))
    }

    @Test
    fun everyTenMinutesIsRefusedWithMinimumFifteen() {
        val now = at(2026, 12, 26, 10, 0)
        val msg = err("every 10 minutes", now)
        assertTrue(msg.contains("15 minutes"))
        assertEquals(45L, ok("every 45 minutes", now).intervalMinutes)
        assertTrue(err("every 8 days", now).contains("could not read"))
        assertTrue(err("every 100000 minutes", now).contains("7 days"))
    }

    // ---- Scheduling and storage rules ----

    private class FakeStore : TimerStore {
        val map = LinkedHashMap<Long, TimerItem>()
        var seq = 0L
        override fun timers(): List<TimerItem> = map.values.sortedBy { it.id }
        override fun timer(id: Long): TimerItem? = map[id]
        override fun addTimer(t: TimerItem): Long { val id = ++seq; map[id] = t.copy(id = id); return id }
        override fun updateTimer(t: TimerItem) { map[t.id] = t }
        override fun setTimerEnabled(id: Long, enabled: Boolean) { map[id]?.let { map[id] = it.copy(enabled = enabled) } }
        override fun updateTimerNext(id: Long, nextFireAt: Long) { map[id]?.let { map[id] = it.copy(nextFireAt = nextFireAt) } }
        override fun markTimerFired(id: Long, at: Long) { map[id]?.let { map[id] = it.copy(lastFiredAt = at) } }
        override fun deleteTimer(id: Long) { map.remove(id) }
    }

    private class FakeOps(val exactAllowed: Boolean = true) : TimerScheduleOps {
        val once = mutableListOf<Pair<Long, Long>>()
        val repeat = mutableListOf<Pair<Long, Long>>()
        val cancelled = mutableListOf<Long>()
        override fun scheduleOnce(timerId: Long, at: Long): String {
            once.add(timerId to at)
            return if (exactAllowed) "" else TimerAlarmOps.INEXACT_NOTE
        }
        override fun scheduleRepeat(timerId: Long, at: Long) { repeat.add(timerId to at) }
        override fun cancel(timerId: Long) { cancelled.add(timerId) }
    }

    @Test
    fun schedulerSavesOneShotAndConfirmsInPlainWords() {
        val store = FakeStore()
        val ops = FakeOps()
        val now = at(2026, 12, 26, 10, 0)
        val s = TimerScheduler(store, ops, clock = { now }, zone = utc)
        val r = s.add("in 1 minute", "call the lawyer")
        assertTrue(r, r.startsWith("Timer #1 set: call the lawyer"))
        assertTrue(r.contains("10:01"))
        assertEquals(1, store.timers().size)
        val t = store.timers().first()
        assertEquals("once", t.kind)
        assertEquals(now + 60_000L, t.fireAt)
        assertEquals(now + 60_000L, t.nextFireAt)
        assertEquals(listOf(1L to now + 60_000L), ops.once)
        assertTrue(s.list().contains("#1 call the lawyer"))
    }

    @Test
    fun schedulerAddsInexactNoteWhenExactAlarmsAreOff() {
        val store = FakeStore()
        val ops = FakeOps(exactAllowed = false)
        val s = TimerScheduler(store, ops, clock = { at(2026, 12, 26, 10, 0) }, zone = utc)
        val r = s.add("in 1 minute", "check the oven")
        assertTrue(r.contains("Timer #1 set"))
        assertTrue(r.contains("may arrive a few minutes late"))
        assertEquals(1, ops.once.size)
    }

    @Test
    fun repeatTimerPauseResumeDeleteAndTestNow() {
        val store = FakeStore()
        val ops = FakeOps()
        val now = at(2026, 12, 26, 10, 0)
        var tested: TimerItem? = null
        val s = TimerScheduler(store, ops, clock = { now }, zone = utc, notifyNow = { tested = it; true })
        val r = s.add("daily at 8am", "morning mail check")
        assertTrue(r.contains("Timer #1 set: morning mail check"))
        assertTrue(r.contains("every day at 08:00"))
        assertEquals(1, ops.repeat.size)
        val t = store.timer(1)!!
        assertTrue(s.pause(t).contains("Paused timer #1"))
        assertFalse(store.timer(1)!!.enabled)
        assertTrue(ops.cancelled.contains(1L))
        assertTrue(s.resume(store.timer(1)!!).contains("Resumed timer #1"))
        assertTrue(store.timer(1)!!.enabled)
        assertTrue(s.testNow(store.timer(1)!!).contains("Test notification posted"))
        assertNotNull(tested)
        assertTrue(s.cancel("1").contains("Cancelled timer #1"))
        assertTrue(store.timers().isEmpty())
        assertTrue(s.list().contains("No timers set"))
        assertTrue(s.cancel("77").startsWith("Error"))
    }

    @Test
    fun abliteratedModeRefusesTimersAndSavesNothing() {
        val store = FakeStore()
        val ops = FakeOps()
        val s = TimerScheduler(store, ops, clock = { at(2026, 12, 26, 10, 0) }, zone = utc, abliterated = { true })
        val r = s.add("in 5 minutes", "secret reminder")
        assertTrue(r.startsWith("Not saved: Abliterated mode never sets timers."))
        assertTrue(store.timers().isEmpty())
        assertTrue(ops.once.isEmpty() && ops.repeat.isEmpty())
        assertTrue(s.list().contains("No timers set"))
        assertTrue(s.testNow(TimerItem(1, "x", "in 5 minutes", "once", fireAt = 1, nextFireAt = 1)).startsWith("Abliterated mode"))
    }

    @Test
    fun toolRunnerRefusesSetTimerInAbliteratedMode() = runBlocking {
        val root = Files.createTempDirectory("rook-timer-test").toFile()
        val files = FileStore(File(root, "docs"), File(root, "tmp")) { true }
        val memory = MemoryService(InMemoryBackend(), incognito = { true })
        var addCalls = 0
        val fake = object : TimerOps {
            override suspend fun add(whenText: String, what: String): String { addCalls++; return "should not happen" }
            override suspend fun list(): String = "No timers set."
            override suspend fun cancel(arg: String): String = "should not happen"
        }
        val tools = ToolRunner(memory, files, timers = fake)
        val r = tools.run(ToolCall("set_timer", JSONObject("""{"when":"at 3pm","what":"call the lawyer"}""")))
        assertFalse(r.ok)
        assertTrue(r.text.startsWith("Not saved: Abliterated mode never sets timers."))
        assertEquals(0, addCalls)
        val c = tools.run(ToolCall("cancel_timer", JSONObject("""{"id":3}""")))
        assertFalse(c.ok)
        assertTrue(c.text.contains("Abliterated mode"))
    }

    @Test
    fun toolRunnerSetListCancelTimerInNormalMode() = runBlocking {
        val root = Files.createTempDirectory("rook-timer-test").toFile()
        val files = FileStore(File(root, "docs"), File(root, "tmp")) { false }
        val memory = MemoryService(InMemoryBackend())
        val fake = object : TimerOps {
            val calls = mutableListOf<String>()
            override suspend fun add(whenText: String, what: String): String { calls.add("add:$whenText:$what"); return "Timer #1 set: $what (once at 15:00)." }
            override suspend fun list(): String { calls.add("list"); return "#1 call the lawyer" }
            override suspend fun cancel(arg: String): String { calls.add("cancel:$arg"); return "Cancelled timer #$arg." }
        }
        val tools = ToolRunner(memory, files, timers = fake)
        val a = tools.run(ToolCall("set_timer", JSONObject("""{"when":"at 3pm","what":"call the lawyer"}""")))
        assertTrue(a.ok)
        assertTrue(a.text.contains("Timer #1 set: call the lawyer"))
        assertTrue(tools.run(ToolCall("list_timers", JSONObject("{}"))).ok)
        val c = tools.run(ToolCall("cancel_timer", JSONObject("""{"id":1}""")))
        assertTrue(c.ok)
        assertEquals(listOf("add:at 3pm:call the lawyer", "list", "cancel:1"), fake.calls)
        val bad = tools.run(ToolCall("cancel_timer", JSONObject("{}")))
        assertFalse(bad.ok)
    }

    // ---- Firing and reboot re-register ----

    @Test
    fun oneShotFiresOnceThenIsGoneAndRepeatReschedules() {
        val store = FakeStore()
        val ops = FakeOps()
        val now = at(2026, 12, 26, 10, 0)
        val oneId = store.addTimer(TimerItem(0, "call the lawyer", "in 1 minute", "once", fireAt = now, nextFireAt = now, createdAt = now - 60_000))
        val fireTime = now
        assertEquals("fired once", TimerFiring.onFire(store, ops, oneId, fireTime, utc))
        assertTrue(store.timer(oneId) == null)
        assertEquals("gone", TimerFiring.onFire(store, ops, oneId, fireTime, utc))
        assertEquals(listOf(oneId), ops.cancelled)

        val dailyId = store.addTimer(TimerItem(0, "morning mail", "daily at 8am", "daily", hour = 8, minute = 0, nextFireAt = at(2026, 12, 26, 10, 0), createdAt = now - 1000))
        assertEquals("fired, next ${at(2026, 12, 27, 8, 0)}", TimerFiring.onFire(store, ops, dailyId, fireTime, utc))
        assertEquals(at(2026, 12, 27, 8, 0), store.timer(dailyId)!!.nextFireAt)
        assertEquals(dailyId to at(2026, 12, 27, 8, 0), ops.repeat.last())

        // Abliterated never fires or deletes a saved timer.
        val quietId = store.addTimer(TimerItem(0, "x", "in 1 minute", "once", fireAt = now, nextFireAt = now))
        assertEquals("abliterated", TimerFiring.onFire(store, ops, quietId, fireTime, utc, abliterated = true))
        assertNotNull(store.timer(quietId))
    }

    @Test
    fun rebootRearmReRegistersActiveTimersOnly() {
        val now = at(2026, 12, 26, 10, 0)
        val overdueOnce = TimerItem(1, "late one", "in 1 minute", "once", fireAt = now - 600_000, nextFireAt = now - 600_000, createdAt = now - 700_000)
        val futureOnce = TimerItem(2, "later one", "in 20 minutes", "once", fireAt = now + 600_000, nextFireAt = now + 600_000, createdAt = now)
        val overdueDaily = TimerItem(3, "daily eight", "daily at 8am", "daily", hour = 8, minute = 0, nextFireAt = now - 3_600_000, createdAt = now - 86_400_000)
        val paused = TimerItem(4, "paused", "daily at 8am", "daily", hour = 8, minute = 0, nextFireAt = 0, enabled = false, createdAt = now)
        val plan = TimerRules.rearm(listOf(overdueOnce, futureOnce, overdueDaily, paused), now, utc)
        assertEquals(3, plan.size)
        assertFalse(plan.any { it.id == paused.id })
        val once1 = plan.first { it.id == 1L }
        assertTrue(once1.fireAt > now)
        assertEquals(once1.fireAt, once1.nextFireAt)
        val once2 = plan.first { it.id == 2L }
        assertEquals(now + 600_000, once2.nextFireAt)
        val daily = plan.first { it.id == 3L }
        assertEquals(at(2026, 12, 27, 8, 0), daily.nextFireAt)

        // Boot re-arm of the real scheduler registers every active timer again.
        val store = FakeStore()
        val ops = FakeOps()
        overdueDaily.let { store.addTimer(it.copy(id = 0)) }
        futureOnce.let { store.addTimer(it.copy(id = 0)) }
        val storedPaused = store.addTimer(paused.copy(id = 0))
        store.setTimerEnabled(storedPaused, false)
        TimerScheduler(store, ops, clock = { now }, zone = utc).rearmAll()
        assertEquals(1, ops.once.size)
        assertEquals(1, ops.repeat.size)
        assertTrue(ops.once.first().second == now + 600_000)
    }

    // ---- Team-helper retry rules ----

    @Test
    fun smallerBriefKeepsOneRealArticleAndDropsSearchPages() {
        val withUrl = TeamRules.smallerBrief("Research how to make an Instagram account blow up. Start at https://www.instagram.com/ and read what you find.", listOf("https://www.instagram.com/"))
        assertTrue(withUrl.contains("DIFFERENT search query"))
        assertTrue(withUrl.contains("https://www.instagram.com/"))
        assertTrue(withUrl.contains("cookie wall"))
        val withSearch = TeamRules.smallerBrief("Research Instagram growth using https://www.google.com/search?q=instagram+growth and report")
        assertTrue(withSearch.contains("DIFFERENT search query"))
        assertFalse(withSearch.contains("google.com/search"))
        assertTrue(TeamRules.isSearchUrl("https://www.google.com/search?q=x"))
        assertTrue(TeamRules.isSearchUrl("https://www.bing.com/search?q=x"))
        assertTrue(TeamRules.isSearchUrl("https://duckduckgo.com/?q=x"))
        assertFalse(TeamRules.isSearchUrl("https://www.instagram.com/p/abc/"))
    }

    @Test
    fun shouldRetryOnlyOnceForFailureKinds() {
        assertTrue(TeamRules.shouldRetry(1, null))
        assertTrue(TeamRules.shouldRetry(1, "Error: timeout"))
        assertTrue(TeamRules.shouldRetry(1, "UNSOURCED HELPER RESULT (no real page quote): x"))
        assertTrue(TeamRules.shouldRetry(1, "I stopped after the time limit of 50 s. What I found so far: x"))
        assertTrue(TeamRules.shouldRetry(1, "", threw = true))
        assertFalse(TeamRules.shouldRetry(1, "Good sourced result with https://example.com/ unique words here."))
        assertFalse(TeamRules.shouldRetry(2, null))
        assertFalse(TeamRules.shouldRetry(2, "Error: again"))
    }

    @Test
    fun helperMakesOneRetryWithSmallerBriefAfterUnsourcedResult() = runBlocking {
        val briefs = mutableListOf<String>()
        var team: AgentTeam? = null
        team = AgentTeam(
            scope = this,
            memory = MemoryService(InMemoryBackend()),
            isNormal = true,
            runHelper = { _, brief, _ ->
                briefs.add(brief)
                if (briefs.size == 1) "UNSOURCED HELPER RESULT (no real page quote): guessed from memory"
                else "Sourced finding: Instagram reels get more reach when shared. Source: https://about.instagram.com/blog/example"
            }
        )
        val t = team!!
        t.spawn("main", 0, "research1", "Research Instagram growth with https://about.instagram.com/ and report")
        val inbox = t.readInbox("main", 4000)
        assertTrue(inbox, inbox.contains("Helper 'research1' finished after a retry with a different query"))
        assertTrue(inbox.contains("Sourced finding"))
        assertEquals(2, briefs.size)
        assertTrue(briefs[1].contains("DIFFERENT search query"))
        assertTrue(briefs[1].contains("Retry attempt 2"))
        assertFalse(briefs[1].contains("about.instagram.com/blog/example"))
    }

    @Test
    fun helperPromptForbidsSearchPagesAsSources() {
        val p = AgentPrompt.helperPrompt("research1", "Research Instagram growth", 1)
        assertTrue(p.contains("WORKING SEARCH ROUTE"))
        assertTrue(p.contains("web_search FIRST"))
        assertTrue(p.contains("skip it AT ONCE"))
        assertTrue(p.contains("No URL, no accepted answer"))
        assertTrue(p.contains("Return early"))
    }
}
