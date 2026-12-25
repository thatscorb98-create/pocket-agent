package com.corbin.pocketagent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class FeaturesV150Test {
    private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
        val out = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (!e.isDirectory) out[e.name] = z.readBytes()
                z.closeEntry()
            }
        }
        return out
    }

    private fun assertXmlWellFormed(name: String, bytes: ByteArray) {
        val f = DocumentBuilderFactory.newInstance()
        f.isNamespaceAware = true
        val doc = f.newDocumentBuilder().parse(InputSource(ByteArrayInputStream(bytes)))
        assertNotNull(doc.documentElement)
        assertTrue("empty XML in $name", doc.documentElement.nodeName.isNotBlank())
    }

    private fun rootOf(bytes: ByteArray): Element {
        val f = DocumentBuilderFactory.newInstance()
        f.isNamespaceAware = true
        return f.newDocumentBuilder().parse(InputSource(ByteArrayInputStream(bytes))).documentElement
    }

    // ---- parsers ----

    @Test
    fun jsonParsesToPlainKeysAndSummary() {
        val p = DataReaders.json("""{"name":"Corbin","tools":["rook","chess"],"nested":{"score":7}}""")
        assertNotNull(p)
        assertTrue(p!!.summary.startsWith("JSON: 3 top-level keys"))
        assertTrue(p.text.contains("name: Corbin"))
        assertTrue(p.text.contains("tools[1]: chess"))
        assertTrue(p.text.contains("nested.score: 7"))
        assertTrue(DataReaders.json("[1,2,3]")!!.summary.contains("array of 3"))
        assertEquals(null, DataReaders.json("{not json"))
    }

    @Test
    fun yamlParsesToPlainKeysAndSummary() {
        val y = """
            # config
            name: Rook
            owner:
              name: Corbin
              country: USA
            routines:
              - chess
              - coffee
            """.trimIndent()
        val p = DataReaders.yaml(y)
        assertTrue(p.summary.contains("keys"))
        assertTrue(p.text.contains("owner.name: Corbin"))
        assertTrue(p.text.contains("routines[0]: chess"))
        assertTrue(p.text.contains("routines[1]: coffee"))
    }

    @Test
    fun xlsxParsesAndSummarisesSheetsAndRows() {
        val bytes = XlsxWriter.build(listOf(
            Sheet("Scores", listOf(listOf("Name", "Score"), listOf("Ada", "10"), listOf("Bob", "7"))),
            Sheet("Notes", listOf(listOf("Key", "Value"), listOf("A", "B")))
        ))
        val parsed = DataReaders.xlsx(bytes)
        assertEquals("Spreadsheet: 2 sheets, 5 rows.", parsed.summary)
        assertTrue(parsed.text.contains("Sheet: Scores"))
        assertTrue(parsed.text.contains("Ada"))
    }

    @Test
    fun pptxParsesSlideCountAndText() {
        val bytes = PptxWriter.build("Deck", listOf(SlideSpec("Chess Club", "Meet Friday\nBring boards"), SlideSpec("Coffee", "Order beans")))
        val parsed = DataReaders.pptx(bytes)
        assertEquals("Presentation: 2 slides.", parsed.summary)
        assertTrue(parsed.text.contains("Chess Club"))
        assertTrue(parsed.text.contains("Order beans"))
    }

    @Test
    fun csvReadsAsTextLinesWithSummary() {
        val p = DataReaders.csv("x.csv", "Name,Score\nAda,10\nBob,7\n")
        assertTrue(p.summary.startsWith("CSV: 3 rows x 2 columns"))
        assertTrue(p.text.contains("Ada,10"))
    }

    // ---- XLSX writer ----

    @Test
    fun xlsxWriterHasRequiredPartsAndWellFormedXml() {
        val bytes = XlsxWriter.build(listOf(
            Sheet("Scores", listOf(listOf("Name", "Score"), listOf("Ada", "10"), listOf("hello & <world>", "7"))),
            Sheet("Second Sheet", listOf(listOf("A"), listOf("B")))
        ))
        val parts = unzip(bytes)
        for (need in listOf("[Content_Types].xml", "_rels/.rels", "xl/workbook.xml", "xl/_rels/workbook.xml.rels", "xl/styles.xml", "xl/sharedStrings.xml", "xl/worksheets/sheet1.xml", "xl/worksheets/sheet2.xml")) {
            assertTrue("missing $need", parts.containsKey(need))
        }
        for ((name, data) in parts) {
            if (name.endsWith(".xml") || name.endsWith(".rels")) assertXmlWellFormed(name, data)
        }
        val ct = parts["[Content_Types].xml"]!!.toString(Charsets.UTF_8)
        assertTrue(ct.contains("/xl/worksheets/sheet1.xml"))
        assertTrue(ct.contains("/xl/worksheets/sheet2.xml"))
        assertTrue(ct.contains("spreadsheetml.sheet.main+xml"))
        val wb = rootOf(parts["xl/workbook.xml"]!!)
        val sheets = wb.getElementsByTagNameNS("*", "sheet")
        assertEquals(2, sheets.length)
        assertEquals("Scores", (sheets.item(0) as Element).getAttribute("name"))
        // Bold header style is used on row 1 only.
        val sheet1 = parts["xl/worksheets/sheet1.xml"]!!.toString(Charsets.UTF_8)
        assertTrue(sheet1.contains("<c r=\"A1\" t=\"s\" s=\"1\">"))
        assertTrue(sheet1.contains("<cols>"))
        assertTrue(sheet1.contains("customWidth=\"1\""))
        // Read back with the app's own reader: cells and values survive.
        val back = SheetReader.readXlsx(bytes)
        assertEquals(2, back.size)
        assertEquals(listOf("Name", "Score"), back[0].rows[0])
        assertEquals(listOf("Ada", "10"), back[0].rows[1])
        assertEquals("hello & <world>", back[0].rows[2][0])
        assertEquals("7", back[0].rows[2][1])
        assertEquals("Second Sheet", back[1].name)
        // Styles part has two fonts (normal + bold) and two cell formats.
        val styles = parts["xl/styles.xml"]!!.toString(Charsets.UTF_8)
        assertTrue(styles.contains("<fonts count=\"2\">"))
        assertTrue(styles.contains("<b/>"))
        assertTrue(styles.contains("<cellXfs count=\"2\">"))
    }

    @Test
    fun xlsxSheetNamesAreSanitisedAndLong() {
        assertEquals("A B C", XlsxWriter.sanitizeSheetName("A/B:C", 0))
        assertTrue(XlsxWriter.sanitizeSheetName("x".repeat(50), 0).length <= 31)
        assertEquals("Sheet1", XlsxWriter.sanitizeSheetName("   ", 0))
    }

    @Test
    fun xlsxContentFromJsonRowsObjectsAndCsv() {
        val rows = TableInput.sheetsFrom("[[\"Name\",\"Score\"],[\"Ada\",10]]")
        assertEquals(listOf(listOf("Name", "Score"), listOf("Ada", "10")), rows[0].rows)
        val objs = TableInput.sheetsFrom("[{\"name\":\"Ada\",\"score\":10},{\"name\":\"Bob\",\"score\":7}]")
        assertEquals(listOf("name", "score"), objs[0].rows[0])
        assertEquals(listOf("Bob", "7"), objs[0].rows[2])
        val csv = TableInput.sheetsFrom("Name,Score\nAda,10\n")
        assertEquals(listOf("Name", "Score"), csv[0].rows[0])
        val multi = TableInput.sheetsFrom("{\"sheets\":[{\"name\":\"One\",\"rows\":[[\"A\"]]},{\"name\":\"Two\",\"rows\":[[\"B\"]]}]}")
        assertEquals(2, multi.size)
        assertEquals("Two", multi[1].name)
    }

    // ---- PPTX writer ----

    @Test
    fun pptxWriterHasRequiredPartsAndWellFormedXml() {
        val bytes = PptxWriter.build("Chess Deck", listOf(
            SlideSpec("Opening", "Move the pawn\nControl the center"),
            SlideSpec("Endgame", "King & \"pawn\" <rules>")
        ))
        val parts = unzip(bytes)
        for (need in listOf("[Content_Types].xml", "_rels/.rels", "ppt/presentation.xml", "ppt/_rels/presentation.xml.rels", "ppt/slideMasters/slideMaster1.xml", "ppt/slideMasters/_rels/slideMaster1.xml.rels", "ppt/slideLayouts/slideLayout1.xml", "ppt/slideLayouts/_rels/slideLayout1.xml.rels", "ppt/theme/theme1.xml", "ppt/slides/slide1.xml", "ppt/slides/slide2.xml", "ppt/slides/_rels/slide1.xml.rels")) {
            assertTrue("missing $need", parts.containsKey(need))
        }
        for ((name, data) in parts) {
            if (name.endsWith(".xml") || name.endsWith(".rels")) assertXmlWellFormed(name, data)
        }
        val ct = parts["[Content_Types].xml"]!!.toString(Charsets.UTF_8)
        assertTrue(ct.contains("/ppt/slides/slide1.xml"))
        assertTrue(ct.contains("/ppt/slides/slide2.xml"))
        assertTrue(ct.contains("presentationml.presentation.main+xml"))
        val pres = rootOf(parts["ppt/presentation.xml"]!!)
        assertEquals(2, pres.getElementsByTagNameNS("*", "sldId").length)
        assertEquals(1, pres.getElementsByTagNameNS("*", "sldMasterId").length)
        val theme = rootOf(parts["ppt/theme/theme1.xml"]!!)
        assertTrue(theme.getElementsByTagNameNS("*", "clrScheme").length == 1)
        assertTrue(parts["ppt/slides/slide1.xml"]!!.toString(Charsets.UTF_8).contains("Opening"))
        assertTrue(parts["ppt/slides/slide2.xml"]!!.toString(Charsets.UTF_8).contains("King &amp; &quot;pawn&quot; &lt;rules&gt;"))
        // Read back with the app's reader.
        val slides = SheetReader.readPptx(bytes)
        assertEquals(2, slides.size)
        assertTrue(slides[0].contains("Opening"))
        assertTrue(slides[0].contains("Control the center"))
        assertTrue(slides[1].contains("Endgame"))
        assertTrue(slides[1].contains("King & \"pawn\" <rules>"))
    }

    @Test
    fun slideContentSplitsOnHashAndRules() {
        val slides = Slides.parse("# One\nLine A\nLine B\n---\n# Two\nOnly body", "Deck")
        assertEquals(2, slides.size)
        assertEquals("One", slides[0].title)
        assertEquals("Line A\nLine B", slides[0].body)
        assertEquals("Two", slides[1].title)
        val plain = Slides.parse("First line is title\nBody here", "Deck")
        assertEquals("First line is title", plain[0].title)
        assertEquals("Body here", plain[0].body)
    }

    // ---- FileStore integration ----

    @Test
    fun makeFileWritesRealXlsxAndPptx() {
        val dir = Files.createTempDirectory("v150").toFile()
        val store = FileStore(File(dir, "docs"), File(dir, "tmp")) { false }
        val x = store.makeFile("budget", "xlsx", "[[\"Item\",\"Cost\"],[\"Chess board\",45]]")
        assertTrue(x.ok)
        assertEquals("budget.xlsx", x.file!!.name)
        assertTrue(x.message.contains("XLSX"))
        val rows = SheetReader.readXlsx(x.file.readBytes())
        assertEquals("Chess board", rows[0].rows[1][0])
        val p = store.makeFile("plan", "pptx", "# Goals\nWin more games\n---\n# Next\nBuy coffee")
        assertTrue(p.ok)
        assertEquals("plan.pptx", p.file!!.name)
        assertTrue(p.message.contains("PPTX"))
        val slides = SheetReader.readPptx(p.file.readBytes())
        assertEquals(2, slides.size)
        assertTrue(slides[1].contains("Buy coffee"))
        // Incognito builds go to the temp folder and are wiped by wipeTemp.
        val inc = FileStore(File(dir, "docs"), File(dir, "tmp")) { true }
        val t = inc.makeFile("secret", "xlsx", "[[\"A\"],[\"1\"]]")
        assertTrue(t.ok)
        assertTrue(t.file!!.absolutePath.contains("tmp"))
        assertTrue(t.message.contains("deleted when you leave Abliterated"))
        inc.wipeTemp()
        assertFalse(t.file!!.exists())
        assertEquals("xlsx", FileRules.normalizeFormat("excel"))
        assertEquals("pptx", FileRules.normalizeFormat("PowerPoint"))
        assertEquals("application/vnd.openxmlformats-officedocument.presentationml.presentation", FileStore.mimeFor("a.pptx"))
    }

    // ---- preview cards and media rules ----

    @Test
    fun previewForMadeFilesShowsKindSizeAndPreview() {
        val dir = Files.createTempDirectory("v150p").toFile()
        val store = FileStore(dir, File(dir, "t")) { false }
        val x = store.makeFile("scores", "xlsx", "[[\"Name\",\"Score\"],[\"Ada\",10]]").file!!
        val px = MediaRules.previewFor(x)
        assertTrue(px.kind.contains("XLSX"))
        assertTrue(px.size.contains("KB") || px.size.contains("bytes"))
        assertTrue(px.preview.contains("1 sheet, 2 rows"))
        assertTrue(px.preview.contains("Name | Score"))
        val p = store.makeFile("deck", "pptx", "# First Slide\nBody\n---\n# Second\nMore").file!!
        val pp = MediaRules.previewFor(p)
        assertTrue(pp.kind.contains("PPTX"))
        assertTrue(pp.preview.contains("2 slides"))
        assertTrue(pp.preview.contains("First Slide"))
    }

    @Test
    fun audioAndVideoSayPlainlyNotSupported() {
        assertTrue(MediaRules.isAudio("voice.mp3", "audio/mpeg"))
        assertTrue(MediaRules.isAudio("note.m4a", "application/octet-stream"))
        assertTrue(MediaRules.isVideo("clip.mp4", "video/mp4"))
        assertFalse(MediaRules.isVideo("sheet.xlsx", "application/octet-stream"))
        assertEquals("Audio files are not supported yet.", MediaRules.AUDIO_LINE)
        assertEquals("Video files are not supported yet.", MediaRules.VIDEO_LINE)
        assertEquals(AttachmentKind.TEXT, AttachmentRules.kind("application/json", "data.json"))
        assertEquals(AttachmentKind.TEXT, AttachmentRules.kind("application/octet-stream", "config.yaml"))
    }
}
