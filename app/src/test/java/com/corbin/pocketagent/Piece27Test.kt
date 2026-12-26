package com.corbin.pocketagent

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class Piece27Test {
    private fun tempDir(): File = Files.createTempDirectory("p27").toFile()

    private class FakeHttp {
        val calls = mutableListOf<Triple<String, String, String?>>()
        var handler: (String, String, Map<String, String>, String?) -> HttpX.Res = { _, _, _, _ -> HttpX.Res(500, "{}") }
        fun call(m: String, u: String, h: Map<String, String>, b: String?, t: Int): HttpX.Res {
            calls.add(Triple(m, u, b))
            return handler(m, u, h, b)
        }
    }

    private fun toolbox(
        store: LrwStore,
        files: FileStore,
        http: FakeHttp = FakeHttp(),
        approve: suspend (ApprovalRequest) -> Boolean? = { false },
        incognito: Boolean = false,
        preview: suspend (String, String) -> PageInfo = { display, _ -> PageInfo(display, "Demo", "text", null) }
    ): LrwToolbox {
        val email = OwnEmailService("am_secret123", MemoryOwnEmailState(), http::call)
        return LrwToolbox(
            store = store,
            files = files,
            incognito = { incognito },
            keys = LrwKeys("tvly-secret123", "sk_test_secret123", "am_secret123"),
            http = http::call,
            approve = approve,
            preview = preview,
            ownEmail = email
        )
    }

    private fun call(name: String, args: String = "{}") = ToolCall(name, JSONObject(args))

    @Test
    fun defaultWorkspaceIsSeparateWithRealZerosAndWorkflowNodesAndLinks() {
        val ws = LrwRules.defaultWorkspace(1000L)
        assertEquals("Local Reach Workshop", ws.getString("name"))
        assertEquals("Cleveland and northeast Ohio", ws.getJSONObject("brief").getString("area"))
        assertEquals(0L, ws.getJSONObject("money").getLong("earnedCents"))
        assertEquals(0L, ws.getJSONObject("money").getLong("pendingCents"))
        assertEquals(0, ws.getJSONArray("leads").length())
        assertEquals(0, ws.getJSONArray("demos").length())
        assertEquals(0, ws.getJSONArray("drafts").length())
        assertEquals("09:00", ws.getJSONObject("schedule").getString("time"))
        val wf = ws.getJSONObject("workflow")
        val nodes = wf.getJSONArray("nodes")
        val links = wf.getJSONArray("links")
        assertEquals(9, nodes.length())
        assertEquals(nodes.length() - 1, links.length())
        for (i in 0 until links.length()) {
            assertEquals(nodes.getJSONObject(i).getString("id"), links.getJSONObject(i).getString("from"))
            assertEquals(nodes.getJSONObject(i + 1).getString("id"), links.getJSONObject(i).getString("to"))
        }
        assertTrue(LrwRules.moneyLine(ws).contains("Earned $0.00"))
        assertTrue(LrwRules.moneyLine(ws).contains("Pending $0.00"))
        assertTrue(LrwRules.moneyLine(ws).contains("Leads 0"))
    }

    @Test
    fun workspaceSurvivesRestartAndAbliteratedNeverWrites() {
        val dir = tempDir()
        val store = LrwStore(File(dir, "lrw"))
        val ws = store.load()
        LrwRules.addLead(ws, JSONObject().put("name", "Real Cleveland Shop").put("address", "1 Main St, Cleveland, OH").put("url", "https://example.com/shop").put("gap", "no website"), 2000L)
        ws.getJSONObject("money").put("earnedCents", 34900L)
        assertTrue(store.save(ws))
        val again = LrwStore(File(dir, "lrw")).load()
        assertEquals(1, again.getJSONArray("leads").length())
        assertEquals("Real Cleveland Shop", again.getJSONArray("leads").getJSONObject(0).getString("name"))
        assertEquals(34900L, again.getJSONObject("money").getLong("earnedCents"))

        val abDir = tempDir()
        val ab = LrwStore(File(abDir, "lrw"), incognito = { true })
        val abWs = ab.load()
        assertEquals(0, abWs.getJSONArray("leads").length())
        assertFalse(ab.save(abWs.put("name", "should not save")))
        assertFalse(File(File(abDir, "lrw"), "workspace.json").exists())
    }

    @Test
    fun scheduleDueRulesRespectTimeAndDayAndAreChangeable() {
        val now = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.DECEMBER, 26, 10, 30, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val sched = JSONObject().put("enabled", true).put("time", "09:00").put("lastRunDay", "")
        assertTrue(LrwRules.isDue(sched, now))
        assertTrue(LrwRules.autoStartLine(sched, now).contains("started on its own"))
        sched.put("time", "11:00")
        assertFalse(LrwRules.isDue(sched, now))
        sched.put("time", "09:00")
        sched.put("lastRunDay", LrwRules.dayKey(now))
        assertFalse(LrwRules.isDue(sched, now))
        sched.put("lastRunDay", "2026-12-25")
        assertTrue(LrwRules.isDue(sched, now))
        sched.put("enabled", false)
        assertFalse(LrwRules.isDue(sched, now))
        assertEquals(540, LrwRules.timeMinutes("09:00"))
        assertEquals(1050, LrwRules.timeMinutes("17:30"))
        assertTrue(LrwRules.timeMinutes("25:00") == null)
    }

    @Test
    fun paymentLinkNeedsApprovalFirstWithExactAmountAndPurpose() = runBlocking {
        val store = LrwStore(File(tempDir(), "lrw"), incognito = { true })
        val files = FileStore(tempDir(), tempDir())
        val http = FakeHttp()
        var seen: ApprovalRequest? = null
        val denied = toolbox(store, files, http, approve = { r -> seen = r; false })
        val r1 = denied.run(call("stripe_payment_link", """{"amount":"349","description":"One-page website for Cleveland barber"}"""))!!
        assertFalse(r1.ok)
        assertTrue(r1.text.contains("Denied"))
        assertTrue(http.calls.isEmpty())
        assertNotNull(seen)
        assertTrue(seen!!.detail.contains("$349.00 USD"))
        assertTrue(seen!!.detail.contains("One-page website for Cleveland barber"))
        assertEquals("stripe_payment_link", seen!!.tool)

        http.handler = { m, u, _, b ->
            assertEquals("POST", m)
            assertEquals("https://api.stripe.com/v1/payment_links", u)
            assertTrue(b!!.contains("unit_amount%5D=34900"))
            assertTrue(b.contains("line_items%5B0%5D%5Bprice_data%5D%5Bcurrency%5D=usd"))
            HttpX.Res(200, """{"id":"plink_1","url":"https://buy.stripe.com/test_123"}""")
        }
        val approved = toolbox(store, files, http, approve = { true })
        val r2 = approved.run(call("stripe_payment_link", """{"amount":"349","description":"One-page website"}"""))!!
        assertTrue(r2.text, r2.ok)
        assertTrue(r2.text.contains("https://buy.stripe.com/test_123"))
        assertEquals(1, http.calls.size)
    }

    @Test
    fun refundNeedsApprovalWithExactAmountAndNeverOverRefunds() = runBlocking {
        val store = LrwStore(File(tempDir(), "lrw"), incognito = { true })
        val files = FileStore(tempDir(), tempDir())
        val http = FakeHttp()
        http.handler = { m, u, _, b ->
            when {
                m == "GET" && u.contains("/payment_intents/pi_1") -> HttpX.Res(200, """{"id":"pi_1","amount":34900,"amount_received":34900,"currency":"usd","status":"succeeded"}""")
                m == "POST" && u.endsWith("/v1/refunds") -> HttpX.Res(200, """{"id":"re_1","amount":10000,"status":"succeeded"}""")
                else -> HttpX.Res(404, "{}")
            }
        }
        var seen: ApprovalRequest? = null
        val denied = toolbox(store, files, http, approve = { r -> seen = r; false })
        val over = denied.run(call("stripe_refund", """{"payment_intent":"pi_1","amount":"400"}"""))!!
        assertFalse(over.ok)
        assertTrue(over.text.contains("more than the paid amount"))
        assertTrue(http.calls.none { it.first == "POST" })
        val r1 = denied.run(call("stripe_refund", """{"payment_intent":"pi_1","amount":"100","reason":"requested by customer"}"""))!!
        assertFalse(r1.ok)
        assertTrue(r1.text.contains("Denied"))
        assertTrue(seen!!.detail.contains("$100.00 USD"))
        assertTrue(seen!!.detail.contains("pi_1"))
        assertTrue(http.calls.none { it.first == "POST" })

        val approved = toolbox(store, files, http, approve = { true })
        val r2 = approved.run(call("stripe_refund", """{"payment_intent":"pi_1","amount":"100","reason":"requested by customer"}"""))!!
        assertTrue(r2.text, r2.ok)
        val post = http.calls.first { it.first == "POST" }
        assertTrue(post.second.endsWith("/v1/refunds"))
        assertTrue(post.third!!.contains("amount=10000"))
        assertTrue(post.third!!.contains("reason=requested_by_customer"))
    }

    @Test
    fun mailSendNeedsApprovalShowingRecipientSubjectAndFullText() = runBlocking {
        val store = LrwStore(File(tempDir(), "lrw"), incognito = { true })
        val files = FileStore(tempDir(), tempDir())
        val http = FakeHttp()
        http.handler = { m, u, h, b ->
            when {
                m == "GET" && u.endsWith("/v0/inboxes?limit=100") -> HttpX.Res(200, """{"inboxes":[{"inbox_id":"inbox-own","email":"rook@agentmail.to","client_id":"rook-own-inbox-v1"}]}""")
                m == "POST" && u.contains("/inboxes/inbox-own/messages/send") -> {
                    assertEquals("Bearer am_secret123", h["Authorization"])
                    assertTrue(h["Authorization"]!!.contains("am_secret123"))
                    assertTrue(b!!.contains("owner@example.com"))
                    HttpX.Res(200, """{"message_id":"msg_1"}""")
                }
                else -> HttpX.Res(404, "{}")
            }
        }
        var seen: ApprovalRequest? = null
        val denied = toolbox(store, files, http, approve = { r -> seen = r; false })
        val text = "Hi, I made a demo site for your shop. The price is $349 once. Nothing was sent."
        val args = JSONObject().put("to", "owner@example.com").put("subject", "A simple website for your shop").put("text", text).toString()
        val r1 = denied.run(call("mail_send", args))!!
        assertFalse(r1.ok)
        assertTrue(r1.text.contains("Denied"))
        assertNotNull(seen)
        assertEquals("mail_send", seen!!.tool)
        assertTrue(seen!!.detail.contains("owner@example.com"))
        assertTrue(seen!!.detail.contains("A simple website for your shop"))
        assertTrue(seen!!.detail.contains(text))
        assertTrue(http.calls.none { it.first == "POST" })

        val approved = toolbox(store, files, http, approve = { true })
        val r2 = approved.run(call("mail_send", args))!!
        assertTrue(r2.text, r2.ok)
        assertTrue(r2.text.contains("owner@example.com"))
        assertEquals(1, http.calls.count { it.first == "POST" })
    }

    @Test
    fun mailDraftAndInboxOnlyUseOwnInboxAndNeverOtherInbox() = runBlocking {
        val store = LrwStore(File(tempDir(), "lrw"), incognito = { true })
        val files = FileStore(tempDir(), tempDir())
        val http = FakeHttp()
        http.handler = { m, u, _, b ->
            when {
                m == "GET" && u.endsWith("/v0/inboxes?limit=100") -> HttpX.Res(200, """{"inboxes":[{"inbox_id":"inbox-other"},{"inbox_id":"inbox-own","email":"rook@agentmail.to","client_id":"rook-own-inbox-v1"}]}""")
                m == "GET" && u.contains("/inboxes/inbox-own/messages") -> HttpX.Res(200, """{"messages":[{"message_id":"m1","from":"a@b.com","subject":"Hello","preview":"hi there"}]}""")
                m == "POST" && u.contains("/inboxes/inbox-own/drafts") -> HttpX.Res(200, """{"draft_id":"d1"}""")
                else -> HttpX.Res(404, "{}")
            }
        }
        val box = toolbox(store, files, http)
        val inbox = box.run(call("mail_inbox", """{"limit":5}"""))!!
        assertTrue(inbox.ok)
        assertTrue(inbox.text.contains("Hello"))
        val draft = box.run(call("mail_draft", """{"to":"lead@example.com","subject":"A simple website","text":"Hello from Local Reach Workshop."}"""))!!
        assertTrue(draft.text, draft.ok)
        assertTrue(draft.text.contains("not sent"))
        assertTrue(http.calls.none { it.second.contains("inbox-other") })
        assertTrue(http.calls.none { it.second.contains("/messages/send") })
    }

    @Test
    fun abliteratedRefusesStripeMailAndLrwAndSavesNothing() = runBlocking {
        val dir = tempDir()
        val store = LrwStore(File(dir, "lrw"), incognito = { true })
        val files = FileStore(tempDir(), tempDir())
        val http = FakeHttp()
        val box = toolbox(store, files, http, incognito = true)
        for (name in listOf("stripe_payment_link", "stripe_list_payments", "stripe_get_payment", "stripe_refund", "mail_inbox", "mail_read", "mail_draft", "mail_send", "lrw_save_lead", "lrw_make_demo", "lrw_open_demo", "lrw_save_draft", "lrw_note", "lrw_workspace_read")) {
            val r = box.run(call(name, """{"amount":"349","description":"x","to":"a@b.com","subject":"s","text":"t","name":"n","url":"https://x.com","gap":"no site","lead":"n"}"""))!!
            assertFalse("$name should refuse", r.ok)
            assertTrue("$name plain refusal: ${r.text}", r.text.contains("Abliterated mode"))
        }
        assertTrue(http.calls.isEmpty())
        assertFalse(File(File(dir, "lrw"), "workspace.json").exists())
        // ToolRunner dispatch also refuses and saves nothing.
        val runner = ToolRunner(MemoryService(InMemoryBackend()), files, lrwStore = store, incognito = { true })
        val r = runner.run(call("stripe_list_payments"))
        assertFalse(r.ok)
        assertTrue(r.text.contains("Abliterated mode"))
        assertFalse(File(File(dir, "lrw"), "workspace.json").exists())
    }

    @Test
    fun providerErrorsMaskSecretsAndTavilyReturnsRealFields() = runBlocking {
        val store = LrwStore(File(tempDir(), "lrw"), incognito = { true })
        val files = FileStore(tempDir(), tempDir())
        val http = FakeHttp()
        http.handler = { _, u, h, b ->
            if (u.contains("tavily") && b?.contains("\"query\":\"x\"") != true) {
                assertEquals("Bearer tvly-secret123", h["Authorization"])
                HttpX.Res(200, """{"results":[{"title":"Cleveland Barber","url":"https://clebarber.example","content":"123 Main St, Cleveland, OH. Call 216-555-0100."},{"title":"Second","url":"https://second.example","content":"No website listed."}]}""")
            } else {
                HttpX.Res(401, """{"error":{"message":"Invalid key sk_test_secret123 and tvly-secret123 and am_secret123"}}""")
            }
        }
        val box = toolbox(store, files, http)
        val search = box.run(call("web_search", """{"query":"Cleveland barber no website"}"""))!!
        assertTrue(search.ok)
        assertTrue(search.text.contains("Cleveland Barber"))
        assertTrue(search.text.contains("https://clebarber.example"))
        assertTrue(search.text.contains("123 Main St, Cleveland, OH"))
        val badStripe = box.run(call("stripe_list_payments"))!!
        assertFalse(badStripe.ok)
        assertFalse(badStripe.text.contains("sk_test_secret123"))
        assertTrue(badStripe.text.contains("[hidden]"))
        val badTavily = box.run(call("web_search", """{"query":"x"}"""))
        assertFalse(badTavily!!.ok)
        assertFalse(badTavily.text.contains("tvly-secret123"))
    }

    @Test
    fun firstMoneyLoopToolsSaveRealLeadsDemoFileDraftAndNodesWithNoMoneyInvented() = runBlocking {
        val dir = tempDir()
        val store = LrwStore(File(dir, "lrw"))
        val docs = File(dir, "docs")
        val files = FileStore(docs, File(dir, "tmp"))
        var previewHtml = ""
        val http = FakeHttp()
        http.handler = { _, _, _, _ -> HttpX.Res(500, "offline") }
        val box = toolbox(store, files, http, preview = { display, html -> previewHtml = html; PageInfo(display, "Demo title", "Demo text", null) })
        val lead = box.run(call("lrw_save_lead", """{"name":"Cleveland Barber Co","address":"123 Main St, Cleveland, OH","url":"https://clebarber.example","gap":"no website found","niche":"barber shops","service":"Website","phone":"216-555-0100"}"""))!!
        assertTrue(lead.text, lead.ok)
        val demo = box.run(call("lrw_make_demo", """{"lead":"Cleveland Barber Co","service":"Website","city":"Cleveland","phone":"216-555-0100","address":"123 Main St, Cleveland, OH","hook":"Walk-ins welcome on Main Street."}"""))!!
        assertTrue(demo.text, demo.ok)
        assertTrue(demo.text.contains("lrw-demo-cleveland-barber-co.html"))
        val demoFile = File(docs, "lrw-demo-cleveland-barber-co.html")
        assertTrue(demoFile.isFile)
        val html = demoFile.readText()
        assertTrue(html.contains("Cleveland Barber Co"))
        assertTrue(html.contains("216-555-0100"))
        assertTrue(html.contains("viewport"))
        val open = box.run(call("lrw_open_demo"))!!
        assertTrue(open.text, open.ok)
        assertTrue(open.text.contains("browser card"))
        assertTrue(previewHtml.contains("Cleveland Barber Co"))
        val draftText = "Hi, I saw Cleveland Barber Co on Main Street. Walk-ins welcome stood out. I build one-page sites for Cleveland shops for $349 once, with hours, services and a call button that work on a phone. Can we have a short call this week? If you would rather not hear from me, reply stop and I will not write again."
        // AgentMail is offline here; the draft must still be saved locally and nothing sent.
        val draft = box.run(call("lrw_save_draft", JSONObject().put("lead", "Cleveland Barber Co").put("to", "owner@clebarber.example").put("subject", "A simple website for Cleveland Barber Co").put("text", draftText).toString()))!!
        assertTrue(draft.text, draft.ok)
        assertTrue(draft.text.contains("No email was sent"))
        val note = box.run(call("lrw_note", """{"worked":"Tavily found real Cleveland barber with no site","failed":"AgentMail draft offline"}"""))!!
        assertTrue(note.ok)
        val ws = LrwStore(File(dir, "lrw")).load()
        assertEquals(1, ws.getJSONArray("leads").length())
        assertEquals("https://clebarber.example", ws.getJSONArray("leads").getJSONObject(0).getString("url"))
        assertEquals(1, ws.getJSONArray("demos").length())
        assertEquals(1, ws.getJSONArray("drafts").length())
        assertEquals("pending", ws.getJSONArray("drafts").getJSONObject(0).getString("status"))
        assertEquals(0L, ws.getJSONObject("money").getLong("earnedCents"))
        assertEquals(0L, ws.getJSONObject("money").getLong("pendingCents"))
        val nodes = ws.getJSONObject("workflow").getJSONArray("nodes")
        fun status(id: String): String {
            for (i in 0 until nodes.length()) if (nodes.getJSONObject(i).getString("id") == id) return nodes.getJSONObject(i).getString("status")
            return ""
        }
        assertEquals("done", status("save_leads"))
        assertEquals("done", status("demo"))
        assertEquals("done", status("show_demo"))
        assertEquals("done", status("draft"))
        assertEquals("pending", status("payment"))
        val read = box.run(call("lrw_workspace_read"))!!
        assertTrue(read.ok)
        assertTrue(read.text.contains("Cleveland Barber Co"))
        assertTrue(read.text.contains("Earned $0.00"))
        val prompt = LrwPrompt.system(ws)
        assertTrue(prompt.contains("Nothing was sent."))
        assertTrue(prompt.contains("https://clebarber.example"))
        assertTrue(prompt.contains("max 150 words", ignoreCase = true) || prompt.contains("150 words or less"))
    }

    @Test
    fun stepLabelsArePlainForNewTools() {
        assertEquals("Searching the web for: Cleveland barber no site", StepRules.label(call("web_search", """{"query":"Cleveland barber no site"}""")))
        assertEquals("Reading Rook's inbox", StepRules.label(call("mail_inbox")))
        assertEquals("Building demo page: Cleveland Barber Co", StepRules.label(call("lrw_make_demo", """{"lead":"Cleveland Barber Co"}""")))
        assertTrue(StepRules.label(call("stripe_payment_link", """{"amount":"349","description":"Website"}""")).contains("payment link"))
        assertTrue(StepRules.label(call("mail_send", """{"to":"a@b.com"}""")).contains("approval"))
        assertEquals("Lead saved", StepRules.resultLine("lrw_save_lead", true, "Saved"))
        assertEquals("Demo page opened in the browser card", StepRules.resultLine("lrw_open_demo", true, "Opened"))
        assertEquals("That is off in Abliterated mode.", StepRules.resultLine("mail_inbox", false, "Error: Abliterated mode: mail is off."))
    }

    @Test
    fun markRunStoresRealSummaryAndRunDay() {
        val dir = tempDir()
        val store = LrwStore(File(dir, "lrw"))
        val ws = store.load()
        LrwRules.addLead(ws, JSONObject().put("name", "Real Lead").put("url", "https://real.example").put("gap", "broken site"), 100L)
        val summary = "Found Real Lead. Nothing was sent."
        store.markRun("auto", summary, ws, 123456L)
        val again = LrwStore(File(dir, "lrw")).load()
        assertEquals(1, again.getJSONArray("runs").length())
        assertEquals("auto", again.getJSONArray("runs").getJSONObject(0).getString("trigger"))
        assertEquals(LrwRules.dayKey(123456L), again.getJSONObject("schedule").getString("lastRunDay"))
        assertTrue(again.getJSONArray("runs").getJSONObject(0).getString("summary").contains("Nothing was sent."))
    }
}
