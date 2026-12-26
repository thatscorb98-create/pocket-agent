package com.corbin.pocketagent

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Piece22Test {
    private class FakeClient(private val onAsk: (List<ChatMessage>) -> String) : ModelClient() {
        override suspend fun chat(endpoint: Endpoint, system: String, messages: List<ChatMessage>): String = onAsk(messages)
    }

    private class SimpleWeb : WebOps {
        override suspend fun open(url: String) = PageInfo(url, "Title", "", null)
        override suspend fun readPage() = "URL: https://example.com\nText: example"
        override suspend fun click(target: String) = "Clicked"
        override suspend fun typeInto(field: String, text: String) = "Typed"
        override suspend fun scroll(direction: String) = "Scrolled"
        override suspend fun waitFor(ms: Long?, text: String?) = "Waited"
        override suspend fun goBack() = "Back"
        override suspend fun describe() = "Page"
        override suspend fun uploadFile(field: String, file: File) = "Uploaded"
    }

    private fun endpoint() = Endpoint("custom", "Test", "http://localhost", "k", "m")
    private fun tool(name: String, args: String = "{}") = "{\"tool\":\"$name\",\"args\":$args}"

    @Test
    fun threeHelpersEndingAtDifferentTimesUseExactlyOneWaitStep() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("p22").toFile()
        val team = AgentTeam(
            scope = this,
            memory = MemoryService(InMemoryBackend()),
            isNormal = false,
            timeCapMs = 4000,
            runHelper = { name, _, _ ->
                when (name) {
                    "h1" -> delay(120)
                    "h2" -> delay(30)
                    "h3" -> delay(70)
                }
                "finding from $name at https://example.com/$name"
            }
        )
        val runner = ToolRunner(MemoryService(InMemoryBackend()), FileStore(dir, dir), web = SimpleWeb(), team = team)
        val seen = mutableListOf<String>()
        val clientLog = mutableListOf<ChatMessage>()
        val client = FakeClient { msgs ->
            clientLog.clear(); clientLog.addAll(msgs)
            when (msgs.count { it.role == "assistant" }) {
                0 -> tool("spawn_agent", "{\"name\":\"h1\",\"brief\":\"research one\"}")
                1 -> tool("spawn_agent", "{\"name\":\"h2\",\"brief\":\"research two\"}")
                2 -> tool("spawn_agent", "{\"name\":\"h3\",\"brief\":\"research three\"}")
                3 -> tool("read_inbox", "{\"wait_ms\":15000}")
                4 -> tool("read_inbox", "{\"wait_ms\":15000}")
                else -> "Final answer from all helpers"
            }
        }
        val out = Agent(client).run(
            listOf(endpoint()), 10, listOf(ChatMessage("user", "team research")), runner,
            onStepStart = { seen.add(it) }, onStepEnd = { _, _, _ -> }
        )
        assertEquals("Final answer from all helpers", out)
        assertEquals(1, seen.count { it == "Waiting for the team" })
        val allText = clientLog.joinToString("\n") { it.content }
        assertTrue(allText.contains("finding from h1"))
        assertTrue(allText.contains("finding from h2"))
        assertTrue(allText.contains("finding from h3"))
        assertTrue(allText.contains("The team is still working, one wait covers all of them."))
    }

}
