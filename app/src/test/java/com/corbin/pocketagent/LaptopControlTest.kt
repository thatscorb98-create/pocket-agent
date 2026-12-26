package com.corbin.pocketagent

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LaptopControlTest {
    @Test
    fun laptopControlUsesReservedRecordsInTheExistingTasksKind() {
        assertEquals(8, SyncRules.KINDS.size)
        assertTrue(SyncRules.KINDS.contains("tasks"))
        assertTrue(SyncRules.KINDS.contains("library"))
        assertFalse(SyncRules.KINDS.contains("control"))
        assertTrue(SyncRules.isControlRecord("ctl-order-1"))
        assertTrue(SyncRules.isControlRecord("ctl-status-L"))
        assertFalse(SyncRules.isControlRecord("dphone-tasks-1"))
        val newId = LaptopControlRules.newOrderId(123)
        assertTrue(newId.startsWith("ctl-order-123-"))
        assertTrue(newId.length > "ctl-order-123-".length)
    }

    @Test
    fun orderRecordCarriesTheExactRequestAndDefaultsToPending() {
        val rec = LaptopControlRules.orderRecord(
            id = "ctl-order-100-abc123", action = "run_command", command = "dir C:\\Users\\Corbin",
            createdAt = 100L, requestedBy = "phone"
        )
        assertEquals("ctl-order-100-abc123", rec.id)
        assertEquals(100L, rec.updatedAt)
        assertFalse(rec.deleted)
        assertEquals("order", rec.data.getString("control"))
        assertEquals("run_command", rec.data.getString("action"))
        assertEquals("dir C:\\Users\\Corbin", rec.data.getString("command"))
        assertEquals("pending", rec.data.getString("status"))
        assertEquals(100L, rec.data.getLong("createdAt"))
        // Canonical bytes still parse through the shared SyncJson.
        val text = SyncJson.canonicalRecords("tasks", listOf(rec))
        val back = SyncJson.parseRecords("tasks", text)
        assertEquals(1, back.size)
        assertEquals(rec.id, back[0].id)
        assertEquals("dir C:\\Users\\Corbin", back[0].data.getString("command"))
    }

    @Test
    fun readWriteOpenAndListOrdersCarryTheirPathOrTarget() {
        val p = LaptopControlRules.orderRecord("ctl-order-1", "read_file", path = "C:\\Temp\\a.txt", createdAt = 1)
        assertEquals("C:\\Temp\\a.txt", p.data.getString("path"))
        val w = LaptopControlRules.orderRecord("ctl-order-2", "write_file", path = "C:\\Temp\\b.txt", content = "hello", createdAt = 2)
        assertEquals("C:\\Temp\\b.txt", w.data.getString("path"))
        assertEquals("hello", w.data.getString("content"))
        val u = LaptopControlRules.orderRecord("ctl-order-3", "open_url", url = "https://example.com", createdAt = 3)
        assertEquals("https://example.com", u.data.getString("url"))
        val a = LaptopControlRules.orderRecord("ctl-order-4", "open_app", app = "notepad.exe", createdAt = 4)
        assertEquals("notepad.exe", a.data.getString("app"))
        val l = LaptopControlRules.orderRecord("ctl-order-5", "list_folder", path = "C:\\Users", createdAt = 5)
        assertEquals("List folder: C:\\Users", LaptopControlRules.describeOrder(l.data))
        assertTrue(LaptopControlRules.isAllowedAction("list_folder"))
        assertTrue(LaptopControlRules.isAllowedAction("run_command"))
        assertFalse(LaptopControlRules.isAllowedAction("registry_write"))
        assertFalse(LaptopControlRules.isAllowedAction("uninstall"))
    }

    @Test
    fun stopRecordAndStatusRowShowOffConnectedLastActionAndResult() {
        val stop = LaptopControlRules.stopRecord(555L, "dphone42")
        assertEquals("ctl-stop-dphone42", stop.id)
        assertEquals(555L, stop.data.getLong("stopAt"))
        assertEquals("stop", stop.data.getString("control"))

        val recs = listOf(
            SyncRecord("ctl-status-dlaptop", 1000L, false, JSONObject().apply {
                put("control", "status")
                put("laptopName", "CORBS-LAPTOP")
                put("enabled", false)
                put("stopped", false)
                put("lastAction", "List folder: C:\\Users\\Corbin\\Desktop")
                put("lastResult", "Listed 3 items in C:\\Users\\Corbin\\Desktop.")
                put("lastAt", 990L)
                put("lastSeen", 1000L)
            })
        )
        val row = LaptopControlRules.latestStatus(recs, now = 2000L, connectedMs = 30_000L)
        assertNotNull(row)
        assertEquals("CORBS-LAPTOP", row!!.laptopName)
        assertTrue(row.connected)
        assertFalse(row.enabled)
        assertEquals("OFF", LaptopControlRules.statusWord(row))
        val line = LaptopControlRules.rowLine(row, false)
        assertTrue(line.contains("CORBS-LAPTOP"))
        assertTrue(line.contains("Connected"))
        assertTrue(line.contains("Control: OFF"))
        assertTrue(line.contains("List folder: C:\\Users\\Corbin\\Desktop"))
        assertTrue(line.contains("Listed 3 items"))
        // A stale status is shown as disconnected.
        assertFalse(LaptopControlRules.latestStatus(recs, now = 60_000L, connectedMs = 30_000L)!!.connected)
        // ON and stopped are clear.
        val on = row.copy(enabled = true, stopped = false)
        assertEquals("ON", LaptopControlRules.statusWord(on))
        assertEquals("ON (stopped)", LaptopControlRules.statusWord(on.copy(stopped = true)))
        // No status yet reads as off and is clearly described.
        assertEquals("Laptop: none yet · Disconnected · Control: OFF · Last action: none · Result: none", LaptopControlRules.rowLine(null, false))
        assertTrue(LaptopControlRules.rowLine(null, true).contains("Abliterated"))
        assertEquals("OFF", LaptopControlRules.statusWord(null))
    }

    @Test
    fun latestOrderReturnsTheNewestOrderWithResultAndDeniedText() {
        val recs = listOf(
            SyncRecord("ctl-order-1", 100L, false, JSONObject().apply {
                put("control", "order"); put("orderId", "1"); put("action", "read_file")
                put("path", "C:\\a.txt"); put("status", "done"); put("result", "Read C:\\a.txt (5 characters).")
                put("output", "hello"); put("approvedBy", "Approved by Corbin on laptop"); put("createdAt", 100L)
            }),
            SyncRecord("ctl-order-2", 200L, false, JSONObject().apply {
                put("control", "order"); put("orderId", "2"); put("action", "run_command")
                put("command", "whoami"); put("status", "denied"); put("result", "Denied on the laptop. Nothing ran.")
                put("output", ""); put("approvedBy", "Denied on laptop"); put("createdAt", 200L)
            }),
            SyncRecord("ctl-status-L", 300L, false, JSONObject().apply { put("control", "status"); put("laptopName", "L") })
        )
        val order = LaptopControlRules.latestOrder(recs)
        assertNotNull(order)
        assertEquals("ctl-order-2", order!!.id)
        assertEquals("Run command: whoami", order.asked)
        assertEquals("denied", order.status)
        assertTrue(order.result.contains("Denied"))
        assertEquals("Denied on laptop", order.approvedBy)
        assertEquals(2, LaptopControlRules.orderRows(recs).size)
        // Tombstones and status records are not orders.
        val gone = recs + SyncRecord("ctl-order-3", 400L, true, JSONObject())
        assertEquals("ctl-order-2", LaptopControlRules.latestOrder(gone)!!.id)
    }
}
