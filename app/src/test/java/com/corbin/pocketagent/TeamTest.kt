package com.corbin.pocketagent

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TeamTest {
    private class RecBackend : MemoryBackend {
        private val inner = InMemoryBackend()
        val updates = mutableListOf<Triple<Long, String, String>>()
        override fun addFact(text: String, source: String, at: Long) = inner.addFact(text, source, at)
        override fun facts() = inner.facts()
        override fun deleteFact(id: Long) = inner.deleteFact(id)
        override fun addTask(text: String, at: Long) = inner.addTask(text, at)
        override fun openTasks() = inner.openTasks()
        override fun updateTask(id: Long, status: String, done: String, at: Long) {
            updates.add(Triple(id, status, done))
            inner.updateTask(id, status, done, at)
        }
        override fun addMessage(role: String, content: String, at: Long) = inner.addMessage(role, content, at)
        override fun recentMessages(limit: Int) = inner.recentMessages(limit)
        override fun addNote(text: String, at: Long) = inner.addNote(text, at)
        override fun notes() = inner.notes()
    }

    private fun call(name: String, args: String = "{}") = ToolCall(name, JSONObject(args))

    @Test
    fun helperFinishesAndResultArrivesInMainInbox() = runBlocking {
        val backend = RecBackend()
        val memory = MemoryService(backend)
        val started = mutableListOf<String>()
        val done = mutableListOf<String>()
        var team: AgentTeam? = null
        team = AgentTeam(
            scope = this,
            memory = memory,
            isNormal = true,
            runHelper = { name, brief, depth ->
                assertEquals("researcher", name)
                assertEquals(1, depth)
                assertTrue(brief.contains("example.com"))
                "Example Domain is a real page. Link: https://example.com/"
            },
            onStart = { n, _ -> started.add(n) },
            onDone = { n, ok, line -> done.add("$n:$ok:$line") }
        )
        val r = team.spawn("main", 0, "researcher", "Open https://example.com and report the title.")
        assertTrue(r.startsWith("Started helper 'researcher'"))
        val inbox = team!!.readInbox("main", 3000)
        assertTrue(inbox.contains("From researcher: Helper 'researcher' finished: Example Domain"))
        assertEquals(listOf("researcher"), started)
        assertTrue(done.single().startsWith("researcher:true:Example Domain"))
        assertTrue(backend.openTasks().isEmpty())
        assertTrue(backend.updates.any { it.second == TaskStatus.DONE })
    }

    @Test
    fun messagesPassBothWays() = runBlocking {
        var team: AgentTeam? = null
        team = AgentTeam(
            scope = this,
            memory = MemoryService(InMemoryBackend()),
            isNormal = false,
            runHelper = { name, _, _ ->
                val sent = team!!.send(name, "main", "halfway there")
                assertTrue(sent.startsWith("Message sent"))
                val inbox = team!!.readInbox(name, 2500)
                assertTrue(inbox.contains("From main: please add the date"))
                "done with the extra hint. Link: https://example.com/extra"
            }
        )
        val t = team!!
        t.spawn("main", 0, "helper1", "do the thing")
        assertTrue(t.send("main", "helper1", "please add the date").startsWith("Message sent"))
        val first = t.readInbox("main", 3000)
        val second = if (first.contains("finished")) "" else t.readInbox("main", 3000)
        val inbox = first + "\n" + second
        assertTrue(inbox.contains("From helper1: halfway there"))
        assertTrue(inbox.contains("Helper 'helper1' finished: done with the extra hint"))
    }

    @Test
    fun depthLimitBlocksThirdLevel() = runBlocking {
        val backend = RecBackend()
        val team = AgentTeam(
            scope = this,
            memory = MemoryService(backend),
            isNormal = true,
            runHelper = { _, _, _ -> "ok. Link: https://example.com/ok" }
        )
        val err = team.spawn("main", 2, "deep", "too deep")
        assertTrue(err.startsWith("Error: helper depth limit reached"))
        assertTrue(backend.openTasks().isEmpty())
        val ok = team.spawn("main", 1, "sub", "allowed")
        assertTrue(ok.startsWith("Started helper 'sub'"))
        assertTrue(team.readInbox("main", 2000).contains("Helper 'sub' finished: ok"))
    }

    @Test
    fun toolRunnerBlocksSpawnAtMaxDepth() = runBlocking {
        var spawnCalls = 0
        val fake = object : TeamOps {
            override suspend fun spawn(from: String, depth: Int, name: String, brief: String): String {
                spawnCalls++; return "Started"
            }
            override suspend fun send(from: String, to: String, text: String) = "Message sent to $to."
            override suspend fun readInbox(agent: String, waitMs: Long) = "Inbox is empty."
        }
        val root = Files.createTempDirectory("fixer-team-test").toFile()
        val files = FileStore(File(root, "docs"), File(root, "tmp")) { false }
        val memory = MemoryService(InMemoryBackend())
        val deep = ToolRunner(memory, files, team = fake, agentName = "deep", depth = 2)
        val r = deep.run(call("spawn_agent", """{"name":"x","brief":"y"}"""))
        assertFalse(r.ok)
        assertTrue(r.text.contains("helper depth limit reached"))
        assertEquals(0, spawnCalls)

        val main = ToolRunner(memory, files, team = fake, agentName = "main", depth = 0)
        assertTrue(main.run(call("spawn_agent", """{"name":"x","brief":"y"}""")).ok)
        assertEquals(1, spawnCalls)
        assertTrue(main.run(call("send_message", """{"agent":"x","text":"hi"}""")).ok)
        assertFalse(main.run(call("send_message", """{"agent":"x"}""")).ok)
        assertTrue(main.run(call("read_inbox", """{"wait_ms":1}""")).ok)
    }

    @Test
    fun slowHelperIsMarkedFailedWithPlainReasonAndMainCanCarryOn() = runBlocking {
        val backend = RecBackend()
        val team = AgentTeam(
            scope = this,
            memory = MemoryService(backend),
            isNormal = true,
            timeCapMs = 250,
            runHelper = { _, _, _ ->
                delay(5000)
                "never"
            }
        )
        team.spawn("main", 0, "slow", "do a slow thing")
        val inbox = team.readInbox("main", 4000)
        assertTrue(inbox.contains("Helper 'slow' failed: ran out of time"))
        assertTrue(inbox.contains("Carry on without it"))
        assertTrue(backend.openTasks().isEmpty())
        assertTrue(backend.updates.any { it.second == TaskStatus.FAILED && it.third.contains("ran out of time") })
    }

    @Test
    fun crashingHelperIsMarkedFailedAndStepCapCountsAsFailure() = runBlocking {
        val backend = RecBackend()
        val team = AgentTeam(
            scope = this,
            memory = MemoryService(backend),
            isNormal = true,
            runHelper = { name, _, _ ->
                if (name == "boom") throw IllegalStateException("site down")
                "I stopped after 6 steps so I would not run forever. Last step: read_page"
            }
        )
        team.spawn("main", 0, "boom", "page one")
        team.spawn("main", 0, "capped", "page two")
        val inbox = team.readInbox("main", 4000)
        assertTrue(inbox.contains("Helper 'boom' failed: site down"))
        assertTrue(inbox.contains("Helper 'capped' reached its step cap"))
        assertTrue(inbox.contains("I stopped after 6 steps"))
        assertTrue(backend.openTasks().isEmpty())
        assertEquals(1, backend.updates.count { it.second == TaskStatus.FAILED })
    }

    @Test
    fun incognitoHelpersWriteNothingAndShutdownMarksRunningHelperFailed() = runBlocking {
        val backend = RecBackend()
        val mem = MemoryService(backend, incognito = { true })
        val team = AgentTeam(
            scope = this,
            memory = mem,
            isNormal = false,
            timeCapMs = 500,
            runHelper = { _, _, _ ->
                delay(10000)
                "never"
            }
        )
        team.spawn("main", 0, "ghost", "secret page")
        assertTrue(team.readInbox("main", 300).contains("Helper 'ghost' failed: ran out of time"))
        team.shutdown()
        assertEquals(0, backend.updates.size)
        assertTrue(backend.openTasks().isEmpty())
        val err = team.send("main", "nobody", "hi")
        assertTrue(err.startsWith("Error: no agent named"))
        assertTrue(team.spawn("main", 0, "Main", "x").startsWith("Error:"))
    }
}
