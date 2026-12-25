package com.corbin.pocketagent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Base64

class FeaturesV160Test {
    private fun tempDir(): File = Files.createTempDirectory("rook-v160").toFile()
    private fun call(name: String, args: String = "{}") = ToolCall(name, JSONObject(args))

    private class FakeApprovalStore : ApprovalStore {
        val rows = mutableListOf<ApprovalRecord>()
        private var next = 1L
        override fun addApproval(what: String, target: String, payload: String, made: Long): Long {
            val id = next++
            rows.add(ApprovalRecord(id, what, target, payload, "waiting", made, 0L))
            return id
        }
        override fun setApprovalStatus(id: Long, status: String, decided: Long) {
            val i = rows.indexOfFirst { it.id == id }
            if (i >= 0) rows[i] = rows[i].copy(status = status, decided = decided)
        }
        override fun waitingApprovals(): List<ApprovalRecord> = rows.filter { it.status == "waiting" }
        override fun approvals(): List<ApprovalRecord> = rows.toList()
    }

    private fun req() = ApprovalRequest(
        tool = "gmail_send",
        action = "Send email to ada@example.com",
        target = "Gmail",
        detail = "Subject: Dues\nPlease pay 50",
        argsJson = """{"to":"ada@example.com","subject":"Dues","body":"Please pay 50"}"""
    )

    // ---------- Approval gate ----------

    @Test
    fun approvalGateNothingRunsWithoutApprove() = runBlocking {
        val store = FakeApprovalStore()
        val decision = CompletableDeferred<Boolean>()
        var ran = 0
        val gate = ApprovalGate(store, { false }, { 1000L }) { _, _ -> decision.await() }
        val job = launch { gate.runEffect(req()) { ran++; "sent" } }
        delay(40)
        assertEquals("effect must not run while waiting", 0, ran)
        assertEquals("waiting", store.rows.single().status)
        assertEquals(1, gate.restoreWaiting().size)
        decision.complete(true)
        job.join()
        assertEquals(1, ran)
        assertEquals("approved", store.rows.single().status)
        assertEquals("Send email to ada@example.com", ApprovalPayload.action(store.rows.single().payload))
        assertEquals("Gmail", store.rows.single().target)
        assertTrue(store.rows.single().what.contains("Send email to ada@example.com"))
        assertTrue(store.rows.single().what.contains("Subject: Dues"))
    }

    @Test
    fun denyCancelsAndNeverRunsEffect() = runBlocking {
        val store = FakeApprovalStore()
        var ran = 0
        val gate = ApprovalGate(store, { false }, { 2000L }) { _, _ -> false }
        val out = gate.runEffect(req()) { ran++; "sent" }
        assertEquals(0, ran)
        assertTrue(out.startsWith("Denied: cancelled"))
        assertEquals("denied", store.rows.single().status)
        assertTrue(store.rows.single().decided > 0)
        assertTrue(gate.restoreWaiting().isEmpty())
    }

    @Test
    fun waitingApprovalSurvivesRestartAndCanBeDecidedLater() = runBlocking {
        val store = FakeApprovalStore()
        val stuck = CompletableDeferred<Boolean>()
        val gate = ApprovalGate(store, { false }, { 3000L }) { _, _ -> stuck.await() }
        val job = launch { gate.runEffect(req()) { "sent" } }
        delay(40)
        job.cancelAndJoin() // app closes while the card is still waiting
        assertEquals("waiting", store.rows.single().status)
        // New process opens the chat again.
        val gate2 = ApprovalGate(store, { false }, { 4000L }) { _, _ -> false }
        val waiting = gate2.restoreWaiting()
        assertEquals(1, waiting.size)
        assertEquals("Send email to ada@example.com", ApprovalPayload.action(waiting[0].payload))
        assertEquals("Subject: Dues\nPlease pay 50", ApprovalPayload.detail(waiting[0].payload))
        val decided = gate2.decideRestored(waiting[0], true)
        assertEquals("approved", decided.status)
        assertEquals("approved", store.rows.single().status)
        assertTrue(gate2.restoreWaiting().isEmpty())
    }

    @Test
    fun abliteratedStoresNothingAndHidesNormalApprovals() = runBlocking {
        val store = FakeApprovalStore()
        // An approval left waiting from Normal mode.
        store.addApproval("Send email to ada@example.com — Gmail", "Gmail", req().payloadJson(), 5000L)
        assertEquals(1, store.rows.size)

        var shown = 0
        val incog = ApprovalGate(store, { true }, { 6000L }) { _, _ -> shown++; true }
        assertTrue(incog.restoreWaiting().isEmpty())
        assertTrue(incog.request(req().copy(action = "Send SMS to +15550100", target = "Phone SMS")))
        assertEquals(1, shown)
        assertEquals("Abliterated must not add a row", 1, store.rows.size)
        assertTrue(incog.restoreWaiting().isEmpty())
        // The Normal record was not changed either.
        assertEquals("waiting", store.rows.single().status)
        // A denied request in Abliterated also saves nothing.
        val incogDeny = ApprovalGate(store, { true }, { 7000L }) { _, _ -> false }
        assertFalse(incogDeny.request(req()))
        assertEquals(1, store.rows.size)
    }

    @Test
    fun approvalRegistryLiveAndRestoredDecisions() = runBlocking {
        val reg = ApprovalRegistry()
        val id = 9L
        val d = reg.register(id)
        assertEquals(1, reg.waitingCount())
        assertEquals(true, reg.decide(id, true))
        assertTrue(d.await())
        assertFalse(reg.decide(id, false))
        val t = reg.newTransientId()
        assertTrue(t < 0)
        assertTrue(reg.newTransientId() < t)
        val d2 = reg.register(t)
        assertTrue(reg.decide(t, false))
        assertFalse(d2.await())
    }

    @Test
    fun approvalRulesCoverWritesAndPlainLines() {
        for (t in listOf(
            "gmail_send", "send_sms", "open_sms_draft", "share_message",
            "calendar_create", "calendar_update", "calendar_delete",
            "gcal_create", "gcal_update", "gcal_delete", "delete_task",
            "github_create_issue", "github_comment", "github_close_issue", "request_payment", "mcp_call"
        )) assertTrue("$t needs approval", ApprovalRules.needsApproval(t))
        for (t in listOf("gmail_search", "read_sheet", "github_list_repos", "github_read_file", "github_read_issue", "github_read_pull", "list_tasks", "mcp_list_tools")) {
            assertFalse("$t must not need approval", ApprovalRules.needsApproval(t))
        }
        assertTrue(ApprovalRules.PAYMENT_LINE.contains("cannot pay itself"))
        assertTrue(ApprovalRules.PAYMENT_LINE.contains("card number"))
        assertTrue(ApprovalRules.GOOGLE_LINE.contains("Google 2-step verification"))
        assertTrue(ApprovalRules.NOT_BUILT_LINE.contains("Notion"))
        assertTrue(ApprovalRules.NOT_BUILT_LINE.contains("Slack"))
        val r = ApprovalTexts.payment("Coffee", "$4.50", "https://pay.example.com/x", "{}")
        assertEquals("Pay $4.50 for Coffee", r.action)
        assertTrue(r.oneLine().contains("$4.50"))
    }

    // ---------- GitHub device flow ----------

    private fun flowPost(responses: MutableList<HttpX.Res>, calls: MutableList<Pair<String, String>> = mutableListOf()): (String, String) -> HttpX.Res =
        { url, body -> calls.add(url to body); responses.removeAt(0) }

    private fun deviceCode(interval: Long = 5, expires: Long = 900) =
        DeviceCode("dev123", "ABCD-1234", "https://github.com/login/device", expires, interval, 1_000_000L)

    @Test
    fun deviceFlowStartAndPollStates() {
        val calls = mutableListOf<Pair<String, String>>()
        val responses = mutableListOf(
            HttpX.Res(200, """{"device_code":"dev123","user_code":"ABCD-1234","verification_uri":"https://github.com/login/device","expires_in":900,"interval":5}"""),
            HttpX.Res(200, """{"error":"authorization_pending"}"""),
            HttpX.Res(200, """{"error":"slow_down","interval":10}"""),
            HttpX.Res(200, """{"access_token":"gho_real_token","token_type":"bearer","scope":"repo"}"""),
            HttpX.Res(200, """{"error":"access_denied"}"""),
            HttpX.Res(200, """{"error":"expired_token"}"""),
            HttpX.Res(200, """{"error":"authorization_pending"}""")
        )
        val flow = GitHubDeviceFlow(post = flowPost(responses, calls), clock = { 1_000_000L })
        assertEquals("Ov23li3oZlZx3H6k8bEl", GitHubDeviceFlow.CLIENT_ID)
        assertEquals("https://github.com/login/oauth/access_token", GitHubDeviceFlow.TOKEN_URL)
        val started = flow.start()
        assertTrue(started is GitHubDeviceFlow.Start.Ok)
        val code = (started as GitHubDeviceFlow.Start.Ok).code
        assertEquals("ABCD-1234", code.userCode)
        assertEquals("https://github.com/login/device", code.verificationUri)
        assertEquals(5L, code.interval)
        // Start call: public client ID, no secret.
        assertEquals(GitHubDeviceFlow.DEVICE_CODE_URL, calls[0].first)
        assertTrue(calls[0].second.contains("client_id=Ov23li3oZlZx3H6k8bEl"))
        assertFalse(calls[0].second.contains("client_secret"))
        assertTrue(calls[0].second.contains("scope=repo"))
        assertTrue(flow.poll(code, 1_000_000L) is PollResult.Pending)
        assertTrue(flow.poll(code, 1_000_000L) is PollResult.SlowDown)
        val tok = flow.poll(code, 1_000_000L)
        assertTrue(tok is PollResult.Token)
        assertEquals("gho_real_token", (tok as PollResult.Token).token)
        assertTrue(calls[3].second.contains("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Adevice_code"))
        assertFalse(calls[3].second.contains("client_secret"))
        assertTrue(flow.poll(code, 1_000_000L) is PollResult.Denied)
        assertTrue(flow.poll(code, 1_000_000L) is PollResult.Expired)
        assertTrue(flow.poll(code, 1_000_000L + 901_000L) is PollResult.Expired)
        // Start error is plain.
        val bad = GitHubDeviceFlow(post = { _, _ -> HttpX.Res(404, """{"error":"unauthorized_client","error_description":"bad client"}""") }, clock = { 0L }).start()
        assertTrue(bad is GitHubDeviceFlow.Start.Err)
        assertTrue((bad as GitHubDeviceFlow.Start.Err).message.contains("bad client"))
    }

    // ---------- GitHub connector state machine ----------

    private class FakeTokenStore(var saved: String? = null, var savedLogin: String = "") : GitHubTokenStore {
        override fun saveToken(token: String) { saved = token }
        override fun token(): String? = saved
        override fun saveLogin(login: String) { savedLogin = login }
        override fun login(): String = savedLogin
        override fun clear() { saved = null; savedLogin = "" }
    }

    @Test
    fun connectorStateMachineConnectsPollsAndDisconnects() {
        val responses = mutableListOf(
            HttpX.Res(200, """{"device_code":"dev123","user_code":"WXYZ-9876","verification_uri":"https://github.com/login/device","expires_in":900,"interval":5}"""),
            HttpX.Res(200, """{"error":"authorization_pending"}"""),
            HttpX.Res(200, """{"access_token":"gho_abc"}""")
        )
        val flow = GitHubDeviceFlow(post = flowPost(responses), clock = { 1_000_000L })
        val store = FakeTokenStore()
        val c = GitHubConnector(flow, store, clock = { 1_000_000L })
        assertTrue(c.state is GitHubState.Disconnected)
        val s1 = c.start()
        assertTrue(s1 is GitHubState.Waiting)
        assertEquals("WXYZ-9876", (s1 as GitHubState.Waiting).code.userCode)
        assertTrue(c.state is GitHubState.Waiting)
        assertTrue(c.pollOnce() is GitHubState.Waiting) // pending keeps waiting
        val s3 = c.pollOnce()
        assertTrue(s3 is GitHubState.Connected)
        assertEquals("gho_abc", store.token())
        assertEquals("gho_abc", c.token())
        assertEquals(GitHubState.Disconnected, c.disconnect())
        assertEquals(null, store.token())
        assertEquals(GitHubState.Disconnected, c.state)
        // A failed start is a plain Failed state and keeps no token.
        val badFlow = GitHubDeviceFlow(post = { _, _ -> HttpX.Res(500, "oops") }, clock = { 0L })
        val c2 = GitHubConnector(badFlow, FakeTokenStore())
        assertTrue(c2.start() is GitHubState.Failed)
        // Already saved token opens as Connected.
        assertTrue(GitHubConnector(flow, FakeTokenStore("gho_old", "thatscorb98-create")).state is GitHubState.Connected)
    }

    // ---------- GitHub client ----------

    private class FakeGitHubHttp(private val handler: (String, String, String?) -> HttpX.Res) : GitHubHttp {
        val calls = mutableListOf<Triple<String, String, String?>>()
        override fun call(method: String, url: String, body: String?): HttpX.Res {
            calls.add(Triple(method, url, body))
            return handler(method, url, body)
        }
    }

    @Test
    fun githubClientReadsReposFilesIssuesAndPulls() {
        val fileText = "hello from repo"
        val b64 = Base64.getEncoder().encodeToString(fileText.toByteArray())
        val http = FakeGitHubHttp { m, url, _ ->
            when {
                url.endsWith("/user/repos?sort=updated&per_page=20") -> HttpX.Res(200, """[{"full_name":"thatscorb98-create/pocket-agent","private":false,"description":"Rook"},{"full_name":"thatscorb98-create/secret","private":true,"description":""}]""")
                url.contains("/contents/README.md") -> HttpX.Res(200, """{"type":"file","encoding":"base64","content":"$b64"}""")
                url.contains("/contents/src") -> HttpX.Res(200, """{"type":"dir"}""")
                url.contains("/issues?state=open") -> HttpX.Res(200, """[{"number":3,"title":"Fix bug","state":"open"},{"number":7,"title":"Add docs","state":"open","pull_request":{}}]""")
                url.endsWith("/issues/3") && m == "GET" -> HttpX.Res(200, """{"number":3,"title":"Fix bug","state":"open","body":"It crashes","comments":2,"author":{"login":"corbin"}}""")
                url.endsWith("/pulls/7") -> HttpX.Res(200, """{"number":7,"title":"Add docs","state":"open","body":"Docs body","merged":false,"head":{"ref":"docs"},"base":{"ref":"main"},"user":{"login":"corbin"}}""")
                url.endsWith("/issues/3/comments") && m == "POST" -> HttpX.Res(201, """{"id":1}""")
                url.endsWith("/issues") && m == "POST" -> HttpX.Res(201, """{"number":8,"title":"New issue","html_url":"https://github.com/o/r/issues/8"}""")
                url.endsWith("/issues/3") && m == "PATCH" -> HttpX.Res(200, """{"number":3,"state":"closed"}""")
                url.contains("bad") -> HttpX.Res(404, """{"message":"Not Found"}""")
                else -> HttpX.Res(500, "unexpected")
            }
        }
        val gh = GitHubClient("gho_t", http)
        val repos = gh.listRepos()
        assertTrue(repos.contains("thatscorb98-create/pocket-agent (public)"))
        assertTrue(repos.contains("thatscorb98-create/secret (private)"))
        val file = gh.readFile("thatscorb98-create", "pocket-agent", "README.md")
        assertTrue(file.contains("hello from repo"))
        assertTrue(gh.readFile("o", "r", "src").contains("not a file"))
        val issues = gh.listIssues("o", "r")
        assertTrue(issues.contains("PR #7: Add docs"))
        assertTrue(issues.contains("Issue #3: Fix bug"))
        val issue = gh.readIssue("o", "r", 3)
        assertTrue(issue.contains("It crashes"))
        assertTrue(issue.contains("Comments: 2"))
        val pr = gh.readPull("o", "r", 7)
        assertTrue(pr.contains("docs -> main"))
        assertTrue(gh.createIssue("o", "r", "New issue", "Body").contains("Created issue #8"))
        assertTrue(gh.comment("o", "r", 3, "Looks good").contains("Posted a comment on #3"))
        assertTrue(gh.closeIssue("o", "r", 3).contains("Closed issue #3"))
        val commentCall = http.calls.first { it.first == "POST" && it.second.endsWith("/issues/3/comments") }
        assertTrue(commentCall.third!!.contains("Looks good"))
        val closeCall = http.calls.first { it.first == "PATCH" }
        assertTrue(closeCall.third!!.contains("\"closed\""))
        assertTrue(gh.readIssue("o", "bad", 1).startsWith("GitHub error 404"))
        assertTrue(GitHubClient("t", FakeGitHubHttp { _, _, _ -> HttpX.Res(0, "timeout") }).listRepos().startsWith("GitHub is unreachable"))
    }

    // ---------- MCP ----------

    @Test
    fun mcpHeadersWriteRulesAndClient() {
        val headers = McpRules.parseHeaders("Authorization: Bearer abc\n\nX-Test: 1\nbadline")
        assertEquals("Bearer abc", headers["Authorization"])
        assertEquals("1", headers["X-Test"])
        assertEquals(2, headers.size)
        assertTrue(McpRules.isWrite("create_issue"))
        assertTrue(McpRules.isWrite("update_page"))
        assertTrue(McpRules.isWrite("delete_file"))
        assertTrue(McpRules.isWrite("send_message"))
        assertTrue(McpRules.isWrite("post_comment"))
        assertFalse(McpRules.isWrite("get_issue"))
        assertFalse(McpRules.isWrite("list_issues"))
        assertFalse(McpRules.isWrite("search"))
        assertFalse(McpRules.isWrite("read_page"))

        val seen = mutableListOf<Pair<String, Map<String, String>>>()
        val client = McpClient("https://mcp.example.com/rpc", headers) { _, h, body ->
            seen.add(body to h)
            when {
                body.contains("\"initialize\"") -> HttpX.Res(200, """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-03-26"}}""", mapOf("mcp-session-id" to "sess-1"))
                body.contains("notifications/initialized") -> HttpX.Res(202, "")
                body.contains("\"tools/list\"") -> HttpX.Res(200, "event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"tools\":[{\"name\":\"get_issue\",\"description\":\"Read an issue\"},{\"name\":\"create_comment\",\"description\":\"Write a comment\"}]}}\n")
                body.contains("\"tools/call\"") -> HttpX.Res(200, """{"jsonrpc":"2.0","id":3,"result":{"content":[{"type":"text","text":"Issue title: Fix bug"}]}}""")
                else -> HttpX.Res(500, "unexpected")
            }
        }
        val list = client.listTools()
        assertTrue(list.ok)
        assertTrue(list.text.contains("get_issue — Read an issue [reads]"))
        assertTrue(list.text.contains("create_comment — Write a comment [writes: needs approval]"))
        assertEquals("sess-1", client.sessionId)
        val listReq = seen.first { it.first.contains("\"tools/list\"") }
        assertEquals("sess-1", listReq.second["Mcp-Session-Id"])
        assertEquals("Bearer abc", listReq.second["Authorization"])
        val callRes = client.callTool("get_issue", JSONObject().put("number", 3))
        assertTrue(callRes.ok)
        assertTrue(callRes.text.contains("Issue title: Fix bug"))
        val callReq = seen.last { it.first.contains("\"tools/call\"") }
        assertTrue(callReq.first.contains("\"arguments\":{\"number\":3}"))
        // Error and bad replies are plain.
        val errClient = McpClient("https://mcp.example.com/rpc", emptyMap()) { _, _, _ -> HttpX.Res(401, "no") }
        assertFalse(errClient.listTools().ok)
        assertTrue(errClient.listTools().text.startsWith("MCP error 401"))
        val badJson = McpClient("https://x/rpc", emptyMap()) { _, _, _ -> HttpX.Res(200, "not json", mapOf("mcp-session-id" to "s")) }
        assertFalse(badJson.listTools().ok)
    }

    // ---------- ToolRunner approval wiring ----------

    private class SmallGmail : GmailOps {
        val sent = mutableListOf<String>()
        override suspend fun search(query: String, max: Int) = ""
        override suspend fun read(id: String) = ""
        override suspend fun send(to: String, subject: String, body: String): String {
            sent.add("$to|$subject|$body")
            return "Sent the email to $to."
        }
        override suspend fun draft(to: String, subject: String, body: String) = ""
    }

    private class SmallAutomation : AutomationToolOps {
        var deleted = 0L
        override fun create(title: String, kind: String, source: String, instruction: String, intervalMinutes: Long) = "Created task #1."
        override fun list() = "- [#1] Watch"
        override fun pause(id: Long) = "Paused task #$id."
        override fun resume(id: Long) = "Resumed task #$id."
        override fun runNow(id: Long) = "Started task #$id."
        override fun history(id: Long) = ""
        override fun delete(id: Long): String { deleted = id; return "Deleted task #$id." }
    }

    @After
    fun clearBridge() {
        ApprovalBridge.gate = null
        ApprovalBridge.autoApprove = false
        GitHubSession.store = null
        McpStore.prefs = null
    }

    @Test
    fun toolRunnerStopsSendsAndDeletesUntilApproved() = runBlocking {
        val root = tempDir()
        val docs = File(root, "docs").apply { mkdirs() }
        val tmp = File(root, "tmp").apply { mkdirs() }
        val memory = MemoryService(InMemoryBackend(), incognito = { false })
        val files = FileStore(docs, tmp) { false }
        val gmail = SmallGmail()
        val auto = SmallAutomation()
        val store = FakeApprovalStore()
        val tools = ToolRunner(memory, files, gmailOps = gmail, automationOps = auto)

        // Deny: no send, no delete.
        ApprovalBridge.gate = ApprovalGate(store, { false }, { 100L }) { _, _ -> false }
        val deniedMail = tools.run(call("gmail_send", """{"to":"ada@example.com","subject":"Hi","body":"Hello"}"""))
        assertFalse(deniedMail.ok)
        assertTrue(gmail.sent.isEmpty())
        val deniedTask = tools.run(call("delete_task", """{"id":4}"""))
        assertFalse(deniedTask.ok)
        assertEquals(0L, auto.deleted)
        assertEquals(2, store.rows.size)
        assertTrue(store.rows.all { it.status == "denied" })

        // Approve: send and delete happen once.
        var cards = 0
        ApprovalBridge.gate = ApprovalGate(store, { false }, { 200L }) { _, _ -> cards++; true }
        val okMail = tools.run(call("gmail_send", """{"to":"ada@example.com","subject":"Hi","body":"Hello"}"""))
        assertTrue(okMail.ok)
        assertEquals(listOf("ada@example.com|Hi|Hello"), gmail.sent)
        val okTask = tools.run(call("delete_task", """{"id":4}"""))
        assertTrue(okTask.ok)
        assertEquals(4L, auto.deleted)
        assertEquals(2, cards)
        assertEquals("approved", store.rows[2].status)
        // The card text carries what, where and the exact text.
        assertEquals("Send email to ada@example.com", ApprovalPayload.action(store.rows[2].payload))
        assertEquals("Gmail", ApprovalPayload.target(store.rows[2].payload))
        assertTrue(ApprovalPayload.detail(store.rows[2].payload).contains("Subject: Hi"))
    }

    @Test
    fun toolRunnerPaymentHandsOffToBrowserAndNeverPays() = runBlocking {
        val root = tempDir()
        val memory = MemoryService(InMemoryBackend(), incognito = { false })
        val files = FileStore(File(root, "docs").apply { mkdirs() }, File(root, "tmp").apply { mkdirs() }) { false }
        val tools = ToolRunner(memory, files)
        val opened = mutableListOf<String>()
        val oldLaunch = BrowserBridge.launch
        BrowserBridge.launch = { url -> opened.add(url) }
        try {
            val store = FakeApprovalStore()
            // Deny: nothing opens.
            ApprovalBridge.gate = ApprovalGate(store, { false }, { 1L }) { _, _ -> false }
            val denied = tools.run(call("request_payment", """{"what":"Coffee","amount":"$4.50","url":"https://pay.example.com/x"}"""))
            assertFalse(denied.ok)
            assertTrue(opened.isEmpty())
            // Approve: opens the page and says it cannot pay itself.
            ApprovalBridge.gate = ApprovalGate(store, { false }, { 2L }) { _, _ -> true }
            val ok = tools.run(call("request_payment", """{"what":"Coffee","amount":"$4.50","url":"https://pay.example.com/x"}"""))
            assertTrue(ok.ok)
            assertEquals(listOf("https://pay.example.com/x"), opened)
            assertTrue(ok.text.contains("Rook cannot pay itself"))
            assertEquals(2, store.rows.size)
            val payload = store.rows.last().payload
            assertEquals("Pay $4.50 for Coffee", ApprovalPayload.action(payload))
            assertTrue(ApprovalPayload.detail(payload).contains("Amount: $4.50"))
            // Bad args are refused before any card.
            val bad = tools.run(call("request_payment", """{"what":"Coffee","amount":"$4.50","url":"javascript:alert(1)"}"""))
            assertFalse(bad.ok)
            assertEquals(2, store.rows.size)
        } finally {
            BrowserBridge.launch = oldLaunch
        }
    }

    @Test
    fun githubToolsNeedTokenAndApproval() = runBlocking {
        val root = tempDir()
        val memory = MemoryService(InMemoryBackend(), incognito = { false })
        val files = FileStore(File(root, "docs").apply { mkdirs() }, File(root, "tmp").apply { mkdirs() }) { false }
        val tools = ToolRunner(memory, files)
        // No token: read tool says one plain line and fails.
        GitHubSession.store = FakeTokenStore(null)
        val noTok = tools.run(call("github_list_repos", "{}"))
        assertFalse(noTok.ok)
        assertTrue(noTok.text.contains("Tools > Connectors"))
        // With a token but no approval card, writes do nothing.
        GitHubSession.store = FakeTokenStore("gho_t")
        val store = FakeApprovalStore()
        ApprovalBridge.gate = ApprovalGate(store, { false }, { 1L }) { _, _ -> false }
        val denied = tools.run(call("github_create_issue", """{"owner":"o","repo":"r","title":"T","body":"B"}"""))
        assertFalse(denied.ok)
        assertTrue(denied.text.startsWith("Denied"))
        val payload = store.rows.single().payload
        assertEquals("Create issue in o/r: T", ApprovalPayload.action(payload))
        assertEquals("GitHub · o/r", ApprovalPayload.target(payload))
        // Missing fields fail before a card is made.
        val bad = tools.run(call("github_comment", """{"owner":"o","repo":"r","number":1}"""))
        assertFalse(bad.ok)
        assertEquals(1, store.rows.size)
    }
}
