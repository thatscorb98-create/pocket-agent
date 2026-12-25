package com.corbin.pocketagent

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Piece19Test {
    private class FakeClient(private val onAsk: (List<ChatMessage>) -> String) : ModelClient() {
        override suspend fun chat(endpoint: Endpoint, system: String, messages: List<ChatMessage>): String = onAsk(messages)
    }

    private class NullWeb : WebOps {
        override suspend fun open(url: String) = PageInfo(url, "Title", "", null)
        override suspend fun readPage() = "URL: https://example.com\nText: Example article text"
        override suspend fun click(target: String) = "Clicked"
        override suspend fun typeInto(field: String, text: String) = "Typed"
        override suspend fun scroll(direction: String) = "Scrolled $direction"
        override suspend fun waitFor(ms: Long?, text: String?) = "Waited"
        override suspend fun goBack() = "Back"
        override suspend fun describe() = "Page"
        override suspend fun uploadFile(field: String, file: File) = "Uploaded"
    }

    private fun endpoint() = Endpoint("custom", "Test", "http://localhost", "k", "m")
    private fun tool(name: String, args: String = "{}") = "{\"tool\":\"$name\",\"args\":$args}"

    @Test
    fun outOfStepsStillWritesFinalAnswer() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("p19").toFile()
        val runner = ToolRunner(MemoryService(InMemoryBackend()), FileStore(dir, dir), web = NullWeb())
        var sawBudget = false
        val client = FakeClient { msgs ->
            val last = msgs.lastOrNull()?.content.orEmpty()
            if (last.startsWith("STEP BUDGET")) {
                sawBudget = true
                "Final answer: post short videos and reply to comments. Sources: https://example.com"
            } else {
                val n = msgs.count { it.role == "assistant" }
                tool("open_url", "{\"url\":\"https://example.com/$n\"}")
            }
        }
        val out = Agent(client).run(listOf(endpoint()), 2, listOf(ChatMessage("user", "research instagram")), runner, onStepStart = {}, onStepEnd = { _, _, _ -> })
        assertTrue(sawBudget)
        assertTrue(out.contains("Final answer"))
        assertFalse(out.contains("I stopped after"))
    }

    @Test
    fun waitingOnHelpersIsFreeAndRepeatedReadIsSkipped() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("p19b").toFile()
        var reads = 0
        val team = object : TeamOps {
            override suspend fun spawn(from: String, depth: Int, name: String, brief: String) = "Started"
            override suspend fun send(from: String, to: String, text: String) = "Sent"
            override suspend fun readInbox(agent: String, waitMs: Long): String { reads++; return "From helper1: finding $reads" }
        }
        val runner = ToolRunner(MemoryService(InMemoryBackend()), FileStore(dir, dir), web = NullWeb(), team = team)
        val client = FakeClient { msgs ->
            val last = msgs.lastOrNull()?.content.orEmpty()
            when {
                last.startsWith("STEP BUDGET") -> "Final answer"
                msgs.count { it.role == "assistant" } < 5 -> tool("read_inbox", "{\"wait_ms\":15000}")
                else -> "Final answer from helpers"
            }
        }
        val out = Agent(client).run(listOf(endpoint()), 1, listOf(ChatMessage("user", "team job")), runner, onStepStart = {}, onStepEnd = { _, _, _ -> })
        assertEquals(1, reads)
        assertTrue(out.contains("Final answer from helpers"))
    }

    @Test
    fun helperTimeoutReturnsPartialResultNotBareFailure() = runBlocking {
        val team = AgentTeam(
            scope = this,
            memory = MemoryService(InMemoryBackend()),
            isNormal = true,
            timeCapMs = 150L,
            runHelper = { name, _, _ ->
                teamNote(team = null, name = name)
                delay(5000)
                "never"
            }
        )
        val r = team.spawn("main", 0, "slow", "read one page")
        assertTrue(r.startsWith("Started helper 'slow'"))
        delay(80)
        team.notePartial("slow", "Hootsuite says watch time and sends matter.")
        val inbox = team.readInbox("main", 2000)
        assertTrue(inbox.contains("ran out of time"))
        assertTrue(inbox.contains("Partial result:"))
        assertTrue(inbox.contains("Hootsuite says watch time"))
        assertFalse(inbox.contains("failed: ran out of time"))
    }

    private fun teamNote(team: AgentTeam?, name: String) {}

    @Test
    fun cookieDismissScriptTargetsConsentBanners() {
        val js = WebJs.DISMISS_COOKIE_JS
        val low = js.lowercase()
        assertTrue(low.contains("cookie preferences"))
        assertTrue(low.contains("accept all"))
        assertTrue(low.contains("reject"))
        assertTrue(js.contains("pick.click()"))
        assertTrue(low.contains("cookie"))
    }
}
