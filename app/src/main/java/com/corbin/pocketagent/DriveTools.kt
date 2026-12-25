package com.corbin.pocketagent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** One Google Drive account, using the shared Google sign-in token. Read tools never write. */
interface DriveOps {
    suspend fun listFolder(folderId: String): String
    suspend fun search(name: String): String
    suspend fun readText(id: String): String
    suspend fun download(id: String): Pair<String, ByteArray>
    suspend fun upload(name: String, bytes: ByteArray): String
    suspend fun createFolder(name: String): String
    suspend fun shareLink(id: String): String
}

object DriveRules {
    const val BASE = "https://www.googleapis.com/drive/v3/files"
    const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"
    fun enc(v: String): String = URLEncoder.encode(v, "UTF-8").replace("+", "%20")
    fun listUrl(folderId: String): String {
        val f = folderId.trim().ifEmpty { "root" }.replace("'", "\\'")
        return "$BASE?q=" + enc("'$f' in parents and trashed = false") + "&pageSize=30&fields=" + enc("files(id,name,mimeType,size,modifiedTime,webViewLink)")
    }
    fun searchUrl(name: String): String =
        "$BASE?q=" + enc("name contains '${name.trim().replace("'", "\\'")}' and trashed = false") + "&pageSize=30&fields=" + enc("files(id,name,mimeType,size,modifiedTime,webViewLink)")
    fun fileUrl(id: String, fields: String = ""): String =
        "$BASE/${enc(id.trim())}" + (if (fields.isNotBlank()) "?fields=" + enc(fields) else "")
    fun permissionUrl(id: String): String = "$BASE/${enc(id.trim())}/permissions"
    fun fileLink(id: String): String = "https://drive.google.com/file/d/${id.trim()}/view"
}

class DriveException(message: String) : Exception(message)

class DriveClient(
    private val token: String,
    private val http: OkHttpClient = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS).build(),
    private val base: String = DriveRules.BASE,
    private val uploadBase: String = DriveRules.UPLOAD
) {
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private fun send(req: Request): Pair<Int, ByteArray> = try {
        http.newCall(req).execute().use { r -> r.code to (r.body?.bytes() ?: ByteArray(0)) }
    } catch (e: Exception) { 0 to (e.message ?: "network error").toByteArray() }

    private fun error(code: Int, bytes: ByteArray, what: String): String {
        val body = String(bytes, Charsets.UTF_8)
        val detail = try { JSONObject(body).optString("error", "") } catch (e: Exception) { body }
        if (code == 401) return "Google sign-in expired. Open Tools > Connectors and tap Reconnect."
        if (code == 0) return "$what failed: could not reach Google Drive (${body.take(140)})."
        return "$what failed (HTTP $code): ${detail.take(180)}"
    }

    fun listJson(url: String, what: String): String {
        val (code, bytes) = send(Request.Builder().url(url).header("Authorization", "Bearer $token").header("Accept", "application/json").get().build())
        val body = String(bytes, Charsets.UTF_8)
        if (code !in 200..299) return "Error: " + error(code, bytes, what)
        val arr = try { JSONObject(body).optJSONArray("files") } catch (e: Exception) { null }
        if (arr == null || arr.length() == 0) return "No files found in Google Drive."
        val out = StringBuilder("Google Drive files:\n")
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.append(o.optString("name")).append(" — ").append(o.optString("mimeType")).append(" — id: ").append(o.optString("id"))
            if (o.optString("size").isNotBlank()) out.append(" — ").append(o.optString("size")).append(" bytes")
            out.append("\n")
        }
        return out.toString().trim()
    }

    fun readText(id: String): String {
        val meta = send(Request.Builder().url("$base/${DriveRules.enc(id)}?fields=" + DriveRules.enc("id,name,mimeType")).header("Authorization", "Bearer $token").get().build())
        val mt = try { JSONObject(String(meta.second, Charsets.UTF_8)).optString("mimeType") } catch (e: Exception) { "" }
        val url = if (mt.startsWith("application/vnd.google-apps.")) "$base/${DriveRules.enc(id)}/export?mimeType=" + DriveRules.enc("text/plain")
        else "$base/${DriveRules.enc(id)}?alt=media"
        val (code, bytes) = send(Request.Builder().url(url).header("Authorization", "Bearer $token").get().build())
        if (code !in 200..299) return "Error: " + error(code, bytes, "Drive read")
        val text = String(bytes, Charsets.UTF_8)
        return if (text.length > 12000) text.take(12000) + "\n... (cut)" else text
    }

    fun download(id: String, fallbackName: String): Pair<String, ByteArray> {
        val meta = send(Request.Builder().url("$base/${DriveRules.enc(id)}?fields=" + DriveRules.enc("name,mimeType")).header("Authorization", "Bearer $token").get().build())
        val name = try { JSONObject(String(meta.second, Charsets.UTF_8)).optString("name", "") } catch (e: Exception) { "" }.ifBlank { fallbackName.ifBlank { "drive-file" } }
        val (code, bytes) = send(Request.Builder().url("$base/${DriveRules.enc(id)}?alt=media").header("Authorization", "Bearer $token").get().build())
        if (code !in 200..299) throw DriveException(error(code, bytes, "Drive download"))
        return name to bytes
    }

    fun upload(name: String, bytes: ByteArray, folderId: String = ""): String {
        val meta = JSONObject().put("name", name.trim().ifBlank { "rook-file" })
        if (folderId.isNotBlank()) meta.put("parents", org.json.JSONArray().put(folderId.trim()))
        val body = MultipartBody.Builder().setType("multipart/related".toMediaType())
            .addPart(meta.toString().toRequestBody(jsonType))
            .addPart(bytes.toRequestBody("application/octet-stream".toMediaType()))
            .build()
        val (code, resp) = send(Request.Builder().url("$uploadBase?uploadType=multipart&fields=id,name,webViewLink").header("Authorization", "Bearer $token").post(body).build())
        if (code !in 200..299) return "Error: " + error(code, resp, "Drive upload")
        val o = JSONObject(String(resp, Charsets.UTF_8))
        return "Uploaded ${o.optString("name", name)} to Google Drive (id: ${o.optString("id")}). ${o.optString("webViewLink", "")}".trim()
    }

    fun createFolder(name: String): String {
        val meta = JSONObject().put("name", name.trim().ifBlank { "Rook folder" }).put("mimeType", "application/vnd.google-apps.folder")
        val (code, resp) = send(Request.Builder().url("$base?fields=id,name,webViewLink").header("Authorization", "Bearer $token").post(meta.toString().toRequestBody(jsonType)).build())
        if (code !in 200..299) return "Error: " + error(code, resp, "Drive folder")
        val o = JSONObject(String(resp, Charsets.UTF_8))
        return "Created Google Drive folder ${o.optString("name", name)} (id: ${o.optString("id")})."
    }

    fun shareLink(id: String): String {
        val (code, resp) = send(Request.Builder().url("$base/${DriveRules.enc(id)}?fields=" + DriveRules.enc("id,name,webViewLink")).header("Authorization", "Bearer $token").get().build())
        if (code !in 200..299) return "Error: " + error(code, resp, "Drive share link")
        val o = JSONObject(String(resp, Charsets.UTF_8))
        val link = o.optString("webViewLink").ifBlank { DriveRules.fileLink(id) }
        return "Share link for ${o.optString("name", id)}: $link"
    }
}

/** Real Drive operations: one shared Google token, automatic refresh inside GoogleAuth, one retry on 401. */
object RealDriveOps : DriveOps {
    private fun context(): android.content.Context = JobApp.context ?: throw DriveException("Google Drive is not ready. Open the Rook app and try again.")

    private suspend fun <T> withToken(what: String, block: suspend (DriveClient) -> T): T {
        val ctx = context()
        var token = try { GoogleAuth.accessToken(ctx, GoogleScopes.DRIVE) } catch (e: OAuthException) { throw DriveException(e.message ?: "Google Drive is not connected.") }
        var res = try { block(DriveClient(token)) } catch (e: DriveException) {
            if (!(e.message ?: "").contains("expired")) throw e
            token = GoogleAuth.accessToken(ctx, GoogleScopes.DRIVE, forceRefresh = true)
            return block(DriveClient(token))
        }
        val text = res as? String
        if (text != null && text.startsWith("Error: Google sign-in expired")) {
            token = GoogleAuth.accessToken(ctx, GoogleScopes.DRIVE, forceRefresh = true)
            res = block(DriveClient(token))
        }
        return res
    }

    override suspend fun listFolder(folderId: String): String = try { withToken("Drive list") { it.listJson(DriveRules.listUrl(folderId), "Drive list") } } catch (e: Exception) { "Error: ${e.message}" }
    override suspend fun search(name: String): String = try { withToken("Drive search") { it.listJson(DriveRules.searchUrl(name), "Drive search") } } catch (e: Exception) { "Error: ${e.message}" }
    override suspend fun readText(id: String): String = try { withToken("Drive read") { it.readText(id) } } catch (e: Exception) { "Error: ${e.message}" }
    override suspend fun download(id: String): Pair<String, ByteArray> = withToken("Drive download") { it.download(id, "drive-file") }
    override suspend fun upload(name: String, bytes: ByteArray): String = try { withToken("Drive upload") { it.upload(name, bytes) } } catch (e: Exception) { "Error: ${e.message}" }
    override suspend fun createFolder(name: String): String = try { withToken("Drive folder") { it.createFolder(name) } } catch (e: Exception) { "Error: ${e.message}" }
    override suspend fun shareLink(id: String): String = try { withToken("Drive share link") { it.shareLink(id) } } catch (e: Exception) { "Error: ${e.message}" }
}
