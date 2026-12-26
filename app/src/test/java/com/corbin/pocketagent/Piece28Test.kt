package com.corbin.pocketagent

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Piece28Test {
    @Test
    fun defaultWorkflowsContainEditableLrwWithTypesAndLinks() {
        val ws = LrwRules.defaultWorkspace(1000L)
        val list = WorkflowRules.workflows(ws)
        assertEquals(1, list.length())
        val wf = list.getJSONObject(0)
        assertEquals(WorkflowRules.LRW_ID, wf.getString("id"))
        assertEquals("First money loop", wf.getString("name"))
        assertEquals(9, wf.getJSONArray("nodes").length())
        assertEquals(8, wf.getJSONArray("links").length())
        val types = (0 until wf.getJSONArray("nodes").length()).map { wf.getJSONArray("nodes").getJSONObject(it).getString("type") }
        assertTrue(types.contains("search_web"))
        assertTrue(types.contains("make_file"))
        assertTrue(types.contains("open_demo"))
        assertTrue(types.contains("mail_draft"))
        assertTrue(types.contains("wait_yes"))
        assertTrue(types.contains("payment_link"))
    }

    @Test
    fun builderAddsRemovesReordersAndTogglesStepsAndRelinks() {
        val wf = WorkflowRules.defaultLrwWorkflow()
        val n = WorkflowRules.addNode(wf, "search_web", "My extra step")
        assertEquals(10, wf.getJSONArray("nodes").length())
        assertEquals(9, wf.getJSONArray("links").length())
        val idx = wf.getJSONArray("nodes").length() - 1
        assertTrue(WorkflowRules.moveNode(wf, idx, -1))
        assertEquals("My extra step", wf.getJSONArray("nodes").getJSONObject(8).getString("label"))
        WorkflowRules.toggleNode(wf, 8)
        assertFalse(wf.getJSONArray("nodes").getJSONObject(8).getBoolean("enabled"))
        // Links skip a turned-off step.
        assertEquals(8, wf.getJSONArray("links").length())
        WorkflowRules.removeNode(wf, 8)
        assertEquals(9, wf.getJSONArray("nodes").length())
        assertEquals(8, wf.getJSONArray("links").length())
        assertEquals(n.getString("id").isNotBlank(), true)
    }

    @Test
    fun layoutHasNoOverlapsForNineAndTwentyNodes() {
        for (count in listOf(9, 20)) {
            val wf = JSONObject().put("id", "x").put("name", "x").put("nodes", org.json.JSONArray()).put("links", org.json.JSONArray())
            repeat(count) { i -> WorkflowRules.addNode(wf, if (i % 2 == 0) "search_web" else "ask_model", "Step $i") }
            for (width in listOf(390f, 900f)) {
                val layout = MeshLayoutRules.layout(wf, width)
                assertEquals(count, layout.boxes.size)
                for (i in layout.boxes.indices) for (j in i + 1 until layout.boxes.size) {
                    val a = layout.boxes[i]; val b = layout.boxes[j]
                    val overlap = a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h
                    assertFalse("overlap $i/$j at width $width", overlap)
                }
                for (b in layout.boxes) {
                    assertTrue(b.x >= 0f && b.x + b.w <= width + 0.5f)
                    assertTrue(b.label.isNotBlank())
                    assertTrue(b.detail.isNotBlank())
                }
                for (l in layout.links) assertNotNull(layout.boxes.find { it.id == l.from })
            }
        }
    }

    @Test
    fun statusesMapToMeshStatesAndShortDetailShowsResult() {
        val ws = LrwRules.defaultWorkspace(1000L)
        val wf = WorkflowRules.find(ws, WorkflowRules.LRW_ID)!!
        WorkflowRules.setNode(ws, WorkflowRules.LRW_ID, "search", "done", "Found 6 results", ms = 1200L)
        WorkflowRules.setNode(ws, WorkflowRules.LRW_ID, "draft", "running", "Writing outreach draft")
        WorkflowRules.setNode(ws, WorkflowRules.LRW_ID, "payment", "failed", "No key")
        WorkflowRules.setNode(ws, WorkflowRules.LRW_ID, "show_demo", "skipped", "Turned off")
        val layout = MeshLayoutRules.layout(wf, 390f)
        val byId = layout.boxes.associateBy { it.id }
        assertEquals("done", byId["search"]!!.status)
        assertEquals("Found 6 results", byId["search"]!!.detail)
        assertEquals("running", byId["draft"]!!.status)
        assertEquals("failed", byId["payment"]!!.status)
        assertEquals("skipped", byId["show_demo"]!!.status)
        assertEquals("waiting", byId["approval"]!!.status)
        val searchNode = wf.getJSONArray("nodes").getJSONObject(2)
        assertEquals(1200L, searchNode.getLong("lastMs"))
    }

    @Test
    fun triggerRulesAndContactRouteFields() {
        val daily = WorkflowRules.defaultLrwWorkflow()
        assertTrue(WorkflowRules.isDue(daily, "", 1000L, nowMinute = 600))
        assertFalse(WorkflowRules.isDue(daily, LrwRules.dayKey(1000L), 1000L, nowMinute = 600))
        assertFalse(WorkflowRules.isDue(daily, "", 1000L, nowMinute = 60))
        val manual = WorkflowRules.newWorkflow("Manual flow")
        assertFalse(WorkflowRules.isDue(manual, "", 1000L, nowMinute = 600))
        daily.getJSONObject("trigger").put("type", WorkflowRules.HOURS).put("hours", 4)
        assertEquals("Every 4 hours", WorkflowRules.triggerLine(daily))
        val draft = JSONObject().put("contactRoute", "https://example.com/contact").put("contactType", "form")
        assertEquals("form", draft.getString("contactType"))
        assertEquals("https://example.com/contact", draft.getString("contactRoute"))
    }

    @Test
    fun legacyWorkspaceMigratesAndAbliteratedStoreNeverWrites() {
        val old = JSONObject()
            .put("name", "Local Reach Workshop")
            .put("updatedAt", 5L)
            .put("workflow", LrwRules.workflow())
        val ws = LrwRules.parse(old.toString(), 6000L)
        assertEquals(1, WorkflowRules.workflows(ws).length())
        assertEquals(9, WorkflowRules.workflows(ws).getJSONObject(0).getJSONArray("nodes").length())
        val dir = java.nio.file.Files.createTempDirectory("p28").toFile()
        val off = LrwStore(java.io.File(dir, "lrw"), incognito = { true })
        assertFalse(off.save(ws))
        assertFalse(java.io.File(dir, "lrw/workspace.json").exists())
    }
}
