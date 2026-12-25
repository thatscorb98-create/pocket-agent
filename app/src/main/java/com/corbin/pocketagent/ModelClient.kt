package com.corbin.pocketagent

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class ModelException(message: String) : Exception(message)

/**
 * Calls the model endpoints:
 * - Gemini generateContent
 * - any OpenAI-compatible /chat/completions endpoint (built-in NVIDIA, or Corbin's custom endpoint)
 * Logs provider, model, HTTP status and round-trip time (never the key).
 * HTTP calls are cancellable, so a helper's time cap can stop a slow model call.
 */
open class ModelClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    open suspend fun chat(endpoint: Endpoint, system: String, messages: List<ChatMessage>): String {
        return withContext(Dispatchers.IO) {
            when (endpoint.provider) {
                "gemini" -> callGemini(endpoint, system, messages)
                else -> callOpenAiCompatible(endpoint, system, messages)
            }
        }
    }

    /** Runs one HTTP request off the main thread and cancels the socket when the coroutine is cancelled. */
    private suspend fun execute(request: Request): Pair<Int, String> = suspendCancellableCoroutine { cont ->
        val call = http.newCall(request)
        cont.invokeOnCancellation {
            try {
                call.cancel()
            } catch (e: Exception) {
            }
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val code = response.code
                    val body = response.body?.string().orEmpty()
                    response.close()
                    if (cont.isActive) cont.resume(code to body)
                } catch (e: Exception) {
                    if (cont.isActive) cont.resumeWithException(e)
                }
            }
        })
    }

    private fun logCall(endpoint: Endpoint, http: Int, ms: Long, shape: String, note: String = "") {
        val line = "provider=${endpoint.provider} model=${endpoint.model} http=$http ms=$ms request=$shape" +
            if (note.isNotBlank()) " note=$note" else ""
        try {
            Log.i(TAG, line)
        } catch (e: Exception) {
            // Unit tests run without Android logging.
        }
    }

    private fun geminiParts(m: ChatMessage): JSONArray {
        val parts = JSONArray()
        if (m.content.isNotEmpty()) parts.put(JSONObject().put("text", m.content))
        for (a in m.attachments) {
            when {
                a.base64 != null -> parts.put(
                    JSONObject().put("inline_data", JSONObject().put("mime_type", a.mime).put("data", a.base64))
                )
                a.text != null -> parts.put(JSONObject().put("text", "[Attached file ${a.name}]\n${a.text}"))
            }
        }
        if (parts.length() == 0) parts.put(JSONObject().put("text", ""))
        return parts
    }

    private fun openAiContent(m: ChatMessage): Any {
        val hasImage = m.attachments.any { it.base64 != null }
        if (hasImage && BuildConfig.VISION_FORCE_FAILURE) {
            throw ModelException("The picture service returned HTTP 401: bad test key.")
        }
        if (!hasImage) {
            val extra = m.attachments.mapNotNull { a -> a.text?.let { "[Attached file ${a.name}]\n$it" } }
            return (listOf(m.content).filter { it.isNotEmpty() } + extra).joinToString("\n\n")
        }
        val arr = JSONArray()
        if (m.content.isNotEmpty()) arr.put(JSONObject().put("type", "text").put("text", m.content))
        for (a in m.attachments) {
            when {
                a.base64 != null -> arr.put(
                    JSONObject().put("type", "image_url")
                        .put("image_url", JSONObject().put("url", "data:${a.mime};base64,${a.base64}"))
                )
                a.text != null -> arr.put(
                    JSONObject().put("type", "text").put("text", "[Attached file ${a.name}]\n${a.text}")
                )
            }
        }
        return arr
    }

    private suspend fun callGemini(endpoint: Endpoint, system: String, messages: List<ChatMessage>): String {
        if (endpoint.key.isBlank()) throw ModelException("Gemini API key is empty.")
        val contents = JSONArray()
        for (m in messages) {
            val role = if (m.role == "assistant") "model" else "user"
            contents.put(
                JSONObject()
                    .put("role", role)
                    .put("parts", geminiParts(m))
            )
        }
        val body = JSONObject()
            .put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
            .put(
                "generationConfig",
                JSONObject().put("temperature", 0.4).put("maxOutputTokens", 1500)
            )

        val request = Request.Builder()
            .url(Endpoints.geminiUrl(endpoint.baseUrl, endpoint.model))
            .header("x-goog-api-key", endpoint.key)
            .post(body.toString().toRequestBody(JSON))
            .build()
        val shape = "POST /v1beta/models/${endpoint.model}:generateContent body{system_instruction,contents(${messages.size}),generationConfig}"

        val started = System.currentTimeMillis()
        val text: String
        try {
            val (code, raw) = execute(request)
            logCall(endpoint, code, System.currentTimeMillis() - started, shape, if (code in 200..299) "" else extractError(raw).take(160))
            if (code !in 200..299) {
                throw ModelException("Gemini error $code: ${extractError(raw).take(300)}")
            }
            text = raw
        } catch (e: IOException) {
            logCall(endpoint, 0, System.currentTimeMillis() - started, shape, e.message ?: "network error")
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
        logVision(endpoint, messages, answer)
        return answer
    }

    private suspend fun callOpenAiCompatible(endpoint: Endpoint, system: String, messages: List<ChatMessage>): String {
        val name = endpoint.displayName
        if (endpoint.key.isBlank()) throw ModelException("$name API key is empty.")
        val msgArray = JSONArray()
        msgArray.put(JSONObject().put("role", "system").put("content", system))
        for (m in messages) {
            val role = if (m.role == "assistant") "assistant" else "user"
            msgArray.put(JSONObject().put("role", role).put("content", openAiContent(m)))
        }
        val body = JSONObject()
            .put("model", endpoint.model)
            .put("messages", msgArray)
            .put("temperature", 0.4)
            .put("max_tokens", 1500)
            .put("stream", false)

        val request = Request.Builder()
            .url(Endpoints.chatCompletionsUrl(endpoint.baseUrl))
            .header("Authorization", "Bearer ${endpoint.key}")
            .post(body.toString().toRequestBody(JSON))
            .build()
        val shape = "POST /v1/chat/completions body{model,messages(${messages.size},system+user/assistant),temperature,max_tokens,stream=false}"

        val started = System.currentTimeMillis()
        val text: String
        try {
            val (code, raw) = execute(request)
            logCall(endpoint, code, System.currentTimeMillis() - started, shape, if (code in 200..299) "" else extractError(raw).take(160))
            if (code !in 200..299) {
                throw ModelException("$name error $code: ${extractError(raw).take(300)}")
            }
            text = raw
        } catch (e: IOException) {
            logCall(endpoint, 0, System.currentTimeMillis() - started, shape, e.message ?: "network error")
            throw ModelException("Network error talking to $name: ${e.message}")
        }

        val json = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw ModelException("$name returned an unreadable reply.")
        }
        val content = json.optJSONArray("choices")?.optJSONObject(0)
            ?.optJSONObject("message")?.optString("content", "")?.trim().orEmpty()
        if (content.isEmpty()) {
            throw ModelException("$name gave an empty answer: ${extractError(text).take(200)}")
        }
        logVision(endpoint, messages, content)
        return content
    }

    private fun logVision(endpoint: Endpoint, messages: List<ChatMessage>, answer: String) {
        val imgs = messages.flatMap { it.attachments }.filter { it.base64 != null }
        if (imgs.isEmpty()) return
        val q = messages.lastOrNull { it.role != "assistant" }?.content?.take(300).orEmpty()
        val line = "VISION_REQUEST provider=${endpoint.provider} model=${endpoint.model} images=${imgs.size} mime=${imgs.first().mime} bytes~=${(imgs.first().base64?.length ?: 0) * 3 / 4} question=$q"
        val resp = "VISION_RESPONSE provider=${endpoint.provider} model=${endpoint.model} answer=" + answer.take(1200).replace("\n", " | ")
        try {
            Log.i("RookVision", line)
            Log.i("RookVision", resp)
        } catch (e: Exception) {
        }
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
        private const val TAG = "FixerModel"
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
