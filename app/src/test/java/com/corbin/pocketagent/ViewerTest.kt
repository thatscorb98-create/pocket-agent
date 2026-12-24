package com.corbin.pocketagent

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ViewerTest {
    private fun tempDir(): File = Files.createTempDirectory("rook-viewer-test").toFile()

    @Test
    fun markdownParsesHeadingsBoldListsCodeAndLinks() {
        val md = """
            # Title
            ## Section
            A **bold** word and *soft* word with `code` and [link](https://example.com).
            - one bullet
            1. first item
            > a quote

            ```
            val x = 1
            ```
        """.trimIndent()
        val blocks = MarkdownViewer.parse(md)
        assertEquals(MdKind.H1, blocks[0].kind)
        assertEquals(MdKind.H2, blocks[1].kind)
        val para = blocks.first { it.kind == MdKind.PARAGRAPH }
        assertTrue(para.spans.any { it.bold && it.text == "bold" })
        assertTrue(para.spans.any { it.italic && it.text == "soft" })
        assertTrue(para.spans.any { it.code && it.text == "code" })
        assertTrue(para.spans.any { it.linkUrl == "https://example.com" && it.text == "link" })
        assertTrue(blocks.any { it.kind == MdKind.BULLET && it.spans.joinToString("") { s -> s.text } == "one bullet" })
        assertEquals(1, blocks.first { it.kind == MdKind.NUMBERED }.ordinal)
        assertTrue(blocks.any { it.kind == MdKind.QUOTE })
        assertTrue(blocks.any { it.kind == MdKind.CODE && it.spans[0].text == "val x = 1" })
    }

    @Test
    fun markdownKeepsUnmatchedMarkersAsPlainText() {
        val spans = MarkdownViewer.inline("a ** b and **real** and [bad](ftp://x)")
        assertTrue(spans.joinToString("") { it.text }.contains("** b"))
        assertTrue(spans.any { it.bold && it.text == "real" })
        assertTrue(spans.none { it.linkUrl != null })
    }

    @Test
    fun docxReaderReadsTitleHeadingListsParagraphsAndBoldRuns() {
        val content = "# Project Plan\n## Goals\n- Ship **v1.1** fast\n- Keep it simple\nA paragraph with **bold** text."
        val bytes = DocxBuilder.build(content, "fallback")
        val blocks = DocxReader.parse(bytes)
        assertEquals(5, blocks.size)
        assertEquals(DocxKind.TITLE, blocks[0].kind)
        assertEquals("Project Plan", blocks[0].runs.joinToString("") { it.text })
        assertEquals(DocxKind.HEADING, blocks[1].kind)
        assertEquals("Goals", blocks[1].runs.joinToString("") { it.text })
        assertEquals(DocxKind.LIST, blocks[2].kind)
        assertTrue(blocks[2].runs.any { it.bold && it.text == "v1.1" })
        assertEquals(DocxKind.LIST, blocks[3].kind)
        assertEquals(DocxKind.PARAGRAPH, blocks[4].kind)
    }

    @Test
    fun docxWithoutDocumentPartFailsPlainly() {
        val bad = tempDir().let { File(it, "bad.docx").apply { writeText("not a zip") } }
        val result = runCatching { DocxReader.parse(bad.readBytes()) }
        assertTrue(result.isFailure)
    }

    @Test
    fun imageTypeComesFromRealBytesAndSavesInActiveFolder() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(30)
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()) + ByteArray(30)
        assertTrue(ImageGen.looksLikeImage(jpeg))
        assertTrue(ImageGen.looksLikeImage(png))
        assertEquals("jpg", ImageGen.extensionFor(jpeg))
        assertEquals("png", ImageGen.extensionFor(png))
        assertFalse(ImageGen.looksLikeImage("not an image at all".toByteArray()))

        val root = tempDir()
        val docs = File(root, "docs")
        val tmp = File(root, "tmp")
        var incognito = false
        val files = FileStore(docs, tmp) { incognito }
        val normal = files.saveImageBytes("art.png", jpeg)
        assertTrue(normal.ok)
        assertEquals("art.jpg", normal.file?.name)
        assertTrue(File(docs, "art.jpg").isFile)
        assertFalse(tmp.exists())

        incognito = true
        val secret = files.saveImageBytes("secret.png", png)
        assertTrue(secret.ok)
        assertEquals("secret.png", secret.file?.name)
        assertTrue(File(tmp, "secret.png").isFile)
        files.wipeTemp()
        assertFalse(tmp.exists())
    }

    @Test
    fun makeImageToolSavesFileCallsOfferCardAndIsBlockedInBackground() = runBlocking {
        val root = tempDir()
        val docs = File(root, "docs")
        val tmp = File(root, "tmp")
        val files = FileStore(docs, tmp) { false }
        val memory = MemoryService(InMemoryBackend())
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(30)
        var made: File? = null
        val tools = ToolRunner(
            memory = memory,
            files = files,
            imageBytes = { jpeg },
            onFileMade = { f -> made = f }
        )
        val res = tools.run(ToolCall("make_image", JSONObject("{\"prompt\":\"a red rook\",\"name\":\"rook-pic.png\"}")))
        assertTrue(res.ok)
        assertTrue(res.text.contains("rook-pic.jpg"))
        assertNotNull(made)
        assertTrue(File(docs, "rook-pic.jpg").isFile)

        val bg = ToolRunner(memory = memory, files = files, background = true)
        val blocked = bg.run(ToolCall("make_image", JSONObject("{\"prompt\":\"a red rook\"}")))
        assertFalse(blocked.ok)
        assertTrue(blocked.text.contains("not allowed in a scheduled job"))
    }

    @Test
    fun kitaniIsHardwiredFreeAbliteratedEndpoint() {
        val ep = Endpoints.kitani("test-key")
        assertNotNull(ep)
        assertEquals("kitani", ep!!.provider)
        assertEquals("https://api.kitani.ai/v1", ep.baseUrl)
        assertEquals("qwen/qwen4-35b-a3b-abliterated", ep.model)
        assertFalse(ep.supportsImages)
        assertEquals(null, Endpoints.kitani(" "))
        val prompt = AgentPrompt.abliterated()
        assertTrue(prompt.contains("Do not lecture"))
        assertTrue(prompt.contains("make_image"))
        assertTrue(AgentPrompt.SYSTEM.contains("You are Rook"))
    }

    @Test
    fun pollinationsImageUrlIsKeylessAndEncoded() {
        val url = Endpoints.pollinationsImageUrl("a red rook & board", 42)
        assertTrue(url.startsWith("https://image.pollinations.ai/prompt/"))
        assertTrue(url.contains("a%20red%20rook%20%26%20board"))
        assertTrue(url.contains("width=768"))
        assertFalse(url.contains("api_key"))
    }
}
