package com.corbin.pocketagent

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Piece26Test {
    private class ScriptedClient(private val onAsk: (Endpoint, List<ChatMessage>) -> String) : ModelClient() {
        val calls = mutableListOf<String>()
        override suspend fun chat(endpoint: Endpoint, system: String, messages: List<ChatMessage>): String {
            calls.add(endpoint.provider)
            return onAsk(endpoint, messages)
        }
    }

    private class StubWeb : WebOps {
        override suspend fun open(url: String) = PageInfo(url, "INSA Menu", "Flower menu: Blue Dream, Gelato, Runtz", null)
        override suspend fun readPage() = "URL: https://insa.com\nText: Blue Dream $42\nGelato $48\nRuntz $50"
        override suspend fun click(target: String) = "Clicked"
        override suspend fun typeInto(field: String, text: String) = "Typed"
        override suspend fun scroll(direction: String) = "Scrolled $direction"
        override suspend fun waitFor(ms: Long?, text: String?) = "Waited"
        override suspend fun goBack() = "Back"
        override suspend fun describe() = "Page"
        override suspend fun uploadFile(field: String, file: File) = "Uploaded"
    }

    private fun ep(provider: String, name: String) = Endpoint(provider, name, "http://localhost", "k", "m")
    private val gemini = ep("gemini", "Gemini")
    private val nvidia = ep("nvidia", "NVIDIA")
    private val kitani = ep("kitani", "Kitani")
    private val custom = ep("custom", "My model")
    private fun tool(name: String, args: String = "{}", thinking: String = "") =
        (if (thinking.isNotBlank()) "{\"thinking\":\"$thinking\"," else "{") +
            "\"tool\":\"$name\",\"args\":$args}"

    private fun runner(web: WebOps = StubWeb()): ToolRunner {
        val dir = java.nio.file.Files.createTempDirectory("p26").toFile()
        return ToolRunner(MemoryService(InMemoryBackend()), FileStore(dir, dir), web = web)
    }

    @Test
    fun orderIsChosenThenGeminiNvidiaKitani() {
        val ordered = FallbackRules.order(nvidia, listOf(kitani, nvidia, gemini))
        assertEquals(listOf("NVIDIA", "Gemini", "Kitani"), ordered.map { it.displayName })
        val chosenCustom = FallbackRules.order(custom, listOf(gemini, nvidia, kitani))
        assertEquals(listOf("My model", "Gemini", "NVIDIA", "Kitani"), chosenCustom.map { it.displayName })
        // Abliterated gets only its own single endpoint, never Normal-mode endpoints.
        val abOnly = FallbackRules.order(kitani, listOf(kitani))
        assertEquals(listOf("Kitani"), abOnly.map { it.displayName })
    }

    @Test
    fun failedProviderIsSkippedSoItCannotLoop() {
        val ordered = FallbackRules.order(custom, listOf(gemini, nvidia, kitani))
        val failed = setOf(FallbackRules.key(gemini), FallbackRules.key(custom))
        val left = FallbackRules.remaining(ordered, failed)
        assertEquals(listOf("NVIDIA", "Kitani"), left.map { it.displayName })
        assertTrue(FallbackRules.remaining(ordered, failed + FallbackRules.key(nvidia) + FallbackRules.key(kitani)).isEmpty())
    }

    @Test
    fun switchLineAndFinalLineArePlain() {
        val line = FallbackRules.switchLine("Gemini", "Gemini error 503: Service Unavailable", "NVIDIA")
        assertEquals("Gemini did not answer (busy right now). Switching to NVIDIA and trying again.", line)
        assertFalse(line.contains("{"))
        assertFalse(line.contains("503"))
        val final = FallbackRules.finalLine("Kitani", "Kitani error 429: rate limited")
        assertTrue(final.startsWith("I could not get an answer from any model."))
        assertTrue(final.contains("Kitani busy or rate limited"))
        assertFalse(final.contains("429"))
        assertFalse(final.contains("{"))
    }

    @Test
    fun retryOnceThenSwitchAndFinishTaskOn503() = runBlocking {
        var attemptsOnGemini = 0
        val client = ScriptedClient { endpoint, messages ->
            val last = messages.lastOrNull()?.content.orEmpty()
            when (endpoint.provider) {
                "gemini" -> {
                    attemptsOnGemini++
                    throw ModelException("Gemini error 503: Service Unavailable")
                }
                "nvidia" -> {
                    if (last.startsWith("TOOL RESULT")) "The INSA menu has Blue Dream, Gelato and Runtz."
                    else tool("open_url", "{\"url\":\"https://insa.com/menu\"}", "I need the shop menu")
                }
                else -> throw ModelException("should not be reached")
            }
        }
        val switches = mutableListOf<String>()
        val labels = mutableListOf<String>()
        val resultLines = mutableListOf<String>()
        val out = Agent(client).run(
            endpoints = listOf(gemini, nvidia, kitani),
            maxSteps = 4,
            history = listOf(ChatMessage("user", "Get me the INSA menu")),
            tools = runner(),
            system = "sys",
            onStepStart = { labels.add(it) },
            onStepEnd = { _, _, _ -> },
            onModelSwitch = { switches.add(it) },
            retryDelayMs = 0L
        )
        assertEquals(2, attemptsOnGemini) // one retry on the same model, then switch
        assertEquals(listOf("Gemini did not answer (busy right now). Switching to NVIDIA and trying again."), switches)
        assertTrue(out.contains("Blue Dream"))
        assertEquals(listOf("Opening page: insa.com menu"), labels)
        assertFalse(labels.any { it.contains("open_url") || it.contains("{") })
        assertTrue(client.calls.contains("nvidia"))
    }

    @Test
    fun everyModelFailsEndsWithOnePlainLineAndNoRawDump() = runBlocking {
        val client = ScriptedClient { _, _ -> throw ModelException("Gemini error 503: Service Unavailable") }
        val switches = mutableListOf<String>()
        val out = Agent(client).run(
            endpoints = listOf(gemini, nvidia, kitani),
            maxSteps = 3,
            history = listOf(ChatMessage("user", "hello")),
            tools = runner(),
            system = "sys",
            onStepStart = {},
            onStepEnd = { _, _, _ -> },
            onModelSwitch = { switches.add(it) },
            retryDelayMs = 0L
        )
        // Each provider tried twice (one retry), never more. No loop.
        assertEquals(listOf("gemini", "gemini", "nvidia", "nvidia", "kitani", "kitani"), client.calls)
        assertEquals(2, switches.size)
        assertTrue(out.startsWith("I could not get an answer from any model."))
        assertTrue(out.contains("busy right now"))
        assertFalse(out.contains("Model call failed"))
        assertFalse(out.contains("{"))
        assertFalse(out.contains("503"))
    }

    @Test
    fun readableLabelsNeverShowToolNameOrRawJson() {
        val call = ToolCall("open_url", JSONObject("{\"url\":\"https://www.insa.com/menu/willoughby_hills\"}"))
        assertEquals("Opening page: insa.com willoughby hills", StepRules.label(call))
        assertEquals("Searching the web for: INSA Willoughby Hills flower menu",
            StepRules.label(ToolCall("open_url", JSONObject("{\"url\":\"https://www.google.com/search?q=INSA+Willoughby+Hills+flower+menu\"}"))))
        assertEquals("Reading the page", StepRules.label(ToolCall("read_page", JSONObject())))
        assertEquals("Saving a note", StepRules.label(ToolCall("remember", JSONObject("{\"text\":\"x\"}"))))
        assertEquals("Asking the team", StepRules.label(ToolCall("spawn_agent", JSONObject("{\"name\":\"h1\",\"brief\":\"x\"}"))))
        val labels = listOf("open_url", "read_page", "click", "type_into", "spawn_agent", "remember")
            .map { StepRules.label(ToolCall(it, JSONObject("{\"url\":\"https://x.com/a\"}"))) }
        assertTrue(labels.none { it.contains("open_url") || it.contains("{\"") })
    }

    @Test
    fun resultLinesAreShortAndReadableEvenOnFailure() {
        assertEquals("Found 3 items", StepRules.resultLine("open_url", true, "TITLE: Menu\n- Blue Dream $42\n- Gelato $48\n- Runtz $50"))
        assertEquals("That page failed to load. Trying another.", StepRules.resultLine("open_url", false, "HTTP 404"))
        assertEquals("Saved", StepRules.resultLine("remember", true, "Saved note"))
        assertEquals("Done", StepRules.resultLine("click", true, "Clicked"))
    }

    @Test
    fun toolCallParsesThinkingInItsOwnWords() {
        val parsed = Agent.parseReply("{\"thinking\":\"I need the shop menu\",\"tool\":\"open_url\",\"args\":{\"url\":\"https://insa.com/menu\"}}")
        assertTrue(parsed is ParsedReply.Tool)
        val call = (parsed as ParsedReply.Tool).call
        assertEquals("I need the shop menu", call.thinking)
        assertEquals("open_url", call.name)
    }

    @Test
    fun updateCheckThrottle() {
        val now = 1_000_000_000L
        assertTrue(UpdateRules.shouldCheck(now, 0L, 0L, busy = false, updateBusy = false))
        assertFalse(UpdateRules.shouldCheck(now, now - 60_000L, 0L, busy = false, updateBusy = false))
        assertFalse(UpdateRules.shouldCheck(now, now - 60_000L, now - 20_000L, busy = false, updateBusy = false))
        assertTrue(UpdateRules.shouldCheck(now, now - 60_000L, now - 30_000L, busy = false, updateBusy = false))
        assertTrue(UpdateRules.shouldCheck(now, now - 10 * 60_000L, 0L, busy = false, updateBusy = false))
        assertFalse(UpdateRules.shouldCheck(now, 0L, 0L, busy = true, updateBusy = false))
        assertFalse(UpdateRules.shouldCheck(now, 0L, 0L, busy = false, updateBusy = true))
    }

    @Test
    fun skipHoldsForSameVersionOnly() {
        assertTrue(UpdateRules.isSkipped("1.25.0", "1.25.0"))
        assertFalse(UpdateRules.isSkipped("1.26.0", "1.25.0"))
        assertFalse(UpdateRules.isSkipped("1.25.0", "1.24.0"))
    }

    @Test
    fun whatsNewShowsOncePerVersionAndNeverInAbliterated() {
        assertFalse(UpdateRules.shouldShowWhatsNew("1.25.0", "1.25.0", false))
        assertTrue(UpdateRules.shouldShowWhatsNew("1.24.0", "1.25.0", false))
        assertFalse(UpdateRules.shouldShowWhatsNew("1.24.0", "1.25.0", true))
        // Fresh install or upgrade from a build that saved no seen version: show once, then not again.
        assertTrue(UpdateRules.shouldShowWhatsNew("", "1.25.0", false))
        assertTrue(UpdateRules.shouldShowWhatsNew("", "1.25.0", false))
        assertFalse(UpdateRules.shouldShowWhatsNew("1.25.0", "1.25.0", false))
    }

    @Test
    fun whatsNewNotesWorkOfflineAndFromChangelog() {
        val offline = ReleaseNotes.notes("1.25.0")
        assertTrue(offline.size >= 3)
        assertTrue(offline.any { it.contains("switch") })
        assertFalse(offline.any { it.contains("open_url") })
        val changelog = "## v1.25.0 - Phone\n- **New:** fallback works.\n- Steps are plain.\n## v1.24.0\n- Old."
        assertEquals(listOf("New: fallback works.", "Steps are plain."), UpdateRules.notesFromChangelog(changelog, "1.25.0"))
        assertEquals(listOf("New: fallback works.", "Steps are plain."), ReleaseNotes.notes("1.25.0", changelog))
    }
}
