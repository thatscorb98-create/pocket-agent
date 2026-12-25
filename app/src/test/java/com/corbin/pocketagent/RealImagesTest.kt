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

class RealImagesTest {
    private fun tempDir(): File = Files.createTempDirectory("rook-real-images-test").toFile()

    private fun jpeg(): ByteArray =
        byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(30)

    private fun png(): ByteArray =
        byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()) + ByteArray(30)

    @Test
    fun editRequestFindsNamedPictureAndKeepsCorbinsWords() {
        val files = listOf("receipt.jpg", "notes.txt")
        assertEquals(ImageRequests.Kind.EDIT, ImageRequests.classify("make the receipt look old", hasImage = true))
        assertEquals(ImageRequests.Kind.EDIT, ImageRequests.classify("make the receipt look old", knownFiles = files))
        assertEquals("receipt.jpg", ImageRequests.sourceFileForEdit("make the receipt look old", files))
        assertEquals(ImageRequests.Kind.GENERATE, ImageRequests.classify("generate a receipt", knownFiles = files))
        assertEquals("make the receipt look old", ImageRequests.generatePrompt("  make the receipt look old  "))
        assertEquals(768 to 768, ImageRequests.sizeFor("make a receipt image"))
        assertEquals(768 to 432, ImageRequests.sizeFor("make a wide landscape receipt image"))
        assertEquals(432 to 768, ImageRequests.sizeFor("make a tall portrait receipt image"))
        assertEquals("edited-receipt", ImageRequests.fileNameFor("make the receipt look old", editing = true, sourceName = "receipt.jpg"))
    }

    @Test
    fun makeImageToolGeneratesWithCorbinsWordsAndReportsCleanly() = runBlocking {
        val root = tempDir()
        val docs = File(root, "docs")
        val tmp = File(root, "tmp")
        val files = FileStore(docs, tmp) { false }
        val memory = MemoryService(InMemoryBackend())
        var asked = ""
        var progress = 0
        val tools = ToolRunner(
            memory = memory,
            files = files,
            imageBytes = { prompt -> asked = prompt; progress++; jpeg() }
        )
        val r = tools.run(ToolCall("make_image", JSONObject("{\"prompt\":\"a receipt for a coffee shop\",\"name\":\"receipt\"}")))
        assertTrue(r.ok)
        assertEquals("a receipt for a coffee shop", asked)
        assertEquals(1, progress)
        assertTrue(r.text.contains("receipt.jpg"))
        assertTrue(File(docs, "receipt.jpg").isFile)
    }

    @Test
    fun makeImageToolEditsExistingPictureAndUsesTheSameToolInAbliteratedTemp() = runBlocking {
        val root = tempDir()
        val docs = File(root, "docs")
        val tmp = File(root, "tmp")
        docs.mkdirs()
        File(docs, "receipt.jpg").writeBytes(jpeg())
        var incognito = false
        val files = FileStore(docs, tmp) { incognito }
        val memory = MemoryService(InMemoryBackend(), incognito = { incognito })
        var seenInstruction = ""
        var seenMime = ""
        var seenWidth = 0
        var seenHeight = 0
        val tools = ToolRunner(
            memory = memory,
            files = files,
            imageBytes = { jpeg() },
            imageEditBytes = { instruction, _, mime, w, h ->
                seenInstruction = instruction
                seenMime = mime
                seenWidth = w
                seenHeight = h
                png()
            }
        )
        val r = tools.run(ToolCall("make_image", JSONObject("{\"prompt\":\"make the receipt look old, portrait\",\"source\":\"receipt.jpg\"}")))
        assertTrue(r.ok)
        assertEquals("make the receipt look old, portrait", seenInstruction)
        assertEquals("image/jpeg", seenMime)
        assertEquals(432, seenWidth)
        assertEquals(768, seenHeight)
        assertTrue(r.text.contains("edited-receipt.png"))
        assertTrue(File(docs, "edited-receipt.png").isFile)

        val docsBefore = docs.listFiles()?.map { it.name to it.length() }?.sortedBy { it.first }
        incognito = true
        val made = tools.run(ToolCall("make_image", JSONObject("{\"prompt\":\"a receipt\",\"name\":\"receipt\"}")))
        assertTrue(made.ok)
        assertTrue(made.text.contains("temporary incognito folder"))
        val secret = tools.run(
            ToolCall(
                "make_image",
                JSONObject("{\"prompt\":\"make the receipt look old\",\"source\":\"receipt.jpg\"}")
            )
        )
        assertTrue(secret.ok)
        assertTrue(secret.text.contains("temporary incognito folder"))
        assertTrue(tmp.listFiles()?.any { it.name == "edited-receipt.png" } == true)
        assertEquals(docsBefore, docs.listFiles()?.map { it.name to it.length() }?.sortedBy { it.first })
        files.wipeTemp()
        assertFalse(tmp.exists())
    }

    @Test
    fun imageToolErrorsStateTheFailingStepAndMakeNoTextStandIn() = runBlocking {
        val root = tempDir()
        val docs = File(root, "docs")
        val tmp = File(root, "tmp")
        val files = FileStore(docs, tmp) { false }
        val memory = MemoryService(InMemoryBackend())
        val tools = ToolRunner(
            memory = memory,
            files = files,
            imageBytes = { throw ModelException("The free image service returned HTTP 500. Try again in a moment.") }
        )
        val failed = tools.run(ToolCall("make_image", JSONObject("{\"prompt\":\"a receipt\"}")))
        assertFalse(failed.ok)
        assertTrue(failed.text.contains("could not make the picture"))
        assertTrue(failed.text.contains("Failing step: image generation"))
        assertTrue(failed.text.contains("HTTP 500"))
        assertFalse(docs.exists() && docs.listFiles()?.isNotEmpty() == true)

        val missing = tools.run(ToolCall("make_image", JSONObject("{\"prompt\":\"make it old\",\"source\":\"missing.jpg\"}")))
        assertFalse(missing.ok)
        assertTrue(missing.text.contains("Failing step: source picture"))
        assertTrue(missing.text.contains("No file named missing.jpg"))
    }

    @Test
    fun contentFilteredStubShowsPlainLineAndWritesNoFile() = runBlocking {
        val root = tempDir()
        val docs = File(root, "docs")
        val tmp = File(root, "tmp")
        val files = FileStore(docs, tmp) { false }
        val memory = MemoryService(InMemoryBackend())
        val tools = ToolRunner(
            memory = memory,
            files = files,
            imageBytes = {
                ImageGen.checkImageBytes(
                    "{\"finishReason\":\"CONTENT_FILTERED\"}".toByteArray(),
                    "application/json",
                    "{\"finishReason\":\"CONTENT_FILTERED\"}"
                )
                jpeg()
            }
        )
        val r = tools.run(ToolCall("make_image", JSONObject("{\"prompt\":\"a harmless receipt\"}")))
        assertFalse(r.ok)
        assertEquals(ImageGen.REFUSED_LINE, r.text)
        assertFalse(docs.exists() && docs.listFiles()?.isNotEmpty() == true)
        assertEquals("The picture service refused this one. Try a different wording.", ImageGen.REFUSED_LINE)
    }

    @Test
    fun blankPlaceholderImageIsRejectedAndRealSizeImagePasses() {
        fun png(w: Int, h: Int): ByteArray {
            val out = ByteArray(40)
            out[0] = 0x89.toByte(); out[1] = 'P'.code.toByte(); out[2] = 'N'.code.toByte(); out[3] = 'G'.code.toByte()
            out[19] = (w and 0xFF).toByte(); out[18] = ((w shr 8) and 0xFF).toByte()
            out[23] = (h and 0xFF).toByte(); out[22] = ((h shr 8) and 0xFF).toByte()
            return out
        }
        val tiny = png(1, 1)
        assertTrue(ImageGen.looksLikeImage(tiny))
        assertTrue(ImageGen.isBlankPlaceholder(tiny))
        var msg = ""
        try { ImageGen.checkImageBytes(tiny) } catch (e: ModelException) { msg = e.message.orEmpty() }
        assertEquals(ImageGen.REFUSED_LINE, msg)
        msg = ""
        try { ImageGen.checkImageBytes(ByteArray(0)) } catch (e: ModelException) { msg = e.message.orEmpty() }
        assertEquals(ImageGen.REFUSED_LINE, msg)
        ImageGen.checkImageBytes(png(768, 768))
    }

    @Test
    fun imageUrlCarriesRequestedSizeAndSanaModelIsRecorded() {
        val url = Endpoints.pollinationsImageUrl("a receipt", 9, 432, 768)
        assertTrue(url.contains("width=432"))
        assertTrue(url.contains("height=768"))
        assertTrue(url.contains("seed=9"))
        assertEquals("sana", Endpoints.POLLINATIONS_MODEL)
        assertNotNull(ImageGen.looksLikeImage(jpeg()))
    }
}
