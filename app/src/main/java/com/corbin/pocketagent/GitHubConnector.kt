package com.corbin.pocketagent

import android.content.Context
import android.content.SharedPreferences
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/** Small HTTP helper with plain results. No third-party library. */
object HttpX {
    data class Res(val code: Int, val body: String, val headers: Map<String, String> = emptyMap())

    fun call(method: String, url: String, headers: Map<String, String> = emptyMap(), body: String? = null, timeoutMs: Int = 15_000): Res {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = false
                for ((k, v) in headers) setRequestProperty(k, v)
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", headers["Content-Type"] ?: "application/json")
                }
            }
            if (body != null) conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            val hdrs = HashMap<String, String>()
            for ((k, v) in conn.headerFields) {
                if (k != null && v.isNotEmpty()) hdrs[k.lowercase()] = v.joinToString(", ")
            }
            Res(code, text, hdrs)
        } catch (e: Exception) {
            Res(0, (e.javaClass.simpleName + ": " + (e.message ?: "")).take(140))
        } finally {
            conn?.disconnect()
        }
    }
}

// =====================================================================================
// GitHub device flow (public client, no secret)
// =====================================================================================

data class DeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresIn: Long,
    val interval: Long,
    val startedAt: Long
)

sealed class PollResult {
    data object Pending : PollResult()
    data object SlowDown : PollResult()
    data object Expired : PollResult()
    data object Denied : PollResult()
    data class Token(val token: String) : PollResult()
    data class Error(val message: String) : PollResult()
}

/**
 * GitHub device flow against the real endpoints. The client ID is a public app ID; no secret is used.
 * The HTTP post function can be replaced in tests.
 */
class GitHubDeviceFlow(
    private val clientId: String = CLIENT_ID,
    private val post: (String, String) -> HttpX.Res = { url, body ->
        HttpX.call("POST", url, mapOf("Accept" to "application/json", "Content-Type" to "application/x-www-form-urlencoded"), body)
    },
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    sealed class Start {
        data class Ok(val code: DeviceCode) : Start()
        data class Err(val message: String) : Start()
    }

    fun start(scope: String = SCOPE): Start {
        val body = "client_id=" + enc(clientId) + "&scope=" + enc(scope)
        val res = post(DEVICE_CODE_URL, body)
        if (res.code !in 200..299) return Start.Err("GitHub did not answer the code request (" + res.code + "): " + shortError(res.body))
        val json = try { JSONObject(res.body) } catch (e: Exception) { return Start.Err("GitHub sent a reply Rook could not read.") }
        val device = json.optString("device_code")
        val user = json.optString("user_code")
        if (device.isEmpty() || user.isEmpty()) {
            return Start.Err("GitHub said: " + (json.optString("error_description").ifEmpty { json.optString("error", "no code returned") }))
        }
        val uri = json.optString("verification_uri").ifEmpty { "https://github.com/login/device" }
        return Start.Ok(
            DeviceCode(
                deviceCode = device,
                userCode = user,
                verificationUri = uri,
                expiresIn = json.optLong("expires_in", 900L),
                interval = json.optLong("interval", 5L).coerceAtLeast(1L),
                startedAt = clock()
            )
        )
    }

    /** One poll. Call again after code.interval seconds while Pending. */
    fun poll(code: DeviceCode, now: Long = clock()): PollResult {
        if (now - code.startedAt > code.expiresIn * 1000L) return PollResult.Expired
        val body = "client_id=" + enc(clientId) +
            "&device_code=" + enc(code.deviceCode) +
            "&grant_type=" + enc("urn:ietf:params:oauth:grant-type:device_code")
        val res = post(TOKEN_URL, body)
        if (res.code !in 200..299) return PollResult.Error("GitHub did not answer the token request (" + res.code + "): " + shortError(res.body))
        val json = try { JSONObject(res.body) } catch (e: Exception) { return PollResult.Error("GitHub sent a reply Rook could not read.") }
        val token = json.optString("access_token")
        if (token.isNotEmpty()) return PollResult.Token(token)
        return when (json.optString("error")) {
            "authorization_pending" -> PollResult.Pending
            "slow_down" -> PollResult.SlowDown
            "expired_token" -> PollResult.Expired
            "access_denied" -> PollResult.Denied
            else -> PollResult.Error(json.optString("error_description").ifEmpty { json.optString("error", "unknown reply") })
        }
    }

    private fun shortError(body: String): String {
        val t = try { JSONObject(body).optString("error_description").ifEmpty { JSONObject(body).optString("error") } } catch (e: Exception) { "" }
        return (t.ifEmpty { body }).replace(Regex("\\s+"), " ").take(140)
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    companion object {
        const val CLIENT_ID = "Ov23li3oZlZx3H6k8bEl"
        const val SCOPE = "repo workflow"
        const val DEVICE_CODE_URL = "https://github.com/login/device/code"
        const val TOKEN_URL = "https://github.com/login/oauth/access_token"
        const val DEVICE_PAGE = "https://github.com/login/device"
    }
}

// =====================================================================================
// Token storage and connector state machine
// =====================================================================================

interface GitHubTokenStore {
    fun saveToken(token: String)
    fun token(): String?
    fun saveLogin(login: String)
    fun login(): String
    fun clear()
    fun saveScopes(scopes: String) {}
    fun scopes(): String = ""
}

/** Token lives in the app's private SharedPreferences (app data folder only). */
class PrefsGitHubStore(context: Context) : GitHubTokenStore {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences("rook_github", Context.MODE_PRIVATE)
    override fun saveToken(token: String) {
        prefs.edit().putString("token", token).apply()
    }
    override fun token(): String? = prefs.getString("token", "")
    override fun saveLogin(login: String) {
        prefs.edit().putString("login", login).apply()
    }
    override fun login(): String = prefs.getString("login", "") ?: ""
    override fun clear() {
        prefs.edit().remove("token").remove("login").remove("scopes").apply()
    }
    override fun saveScopes(scopes: String) {
        prefs.edit().putString("scopes", scopes).apply()
    }
    override fun scopes(): String = prefs.getString("scopes", "") ?: ""
}

/** Encrypted storage for the waiting device-flow session so it survives activity recreation and process death. */
interface GitHubWaitStore {
    fun save(code: DeviceCode, nextPollAt: Long)
    fun load(): Pair<DeviceCode, Long>?
    fun clear()
}

class PrefsGitHubWait(context: Context) : GitHubWaitStore {
    private val prefs: SharedPreferences? = try {
        val ctx = context.applicationContext
        val key = MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            ctx, "rook_github_secure", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (e: Exception) { null }

    override fun save(code: DeviceCode, nextPollAt: Long) {
        prefs?.edit()?.putString("device_code", code.deviceCode)?.putString("user_code", code.userCode)
            ?.putString("verification_uri", code.verificationUri)?.putLong("expires_in", code.expiresIn)
            ?.putLong("interval", code.interval)?.putLong("started_at", code.startedAt)
            ?.putLong("next_poll_at", nextPollAt)?.apply()
    }

    override fun load(): Pair<DeviceCode, Long>? {
        val p = prefs ?: return null
        val device = p.getString("device_code", "").orEmpty()
        val user = p.getString("user_code", "").orEmpty()
        if (device.isEmpty() || user.isEmpty()) return null
        val code = DeviceCode(
            deviceCode = device,
            userCode = user,
            verificationUri = p.getString("verification_uri", GitHubDeviceFlow.DEVICE_PAGE) ?: GitHubDeviceFlow.DEVICE_PAGE,
            expiresIn = p.getLong("expires_in", 900L),
            interval = p.getLong("interval", 5L),
            startedAt = p.getLong("started_at", 0L)
        )
        return code to p.getLong("next_poll_at", 0L)
    }

    override fun clear() {
        prefs?.edit()?.remove("device_code")?.remove("user_code")?.remove("verification_uri")
            ?.remove("expires_in")?.remove("interval")?.remove("started_at")?.remove("next_poll_at")?.apply()
    }
}

sealed class GitHubState {
    data object Disconnected : GitHubState()
    data class Waiting(val code: DeviceCode) : GitHubState()
    data class Connected(val login: String, val missingScopes: List<String> = emptyList()) : GitHubState()
    data class Failed(val reason: String) : GitHubState()
}

/**
 * Connector state machine: Disconnected -> Waiting (code shown) -> Connected, or Failed.
 * Poll returns the same Waiting state on authorization_pending / slow_down.
 */
class GitHubConnector(
    private val flow: GitHubDeviceFlow,
    private val store: GitHubTokenStore,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val waitStore: GitHubWaitStore? = null
) {
    var state: GitHubState = initial()
        private set

    private fun initial(): GitHubState {
        if (!store.token().isNullOrBlank()) return connectedState()
        val waiting = waitStore?.load()
        if (waiting != null) {
            val (code, _) = waiting
            if (clock() - code.startedAt <= code.expiresIn * 1000L) return GitHubState.Waiting(code)
            waitStore.clear()
        }
        return GitHubState.Disconnected
    }

    private fun connectedState(): GitHubState {
        val scopes = store.scopes().split(" ").filter { it.isNotBlank() }
        val missing = if (scopes.isEmpty()) emptyList() else listOf("repo", "workflow").filter { it !in scopes }
        return GitHubState.Connected(store.login(), missing)
    }

    /** Reloads the saved waiting session or token after a worker or another activity updated storage. */
    fun reload(): GitHubState {
        state = initial()
        return state
    }

    fun start(): GitHubState {
        state = when (val s = flow.start()) {
            is GitHubDeviceFlow.Start.Ok -> {
                waitStore?.save(s.code, clock() + s.code.interval * 1000L)
                GitHubState.Waiting(s.code)
            }
            is GitHubDeviceFlow.Start.Err -> GitHubState.Failed(s.message)
        }
        return state
    }

    fun pollOnce(): GitHubState {
        val cur = state
        if (cur !is GitHubState.Waiting) return cur
        state = when (val r = flow.poll(cur.code, clock())) {
            PollResult.Pending -> {
                waitStore?.save(cur.code, clock() + cur.code.interval * 1000L)
                cur
            }
            PollResult.SlowDown -> {
                val next = cur.code.copy(interval = cur.code.interval + 2L)
                waitStore?.save(next, clock() + next.interval * 1000L)
                GitHubState.Waiting(next)
            }
            PollResult.Expired -> {
                waitStore?.clear()
                GitHubState.Failed("The GitHub code expired. Tap Connect GitHub again to get a new code.")
            }
            PollResult.Denied -> {
                waitStore?.clear()
                GitHubState.Failed("GitHub access was denied. Tap Connect GitHub to try again.")
            }
            is PollResult.Error -> GitHubState.Failed(r.message)
            is PollResult.Token -> {
                store.saveToken(r.token)
                waitStore?.clear()
                connectedState()
            }
        }
        return state
    }

    fun applyIdentity(login: String, scopes: List<String>): GitHubState {
        store.saveLogin(login)
        store.saveScopes(scopes.joinToString(" "))
        state = connectedState()
        return state
    }

    fun setLogin(login: String): GitHubState {
        store.saveLogin(login)
        val s = GitHubState.Connected(login)
        state = s
        return s
    }

    fun disconnect(): GitHubState {
        store.clear()
        waitStore?.clear()
        state = GitHubState.Disconnected
        return state
    }

    fun token(): String? = store.token()?.takeIf { it.isNotBlank() }
}

/** Gives the tools the saved token. Set by the app; nil in tests that do not connect GitHub. */
object GitHubSession {
    @Volatile
    var store: GitHubTokenStore? = null

    @Volatile
    var apiBase: String = "https://api.github.com"

    fun token(): String? = store?.token()?.takeIf { it.isNotBlank() }
}

// =====================================================================================
// GitHub REST client (read tools and write tools; writes only run after approval)
// =====================================================================================

fun interface GitHubHttp {
    fun call(method: String, url: String, body: String?): HttpX.Res
}

class GitHubClient(
    private val token: String,
    private val http: GitHubHttp? = null,
    private val base: String = "https://api.github.com"
) {
    private val transport: GitHubHttp = http ?: GitHubHttp { m, u, b ->
        HttpX.call(
            m, u,
            mapOf(
                "Authorization" to "Bearer $token",
                "Accept" to "application/vnd.github+json",
                "X-GitHub-Api-Version" to "2022-11-28",
                "User-Agent" to "Rook/1.6.0",
                "Content-Type" to "application/json"
            ),
            b
        )
    }
    private fun httpCall(method: String, url: String, body: String?): HttpX.Res = transport.call(method, url, body)

    private fun err(r: HttpX.Res): String {
        if (r.code == 0) return "GitHub is unreachable: " + r.body.take(140)
        val msg = try { JSONObject(r.body).optString("message") } catch (e: Exception) { "" }
        return "GitHub error " + r.code + ": " + (msg.ifEmpty { r.body }).replace(Regex("\\s+"), " ").take(180)
    }

    private fun encPath(s: String): String = s.split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    fun whoAmI(): String = me().first

    /** Account login plus OAuth scopes from the x-oauth-scopes response header. */
    fun me(): Pair<String, List<String>> {
        val r = httpCall("GET", "$base/user", null)
        if (r.code !in 200..299) return "" to emptyList()
        val login = try { JSONObject(r.body).optString("login") } catch (e: Exception) { "" }
        val scopes = r.headers["x-oauth-scopes"].orEmpty().split(",").map { it.trim() }.filter { it.isNotBlank() }
        return login to scopes
    }

    fun listRepos(limit: Int = 20): String {
        val r = httpCall("GET", "$base/user/repos?sort=updated&per_page=" + limit.coerceIn(1, 50), null)
        if (r.code !in 200..299) return err(r)
        val arr = try { JSONArray(r.body) } catch (e: Exception) { return err(r) }
        if (arr.length() == 0) return "No repositories found."
        val out = StringBuilder("Your repositories:\n")
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.append(o.optString("full_name"))
            if (o.optBoolean("private")) out.append(" (private)") else out.append(" (public)")
            val d = o.optString("description")
            if (d.isNotBlank()) out.append(" — ").append(d.take(100))
            out.append("\n")
        }
        return out.toString().trim()
    }

    /** Full names like owner/repo for the repository picker. Empty list when GitHub cannot be read. */
    fun repoNames(limit: Int = 50): List<String> {
        val r = httpCall("GET", "$base/user/repos?sort=updated&per_page=" + limit.coerceIn(1, 100), null)
        if (r.code !in 200..299) return emptyList()
        val arr = try { JSONArray(r.body) } catch (e: Exception) { return emptyList() }
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.optString("full_name")?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        return out
    }

    fun readFile(owner: String, repo: String, path: String, ref: String = ""): String {
        if (owner.isBlank() || repo.isBlank() || path.isBlank()) return "Error: github_read_file needs owner, repo and path."
        val url = "$base/repos/" + encPath(owner) + "/" + encPath(repo) + "/contents/" + encPath(path.trimStart('/')) + (if (ref.isNotBlank()) "?ref=" + URLEncoder.encode(ref, "UTF-8") else "")
        val r = httpCall("GET", url, null)
        if (r.code !in 200..299) return err(r)
        val o = try { JSONObject(r.body) } catch (e: Exception) { return err(r) }
        if (o.optString("type") != "file") return "That path is not a file. It is a " + o.optString("type", "unknown") + "."
        val b64 = o.optString("content").replace("\n", "")
        if (b64.isEmpty()) return "GitHub did not send file content for $path. The file may be too big or binary."
        val bytes = try { Base64.getDecoder().decode(b64) } catch (e: Exception) { return "Error: could not decode $path from GitHub." }
        val text = String(bytes, Charsets.UTF_8)
        val cut = if (text.length > 8000) text.take(8000) + "\n... (cut, $path is " + text.length + " characters)" else text
        return "File $owner/$repo/$path (" + bytes.size + " bytes):\n" + cut
    }

    fun listIssues(owner: String, repo: String, state: String = "open", limit: Int = 10): String {
        if (owner.isBlank() || repo.isBlank()) return "Error: github_list_issues needs owner and repo."
        val st = if (state == "closed" || state == "all") state else "open"
        val r = httpCall("GET", "$base/repos/" + encPath(owner) + "/" + encPath(repo) + "/issues?state=$st&per_page=" + limit.coerceIn(1, 30), null)
        if (r.code !in 200..299) return err(r)
        val arr = try { JSONArray(r.body) } catch (e: Exception) { return err(r) }
        if (arr.length() == 0) return "No " + st + " issues or pull requests in $owner/$repo."
        val out = StringBuilder("Issues and pull requests in $owner/$repo (" + st + "):\n")
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val kind = if (o.has("pull_request")) "PR" else "Issue"
            out.append(kind).append(" #").append(o.optInt("number")).append(": ").append(o.optString("title"))
            out.append(" [").append(o.optString("state")).append("]\n")
        }
        return out.toString().trim()
    }

    fun readIssue(owner: String, repo: String, number: Int): String {
        if (owner.isBlank() || repo.isBlank() || number <= 0) return "Error: github_read_issue needs owner, repo and number."
        val r = httpCall("GET", "$base/repos/" + encPath(owner) + "/" + encPath(repo) + "/issues/$number", null)
        if (r.code !in 200..299) return err(r)
        return try {
            val o = JSONObject(r.body)
            val body = o.optString("body").ifBlank { "(no body)" }.take(4000)
            "Issue #$number in $owner/$repo: " + o.optString("title") + "\nState: " + o.optString("state") +
                "\nBy: " + o.optJSONObject("author")?.optString("login").orEmpty() + "\nComments: " + o.optInt("comments") + "\n\n" + body
        } catch (e: Exception) { err(r) }
    }

    fun readPull(owner: String, repo: String, number: Int): String {
        if (owner.isBlank() || repo.isBlank() || number <= 0) return "Error: github_read_pull needs owner, repo and number."
        val r = httpCall("GET", "$base/repos/" + encPath(owner) + "/" + encPath(repo) + "/pulls/$number", null)
        if (r.code !in 200..299) return err(r)
        return try {
            val o = JSONObject(r.body)
            val body = o.optString("body").ifBlank { "(no body)" }.take(4000)
            val head = o.optJSONObject("head")?.optString("ref").orEmpty()
            val baseRef = o.optJSONObject("base")?.optString("ref").orEmpty()
            "Pull request #$number in $owner/$repo: " + o.optString("title") + "\nState: " + o.optString("state") +
                (if (o.optBoolean("merged")) " (merged)" else "") + "\nBranch: $head -> $baseRef" +
                "\nBy: " + o.optJSONObject("user")?.optString("login").orEmpty() + "\n\n" + body
        } catch (e: Exception) { err(r) }
    }

    fun createIssue(owner: String, repo: String, title: String, body: String): String {
        val r = httpCall("POST", "$base/repos/" + encPath(owner) + "/" + encPath(repo) + "/issues", JSONObject().put("title", title).put("body", body).toString())
        if (r.code !in 200..299) return err(r)
        return try {
            val o = JSONObject(r.body)
            "Created issue #" + o.optInt("number") + " in $owner/$repo: " + o.optString("title") + "\n" + o.optString("html_url")
        } catch (e: Exception) { "Created the issue in $owner/$repo." }
    }

    fun comment(owner: String, repo: String, number: Int, body: String): String {
        val r = httpCall("POST", "$base/repos/" + encPath(owner) + "/" + encPath(repo) + "/issues/$number/comments", JSONObject().put("body", body).toString())
        if (r.code !in 200..299) return err(r)
        return "Posted a comment on #$number in $owner/$repo."
    }

    /** Creates or replaces one file on a branch. Returns "" on success, or a plain error line. */
    fun putFile(owner: String, repo: String, path: String, content: String, message: String, branch: String = "main"): String {
        val url = "$base/repos/" + encPath(owner) + "/" + encPath(repo) + "/contents/" + encPath(path.trimStart('/'))
        val body = JSONObject()
            .put("message", message)
            .put("content", Base64.getEncoder().encodeToString(content.toByteArray(Charsets.UTF_8)))
            .put("branch", branch)
            .toString()
        val r = httpCall("PUT", url, body)
        if (r.code !in 200..299) return err(r)
        return ""
    }

    /** Deletes one file on a branch. Returns "" on success, "GONE" when it was already missing, or a plain error line. */
    fun deleteFile(owner: String, repo: String, path: String, message: String, branch: String = "main"): String {
        val url = "$base/repos/" + encPath(owner) + "/" + encPath(repo) + "/contents/" + encPath(path.trimStart('/'))
        val get = httpCall("GET", url + "?ref=" + URLEncoder.encode(branch, "UTF-8"), null)
        if (get.code == 404) return "GONE"
        if (get.code !in 200..299) return err(get)
        val sha = try { JSONObject(get.body).optString("sha") } catch (e: Exception) { "" }
        if (sha.isBlank()) return "GitHub did not send the file id needed to remove the page."
        val body = JSONObject().put("message", message).put("sha", sha).put("branch", branch).toString()
        val r = httpCall("DELETE", url, body)
        if (r.code == 404) return "GONE"
        if (r.code !in 200..299) return err(r)
        return ""
    }

    fun closeIssue(owner: String, repo: String, number: Int): String {
        val r = httpCall("PATCH", "$base/repos/" + encPath(owner) + "/" + encPath(repo) + "/issues/$number", JSONObject().put("state", "closed").toString())
        if (r.code !in 200..299) return err(r)
        return "Closed issue #$number in $owner/$repo."
    }
}


/** Polls GitHub device flow in WorkManager so leaving the app or killing the process does not lose the code. */
class GitHubPollWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val store = PrefsGitHubStore(applicationContext)
        GitHubSession.store = store
        val wait = PrefsGitHubWait(applicationContext)
        val connector = GitHubConnector(GitHubDeviceFlow(), store, waitStore = wait)
        val s = withContext(Dispatchers.IO) { connector.pollOnce() }
        if (s is GitHubState.Connected) {
            val token = connector.token()
            if (token != null && s.login.isBlank()) {
                val (login, scopes) = withContext(Dispatchers.IO) { try { GitHubClient(token).me() } catch (e: Exception) { "" to emptyList() } }
                if (login.isNotBlank()) connector.applyIdentity(login, scopes)
            }
        }
        if (s is GitHubState.Waiting) schedule(applicationContext, s.code.interval * 1000L)
        return Result.success()
    }

    companion object {
        const val WORK = "github_device_poll"
        fun cancel(context: Context) {
            try { WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK) } catch (e: Exception) { }
        }
        fun schedule(context: Context, delayMs: Long) {
            try {
                val req = OneTimeWorkRequestBuilder<GitHubPollWorker>()
                    .setInitialDelay(delayMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
                    .build()
                WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, req)
            } catch (e: Exception) { }
        }
    }
}
