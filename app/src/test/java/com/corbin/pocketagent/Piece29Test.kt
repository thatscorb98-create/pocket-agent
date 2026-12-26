package com.corbin.pocketagent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Piece29Test {
    private fun ts(year: Int, month: Int, day: Int, hour: Int = 10, min: Int = 0): Long =
        java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, month - 1, day, hour, min, 0)
        }.timeInMillis

    @Test
    fun emptyWorkspaceShowsRealZerosAndDashesWithReasons() {
        val ws = LrwRules.defaultWorkspace(ts(2026, 12, 26))
        val d = DashboardRules.build(ws, ts(2026, 12, 26))
        val m = d.getJSONObject("money")
        assertEquals(0L, m.getLong("earnedCents"))
        assertEquals(0L, m.getLong("pendingCents"))
        assertEquals(0L, m.getLong("thisMonthCents"))
        assertEquals(0L, m.getLong("lastMonthCents"))
        assertTrue(m.isNull("avgPerDealCents"))
        assertEquals("No closed deals yet.", m.getString("avgPerDealReason"))
        assertEquals("No Stripe payments yet. $0.00 is real.", m.getString("note"))

        val f = d.getJSONObject("funnel")
        assertEquals(0, f.getInt("leads"))
        assertEquals(0, f.getInt("demos"))
        assertEquals(0, f.getInt("drafts"))
        assertEquals(0, f.getInt("sent"))
        assertTrue(f.isNull("replies"))
        assertTrue(f.isNull("deals"))
        assertTrue(f.getString("repliesReason").contains("AgentMail replies"))
        assertTrue(f.getString("dealsReason").contains("Closed deals"))
        val c0 = f.getJSONArray("conversions").getJSONObject(0)
        assertTrue(c0.isNull("pct"))
        assertEquals("No leads yet.", c0.getString("reason"))

        val r = d.getJSONObject("runs")
        assertEquals(0, r.getInt("total"))
        assertEquals(0, r.getInt("done"))
        assertEquals(0, r.getInt("failed"))
        assertTrue(r.isNull("avgMs"))
        assertEquals("No saved run length yet.", r.getString("avgReason"))

        val w = d.getJSONObject("work")
        assertTrue(w.isNull("topNiche"))
        assertTrue(w.isNull("topSource"))
        assertEquals(0, w.getInt("waitingYes"))

        val c = d.getJSONObject("chart")
        assertEquals(0, c.getJSONArray("months").length())
        assertEquals("No runs or Stripe payments yet.", c.getString("reason"))
        assertTrue(c.getBoolean("zeroReal"))
    }

    @Test
    fun realRunHistoryDrivesFunnelRunsWorkAndTwoMonthZeroChart() {
        val ws = LrwRules.defaultWorkspace(ts(2026, 12, 26))
        ws.put("leads", JSONArray()
            .put(JSONObject().put("id", "lead-1").put("name", "Michael's Bakery").put("address", "Cleveland, OH").put("url", "https://example.com/a").put("gap", "no website").put("niche", "bakery").put("service", "Website").put("source", "Tavily web search"))
            .put(JSONObject().put("id", "lead-2").put("name", "Cake Royale").put("url", "https://example.com/b").put("gap", "no site").put("niche", "bakery").put("service", "Website").put("source", "Tavily web search"))
            .put(JSONObject().put("id", "lead-3").put("name", "Memphis Bakery").put("url", "https://example.com/c").put("gap", "no site").put("niche", "bakery").put("service", "Website").put("source", "Tavily web search")))
        ws.put("demos", JSONArray().put(JSONObject().put("id", "demo-1").put("lead", "Michael's Bakery").put("file", "lrw-demo-michael-s-bakery.html").put("title", "Michael's Bakery — Website").put("service", "Website").put("madeAt", ts(2026, 12, 26))))
        ws.put("drafts", JSONArray().put(JSONObject().put("id", "draft-1").put("lead", "Michael's Bakery").put("to", "").put("subject", "A simple website").put("text", "Hello").put("status", "pending").put("contactRoute", "+1 216-351-7530").put("contactType", "phone")))
        ws.put("runs", JSONArray()
            .put(JSONObject().put("at", ts(2026, 11, 26, 9, 50)).put("trigger", "auto").put("auto", true).put("summary", "November run. Nothing was sent.").put("leads", 3).put("demos", 1).put("drafts", 1).put("durationMs", 12000L).put("status", "done"))
            .put(JSONObject().put("at", ts(2026, 12, 26, 10, 59)).put("trigger", "manual").put("summary", "December run. Nothing was sent.").put("leads", 3).put("demos", 1).put("drafts", 1).put("durationMs", 28000L).put("status", "done")))
        val now = ts(2026, 12, 26, 12, 0)
        val d = DashboardRules.build(ws, now)
        val f = d.getJSONObject("funnel")
        assertEquals(3, f.getInt("leads"))
        assertEquals(1, f.getInt("demos"))
        assertEquals(1, f.getInt("drafts"))
        assertEquals(0, f.getInt("sent"))
        val conv = f.getJSONArray("conversions")
        assertEquals(33, conv.getJSONObject(0).getInt("pct"))
        assertEquals(100, conv.getJSONObject(1).getInt("pct"))
        assertEquals(0, conv.getJSONObject(2).getInt("pct"))
        assertTrue(conv.getJSONObject(3).isNull("pct"))
        assertTrue(conv.getJSONObject(4).isNull("pct"))

        val r = d.getJSONObject("runs")
        assertEquals(2, r.getInt("done"))
        assertEquals(0, r.getInt("failed"))
        assertEquals(1, r.getInt("auto"))
        assertEquals(1, r.getInt("manual"))
        assertEquals(20000L, r.getLong("avgMs"))
        assertEquals("From 2 runs.", r.getString("avgReason"))
        assertEquals("December run. Nothing was sent.", r.getString("lastResult"))

        val w = d.getJSONObject("work")
        assertEquals("bakery", w.getJSONObject("topNiche").getString("label"))
        assertEquals(3, w.getJSONObject("topNiche").getInt("count"))
        assertEquals("Tavily web search", w.getJSONObject("topSource").getString("label"))
        assertEquals(1, w.getInt("waitingYes"))

        val m = d.getJSONObject("money")
        assertEquals(0L, m.getLong("earnedCents"))
        assertEquals(0L, m.getLong("thisMonthCents"))
        assertEquals(0L, m.getLong("lastMonthCents"))
        val chart = d.getJSONObject("chart")
        val months = chart.getJSONArray("months")
        assertEquals(2, months.length())
        assertEquals("2026-11", months.getJSONObject(0).getString("key"))
        assertEquals("Nov 2026", months.getJSONObject(0).getString("label"))
        assertEquals(0L, months.getJSONObject(0).getLong("earnedCents"))
        assertEquals(1, months.getJSONObject(0).getInt("runs"))
        assertEquals("2026-12", months.getJSONObject(1).getString("key"))
        assertEquals(1, months.getJSONObject(1).getInt("runs"))
        assertTrue(chart.getBoolean("zeroReal"))

        val leadDetail = DashboardRules.detail(ws, "leads", d)
        assertEquals(3, leadDetail.getJSONArray("items").length())
        assertEquals("https://example.com/a", leadDetail.getJSONArray("items").getJSONObject(0).getString("url"))
        assertEquals(1, DashboardRules.detail(ws, "demos", d).getJSONArray("items").length())
        val draftDetail = DashboardRules.detail(ws, "drafts", d)
        assertEquals(1, draftDetail.getJSONArray("items").length())
        assertTrue(draftDetail.getJSONArray("items").getJSONObject(0).getString("body").contains("+1 216-351-7530"))
        val monthDetail = DashboardRules.detail(ws, "month:2026-11", d)
        assertEquals(2, monthDetail.getJSONArray("items").length())
        assertEquals("Replies received", DashboardRules.detail(ws, "replies", d).getString("title"))
        assertTrue(DashboardRules.detail(ws, "replies", d).getString("emptyReason").contains("AgentMail replies"))
    }

    @Test
    fun confirmedMoneyWithoutDatesShowsDashesAndNeverInventsMonthlyAmounts() {
        val ws = LrwRules.defaultWorkspace(ts(2026, 12, 26))
        ws.getJSONObject("money").put("earnedCents", 34900L).put("pendingCents", 34900L)
        ws.put("runs", JSONArray().put(JSONObject().put("at", ts(2026, 12, 26)).put("trigger", "manual").put("summary", "Ran.").put("status", "done")))
        val d = DashboardRules.build(ws, ts(2026, 12, 26))
        val m = d.getJSONObject("money")
        assertEquals(34900L, m.getLong("earnedCents"))
        assertEquals(34900L, m.getLong("pendingCents"))
        assertTrue(m.isNull("thisMonthCents"))
        assertTrue(m.isNull("lastMonthCents"))
        assertEquals("No payment dates are stored yet.", m.getString("thisMonthReason"))
        assertTrue(m.isNull("avgPerDealCents"))
        assertEquals("No closed deal count is stored yet.", m.getString("avgPerDealReason"))
        val chart = d.getJSONObject("chart")
        assertTrue(chart.getJSONArray("months").getJSONObject(0).isNull("earnedCents"))
        assertEquals("Monthly money breakdown is not stored yet.", chart.getString("reason"))
        assertFalse(chart.getBoolean("zeroReal"))
        val earnedDetail = DashboardRules.detail(ws, "earned", d)
        assertEquals("$349.00", earnedDetail.getJSONArray("items").getJSONObject(0).getString("title"))
    }

    @Test
    fun failedRunsAndPartialDurationsAreCountedFromStoredFields() {
        val ws = LrwRules.defaultWorkspace(ts(2026, 12, 26))
        ws.put("runs", JSONArray()
            .put(JSONObject().put("at", ts(2026, 12, 26, 9, 0)).put("trigger", "manual").put("summary", "Run failed: model call failed").put("durationMs", 4000L))
            .put(JSONObject().put("at", ts(2026, 12, 26, 9, 5)).put("trigger", "auto").put("summary", "Old run.").put("status", "done"))
            .put(JSONObject().put("at", ts(2026, 12, 26, 9, 10)).put("trigger", "manual").put("summary", "Stopped by Corbin.").put("status", "failed").put("durationMs", 6000L)))
        val d = DashboardRules.build(ws, ts(2026, 12, 26))
        val r = d.getJSONObject("runs")
        assertEquals(3, r.getInt("total"))
        assertEquals(1, r.getInt("done"))
        assertEquals(2, r.getInt("failed"))
        assertEquals(1, r.getInt("auto"))
        assertEquals(2, r.getInt("manual"))
        assertEquals(5000L, r.getLong("avgMs"))
        assertEquals("From 2 of 3 runs with a saved length.", r.getString("avgReason"))
        assertEquals(2, DashboardRules.detail(ws, "runs_failed", d).getJSONArray("items").length())
        assertEquals("Run · manual · Dec 26, 2026 09:00", DashboardRules.detail(ws, "runs_failed", d).getJSONArray("items").getJSONObject(1).getString("title"))
        assertEquals(1, DashboardRules.detail(ws, "last_run", d).getJSONArray("items").length())
    }

    @Test
    fun dashboardStoreNeverReadsOrWritesInAbliterated() {
        val dir = java.nio.file.Files.createTempDirectory("p29").toFile()
        val normal = LrwStore(File(dir, "lrw"))
        val ws = LrwRules.defaultWorkspace(1000L)
        ws.put("leads", JSONArray().put(JSONObject().put("name", "Secret Shop")))
        assertTrue(normal.save(ws))
        val off = LrwStore(File(dir, "lrw"), incognito = { true })
        val loaded = off.load()
        assertEquals(0, loaded.getJSONArray("leads").length())
        assertFalse(off.save(ws))
        val onDisk = JSONObject(File(dir, "lrw/workspace.json").readText())
        assertEquals(1, onDisk.getJSONArray("leads").length())
    }
}
