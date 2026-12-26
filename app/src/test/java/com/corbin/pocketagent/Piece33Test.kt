package com.corbin.pocketagent

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Piece 33: Rook's own AgentMail inbox, approval card, rate limit and Abliterated off. */
class Piece33Test {
    private class FakeHttp {
        val calls = mutableListOf<Triple<String, String, String?>>()
        var handler: (String, String, Map<String, String>, String?) -> HttpX.Res = { _, _, _, _ -> HttpX.Res(500, "{}") }
        fun call(m: String, u: String, h: Map<String, String>, b: String?, t: Int): HttpX.Res {
            calls.add(Triple(m, u, b))
            return handler(m, u, h, b)
        }
    }

    private fun service(
        http: FakeHttp,
        state: OwnEmailState = MemoryOwnEmailState(),
        now: () -> Long = { 1_000_000L },
        incognito: Boolean = false,
        onSaved: (OwnInbox) -> Unit = {}
    ) = OwnEmailService("am_secret123", state, http::call, { incognito }, now, onSaved)

    @Test
    fun firstRunCreatesOneInboxAndIgnoresOtherInboxes() = runBlocking {
        val http = FakeHttp()
        var created = 0
        http.handler = { m, u, h, b ->
            when {
                m == "GET" && u.endsWith("/v0/inboxes?limit=100") -> HttpX.Res(200, """{"count":2,"inboxes":[{"inbox_id":"other-1","email":"rivetbot@agentmail.to","client_id":"other"},{"inbox_id":"other-2","email":"localreachworkshop@agentmail.to"}]}""")
                m == "POST" && u.endsWith("/v0/inboxes") -> {
                    created++
                    assertEquals("Bearer am_secret123", h["Authorization"])
                    val body = JSONObject(b!!)
                    assertEquals("rook-own-inbox-v1", body.getString("client_id"))
                    assertEquals("Rook", body.getString("display_name"))
                    assertEquals("rook", body.getString("username"))
                    HttpX.Res(200, """{"inbox_id":"inbox-rook","email":"rook@agentmail.to"}""")
                }
                else -> HttpX.Res(404, "{}")
            }
        }
        val state = MemoryOwnEmailState()
        var synced: OwnInbox? = null
        val svc = service(http, state, onSaved = { synced = it })
        val first = svc.ensureInbox()
        assertNotNull(first)
        assertEquals("rook@agentmail.to", first!!.address)
        assertEquals("inbox-rook", first.inboxId)
        assertEquals(1, created)
        assertEquals("rook@agentmail.to", synced?.address)
        // Reopening reuses the saved address and makes no network call and no second inbox.
        val before = http.calls.size
        val again = service(http, state).ensureInbox()
        assertEquals("rook@agentmail.to", again!!.address)
        assertEquals(before, http.calls.size)
        assertEquals(1, created)
        // No request ever touched another inbox.
        assertTrue(http.calls.none { it.second.contains("other-1") || it.second.contains("other-2") })
        assertTrue(http.calls.none { it.third?.contains("am_secret123") == true })
    }

    @Test
    fun reinstallReusesInboxWithClientIdAndRetriesCreateWithoutUsername() = runBlocking {
        val http = FakeHttp()
        var posts = 0
        http.handler = { m, u, _, b ->
            when {
                m == "GET" && u.endsWith("/v0/inboxes?limit=100") -> HttpX.Res(200, """{"inboxes":[]}""")
                m == "POST" && u.endsWith("/v0/inboxes") -> {
                    posts++
                    val body = JSONObject(b!!)
                    assertEquals("rook-own-inbox-v1", body.getString("client_id"))
                    if (body.has("username")) HttpX.Res(403, """{"name":"IsTakenError","code":"resource_taken","message":"Inbox is taken"}""")
                    else HttpX.Res(200, """{"inbox_id":"inbox-new","email":"rook7@agentmail.to","display_name":"Rook","client_id":"rook-own-inbox-v1"}""")
                }
                else -> HttpX.Res(404, "{}")
            }
        }
        val created = service(http).ensureInbox()
        assertEquals("rook7@agentmail.to", created!!.address)
        assertEquals(2, posts)

        // Simulate a fresh install: local state is empty, but the key already has our inbox.
        val http2 = FakeHttp()
        http2.handler = { m, u, _, _ ->
            if (m == "GET" && u.endsWith("/v0/inboxes?limit=100")) HttpX.Res(200, """{"inboxes":[{"inbox_id":"a","email":"other@agentmail.to"},{"inbox_id":"inbox-new","email":"rook7@agentmail.to","client_id":"rook-own-inbox-v1"}]}""")
            else HttpX.Res(500, "{}")
        }
        val reused = service(http2).ensureInbox()
        assertEquals("rook7@agentmail.to", reused!!.address)
        assertEquals("inbox-new", reused.inboxId)
        assertTrue(http2.calls.none { it.first == "POST" })

        // The list can omit client_id; the exact display name Rook is enough to reuse the same inbox.
        val http3 = FakeHttp()
        http3.handler = { m, u, _, _ ->
            if (m == "GET" && u.endsWith("/v0/inboxes?limit=100")) HttpX.Res(200, """{"inboxes":[{"inbox_id":"other","email":"other@agentmail.to","display_name":"Rivet"},{"inbox_id":"inbox-new","email":"rook7@agentmail.to","display_name":"Rook"}]}""")
            else HttpX.Res(500, "{}")
        }
        val reusedNoClientId = service(http3).ensureInbox()
        assertEquals("rook7@agentmail.to", reusedNoClientId!!.address)
        assertEquals("inbox-new", reusedNoClientId.inboxId)
        assertTrue(http3.calls.none { it.first == "POST" })
    }

    @Test
    fun abliteratedIsOffAndNeverCallsApiOrWrites() = runBlocking {
        val http = FakeHttp()
        val state = MemoryOwnEmailState()
        val svc = service(http, state, incognito = true)
        assertNull(svc.ensureInbox())
        assertNull(svc.listMessages())
        assertNull(svc.readMessage("m1"))
        assertFalse(svc.markRead("m1"))
        assertFalse(svc.deleteMessage("m1"))
        assertNull(svc.createDraft("a@b.com", "s", "t"))
        assertFalse(svc.send("a@b.com", "s", "t").ok)
        svc.keepDraft("d1", "a@b.com", "s", "t")
        assertEquals(0, http.calls.size)
        assertNull(state.loadInbox())
        assertTrue(state.drafts().isEmpty())
        assertEquals("Email: off", OwnEmailRules.ABL_OFF)
        assertNull(OwnEmailRules.ownFromInboxList("""{"inboxes":[{"inbox_id":"x","email":"x@y.z"}]}"""))
    }

    @Test
    fun plainTextOnlyNeverUsesHtmlAndParsesMessages() {
        val msg = JSONObject()
            .put("message_id", "m1")
            .put("from", "Corbin <corbinjs98@gmail.com>")
            .put("subject", "Hello Rook")
            .put("timestamp", "2026-12-26T12:00:00Z")
            .put("preview", "preview text")
            .put("html", "<img src=\"https://tracker.example/pixel.png\"><b>html only</b>")
            .put("text", "Plain text body")
            .put("labels", JSONArray().put("unread"))
        val parsed = OwnEmailRules.parseMessage(msg, withBody = true)!!
        assertEquals("m1", parsed.id)
        assertEquals("Plain text body", parsed.body)
        assertFalse(parsed.body.contains("tracker"))
        assertTrue(parsed.unread)
        assertEquals("corbinjs98@gmail.com", OwnEmailRules.senderAddress(parsed.from))
        val htmlOnly = JSONObject().put("message_id", "m2").put("html", "<b>secret html</b>")
        val noText = OwnEmailRules.parseMessage(htmlOnly, withBody = true)!!
        assertFalse(noText.body.contains("secret html"))
        val list = OwnEmailRules.parseMessages("""{"messages":[{"message_id":"m1","from":"a@b.com","subject":"Hi","preview":"short"}]}""")
        assertEquals(1, list.size)
        assertEquals("Hi", list[0].subject)
    }

    @Test
    fun approvalCardShowsFromToSubjectWholeBodyAndGoesOutAsCorbin() {
        val body = "Hi Corbin, this is the whole body.\nSecond line."
        val detail = OwnEmailRules.approvalDetail("rook@agentmail.to", "corbinjs98@gmail.com", "Live proof", body)
        assertTrue(detail.contains("From: rook@agentmail.to"))
        assertTrue(detail.contains("To: corbinjs98@gmail.com"))
        assertTrue(detail.contains("Subject: Live proof"))
        assertTrue(detail.contains(body))
        assertTrue(detail.contains("goes out as Corbin"))
    }

    @Test
    fun sendRateLimitIsFivePerHourAndKeepsDraft() = runBlocking {
        val http = FakeHttp()
        var clock = 1_000_000L
        http.handler = { m, u, _, _ ->
            when {
                m == "GET" && u.endsWith("/v0/inboxes?limit=100") -> HttpX.Res(200, """{"inboxes":[]}""")
                m == "POST" && u.endsWith("/v0/inboxes") -> HttpX.Res(200, """{"inbox_id":"inbox-rook","email":"rook@agentmail.to"}""")
                m == "POST" && u.contains("/messages/send") -> HttpX.Res(200, """{"message_id":"sent"}""")
                else -> HttpX.Res(404, "{}")
            }
        }
        val state = MemoryOwnEmailState()
        val svc = service(http, state, now = { clock })
        repeat(5) { i ->
            val out = svc.send("corbinjs98@gmail.com", "Test $i", "Body $i")
            assertTrue(out.line, out.ok)
        }
        assertEquals(5, http.calls.count { it.second.contains("/messages/send") })
        val sixth = svc.send("corbinjs98@gmail.com", "Test 6", "Body 6")
        assertFalse(sixth.ok)
        assertTrue(sixth.rateLimited)
        assertTrue(sixth.line.contains("limit", ignoreCase = true))
        assertTrue(sixth.line.contains("per hour", ignoreCase = true))
        assertTrue(sixth.line.contains("draft is saved", ignoreCase = true))
        assertEquals(5, http.calls.count { it.second.contains("/messages/send") })
        clock += 3_600_001L
        assertNull(svc.sendLimitMessage())
        assertTrue(svc.send("corbinjs98@gmail.com", "Later", "Body").ok)
    }

    @Test
    fun apiFailureSaysPlainLineAndKeepsDraftSaved() = runBlocking {
        val http = FakeHttp()
        http.handler = { m, u, _, _ ->
            when {
                m == "GET" && u.endsWith("/v0/inboxes?limit=100") -> HttpX.Res(200, """{"inboxes":[]}""")
                m == "POST" && u.endsWith("/v0/inboxes") -> HttpX.Res(500, """{"error":"am_secret123 leaked?"}""")
                else -> HttpX.Res(500, "{}")
            }
        }
        val state = MemoryOwnEmailState()
        val svc = service(http, state)
        assertNull(svc.ensureInbox())
        assertNull(svc.listMessages())
        val out = svc.send("corbinjs98@gmail.com", "Subject", "Body")
        assertFalse(out.ok)
        assertTrue(out.line.contains("Email is not available right now"))
        assertTrue(out.line.contains("draft is saved"))
        assertFalse(out.line.contains("am_secret123"))
        svc.keepDraft("d1", "corbinjs98@gmail.com", "Subject", "Body")
        assertEquals(1, svc.drafts().size)
        assertEquals("Body", svc.drafts()[0].getString("text"))
    }

    @Test
    fun syncOwnEmailRecordIsReservedAndRoundTrips() {
        assertTrue(SyncRules.isOwnEmailRecord("settings-own-email"))
        assertTrue(SyncRules.isReservedTaskRecord("settings-own-email"))
        assertEquals("settings-own-email", SyncRules.OWN_EMAIL_RECORD_ID)
        val other = SyncRules.isReservedTaskRecord("user-task-1")
        assertFalse(other)
    }
}
