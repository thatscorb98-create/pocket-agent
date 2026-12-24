package com.corbin.pocketagent

import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.io.File
import java.io.StringReader
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/** One sheet or table: a name and rows of cell text. */
data class Sheet(val name: String, val rows: List<List<String>>)

/** Native XLSX, CSV, PPTX and JSON reading for the viewer and the chat tools. Pure Kotlin. */
object SheetReader {
    const val MAX_FILE_BYTES = 15L * 1024L * 1024L
    const val MAX_ROWS = 1000
    const val MAX_COLS = 80
    const val PREVIEW_ROWS = 40
    const val PREVIEW_COLS = 12

    fun isSheetName(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext == "xlsx" || ext == "csv" || ext == "tsv"
    }

    fun readFile(file: File): List<Sheet> {
        if (file.length() > MAX_FILE_BYTES) throw IllegalArgumentException("That spreadsheet is too large to read (over 15 MB).")
        val ext = file.extension.lowercase()
        return when (ext) {
            "xlsx" -> readXlsx(file.readBytes())
            "csv" -> {
                val rows = CsvBuilder.parseRows(file.readText(Charsets.UTF_8))
                listOf(Sheet(file.name, normalizeTable(rows, MAX_ROWS, MAX_COLS)))
            }
            "tsv" -> {
                val rows = file.readText(Charsets.UTF_8).replace("\r\n", "\n").replace('\r', '\n').split('\n')
                    .filter { it.isNotEmpty() }.map { it.split('\t') }
                listOf(Sheet(file.name, normalizeTable(rows, MAX_ROWS, MAX_COLS)))
            }
            else -> throw IllegalArgumentException("Rook reads spreadsheets with .xlsx, .csv or .tsv.")
        }
    }

    /** Makes every row the same width and caps rows/columns. */
    fun normalizeTable(rows: List<List<String>>, maxRows: Int = MAX_ROWS, maxCols: Int = MAX_COLS): List<List<String>> {
        val cut = rows.take(maxRows).map { it.take(maxCols) }
        val width = cut.maxOfOrNull { it.size } ?: 0
        return cut.map { r -> if (r.size == width) r else r + List(width - r.size) { "" } }
    }

    fun dimensions(rows: List<List<String>>): String {
        if (rows.isEmpty()) return "0 rows"
        val cols = rows.maxOfOrNull { it.size } ?: 0
        return "${rows.size} row${if (rows.size == 1) "" else "s"} x $cols column${if (cols == 1) "" else "s"}"
    }

    /** Markdown table text for the model and the "extract table" view. */
    fun toMarkdown(rows: List<List<String>>, maxRows: Int = PREVIEW_ROWS, maxCols: Int = PREVIEW_COLS): String {
        if (rows.isEmpty()) return "(empty sheet)"
        val totalCols = rows.maxOfOrNull { it.size } ?: 0
        val shown = rows.take(maxRows).map { r -> r.take(maxCols).map { cleanCell(it) } }
        val width = shown.maxOfOrNull { it.size } ?: 0
        val sb = StringBuilder()
        val header = shown.first()
        fun line(cells: List<String>): String = "| " + (0 until width).joinToString(" | ") { i -> (cells.getOrNull(i) ?: "").replace("|", "\\|") } + " |"
        sb.append(line(header)).append('\n')
        sb.append("| ").append((0 until width).joinToString(" | ") { "---" }).append(" |\n")
        for (r in shown.drop(1)) sb.append(line(r)).append('\n')
        val notes = mutableListOf<String>()
        if (rows.size > maxRows) notes.add("Showing first $maxRows of ${rows.size} rows.")
        if (totalCols > maxCols) notes.add("Showing first $maxCols of $totalCols columns.")
        if (notes.isNotEmpty()) sb.append('\n').append(notes.joinToString(" "))
        return sb.toString().trim()
    }

    private fun cleanCell(v: String): String = v.replace("\r", " ").replace("\n", " ").trim().take(200)

    // ---------- XLSX ----------

    fun readXlsx(bytes: ByteArray): List<Sheet> {
        val entries = readZip(bytes)
        val shared = entries["xl/sharedStrings.xml"]?.let { parseSharedStrings(it) } ?: emptyList()
        val sheetsMeta = entries["xl/workbook.xml"]?.let { parseWorkbookSheets(it) } ?: emptyList()
        val rels = entries["xl/_rels/workbook.xml.rels"]?.let { parseRels(it) } ?: emptyMap()
        val targets = mutableListOf<Pair<String, String>>()
        for ((name, rid) in sheetsMeta) {
            val target = rels[rid]
            if (target != null) targets.add(name to target)
        }
        if (targets.isEmpty()) {
            entries.keys.filter { Regex("xl/worksheets/sheet\\d+\\.xml").matches(it) }
                .sortedBy { Regex("(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull() ?: 0 }
                .forEachIndexed { i, p -> targets.add("Sheet${i + 1}" to p) }
        }
        val out = mutableListOf<Sheet>()
        for ((name, target) in targets) {
            val path = normalizeTarget(target)
            val xml = entries[path] ?: continue
            out.add(Sheet(name, parseWorksheet(xml, shared)))
        }
        if (out.isEmpty()) throw IllegalArgumentException("This XLSX file has no readable sheets.")
        return out
    }

    private fun normalizeTarget(target: String): String {
        val t = target.trim().trimStart('/')
        return if (t.startsWith("xl/")) t else "xl/$t"
    }

    private fun readZip(bytes: ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (!e.isDirectory) {
                    val data = readCapped(zip, 12 * 1024 * 1024)
                    out[e.name] = data
                }
                zip.closeEntry()
            }
        }
        return out
    }

    private fun readCapped(zip: ZipInputStream, cap: Int): ByteArray {
        val buf = ByteArray(8192)
        val out = java.io.ByteArrayOutputStream()
        var total = 0
        while (true) {
            val n = zip.read(buf)
            if (n < 0) break
            total += n
            if (total > cap) throw IllegalArgumentException("This file has a part that is too large to read.")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun parseDom(bytes: ByteArray): Element? {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        factory.isExpandEntityReferences = false
        val doc = factory.newDocumentBuilder().parse(InputSource(ByteArrayInputStream(bytes)))
        return doc.documentElement
    }

    private fun parseSharedStrings(bytes: ByteArray): List<String> {
        val root = parseDom(bytes) ?: return emptyList()
        val out = mutableListOf<String>()
        val sis = root.getElementsByTagNameNS("*", "si")
        for (i in 0 until sis.length) {
            val si = sis.item(i) as? Element ?: continue
            val sb = StringBuilder()
            val ts = si.getElementsByTagNameNS("*", "t")
            for (j in 0 until ts.length) sb.append(ts.item(j).textContent ?: "")
            out.add(sb.toString())
        }
        return out
    }

    private fun parseWorkbookSheets(bytes: ByteArray): List<Pair<String, String>> {
        val root = parseDom(bytes) ?: return emptyList()
        val out = mutableListOf<Pair<String, String>>()
        val sheets = root.getElementsByTagNameNS("*", "sheet")
        for (i in 0 until sheets.length) {
            val el = sheets.item(i) as? Element ?: continue
            val name = el.getAttribute("name").ifBlank { "Sheet${i + 1}" }
            val rid = el.getAttributeNS("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id")
                .ifBlank { el.getAttribute("r:id") }
            if (rid.isNotBlank()) out.add(name to rid)
        }
        return out
    }

    private fun parseRels(bytes: ByteArray): Map<String, String> {
        val root = parseDom(bytes) ?: return emptyMap()
        val out = HashMap<String, String>()
        val rels = root.getElementsByTagNameNS("*", "Relationship")
        for (i in 0 until rels.length) {
            val el = rels.item(i) as? Element ?: continue
            val id = el.getAttribute("Id")
            val target = el.getAttribute("Target")
            if (id.isNotBlank() && target.isNotBlank()) out[id] = target
        }
        return out
    }

    private fun parseWorksheet(bytes: ByteArray, shared: List<String>): List<List<String>> {
        val root = parseDom(bytes) ?: return emptyList()
        val rowEls = root.getElementsByTagNameNS("*", "row")
        val grid = ArrayList<MutableList<String>>()
        var lastRow = -1
        for (i in 0 until rowEls.length) {
            val rowEl = rowEls.item(i) as? Element ?: continue
            val rAttr = rowEl.getAttribute("r").toIntOrNull()
            val rIndex = if (rAttr != null && rAttr > 0) rAttr - 1 else lastRow + 1
            if (rIndex < 0) continue
            while (grid.size <= rIndex && grid.size < MAX_ROWS) grid.add(mutableListOf())
            if (rIndex >= MAX_ROWS) break
            lastRow = rIndex
            val row = grid[rIndex]
            val cellEls = rowEl.childNodes
            var nextCol = 0
            for (j in 0 until cellEls.length) {
                val c = cellEls.item(j)
                if (c !is Element || c.localName != "c") continue
                val ref = c.getAttribute("r")
                val col = colIndex(ref) ?: nextCol
                nextCol = col + 1
                if (col >= MAX_COLS) continue
                while (row.size <= col) row.add("")
                row[col] = cellText(c, shared)
            }
        }
        val trimmed = grid.map { it.toList() }.filter { r -> r.any { it.isNotBlank() } }
        if (trimmed.isEmpty()) return emptyList()
        return normalizeTable(trimmed, MAX_ROWS, MAX_COLS)
    }

    private fun cellText(c: Element, shared: List<String>): String {
        val type = c.getAttribute("t")
        val v = directChildText(c, "v")
        return when (type) {
            "s" -> v.toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
            "inlineStr" -> {
                val sb = StringBuilder()
                val ts = c.getElementsByTagNameNS("*", "t")
                for (k in 0 until ts.length) sb.append(ts.item(k).textContent ?: "")
                sb.toString()
            }
            "b" -> if (v == "1") "TRUE" else if (v == "0") "FALSE" else v
            "str", "e" -> v
            else -> formatNumber(v)
        }
    }

    private fun formatNumber(v: String): String {
        if (v.isEmpty()) return ""
        if (Regex("^-?\\d+\\.0+$").matches(v)) return v.substringBefore('.')
        return v
    }

    private fun directChildText(parent: Element, localName: String): String {
        val nodes = parent.childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n is Element && n.localName == localName) return n.textContent ?: ""
        }
        return ""
    }

    /** "B12" -> column index 1. Null when the reference has no letters. */
    fun colIndex(ref: String): Int? {
        var col = 0
        var any = false
        for (ch in ref) {
            if (ch in 'A'..'Z' || ch in 'a'..'z') {
                any = true
                col = col * 26 + (ch.uppercaseChar() - 'A' + 1)
            } else if (any) break
        }
        return if (any) col - 1 else null
    }

    fun colName(index: Int): String {
        var n = index + 1
        val sb = StringBuilder()
        while (n > 0) {
            val rem = (n - 1) % 26
            sb.insert(0, ('A' + rem))
            n = (n - 1) / 26
        }
        return sb.toString()
    }

    // ---------- PPTX ----------

    /** Returns one text block per slide, in slide order. */
    fun readPptx(bytes: ByteArray): List<String> {
        val entries = readZip(bytes)
        val slides = entries.keys.mapNotNull { path ->
            val m = Regex("ppt/slides/slide(\\d+)\\.xml").matchEntire(path) ?: return@mapNotNull null
            (m.groupValues[1].toIntOrNull() ?: 0) to path
        }.sortedBy { it.first }
        if (slides.isEmpty()) throw IllegalArgumentException("This PPTX file has no slides.")
        val out = mutableListOf<String>()
        for ((num, path) in slides) {
            val root = parseDom(entries[path] ?: continue) ?: continue
            val sb = StringBuilder()
            val paragraphs = root.getElementsByTagNameNS("*", "p")
            for (i in 0 until paragraphs.length) {
                val p = paragraphs.item(i) as? Element ?: continue
                val ts = p.getElementsByTagNameNS("http://schemas.openxmlformats.org/drawingml/2006/main", "t")
                val line = StringBuilder()
                for (j in 0 until ts.length) line.append(ts.item(j).textContent ?: "")
                if (line.isNotBlank()) sb.append(line).append('\n')
            }
            out.add("Slide $num\n" + sb.toString().trim().ifBlank { "(no text on this slide)" })
        }
        return out
    }

    // ---------- JSON ----------

    /** Pretty-prints JSON text. Returns null when the text is not valid JSON. */
    fun prettyJson(text: String): String? {
        val t = text.trim()
        if (t.isEmpty()) return null
        return try {
            if (t.startsWith("[")) JSONArray(t).toString(2) else JSONObject(t).toString(2)
        } catch (e: Exception) {
            null
        }
    }
}

/** Builds a table view model from rows for the viewer: header row + body rows. */
object SheetView {
    fun preview(rows: List<List<String>>, maxRows: Int = 200): Pair<List<String>, List<List<String>>> {
        if (rows.isEmpty()) return emptyList<String>() to emptyList()
        val width = rows.maxOfOrNull { it.size } ?: 0
        val header = (0 until width).map { i -> rows.first().getOrNull(i).orEmpty().ifBlank { SheetReader.colName(i) } }
        val body = rows.drop(1).take(maxRows).map { r -> (0 until width).map { i -> r.getOrNull(i).orEmpty() } }
        return header to body
    }
}
