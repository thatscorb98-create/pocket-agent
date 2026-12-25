package com.corbin.pocketagent

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FeaturesV120Test {
    private fun tempDir(): File = Files.createTempDirectory("rook-v120").toFile()
    private fun call(name: String, args: String = "{}") = ToolCall(name, JSONObject(args))

    // ---------- OAuth rules ----------

    @Test
    fun pkceMatchesRfcVector() {
        val v = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", OAuthRules.challenge(v))
        val p = OAuthRules.pkce()
        assertTrue(p.verifier.length >= 43)
        assertEquals(OAuthRules.challenge(p.verifier), p.challenge)
    }

    @Test
    fun incrementalScopesNeverAddMailForCalendarOnly() {
        val calOnly = OAuthRules.scopesFor(emptyList(), GoogleScopes.CALENDAR)
        assertEquals(listOf(GoogleScopes.CALENDAR_EVENTS), calOnly)
        assertFalse(calOnly.any { it.contains("gmail") })
        val both = OAuthRules.scopesFor(calOnly, GoogleScopes.GMAIL)
        assertTrue(both.contains(GoogleScopes.CALENDAR_EVENTS))
        assertTrue(both.contains(GoogleScopes.GMAIL_READONLY))
        assertTrue(both.contains(GoogleScopes.GMAIL_SEND))
        assertTrue(both.contains(GoogleScopes.GMAIL_COMPOSE))
        assertEquals(both.size, both.distinct().size)
        val url = OAuthRules.authUrl("cid.apps.googleusercontent.com", "http://127.0.0.1:1234", calOnly, "st", "chal")
        assertTrue(url.startsWith(OAuthRules.AUTH_URL + "?"))
        assertTrue(url.contains("include_granted_scopes=true"))
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(url.contains("redirect_uri=http%3A%2F%2F127.0.0.1%3A1234"))
        assertFalse(url.contains("gmail"))
        val mailUrl = OAuthRules.authUrl("cid", "http://127.0.0.1:1", GoogleScopes.GMAIL, "st", "chal")
        assertTrue(mailUrl.contains("gmail.send"))
        assertFalse(mailUrl.contains("calendar"))
    }

    @Test
    fun tokenParsingAndExpiry() {
        val t = OAuthRules.parseTokens("""{"access_token":"at","refresh_token":"rt","expires_in":3600,"scope":"https://www.googleapis.com/auth/gmail.readonly https://www.googleapis.com/auth/calendar.events"}""")
        assertNotNull(t)
        assertEquals("at", t!!.accessToken)
        assertEquals("rt", t.refreshToken)
        assertTrue(OAuthRules.hasScope(t.scope, GoogleScopes.GMAIL_READONLY))
        assertTrue(OAuthRules.hasScope(t.scope, GoogleScopes.CALENDAR_EVENTS))
        assertFalse(OAuthRules.hasScope(t.scope, GoogleScopes.GMAIL_SEND))
        assertEquals(listOf(GoogleScopes.GMAIL_SEND, GoogleScopes.GMAIL_COMPOSE), OAuthRules.missingScopes(t.scope, GoogleScopes.GMAIL))
        assertNull(OAuthRules.parseTokens("""{"error":"invalid_grant"}"""))
        val exp = OAuthRules.expiryFrom(3600, 1_000_000L)
        assertFalse(OAuthRules.isExpired(exp, 1_000_000L))
        assertTrue(OAuthRules.isExpired(exp, 1_000_000L + 3_540_000L))
        val red = OAuthRules.parseRedirect("code=abc%2F123&state=s1&scope=a+b")
        assertEquals("abc/123", red["code"])
        assertEquals("s1", red["state"])
        assertEquals("Google said no", OAuthRules.parseError("""{"error":"access_denied","error_description":"Google said no"}"""))
        assertEquals("bad request", OAuthRules.parseError("""{"error":{"code":400,"message":"bad request"}}"""))
    }

    /** Tiny loopback HTTP server on a raw socket, so tests can exercise the real HTTP clients. */
    private class LocalHttp(private val handler: (String, String, String) -> Pair<Int, String>) : AutoCloseable {
        private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val base: String = "http://127.0.0.1:${server.localPort}"
        private val thread = Thread {
            while (!server.isClosed) {
                try {
                    server.accept().use { sock ->
                        sock.soTimeout = 5000
                        val input = sock.getInputStream()
                        val reqLine = readHeaderLine(input) ?: return@use
                        val parts = reqLine.split(" ")
                        val method = parts.getOrElse(0) { "GET" }
                        val uri = parts.getOrElse(1) { "/" }
                        var length = 0
                        while (true) {
                            val h = readHeaderLine(input) ?: break
                            if (h.isEmpty()) break
                            if (h.lowercase().startsWith("content-length:")) length = h.substringAfter(":").trim().toIntOrNull() ?: 0
                        }
                        val bodyBytes = ByteArray(length)
                        var off = 0
                        while (off < length) {
                            val n = input.read(bodyBytes, off, length - off)
                            if (n < 0) break
                            off += n
                        }
                        val (code, out) = handler(method, uri, String(bodyBytes, 0, off, Charsets.UTF_8))
                        val bytes = out.toByteArray(Charsets.UTF_8)
                        val head = "HTTP/1.1 $code ${if (code in 200..299) "OK" else "ERR"}\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                        val os = sock.getOutputStream()
                        os.write(head.toByteArray(Charsets.UTF_8))
                        os.write(bytes)
                        os.flush()
                    }
                } catch (e: Exception) {
                    if (server.isClosed) break
                }
            }
        }

        init {
            thread.isDaemon = true
            thread.start()
        }

        private fun readHeaderLine(input: java.io.InputStream): String? {
            val sb = StringBuilder()
            while (true) {
                val c = input.read()
                if (c < 0) return if (sb.isEmpty()) null else sb.toString()
                if (c == '\n'.code) {
                    if (sb.isNotEmpty() && sb[sb.length - 1] == '\r') sb.setLength(sb.length - 1)
                    return sb.toString()
                }
                sb.append(c.toChar())
            }
        }

        override fun close() {
            runCatching { server.close() }
        }
    }

    private fun <T> withServer(handler: (String, String, String) -> Pair<Int, String>, block: suspend (String) -> T): T {
        val server = LocalHttp(handler)
        return try {
            runBlocking { block(server.base) }
        } finally {
            server.close()
        }
    }

    @Test
    fun oauthHttpExchangeAndRefreshAgainstLocalServer() = withServer({ method, uri, body ->
        when {
            uri == "/token" && body.contains("code=bad") -> 400 to """{"error":"invalid_grant","error_description":"Bad code"}"""
            uri == "/token" && body.contains("grant_type=authorization_code") -> 200 to """{"access_token":"at1","refresh_token":"rt1","expires_in":3600,"scope":"${GoogleScopes.CALENDAR_EVENTS}"}"""
            uri == "/token" && body.contains("grant_type=refresh_token") -> 200 to """{"access_token":"at2","expires_in":3600}"""
            uri == "/token" -> 400 to """{"error":"invalid_grant","error_description":"Bad code"}"""
            uri == "/userinfo" -> 200 to """{"email":"corbin@example.com"}"""
            else -> 404 to "{}"
        }
    }, { base ->
        val http = OAuthHttp(base + "/token", base + "/userinfo")
        val t = http.exchange("cid", "sec", "code123", "http://127.0.0.1:9", "verifier")
        assertEquals("at1", t.accessToken)
        assertEquals("rt1", t.refreshToken)
        val r = http.refresh("cid", "sec", "rt1")
        assertEquals("at2", r.accessToken)
        assertNull(r.refreshToken)
        assertEquals("corbin@example.com", http.email("at2"))
        var msg = ""
        try { http.exchange("cid", "sec", "bad", "http://127.0.0.1:9", "v") } catch (e: OAuthException) { msg = e.message.orEmpty() }
        assertTrue(msg.contains("Bad code"))
    })

    // ---------- Gmail ----------

    private fun msgJson(id: String, from: String, subject: String, body: String): String {
        val data = Base64.getUrlEncoder().withoutPadding().encodeToString(body.toByteArray(Charsets.UTF_8))
        return """{"id":"$id","threadId":"t1","snippet":"${body.replace("\"", "")}","payload":{"mimeType":"text/plain","headers":[{"name":"From","value":"$from"},{"name":"To","value":"me@example.com"},{"name":"Subject","value":"$subject"},{"name":"Date","value":"Mon, 21 Dec 2026 10:00:00 +0000"}],"body":{"data":"$data"}}}"""
    }

    @Test
    fun gmailClientSearchReadSendAndDraftAgainstLocalServer() = withServer({ method, uri, body ->
        when {
            uri.startsWith("/messages?") -> 200 to """{"messages":[{"id":"m1"}]}"""
            uri.startsWith("/messages/m1") -> 200 to msgJson("m1", "bank@example.com", "Your statement", "Hello Corbin, your balance is 42 dollars.")
            uri.startsWith("/messages/m2") -> 200 to msgJson("m2", "news@example.com", "Daily", "Some news.")
            uri == "/messages/send" && method == "POST" -> 200 to """{"id":"sent1"}"""
            uri == "/drafts" && method == "POST" && body.contains("\"message\"") -> 200 to """{"id":"draft1"}"""
            else -> 404 to """{"error":{"message":"not found"}}"""
        }
    }, { base ->
        val gmail = GmailClient(base, tokenProvider = { "token" }, rest = GoogleRest())
        val found = gmail.search("from:bank", 5)
        assertEquals(1, found.size)
        assertEquals("Your statement", found[0].subject)
        assertEquals("bank@example.com", found[0].from)
        assertEquals("Hello Corbin, your balance is 42 dollars.", found[0].snippet)
        val full = gmail.get("m1")
        assertTrue(full.body.contains("balance is 42 dollars"))
        assertEquals("sent1", gmail.send("corbin@example.com", "Hi", "Body text"))
        assertEquals("draft1", gmail.createDraft("corbin@example.com", "Hi", "Body text"))
    })

    @Test
    fun gmailRulesValidateAndEncode() {
        assertNotNull(GmailRules.validateDraft("not-an-email", "Subj", "Body"))
        assertNotNull(GmailRules.validateDraft("a@b.com", "Subj", "  "))
        assertNull(GmailRules.validateDraft("a@b.com", "", "Body"))
        val raw = GmailRules.buildRaw("a@b.com", "Héllo", "Line 1\nLine 2")
        assertTrue(raw.contains("To: a@b.com"))
        assertTrue(raw.contains("Content-Type: text/plain; charset=UTF-8"))
        assertTrue(raw.contains("Content-Transfer-Encoding: base64"))
        assertTrue(raw.contains("Subject: =?UTF-8?B?"))
        val decoded = String(Base64.getUrlDecoder().decode(GmailRules.encodeRaw(raw)), Charsets.UTF_8)
        assertTrue(decoded.contains("To: a@b.com"))
        assertTrue(decoded.contains(Base64.getEncoder().encodeToString("Line 1\nLine 2".toByteArray(Charsets.UTF_8))))
        val m = GmailRules.parseMessage(msgJson("m9", "x@y.com", "Subj", "Body here"))
        assertNotNull(m)
        assertEquals("Body here", m!!.body)
        assertTrue(GmailRules.draftPreview("a@b.com", "Subj", "Body").contains("To: a@b.com"))
        assertTrue(GmailRules.draftPreview("a@b.com", "Subj", "Body").contains("Body"))
    }

    // ---------- Calendar ----------

    @Test
    fun calendarRulesRoundTripAndValidate() {
        val ms = CalendarRules.parseDateTime("2026-12-25 09:30")
        assertNotNull(ms)
        val back = CalendarRules.parseDateTime(CalendarRules.formatInput(ms!!))
        assertEquals(ms, back)
        assertNull(CalendarRules.parseDateTime("tomorrow"))
        assertNotNull(CalendarRules.validate("", ms, ms + 3_600_000L, "2026-12-25 09:30", "2026-12-25 10:30"))
        assertNotNull(CalendarRules.validate("Meet", ms + 3_600_000L, ms, "a", "b"))
        assertNull(CalendarRules.validate("Meet", ms, ms + 3_600_000L, "a", "b"))
        val json = JSONObject(CalendarRules.eventJson("Meet", ms, ms + 3_600_000L, "Room 1", "Bring notes"))
        assertEquals("Meet", json.getString("summary"))
        assertTrue(json.getJSONObject("start").has("dateTime"))
        val parsed = CalendarRules.parseEvent(JSONObject("""{"id":"g1","summary":"Meet","location":"Room 1","start":{"dateTime":"2026-12-25T09:30:00Z"},"end":{"dateTime":"2026-12-25T10:30:00Z"}}"""))
        assertNotNull(parsed)
        assertEquals("g1", parsed!!.googleId)
        assertEquals("Meet", parsed.title)
        val list = CalendarRules.parseList("""{"items":[{"id":"g1","summary":"A","start":{"dateTime":"2026-12-25T09:30:00Z"},"end":{"dateTime":"2026-12-25T10:30:00Z"}}]}""")
        assertEquals(1, list.size)
        assertEquals("google", list[0].source)
    }

    @Test
    fun googleCalendarClientCrudAgainstLocalServer() = withServer({ method, uri, body ->
        when {
            method == "GET" && uri.contains("/events?") -> 200 to """{"items":[{"id":"g1","summary":"Dentist","start":{"dateTime":"2026-12-25T09:30:00Z"},"end":{"dateTime":"2026-12-25T10:00:00Z"}}]}"""
            method == "POST" && uri.endsWith("/events") -> 200 to """{"id":"new1"}"""
            method == "PATCH" && uri.endsWith("/events/g1") && body.contains("Dentist 2") -> 200 to """{"id":"g1"}"""
            method == "DELETE" && uri.endsWith("/events/g1") -> 204 to ""
            else -> 404 to """{"error":{"message":"not found"}}"""
        }
    }, { base ->
        val cal = GoogleCalendarClient(base + "/events", tokenProvider = { "token" })
        val t0 = 1_700_000_000_000L
        val list = cal.list(t0, t0 + 86_400_000L, 10)
        assertEquals(1, list.size)
        assertEquals("Dentist", list[0].title)
        assertEquals("new1", cal.create("Lunch", t0, t0 + 3_600_000L, "Cafe", "with Sam"))
        assertTrue(cal.update("g1", "Dentist 2", t0, t0 + 3_600_000L, "", ""))
        assertTrue(cal.delete("g1"))
    })

    // ---------- Sheets ----------

    private fun zipOf(files: Map<String, String>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            for ((name, text) in files) {
                z.putNextEntry(ZipEntry(name))
                z.write(text.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    @Test
    fun sheetReaderReadsCsvXlsxAndJson() {
        val dir = tempDir()
        val csv = File(dir, "prices.csv")
        csv.writeText("Item,Price,Qty\nCoffee,4.50,2\n\"Tea, green\",3.25,1\n")
        val s = SheetReader.readFile(csv)
        assertEquals(1, s.size)
        assertEquals(listOf("Item", "Price", "Qty"), s[0].rows[0])
        assertEquals(listOf("Tea, green", "3.25", "1"), s[0].rows[2])
        val md = SheetReader.toMarkdown(s[0].rows)
        assertTrue(md.contains("| Item | Price | Qty |"))
        assertTrue(md.contains("Coffee"))

        val xlsx = zipOf(mapOf(
            "xl/sharedStrings.xml" to """<?xml version="1.0"?><sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><si><t>Name</t></si><si><t>Score</t></si><si><t>Ada</t></si></sst>""",
            "xl/workbook.xml" to """<?xml version="1.0"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Scores" sheetId="1" r:id="rId1"/></sheets></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""",
            "xl/worksheets/sheet1.xml" to """<?xml version="1.0"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData><row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c></row><row r="2"><c r="A2" t="s"><v>2</v></c><c r="B2"><v>95.0</v></c></row></sheetData></worksheet>"""
        ))
        val file = File(dir, "scores.xlsx")
        file.writeBytes(xlsx)
        val sheets = SheetReader.readFile(file)
        assertEquals(1, sheets.size)
        assertEquals("Scores", sheets[0].name)
        assertEquals(listOf("Name", "Score"), sheets[0].rows[0])
        assertEquals(listOf("Ada", "95"), sheets[0].rows[1])
        assertTrue(SheetReader.isSheetName("a.xlsx"))
        assertTrue(SheetReader.isSheetName("a.csv"))
        assertFalse(SheetReader.isSheetName("a.pdf"))
        assertNotNull(SheetReader.prettyJson("""{"a":[1,2]}"""))
        assertEquals("null", SheetReader.prettyJson("not json") ?: "null")
    }

    @Test
    fun pptxReaderReadsSlideText() {
        val bytes = zipOf(mapOf(
            "ppt/slides/slide1.xml" to """<?xml version="1.0"?><p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>Hello Rook</a:t></a:r></a:p><a:p><a:r><a:t>Second line</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>""",
            "ppt/slides/slide2.xml" to """<?xml version="1.0"?><p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>Slide two text</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>"""
        ))
        val slides = SheetReader.readPptx(bytes)
        assertEquals(2, slides.size)
        assertTrue(slides[0].contains("Hello Rook"))
        assertTrue(slides[0].contains("Second line"))
        assertTrue(slides[1].contains("Slide two text"))
    }

    // ---------- Contacts and SMS rules ----------

    @Test
    fun contactsRulesSearchNormalizeAndSplit() {
        val contacts = listOf(
            Contact(1, "Mom", "+1 555-0100"),
            Contact(2, "Corbin", "+1 555-0101"),
            Contact(3, "Sam Smith", "555-0102")
        )
        assertEquals("Mom", ContactsRules.search(contacts, "mo")[0].name)
        assertEquals("Sam Smith", ContactsRules.search(contacts, "smi")[0].name)
        assertEquals("Corbin", ContactsRules.search(contacts, "0101")[0].name)
        assertTrue(ContactsRules.search(contacts, "zzz").isEmpty())
        assertEquals("+15550100", ContactsRules.normalizePhone("+1 (555) 0100"))
        assertNull(ContactsRules.normalizePhone("abc"))
        assertNull(ContactsRules.normalizePhone("12"))
        assertNotNull(ContactsRules.validateMessage("+15550100", ""))
        assertNull(ContactsRules.validateMessage("+15550100", "Hi there"))
        val confirm = ContactsRules.confirmationText("Mom", "+15550100", "Hi Mom")
        assertTrue(confirm.contains("To: Mom (+15550100)"))
        assertTrue(confirm.contains("Hi Mom"))
        assertTrue(ContactsRules.splitMessage("short").size == 1)
        val long = "word ".repeat(100)
        val parts = ContactsRules.splitMessage(long)
        assertTrue(parts.size > 1)
        assertTrue(parts.all { it.length <= 153 })
        assertTrue(ContactsRules.shortList(emptyList()).contains("No contacts"))
    }

    @Test
    fun intentRulesBuildLinksAndNeverFakeApi() {
        assertEquals("spotify:search:daft%20punk", IntentRules.spotifyUri("search", "daft punk"))
        assertEquals("spotify:", IntentRules.spotifyUri("open"))
        assertEquals("geo:0,0?q=Eiffel%20Tower", IntentRules.mapsUri("search", "Eiffel Tower"))
        assertEquals("google.navigation:q=Home", IntentRules.mapsUri("navigate", "Home"))
        assertEquals("smsto:+15550100?sms_body=Hi%20there", IntentRules.smsUri("+1 (555) 0100", "Hi there"))
    }

    // ---------- Automation rules and controller ----------

    @Test
    fun automationValidationAndDiff() {
        assertNotNull(AutomationRules.validate("", AutomationKind.PAGE, "https://a.com", "what", 60))
        assertNotNull(AutomationRules.validate("T", "ftp", "x", "what", 60))
        assertNotNull(AutomationRules.validate("T", AutomationKind.PAGE, "example.com", "what", 60))
        assertNotNull(AutomationRules.validate("T", AutomationKind.PAGE, "https://example.com", "", 60))
        assertNotNull(AutomationRules.validate("T", AutomationKind.PAGE, "https://example.com", "what", 14))
        assertNull(AutomationRules.validate("T", AutomationKind.PAGE, "https://example.com", "what", 15))
        assertNull(AutomationRules.validate("T", AutomationKind.GMAIL, "from:bank", "what", 15))
        assertEquals("first run", AutomationRules.changeLabel("", "abc"))
        assertEquals("unchanged", AutomationRules.changeLabel("Hello  World", " hello world\n"))
        assertEquals("changed", AutomationRules.changeLabel("Price 10", "Price 12"))
        val task = AutomationTask(1, "Watch", AutomationKind.PAGE, "https://example.com", "Report the price", 60, AutomationState.ACTIVE, 0, 0, "", "", 0)
        val prompt = AutomationRules.comparePrompt(task, "Price 10", "Price 12")
        assertTrue(prompt.contains("Previous snapshot"))
        assertTrue(prompt.contains("Price 12"))
        assertTrue(prompt.contains("Never invent"))
        val first = AutomationRules.comparePrompt(task, "", "Price 10")
        assertTrue(first.contains("first run"))
        assertTrue(AutomationRules.scheduleLabel(task).contains("Every 60 min"))
        assertEquals(AutomationState.PAUSED.let { AutomationRules.scheduleLabel(task.copy(state = it)) }.contains("paused"), true)
    }

    @Test
    fun automationControllerCreateRunStepsAndReschedule() {
        val store = InMemoryAutomationStore()
        val enqueued = mutableListOf<Pair<Long, Long>>()
        val cancelled = mutableListOf<Long>()
        var now = 1_000_000L
        val c = AutomationController(store, enqueue = { id, delay -> enqueued.add(id to delay) }, cancelTask = { cancelled.add(it) }, clock = { now })

        val bad = c.create("Watch", AutomationKind.PAGE, "https://example.com", "Report price", 5)
        assertFalse(bad.ok)
        assertTrue(store.automations().isEmpty())

        val ok = c.create("Watch", AutomationKind.PAGE, "https://example.com", "Report price", 30)
        assertTrue(ok.ok)
        assertEquals(1, store.automations().size)
        assertEquals(1, enqueued.size)
        assertEquals(30 * 60_000L, enqueued[0].second)
        val id = ok.id

        // Simulate one run: gather snapshot A, compare done, notify -> reschedule.
        val run1 = store.addAutomationRun(id, now)
        store.updateAutomationRun(run1, AutomationRunStatus.GATHERING, null, null, "gather: running", 0)
        store.updateAutomationRun(run1, AutomationRunStatus.GATHERED, "Price 10", null, "gather: ok", 0)
        store.updateAutomationRun(run1, AutomationRunStatus.DONE, null, "Price is 10.", "gather: ok; compare: first run", now + 1000)
        val t1 = store.automation(id)!!
        val next = c.onFinished(t1, now, AutomationRunStatus.DONE, "Price is 10.")
        assertEquals(now + 30 * 60_000L, next)
        assertEquals("Price is 10.", store.automation(id)!!.lastResult)
        assertEquals(2, enqueued.size)

        // Pause stops the schedule; resume re-enqueues.
        assertTrue(c.pause(id).startsWith("Paused"))
        assertEquals(listOf(id), cancelled)
        assertEquals(AutomationState.PAUSED, store.automation(id)!!.state)
        val pausedNext = c.onFinished(store.automation(id)!!, now, AutomationRunStatus.DONE, "Same")
        assertEquals(2, enqueued.size)
        assertTrue(store.automation(id)!!.nextRunAt > 0)
        assertTrue(c.resume(id).startsWith("Resumed"))
        assertEquals(3, enqueued.size)

        // Run now enqueues immediately.
        assertTrue(c.runNow(id).startsWith("Started"))
        assertEquals(0L, enqueued.last().second)

        // Second run: previous snapshot is returned for diff.
        val run2 = store.addAutomationRun(id, now + 5)
        store.updateAutomationRun(run2, AutomationRunStatus.GATHERED, "Price 12", null, "gather: ok", 0)
        assertEquals("Price 10", store.previousAutomationSnapshot(id, run2))
        store.updateAutomationRun(run2, AutomationRunStatus.DONE, null, "Price changed to 12.", "gather: ok; compare: changed", now + 6000)
        val runs = store.automationRuns(id, 5)
        assertEquals(2, runs.size)
        assertEquals(run2, runs[0].id)
        assertEquals("changed", runs[0].steps.substringAfter("compare: "))
        val hist = c.historyText(store.automation(id)!!)
        assertTrue(hist.contains("Price changed to 12."))
        assertTrue(hist.contains("Price is 10."))

        // Max tasks limit.
        for (i in 2..AutomationRules.MAX_TASKS) assertTrue(c.create("Task $i", AutomationKind.PAGE, "https://e.com/$i", "x", 60).ok)
        assertFalse(c.create("Over", AutomationKind.PAGE, "https://e.com/over", "x", 60).ok)

        assertTrue(c.delete(id).startsWith("Deleted"))
        assertTrue(store.automation(id) == null)
        assertTrue(store.automationRuns(id, 5).isEmpty())
    }

    // ---------- Tools with fakes ----------

    private class FakeGmail : GmailOps {
        val sent = mutableListOf<String>()
        override suspend fun search(query: String, max: Int) = "Found 1 message(s):\n0. [m1] bank@example.com — Your statement"
        override suspend fun read(id: String) = "From: bank@example.com\nSubject: Your statement\n\nBalance is 42."
        override suspend fun send(to: String, subject: String, body: String): String {
            sent.add("$to|$subject|$body")
            return "Sent the email to $to. Gmail message id: sent1."
        }
        override suspend fun draft(to: String, subject: String, body: String) = "Saved the draft in Gmail (draft id: draft1). It was not sent."
    }

    private class FakeCalendar : CalendarOps {
        val created = mutableListOf<String>()
        override suspend fun phoneList(days: Int) = "Upcoming events on this phone: none."
        override suspend fun phoneCreate(title: String, startMs: Long, endMs: Long, location: String, description: String): String {
            created.add(title)
            return "Created phone calendar event \"$title\" (id 7)."
        }
        override suspend fun phoneUpdate(id: Long, title: String, startMs: Long, endMs: Long, location: String, description: String) = "Updated phone calendar event $id: \"$title\"."
        override suspend fun phoneDelete(id: Long) = "Deleted phone calendar event $id."
        override suspend fun googleList(days: Int) = "Error: Google Calendar is not connected yet. Open Tools > Calendar and tap Connect Google."
        override suspend fun googleCreate(title: String, startMs: Long, endMs: Long, location: String, description: String) = "Error: Google Calendar is not connected yet."
        override suspend fun googleUpdate(id: String, title: String, startMs: Long, endMs: Long, location: String, description: String) = "Error: Google Calendar is not connected yet."
        override suspend fun googleDelete(id: String) = "Error: Google Calendar is not connected yet."
    }

    private class FakeContacts : ContactOps {
        val sent = mutableListOf<String>()
        override fun search(query: String) = "- Mom: +15550100"
        override fun sendSms(number: String, message: String): String {
            sent.add("$number|$message")
            return "SMS handed to Android for sending to $number (1 part)."
        }
        override fun openSmsDraft(number: String, message: String) = "Opened the messaging app with the message ready. You must press send there."
        override fun shareText(text: String) = "Chose an app in the share sheet. The app opens with the message ready. You must press send there."
    }

    private class FakeAutomation : AutomationToolOps {
        val created = mutableListOf<String>()
        override fun create(title: String, kind: String, source: String, instruction: String, intervalMinutes: Long): String {
            created.add("$title|$kind|$source|$intervalMinutes")
            return "Created task #1 \"$title\". Runs every $intervalMinutes minutes; next run soon."
        }
        override fun list() = "- [#1] Watch example.com | Every 60 min | source: Web page https://example.com"
        override fun pause(id: Long) = "Paused task #$id."
        override fun resume(id: Long) = "Resumed task #$id."
        override fun runNow(id: Long) = "Started task #$id now."
        override fun history(id: Long) = "- Dec 24, 10:00 [Done] First result"
        override fun delete(id: Long) = "Deleted task #$id."
    }

    private class FakeVision : VisionOps {
        override suspend fun readImage(file: File, question: String) = "A black rook chess piece on a blue board."
        override suspend fun extractText(file: File) = "No readable text was found in this image."
        override suspend fun summarizeSheet(file: File) = "Two columns: Item and Price. Coffee costs 4.50."
    }

    private class Deps(
        val memory: MemoryService,
        val files: FileStore,
        val gmail: FakeGmail = FakeGmail(),
        val calendar: FakeCalendar = FakeCalendar(),
        val contacts: FakeContacts = FakeContacts(),
        val automation: FakeAutomation = FakeAutomation(),
        val vision: FakeVision = FakeVision()
    )

    private fun deps(incognito: Boolean = false): Deps {
        val root = tempDir()
        val docs = File(root, "docs").apply { mkdirs() }
        val tmp = File(root, "tmp").apply { mkdirs() }
        return Deps(
            memory = MemoryService(InMemoryBackend(), incognito = { incognito }),
            files = FileStore(docs, tmp) { incognito }
        )
    }

    private fun tools(d: Deps, asker: suspend (String) -> String? = { "YES" }, background: Boolean = false) =
        ToolRunner(
            d.memory, d.files,
            asker = asker,
            gmailOps = d.gmail,
            calendarOps = d.calendar,
            contactOps = d.contacts,
            automationOps = d.automation,
            visionOps = d.vision,
            background = background
        )

    @Test
    fun gmailToolsWaitForConfirmationBeforeSending() = runBlocking {
        val d = deps()
        val s = tools(d, asker = { "no" }).run(call("gmail_search", """{"query":"from:bank","max":3}"""))
        assertTrue(s.ok)
        assertTrue(s.text.contains("Your statement"))
        val r = tools(d).run(call("gmail_read", """{"id":"m1"}"""))
        assertTrue(r.ok)
        assertTrue(r.text.contains("Balance is 42"))
        val noSend = tools(d, asker = { "NO" }).run(call("gmail_send", """{"to":"a@b.com","subject":"Hi","body":"Hello"}"""))
        assertFalse(noSend.ok)
        assertTrue(noSend.text.contains("Not sent"))
        assertTrue(d.gmail.sent.isEmpty())
        var shown = ""
        val yesSend = tools(d, asker = { q -> shown = q; "yes" }).run(call("gmail_send", """{"to":"a@b.com","subject":"Hi","body":"Hello there"}"""))
        assertTrue(yesSend.ok)
        assertTrue(shown.contains("To: a@b.com"))
        assertTrue(shown.contains("Hello there"))
        assertEquals(listOf("a@b.com|Hi|Hello there"), d.gmail.sent)
        val bad = tools(d).run(call("gmail_send", """{"to":"nope","subject":"Hi","body":"x"}"""))
        assertFalse(bad.ok)
        val draft = tools(d).run(call("gmail_draft", """{"to":"a@b.com","subject":"Hi","body":"Body"}"""))
        assertTrue(draft.ok)
        assertTrue(draft.text.contains("not sent"))
        assertTrue(d.gmail.sent.size == 1)
    }

    @Test
    fun calendarToolsCreateAndUpdatePhoneEvent() = runBlocking {
        val d = deps()
        val ok = tools(d).run(call("calendar_create", """{"title":"Dentist","start":"2026-12-25 09:00","end":"2026-12-25 10:00","location":"Clinic"}"""))
        assertTrue(ok.ok)
        assertEquals(listOf("Dentist"), d.calendar.created)
        assertTrue(ok.text.contains("Created phone calendar event"))
        val bad = tools(d).run(call("calendar_create", """{"title":"Dentist","start":"later","end":"2026-12-25 10:00"}"""))
        assertFalse(bad.ok)
        val backwards = tools(d).run(call("calendar_create", """{"title":"X","start":"2026-12-25 11:00","end":"2026-12-25 10:00"}"""))
        assertFalse(backwards.ok)
        val list = tools(d).run(call("calendar_list", """{"days":7}"""))
        assertTrue(list.ok)
        val del = tools(d).run(call("calendar_delete", """{"id":7}"""))
        assertTrue(del.ok)
        val noId = tools(d).run(call("calendar_delete", """{}"""))
        assertFalse(noId.ok)
        val g = tools(d).run(call("gcal_list", """{"days":7}"""))
        assertFalse(g.ok)
        assertTrue(g.text.contains("not connected"))
    }

    @Test
    fun smsToolsShowExactMessageAndWaitForConfirmation() = runBlocking {
        val d = deps()
        val s = tools(d).run(call("search_contacts", """{"query":"Mom"}"""))
        assertTrue(s.ok)
        assertTrue(s.text.contains("Mom"))
        val draft = tools(d).run(call("open_sms_draft", """{"to":"+15550100","message":"On my way"}"""))
        assertTrue(draft.ok)
        assertTrue(draft.text.contains("press send"))
        var shown = ""
        val no = tools(d, asker = { "wait no" }).run(call("send_sms", """{"to":"+15550100","message":"On my way"}"""))
        assertFalse(no.ok)
        assertTrue(d.contacts.sent.isEmpty())
        val yes = tools(d, asker = { q -> shown = q; "YES" }).run(call("send_sms", """{"to":"+15550100","message":"On my way"}"""))
        assertTrue(yes.ok)
        assertTrue(shown.contains("To: +15550100"))
        assertTrue(shown.contains("On my way"))
        assertEquals(listOf("+15550100|On my way"), d.contacts.sent)
        val bad = tools(d).run(call("send_sms", """{"to":"abc","message":"Hi"}"""))
        assertFalse(bad.ok)
        val share = tools(d).run(call("share_message", """{"text":"Hello"}"""))
        assertTrue(share.ok)
        assertTrue(share.text.contains("press send"))
    }

    @Test
    fun automationToolsRespectModeAndBackgroundRules() = runBlocking {
        val d = deps()
        val created = tools(d).run(call("create_task", """{"title":"Watch","kind":"page","source":"https://example.com","instruction":"Report the title","every_minutes":30}"""))
        assertTrue(created.ok)
        assertEquals(listOf("Watch|page|https://example.com|30"), d.automation.created)
        val short = tools(d).run(call("create_task", """{"title":"Watch","kind":"page","source":"https://example.com","instruction":"x","every_minutes":5}"""))
        assertFalse(short.ok)

        val incog = deps(incognito = true)
        val blocked = tools(incog).run(call("create_task", """{"title":"Secret","kind":"page","source":"https://example.com","instruction":"x","every_minutes":30}"""))
        assertFalse(blocked.ok)
        assertTrue(blocked.text.contains("Abliterated"))
        assertTrue(incog.automation.created.isEmpty())

        val bg = tools(d, background = true)
        assertFalse(bg.run(call("gmail_send", """{"to":"a@b.com","subject":"S","body":"B"}""")).ok)
        assertFalse(bg.run(call("send_sms", """{"to":"+15550100","message":"Hi"}""")).ok)
        assertFalse(bg.run(call("calendar_create", """{"title":"T","start":"2026-12-25 09:00","end":"2026-12-25 10:00"}""")).ok)
        assertFalse(bg.run(call("create_task", """{"title":"T","kind":"page","source":"https://example.com","instruction":"x","every_minutes":60}""")).ok)
        assertTrue(bg.run(call("list_tasks")).ok)
        assertTrue(bg.run(call("gmail_read", """{"id":"m1"}""")).ok)
        assertTrue(ToolRunner.BACKGROUND_BLOCKED.contains("gmail_send"))
        assertTrue(ToolRunner.BACKGROUND_BLOCKED.contains("make_file"))
    }

    @Test
    fun sheetAndImageToolsReadRealFilesAndRespectMode() = runBlocking {
        val d = deps()
        File(d.files.docsDir, "prices.csv").writeText("Item,Price\nCoffee,4.50\nTea,3.25\n")
        File(d.files.docsDir, "photo.jpg").writeBytes(byteArrayOf(1, 2, 3))
        val read = tools(d).run(call("read_sheet", """{"name":"prices.csv"}"""))
        assertTrue(read.ok)
        assertTrue(read.text.contains("| Item | Price |"))
        assertTrue(read.text.contains("Coffee"))
        val sum = tools(d).run(call("summarize_sheet", """{"name":"prices.csv"}"""))
        assertTrue(sum.ok)
        assertTrue(sum.text.contains("Coffee costs 4.50"))
        val img = tools(d).run(call("read_image", """{"name":"photo.jpg"}"""))
        assertTrue(img.ok)
        assertTrue(img.text.contains("rook"))
        val ocr = tools(d).run(call("extract_text", """{"name":"photo.jpg"}"""))
        assertTrue(ocr.ok)
        assertTrue(ocr.text.contains("No readable text"))
        val missing = tools(d).run(call("read_sheet", """{"name":"nope.xlsx"}"""))
        assertFalse(missing.ok)

        val incog = deps(incognito = true)
        File(incog.files.tempDir, "secret.jpg").writeBytes(byteArrayOf(1, 2, 3))
        // Piece 16: picture reading works in Abliterated too, from the temp folder, with no shared-store row.
        val imgIncog = tools(incog).run(call("read_image", """{"name":"secret.jpg"}"""))
        assertTrue(imgIncog.ok)
        assertTrue(imgIncog.text.contains("rook"))
        val ocrIncog = tools(incog).run(call("extract_text", """{"name":"secret.jpg"}"""))
        assertTrue(ocrIncog.ok)
        File(incog.files.tempDir, "s.csv").writeText("A,B\n1,2\n")
        assertTrue(tools(incog).run(call("read_sheet", """{"name":"s.csv"}""")).ok)
        assertFalse(tools(incog).run(call("summarize_sheet", """{"name":"s.csv"}""")).ok)
    }
}
