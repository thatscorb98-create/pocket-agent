package com.corbin.pocketagent

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

/** Google OAuth scopes Rook asks for. Each group is requested only when the matching tool is connected. */
object GoogleScopes {
    const val GMAIL_READONLY = "https://www.googleapis.com/auth/gmail.readonly"
    const val GMAIL_SEND = "https://www.googleapis.com/auth/gmail.send"
    const val GMAIL_COMPOSE = "https://www.googleapis.com/auth/gmail.compose"
    const val CALENDAR_EVENTS = "https://www.googleapis.com/auth/calendar.events"
    const val DRIVE = "https://www.googleapis.com/auth/drive"

    val GMAIL = listOf(GMAIL_READONLY, GMAIL_SEND, GMAIL_COMPOSE)
    val CALENDAR = listOf(CALENDAR_EVENTS)
    val DRIVE_SCOPES = listOf(DRIVE)
    val WORKSPACE = GMAIL + CALENDAR + DRIVE_SCOPES

    fun label(scope: String): String = when (scope) {
        GMAIL_READONLY -> "read mail"
        GMAIL_SEND -> "send mail"
        GMAIL_COMPOSE -> "compose and save drafts"
        CALENDAR_EVENTS -> "see and edit Google Calendar events"
        DRIVE -> "read and write Google Drive files"
        else -> scope.substringAfterLast('/')
    }
}

class OAuthException(message: String) : Exception(message)

/** Pure OAuth 2.0 + PKCE rules for Google's installed-app loopback flow. Unit-testable without Android. */
object OAuthRules {
    const val AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
    const val TOKEN_URL = "https://oauth2.googleapis.com/token"
    const val USERINFO_URL = "https://www.googleapis.com/oauth2/v3/userinfo"
    const val REFRESH_MARGIN_MS = 60_000L

    data class Pkce(val verifier: String, val challenge: String)
    data class Tokens(val accessToken: String, val refreshToken: String?, val expiresInSec: Long, val scope: String?)

    fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun newVerifier(random: SecureRandom = SecureRandom()): String {
        val b = ByteArray(32)
        random.nextBytes(b)
        return base64Url(b)
    }

    fun challenge(verifier: String): String =
        base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    fun pkce(random: SecureRandom = SecureRandom()): Pkce {
        val v = newVerifier(random)
        return Pkce(v, challenge(v))
    }

    fun state(random: SecureRandom = SecureRandom()): String {
        val b = ByteArray(16)
        random.nextBytes(b)
        return base64Url(b)
    }

    fun enc(v: String): String = URLEncoder.encode(v, "UTF-8").replace("+", "%20")

    /** Incremental consent: existing scopes plus the new ones, no duplicates. */
    fun scopesFor(existing: List<String>, add: List<String>): List<String> =
        (existing + add).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun authUrl(
        clientId: String,
        redirectUri: String,
        scopes: List<String>,
        state: String,
        codeChallenge: String
    ): String {
        val pairs = listOf(
            "client_id" to clientId,
            "redirect_uri" to redirectUri,
            "response_type" to "code",
            "scope" to scopes.joinToString(" "),
            "access_type" to "offline",
            "prompt" to "consent",
            "include_granted_scopes" to "true",
            "state" to state,
            "code_challenge" to codeChallenge,
            "code_challenge_method" to "S256"
        )
        return AUTH_URL + "?" + pairs.joinToString("&") { enc(it.first) + "=" + enc(it.second) }
    }

    fun form(pairs: List<Pair<String, String>>): String =
        pairs.joinToString("&") { enc(it.first) + "=" + enc(it.second) }

    fun tokenExchangeForm(clientId: String, clientSecret: String, code: String, redirectUri: String, codeVerifier: String): String =
        form(
            listOf(
                "code" to code,
                "client_id" to clientId,
                "client_secret" to clientSecret,
                "redirect_uri" to redirectUri,
                "grant_type" to "authorization_code",
                "code_verifier" to codeVerifier
            )
        )

    fun refreshForm(clientId: String, clientSecret: String, refreshToken: String): String =
        form(
            listOf(
                "client_id" to clientId,
                "client_secret" to clientSecret,
                "refresh_token" to refreshToken,
                "grant_type" to "refresh_token"
            )
        )

    fun parseTokens(json: String): Tokens? = try {
        val o = JSONObject(json)
        val access = o.optString("access_token", "").trim()
        if (access.isEmpty()) null
        else Tokens(
            access,
            o.optString("refresh_token", "").trim().ifEmpty { null },
            o.optLong("expires_in", 3600L),
            o.optString("scope", "").trim().ifEmpty { null }
        )
    } catch (e: Exception) {
        null
    }

    fun parseError(json: String): String = try {
        val o = JSONObject(json)
        val e = o.opt("error")
        when (e) {
            is JSONObject -> e.optString("message", o.optString("error_description", "Google sign-in failed."))
            is String -> o.optString("error_description", e)
            else -> o.optString("error_description", json.take(200))
        }
    } catch (e: Exception) {
        json.take(200).ifBlank { "Google sign-in failed." }
    }

    fun expiryFrom(expiresInSec: Long, now: Long): Long = now + expiresInSec.coerceAtLeast(0L) * 1000L

    fun isExpired(expiresAt: Long, now: Long): Boolean = now >= expiresAt - REFRESH_MARGIN_MS

    fun parseRedirect(query: String): Map<String, String> {
        val out = HashMap<String, String>()
        for (pair in query.split("&")) {
            if (pair.isEmpty()) continue
            val k = pair.substringBefore('=')
            val v = pair.substringAfter('=', "")
            out[URLDecoder.decode(k, "UTF-8")] = URLDecoder.decode(v, "UTF-8")
        }
        return out
    }

    fun hasScope(granted: String?, scope: String): Boolean = granted.orEmpty().split(" ").any { it.trim() == scope }

    fun missingScopes(granted: String?, wanted: List<String>): List<String> = wanted.filter { !hasScope(granted, it) }
}

/** Token endpoint calls for the installed-app loopback flow. Base URL is injectable so tests can use a local server. */
class OAuthHttp(
    private val tokenUrl: String = OAuthRules.TOKEN_URL,
    private val userInfoUrl: String = OAuthRules.USERINFO_URL,
    private val http: OkHttpClient = defaultHttp()
) {
    private val formType = "application/x-www-form-urlencoded; charset=utf-8".toMediaType()

    private suspend fun postForm(url: String, form: String): String = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url)
            .post(form.toRequestBody(formType))
            .header("Accept", "application/json")
            .build()
        try {
            http.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (resp.code !in 200..299) throw OAuthException("Google sign-in failed (HTTP ${resp.code}): ${OAuthRules.parseError(body)}")
                body
            }
        } catch (e: IOException) {
            throw OAuthException("Network error talking to Google: ${e.message ?: "unknown error"}")
        }
    }

    suspend fun exchange(clientId: String, clientSecret: String, code: String, redirectUri: String, codeVerifier: String): OAuthRules.Tokens {
        val raw = postForm(tokenUrl, OAuthRules.tokenExchangeForm(clientId, clientSecret, code, redirectUri, codeVerifier))
        return OAuthRules.parseTokens(raw) ?: throw OAuthException("Google sent no access token: ${OAuthRules.parseError(raw)}")
    }

    suspend fun refresh(clientId: String, clientSecret: String, refreshToken: String): OAuthRules.Tokens {
        val raw = postForm(tokenUrl, OAuthRules.refreshForm(clientId, clientSecret, refreshToken))
        return OAuthRules.parseTokens(raw) ?: throw OAuthException("Could not refresh Google sign-in: ${OAuthRules.parseError(raw)}")
    }

    suspend fun email(accessToken: String): String = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url(userInfoUrl).header("Authorization", "Bearer $accessToken").build()
            http.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (resp.code !in 200..299) "" else JSONObject(body).optString("email", "")
            }
        } catch (e: Exception) {
            ""
        }
    }

    companion object {
        fun defaultHttp(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}

/** Result of one Google sign-in attempt. */
sealed class AuthResult {
    data class Ok(val email: String, val scopes: List<String>) : AuthResult()
    data class Error(val message: String) : AuthResult()
}

/**
 * Google sign-in for Rook.
 * Tokens, scopes and the OAuth client credentials live in EncryptedSharedPreferences, never in plain text.
 * Scopes are incremental: connecting Mail asks only for Gmail scopes; connecting Calendar asks only for Calendar.
 */
object GoogleAuth {
    private const val FILE = "rook_google_secure"
    private const val K_CLIENT_ID = "oauth_client_id"
    private const val K_CLIENT_SECRET = "oauth_client_secret"
    private const val K_ACCESS = "access_token"
    private const val K_REFRESH = "refresh_token"
    private const val K_EXPIRES = "expires_at"
    private const val K_SCOPES = "scopes"
    private const val K_EMAIL = "email"

    private fun prefs(context: Context): SharedPreferences? = try {
        val ctx = context.applicationContext
        val key = MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            ctx, FILE, key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (e: Exception) {
        null
    }

    data class Credentials(val clientId: String, val clientSecret: String)

    data class Status(
        val configured: Boolean,
        val connected: Boolean,
        val email: String,
        val scopes: String,
        val hasGmail: Boolean,
        val hasCalendar: Boolean,
        val hasDrive: Boolean = false
    )

    fun credentials(context: Context): Credentials? {
        val p = prefs(context) ?: return null
        val id = p.getString(K_CLIENT_ID, "").orEmpty().trim().ifEmpty { BuildConfig.GOOGLE_OAUTH_CLIENT_ID.trim() }
        val secret = p.getString(K_CLIENT_SECRET, "").orEmpty().trim().ifEmpty { BuildConfig.GOOGLE_OAUTH_CLIENT_SECRET.trim() }
        if (id.isEmpty() || secret.isEmpty()) return null
        return Credentials(id, secret)
    }

    fun saveCredentials(context: Context, clientId: String, clientSecret: String) {
        val p = prefs(context) ?: throw OAuthException("Secure storage is not available on this phone.")
        p.edit().putString(K_CLIENT_ID, clientId.trim()).putString(K_CLIENT_SECRET, clientSecret.trim()).apply()
    }

    fun status(context: Context): Status {
        val p = prefs(context)
        val scopes = p?.getString(K_SCOPES, "").orEmpty()
        val access = p?.getString(K_ACCESS, "").orEmpty()
        val refresh = p?.getString(K_REFRESH, "").orEmpty()
        val hasGmail = GoogleScopes.GMAIL.any { OAuthRules.hasScope(scopes, it) }
        val hasCalendar = OAuthRules.hasScope(scopes, GoogleScopes.CALENDAR_EVENTS)
        val hasDrive = OAuthRules.hasScope(scopes, GoogleScopes.DRIVE)
        return Status(
            configured = credentials(context) != null,
            connected = access.isNotEmpty() || refresh.isNotEmpty(),
            email = p?.getString(K_EMAIL, "").orEmpty(),
            scopes = scopes,
            hasGmail = hasGmail,
            hasCalendar = hasCalendar,
            hasDrive = hasDrive
        )
    }

    /** Drops tokens and granted scopes but keeps the OAuth client ID so Corbin can reconnect quickly. */
    fun disconnect(context: Context) {
        val p = prefs(context) ?: return
        p.edit().remove(K_ACCESS).remove(K_REFRESH).remove(K_EXPIRES).remove(K_SCOPES).remove(K_EMAIL).apply()
    }

    private fun saveTokens(context: Context, tokens: OAuthRules.Tokens, requested: List<String>, email: String) {
        val p = prefs(context) ?: throw OAuthException("Secure storage is not available on this phone.")
        val granted = OAuthRules.scopesFor((tokens.scope.orEmpty().split(" ")).filter { it.isNotBlank() }, requested)
        val editor = p.edit()
            .putString(K_ACCESS, tokens.accessToken)
            .putLong(K_EXPIRES, OAuthRules.expiryFrom(tokens.expiresInSec, System.currentTimeMillis()))
            .putString(K_SCOPES, granted.joinToString(" "))
        if (!tokens.refreshToken.isNullOrEmpty()) editor.putString(K_REFRESH, tokens.refreshToken)
        if (email.isNotBlank()) editor.putString(K_EMAIL, email)
        editor.apply()
    }

    /**
     * Returns a valid access token for [requiredScope], refreshing it when needed.
     * Throws OAuthException with a plain message when Google is not connected or lacks the scope.
     */
    suspend fun accessToken(context: Context, requiredScope: String? = null, http: OAuthHttp = OAuthHttp(), forceRefresh: Boolean = false): String {
        val p = prefs(context) ?: throw OAuthException("Secure storage is not available on this phone, so Google is not connected.")
        val scopes = p.getString(K_SCOPES, "").orEmpty()
        if (requiredScope != null && !OAuthRules.hasScope(scopes, requiredScope)) {
            val what = when {
                requiredScope in GoogleScopes.GMAIL -> "Gmail"
                requiredScope == GoogleScopes.CALENDAR_EVENTS -> "Google Calendar"
                requiredScope == GoogleScopes.DRIVE -> "Google Drive"
                else -> "this Google tool"
            }
            throw OAuthException("$what is not connected yet. Open Tools > Connectors and tap Connect Google.")
        }
        val access = p.getString(K_ACCESS, "").orEmpty()
        val expiresAt = p.getLong(K_EXPIRES, 0L)
        if (!forceRefresh && access.isNotEmpty() && !OAuthRules.isExpired(expiresAt, System.currentTimeMillis())) return access
        val refresh = p.getString(K_REFRESH, "").orEmpty()
        val creds = credentials(context) ?: throw OAuthException("Google client ID is missing. Open Settings > Google sign-in.")
        if (refresh.isEmpty()) throw OAuthException("Google sign-in expired. Open Tools > Connectors and tap Reconnect.")
        val tokens = http.refresh(creds.clientId, creds.clientSecret, refresh)
        val merged = if (tokens.refreshToken == null) tokens.copy(refreshToken = refresh) else tokens
        saveTokens(context, merged, scopes.split(" ").filter { it.isNotBlank() }, "")
        return merged.accessToken
    }

    /** Raw stored access token check used by unit tests and repositories. */
    fun scopeString(context: Context): String = prefs(context)?.getString(K_SCOPES, "").orEmpty()

    /**
     * Runs the installed-app OAuth flow: local loopback listener + browser + PKCE + incremental scopes.
     * Only the scopes in [addScopes] (plus any already granted) are requested.
     */
    suspend fun authorize(
        activity: Activity,
        addScopes: List<String>,
        http: OAuthHttp = OAuthHttp()
    ): AuthResult {
        val creds = credentials(activity)
            ?: return AuthResult.Error("Google sign-in is not set up yet. Open Settings > Google sign-in and paste your OAuth client ID and client secret.")
        val existing = scopeString(activity).split(" ").filter { it.isNotBlank() }
        val scopes = OAuthRules.scopesFor(existing, addScopes)
        val pkce = OAuthRules.pkce()
        val state = OAuthRules.state()
        var server: ServerSocket? = null
        try {
            server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
            val port = server.localPort
            val redirect = "http://127.0.0.1:$port"
            val url = OAuthRules.authUrl(creds.clientId, redirect, scopes, state, pkce.challenge)
            val launched = withContext(Dispatchers.Main) {
                try {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    true
                } catch (e: Exception) {
                    false
                }
            }
            if (!launched) return AuthResult.Error("No browser is available for Google sign-in.")
            val query = withContext(Dispatchers.IO) { waitForRedirect(server!!) }
            if (query == null) return AuthResult.Error("Google sign-in timed out after 3 minutes. Try again.")
            val params = OAuthRules.parseRedirect(query)
            if (params["state"] != state) return AuthResult.Error("Google sign-in returned the wrong state. Try again.")
            val err = params["error"]
            if (!err.isNullOrEmpty()) {
                return AuthResult.Error(
                    if (err == "access_denied") "Google sign-in was cancelled."
                    else "Google sign-in failed: ${params["error_description"] ?: err}"
                )
            }
            val code = params["code"]
            if (code.isNullOrEmpty()) return AuthResult.Error("Google sign-in returned no code. Try again.")
            val tokens = http.exchange(creds.clientId, creds.clientSecret, code, redirect, pkce.verifier)
            val email = http.email(tokens.accessToken)
            saveTokens(activity, tokens, scopes, email)
            return AuthResult.Ok(email, scopeString(activity).split(" ").filter { it.isNotBlank() })
        } catch (e: OAuthException) {
            return AuthResult.Error(e.message ?: "Google sign-in failed.")
        } catch (e: Exception) {
            return AuthResult.Error("Google sign-in failed: ${e.message ?: "unknown error"}")
        } finally {
            runCatching { server?.close() }
        }
    }

    /** Accepts one HTTP request on the loopback listener and returns the decoded response. */
    private fun waitForRedirect(server: ServerSocket): String? {
        return try {
            server.soTimeout = 180_000
            server.accept().use { socket ->
                socket.soTimeout = 10_000
                val reader = socket.getInputStream().bufferedReader(Charsets.UTF_8)
                val line = reader.readLine().orEmpty()
                val target = line.split(" ").getOrNull(1).orEmpty()
                val query = target.substringAfter('?', "")
                val body = "<html><body style=\"background:#05070c;color:#f5f7fb;font-family:sans-serif;padding:32px\"><h2>Rook</h2><p>Google sign-in finished. You can close this tab and return to Rook.</p></body></html>"
                val out = socket.getOutputStream()
                val headers = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.toByteArray(Charsets.UTF_8).size}\r\nConnection: close\r\n\r\n"
                out.write((headers + body).toByteArray(Charsets.UTF_8))
                out.flush()
                query
            }
        } catch (e: Exception) {
            null
        }
    }
}

/** Small JSON REST helper with a bearer token. Base URLs are injectable so tests can use a local HTTP server. */
data class HttpResult(val code: Int, val body: String) {
    val ok: Boolean get() = code in 200..299
}

class GoogleRest(
    private val http: OkHttpClient = OAuthHttp.defaultHttp()
) {
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private suspend fun send(req: Request): HttpResult = withContext(Dispatchers.IO) {
        try {
            http.newCall(req).execute().use { resp ->
                HttpResult(resp.code, resp.body?.string().orEmpty())
            }
        } catch (e: IOException) {
            HttpResult(0, "Network error: ${e.message ?: "unknown error"}")
        }
    }

    suspend fun get(url: String, token: String): HttpResult =
        send(Request.Builder().url(url).header("Authorization", "Bearer $token").header("Accept", "application/json").get().build())

    suspend fun post(url: String, token: String, json: String): HttpResult =
        send(Request.Builder().url(url).header("Authorization", "Bearer $token").post(json.toRequestBody(jsonType)).build())

    suspend fun patch(url: String, token: String, json: String): HttpResult =
        send(Request.Builder().url(url).header("Authorization", "Bearer $token").patch(json.toRequestBody(jsonType)).build())

    suspend fun put(url: String, token: String, json: String): HttpResult =
        send(Request.Builder().url(url).header("Authorization", "Bearer $token").put(json.toRequestBody(jsonType)).build())

    suspend fun delete(url: String, token: String): HttpResult =
        send(Request.Builder().url(url).header("Authorization", "Bearer $token").delete().build())

    companion object {
        fun errorMessage(res: HttpResult, what: String): String {
            val detail = try {
                JSONObject(res.body).optString("error", "") // Gmail returns error.message inside
                    .ifEmpty { JSONObject(res.body).optJSONObject("error")?.optString("message", "").orEmpty() }
            } catch (e: Exception) {
                ""
            }
            val msg = if (detail.isNotBlank()) detail else res.body.take(180)
            return if (res.code == 401) "$what needs Google sign-in again. Open Tools > Connectors and tap Reconnect." else "$what failed (HTTP ${res.code}): $msg"
        }
    }
}
