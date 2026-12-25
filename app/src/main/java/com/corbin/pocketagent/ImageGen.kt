package com.corbin.pocketagent

import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Free, keyless image generation through Pollinations Free API Classic (live model: sana). */
object ImageGen {
    private const val TAG = "RookImage"
    private const val MAX_BYTES = 8 * 1024 * 1024
    const val REFUSED_LINE = "The picture service refused this one. Try a different wording."
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun fetch(
        prompt: String,
        seed: Long = System.currentTimeMillis() % 1_000_000L,
        width: Int = 768,
        height: Int = width
    ): ByteArray =
        withContext(Dispatchers.IO) {
            val clean = prompt.trim()
            if (clean.isEmpty()) throw ModelException("make_image needs a prompt that describes the picture.")
            val request = Request.Builder()
                .url(Endpoints.pollinationsImageUrl(clean, seed, width, height))
                .header("User-Agent", "Rook/1.15.0")
                .get()
                .build()
            val started = System.currentTimeMillis()
            try {
                http.newCall(request).execute().use { response ->
                    val code = response.code
                    val ms = System.currentTimeMillis() - started
                    val type = response.header("Content-Type").orEmpty()
                    if (code !in 200..299) {
                        val retry = response.header("Retry-After")?.toIntOrNull()?.coerceAtLeast(1) ?: 45
                        safeLog("provider=pollinations model=${Endpoints.POLLINATIONS_MODEL} http=$code ms=$ms bytes=0")
                        if (code == 402 || code == 429) {
                            throw ModelException("The free image service is busy. It allows one image per 45 seconds. Try again in $retry seconds.")
                        }
                        throw ModelException("The free image service returned HTTP $code. Try again in a moment.")
                    }
                    val bytes = response.body?.bytes() ?: ByteArray(0)
                    safeLog("provider=pollinations model=${Endpoints.POLLINATIONS_MODEL} http=$code ms=$ms bytes=${bytes.size} type=${type.substringBefore(';')}")
                    val bodyText = if (type.startsWith("image/")) "" else String(bytes, Charsets.UTF_8)
                    checkImageBytes(bytes, type, bodyText)
                    bytes
                }
            } catch (e: IOException) {
                safeLog("provider=pollinations http=0 ms=${System.currentTimeMillis() - started} bytes=0 note=${e.message}")
                throw ModelException("Could not reach the free image service: ${e.message ?: "network error"}")
            }
        }

    /** Turns an edit instruction plus the source picture into a fresh prompt with the Normal vision model, then makes the picture. */
    suspend fun edit(
        instruction: String,
        sourceBytes: ByteArray,
        sourceMime: String,
        width: Int = 768,
        height: Int = width
    ): ByteArray {
        val source = Attachment("source." + extensionForMime(sourceMime), sourceMime, base64 = Base64.encodeToString(sourceBytes, Base64.NO_WRAP))
        val prompt = editPrompt(instruction, source)
        return fetch(prompt, width = width, height = height)
    }

    /** Uses the baked Normal vision model to rewrite an edit instruction into one image prompt. */
    suspend fun editPrompt(instruction: String, source: Attachment): String {
        val eps = Endpoints.forAttachments(BuiltInKeys.normalEndpoints(), true)
        val ep = eps.firstOrNull()
            ?: throw ModelException("Editing a picture needs the Normal vision model, and this build has no key for it.")
        val reply = withContext(Dispatchers.IO) {
            ModelClient().chat(
                ep,
                ImageRequests.EDIT_SYSTEM,
                listOf(ChatMessage("user", ImageRequests.editAsk(instruction), listOf(source)))
            )
        }
        val parsed = Agent.parseReply(reply)
        val prompt = (if (parsed is ParsedReply.Final) parsed.text else reply).trim().trim('"').trim()
        if (prompt.isEmpty()) throw ModelException("The model gave no image prompt for this edit.")
        return prompt.take(600)
    }

    /** One shared guard for every provider: refusal text, empty bytes or a blank placeholder is never a picture. */
    fun checkImageBytes(bytes: ByteArray, contentType: String = "", bodyText: String = "") {
        if (bytes.isEmpty()) throw ModelException(REFUSED_LINE)
        if (bodyText.contains("CONTENT_FILTERED", ignoreCase = true) || String(bytes, Charsets.ISO_8859_1).contains("CONTENT_FILTERED", ignoreCase = true)) {
            throw ModelException(REFUSED_LINE)
        }
        if (bytes.size > MAX_BYTES) throw ModelException("That image is too large to save (over 8 MB).")
        if (!looksLikeImage(bytes) || isBlankPlaceholder(bytes)) throw ModelException(REFUSED_LINE)
    }

    /** True for tiny placeholder images (for example a 1x1 blank JPEG) that some services send on refusal. */
    fun isBlankPlaceholder(bytes: ByteArray): Boolean {
        val size = imageSize(bytes) ?: return true
        return size.first <= 32 || size.second <= 32
    }

    private fun imageSize(bytes: ByteArray): Pair<Int, Int>? {
        if (bytes.size >= 24 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte()) {
            val w = ((bytes[16].toInt() and 0xFF) shl 24) or ((bytes[17].toInt() and 0xFF) shl 16) or ((bytes[18].toInt() and 0xFF) shl 8) or (bytes[19].toInt() and 0xFF)
            val h = ((bytes[20].toInt() and 0xFF) shl 24) or ((bytes[21].toInt() and 0xFF) shl 16) or ((bytes[22].toInt() and 0xFF) shl 8) or (bytes[23].toInt() and 0xFF)
            return w to h
        }
        if (bytes.size > 4 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) {
            var i = 2
            while (i + 8 < bytes.size) {
                if (bytes[i] != 0xFF.toByte()) { i++; continue }
                val marker = bytes[i + 1].toInt() and 0xFF
                if (marker in 0xC0..0xC3 && i + 8 < bytes.size) {
                    val h = ((bytes[i + 5].toInt() and 0xFF) shl 8) or (bytes[i + 6].toInt() and 0xFF)
                    val w = ((bytes[i + 7].toInt() and 0xFF) shl 8) or (bytes[i + 8].toInt() and 0xFF)
                    return w to h
                }
                val len = ((bytes[i + 2].toInt() and 0xFF) shl 8) or (bytes[i + 3].toInt() and 0xFF)
                if (len < 2) return null
                i += 2 + len
            }
            return null
        }
        return null
    }

    fun looksLikeImage(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        val jpeg = bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
        val png = bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() && bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte()
        val webp = bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte()
        return jpeg || png || webp
    }

    /** Picks the real extension from the bytes, so the saved file always matches its content. */
    fun extensionFor(bytes: ByteArray): String {
        if (bytes.size >= 4 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte()) return "png"
        if (bytes.size >= 12 && bytes[0] == 'R'.code.toByte() && bytes[8] == 'W'.code.toByte()) return "webp"
        return "jpg"
    }

    fun mimeForName(name: String): String = when (name.substringAfterLast('.', "").lowercase(Locale.US)) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        else -> "image/jpeg"
    }

    fun extensionForMime(mime: String): String = when (mime.substringBefore(';').trim().lowercase(Locale.US)) {
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        else -> "jpg"
    }

    private fun safeLog(msg: String) {
        try {
            Log.i(TAG, msg)
        } catch (e: Exception) {
        }
    }
}
