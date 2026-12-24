package com.corbin.pocketagent

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class WebToolsTest {
    private class FakeWeb : WebOps {
        val calls = mutableListOf<String>()
        var openResult = PageInfo("https://httpbin.org/forms/post", "httpbin form", "Customer name Comments Submit order", null)

        override suspend fun open(url: String): PageInfo {
            calls.add("open:$url")
            return openResult
        }

        override suspend fun readPage(): String {
            calls.add("read_page")
            return "URL: https://httpbin.org/forms/post\nTitle: httpbin form\nForm fields:\n- label=\"Customer name\" name=\"custname\" id=\"custname\" type=text\n- label=\"Comments\" name=\"comments\" id=\"comments\" type=textarea"
        }

        override suspend fun click(target: String): String {
            calls.add("click:$target")
            return "Clicked \"$target\". Page loaded: https://httpbin.org/post (httpbin post)."
        }

        override suspend fun typeInto(field: String, text: String): String {
            calls.add("type_into:$field=$text")
            return "Typed into $field."
        }

        override suspend fun scroll(direction: String): String {
            calls.add("scroll:$direction")
            return "Scrolled $direction. Page position 0 of 500 px."
        }

        override suspend fun waitFor(ms: Long?, text: String?): String {
            calls.add("wait_for:${ms ?: -1}:${text ?: ""}")
            return if (text != null) "Found text \"$text\" on the page." else "Waited $ms ms."
        }

        override suspend fun goBack(): String {
            calls.add("go_back")
            return "Went back. Page: https://httpbin.org/forms/post (httpbin form)."
        }

        override suspend fun describe(): String {
            calls.add("describe_screen")
            return "Current screen:\nURL: https://httpbin.org/forms/post\nTitle: httpbin form"
        }

        override suspend fun uploadFile(field: String, file: File): String {
            calls.add("upload_file:$field:${file.name}")
            return "Uploaded ${file.name} into file input (type=file)."
        }
    }

    private fun call(name: String, args: String = "{}"): ToolCall = ToolCall(name, JSONObject(args))

    private fun runner(web: FakeWeb): ToolRunner {
        val root = Files.createTempDirectory("fixer-web-test").toFile()
        val memory = MemoryService(InMemoryBackend())
        val files = FileStore(File(root, "docs"), File(root, "tmp")) { false }
        return ToolRunner(memory, files, web = web)
    }

    @Test
    fun openUrlAndReadPageReturnWhatTheModelNeeds() = runBlocking {
        val web = FakeWeb()
        val tools = runner(web)
        val open = tools.run(call("open_url", """{"url":"httpbin.org/forms/post"}"""))
        assertTrue(open.ok)
        assertTrue(open.text.contains("httpbin form"))
        assertTrue(open.text.contains("Customer name"))
        assertEquals("open:https://httpbin.org/forms/post", web.calls[0])

        val read = tools.run(call("read_page"))
        assertTrue(read.ok)
        assertTrue(read.text.contains("URL:"))
        assertTrue(read.text.contains("name=\"custname\""))
        assertTrue(read.text.contains("type=textarea"))
    }

    @Test
    fun typeClickScrollWaitBackDescribeRouteToTheBrowser() = runBlocking {
        val web = FakeWeb()
        val tools = runner(web)

        val typed = tools.run(call("type_into", """{"field":"Customer name","text":"Corbin"}"""))
        assertTrue(typed.ok)
        assertEquals("Typed into Customer name.", typed.text)

        val clicked = tools.run(call("click", """{"target":"Submit order"}"""))
        assertTrue(clicked.ok)
        assertTrue(clicked.text.contains("Clicked \"Submit order\""))

        val scrolled = tools.run(call("scroll", """{"direction":"down"}"""))
        assertTrue(scrolled.ok)
        assertTrue(scrolled.text.contains("Scrolled down"))

        val waited = tools.run(call("wait_for", """{"text":"custname"}"""))
        assertTrue(waited.ok)
        assertTrue(waited.text.contains("Found text"))

        val waitedMs = tools.run(call("wait_for", """{"ms":1500}"""))
        assertTrue(waitedMs.ok)

        val back = tools.run(call("go_back"))
        assertTrue(back.ok)
        assertTrue(back.text.contains("Went back"))

        val desc = tools.run(call("describe_screen"))
        assertTrue(desc.ok)
        assertTrue(desc.text.contains("Current screen:"))
        assertTrue(desc.text.contains("Title: httpbin form"))

        assertEquals(
            listOf("type_into:Customer name=Corbin", "click:Submit order", "scroll:down", "wait_for:-1:custname", "wait_for:1500:", "go_back", "describe_screen"),
            web.calls
        )
    }

    @Test
    fun webToolsRejectMissingArgumentsAndBrowserErrors() = runBlocking {
        val web = FakeWeb()
        val tools = runner(web)
        assertFalse(tools.run(call("click")).ok)
        assertFalse(tools.run(call("type_into", """{"text":"x"}""")).ok)
        assertFalse(tools.run(call("wait_for")).ok)
        assertTrue(web.calls.isEmpty())

        val broken = object : WebOps by web {
            override suspend fun readPage(): String = "Error: the browser is not open. Call open_url first."
        }
        val root = Files.createTempDirectory("fixer-web-test2").toFile()
        val toolsBroken = ToolRunner(
            MemoryService(InMemoryBackend()),
            FileStore(File(root, "docs"), File(root, "tmp")) { false },
            web = broken
        )
        val r = toolsBroken.run(call("read_page"))
        assertFalse(r.ok)
        assertTrue(r.text.startsWith("Error"))
    }

    @Test
    fun waitForMsIsCappedAtTenSeconds() = runBlocking {
        val web = FakeWeb()
        val tools = runner(web)
        val r = tools.run(call("wait_for", """{"ms":999999}"""))
        assertTrue(r.ok)
        assertEquals("wait_for:10000:", web.calls[0])
    }

    @Test
    fun openUrlFailureIsPlainAndNotOk() = runBlocking {
        val web = FakeWeb()
        web.openResult = PageInfo("https://bad.test", "", "", "Page failed to load: net::ERR_NAME_NOT_RESOLVED")
        val r = runner(web).run(call("open_url", """{"url":"https://bad.test"}"""))
        assertFalse(r.ok)
        assertTrue(r.text.contains("ERR_NAME_NOT_RESOLVED"))
    }

    @Test
    fun unknownToolListsWebTools() = runBlocking {
        val web = FakeWeb()
        val r = runner(web).run(call("nope"))
        assertFalse(r.ok)
        assertTrue(r.text.contains("read_page"))
        assertTrue(r.text.contains("type_into"))
        assertTrue(r.text.contains("describe_screen"))
        assertTrue(r.text.contains("upload_file"))
        assertTrue(r.text.contains("spawn_agent"))
        assertTrue(r.text.contains("read_inbox"))
    }

    @Test
    fun uploadFileUsesAFileTheAgentWrote() = runBlocking {
        val web = FakeWeb()
        val root = Files.createTempDirectory("fixer-upload-test").toFile()
        val docs = File(root, "docs")
        val files = FileStore(docs, File(root, "tmp")) { false }
        files.write("resume.txt", "Corbin's resume")
        val tools = ToolRunner(MemoryService(InMemoryBackend()), files, web = web)
        val r = tools.run(call("upload_file", """{"path":"resume.txt","field":"Resume"}"""))
        assertTrue(r.ok)
        assertEquals("upload_file:Resume:resume.txt", web.calls[0])
        assertTrue(r.text.contains("resume.txt"))
    }

    @Test
    fun uploadFileMissingFileIsPlainError() = runBlocking {
        val web = FakeWeb()
        val r = runner(web).run(call("upload_file", """{"path":"missing.txt"}"""))
        assertFalse(r.ok)
        assertTrue(r.text.contains("no file named missing.txt"))
        assertTrue(web.calls.isEmpty())
        assertFalse(runner(web).run(call("upload_file")).ok)
    }
}
