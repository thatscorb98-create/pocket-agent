package com.corbin.pocketagent

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Phone side rules for laptop control (v1.12.0). Orders, Stop and laptop status travel as reserved
 * ctl- records inside the existing "tasks" kind of the pocket-agent-sync store. No new kind.
 * Abliterated never sends, reads or logs anything.
 */
object LaptopControlRules {
    const val ORDER_PREFIX = "ctl-order-"
    const val STOP_PREFIX = "ctl-stop-"
    const val STATUS_PREFIX = "ctl-status-"
    const val MAX_OUTPUT = 4000
    const val POLL_MS = 12_000L
    const val CONNECTED_MS = 30_000L
    const val ABLITERATED_LINE = "Laptop control is off in Abliterated mode."
    const val NO_LAPTOP_LINE = "No laptop seen yet. Turn on Let Rook control this laptop in Settings on the Windows laptop."

    val ACTIONS = listOf("list_folder", "read_file", "write_file", "run_command", "open_app", "open_url")

    fun isAllowedAction(action: String): Boolean = action in ACTIONS
    fun isControlRecord(id: String): Boolean = id.startsWith("ctl-")

    fun newOrderId(now: Long = System.currentTimeMillis()): String =
        ORDER_PREFIX + now + "-" + UUID.randomUUID().toString().replace("-", "").take(6)

    fun stopRecordId(deviceId: String): String = STOP_PREFIX + deviceId.ifBlank { "phone" }

    fun orderRecord(
        id: String,
        action: String,
        path: String = "",
        content: String = "",
        command: String = "",
        app: String = "",
        url: String = "",
        createdAt: Long = System.currentTimeMillis(),
        requestedBy: String = "phone"
    ): SyncRecord {
        val data = JSONObject().apply {
            put("control", "order")
            put("orderId", id.removePrefix(ORDER_PREFIX))
            put("action", action)
            if (path.isNotEmpty()) put("path", path)
            if (content.isNotEmpty()) put("content", content)
            if (command.isNotEmpty()) put("command", command)
            if (app.isNotEmpty()) put("app", app)
            if (url.isNotEmpty()) put("url", url)
            put("status", "pending")
            put("result", "")
            put("output", "")
            put("approvedBy", "")
            put("createdAt", createdAt)
            put("requestedBy", requestedBy)
        }
        return SyncRecord(id = id, updatedAt = createdAt, deleted = false, data = data)
    }

    fun stopRecord(stopAt: Long, deviceId: String, requestedBy: String = "phone"): SyncRecord =
        SyncRecord(
            id = stopRecordId(deviceId),
            updatedAt = stopAt,
            deleted = false,
            data = JSONObject().apply {
                put("control", "stop")
                put("stopAt", stopAt)
                put("requestedBy", requestedBy)
            }
        )

    data class LaptopRow(
        val laptopName: String,
        val enabled: Boolean,
        val stopped: Boolean,
        val lastAction: String,
        val lastResult: String,
        val lastAt: Long,
        val lastSeen: Long,
        val connected: Boolean
    )

    data class OrderRow(
        val id: String,
        val action: String,
        val status: String,
        val result: String,
        val output: String,
        val approvedBy: String,
        val createdAt: Long,
        val asked: String
    )

    fun statusRows(records: List<SyncRecord>): List<LaptopRow> =
        records.filter { it.id.startsWith(STATUS_PREFIX) && !it.deleted }.mapNotNull { r ->
            val d = r.data
            val name = d.optString("laptopName").ifBlank { "Windows laptop" }
            LaptopRow(
                laptopName = name,
                enabled = d.optBoolean("enabled", false),
                stopped = d.optBoolean("stopped", false),
                lastAction = d.optString("lastAction"),
                lastResult = d.optString("lastResult"),
                lastAt = d.optLong("lastAt", 0L),
                lastSeen = d.optLong("lastSeen", r.updatedAt),
                connected = false
            )
        }.sortedByDescending { it.lastSeen }

    fun orderRows(records: List<SyncRecord>): List<OrderRow> =
        records.filter { it.id.startsWith(ORDER_PREFIX) && !it.deleted }.map { r ->
            val d = r.data
            OrderRow(
                id = r.id,
                action = d.optString("action"),
                status = d.optString("status", "pending").ifBlank { "pending" },
                result = d.optString("result"),
                output = d.optString("output").take(MAX_OUTPUT),
                approvedBy = d.optString("approvedBy"),
                createdAt = d.optLong("createdAt", r.updatedAt),
                asked = describeOrder(d)
            )
        }.sortedWith(compareBy<OrderRow> { it.createdAt }.thenBy { it.id })

    fun latestStatus(records: List<SyncRecord>, now: Long = System.currentTimeMillis(), connectedMs: Long = CONNECTED_MS): LaptopRow? {
        val row = statusRows(records).firstOrNull() ?: return null
        return row.copy(connected = now - row.lastSeen in 0..connectedMs)
    }

    fun latestOrder(records: List<SyncRecord>): OrderRow? = orderRows(records).lastOrNull()

    fun describeOrder(d: JSONObject): String {
        val action = d.optString("action")
        return when (action) {
            "list_folder" -> "List folder: " + d.optString("path")
            "read_file" -> "Read file: " + d.optString("path")
            "write_file" -> "Write file: " + d.optString("path")
            "run_command" -> "Run command: " + d.optString("command")
            "open_app" -> "Open app: " + d.optString("app")
            "open_url" -> "Open URL: " + d.optString("url")
            else -> "Action: $action"
        }
    }

    fun statusWord(row: LaptopRow?): String = when {
        row == null -> "OFF"
        !row.enabled -> "OFF"
        row.stopped -> "ON (stopped)"
        else -> "ON"
    }

    fun connectedWord(row: LaptopRow?): String = if (row != null && row.connected) "Connected" else "Disconnected"

    /** One row for the phone: laptop name, connected, switch on or off, last action and result. */
    fun rowLine(row: LaptopRow?, abliterated: Boolean): String {
        if (abliterated) return ABLITERATED_LINE
        if (row == null) return "Laptop: none yet · Disconnected · Control: OFF · Last action: none · Result: none"
        val action = row.lastAction.ifBlank { "none" }
        val result = row.lastResult.ifBlank { "none" }.replace(Regex("\\s+"), " ").take(160)
        return "${row.laptopName} · ${connectedWord(row)} · Control: ${statusWord(row)} · Last action: $action · Result: $result"
    }

    fun stamp(at: Long): String =
        if (at <= 0) "never" else SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(at))
}
