package com.corbin.pocketagent

import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.yaml.snakeyaml.Yaml

class FeaturesV170Test {
    private fun tempDir(): File = Files.createTempDirectory("rook-v170").toFile()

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
    private fun call(name: String, args: String = "{}") = ToolCall(name, JSONObject(args))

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

    @After
    fun clearBridge() {
        ApprovalBridge.gate = null
        ApprovalBridge.autoApprove = false
        GitHubSession.store = null
        CloudBridge.progress = null
        CloudStore.prefs = null
    }

    // ---------- Workflow YAML with a real YAML parser ----------

    @Suppress("UNCHECKED_CAST")
    @Test
    fun workflowYamlParsesAndHasRequiredShape() {
        val yaml = CloudFiles.workflowYaml
        assertTrue("no secret placeholders", !yaml.contains("secrets."))
        assertTrue("mentions 6 hour cap", yaml.contains("timeout-minutes: 360"))
        val root = Yaml().load<Any>(yaml) as Map<Any?, Any?>
        assertEquals("Rook cloud task", root["name"])
        assertTrue((root["run-name"] as String).contains("inputs.run_id"))
        // YAML 1.1 parsers read "on" as boolean true; accept both keys.
        val on = (root["on"] ?: root[true]) as Map<String, Any?>
        val dispatch = on["workflow_dispatch"] as Map<String, Any?>
        val inputs = dispatch["inputs"] as Map<String, Any?>
        val task = inputs["task"] as Map<String, Any?>
        val runId = inputs["run_id"] as Map<String, Any?>
        assertEquals(true, task["required"])
        assertEquals(true, runId["required"])
        val jobs = root["jobs"] as Map<String, Any?>
        val job = jobs["task"] as Map<String, Any?>
        assertEquals("ubuntu-latest", job["runs-on"])
        assertEquals(360, job["timeout-minutes"])
        val steps = job["steps"] as List<Map<String, Any?>>
        assertTrue(steps.any { (it["uses"] as? String) == "actions/checkout@v4" })
        val echo = steps.first { (it["name"] as? String) == "Echo the task" }
        assertTrue((echo["run"] as String).contains("run_id"))
        val runStep = steps.first { (it["name"] as? String) == "Run the task" }
        assertEquals("python3 rook_runner.py", (runStep["run"] as String).trim())
        val env = runStep["env"] as Map<String, Any?>
        assertTrue((env["ROOK_TASK"] as String).contains("inputs.task"))
        assertTrue((env["ROOK_RUN_ID"] as String).contains("inputs.run_id"))
        val upload = steps.first { (it["uses"] as? String) == "actions/upload-artifact@v4" }
        val with = upload["with"] as Map<String, Any?>
        assertTrue((with["name"] as String).contains("rook-result-"))
        assertTrue((with["name"] as String).contains("inputs.run_id"))
        assertEquals("rook_out/", with["path"])
        val commit = steps.first { (it["name"] as? String) == "Commit one-line status" }
        val commitRun = commit["run"] as String
        assertTrue(commitRun.contains("rook_status/last_status.txt"))
        assertTrue(commitRun.contains("run_id="))
        assertTrue(commitRun.contains("state="))
    }

    @Test
    fun runnerScriptHasAllFourAbilitiesAndNoSecrets() {
        val py = CloudFiles.runnerPy
        assertTrue(py.contains("shell:"))
        assertTrue(py.contains("fetch:"))
        assertTrue(py.contains("write:"))
        assertTrue(py.contains("python:"))
        assertTrue(py.contains("subprocess.run"))
        assertTrue(py.contains("urllib.request"))
        assertTrue(py.contains("rook_out"))
        assertTrue(py.contains("result.txt"))
        assertFalse(py.contains("secrets."))
        assertFalse(py.lowercase().contains("token"))
    }

    // ---------- Artifact zip and logs zip with a real zip reader ----------

    @Test
    fun artifactZipIsReadWithRealZip() {
        val zip = zipOf(mapOf(
            "rook_out/result.txt" to "run_id: r1\ntask: shell:echo hi\n\nhi\n",
            "rook_out/note.txt" to "extra file"
        ))
        val (text, names) = CloudArtifacts.readResult(zip)
        assertTrue(text.contains("hi"))
        assertTrue(text.contains("run_id: r1"))
        assertEquals(listOf("rook_out/result.txt", "rook_out/note.txt"), names)
        // Empty or broken bytes give a plain empty result, no crash.
        val (emptyText, emptyNames) = CloudArtifacts.readResult(ByteArray(0))
        assertEquals("", emptyText)
        assertTrue(emptyNames.isEmpty())
        val garbage = CloudArtifacts.readResult("not a zip".toByteArray())
        assertEquals("", garbage.first)
    }

    @Test
    fun logsZipTailIsPlainText() {
        val zip = zipOf(mapOf(
            "0_checkout.txt" to "line one\nline two\n",
            "1_run/3_Run the task.txt" to "starting task\nline a\nline b\nlast error line\n"
        ))
        val tail = CloudArtifacts.logTail(zip, 3)
        assertTrue(tail.contains("last error line"))
        assertTrue(tail.lines().size <= 3)
        assertTrue(CloudArtifacts.logTail(ByteArray(0)).startsWith("No log text"))
    }

    // ---------- Rules and lines ----------

    @Test
    fun cloudRulesAndLines() {
        assertEquals(listOf("repo", "workflow"), CloudRules.parseScopes("repo, workflow"))
        assertEquals(listOf("repo", "read:user"), CloudRules.parseScopes(" repo , read:user , "))
        assertTrue(CloudRules.hasCloudScopes(listOf("repo", "workflow", "read:user")))
        assertFalse(CloudRules.hasCloudScopes(listOf("repo")))
        assertFalse(CloudRules.hasCloudScopes(listOf("repo", "read:user")))
        assertFalse(CloudRules.hasCloudScopes(emptyList()))
        assertEquals("rook-result-abc", CloudRules.artifactName("abc"))
        assertEquals("rook-machine", CloudRules.REPO_NAME)
        assertEquals("task.yml", CloudRules.WORKFLOW_NAME)
        assertTrue(CloudRules.LIMIT_LINE.contains("2,000 minutes"))
        assertTrue(CloudRules.LIMIT_LINE.contains("6 hours"))
        assertTrue(CloudRules.ABLITERATED_LINE.contains("off in Abliterated mode"))
        assertTrue(CloudRules.SCOPE_LINE.contains("repo and workflow"))
        assertTrue(CloudRules.SCOPE_LINE.contains("Reconnect"))
        val id = CloudRules.newRunId(1_700_000_000_000L)
        assertTrue(id.startsWith("r"))
        assertTrue(id.all { it.isLetterOrDigit() || it == '-' || it == '_' })
        assertTrue(CloudRules.newRunId(1000) != CloudRules.newRunId(1001))
    }

    // ---------- CloudApi parsing and setup against a local HTTP stub ----------

    private class StubCloud {
        private val server = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
        val calls = mutableListOf<String>()
        var scopes = "repo, workflow"
        var login = "thatscorb98-create"
        var repoExists = false
        val repoFiles = mutableMapOf<String, String>()
        val dispatches = mutableListOf<JSONObject>()
        var runs = mutableListOf<JSONObject>()
        var artifactsJson = "{}"
        var artifactZip: ByteArray = ByteArray(0)
        var logsZip: ByteArray = ByteArray(0)
        val port: Int get() = server.localPort
        val base: String get() = "http://127.0.0.1:$port"

        init {
            Thread {
                while (!server.isClosed) {
                    try {
                        val sock = server.accept()
                        Thread { try { handle(sock) } catch (e: Exception) { } finally { try { sock.close() } catch (e: Exception) { } } }.start()
                    } catch (e: Exception) {
                        if (server.isClosed) break
                    }
                }
            }.apply { isDaemon = true; start() }
        }

        private fun readLine(inp: java.io.InputStream): String {
            val sb = StringBuilder()
            while (true) {
                val c = inp.read()
                if (c < 0 || c == '\n'.code) break
                if (c != '\r'.code) sb.append(c.toChar())
            }
            return sb.toString()
        }

        private fun handle(sock: java.net.Socket) {
            val inp = sock.getInputStream()
            val out = sock.getOutputStream()
            val reqLine = readLine(inp)
            if (reqLine.isBlank()) return
            val parts = reqLine.split(" ")
            val method = parts[0]
            val path = parts[1].substringBefore("?")
            val headers = HashMap<String, String>()
            while (true) {
                val l = readLine(inp)
                if (l.isEmpty()) break
                val i = l.indexOf(':')
                if (i > 0) headers[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim()
            }
            val len = headers["content-length"]?.toIntOrNull() ?: 0
            val bodyBytes = ByteArray(len)
            var got = 0
            while (got < len) {
                val n = inp.read(bodyBytes, got, len - got)
                if (n <= 0) break
                got += n
            }
            val body = String(bodyBytes, Charsets.UTF_8)
            calls.add("$method $path")
            var code = 200
            var outBytes = "{}".toByteArray()
            var contentType = "application/json"
            val extra = HashMap<String, String>()
            when {
                path == "/user" -> {
                    if (headers["authorization"] == "Bearer bad-token") {
                        code = 401
                        outBytes = """{"message":"Bad credentials"}""".toByteArray()
                    } else {
                        extra["x-oauth-scopes"] = scopes
                        outBytes = JSONObject().put("login", login).toString().toByteArray()
                    }
                }
                path == "/repos/$login/rook-machine" && method == "GET" -> {
                    if (repoExists) outBytes = JSONObject().put("full_name", "$login/rook-machine").put("private", true).toString().toByteArray()
                    else { code = 404; outBytes = """{"message":"Not Found"}""".toByteArray() }
                }
                path == "/user/repos" && method == "POST" -> {
                    repoExists = true
                    code = 201
                    outBytes = JSONObject().put("full_name", "$login/rook-machine").put("private", true).toString().toByteArray()
                }
                path.contains("/contents/") -> {
                    val file = path.substringAfter("/contents/")
                    if (method == "GET") {
                        val content = repoFiles[file]
                        if (content == null) { code = 404; outBytes = """{"message":"Not Found"}""".toByteArray() }
                        else outBytes = JSONObject().put("sha", "sha1").put("content", Base64.getEncoder().encodeToString(content.toByteArray())).toString().toByteArray()
                    } else if (method == "PUT") {
                        val o = JSONObject(body)
                        val decoded = String(Base64.getDecoder().decode(o.getString("content")))
                        repoFiles[file] = decoded
                        code = if (o.has("sha")) 200 else 201
                        outBytes = """{"content":{"sha":"sha1"}}""".toByteArray()
                    }
                }
                path.endsWith("/dispatches") && method == "POST" -> {
                    dispatches.add(JSONObject(body))
                    code = 204
                    outBytes = ByteArray(0)
                }
                path.endsWith("/runs") && method == "GET" -> {
                    outBytes = JSONObject().put("workflow_runs", org.json.JSONArray(runs)).toString().toByteArray()
                }
                path.endsWith("/artifacts") && method == "GET" -> outBytes = artifactsJson.toByteArray()
                path.contains("/actions/artifacts/") && path.endsWith("/zip") -> {
                    contentType = "application/zip"
                    outBytes = artifactZip
                }
                path.endsWith("/logs") -> {
                    contentType = "application/zip"
                    outBytes = logsZip
                }
                else -> { code = 404; outBytes = """{"message":"Not Found"}""".toByteArray() }
            }
            val head = StringBuilder("HTTP/1.1 $code OK\r\nContent-Type: $contentType\r\nContent-Length: ${outBytes.size}\r\nConnection: close\r\n")
            for ((k, v) in extra) head.append(k).append(": ").append(v).append("\r\n")
            head.append("\r\n")
            out.write(head.toString().toByteArray())
            if (outBytes.isNotEmpty()) out.write(outBytes)
            out.flush()
        }

        fun stop() { try { server.close() } catch (e: Exception) { } }
    }

    @Test
    fun cloudApiAgainstLocalStub() {
        val stub = StubCloud()
        try {
            val api = CloudApi("good-token", base = stub.base, binary = CloudBinaryDefault)
            val sc = api.userScopes()
            assertTrue(sc is ScopesResult.Ok)
            assertEquals("thatscorb98-create", (sc as ScopesResult.Ok).user.login)
            assertEquals(listOf("repo", "workflow"), sc.user.scopes)

            // Repo missing: ensureRepo creates a private rook-machine repo once.
            val created = api.ensureRepo("thatscorb98-create")
            assertTrue(created.ok)
            assertEquals("created", created.message)
            val again = api.ensureRepo("thatscorb98-create")
            assertTrue(again.ok)
            assertEquals("exists", again.message)
            assertEquals(1, stub.calls.count { it == "POST /user/repos" })

            // Setup pushes workflow and runner; second setup updates them (needs sha).
            val setup = api.setup("thatscorb98-create")
            assertTrue(setup.message, setup.ok)
            assertEquals(CloudFiles.workflowYaml, stub.repoFiles[CloudRules.WORKFLOW_PATH])
            assertEquals(CloudFiles.runnerPy, stub.repoFiles[CloudRules.RUNNER_PATH])
            val setup2 = api.setup("thatscorb98-create")
            assertTrue(setup2.message, setup2.ok)
            assertTrue(setup2.message.contains("updated"))
            val ready = api.hasWorkflowFiles("thatscorb98-create")
            assertTrue(ready.ok)
            assertTrue(ready.message.startsWith(CloudRules.READY_PREFIX))
            assertTrue(ready.message.contains("thatscorb98-create/rook-machine"))

            // Dispatch sends ref main and both inputs.
            val runId = "rtest1"
            val d = api.dispatch("thatscorb98-create", "shell:echo hi", runId)
            assertTrue(d.message, d.ok)
            assertEquals("main", stub.dispatches.single().getString("ref"))
            val inputs = stub.dispatches.single().getJSONObject("inputs")
            assertEquals("shell:echo hi", inputs.getString("task"))
            assertEquals(runId, inputs.getString("run_id"))

            // Find run by display title containing the run id.
            stub.runs = mutableListOf(
                JSONObject().put("id", 11L).put("status", "completed").put("conclusion", "success").put("display_title", "Rook cloud other").put("html_url", "u1"),
                JSONObject().put("id", 12L).put("status", "in_progress").put("conclusion", "").put("display_title", "Rook cloud $runId").put("html_url", "u2")
            )
            val found = api.findRun("thatscorb98-create", runId)
            assertNotNull(found)
            assertEquals(12L, found!!.id)
            assertEquals("in_progress", found.status)

            // Artifact list matches by run id.
            stub.artifactsJson = """{"total_count":1,"artifacts":[{"id":555,"name":"rook-result-$runId"}]}"""
            val art = api.artifacts("thatscorb98-create", 12L, runId)
            assertNotNull(art)
            assertEquals(555L, art!!.id)

            // Binary download goes through the real zip bytes and through CloudBinaryDefault.
            stub.artifactZip = zipOf(mapOf("rook_out/result.txt" to "ok result"))
            val zip = api.downloadArtifactZip("thatscorb98-create", 555L)
            assertEquals(200, zip.first)
            assertEquals("ok result", CloudArtifacts.readResult(zip.second).first)

            // Bad token error path is plain.
            val bad = CloudApi("bad-token", base = stub.base, binary = CloudBinaryDefault).userScopes()
            assertTrue(bad is ScopesResult.Err)
            assertEquals("GitHub error 401: Bad credentials", (bad as ScopesResult.Err).message)

            // Token with only repo: no workflow scope.
            stub.scopes = "repo, read:user"
            val old = api.userScopes() as ScopesResult.Ok
            assertFalse(CloudRules.hasCloudScopes(old.user.scopes))
        } finally {
            stub.stop()
        }
    }

    @Test
    fun cloudRunnerFullFlowAgainstLocalStub() = runBlocking {
        val stub = StubCloud()
        try {
            val runId = "rflow1"
            stub.artifactZip = zipOf(mapOf("rook_out/result.txt" to "run_id: $runId\ntask: shell:echo hi\n\nhi from the linux box\n"))
            stub.logsZip = zipOf(mapOf("1_run.txt" to "starting\nline one\nboom last line\n"))
            var polls = 0
            // The stub answers findRun from a mutable runs list; advance the run on each call.
            val api = CloudApi("good-token", base = stub.base, binary = CloudBinaryDefault)
            // Pre-create repo so dispatch works against the stub.
            api.ensureRepo("thatscorb98-create")
            stub.artifactsJson = """{"artifacts":[{"id":777,"name":"rook-result-$runId"}]}"""
            val realApi = CloudApi("good-token", base = stub.base, binary = CloudBinaryDefault)
            val files = FileStore(File(tempDir(), "docs").apply { mkdirs() }, File(tempDir(), "tmp").apply { mkdirs() }) { false }
            val progress = mutableListOf<String>()
            // Custom runner with poll lambda not available; use short polls and update stub.runs from the progress callback.
            stub.runs = mutableListOf(runJson(1L, "queued", "", runId))
            val runner = CloudRunner(
                api = realApi,
                save = { name, text -> files.makeFile(name, "txt", text) },
                progress = { label ->
                    progress.add(label)
                    when {
                        label.contains("running") -> stub.runs = mutableListOf(runJson(1L, "completed", "success", runId))
                        label.contains("queued") && progress.count { it.contains("queued") } >= 2 -> stub.runs = mutableListOf(runJson(1L, "in_progress", "", runId))
                    }
                },
                sleep = { polls++ },
                pollMs = 1L,
                maxPolls = 10
            )
            // First poll returns queued (no "running" progress yet), second returns in_progress -> progress "running".
            val out = runner.run("thatscorb98-create", "shell:echo hi", runId)
            assertTrue(out is CloudOutcome.Done)
            val done = out as CloudOutcome.Done
            assertTrue(done.text.contains("hi from the linux box"))
            assertTrue(done.savedFile!!.isFile)
            assertTrue(done.savedFile!!.name.startsWith("cloud-$runId"))
            assertTrue(progress.any { it.contains("queued") })
            assertTrue(progress.any { it.contains("running") })
            assertTrue(progress.any { it.contains("done") })
            assertTrue(stub.calls.contains("POST /repos/thatscorb98-create/rook-machine/actions/workflows/task.yml/dispatches"))

            // Failure path: completed with failure, logs zip tail is returned in plain words.
            val failId = "rfail1"
            stub.runs = mutableListOf(runJson(2L, "completed", "failure", failId))
            val failProgress = mutableListOf<String>()
            val failRunner = CloudRunner(
                api = realApi,
                save = { name, text -> files.makeFile(name, "txt", text) },
                progress = { failProgress.add(it) },
                sleep = { },
                pollMs = 1L,
                maxPolls = 5
            )
            val failed = failRunner.run("thatscorb98-create", "shell:false", failId)
            assertTrue(failed is CloudOutcome.Failed)
            val f = failed as CloudOutcome.Failed
            assertTrue(f.logTail.contains("boom last line"))
            assertTrue(f.message.contains("failure"))
            assertTrue(failProgress.any { it.contains("failed") })

            // Dispatch error path: stub returns 404 for a broken base path; plain error, no crash.
            val badApi = CloudApi("good-token", base = stub.base + "/missing", binary = CloudBinaryDefault)
            val badOut = CloudRunner(
                api = badApi,
                save = { name, text -> files.makeFile(name, "txt", text) },
                progress = { },
                sleep = { },
                pollMs = 1L,
                maxPolls = 2
            ).run("thatscorb98-create", "x", "rbad")
            assertTrue(badOut is CloudOutcome.Failed)
            val badMsg = (badOut as CloudOutcome.Failed).message
            assertTrue(badMsg.startsWith("GitHub error") || badMsg.startsWith("The cloud task did not finish"))
            // Dispatch HTTP error is a plain GitHub error and stops before any polling.
            val errApi = CloudApi("t", base = "http://stub.invalid", http = GitHubHttp { _, _, _ -> HttpX.Res(403, """{"message":"Resource not accessible by integration"}""") })
            val errOut = CloudRunner(
                api = errApi,
                save = { name, text -> files.makeFile(name, "txt", text) },
                progress = { },
                sleep = { },
                pollMs = 1L,
                maxPolls = 2
            ).run("thatscorb98-create", "x", "rerr")
            assertTrue(errOut is CloudOutcome.Failed)
            assertTrue((errOut as CloudOutcome.Failed).message.startsWith("GitHub error 403"))

            // Scope check through RealCloudOps: old token without workflow is refused before dispatch.
            stub.scopes = "repo, read:user"
            val oldStore = object : GitHubTokenStore {
                override fun saveToken(token: String) {}
                override fun token() = "good-token"
                override fun saveLogin(login: String) {}
                override fun login() = "thatscorb98-create"
                override fun clear() {}
            }
            GitHubSession.store = oldStore
            GitHubSession.apiBase = stub.base
            val oldBefore = stub.dispatches.size
            val opsOut = RealCloudOps(files, { false }, { }).run("shell:echo nope") { }
            assertTrue(opsOut is CloudOutcome.Failed)
            assertEquals(CloudRules.SCOPE_LINE, (opsOut as CloudOutcome.Failed).message)
            assertEquals(oldBefore, stub.dispatches.size)
        } finally {
            stub.stop()
            GitHubSession.apiBase = "https://api.github.com"
        }
    }

    private fun runJson(id: Long, status: String, conclusion: String, runId: String) = JSONObject()
        .put("id", id).put("status", status).put("conclusion", conclusion)
        .put("display_title", "Rook cloud $runId").put("html_url", "https://github.com/example/actions/runs/$id")

    // ---------- ToolRunner: approval card before dispatch, Abliterated off ----------

    private class FakeCloudOps(val outcome: CloudOutcome = CloudOutcome.Done("task output text", File("/tmp/cloud-r1.txt"), "Made cloud-r1.txt (16 bytes, TXT).")) : CloudOps {
        val tasks = mutableListOf<String>()
        override suspend fun run(task: String, progress: suspend (String) -> Unit): CloudOutcome {
            tasks.add(task)
            progress("Cloud: queued — sent to GitHub Actions")
            progress("Cloud: running on the Linux box")
            progress("Cloud: done — downloading the result")
            return outcome
        }
    }

    @Test
    fun cloudToolNeedsApprovalAndIsOffInAbliterated() = runBlocking {
        val root = tempDir()
        val docs = File(root, "docs").apply { mkdirs() }
        val tmp = File(root, "tmp").apply { mkdirs() }
        val normalMemory = MemoryService(InMemoryBackend(), incognito = { false })
        val files = FileStore(docs, tmp) { false }
        val fake = FakeCloudOps()
        val tools = ToolRunner(normalMemory, files, cloudOps = fake)
        val store = FakeApprovalStore()
        val progressLabels = mutableListOf<String>()
        CloudBridge.progress = { progressLabels.add(it) }

        // Deny: nothing is dispatched.
        ApprovalBridge.gate = ApprovalGate(store, { false }, { 1L }) { _, _ -> false }
        val denied = tools.run(call("cloud_run", """{"task":"shell:echo hi"}"""))
        assertFalse(denied.ok)
        assertTrue(denied.text.startsWith("Denied"))
        assertTrue(fake.tasks.isEmpty())
        val payload = store.rows.single().payload
        assertEquals("Run a task on the cloud computer", ApprovalPayload.action(payload))
        assertTrue(ApprovalPayload.target(payload).contains("GitHub Actions"))
        assertEquals("shell:echo hi", ApprovalPayload.detail(payload))

        // Approve: dispatched, progress lines shown, result text returned.
        ApprovalBridge.gate = ApprovalGate(store, { false }, { 2L }) { _, _ -> true }
        val ok = tools.run(call("cloud_run", """{"task":"shell:echo hi"}"""))
        assertTrue(ok.text, ok.ok)
        assertEquals(listOf("shell:echo hi"), fake.tasks)
        assertTrue(ok.text.contains("task output text"))
        assertEquals(listOf("Cloud: queued — sent to GitHub Actions", "Cloud: running on the Linux box", "Cloud: done — downloading the result"), progressLabels)
        assertEquals("approved", store.rows.last().status)

        // Empty task is refused before any card.
        val cardsBefore = store.rows.size
        val empty = tools.run(call("cloud_run", """{"task":"  "}"""))
        assertFalse(empty.ok)
        assertEquals(cardsBefore, store.rows.size)

        // Failure shows last log lines in plain words.
        val failFake = FakeCloudOps(CloudOutcome.Failed("The cloud task finished with state: failure.", "line a\nboom last line"))
        val failTools = ToolRunner(normalMemory, files, cloudOps = failFake)
        ApprovalBridge.gate = ApprovalGate(store, { false }, { 3L }) { _, _ -> true }
        val failed = failTools.run(call("cloud_run", """{"task":"shell:false"}"""))
        assertFalse(failed.ok)
        assertTrue(failed.text.contains("Cloud task failed"))
        assertTrue(failed.text.contains("boom last line"))

        // Abliterated: off in one line, no approval card, no call.
        val incogMemory = MemoryService(InMemoryBackend(), incognito = { true })
        val incogTools = ToolRunner(incogMemory, files, cloudOps = fake)
        val rowsBefore = store.rows.size
        val off = incogTools.run(call("cloud_run", """{"task":"shell:echo hi"}"""))
        assertFalse(off.ok)
        assertEquals(CloudRules.ABLITERATED_LINE, off.text)
        assertEquals(rowsBefore, store.rows.size)
        assertEquals(1, fake.tasks.size)
    }

    // ---------- Real GitHub endpoint, bad token (no auth needed to get a plain 401) ----------

    @Test
    fun realGitHubBadTokenReturnsPlainError() {
        val api = CloudApi("ghp_this_is_not_a_real_token_000000", base = "https://api.github.com", binary = CloudBinaryDefault)
        val res = api.userScopes()
        assertTrue("expected a plain GitHub error, got $res", res is ScopesResult.Err)
        val msg = (res as ScopesResult.Err).message
        assertTrue("unexpected message: $msg", msg.startsWith("GitHub error 401") || msg.startsWith("GitHub error 403") || msg.startsWith("GitHub is unreachable"))
        if (msg.startsWith("GitHub error 401")) assertTrue(msg.contains("Bad credentials"))
        // Dispatch with a bad token is a plain error and nothing is created.
        val d = api.dispatch("thatscorb98-create", "shell:echo hi", "rbad")
        assertFalse(d.ok)
        assertTrue(d.message.startsWith("GitHub error") || d.message.startsWith("GitHub is unreachable"))
    }
}
