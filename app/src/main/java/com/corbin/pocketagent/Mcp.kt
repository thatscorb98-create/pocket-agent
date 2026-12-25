package com.corbin.pocketagent

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** One remote MCP server config the user typed in. Headers are name: value lines. */
data class McpConfig(val url: String, val headers: String)

class McpPrefs(context: Context) {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences("rook_mcp", Context.MODE_PRIVATE)
    fun load(): McpConfig = McpConfig(prefs.getString("url", "") ?: "", prefs.getString("headers", "") ?: "")
    fun save(url: String, headers: String) {
        prefs.edit().putString("url", url.trim()).putString("headers", headers).apply()
    }
    fun clear() {
        prefs.edit().remove("url").remove("headers").apply()
    }
}

object McpStore {
    @Volatile
    var prefs: McpPrefs? = null

    fun config(): McpConfig = prefs?.load() ?: McpConfig("", "")
}

/** Reads "Name: Value" header lines into a map. Blank lines and lines without a colon are skipped. */
object McpRules {
    private val WRITE_WORDS = listOf(
        "create", "update", "delete", "remove", "post", "send", "write", "add", "set",
        "close", "comment", "merge", "push", "pay", "purchase", "submit", "put", "patch", "edit", "move", "upload"
    )

    fun parseHeaders(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val i = line.indexOf(':')
            if (i <= 0) continue
            val name = line.substring(0, i).trim()
            val value = line.substring(i + 1).trim()
            if (name.isNotEmpty()) out[name] = value
        }
        return out
    }

    /** A tool is treated as a write when its name has a write word. Writes go through the approval card. */
    fun isWrite(toolName: String): Boolean {
        val name = toolName.lowercase()
        return WRITE_WORDS.any { w ->
            name == w || name.startsWith(w + "_") || name.startsWith(w + "-") || name.endsWith("_" + w) || name.endsWith("-" + w) ||
                name.contains("_" + w + "_") || name.contains("-" + w + "-") || name.contains(w)
        }
    }

    fun describeTool(t: JSONObject): String {
        val name = t.optString("name")
        val desc = t.optString("description", "").replace(Regex("\\s+"), " ").take(160)
        return name + (if (desc.isNotBlank()) " — $desc" else "") + if (isWrite(name)) " [writes: needs approval]" else " [reads]"
    }
}

/**
 * Minimal remote MCP client over streamable HTTP (JSON-RPC 2.0, JSON or SSE replies).
 * It sends initialize, notifications/initialized, tools/list and tools/call.
 */
class McpClient(
    private val url: String,
    private val headers: Map<String, String>,
    private val post: (url: String, headers: Map<String, String>, body: String) -> HttpX.Res = { u, h, b ->
        val all = LinkedHashMap<String, String>()
        all.putAll(h)
        all["Content-Type"] = "application/json"
        all["Accept"] = "application/json, text/event-stream"
        HttpX.call("POST", u, all, b)
    }
) {
    var sessionId: String? = null
        private set
    private var nextId = 1

    data class Result(val ok: Boolean, val text: String)

    private fun parseBody(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) return trimmed
        // SSE: take the last data: line with JSON.
        val dataLines = trimmed.lines().filter { it.startsWith("data:") }.map { it.removePrefix("data:").trim() }
        for (line in dataLines.reversed()) {
            if (line.startsWith("{") || line.startsWith("[")) return line
        }
        return trimmed
    }

    private fun rpc(method: String, params: JSONObject?, notification: Boolean = false): Result {
        val req = JSONObject().apply {
            put("jsonrpc", "2.0")
            if (!notification) put("id", nextId++)
            put("method", method)
            if (params != null) put("params", params)
        }
        val res = postWithSession(url, headers, req.toString())
        if (res.code !in 200..299) return Result(false, "MCP error " + res.code + ": " + res.body.replace(Regex("\\s+"), " ").take(160))
        res.headers["mcp-session-id"]?.let { if (it.isNotBlank()) sessionId = it.trim() }
        if (notification) return Result(true, "")
        val body = parseBody(res.body)
        return try {
            val json = JSONObject(body)
            if (json.has("error")) {
                val e = json.optJSONObject("error")
                Result(false, "MCP error: " + (e?.optString("message") ?: "unknown"))
            } else {
                val result = json.optJSONObject("result") ?: JSONObject()
                Result(true, result.toString())
            }
        } catch (e: Exception) {
            Result(false, "MCP sent a reply Rook could not read.")
        }
    }

    private fun postWithSession(u: String, h: Map<String, String>, b: String): HttpX.Res {
        val all = LinkedHashMap<String, String>()
        all.putAll(h)
        all["Content-Type"] = "application/json"
        all["Accept"] = "application/json, text/event-stream"
        sessionId?.let { all["Mcp-Session-Id"] = it }
        return post(u, all, b)
    }

    fun initialize(): Result {
        val params = JSONObject().apply {
            put("protocolVersion", "2025-03-26")
            put("capabilities", JSONObject())
            put("clientInfo", JSONObject().put("name", "Rook").put("version", "1.6.0"))
        }
        // First request without a session id; session id comes back in a header.
        val req = JSONObject().apply {
            put("jsonrpc", "2.0"); put("id", nextId++); put("method", "initialize"); put("params", params)
        }
        val res = post(url, headers, req.toString())
        if (res.code !in 200..299) return Result(false, "MCP error " + res.code + ": " + res.body.replace(Regex("\\s+"), " ").take(160))
        res.headers["mcp-session-id"]?.let { if (it.isNotBlank()) sessionId = it.trim() }
        val parsed = try { JSONObject(parseBody(res.body)) } catch (e: Exception) { return Result(false, "MCP sent a reply Rook could not read.") }
        if (parsed.has("error")) return Result(false, "MCP error: " + (parsed.optJSONObject("error")?.optString("message") ?: "unknown"))
        // Tell the server initialization is done (no id, no reply expected).
        val note = JSONObject().apply { put("jsonrpc", "2.0"); put("method", "notifications/initialized") }
        val all = LinkedHashMap<String, String>()
        all.putAll(headers)
        all["Content-Type"] = "application/json"
        all["Accept"] = "application/json, text/event-stream"
        sessionId?.let { all["Mcp-Session-Id"] = it }
        try { post(url, all, note.toString()) } catch (e: Exception) { }
        return Result(true, "Connected")
    }

    fun listToolsRaw(): Result {
        val init = initialize()
        if (!init.ok) return init
        val r = rpc("tools/list", JSONObject())
        if (!r.ok) return r
        return try {
            val tools = JSONObject(r.text).optJSONArray("tools") ?: JSONArray()
            Result(true, tools.toString())
        } catch (e: Exception) { Result(false, "MCP sent tools Rook could not read.") }
    }

    fun listTools(): Result {
        val r = listToolsRaw()
        if (!r.ok) return r
        val tools = try { JSONArray(r.text) } catch (e: Exception) { return Result(false, "MCP sent tools Rook could not read.") }
        if (tools.length() == 0) return Result(true, "No tools on this MCP server.")
        val out = StringBuilder("MCP tools (" + tools.length() + "):\n")
        for (i in 0 until tools.length()) {
            val t = tools.optJSONObject(i) ?: continue
            out.append(McpRules.describeTool(t)).append("\n")
        }
        return Result(true, out.toString().trim())
    }

    fun callTool(name: String, arguments: JSONObject): Result {
        val init = initialize()
        if (!init.ok) return init
        val params = JSONObject().apply {
            put("name", name)
            put("arguments", arguments)
        }
        val r = rpcWithSession("tools/call", params)
        if (!r.ok) return r
        return try {
            val result = JSONObject(r.text)
            val content = result.optJSONArray("content")
            val parts = mutableListOf<String>()
            if (content != null) {
                for (i in 0 until content.length()) {
                    val c = content.optJSONObject(i) ?: continue
                    val t = c.optString("text")
                    if (t.isNotBlank()) parts.add(t)
                }
            }
            val text = parts.joinToString("\n").ifBlank { r.text.take(4000) }
            val isErr = result.optBoolean("isError")
            Result(!isErr, if (isErr) "MCP tool error: " + text.take(2000) else text.take(4000))
        } catch (e: Exception) { Result(true, r.text.take(4000)) }
    }

    private fun rpcWithSession(method: String, params: JSONObject): Result {
        val req = JSONObject().apply {
            put("jsonrpc", "2.0"); put("id", nextId++); put("method", method); put("params", params)
        }
        val res = postWithSession(url, headers, req.toString())
        if (res.code !in 200..299) return Result(false, "MCP error " + res.code + ": " + res.body.replace(Regex("\\s+"), " ").take(160))
        val body = parseBody(res.body)
        return try {
            val json = JSONObject(body)
            if (json.has("error")) return Result(false, "MCP error: " + (json.optJSONObject("error")?.optString("message") ?: "unknown"))
            Result(true, (json.optJSONObject("result") ?: JSONObject()).toString())
        } catch (e: Exception) { Result(false, "MCP sent a reply Rook could not read.") }
    }
}
