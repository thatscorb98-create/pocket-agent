package com.corbin.pocketagent

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ToolsTest {
    private fun tempDir(): File = Files.createTempDirectory("fixer-test").toFile()

    private fun call(name: String, args: String = "{}"): ToolCall = ToolCall(name, JSONObject(args))

    private fun runner(
        memory: MemoryService,
        files: FileStore,
        asker: suspend (String) -> String? = { "swordfish" },
        notifier: suspend (String, String) -> String = { _, _ -> "Notification posted on the Fixer channel." },
        sharer: suspend (File) -> String = { f -> "Share sheet opened for ${f.name}." },
        picker: suspend () -> Attachment? = { null }
    ) = ToolRunner(memory, files, asker = asker, notifier = notifier, sharer = sharer, picker = picker)

    @Test
    fun writeListAndShareInNormalMode() = runBlocking {
        val docs = File(tempDir(), "docs")
        val tmp = File(tempDir(), "tmp")
        val files = FileStore(docs, tmp) { false }
        val memory = MemoryService(InMemoryBackend())
        val tools = runner(memory, files)

        val w = tools.run(call("write_file", """{"name":"hello.txt","text":"Hello from Fixer"}"""))
        assertTrue(w.ok)
        assertTrue(w.text.contains("Wrote hello.txt"))
        val out = File(docs, "hello.txt")
        assertTrue(out.isFile)
        assertEquals("Hello from Fixer", out.readText())

        val list = tools.run(call("list_files"))
        assertTrue(list.text.contains("hello.txt"))

        val share = tools.run(call("share_file", """{"name":"hello.txt"}"""))
        assertTrue(share.ok)
        assertTrue(share.text.contains("Share sheet opened for hello.txt"))

        val missing = tools.run(call("share_file", """{"name":"nope.txt"}"""))
        assertFalse(missing.ok)
        assertTrue(missing.text.contains("no file named"))
    }

    @Test
    fun fileNamesKeepOnlySafeBaseName() = runBlocking {
        val root = tempDir()
        val docs = File(root, "docs")
        val files = FileStore(docs, File(root, "tmp")) { false }
        val tools = runner(MemoryService(InMemoryBackend()), files)
        val r = tools.run(call("write_file", """{"name":"../../escape.txt","text":"x"}"""))
        assertTrue(r.ok)
        assertTrue(File(docs, "escape.txt").isFile)
        assertFalse(File(root, "escape.txt").exists())

        val bad = tools.run(call("write_file", """{"name":"..","text":"x"}"""))
        assertFalse(bad.ok)
    }

    @Test
    fun incognitoFilesGoToTempAndAreWiped() = runBlocking {
        val root = tempDir()
        val docs = File(root, "docs")
        val tmp = File(root, "tmp")
        var incognito = true
        val files = FileStore(docs, tmp) { incognito }
        val tools = runner(MemoryService(InMemoryBackend(), incognito = { incognito }), files)

        val w = tools.run(call("write_file", """{"name":"secret.txt","text":"top secret"}"""))
        assertTrue(w.ok)
        assertTrue(w.text.contains("temporary incognito folder"))
        assertTrue(File(tmp, "secret.txt").isFile)
        assertFalse(File(docs, "secret.txt").exists())
        assertFalse(docs.exists())

        files.wipeTemp()
        assertFalse(File(tmp, "secret.txt").exists())
        assertFalse(tmp.exists())

        // Back in normal mode the normal documents folder is untouched and still empty.
        incognito = false
        assertTrue(tools.run(call("list_files")).text.contains("No files"))
    }

    @Test
    fun rememberAndRecallToolsUseMemory() = runBlocking {
        val backend = InMemoryBackend()
        val memory = MemoryService(backend)
        val files = FileStore(File(tempDir(), "docs"), File(tempDir(), "tmp")) { false }
        val tools = runner(memory, files)

        val r = tools.run(call("remember", """{"text":"Corbin's favorite color is blue"}"""))
        assertTrue(r.ok)
        assertEquals(1, backend.facts().size)

        val q = tools.run(call("recall", """{"query":"favorite color"}"""))
        assertTrue(q.ok)
        assertTrue(q.text.contains("blue"))
        assertFalse(tools.run(call("recall", """{"query":"nothing matches this"}""")).text.contains("blue"))
    }

    @Test
    fun incognitoRememberDoesNotWrite() = runBlocking {
        val backend = InMemoryBackend()
        val memory = MemoryService(backend, incognito = { true })
        val files = FileStore(File(tempDir(), "docs"), File(tempDir(), "tmp")) { true }
        val tools = runner(memory, files)
        val r = tools.run(call("remember", """{"text":"secret fact"}"""))
        assertFalse(r.ok)
        assertTrue(r.text.contains("Not saved"))
        assertTrue(backend.facts().isEmpty())
        val q = tools.run(call("recall", """{"query":"secret"}"""))
        assertTrue(q.text.contains("off in incognito"))
    }

    @Test
    fun askRoundTripReturnsCorbinsAnswer() = runBlocking {
        val memory = MemoryService(InMemoryBackend())
        val files = FileStore(File(tempDir(), "docs"), File(tempDir(), "tmp")) { false }
        val tools = runner(memory, files, asker = { question ->
            assertEquals("What is your password?", question)
            "swordfish"
        })
        val r = tools.run(call("ask", """{"text":"What is your password?"}"""))
        assertTrue(r.ok)
        assertEquals("Corbin answered: swordfish", r.text)
    }

    @Test
    fun askRegistryWaitsThenAnswerCompletesIt() = runBlocking {
        val reg = AskRegistry()
        val id = reg.create()
        val job = launch {
            delay(20)
            assertTrue(reg.answer(id, "yes, submit it"))
        }
        assertEquals("yes, submit it", reg.await(id))
        job.join()
        // A second answer for the same card is ignored.
        assertFalse(reg.answer(id, "too late"))
    }

    @Test
    fun askWithoutAnswerIsReportedAsNotAnswered() = runBlocking {
        val memory = MemoryService(InMemoryBackend())
        val files = FileStore(File(tempDir(), "docs"), File(tempDir(), "tmp")) { false }
        val tools = runner(memory, files, asker = { null })
        val r = tools.run(call("ask", """{"text":"Can I pay?"}"""))
        assertFalse(r.ok)
        assertTrue(r.text.contains("did not answer"))
    }

    @Test
    fun notifyRefusalIsPlainAndNotACrash() = runBlocking {
        val memory = MemoryService(InMemoryBackend())
        val files = FileStore(File(tempDir(), "docs"), File(tempDir(), "tmp")) { false }
        val refused = runner(memory, files, notifier = { _, _ ->
            "Notification permission was refused, so I could not post a notification."
        })
        val r = refused.run(call("notify", """{"title":"Fixer","text":"Done"}"""))
        assertFalse(r.ok)
        assertTrue(r.text.contains("permission was refused"))

        val ok = runner(memory, files)
        val okRes = ok.run(call("notify", """{"title":"Fixer","text":"Done"}"""))
        assertTrue(okRes.ok)
        assertTrue(okRes.text.contains("Notification posted"))
    }

    @Test
    fun attachFilesHandsPickedTextToTheModel() = runBlocking {
        val memory = MemoryService(InMemoryBackend())
        val files = FileStore(File(tempDir(), "docs"), File(tempDir(), "tmp")) { false }
        val tools = runner(memory, files, picker = {
            Attachment("recipe.txt", "text/plain", text = "two eggs and toast")
        })
        val r = tools.run(call("attach_files"))
        assertTrue(r.ok)
        assertTrue(r.text.contains("two eggs and toast"))
        assertEquals(1, r.attachments.size)
        assertEquals("recipe.txt", r.attachments[0].name)

        val cancelled = runner(memory, files, picker = { null })
        val c = cancelled.run(call("attach_files"))
        assertFalse(c.ok)
        assertTrue(c.text.contains("did not pick"))
    }

    @Test
    fun unknownToolListsTheAvailableTools() = runBlocking {
        val memory = MemoryService(InMemoryBackend())
        val files = FileStore(File(tempDir(), "docs"), File(tempDir(), "tmp")) { false }
        val r = runner(memory, files).run(call("nope"))
        assertFalse(r.ok)
        assertTrue(r.text.contains("remember"))
        assertTrue(r.text.contains("write_file"))
        assertTrue(r.text.contains("ask"))
    }

    @Test
    fun attachmentIsAPartOfTheChatMessage() {
        val msg = ChatMessage("user", "read this", listOf(Attachment("a.txt", "text/plain", text = "hi")))
        assertNotNull(msg.attachments.firstOrNull())
        assertNull(msg.attachments.first().base64)
    }
}
