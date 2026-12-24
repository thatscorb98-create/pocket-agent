package com.corbin.pocketagent

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale

class GmailException(message: String) : Exception(message)

data class GmailMessage(
    val id: String,
    val threadId: String,
    val from: String,
    val to: String,
    val subject: String,
    val date: String,
    val snippet: String,
    val body: String,
    val attachments: List<String> = emptyList()
)

/** Pure Gmail API request builders and response parsers. Unit-testable without Android or network. */
object GmailRules {
    const val BASE = "https://gmail.googleapis.com/gmail/v1/users/me"

    fun enc(v: String): String = java.net.URLEncoder.encode(v, "UTF-8").replace("+", "%20")

    fun listUrl(base: String, query: String, max: Int): String {
        val n = max.coerceIn(1, 25)
        val q = if (query.isBlank()) "" else "&q=" + enc(query.trim())
        return "$base/messages?maxResults=$n$q"
    }

    fun getUrl(base: String, id: String): String = "$base/messages/${enc(id)}?format=full"

    fun metaUrl(base: String, id: String): String =
        "$base/messages/${enc(id)}?format=metadata&metadataHeaders=From&metadataHeaders=To&metadataHeaders=Subject&metadataHeaders=Date"

    fun sendUrl(base: String): String = "$base/messages/send"

    fun draftsUrl(base: String): String = "$base/drafts"

    fun parseIds(json: String): List<String> {
        val out = mutableListOf<String>()
        try {
            val arr = JSONObject(json).optJSONArray("messages") ?: return out
            for (i in 0 until arr.length()) {
                val id = arr.optJSONObject(i)?.optString("id", "").orEmpty()
                if (id.isNotEmpty()) out.add(id)
            }
        } catch (e: Exception) {
        }
        return out
    }

    fun decodeBase64Url(data: String): String {
        val clean = data.trim().replace('-', '+').replace('_', '/').trimEnd('=')
        return try {
            String(Base64.getDecoder().decode(clean), Charsets.UTF_8)
        } catch (e: Exception) {
            ""
        }
    }

    private fun header(payload: JSONObject?, name: String): String {
        val arr = payload?.optJSONArray("headers") ?: return ""
        for (i in 0 until arr.length()) {
            val h = arr.optJSONObject(i) ?: continue
            if (h.optString("name", "").equals(name, ignoreCase = true)) return h.optString("value", "")
        }
        return ""
    }

    /** Walks MIME parts, preferring text/plain; falls back to stripped HTML. */
    private fun extractBody(payload: JSONObject?): String {
        if (payload == null) return ""
        val plain = StringBuilder()
        val html = StringBuilder()
        val attachments = mutableListOf<String>()

        fun walk(part: JSONObject) {
            val mime = part.optString("mimeType", "").lowercase(Locale.US)
            val filename = part.optString("filename", "")
            if (filename.isNotBlank()) attachments.add(filename)
            val data = part.optJSONObject("body")?.optString("data", "").orEmpty()
            if (data.isNotEmpty() && filename.isBlank()) {
                val decoded = decodeBase64Url(data)
                if (mime == "text/plain") plain.append(decoded)
                else if (mime == "text/html") html.append(decoded)
            }
            val parts = part.optJSONArray("parts")
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val child = parts.optJSONObject(i) ?: continue
                    walk(child)
                }
            }
        }
        walk(payload)
        val out = if (plain.isNotBlank()) plain.toString() else BackgroundWeb.htmlToText(html.toString())
        return out.trim()
    }

    fun parseMessage(json: String): GmailMessage? {
        return try {
            val o = JSONObject(json)
            val id = o.optString("id", "")
            if (id.isEmpty()) return null
            val payload = o.optJSONObject("payload")
            val attachments = mutableListOf<String>()
            collectAttachmentNames(payload, attachments)
            GmailMessage(
                id = id,
                threadId = o.optString("threadId", ""),
                from = header(payload, "From"),
                to = header(payload, "To"),
                subject = header(payload, "Subject").ifBlank { "(no subject)" },
                date = header(payload, "Date"),
                snippet = o.optString("snippet", ""),
                body = extractBody(payload),
                attachments = attachments
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun collectAttachmentNames(part: JSONObject?, out: MutableList<String>) {
        if (part == null) return
        if (part.optString("filename", "").isNotBlank()) out.add(part.optString("filename"))
        val parts = part.optJSONArray("parts") ?: return
        for (i in 0 until parts.length()) collectAttachmentNames(parts.optJSONObject(i), out)
    }

    /** RFC 2047 encodes a header value when it has non-ASCII characters. */
    fun encodeHeader(value: String): String {
        val clean = value.replace("\r", " ").replace("\n", " ")
        if (clean.all { it.code in 32..126 }) return clean
        return "=?UTF-8?B?" + Base64.getEncoder().encodeToString(clean.toByteArray(Charsets.UTF_8)) + "?="
    }

    /** Builds a plain-text RFC 822 message. */
    fun buildRaw(to: String, subject: String, body: String): String {
        val fromPart = ""
        val sb = StringBuilder()
        sb.append("To: ").append(to.trim().replace("\r", "").replace("\n", "")).append("\r\n")
        sb.append("Subject: ").append(encodeHeader(subject.trim())).append("\r\n")
        sb.append("MIME-Version: 1.0\r\n")
        sb.append("Content-Type: text/plain; charset=UTF-8\r\n")
        sb.append("Content-Transfer-Encoding: base64\r\n")
        sb.append("\r\n")
        val b64 = Base64.getEncoder().encodeToString(body.toByteArray(Charsets.UTF_8))
        sb.append(b64.chunked(76).joinToString("\r\n"))
        sb.append("\r\n")
        if (fromPart.isNotEmpty()) sb.append(fromPart)
        return sb.toString()
    }

    fun encodeRaw(raw: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(raw.toByteArray(Charsets.UTF_8))

    fun sendJson(to: String, subject: String, body: String): String =
        JSONObject().put("raw", encodeRaw(buildRaw(to, subject, body))).toString()

    fun draftJson(to: String, subject: String, body: String): String =
        JSONObject().put("message", JSONObject().put("raw", encodeRaw(buildRaw(to, subject, body)))).toString()

    /** Plain validation for the compose screen. Returns an error line or null. */
    fun validateDraft(to: String, subject: String, body: String): String? {
        val addr = to.trim()
        if (addr.isEmpty()) return "Add a recipient email address first."
        if (!addr.contains("@") || addr.startsWith("@") || addr.endsWith("@") || addr.contains(" ")) return "That email address does not look right."
        if (body.trim().isEmpty()) return "Write the message first."
        return null
    }

    /** The exact text shown before any mail is sent. */
    fun draftPreview(to: String, subject: String, body: String): String =
        "To: ${to.trim()}\nSubject: ${subject.trim().ifBlank { "(no subject)" }}\n\n${body.trim()}"

    fun summaryPrompt(m: GmailMessage, maxChars: Int = 6000): String =
        "Summarize this email for Corbin in 2 to 4 short sentences. Then list any action he needs to take, if any.\n\n" +
            "From: ${m.from}\nTo: ${m.to}\nDate: ${m.date}\nSubject: ${m.subject}\n\n${m.body.take(maxChars)}"

    fun formatMessageForModel(m: GmailMessage, maxChars: Int = 6000): String {
        val sb = StringBuilder()
        sb.append("From: ").append(m.from).append('\n')
        if (m.to.isNotBlank()) sb.append("To: ").append(m.to).append('\n')
        sb.append("Date: ").append(m.date).append('\n')
        sb.append("Subject: ").append(m.subject).append('\n')
        sb.append("Message id: ").append(m.id).append('\n')
        if (m.attachments.isNotEmpty()) sb.append("Attachments: ").append(m.attachments.joinToString(", ")).append('\n')
        sb.append("\nBody:\n").append(m.body.take(maxChars).ifBlank { m.snippet })
        return sb.toString()
    }

    fun listLine(index: Int, m: GmailMessage): String {
        val brief = m.snippet.replace(Regex("\\s+"), " ").take(120)
        return "#${index + 1} [${m.id}] ${m.subject} | From: ${m.from} | ${m.date}\n    $brief"
    }
}

/** Talks to the Gmail REST API with the connected Google account. Throws GmailException with plain messages. */
class GmailClient(
    private val baseUrl: String = GmailRules.BASE,
    private val tokenProvider: suspend (requiredScope: String) -> String,
    private val rest: GoogleRest = GoogleRest()
) {
    private suspend fun token(scope: String): String = try {
        tokenProvider(scope)
    } catch (e: OAuthException) {
        throw GmailException(e.message ?: "Gmail is not connected.")
    }

    suspend fun search(query: String, max: Int = 8): List<GmailMessage> {
        val token = token(GoogleScopes.GMAIL_READONLY)
        val listed = rest.get(GmailRules.listUrl(baseUrl, query, max), token)
        if (!listed.ok) throw GmailException(GoogleRest.errorMessage(listed, "Gmail search"))
        val ids = GmailRules.parseIds(listed.body)
        val out = mutableListOf<GmailMessage>()
        for (id in ids) {
            val one = rest.get(GmailRules.metaUrl(baseUrl, id), token)
            if (!one.ok) continue
            GmailRules.parseMessage(one.body)?.let { out.add(it) }
        }
        return out
    }

    suspend fun get(id: String): GmailMessage {
        val token = token(GoogleScopes.GMAIL_READONLY)
        val res = rest.get(GmailRules.getUrl(baseUrl, id), token)
        if (!res.ok) throw GmailException(GoogleRest.errorMessage(res, "Gmail read"))
        return GmailRules.parseMessage(res.body) ?: throw GmailException("Gmail returned an unreadable message.")
    }

    suspend fun send(to: String, subject: String, body: String): String {
        val token = token(GoogleScopes.GMAIL_SEND)
        val res = rest.post(GmailRules.sendUrl(baseUrl), token, GmailRules.sendJson(to, subject, body))
        if (!res.ok) throw GmailException(GoogleRest.errorMessage(res, "Gmail send"))
        return try {
            JSONObject(res.body).optString("id", "")
        } catch (e: Exception) {
            ""
        }
    }

    suspend fun createDraft(to: String, subject: String, body: String): String {
        val token = token(GoogleScopes.GMAIL_COMPOSE)
        val res = rest.post(GmailRules.draftsUrl(baseUrl), token, GmailRules.draftJson(to, subject, body))
        if (!res.ok) throw GmailException(GoogleRest.errorMessage(res, "Gmail draft"))
        return try {
            JSONObject(res.body).optString("id", "")
        } catch (e: Exception) {
            ""
        }
    }

    companion object {
        fun forContext(context: android.content.Context): GmailClient = GmailClient(
            baseUrl = GmailRules.BASE,
            tokenProvider = { scope -> GoogleAuth.accessToken(context, scope) }
        )
    }
}

/** Formats the current date for message headers when no Date header is present. */
object MailText {
    fun now(): String = SimpleDateFormat("EEE, dd MMM yyyy HH:mm", Locale.US).format(Date())
}
