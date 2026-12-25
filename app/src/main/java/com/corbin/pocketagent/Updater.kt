package com.corbin.pocketagent

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-app update check and APK handoff for Android.
 * Reads the public GitHub releases API with no key. Nothing installs until Update is tapped.
 */
object Updater {
    const val REPO = "thatscorb98-create/pocket-agent"
    const val RELEASES_PATH = "/repos/$REPO/releases?per_page=30"
    const val APK_NAME = "pocket-agent.apk"

    data class Release(val version: String, val size: Long, val apkUrl: String)

    sealed class Check {
        data class Available(val release: Release) : Check()
        object None : Check()
        data class Failed(val error: String) : Check()
    }

    private fun oneLine(text: String): String =
        text.replace(Regex("\\s+"), " ").trim().take(300)

    fun parts(version: String): IntArray? {
        val m = Regex("^v?(\\d+)\\.(\\d+)\\.(\\d+)(?:[-+].*)?$").find(version.trim()) ?: return null
        return intArrayOf(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
    }

    fun isNewer(latest: String, current: String): Boolean {
        val a = parts(latest) ?: return false
        val b = parts(current) ?: return false
        for (i in 0..2) {
            if (a[i] != b[i]) return a[i] > b[i]
        }
        return false
    }

    /** Picks the newest published v* release that is newer than currentVersion. */
    fun pick(releasesJson: String, currentVersion: String): Check {
        return try {
            val arr = JSONArray(releasesJson)
            var bestVersion = ""
            var best: JSONObject? = null
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optBoolean("draft", false)) continue
                val tag = o.optString("tag_name", "")
                val version = Regex("^v(\\d+\\.\\d+\\.\\d+)$").find(tag)?.groupValues?.get(1) ?: continue
                if (best == null || isNewer(version, bestVersion)) {
                    best = o
                    bestVersion = version
                }
            }
            if (best == null || !isNewer(bestVersion, currentVersion)) return Check.None
            val assets = best.optJSONArray("assets") ?: JSONArray()
            var asset: JSONObject? = null
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                if (a.optString("name", "") == APK_NAME) { asset = a; break }
            }
            if (asset == null) {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    if (a.optString("name", "").endsWith(".apk")) { asset = a; break }
                }
            }
            if (asset == null) return Check.Failed("Update v$bestVersion is missing its APK.")
            val url = asset.optString("browser_download_url", "")
            if (url.isBlank()) return Check.Failed("Update v$bestVersion is missing its APK link.")
            Check.Available(Release(bestVersion, asset.optLong("size", 0L), url))
        } catch (e: Exception) {
            Check.Failed("Update check failed: could not read the release list.")
        }
    }

    private fun httpGet(url: String): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 20000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "Rook-Android/${BuildConfig.VERSION_NAME}")
        return try {
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            code to text
        } finally {
            c.disconnect()
        }
    }

    fun checkForUpdate(
        currentVersion: String = BuildConfig.VERSION_NAME,
        apiBase: String = BuildConfig.UPDATE_API_BASE,
        http: (String) -> Pair<Int, String> = ::httpGet
    ): Check {
        val base = apiBase.trim().trimEnd('/')
        return try {
            val (code, body) = http(base + RELEASES_PATH)
            if (code !in 200..299) return Check.Failed("Update check failed: GitHub answered HTTP $code.")
            pick(body, currentVersion)
        } catch (e: Exception) {
            Check.Failed("Update check failed: " + oneLine(e.message ?: "network error"))
        }
    }

    /** Downloads the APK into dest. Returns null on success, or one plain error line. */
    fun download(url: String, dest: File, onProgress: (Long, Long) -> Unit = { _, _ -> }): String? {
        val tmp = File(dest.parentFile, dest.name + ".part")
        var conn: HttpURLConnection? = null
        try {
            dest.parentFile?.mkdirs()
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 30000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Rook-Android/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            if (code !in 200..299) return "Download failed: GitHub answered HTTP $code."
            val total = conn.contentLengthLong
            var got = 0L
            conn.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        got += n
                        onProgress(got, total)
                    }
                }
            }
            if (got <= 0L) {
                tmp.delete()
                return "Download failed: the file was empty."
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.delete()
                return "Download failed: could not save the APK."
            }
            return null
        } catch (e: Exception) {
            tmp.delete()
            return "Download failed: " + oneLine(e.message ?: "network error")
        } finally {
            try { conn?.disconnect() } catch (e: Exception) { }
        }
    }

    /**
     * Opens the system installer for the cached APK. Returns null when the installer opened,
     * or one plain message when the user must allow installs first or the installer failed.
     */
    fun openInstaller(context: Context, apk: File): String? {
        if (!apk.exists() || apk.length() <= 0L) return "Download failed: the APK is missing."
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            return try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                "Allow Rook to install unknown apps, then tap Update again."
            } catch (e: Exception) {
                "Could not open the install permission page."
            }
        }
        return try {
            val uri = FileProvider.getUriForFile(context, context.packageName + ".files", apk)
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            null
        } catch (e: Exception) {
            "Could not open the Android installer: " + oneLine(e.message ?: "unknown error")
        }
    }

    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "size unknown"
        if (bytes >= 1024L * 1024L) return String.format("%.1f MB", bytes / (1024.0 * 1024.0))
        if (bytes >= 1024L) return "${bytes / 1024L} KB"
        return "$bytes bytes"
    }
}
