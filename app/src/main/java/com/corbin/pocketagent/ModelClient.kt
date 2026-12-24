package com.corbin.pocketagent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class ChatMessage(val role: String, val content: String)

class ModelException(message: String) : Exception(message)

/** Calls the free model APIs: Google Gemini (generateContent) or NVIDIA (OpenAI-compatible chat). */
class ModelClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun chat(settings: AppSettings, system: String, messages: List<ChatMessage>): String {
        return withContext(Dispatchers.IO) {
            when (settings.provider) {
                "nvidia" -> callNvidia(settings, system, messages)
                else -> callGemini(settings, system, messages)
            }
        }
    }

    private fun callGemini(settings: AppSettings, system: String, messages: List<ChatMessage>): String {
        val key = settings.geminiKey.trim()
        if (key.isBlank()) throw ModelException("Gemini API key is empty. Add it in Settings.")
        val model = settings.geminiModel.trim().ifBlank { AppSettings.DEFAULT_GEMINI_MODEL }

        val contents = JSONArray()
        for (m in messages) {
            val role = if (m.role == "assistant") "model" else "user"
            contents.put(
                JSONObject()
                    .put("role", role)
                    .put("parts", JSONArray().put(JSONObject().put("text", m.content)))
            )
        }
        val body = JSONObject()
            .put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
            .put(
                "generationConfig",
                JSONObject().put("temperature", 0.4).put("maxOutputTokens", 1500)
            )

        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
        val request = Request.Builder()
            .url(url)
            .header("x-goog-api-key", key)
            .post(body.toString().toRequestBody(JSON))
            .build()

        val text = try {
            http.newCall(request).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw ModelException("Gemini error ${resp.code}: ${extractError(raw).take(300)}")
                }
                raw
            }
        } catch (e: IOException) {
            throw ModelException("Network error talking to Gemini: ${e.message}")
        }

        val json = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw ModelException("Gemini returned an unreadable reply.")
        }
        val candidates = json.optJSONArray("candidates")
        val first = candidates?.optJSONObject(0)
            ?: throw ModelException("Gemini gave no answer: ${extractError(text).take(200)}")
        val parts = first.optJSONObject("content")?.optJSONArray("parts")
        val sb = StringBuilder()
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                if (part.optBoolean("thought", false)) continue
                val t = part.optString("text", "")
                if (t.isNotEmpty()) sb.append(t)
            }
        }
        val answer = sb.toString().trim()
        if (answer.isEmpty()) {
            val reason = first.optString("finishReason", "unknown")
            throw ModelException("Gemini gave an empty answer (finish reason: $reason).")
        }
        return answer
    }

    private fun callNvidia(settings: AppSettings, system: String, messages: List<ChatMessage>): String {
        val key = settings.nvidiaKey.trim()
        if (key.isBlank()) throw ModelException("NVIDIA API key is empty. Add it in Settings.")
        val model = settings.nvidiaModel.trim().ifBlank { AppSettings.DEFAULT_NVIDIA_MODEL }

        val msgArray = JSONArray()
        msgArray.put(JSONObject().put("role", "system").put("content", system))
        for (m in messages) {
            val role = if (m.role == "assistant") "assistant" else "user"
            msgArray.put(JSONObject().put("role", role).put("content", m.content))
        }
        val body = JSONObject()
            .put("model", model)
            .put("messages", msgArray)
            .put("temperature", 0.4)
            .put("max_tokens", 1500)
            .put("stream", false)

        val request = Request.Builder()
            .url("https://integrate.api.nvidia.com/v1/chat/completions")
            .header("Authorization", "Bearer $key")
            .post(body.toString().toRequestBody(JSON))
            .build()

        val text = try {
            http.newCall(request).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw ModelException("NVIDIA error ${resp.code}: ${extractError(raw).take(300)}")
                }
                raw
            }
        } catch (e: IOException) {
            throw ModelException("Network error talking to NVIDIA: ${e.message}")
        }

        val json = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw ModelException("NVIDIA returned an unreadable reply.")
        }
        val content = json.optJSONArray("choices")?.optJSONObject(0)
            ?.optJSONObject("message")?.optString("content", "")?.trim().orEmpty()
        if (content.isEmpty()) {
            throw ModelException("NVIDIA gave an empty answer: ${extractError(text).take(200)}")
        }
        return content
    }

    private fun extractError(raw: String): String {
        return try {
            val o = JSONObject(raw)
            val err = o.opt("error")
            when (err) {
                is JSONObject -> err.optString("message", raw)
                is String -> err
                else -> raw
            }
        } catch (e: Exception) {
            raw
        }
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
