package com.corbin.pocketagent

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Rook's own AgentMail inbox. Only one inbox, marked with our own client_id, is ever used. */
data class OwnInbox(val address: String, val inboxId: String)

data class EmailMessage(
    val id: String,
    val from: String,
    val subject: String,
    val timestamp: String,
    val preview: String,
    val body: String,
    val unread: Boolean
)

data class EmailSendOutcome(val ok: Boolean, val line: String, val rateLimited: Boolean = false)

interface OwnEmailState {
    fun loadInbox(): OwnInbox?
    fun saveInbox(inbox: OwnInbox)
    fun sendTimes(): List<Long>
    fun saveSendTimes(times: List<Long>)
    fun saveDraft(draft: JSONObject)
    fun drafts(): List<JSONObject>
    fun deleteDraft(id: String)
}

/** Used by JVM tests and as a safe fallback when no Android context is attached. */
class MemoryOwnEmailState : OwnEmailState {
    private var inbox: OwnInbox? = null
    private var times: List<Long> = emptyList()
    private val savedDrafts = mutableListOf<JSONObject>()

    override fun loadInbox(): OwnInbox? = inbox
    override fun saveInbox(inbox: OwnInbox) { this.inbox = inbox }
    override fun sendTimes(): List<Long> = times
    override fun saveSendTimes(times: List<Long>) { this.times = times }
    override fun saveDraft(draft: JSONObject) {
        savedDrafts.removeAll { it.optString("id") == draft.optString("id") }
        savedDrafts.add(0, draft)
        while (savedDrafts.size > 5) savedDrafts.removeAt(savedDrafts.size - 1)
    }
    override fun drafts(): List<JSONObject> = savedDrafts.toList()
    override fun deleteDraft(id: String) { savedDrafts.removeAll { it.optString("id") == id } }
}

class PrefsOwnEmailState(context: Context) : OwnEmailState {
    private val prefs = context.applicationContext.getSharedPreferences("rook_own_email", Context.MODE_PRIVATE)

    override fun loadInbox(): OwnInbox? {
        val address = prefs.getString("address", "")?.trim().orEmpty()
        val inboxId = prefs.getString("inbox_id", "")?.trim().orEmpty()
        if (address.isEmpty() || inboxId.isEmpty()) return null
        return OwnInbox(address, inboxId)
    }

    override fun saveInbox(inbox: OwnInbox) {
        prefs.edit().putString("address", inbox.address).putString("inbox_id", inbox.inboxId).apply()
    }

    override fun sendTimes(): List<Long> {
        val out = mutableListOf<Long>()
        try {
            val arr = JSONArray(prefs.getString("send_times", "[]") ?: "[]")
            for (i in 0 until arr.length()) out.add(arr.optLong(i))
        } catch (e: Exception) { }
        return out
    }

    override fun saveSendTimes(times: List<Long>) {
        val arr = JSONArray()
        for (t in times) arr.put(t)
        prefs.edit().putString("send_times", arr.toString()).apply()
    }

    override fun saveDraft(draft: JSONObject) {
        val arr = JSONArray()
        arr.put(draft)
        val old = drafts()
        for (d in old) {
            if (d.optString("id") != draft.optString("id") && arr.length() < 5) arr.put(d)
        }
        prefs.edit().putString("drafts", arr.toString()).apply()
    }

    override fun drafts(): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        try {
            val arr = JSONArray(prefs.getString("drafts", "[]") ?: "[]")
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        } catch (e: Exception) { }
        return out
    }

    override fun deleteDraft(id: String) {
        val arr = JSONArray()
        for (d in drafts()) if (d.optString("id") != id) arr.put(d)
        prefs.edit().putString("drafts", arr.toString()).apply()
    }
}

object OwnEmailRules {
    const val BASE = "https://api.agentmail.to/v0"
    const val CLIENT_ID = "rook-own-inbox-v1"
    const val PREFERRED_USERNAME = "rook"
    const val DISPLAY_NAME = "Rook"
    const val SEND_LIMIT_PER_HOUR = 5
    const val UNAVAILABLE = "Email is not available right now"
    const val ABL_OFF = "Email: off"
    const val AS_CORBIN = "This email goes out as Corbin, from Rook's own address."

    fun unavailableLine(): String = "$UNAVAILABLE. The draft is saved."
    fun rateLimitLine(limit: Int = SEND_LIMIT_PER_HOUR): String =
        "Email send limit reached: $limit emails per hour. Try again later. The draft is saved."

    /** Reads address text from a string, array of strings/objects, or an object. */
    fun addressText(v: Any?): String {
        return when (v) {
            null -> ""
            is String -> v.trim()
            is JSONArray -> {
                val parts = mutableListOf<String>()
                for (i in 0 until v.length()) {
                    val one = addressText(v.opt(i))
                    if (one.isNotBlank()) parts.add(one)
                }
                parts.joinToString(", ")
            }
            is JSONObject -> {
                val direct = v.optString("email").ifBlank { v.optString("address") }.trim()
                if (direct.isNotBlank()) direct else addressText(v.optJSONArray("addresses"))
            }
            else -> v.toString().trim()
        }
    }

    /**
     * Returns the inbox only when it is Rook's own. AgentMail's list can omit client_id,
     * so a missing client_id is matched by the exact display name "Rook". Other inboxes are ignored.
     */
    fun ownFromInboxObject(o: JSONObject): OwnInbox? {
        val cid = o.optString("client_id").trim()
        val mine = if (cid.isNotBlank()) cid == CLIENT_ID else o.optString("display_name").trim() == DISPLAY_NAME
        if (!mine) return null
        val address = o.optString("email").trim().ifBlank { o.optString("inbox_id").trim() }
        val inboxId = o.optString("inbox_id").trim().ifBlank { o.optString("id").trim() }.ifBlank { address }
        if (address.isBlank() || inboxId.isBlank()) return null
        if (o.optBoolean("deleted", false)) return null
        return OwnInbox(address, inboxId)
    }

    fun ownFromInboxList(body: String): OwnInbox? {
        return try {
            val trimmed = body.trim()
            val arr: JSONArray = if (trimmed.startsWith("[")) JSONArray(trimmed) else {
                val root = JSONObject(trimmed)
                if (root.has("inbox_id")) return ownFromInboxObject(root)
                root.optJSONArray("inboxes") ?: root.optJSONArray("data") ?: JSONArray()
            }
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                ownFromInboxObject(o)?.let { return it }
            }
            null
        } catch (e: Exception) { null }
    }

    fun createBody(username: String?): String {
        val o = JSONObject().put("display_name", DISPLAY_NAME).put("client_id", CLIENT_ID)
        if (!username.isNullOrBlank()) o.put("username", username)
        return o.toString()
    }

    fun parseCreated(body: String): OwnInbox? {
        return try {
            val o = JSONObject(body)
            val address = o.optString("email").trim().ifBlank { o.optString("inbox_id").trim() }
            val inboxId = o.optString("inbox_id").trim().ifBlank { o.optString("id").trim() }.ifBlank { address }
            if (address.isBlank() || inboxId.isBlank()) null else OwnInbox(address, inboxId)
        } catch (e: Exception) { null }
    }

    /** Plain text only. HTML is never read or rendered. */
    fun plainText(o: JSONObject): String {
        val extracted = o.optString("extracted_text").trim()
        val text = o.optString("text").trim()
        val preview = o.optString("preview").trim().ifBlank { o.optString("snippet").trim() }
        return when {
            extracted.isNotBlank() -> extracted
            text.isNotBlank() -> text
            preview.isNotBlank() -> preview
            else -> "(This message has no readable plain text.)"
        }
    }

    fun parseMessage(o: JSONObject, withBody: Boolean = false): EmailMessage? {
        val id = o.optString("message_id").trim().ifBlank { o.optString("id").trim() }
        if (id.isBlank()) return null
        val labels = o.optJSONArray("labels") ?: JSONArray()
        var unread = false
        for (i in 0 until labels.length()) {
            if (labels.optString(i).equals("unread", ignoreCase = true)) unread = true
        }
        val body = if (withBody) plainText(o) else ""
        val preview = o.optString("preview").trim().ifBlank { o.optString("snippet").trim() }
            .replace(Regex("\\s+"), " ").take(160)
        return EmailMessage(
            id = id,
            from = addressText(o.opt("from")).ifBlank { o.optString("from_").trim() },
            subject = o.optString("subject").trim().ifBlank { "(no subject)" },
            timestamp = o.optString("timestamp").trim().ifBlank { o.optString("created_at").trim() },
            preview = preview,
            body = body,
            unread = unread
        )
    }

    fun parseMessages(body: String): List<EmailMessage> {
        val out = mutableListOf<EmailMessage>()
        try {
            val trimmed = body.trim()
            val arr: JSONArray = if (trimmed.startsWith("[")) JSONArray(trimmed) else {
                val o = JSONObject(trimmed)
                o.optJSONArray("messages") ?: o.optJSONArray("data") ?: JSONArray()
            }
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                parseMessage(m, false)?.let { out.add(it) }
            }
        } catch (e: Exception) { }
        return out
    }

    fun senderAddress(from: String): String {
        val m = Regex("<([^<>\\s]+@[^<>\\s]+)>").find(from)
        if (m != null) return m.groupValues[1].trim()
        val m2 = Regex("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}").find(from)
        return m2?.value?.trim() ?: from.trim()
    }

    fun formatTime(raw: String): String {
        if (raw.isBlank()) return ""
        return try {
            val instant = java.time.Instant.parse(raw)
            SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date.from(instant))
        } catch (e: Exception) {
            try {
                val cleaned = raw.replace(" ", "T").take(19)
                val instant = java.time.LocalDateTime.parse(cleaned).atZone(java.time.ZoneId.systemDefault()).toInstant()
                SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date.from(instant))
            } catch (e2: Exception) {
                raw.take(19)
            }
        }
    }

    fun approvalDetail(from: String, to: String, subject: String, text: String): String =
        "From: ${from.ifBlank { "(no address yet)" }}\nTo: $to\nSubject: $subject\n\n$text\n\n$AS_CORBIN"
}

class OwnEmailService(
    private val key: String,
    private val state: OwnEmailState,
    private val http: suspend (String, String, Map<String, String>, String?, Int) -> HttpX.Res = { m, u, h, b, t -> HttpX.call(m, u, h, b, t) },
    private val incognito: () -> Boolean = { false },
    private val now: () -> Long = { System.currentTimeMillis() },
    private val onSaved: (OwnInbox) -> Unit = {}
) {
    private val mutex = Mutex()

    fun stored(): OwnInbox? = if (incognito()) null else state.loadInbox()

    private fun headers(): Map<String, String> = mapOf(
        "Authorization" to "Bearer ${key.trim()}",
        "Content-Type" to "application/json",
        "Accept" to "application/json"
    )

    private suspend fun callIo(method: String, url: String, body: String?, timeoutMs: Int): HttpX.Res =
        withContext(Dispatchers.IO) { http(method, url, headers(), body, timeoutMs) }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun remember(inbox: OwnInbox) {
        state.saveInbox(inbox)
        try { onSaved(inbox) } catch (e: Exception) { }
    }

    /**
     * Creates one inbox on first run and reuses it forever. If the key already has other inboxes,
     * they are ignored: only our client_id counts, never list[0].
     */
    suspend fun ensureInbox(): OwnInbox? {
        if (incognito()) return null
        state.loadInbox()?.let { return it }
        if (key.isBlank()) return null
        return mutex.withLock {
            state.loadInbox()?.let { return@withLock it }
            val list = callIo("GET", "${OwnEmailRules.BASE}/inboxes?limit=100", null, 25_000)
            if (list.code !in 200..299) return@withLock null
            OwnEmailRules.ownFromInboxList(list.body)?.let {
                remember(it)
                return@withLock it
            }
            var res = callIo("POST", "${OwnEmailRules.BASE}/inboxes", OwnEmailRules.createBody(OwnEmailRules.PREFERRED_USERNAME), 30_000)
            if (res.code !in 200..299 && res.code in listOf(400, 403, 409, 422)) {
                // Username may already be taken. Retry with the same client_id, without a username.
                res = callIo("POST", "${OwnEmailRules.BASE}/inboxes", OwnEmailRules.createBody(null), 30_000)
            }
            if (res.code !in 200..299) return@withLock null
            val created = OwnEmailRules.parseCreated(res.body) ?: return@withLock null
            remember(created)
            created
        }
    }

    suspend fun listMessages(limit: Int = 20): List<EmailMessage>? {
        if (incognito()) return null
        val inbox = ensureInbox() ?: return null
        val res = callIo("GET", "${OwnEmailRules.BASE}/inboxes/${enc(inbox.inboxId)}/messages?limit=${limit.coerceIn(1, 50)}", null, 25_000)
        if (res.code !in 200..299) return null
        return OwnEmailRules.parseMessages(res.body)
    }

    suspend fun readMessage(id: String): EmailMessage? {
        if (incognito() || id.isBlank()) return null
        val inbox = ensureInbox() ?: return null
        val res = callIo("GET", "${OwnEmailRules.BASE}/inboxes/${enc(inbox.inboxId)}/messages/${enc(id)}", null, 25_000)
        if (res.code !in 200..299) return null
        return try {
            OwnEmailRules.parseMessage(JSONObject(res.body), true)
        } catch (e: Exception) { null }
    }

    suspend fun markRead(id: String): Boolean {
        if (incognito() || id.isBlank()) return false
        val inbox = ensureInbox() ?: return false
        val body = JSONObject().put("add_labels", JSONArray().put("read")).put("remove_labels", JSONArray().put("unread")).toString()
        val res = callIo("PATCH", "${OwnEmailRules.BASE}/inboxes/${enc(inbox.inboxId)}/messages/${enc(id)}", body, 25_000)
        return res.code in 200..299
    }

    suspend fun deleteMessage(id: String): Boolean {
        if (incognito() || id.isBlank()) return false
        val inbox = ensureInbox() ?: return false
        val res = callIo("DELETE", "${OwnEmailRules.BASE}/inboxes/${enc(inbox.inboxId)}/messages/${enc(id)}", null, 25_000)
        return res.code in 200..299
    }

    /** Makes a real AgentMail draft in Rook's own inbox. Returns the draft id, or null on failure. */
    suspend fun createDraft(to: String, subject: String, text: String): String? {
        if (incognito()) return null
        val inbox = ensureInbox() ?: return null
        val body = JSONObject().put("subject", subject).put("text", text)
        if (to.isNotBlank()) body.put("to", JSONArray().put(to))
        val res = callIo("POST", "${OwnEmailRules.BASE}/inboxes/${enc(inbox.inboxId)}/drafts", body.toString(), 25_000)
        if (res.code !in 200..299) return null
        return try {
            val o = JSONObject(res.body)
            o.optString("draft_id").ifBlank { o.optString("id") }.ifBlank { "draft" }
        } catch (e: Exception) { "draft" }
    }

    private fun recentSendTimes(): List<Long> {
        val cutoff = now() - 3_600_000L
        return state.sendTimes().filter { it > cutoff && it <= now() + 60_000L }
    }

    fun sendLimitMessage(): String? =
        if (recentSendTimes().size >= OwnEmailRules.SEND_LIMIT_PER_HOUR) OwnEmailRules.rateLimitLine() else null

    suspend fun send(to: String, subject: String, text: String): EmailSendOutcome {
        if (incognito()) return EmailSendOutcome(false, OwnEmailRules.ABL_OFF)
        val inbox = ensureInbox() ?: return EmailSendOutcome(false, OwnEmailRules.unavailableLine())
        sendLimitMessage()?.let { return EmailSendOutcome(false, it, rateLimited = true) }
        val body = JSONObject().put("to", JSONArray().put(to)).put("subject", subject).put("text", text).toString()
        val res = callIo("POST", "${OwnEmailRules.BASE}/inboxes/${enc(inbox.inboxId)}/messages/send", body, 30_000)
        if (res.code !in 200..299) return EmailSendOutcome(false, OwnEmailRules.unavailableLine())
        state.saveSendTimes(recentSendTimes() + now())
        return EmailSendOutcome(true, "Sent to $to from ${inbox.address}.")
    }

    /** Keeps a local draft so a failed send or rate limit never loses what Corbin wrote. */
    fun keepDraft(id: String, to: String, subject: String, text: String, status: String = "not sent") {
        if (incognito()) return
        try {
            state.saveDraft(
                JSONObject()
                    .put("id", id.ifBlank { "draft-" + now() })
                    .put("to", to)
                    .put("subject", subject)
                    .put("text", text)
                    .put("status", status)
                    .put("createdAt", now())
            )
        } catch (e: Exception) { }
    }

    fun drafts(): List<JSONObject> = if (incognito()) emptyList() else state.drafts()
    fun deleteDraft(id: String) {
        if (!incognito()) state.deleteDraft(id)
    }
}

/** One shared service per app process, backed by SharedPreferences and synced to desktop. */
object OwnEmailRuntime {
    @Volatile private var state: OwnEmailState? = null
    @Volatile private var service: OwnEmailService? = null

    fun init(context: Context) {
        if (service != null) return
        synchronized(this) {
            if (service == null) {
                val st = PrefsOwnEmailState(context.applicationContext)
                state = st
                service = OwnEmailService(
                    key = BuiltInKeys.agentmail.trim(),
                    state = st,
                    onSaved = { inbox ->
                        try { SyncManager.saveOwnEmailRecord(inbox.address, inbox.inboxId) } catch (e: Exception) { }
                    }
                )
            }
        }
    }

    fun service(): OwnEmailService {
        service?.let { return it }
        synchronized(this) {
            if (service == null) {
                val st = MemoryOwnEmailState()
                state = st
                service = OwnEmailService(key = BuiltInKeys.agentmail.trim(), state = st)
            }
        }
        return service!!
    }

    fun address(): String = try { service().stored()?.address.orEmpty() } catch (e: Exception) { "" }

    /** Copies a phone-synced address into local settings when this device has none yet. */
    fun onPulled() {
        try {
            val rec = SyncManager.ownEmailRecord() ?: return
            val st = state ?: return
            if (st.loadInbox() == null && rec.first.isNotBlank()) {
                st.saveInbox(OwnInbox(rec.first, rec.second.ifBlank { rec.first }))
            }
        } catch (e: Exception) { }
    }
}
