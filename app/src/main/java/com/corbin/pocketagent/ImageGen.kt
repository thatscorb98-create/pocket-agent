package com.corbin.pocketagent

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Free, keyless image generation through Pollinations Free API Classic. */
object ImageGen {
    private const val TAG = "RookImage"
    private const val MAX_BYTES = 8 * 1024 * 1024
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun fetch(prompt: String, seed: Long = System.currentTimeMillis() % 1_000_000L): ByteArray =
        withContext(Dispatchers.IO) {
            val clean = prompt.trim()
            if (clean.isEmpty()) throw ModelException("make_image needs a prompt that describes the picture.")
            val request = Request.Builder()
                .url(Endpoints.pollinationsImageUrl(clean, seed))
                .header("User-Agent", "Rook/1.1.1")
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
                        safeLog("provider=pollinations http=$code ms=$ms bytes=0")
                        if (code == 402 || code == 429) {
                            throw ModelException("The free image service is busy. It allows one image per 45 seconds. Try again in $retry seconds.")
                        }
                        throw ModelException("The free image service returned HTTP $code. Try again in a moment.")
                    }
                    val bytes = response.body?.bytes() ?: ByteArray(0)
                    safeLog("provider=pollinations http=$code ms=$ms bytes=${bytes.size} type=${type.substringBefore(';')}")
                    if (bytes.isEmpty()) throw ModelException("The image service returned an empty image.")
                    if (bytes.size > MAX_BYTES) throw ModelException("That image is too large to save (over 8 MB).")
                    if (!looksLikeImage(bytes)) throw ModelException("The image service did not return an image. Try again in a moment.")
                    bytes
                }
            } catch (e: IOException) {
                safeLog("provider=pollinations http=0 ms=${System.currentTimeMillis() - started} bytes=0 note=${e.message}")
                throw ModelException("Could not reach the free image service: ${e.message ?: "network error"}")
            }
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

    private fun safeLog(msg: String) {
        try {
            Log.i(TAG, msg)
        } catch (e: Exception) {
        }
    }
}
