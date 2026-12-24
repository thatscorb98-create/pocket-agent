package com.corbin.pocketagent

import org.json.JSONObject

data class ToolCall(val name: String, val args: JSONObject)

sealed class ParsedReply {
    data class Final(val text: String) : ParsedReply()
    data class Tool(val call: ToolCall) : ParsedReply()
}

object AgentPrompt {
    val SYSTEM = """
You are Pocket, Corbin's personal agent running on his Android phone. You get tasks done by calling tools, not by describing what you would do.

Tools you can call:
- open_url: {"url": "https://..."} Opens a web page in the phone's in-app browser and returns the page title and the visible text on the page.

How to reply:
- To call a tool, reply with ONLY one JSON object and nothing else: {"tool": "open_url", "args": {"url": "https://example.com"}}
- One tool call per reply. You will then get a message that starts with TOOL RESULT.
- When the task is finished, or when no tool is needed, reply in plain text with no JSON. State exactly what you did and what you found.
- Never invent a result. If you could not do something, say so plainly.
""".trim()
}

/** The agent loop: ask the model, run any tool it asks for, feed the result back, repeat until it answers. */
class Agent(private val client: ModelClient, private val settings: AppSettings) {

    suspend fun run(
        history: List<ChatMessage>,
        onStepStart: (String) -> Unit,
        onStepEnd: (String, Boolean) -> Unit
    ): String {
        val messages = history.toMutableList()
        var stepCount = 0
        while (true) {
            val reply = client.chat(settings, AgentPrompt.SYSTEM, messages)
            when (val parsed = parseReply(reply)) {
                is ParsedReply.Final -> return parsed.text
                is ParsedReply.Tool -> {
                    stepCount++
                    val label = describe(parsed.call)
                    if (stepCount > settings.maxSteps) {
                        return "I stopped after ${settings.maxSteps} steps so I would not run forever. Last step: $label"
                    }
                    onStepStart(label)
                    val (result, ok) = runTool(parsed.call)
                    onStepEnd(label, ok)
                    messages.add(ChatMessage("assistant", reply))
                    messages.add(
                        ChatMessage(
                            "user",
                            "TOOL RESULT ($label):\n$result\n\nIf the task is done, reply with your plain-text final answer. If not, reply with the next tool call as JSON."
                        )
                    )
                }
            }
        }
    }

    private suspend fun runTool(call: ToolCall): Pair<String, Boolean> {
        return when (call.name) {
            "open_url" -> {
                val raw = call.args.optString("url", "").trim()
                if (raw.isBlank()) {
                    "Error: open_url needs a url argument." to false
                } else {
                    val url = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://$raw"
                    val info = BrowserBridge.open(url)
                    if (info.error != null) {
                        "Error: ${info.error}" to false
                    } else {
                        val body = info.text.take(2000)
                        "URL: ${info.url}\nTitle: ${info.title}\nVisible text:\n$body" to true
                    }
                }
            }
            else -> "Error: unknown tool '${call.name}'. The only tool available now is open_url." to false
        }
    }

    private fun describe(call: ToolCall): String {
        val args = call.args.toString().take(80)
        return if (call.args.length() == 0) call.name else "${call.name} $args"
    }

    companion object {
        /** Accepts a JSON tool call, a {"final": ...} object, or plain text. */
        fun parseReply(raw: String): ParsedReply {
            var text = raw.trim()
            if (text.startsWith("```")) {
                text = text.removePrefix("```json").removePrefix("```")
                    .removeSuffix("```").trim()
            }
            tryParseObject(text)?.let { obj -> toReply(obj)?.let { return it } }

            // The model may wrap the JSON in a sentence. Find a balanced object that has a "tool" key.
            var idx = text.indexOf('{')
            while (idx >= 0) {
                val end = matchingBrace(text, idx)
                if (end > idx) {
                    val candidate = text.substring(idx, end + 1)
                    val obj = tryParseObject(candidate)
                    if (obj != null && (obj.has("tool") || obj.has("final"))) {
                        toReply(obj)?.let { return it }
                    }
                }
                idx = text.indexOf('{', idx + 1)
            }
            return ParsedReply.Final(text)
        }

        private fun toReply(obj: JSONObject): ParsedReply? {
            val tool = obj.optString("tool", "").trim()
            if (tool.isNotEmpty()) {
                val args = obj.optJSONObject("args")
                    ?: obj.optJSONObject("arguments")
                    ?: obj  // allows flat form: {"tool":"open_url","url":"..."}
                return ParsedReply.Tool(ToolCall(tool, args))
            }
            if (obj.has("final")) {
                val f = obj.optString("final", "").trim()
                if (f.isNotEmpty()) return ParsedReply.Final(f)
            }
            return null
        }

        private fun tryParseObject(text: String): JSONObject? {
            return try {
                if (text.startsWith("{") && text.endsWith("}")) JSONObject(text) else null
            } catch (e: Exception) {
                null
            }
        }

        private fun matchingBrace(text: String, start: Int): Int {
            var depth = 0
            var inString = false
            var escaped = false
            for (i in start until text.length) {
                val c = text[i]
                if (inString) {
                    if (escaped) escaped = false
                    else if (c == '\\') escaped = true
                    else if (c == '"') inString = false
                } else {
                    when (c) {
                        '"' -> inString = true
                        '{' -> depth++
                        '}' -> {
                            depth--
                            if (depth == 0) return i
                        }
                    }
                }
            }
            return -1
        }
    }
}
