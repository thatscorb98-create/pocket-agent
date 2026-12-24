package com.corbin.pocketagent

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class FilesTest {
    private fun tempDir(): File = Files.createTempDirectory("fixer-files-test").toFile()

    private fun call(name: String, args: String = "{}"): ToolCall = ToolCall(name, JSONObject(args))

    private fun fakeMeasure(text: String, bold: Boolean, size: Float): Float {
        // Approximate a real font without Android Paint. Bold is slightly wider.
        return text.length * size * (if (bold) 0.58f else 0.52f)
    }

    @Test
    fun markdownParsesTitleHeadingBulletsAndBoldSpans() {
        val blocks = MarkdownDoc.parse(
            "# My Report\n## First section\n- item with **bold** text\nA plain paragraph with **two** bold parts.",
            "fallback"
        )
        assertEquals(4, blocks.size)
        assertEquals(BlockKind.TITLE, blocks[0].kind)
        assertEquals("My Report", blocks[0].spans.joinToString("") { it.text })
        assertEquals(BlockKind.HEADING, blocks[1].kind)
        assertEquals(BlockKind.BULLET, blocks[2].kind)
        assertEquals(BlockKind.PARAGRAPH, blocks[3].kind)
        assertTrue(blocks[2].spans.any { it.bold && it.text == "bold" })
        val fallback = MarkdownDoc.parse("Just text", "file name")
        assertEquals(BlockKind.TITLE, fallback[0].kind)
        assertEquals("file name", fallback[0].spans[0].text)
        val unmatched = MarkdownDoc.spans("a ** b and **real**")
        assertTrue(unmatched.joinToString("") { it.text }.contains("** b"))
        assertTrue(unmatched.any { it.bold && it.text == "real" })
    }

    @Test
    fun pdfWrappingBreaksByMeasuredWidthAndLongWords() {
        val width = PdfLayout.contentWidth()
        val long = "supercalifragilisticexpialidocious".repeat(4)
        val block = DocBlock(
            BlockKind.PARAGRAPH,
            listOf(TextSpan("one two three four five six seven eight nine ten eleven twelve " + long))
        )
        val lines = PdfLayout.wrapBlock(block.spans, block.kind, ::fakeMeasure)
        assertTrue("expected several wrapped lines", lines.size >= 3)
        for (line in lines) {
            val measured = line.sumOf { fakeMeasure(it.text, it.bold, PdfLayout.BODY_SIZE).toDouble() }.toFloat()
            assertTrue("line too wide: $measured > $width", measured <= width + 0.05f)
        }
        val joined = lines.joinToString(" ") { line -> line.joinToString("") { it.text } }
        assertTrue(joined.contains("one two three"))
        assertTrue(lines.any { it.joinToString("") { s -> s.text }.length < long.length })
        assertEquals(joined.replace(" ", ""), block.spans.joinToString("") { it.text }.replace(" ", ""))
    }

    @Test
    fun pdfLayoutPaginatesWithPageNumbersAreaAndNoOffPageText() {
        val blocks = mutableListOf<DocBlock>()
        blocks.add(DocBlock(BlockKind.TITLE, listOf(TextSpan("Title line"))))
        for (i in 1..35) {
            blocks.add(DocBlock(BlockKind.HEADING, listOf(TextSpan("Heading $i"))))
            blocks.add(
                DocBlock(
                    BlockKind.PARAGRAPH,
                    listOf(TextSpan("Paragraph $i has enough words to wrap across several lines of an A4 page so the layout must break pages cleanly without clipping or overlapping text."))
                )
            )
        }
        val pages = PdfLayout.layout(blocks, ::fakeMeasure)
        assertTrue("expected at least 3 pages, got ${pages.size}", pages.size >= 3)
        assertTrue("expected every page to have lines", pages.all { it.lines.isNotEmpty() })
        assertTrue(PdfLayout.CONTENT_BOTTOM < PdfLayout.FOOTER_BASELINE)
        val maxRight = PdfLayout.PAGE_WIDTH - PdfLayout.MARGIN_RIGHT
        for (page in pages) {
            var previousBaseline = -1f
            for (line in page.lines) {
                val lineBaseline = line.spans.maxOfOrNull { it.baseline } ?: 0f
                assertTrue(lineBaseline <= PdfLayout.CONTENT_BOTTOM + 0.5f)
                assertTrue(lineBaseline >= PdfLayout.sizeFor(line.kind) - 0.5f)
                assertTrue(lineBaseline > previousBaseline)
                for (span in line.spans) {
                    assertTrue(span.x >= PdfLayout.MARGIN_LEFT - 0.5f)
                    assertTrue(span.baseline <= PdfLayout.CONTENT_BOTTOM + 0.5f)
                    val end = span.x + fakeMeasure(span.text, span.bold, span.size)
                    assertTrue("text off page: $end > $maxRight", end <= maxRight + 1.0f)
                }
                previousBaseline = lineBaseline
            }
        }
        val title = pages[0].lines.first().spans.joinToString("") { it.text }
        assertTrue(title.contains("Title line"))
        val bullets = PdfLayout.layout(
            listOf(DocBlock(BlockKind.BULLET, listOf(TextSpan("a bullet item that is long enough to wrap onto a second line inside the content width"))),
                DocBlock(BlockKind.BULLET, listOf(TextSpan("second bullet")))),
            ::fakeMeasure
        )
        assertTrue(bullets[0].lines.any { line -> line.spans.any { it.text == "\u2022" && it.x == PdfLayout.MARGIN_LEFT } })
    }

    @Test
    fun docxIsRealZipWithRequiredPartsAndValidXml() {
        val content = "# Project Plan\n## Goals\n- Ship **v0.9** fast\n- Keep it simple\nA paragraph with <angles> & \"quotes\" and **bold**."
        val bytes = DocxBuilder.build(content, "fallback")
        assertTrue(bytes.size > 500)
        val parts = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                parts[entry.name] = zip.readBytes()
            }
        }
        for (required in listOf(
            "[Content_Types].xml", "_rels/.rels", "word/document.xml", "word/styles.xml",
            "word/numbering.xml", "word/_rels/document.xml.rels"
        )) {
            assertTrue("missing $required", parts.containsKey(required))
        }
        val factory = DocumentBuilderFactory.newInstance()
        for ((name, data) in parts) {
            assertNotNull("XML parse failed for $name", factory.newDocumentBuilder().parse(ByteArrayInputStream(data)))
        }
        val document = String(parts["word/document.xml"]!!, Charsets.UTF_8)
        assertTrue(document.contains("w:style w:val=\"Title\"") || document.contains("<w:pStyle w:val=\"Title\"/>"))
        assertTrue(document.contains("<w:pStyle w:val=\"Heading1\"/>"))
        assertTrue(document.contains("<w:pStyle w:val=\"ListBullet\"/>"))
        assertTrue(document.contains("<w:numId w:val=\"1\"/>"))
        assertTrue(document.contains("<w:b/>"))
        assertTrue(document.contains("&lt;angles&gt;"))
        assertTrue(document.contains("&amp;"))
        assertTrue(document.contains("&quot;quotes&quot;"))
        assertFalse(document.contains("<angles>"))
        val styles = String(parts["word/styles.xml"]!!, Charsets.UTF_8)
        assertTrue(styles.contains("w:styleId=\"Heading1\""))
        assertTrue(styles.contains("w:styleId=\"Title\""))
        assertTrue(styles.contains("w:styleId=\"ListBullet\""))
        val contentTypes = String(parts["[Content_Types].xml"]!!, Charsets.UTF_8)
        assertTrue(contentTypes.contains("word/document.xml"))
        assertTrue(contentTypes.contains("word/styles.xml"))
        assertTrue(contentTypes.contains("word/numbering.xml"))
    }

    @Test
    fun csvEscapesCommasQuotesAndNewlinesAndReadsBack() {
        val rows = listOf(
            listOf("Name", "Note"),
            listOf("Ada", "said \"hi\", then left\nnext line"),
            listOf("Bob", "plain")
        )
        val json = JSONArray(rows.map { JSONArray(it) }).toString()
        val bytes = CsvBuilder.build(json)
        val text = String(bytes, Charsets.UTF_8)
        assertTrue("CSV for $json was: <$text>", text.contains("\"said \"\"hi\"\", then left\nnext line\""))
        assertTrue(text.endsWith("\r\n"))
        assertEquals(rows, CsvBuilder.parseRows(text))
        assertEquals("plain", CsvBuilder.escapeField("plain"))
        assertEquals("\"a,b\"", CsvBuilder.escapeField("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", CsvBuilder.escapeField("say \"hi\""))
        assertEquals("\"two\nlines\"", CsvBuilder.escapeField("two\nlines"))
        // Header row is optional: one row is fine.
        val oneRow = CsvBuilder.parseRows(String(CsvBuilder.build("[[\"only\",\"row\"]]"), Charsets.UTF_8))
        assertEquals(listOf(listOf("only", "row")), oneRow)
        // Plain CSV text is parsed and re-escaped.
        val normalized = String(CsvBuilder.build("a,b\n\"x,y\",\"q\"\"z\""), Charsets.UTF_8)
        assertEquals(listOf(listOf("a", "b"), listOf("x,y", "q\"z")), CsvBuilder.parseRows(normalized))
    }

    @Test
    fun makeFileCapsAtTwoMegabytesAndWritesNothing() {
        val root = tempDir()
        val files = FileStore(File(root, "docs"), File(root, "tmp")) { false }
        val big = "a".repeat((FileRules.MAX_FILE_BYTES + 1).toInt())
        val r = files.makeFile("big.txt", "txt", big)
        assertFalse(r.ok)
        assertTrue(r.message.contains("2 MB"))
        assertFalse(r.message.contains("\n"))
        assertTrue(files.newestFirst().isEmpty())
        val exact = files.makeFile("ok.txt", "txt", "hello")
        assertTrue(exact.ok)
        assertEquals(5L, exact.file!!.length())
    }

    @Test
    fun makeFileNamesAreSafeAndNeverOverwriteDifferentFiles() {
        val root = tempDir()
        val docs = File(root, "docs")
        val files = FileStore(docs, File(root, "tmp")) { false }
        val first = files.makeFile("../../secret report.txt", "txt", "first content")
        assertTrue(first.ok)
        assertEquals("secret report.txt", first.file!!.name)
        assertFalse(first.file!!.name.contains("/"))
        assertFalse(first.file!!.name.contains("\\"))
        assertEquals(docs.canonicalPath, first.file!!.parentFile!!.canonicalPath)
        val second = files.makeFile("../../secret report.txt", "txt", "second content")
        assertTrue(second.ok)
        assertEquals("secret report (2).txt", second.file!!.name)
        assertEquals("first content", first.file!!.readText())
        assertEquals("second content", second.file!!.readText())
        val wrongExt = files.makeFile("report.md", "txt", "plain")
        assertTrue(wrongExt.ok)
        assertEquals("report.txt", wrongExt.file!!.name)
        val noExt = files.makeFile("letter", "docx", "# Hi")
        assertTrue(noExt.ok)
        assertEquals("letter.docx", noExt.file!!.name)
        assertFalse(files.makeFile("bad", "exe", "x").ok)
        assertFalse(files.makeFile("...", "txt", "x").ok)
        assertTrue(files.makeFile("x.txt", "txt", "a").message.contains("app's files folder"))
    }

    @Test
    fun makeFileWritesTxtMdCsvDocxInNormalAndIncognitoFolders() {
        val root = tempDir()
        val docs = File(root, "docs")
        val temp = File(root, "tmp")
        val normal = FileStore(docs, temp) { false }
        val md = normal.makeFile("notes.md", "md", "# Heading\nBody")
        assertTrue(md.ok)
        assertEquals("# Heading\nBody", md.file!!.readText())
        assertEquals("notes.md", md.file!!.name)
        val csv = normal.makeFile("data", "csv", "[[\"A\",\"B\"],[\"1\",\"x,y\"]]")
        assertTrue(csv.ok)
        assertEquals("data.csv", csv.file!!.name)
        assertEquals(listOf(listOf("A", "B"), listOf("1", "x,y")), CsvBuilder.parseRows(csv.file!!.readText()))
        val docx = normal.makeFile("plan", "docx", "# Plan\n- one")
        assertTrue(docx.ok)
        assertTrue(docx.file!!.readBytes().take(2).toByteArray().contentEquals(byteArrayOf(0x50, 0x4B)))
        assertTrue(docx.message.contains("app's files folder"))
        assertEquals("application/pdf", FileStore.mimeFor("a.pdf"))
        assertEquals("application/vnd.openxmlformats-officedocument.wordprocessingml.document", FileStore.mimeFor("a.docx"))
        assertEquals("text/csv", FileStore.mimeFor("a.csv"))
        assertEquals("text/markdown", FileStore.mimeFor("a.md"))
        assertEquals("text/plain", FileStore.mimeFor("a.txt"))

        val incognito = FileStore(docs, temp) { true }
        val secret = incognito.makeFile("secret.txt", "txt", "temporary")
        assertTrue(secret.ok)
        assertTrue(secret.file!!.canonicalPath.startsWith(temp.canonicalPath))
        assertTrue(secret.message.contains("deleted when you leave Abliterated mode"))
        assertEquals("temporary", secret.file!!.readText())
        assertTrue(docs.listFiles().orEmpty().none { it.name == "secret.txt" })
        incognito.wipeTemp()
        assertFalse(secret.file!!.exists())
        assertTrue(incognito.newestFirst().isEmpty())
    }

    @Test
    fun makeFileToolOffersTheFileAndValidatesArguments() = runBlocking {
        val root = tempDir()
        val docs = File(root, "docs")
        val temp = File(root, "tmp")
        val memory = MemoryService(InMemoryBackend())
        val files = FileStore(docs, temp) { false }
        val offered = mutableListOf<File>()
        val tools = ToolRunner(memory, files, onFileMade = { offered.add(it) })
        val bad = tools.run(call("make_file", """{"name":"x.pdf","format":"pdf"}"""))
        assertFalse(bad.ok)
        val unknownFmt = tools.run(call("make_file", """{"name":"x.exe","format":"exe","content":"x"}"""))
        assertFalse(unknownFmt.ok)
        val ok = tools.run(call("make_file", """{"name":"note","format":"txt","content":"hello file"}"""))
        assertTrue(ok.text, ok.ok)
        assertTrue(ok.text.contains("note.txt"))
        assertEquals(1, offered.size)
        assertEquals("note.txt", offered[0].name)
        assertEquals("hello file", offered[0].readText())
        assertTrue(tools.run(call("list_files")).text.contains("note.txt"))
        val csv = tools.run(call("make_file", """{"name":"table","format":"csv","content":[["A","B"],["x","y"]]}"""))
        assertTrue(csv.text, csv.ok)
        assertEquals("table.csv", offered.last().name)
        val unknown = tools.run(call("nope"))
        assertTrue(unknown.text.contains("make_file"))
    }

    @Test
    fun makeFileIsRefusedInScheduledBackgroundJob() = runBlocking {
        val root = tempDir()
        val docs = File(root, "docs")
        val temp = File(root, "tmp")
        val memory = MemoryService(InMemoryBackend())
        val files = FileStore(docs, temp) { false }
        val offered = mutableListOf<File>()
        val tools = ToolRunner(
            memory, files, background = true, onFileMade = { offered.add(it) },
            web = object : WebOps {
                override suspend fun open(url: String): PageInfo = PageInfo(url, "", "", null)
                override suspend fun readPage(): String = ""
                override suspend fun click(target: String): String = ""
                override suspend fun typeInto(field: String, text: String): String = ""
                override suspend fun scroll(direction: String): String = ""
                override suspend fun waitFor(ms: Long?, text: String?): String = ""
                override suspend fun goBack(): String = ""
                override suspend fun describe(): String = ""
                override suspend fun uploadFile(field: String, file: File): String = ""
            }
        )
        val r = tools.run(call("make_file", """{"name":"closed.pdf","format":"txt","content":"x"}"""))
        assertFalse(r.ok)
        assertTrue(r.text.contains("not allowed in a scheduled job"))
        assertTrue(r.text.contains("cannot be handed to Corbin"))
        assertTrue(offered.isEmpty())
        assertTrue(files.newestFirst().isEmpty())
        assertTrue(ToolRunner.BACKGROUND_BLOCKED.contains("make_file"))
        assertTrue(AgentPrompt.jobPrompt("test").contains("make_file is not allowed either"))
        assertTrue(AgentPrompt.SYSTEM.contains("make_file"))
    }
}
