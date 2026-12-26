package com.corbin.pocketagent

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DelegationTest {
    private val bots = listOf(
        Bot(1L, "Rook", "Primary bot.", "blue", false, 0L),
        Bot(2L, "Researcher", "Reads pages.", "green", false, 0L),
        Bot(3L, "Writer", "Writes text.", "amber", false, 0L),
        Bot(4L, "Checker", "Checks facts.", "violet", false, 0L),
        Bot(5L, "Old", "Archived.", "red", true, 0L)
    )

    @Test
    fun rulesResolveBotsAndRefuseSelfArchivedLoopDepthCapAndAbliterated() {
        val ok = DelegationRules.validate(bots, 1L, "Researcher", "Read the page", depth = 0, lineage = listOf(1L))
        assertTrue(ok.ok)
        assertEquals(2L, ok.target!!.id)
        assertTrue(DelegationRules.validate(bots, 1L, "2", "Read the page", lineage = listOf(1L)).ok)
        assertTrue(DelegationRules.validate(bots, 1L, "Old", "x", lineage = listOf(1L)).error.contains("no active bot"))
        assertTrue(DelegationRules.validate(bots, 1L, "Rook", "x", lineage = listOf(1L)).error.contains("itself"))
        assertTrue(DelegationRules.validate(bots, 2L, "Rook", "x", depth = 1, lineage = listOf(1L, 2L)).error.contains("loop refused"))
        assertTrue(DelegationRules.validate(bots, 1L, "Researcher", "x", depth = 2, lineage = listOf(1L)).error.contains("depth limit"))
        assertTrue(DelegationRules.validate(bots, 1L, "Researcher", "x", lineage = listOf(1L), activeCount = 3).error.contains("cap reached"))
        assertTrue(DelegationRules.validate(bots, 1L, "Researcher", "x", lineage = listOf(1L), isIncognito = true).error.contains("Abliterated"))
        assertTrue(DelegationRules.validate(bots, 1L, "Researcher", "x", lineage = listOf(1L), isNormal = false).error.contains("Abliterated"))
        assertTrue(DelegationRules.validate(bots, 1L, "Researcher", "  ", lineage = listOf(1L)).error.contains("plain task"))
        assertTrue(DelegationRules.validate(bots, 1L, "", "x", lineage = listOf(1L)).error.contains("bot name or id"))
    }

    @Test
    fun handoffReturnsResultAndRecordCarriesTaskTextFilesAndLine() = runBlocking {
        val records = mutableListOf<SyncRecord>()
        val changes = mutableListOf<SyncRecord>()
        var ran = 0
        val session = DelegationSession(
            scope = this,
            botsProvider = { bots },
            runPiece = { piece, _, _ ->
                ran++
                assertEquals("Researcher", piece.targetName)
                assertEquals(listOf("notes.txt"), piece.files)
                assertEquals("context text", piece.text)
                "Title is Example"
            },
            publish = { records.add(it) },
            onChange = { changes.add(it) }
        )
        val out = session.delegate(1L, "Rook", "Researcher", "Find the title", "context text", listOf("notes.txt"), true, 0, listOf(1L), "")
        assertTrue(out, out.contains("Joined 1 hand-off result:"))
        assertTrue(out, out.contains("Title is Example"))
        assertEquals(1, ran)
        assertEquals(0, session.activeCount())
        val start = DelegationRules.parseRecord(records.first())!!
        val done = DelegationRules.parseRecord(records.last())!!
        assertEquals("running", start.status)
        assertEquals("done", done.status)
        assertEquals("Find the title", done.task)
        assertEquals("Title is Example", done.result)
        assertEquals("Rook", done.callerName)
        assertEquals("Researcher", done.targetName)
        assertEquals(2L, done.targetBotId)
        assertEquals(1, done.depth)
        assertEquals(listOf(1L, 2L), done.lineage)
        assertEquals(listOf("notes.txt"), done.files)
        assertEquals("→ Researcher took: Find the title", DelegationRules.handoffLine(start))
        assertEquals("→ Researcher took: Find the title · done", DelegationRules.handoffLine(done))
        assertFalse(records.last().toString().contains("messages"))
        assertEquals(2, changes.size)
    }

    @Test
    fun splitIntoThreeJoinsFourthRefusedAndJoinFreesASlot() = runBlocking {
        val session = DelegationSession(
            scope = this,
            botsProvider = { bots },
            runPiece = { piece, _, _ ->
                delay(40)
                "done:${piece.task}"
            }
        )
        val a = session.delegate(1L, "Rook", "Researcher", "piece one", wait = false, depth = 0, lineage = listOf(1L))
        val b = session.delegate(1L, "Rook", "Researcher", "piece two", wait = false, depth = 0, lineage = listOf(1L))
        val c = session.delegate(1L, "Rook", "Writer", "piece three", wait = false, depth = 0, lineage = listOf(1L))
        assertEquals(3, session.activeCount())
        assertTrue(a.startsWith("Started hand-off to Researcher"))
        val fourth = session.delegate(1L, "Rook", "Checker", "piece four", wait = false, depth = 0, lineage = listOf(1L))
        assertTrue(fourth, fourth.startsWith("Error: hand-off cap reached (3 pieces at once)"))
        assertEquals(3, session.activeCount())

        fun idOf(text: String): String = Regex("piece ([^\\s)]+)").find(text)!!.groupValues[1]
        val joined = session.join(listOf(idOf(a), idOf(b), idOf(c)), 3000)
        assertTrue(joined, joined.contains("Joined 3 hand-off results:"))
        assertTrue(joined.contains("[1] Researcher — done — piece: piece one\ndone:piece one"))
        assertTrue(joined.contains("[2] Researcher — done — piece: piece two\ndone:piece two"))
        assertTrue(joined.contains("[3] Writer — done — piece: piece three\ndone:piece three"))
        assertEquals(0, session.activeCount())
        val again = session.delegate(1L, "Rook", "Checker", "piece four", wait = false, depth = 0, lineage = listOf(1L))
        assertTrue(again, again.startsWith("Started hand-off"))
        session.join(emptyList(), 3000)
        Unit
    }

    @Test
    fun depthTwoAndLoopBetweenTwoBotsAreRefused() = runBlocking {
        val session = DelegationSession(
            scope = this,
            botsProvider = { bots },
            runPiece = { _, _, _ -> "ok" }
        )
        val tooDeep = session.delegate(2L, "Researcher", "Writer", "too deep", depth = 2, lineage = listOf(1L, 2L, 3L))
        assertTrue(tooDeep, tooDeep.startsWith("Error: depth limit reached (max 2)"))
        val loop = session.delegate(2L, "Researcher", "Rook", "go back", depth = 1, lineage = listOf(1L, 2L))
        assertTrue(loop, loop.startsWith("Error: loop refused"))
        val self = session.delegate(2L, "Researcher", "Researcher", "me", depth = 1, lineage = listOf(1L, 2L))
        assertTrue(self, self.startsWith("Error: Researcher cannot hand a piece to itself"))
        val deep = session.delegate(2L, "Researcher", "Writer", "second level", depth = 1, lineage = listOf(1L, 2L))
        assertTrue(deep, deep.contains("Writer — done — piece: second level\nok"))
        assertEquals(0, session.activeCount())
    }

    @Test
    fun timeoutIsReportedPlainlyAndNothingHangs() = runBlocking {
        val records = mutableListOf<SyncRecord>()
        val session = DelegationSession(
            scope = this,
            botsProvider = { bots },
            timeoutMs = 60L,
            joinTimeoutMs = 3000L,
            runPiece = { _, _, _ ->
                delay(5000)
                "too late"
            },
            publish = { records.add(it) }
        )
        val started = System.currentTimeMillis()
        val out = session.delegate(1L, "Rook", "Researcher", "slow piece", depth = 0, lineage = listOf(1L))
        val elapsed = System.currentTimeMillis() - started
        assertTrue("should finish near the timeout, took ${elapsed}ms", elapsed < 1000)
        assertTrue(out, out.contains("Researcher — timeout — piece: slow piece"))
        assertTrue(out, out.contains("Timed out after"))
        assertEquals(0, session.activeCount())
        val last = DelegationRules.parseRecord(records.last())!!
        assertEquals("timeout", last.status)
        assertTrue(DelegationRules.handoffLine(last).contains("timed out"))
    }

    @Test
    fun abliteratedNeverHandsOutNeverAcceptsAndPublishesOrRunsNothing() = runBlocking {
        var ran = 0
        var published = 0
        val session = DelegationSession(
            scope = this,
            botsProvider = { bots },
            isNormal = { false },
            isIncognito = { true },
            runPiece = { _, _, _ -> ran++; "bad" },
            publish = { published++ }
        )
        val out = session.delegate(1L, "Rook", "Researcher", "nope", depth = 0, lineage = listOf(1L))
        assertTrue(out, out.startsWith("Error: delegation is off in Abliterated mode"))
        assertTrue(session.join(emptyList(), 100).startsWith("Error: delegation is off in Abliterated mode"))
        assertEquals(0, ran)
        assertEquals(0, published)

        val memory = MemoryService(InMemoryBackend(), incognito = { true })
        val dir = Files.createTempDirectory("dlg-abl").toFile()
        val files = FileStore(dir, dir) { true }
        var opsCalled = 0
        val fakeOps = object : DelegationOps {
            override suspend fun delegate(target: String, task: String, text: String, files: List<String>, wait: Boolean, parentId: String): String {
                opsCalled++; return "bad"
            }
            override suspend fun join(ids: List<String>, waitMs: Long): String {
                opsCalled++; return "bad"
            }
        }
        val runner = ToolRunner(memory = memory, files = files, delegation = fakeOps)
        val r1 = runner.run(ToolCall("delegate_to_bot", JSONObject().apply { put("bot", "Researcher"); put("task", "nope") }))
        val r2 = runner.run(ToolCall("join_delegations", JSONObject()))
        assertFalse(r1.ok)
        assertTrue(r1.text.contains("Abliterated"))
        assertFalse(r2.ok)
        assertTrue(r2.text.contains("Abliterated"))
        assertEquals(0, opsCalled)
        dir.deleteRecursively()
        Unit
    }

    @Test
    fun toolRunnerRoutesDelegateAndJoinAndValidatesArgs() = runBlocking {
        val dir = Files.createTempDirectory("dlg-tools").toFile()
        val memory = MemoryService(InMemoryBackend(), incognito = { false })
        val files = FileStore(dir, dir) { false }
        val calls = mutableListOf<String>()
        val fakeOps = object : DelegationOps {
            override suspend fun delegate(target: String, task: String, text: String, files: List<String>, wait: Boolean, parentId: String): String {
                calls.add("delegate:$target:$task:$text:${files.joinToString(",")}:$wait:$parentId")
                return if (wait) "Joined 1 hand-off result:\nok" else "Started hand-off to $target (piece p1)"
            }
            override suspend fun join(ids: List<String>, waitMs: Long): String {
                calls.add("join:${ids.joinToString(",")}:$waitMs")
                return "Joined 2 hand-off results:"
            }
        }
        val runner = ToolRunner(memory = memory, files = files, delegation = fakeOps)
        val noBot = runner.run(ToolCall("delegate_to_bot", JSONObject().apply { put("task", "x") }))
        assertFalse(noBot.ok)
        assertTrue(noBot.text.contains("which bot"))
        val noTask = runner.run(ToolCall("delegate_to_bot", JSONObject().apply { put("bot", "Writer") }))
        assertFalse(noTask.ok)
        assertTrue(noTask.text.contains("plain words"))
        val start = runner.run(ToolCall("delegate_to_bot", JSONObject().apply {
            put("bot", "Writer"); put("task", "write it"); put("text", "context")
            put("files", JSONArray().put("a.txt")); put("wait", false)
        }))
        assertTrue(start.ok)
        assertEquals("delegate:Writer:write it:context:a.txt:false:", calls.last())
        val single = runner.run(ToolCall("delegate_to_bot", JSONObject().apply { put("bot", "Researcher"); put("task", "single") }))
        assertTrue(single.ok)
        assertEquals("delegate:Researcher:single:::true:", calls.last())
        val joined = runner.run(ToolCall("join_delegations", JSONObject().apply {
            put("ids", JSONArray().put("p1").put("p2")); put("wait_ms", 1200)
        }))
        assertTrue(joined.ok)
        assertEquals("join:p1,p2:1200", calls.last())
        val bg = ToolRunner(memory = memory, files = files, delegation = fakeOps, background = true)
            .run(ToolCall("delegate_to_bot", JSONObject().apply { put("bot", "Writer"); put("task", "x") }))
        assertFalse(bg.ok)
        assertTrue(bg.text.contains("scheduled job"))
        dir.deleteRecursively()
        Unit
    }

    @Test
    fun storeRoundTripKeepsDelegationRecordsInTasksAsReservedRecords() {
        assertTrue(SyncRules.isDelegationRecord("dlg-p1"))
        assertTrue(SyncRules.isReservedTaskRecord("dlg-p1"))
        assertFalse(SyncRules.isControlRecord("dlg-p1"))
        assertTrue(SyncRules.isReservedTaskRecord("ctl-order-1"))
        assertEquals(8, SyncRules.KINDS.size)
        assertTrue(SyncRules.KINDS.contains("library"))

        val dir = Files.createTempDirectory("dlg-store").toFile()
        try {
            val piece = DelegationPiece(
                pieceId = "p-round-1", callerBotId = 1L, callerName = "Rook",
                targetBotId = 2L, targetName = "Researcher", task = "Read the page",
                text = "context", files = listOf("note.txt"), status = "done",
                result = "The title is Example", error = "", depth = 1, parentId = "",
                lineage = listOf(1L, 2L), createdAt = 1000L, updatedAt = 1050L, finishedAt = 1050L,
                timeoutMs = DelegationRules.PIECE_TIMEOUT_MS
            )
            val rec = DelegationRules.makeRecord(piece)
            assertEquals("dlg-p-round-1", rec.id)
            val canonical = SyncJson.canonicalRecords("tasks", listOf(rec))
            val back = SyncJson.parseRecords("tasks", canonical)
            assertEquals(1, back.size)
            val parsed = DelegationRules.parseRecord(back[0])
            assertNotNull(parsed)
            assertEquals("p-round-1", parsed!!.pieceId)
            assertEquals(2L, parsed.targetBotId)
            assertEquals("Researcher", parsed.targetName)
            assertEquals("done", parsed.status)
            assertEquals("The title is Example", parsed.result)
            assertEquals(listOf("note.txt"), parsed.files)
            assertEquals(listOf(1L, 2L), parsed.lineage)

            val store = SyncStore(dir)
            store.write("tasks", listOf(rec, SyncRecord("dphone-tasks-1", 1200L, false, JSONObject().apply {
                put("botId", 1L); put("text", "User task"); put("status", "open"); put("done", ""); put("updatedAt", 1200L)
            })))
            val onDisk = SyncStore(dir).read("tasks")
            assertEquals(2, onDisk.size)
            val dlg = onDisk.first { SyncRules.isDelegationRecord(it.id) }
            assertEquals("done", DelegationRules.parseRecord(dlg)!!.status)
            assertEquals("User task", onDisk.first { it.id == "dphone-tasks-1" }.data.getString("text"))

            // A non-delegation record never parses as a hand-off.
            assertEquals(null, DelegationRules.parseRecord(SyncRecord("dphone-tasks-1", 1L, false, JSONObject().put("type", "delegation"))))
            assertEquals(null, DelegationRules.parseRecord(SyncRecord("dlg-x", 1L, false, JSONObject().put("type", "other"))))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun promptDocumentsDelegationInNormalAndTurnsItOffInAbliterated() {
        val normal = AgentPrompt.SYSTEM
        assertTrue(normal.contains("delegate_to_bot"))
        assertTrue(normal.contains("join_delegations"))
        assertTrue(normal.contains("at most 3 handed-out pieces"))
        assertTrue(AgentPrompt.abliterated().contains("Delegation is off"))
        val delegated = BotPrompt.delegated(bots[1], "my facts", emptyList(), "Rook", 1, listOf(bots[0], bots[2]))
        assertTrue(delegated.contains("You are \"Researcher\""))
        assertTrue(delegated.contains("handed this piece by Rook"))
        assertTrue(delegated.contains("hand-off depth 1 of 2"))
        assertTrue(delegated.contains("Other active bots"))
        val single = BotPrompt.single(bots[1], "", emptyList())
        assertTrue(single.contains("Bot delegation (Normal mode)"))
    }
}
