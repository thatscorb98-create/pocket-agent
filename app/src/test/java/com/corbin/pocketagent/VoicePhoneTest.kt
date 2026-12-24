package com.corbin.pocketagent

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class VoicePhoneTest {
    private fun tempDir(): File = Files.createTempDirectory("fixer-voice-test").toFile()

    private fun call(name: String, args: String = "{}"): ToolCall = ToolCall(name, JSONObject(args))

    private class FakePhone(
        var enabled: Boolean = true,
        var tapResult: String = "Tapped \"Wi-Fi\". The screen changed. Now showing: App: com.android.settings."
    ) : PhoneOps {
        val calls = mutableListOf<String>()
        override fun isEnabled(): Boolean = enabled
        override suspend fun readScreen(): String {
            calls.add("read_screen")
            return "App: com.android.settings\nScreen text (2 elements):\n- \"Settings\" (TextView)\n- \"Network & internet\" (TextView)"
        }
        override suspend fun tapText(text: String): String {
            calls.add("tap_text:$text")
            return tapResult
        }
        override suspend fun tapXy(x: Int, y: Int): String {
            calls.add("tap_xy:$x,$y")
            return "Tapped ($x, $y). The screen changed."
        }
        override suspend fun swipe(direction: String): String {
            calls.add("swipe:$direction")
            return "Swiped $direction. The screen changed."
        }
        override suspend fun back(): String {
            calls.add("back")
            return "Went back. The screen changed."
        }
        override suspend fun home(): String {
            calls.add("home")
            return "Went home. The screen changed."
        }
        override suspend fun recents(): String {
            calls.add("recents")
            return "Opened recent apps. The screen changed."
        }
        override suspend fun openApp(name: String): String {
            calls.add("open_app:$name")
            return "Opened $name. The screen changed."
        }
    }

    private fun runner(memory: MemoryService = MemoryService(InMemoryBackend()), phone: PhoneOps): ToolRunner {
        val root = tempDir()
        val files = FileStore(File(root, "docs"), File(root, "tmp")) { false }
        return ToolRunner(memory, files, phone = phone)
    }

    // ---- Voice text rules ----

    @Test
    fun twoSentencesAreReadInFull() {
        assertEquals("Hello Corbin. The page is open.", SpeechText.shortForSpeech("Hello Corbin. The page is open."))
    }

    @Test
    fun longAnswerReadsOnlyFirstTwoSentences() {
        val answer = "First sentence. Second sentence. Third sentence. Fourth sentence."
        assertEquals("First sentence. Second sentence. The rest is in the chat.", SpeechText.shortForSpeech(answer))
    }

    @Test
    fun longAnswerWithoutPunctuationIsCutAndSaysRestInChat() {
        val answer = (1..80).joinToString(" ") { "word$it" }
        val spoken = SpeechText.shortForSpeech(answer)
        assertTrue(spoken.endsWith("The rest is in the chat."))
        assertTrue(spoken.length < answer.length)
    }

    @Test
    fun markdownIsStrippedBeforeSpeaking() {
        val spoken = SpeechText.shortForSpeech("**Done.** `notes.txt` is here. Third line [link](https://example.com).")
        assertEquals("Done. notes.txt is here. The rest is in the chat.", spoken)
    }

    @Test
    fun emptyAnswerSpeaksNothing() {
        assertEquals("", SpeechText.shortForSpeech("   "))
    }

    // ---- Phone safety rules ----

    @Test
    fun passwordFieldIsSensitiveEvenWithPlainLabel() {
        assertTrue(PhoneRules.isSensitive("Password", hasPasswordField = true))
    }

    @Test
    fun passwordAndCardTextsAreSensitive() {
        assertTrue(PhoneRules.isSensitive("Card number", false))
        assertTrue(PhoneRules.isSensitive("Enter your CVV", false))
        assertTrue(PhoneRules.isSensitive("Online banking sign in", false))
        assertTrue(PhoneRules.isSensitive("Payment", false))
        assertTrue(PhoneRules.isSensitive("Enter your password", false))
    }

    @Test
    fun settingsListIsNotSensitive() {
        val settings = "Settings\nNetwork & internet\nConnected devices\nApps\nNotifications\nBattery\nStorage\n" +
            "Sound & vibration\nDisplay\nWallpaper & style\nAccessibility\nSecurity & privacy\nPasswords & accounts\nSystem"
        assertFalse(PhoneRules.isSensitive(settings, false))
    }

    @Test
    fun sessionCapIsSixtySecondsAndStopHaltsIt() {
        val s = PhoneSession()
        s.start(1000L)
        assertTrue(s.active)
        assertFalse(s.expired(1000L + 59_999L))
        assertTrue(s.expired(1000L + 60_000L))
        assertEquals(0L, s.remaining(1000L + 75_000L))
        s.halt()
        assertTrue(s.isHalted())
        s.end()
        assertFalse(s.active)
        assertFalse(s.isHalted())
        assertFalse(s.expired(99_000_000L))
    }

    @Test
    fun sessionHaltReturnsStoppedMessage() {
        val s = PhoneSession()
        s.start(0L)
        s.halt()
        assertTrue(s.isHalted())
        assertFalse(s.expired(1L))
    }

    // ---- Phone tools ----

    @Test
    fun phoneToolsRouteToPhoneOps() = runBlocking {
        val phone = FakePhone()
        val tools = runner(phone = phone)
        assertTrue(tools.run(call("read_screen")).ok)
        assertTrue(tools.run(call("tap_text", """{"text":"Wi-Fi"}""")).ok)
        assertTrue(tools.run(call("tap_xy", """{"x":400,"y":800}""")).ok)
        assertTrue(tools.run(call("swipe", """{"direction":"up"}""")).ok)
        assertTrue(tools.run(call("back")).ok)
        assertTrue(tools.run(call("home")).ok)
        assertTrue(tools.run(call("recents")).ok)
        assertTrue(tools.run(call("open_app", """{"name":"Settings"}""")).ok)
        assertEquals(
            listOf("read_screen", "tap_text:Wi-Fi", "tap_xy:400,800", "swipe:up", "back", "home", "recents", "open_app:Settings"),
            phone.calls
        )
    }

    @Test
    fun phoneToolInputIsChecked() = runBlocking {
        val phone = FakePhone()
        val tools = runner(phone = phone)
        assertFalse(tools.run(call("tap_text", """{"text":"  "}""")).ok)
        assertFalse(tools.run(call("tap_xy", """{"x":"abc"}""")).ok)
        assertFalse(tools.run(call("swipe")).ok)
        assertFalse(tools.run(call("open_app")).ok)
        assertTrue(phone.calls.isEmpty())
    }

    @Test
    fun nothingChangedIsReportedAsNotDone() = runBlocking {
        val phone = FakePhone(tapResult = "Nothing changed. I tapped \"Wi-Fi\", but the screen is the same. Current screen: App: com.android.settings.")
        val tools = runner(phone = phone)
        val r = tools.run(call("tap_text", """{"text":"Wi-Fi"}"""))
        assertFalse(r.ok)
        assertTrue(r.text.startsWith("Nothing changed"))
    }

    @Test
    fun screenControlOffIsReportedAsNotDone() = runBlocking {
        val phone = FakePhone(tapResult = PhoneBridge.OFF_MESSAGE)
        val tools = runner(phone = phone)
        val r = tools.run(call("tap_text", """{"text":"Wi-Fi"}"""))
        assertFalse(r.ok)
        assertTrue(r.text.contains("Screen control is off"))
        assertTrue(r.text.contains("Accessibility"))
    }

    @Test
    fun sensitiveScreenIsReportedAsNotDone() = runBlocking {
        val phone = FakePhone(tapResult = PhoneBridge.SENSITIVE_MESSAGE)
        val tools = runner(phone = phone)
        val r = tools.run(call("tap_text", """{"text":"Pay"}"""))
        assertFalse(r.ok)
        assertTrue(r.text.contains("password or payment screen"))
    }

    @Test
    fun unknownToolListsPhoneTools() = runBlocking {
        val tools = runner(phone = FakePhone())
        val r = tools.run(call("nope"))
        assertFalse(r.ok)
        for (name in listOf("read_screen", "tap_text", "tap_xy", "swipe", "back", "home", "recents", "open_app")) {
            assertTrue("missing $name", r.text.contains(name))
        }
    }

    @Test
    fun incognitoPhoneToolsWriteNothingToMemory() = runBlocking {
        val backend = InMemoryBackend()
        val memory = MemoryService(backend, incognito = { true })
        val phone = FakePhone()
        val root = tempDir()
        val files = FileStore(File(root, "docs"), File(root, "tmp")) { true }
        val tools = ToolRunner(memory, files, phone = phone, agentName = "main", depth = 0)
        assertTrue(tools.run(call("read_screen")).ok)
        assertTrue(tools.run(call("tap_text", """{"text":"Wi-Fi"}""")).ok)
        assertTrue(backend.facts().isEmpty())
        assertTrue(backend.openTasks().isEmpty())
        assertTrue(backend.recentMessages(10).isEmpty())
        assertTrue(backend.notes().isEmpty())
    }
}
