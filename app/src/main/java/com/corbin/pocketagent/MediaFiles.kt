package com.corbin.pocketagent

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A parsed file as plain text for the model, with a short one-line summary for chat. */
data class ParsedMedia(val summary: String, val text: String)

/** Card info for a made file: kind, size and a short preview. */
data class FilePreview(val kind: String, val size: String, val preview: String)

/** Plain-text readers for JSON, YAML, XLSX, PPTX and CSV, shared by attachments, tools and the viewer. */
object DataReaders {
    fun summaryRows(sheets: List<Sheet>): String {
        val rows = sheets.sumOf { it.rows.size }
        return "Spreadsheet: ${sheets.size} sheet${if (sheets.size == 1) "" else "s"}, $rows row${if (rows == 1) "" else "s"}."
    }

    fun xlsx(bytes: ByteArray): ParsedMedia {
        val sheets = SheetReader.readXlsx(bytes)
        val text = sheets.joinToString("\n\n") { sh ->
            "Sheet: ${sh.name} (${SheetReader.dimensions(sh.rows)})\n" + SheetReader.toMarkdown(sh.rows, 60)
        }
        return ParsedMedia(summaryRows(sheets), text)
    }

    fun csv(fileName: String, text: String): ParsedMedia {
        val rows = SheetReader.normalizeTable(CsvBuilder.parseRows(text), 1000, 80)
        val cols = rows.maxOfOrNull { it.size } ?: 0
        val summary = "CSV: ${rows.size} row${if (rows.size == 1) "" else "s"} x $cols column${if (cols == 1) "" else "s"}."
        val body = rows.joinToString("\n") { r -> r.joinToString(",") { CsvBuilder.escapeField(it) } }
        return ParsedMedia(summary, body)
    }

    fun pptx(bytes: ByteArray): ParsedMedia {
        val slides = SheetReader.readPptx(bytes)
        val body = slides.joinToString("\n\n") { it }
        return ParsedMedia("Presentation: ${slides.size} slide${if (slides.size == 1) "" else "s"}.", "Slides: ${slides.size}\n\n$body")
    }

    /** JSON to plain key/value text. Returns null when the text is not valid JSON. */
    fun json(text: String): ParsedMedia? {
        val t = text.trim()
        if (t.isEmpty()) return null
        return try {
            val plain = StringBuilder()
            val summary: String
            if (t.startsWith("[")) {
                val arr = JSONArray(t)
                summary = "JSON: array of ${arr.length()} item${if (arr.length() == 1) "" else "s"}."
                for (i in 0 until arr.length()) plain.append("[$i] ").append(flatten(arr.get(i), "  ", 0)).append('\n')
            } else {
                val obj = JSONObject(t)
                summary = "JSON: ${obj.length()} top-level key${if (obj.length() == 1) "" else "s"} (${obj.keys().asSequence().take(6).joinToString(", ")})."
                plain.append(flatten(obj, "", 0))
            }
            ParsedMedia(summary, plain.toString().trim())
        } catch (e: Exception) {
            null
        }
    }

    private fun flatten(value: Any?, prefix: String, depth: Int): String {
        if (depth > 8) return "$prefix: ..."
        return when (value) {
            is JSONObject -> {
                val sb = StringBuilder()
                val keys = value.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val key = if (prefix.isEmpty()) k else "$prefix.$k"
                    val v = value.get(k)
                    if (v is JSONObject || v is JSONArray) sb.append(flatten(v, key, depth + 1)).append('\n')
                    else sb.append(key).append(": ").append(scalar(v)).append('\n')
                }
                sb.toString().trimEnd('\n')
            }
            is JSONArray -> {
                val sb = StringBuilder()
                for (i in 0 until value.length()) {
                    val v = value.get(i)
                    val key = "$prefix[$i]"
                    if (v is JSONObject || v is JSONArray) sb.append(flatten(v, key, depth + 1)).append('\n')
                    else sb.append(key).append(": ").append(scalar(v)).append('\n')
                }
                sb.toString().trimEnd('\n')
            }
            else -> "$prefix: ${scalar(value)}"
        }
    }

    private fun scalar(v: Any?): String = when (v) {
        null, JSONObject.NULL -> "null"
        is String -> v
        else -> v.toString()
    }

    /** YAML to plain dotted key/values with a small indentation reader. No external library. */
    fun yaml(text: String): ParsedMedia {
        val plain = StringBuilder()
        val keyCount = parseYaml(text, plain)
        val lines = text.lines().count { it.trim().isNotEmpty() && !it.trim().startsWith("#") }
        return ParsedMedia("YAML: $keyCount key${if (keyCount == 1) "" else "s"}, $lines line${if (lines == 1) "" else "s"}.", plain.toString().trim())
    }

    private fun parseYaml(text: String, out: StringBuilder): Int {
        val stack = mutableListOf<Pair<Int, String>>()
        var keys = 0
        var listIndex = 0
        for (raw in text.replace("\r\n", "\n").split('\n')) {
            val noComment = stripYamlComment(raw)
            val line = noComment.trimEnd()
            if (line.isBlank()) continue
            val indent = line.length - line.trimStart().length
            val t = line.trim()
            if (t == "---" || t == "...") continue
            while (stack.isNotEmpty() && stack.last().first >= indent) stack.removeAt(stack.lastIndex)
            if (t.startsWith("- ") || t == "-") {
                val body = t.removePrefix("-").trim()
                val base = stack.joinToString(".") { it.second }
                val idx = if (base.isEmpty()) listIndex++ else listIndex++
                val prefix = if (base.isEmpty()) "[$idx]" else "$base[$idx]"
                val colon = body.indexOf(':')
                if (colon > 0 && !body.startsWith("\"") && !body.startsWith("'")) {
                    val k = body.substring(0, colon).trim()
                    val v = body.substring(colon + 1).trim()
                    keys++
                    if (v.isEmpty()) { out.append("$prefix.$k:").append('\n'); stack.add(indent + 2 to k) }
                    else out.append("$prefix.$k: ${unquote(v)}").append('\n')
                } else if (body.isNotEmpty()) {
                    keys++
                    out.append("$prefix: ${unquote(body)}").append('\n')
                }
                continue
            }
            val colon = findYamlColon(t)
            if (colon <= 0) continue
            val k = t.substring(0, colon).trim()
            val v = t.substring(colon + 1).trim()
            val path = (stack.joinToString(".") { it.second } + "." + k).trimStart('.')
            keys++
            if (v.isEmpty()) {
                out.append("$path:").append('\n')
                stack.add(indent to k)
            } else {
                out.append("$path: ${unquote(v)}").append('\n')
                if (v == "|" || v == ">" || v == "|-" || v == ">-") stack.add(indent to k)
            }
        }
        return keys
    }

    private fun findYamlColon(t: String): Int {
        var quote: Char? = null
        for (i in t.indices) {
            val c = t[i]
            if (quote != null) { if (c == quote) quote = null; continue }
            if (c == '"' || c == '\'') { quote = c; continue }
            if (c == ':' && (i + 1 == t.length || t[i + 1].isWhitespace())) return i
        }
        return -1
    }

    private fun stripYamlComment(line: String): String {
        var quote: Char? = null
        for (i in line.indices) {
            val c = line[i]
            if (quote != null) { if (c == quote) quote = null; continue }
            if (c == '"' || c == '\'') { quote = c } else if (c == '#' && (i == 0 || line[i - 1].isWhitespace())) return line.substring(0, i)
        }
        return line
    }

    private fun unquote(v: String): String {
        val s = v.trim()
        if (s.length >= 2 && ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'")))) return s.substring(1, s.length - 1)
        return s
    }

    /** Reads any supported text data file from a path. */
    fun readFile(file: File): ParsedMedia {
        val ext = file.extension.lowercase(Locale.US)
        val bytes = file.readBytes()
        return when (ext) {
            "xlsx" -> xlsx(bytes)
            "pptx" -> pptx(bytes)
            "csv" -> csv(file.name, bytes.toString(Charsets.UTF_8))
            "json" -> json(bytes.toString(Charsets.UTF_8)) ?: ParsedMedia("JSON: could not parse this file.", bytes.toString(Charsets.UTF_8).take(12000))
            "yaml", "yml" -> yaml(bytes.toString(Charsets.UTF_8))
            else -> ParsedMedia("Text: ${bytes.size} bytes.", bytes.toString(Charsets.UTF_8).take(12000))
        }
    }

    fun summaryFor(name: String, bytes: ByteArray): Pair<String, String>? {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
        return try {
            when (ext) {
                "xlsx" -> xlsx(bytes).let { it.summary to it.text }
                "pptx" -> pptx(bytes).let { it.summary to it.text }
                "json" -> json(bytes.toString(Charsets.UTF_8))?.let { it.summary to it.text }
                "yaml", "yml" -> yaml(bytes.toString(Charsets.UTF_8)).let { it.summary to it.text }
                "csv" -> csv(name, bytes.toString(Charsets.UTF_8)).let { it.summary to it.text }
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }
}

/** Builds a real OOXML .xlsx (zip + XML, no heavy library). Plain text cells, bold header row, column widths. */
object XlsxWriter {
    fun build(sheetsIn: List<Sheet>): ByteArray {
        val source = sheetsIn.ifEmpty { listOf(Sheet("Sheet1", listOf(listOf(""), listOf("")))) }
        val sheets = source.mapIndexed { i, sh -> Sheet(sanitizeSheetName(sh.name, i), sh.rows) }
        val shared = LinkedHashMap<String, Int>()
        val sharedList = ArrayList<String>()
        fun sharedId(text: String): Int {
            shared[text]?.let { return it }
            val id = sharedList.size
            shared[text] = id
            sharedList.add(text)
            return id
        }
        val sheetXml = sheets.mapIndexed { idx, sh -> sheetXml(idx + 1, sh, ::sharedId) }
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            put(zip, "[Content_Types].xml", contentTypes(sheets.size))
            put(zip, "_rels/.rels", ROOT_RELS)
            put(zip, "xl/workbook.xml", workbookXml(sheets))
            put(zip, "xl/_rels/workbook.xml.rels", workbookRels(sheets.size))
            put(zip, "xl/styles.xml", STYLES)
            put(zip, "xl/sharedStrings.xml", sharedStringsXml(sharedList))
            sheetXml.forEachIndexed { i, xml -> put(zip, "xl/worksheets/sheet${i + 1}.xml", xml) }
        }
        return out.toByteArray()
    }

    fun sanitizeSheetName(raw: String, index: Int): String {
        val cleaned = raw.trim().replace(Regex("[\\[\\]:*?/\\\\]"), " ").trim().take(31)
        return cleaned.ifBlank { "Sheet${index + 1}" }
    }

    private fun put(zip: ZipOutputStream, name: String, text: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(text.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun colWidths(rows: List<List<String>>): List<Int> {
        val width = rows.maxOfOrNull { it.size } ?: 0
        return (0 until width).map { c ->
            val longest = rows.maxOfOrNull { r -> (r.getOrNull(c) ?: "").length } ?: 0
            (longest + 2).coerceIn(10, 50)
        }
    }

    private fun sheetXml(index: Int, sh: Sheet, sharedId: (String) -> Int): String {
        val rows = sh.rows
        val width = rows.maxOfOrNull { it.size } ?: 0
        val cols = colWidths(rows)
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
        sb.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">")
        val lastCol = if (width > 0) SheetReader.colName(width - 1) else "A"
        sb.append("<dimension ref=\"A1:$lastCol${rows.size.coerceAtLeast(1)}\"/>")
        sb.append("<sheetViews><sheetView workbookViewId=\"0\"/></sheetViews>")
        sb.append("<sheetFormatPr defaultRowHeight=\"15\"/>")
        if (cols.isNotEmpty()) {
            sb.append("<cols>")
            cols.forEachIndexed { i, w -> sb.append("<col min=\"${i + 1}\" max=\"${i + 1}\" width=\"$w\" customWidth=\"1\"/>") }
            sb.append("</cols>")
        }
        sb.append("<sheetData>")
        rows.forEachIndexed { r, row ->
            sb.append("<row r=\"${r + 1}\">")
            row.forEachIndexed { c, value ->
                val ref = SheetReader.colName(c) + (r + 1)
                val style = if (r == 0) " s=\"1\"" else ""
                if (value.isEmpty()) {
                    if (r == 0) sb.append("<c r=\"$ref\"$style/>")
                } else if (isPlainNumber(value)) {
                    sb.append("<c r=\"$ref\"$style><v>$value</v></c>")
                } else {
                    sb.append("<c r=\"$ref\" t=\"s\"$style><v>${sharedId(value)}</v></c>")
                }
            }
            sb.append("</row>")
        }
        sb.append("</sheetData></worksheet>")
        return sb.toString()
    }

    private fun isPlainNumber(v: String): Boolean =
        Regex("^-?\\d{1,15}(\\.\\d+)?$").matches(v) && !(v.length > 1 && v.startsWith("0") && !v.startsWith("0.")) && !v.startsWith("-0")

    private fun sharedStringsXml(list: List<String>): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
        sb.append("<sst xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" count=\"${list.size}\" uniqueCount=\"${list.size}\">")
        for (s in list) sb.append("<si><t xml:space=\"preserve\">").append(DocxBuilder.escapeXml(s)).append("</t></si>")
        sb.append("</sst>")
        return sb.toString()
    }

    private fun workbookXml(sheets: List<Sheet>): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
        sb.append("<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">")
        sb.append("<bookViews><workbookView xWindow=\"0\" yWindow=\"0\" windowWidth=\"24000\" windowHeight=\"12000\"/></bookViews>")
        sb.append("<sheets>")
        sheets.forEachIndexed { i, sh ->
            sb.append("<sheet name=\"").append(DocxBuilder.escapeXml(sh.name)).append("\" sheetId=\"${i + 1}\" r:id=\"rId${i + 1}\"/>")
        }
        sb.append("</sheets></workbook>")
        return sb.toString()
    }

    private fun workbookRels(count: Int): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
        sb.append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">")
        for (i in 1..count) {
            sb.append("<Relationship Id=\"rId$i\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet$i.xml\"/>")
        }
        sb.append("<Relationship Id=\"rId${count + 1}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>")
        sb.append("<Relationship Id=\"rId${count + 2}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/sharedStrings\" Target=\"sharedStrings.xml\"/>")
        sb.append("</Relationships>")
        return sb.toString()
    }

    private fun contentTypes(sheetCount: Int): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
        sb.append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
        sb.append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
        sb.append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
        sb.append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>")
        for (i in 1..sheetCount) {
            sb.append("<Override PartName=\"/xl/worksheets/sheet$i.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>")
        }
        sb.append("<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>")
        sb.append("<Override PartName=\"/xl/sharedStrings.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sharedStrings+xml\"/>")
        sb.append("</Types>")
        return sb.toString()
    }

    private const val ROOT_RELS = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
        "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
        "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>" +
        "</Relationships>"

    private const val STYLES = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
        "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" +
        "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>" +
        "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>" +
        "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>" +
        "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
        "<cellXfs count=\"2\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>" +
        "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/></cellXfs>" +
        "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>" +
        "</styleSheet>"
}

data class SlideSpec(val title: String, val body: String)

/** Turns plain content into sheets for XLSX: JSON rows/objects, a JSON {sheets:[...]} object, or CSV text. */
object TableInput {
    fun sheetsFrom(content: String, fallbackName: String = "Sheet1"): List<Sheet> {
        val t = content.trim()
        if (t.isEmpty()) return listOf(Sheet(fallbackName, listOf(listOf(""))))
        if (t.startsWith("{")) {
            runCatching {
                val o = JSONObject(t)
                val arr = o.optJSONArray("sheets")
                if (arr != null) {
                    val out = mutableListOf<Sheet>()
                    for (i in 0 until arr.length()) {
                        val sh = arr.optJSONObject(i) ?: continue
                        val name = sh.optString("name", "Sheet${i + 1}")
                        val rows = rowsFromArray(sh.optJSONArray("rows"))
                        if (rows.isNotEmpty()) out.add(Sheet(name, rows))
                    }
                    if (out.isNotEmpty()) return out
                }
            }
        }
        if (t.startsWith("[")) {
            runCatching {
                val arr = JSONArray(t)
                val rows = rowsFromArray(arr)
                if (rows.isNotEmpty()) return listOf(Sheet(fallbackName, rows))
            }
        }
        val rows = CsvBuilder.parseRows(t).filter { r -> r.any { it.isNotBlank() } }
        return listOf(Sheet(fallbackName, if (rows.isEmpty()) listOf(listOf("")) else rows))
    }

    private fun rowsFromArray(arr: JSONArray?): List<List<String>> {
        if (arr == null) return emptyList()
        val out = mutableListOf<List<String>>()
        if (arr.length() > 0 && arr.opt(0) is JSONObject) {
            val keys = LinkedHashSet<String>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val it = o.keys()
                while (it.hasNext()) keys.add(it.next())
            }
            val ks = keys.sorted()
            out.add(ks)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(ks.map { k -> cell(o.opt(k)) })
            }
            return out
        }
        for (i in 0 until arr.length()) {
            val row = arr.optJSONArray(i)
            if (row != null) out.add((0 until row.length()).map { cell(row.opt(it)) })
            else if (arr.opt(i) !is JSONObject) out.add(listOf(cell(arr.opt(i))))
        }
        return out
    }

    private fun cell(v: Any?): String = when (v) {
        null, JSONObject.NULL -> ""
        else -> v.toString()
    }
}

/** Splits plain content into slides: lines starting "# " or "---" start a new slide; other lines go to the body. */
object Slides {
    fun parse(content: String, fallbackTitle: String): List<SlideSpec> {
        val out = mutableListOf<SlideSpec>()
        var title = ""
        val body = StringBuilder()
        fun flush() {
            if (title.isNotBlank() || body.isNotBlank()) out.add(SlideSpec(title.trim().ifBlank { fallbackTitle.trim().ifBlank { "Slide" } }, body.toString().trim()))
            title = ""
            body.setLength(0)
        }
        for (raw in content.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
            val line = raw.trimEnd()
            val t = line.trim()
            if (t == "---") { flush(); continue }
            if (t.startsWith("# ")) {
                flush()
                title = t.removePrefix("# ").trim()
                continue
            }
            if (t.startsWith("## ") && title.isBlank() && body.isBlank()) {
                title = t.removePrefix("## ").trim()
                continue
            }
            if (title.isBlank() && body.isBlank() && t.isNotEmpty()) {
                title = t.removePrefix("- ").trim()
                continue
            }
            if (t.isNotEmpty()) { if (body.isNotEmpty()) body.append('\n'); body.append(t.removePrefix("- ").trim()) }
        }
        flush()
        if (out.isEmpty()) out.add(SlideSpec(fallbackTitle.trim().ifBlank { "Slide 1" }, ""))
        return out
    }
}

/** Builds a real OOXML .pptx (zip + XML). One slide title and plain body text per slide. */
object PptxWriter {
    fun build(title: String, slidesIn: List<SlideSpec>): ByteArray {
        val slides = slidesIn.ifEmpty { listOf(SlideSpec(title.ifBlank { "Slide 1" }, "")) }
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            put(zip, "[Content_Types].xml", contentTypes(slides.size))
            put(zip, "_rels/.rels", ROOT_RELS)
            put(zip, "ppt/presentation.xml", presentationXml(slides.size))
            put(zip, "ppt/_rels/presentation.xml.rels", presentationRels(slides.size))
            put(zip, "ppt/slideMasters/slideMaster1.xml", MASTER)
            put(zip, "ppt/slideMasters/_rels/slideMaster1.xml.rels", MASTER_RELS)
            put(zip, "ppt/slideLayouts/slideLayout1.xml", LAYOUT)
            put(zip, "ppt/slideLayouts/_rels/slideLayout1.xml.rels", LAYOUT_RELS)
            put(zip, "ppt/theme/theme1.xml", THEME)
            slides.forEachIndexed { i, s ->
                put(zip, "ppt/slides/slide${i + 1}.xml", slideXml(s))
                put(zip, "ppt/slides/_rels/slide${i + 1}.xml.rels", SLIDE_RELS)
            }
        }
        return out.toByteArray()
    }

    private fun put(zip: ZipOutputStream, name: String, text: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(text.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun runXml(text: String, size: Int, bold: Boolean): String {
        val sb = StringBuilder()
        for (line in text.replace("\r", "").split('\n')) {
            sb.append("<a:p><a:r><a:rPr lang=\"en-US\" sz=\"$size\"")
            if (bold) sb.append(" b=\"1\"")
            sb.append(" dirty=\"0\"/><a:t>").append(DocxBuilder.escapeXml(line)).append("</a:t></a:r></a:p>")
        }
        return sb.toString()
    }

    private fun shape(id: Int, name: String, x: Int, y: Int, cx: Int, cy: Int, text: String, size: Int, bold: Boolean): String {
        val sb = StringBuilder()
        sb.append("<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"$name\"/><p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr>")
        sb.append("<p:spPr><a:xfrm><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm>")
        sb.append("<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom><a:noFill/></p:spPr>")
        sb.append("<p:txBody><a:bodyPr wrap=\"square\" lIns=\"91440\" tIns=\"45720\" rIns=\"91440\" bIns=\"45720\" anchor=\"t\"><a:normAutofit/></a:bodyPr><a:lstStyle/>")
        sb.append(runXml(text, size, bold))
        sb.append("</p:txBody></p:sp>")
        return sb.toString()
    }

    private fun slideXml(s: SlideSpec): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
        sb.append("<p:sld xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\">")
        sb.append("<p:cSld><p:spTree>")
        sb.append("<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>")
        sb.append("<p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>")
        sb.append(shape(2, "Title 1", 685800, 457200, 7772400, 1143000, s.title, 3200, true))
        if (s.body.isNotBlank()) sb.append(shape(3, "Content", 685800, 1752600, 7772400, 3962400, s.body.take(2000), 1800, false))
        sb.append("</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>")
        return sb.toString()
    }

    private fun contentTypes(count: Int): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
        sb.append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
        sb.append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
        sb.append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
        sb.append("<Override PartName=\"/ppt/presentation.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml\"/>")
        sb.append("<Override PartName=\"/ppt/slideMasters/slideMaster1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml\"/>")
        sb.append("<Override PartName=\"/ppt/slideLayouts/slideLayout1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml\"/>")
        sb.append("<Override PartName=\"/ppt/theme/theme1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.theme+xml\"/>")
        for (i in 1..count) sb.append("<Override PartName=\"/ppt/slides/slide$i.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>")
        sb.append("</Types>")
        return sb.toString()
    }

    private fun presentationXml(count: Int): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
        sb.append("<p:presentation xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\" saveSubsetFonts=\"1\">")
        sb.append("<p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rId1\"/></p:sldMasterIdLst>")
        sb.append("<p:sldIdLst>")
        for (i in 1..count) sb.append("<p:sldId id=\"${255 + i}\" r:id=\"rId${i + 1}\"/>")
        sb.append("</p:sldIdLst>")
        sb.append("<p:sldSz cx=\"9144000\" cy=\"6858000\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/>")
        sb.append("</p:presentation>")
        return sb.toString()
    }

    private fun presentationRels(count: Int): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
        sb.append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">")
        sb.append("<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster\" Target=\"slideMasters/slideMaster1.xml\"/>")
        for (i in 1..count) sb.append("<Relationship Id=\"rId${i + 1}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide\" Target=\"slides/slide$i.xml\"/>")
        sb.append("</Relationships>")
        return sb.toString()
    }

    private const val ROOT_RELS = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
        "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
        "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"ppt/presentation.xml\"/>" +
        "</Relationships>"

    private const val MASTER_RELS = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
        "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
        "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/>" +
        "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme\" Target=\"../theme/theme1.xml\"/>" +
        "</Relationships>"

    private const val LAYOUT_RELS = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
        "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
        "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster\" Target=\"../slideMasters/slideMaster1.xml\"/>" +
        "</Relationships>"

    private const val SLIDE_RELS = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
        "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
        "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/>" +
        "</Relationships>"

    private const val MASTER = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
        "<p:sldMaster xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\">" +
        "<p:cSld><p:bg><p:bgRef idx=\"1001\"><a:schemeClr val=\"bg1\"/></p:bgRef></p:bg><p:spTree>" +
        "<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>" +
        "<p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>" +
        "</p:spTree></p:cSld>" +
        "<p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\" accent4=\"accent4\" accent5=\"accent5\" accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/>" +
        "<p:sldLayoutIdLst><p:sldLayoutId id=\"2147483649\" r:id=\"rId1\"/></p:sldLayoutIdLst>" +
        "</p:sldMaster>"

    private const val LAYOUT = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
        "<p:sldLayout xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\" type=\"blank\" preserve=\"1\">" +
        "<p:cSld name=\"Blank\"><p:spTree>" +
        "<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>" +
        "<p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>" +
        "</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>"

    private const val THEME = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
        "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" name=\"Office Theme\">" +
        "<a:themeElements>" +
        "<a:clrScheme name=\"Office\">" +
        "<a:dk1><a:sysClr val=\"windowText\" lastClr=\"000000\"/></a:dk1><a:lt1><a:sysClr val=\"window\" lastClr=\"FFFFFF\"/></a:lt1>" +
        "<a:dk2><a:srgbClr val=\"1F497D\"/></a:dk2><a:lt2><a:srgbClr val=\"EEECE1\"/></a:lt2>" +
        "<a:accent1><a:srgbClr val=\"4F81BD\"/></a:accent1><a:accent2><a:srgbClr val=\"C0504D\"/></a:accent2>" +
        "<a:accent3><a:srgbClr val=\"9BBB59\"/></a:accent3><a:accent4><a:srgbClr val=\"8064A2\"/></a:accent4>" +
        "<a:accent5><a:srgbClr val=\"4BACC6\"/></a:accent5><a:accent6><a:srgbClr val=\"F79646\"/></a:accent6>" +
        "<a:hlink><a:srgbClr val=\"0000FF\"/></a:hlink><a:folHlink><a:srgbClr val=\"800080\"/></a:folHlink>" +
        "</a:clrScheme>" +
        "<a:fontScheme name=\"Office\">" +
        "<a:majorFont><a:latin typeface=\"Calibri\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/></a:majorFont>" +
        "<a:minorFont><a:latin typeface=\"Calibri\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/></a:minorFont>" +
        "</a:fontScheme>" +
        "<a:fmtScheme name=\"Office\">" +
        "<a:fillStyleLst><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:fillStyleLst>" +
        "<a:lnStyleLst><a:ln w=\"9525\" cap=\"flat\" cmpd=\"sng\" algn=\"ctr\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:prstDash val=\"solid\"/></a:ln>" +
        "<a:ln w=\"25400\" cap=\"flat\" cmpd=\"sng\" algn=\"ctr\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:prstDash val=\"solid\"/></a:ln>" +
        "<a:ln w=\"38100\" cap=\"flat\" cmpd=\"sng\" algn=\"ctr\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:prstDash val=\"solid\"/></a:ln></a:lnStyleLst>" +
        "<a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst>" +
        "<a:bgFillStyleLst><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:bgFillStyleLst>" +
        "</a:fmtScheme></a:themeElements><a:objectDefaults/><a:extraClrSchemeLst/></a:theme>"
}

/** File card info and the plain "not supported" lines for media types. */
object MediaRules {
    const val AUDIO_LINE = "Audio files are not supported yet."
    const val VIDEO_LINE = "Video files are not supported yet."

    fun isAudio(name: String, mime: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
        return mime.startsWith("audio/") || ext in setOf("mp3", "wav", "m4a", "aac", "ogg", "opus", "flac", "amr", "3gp")
    }

    fun isVideo(name: String, mime: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
        return mime.startsWith("video/") || ext in setOf("mp4", "mkv", "mov", "avi", "webm", "3g2", "m4v")
    }

    fun sizeLabel(bytes: Long): String = when {
        bytes < 1024L -> "$bytes bytes"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }

    fun kindLabel(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
        return when (ext) {
            "xlsx" -> "XLSX spreadsheet"
            "pptx" -> "PPTX presentation"
            "csv" -> "CSV table"
            "json" -> "JSON data"
            "yaml", "yml" -> "YAML data"
            "pdf" -> "PDF document"
            "docx" -> "DOCX document"
            "md", "markdown" -> "Markdown document"
            "txt" -> "Text file"
            "png", "jpg", "jpeg", "webp", "gif", "bmp" -> "Image"
            "" -> "File"
            else -> "${ext.uppercase(Locale.US)} file"
        }
    }

    /** Kind, size and a short preview for a file card. Never throws. */
    fun previewFor(file: File): FilePreview {
        val kind = kindLabel(file.name)
        val size = sizeLabel(file.length())
        val ext = file.extension.lowercase(Locale.US)
        val preview = try {
            when (ext) {
                "xlsx" -> {
                    val sheets = SheetReader.readXlsx(file.readBytes())
                    val first = sheets.firstOrNull()
                    val rows = first?.rows.orEmpty()
                    val head = rows.firstOrNull()?.filter { it.isNotBlank() }?.take(4)?.joinToString(" | ").orEmpty()
                    DataReaders.summaryRows(sheets) + (if (head.isNotBlank()) " First row: $head" else "")
                }
                "pptx" -> {
                    val slides = SheetReader.readPptx(file.readBytes())
                    val firstTitle = slides.firstOrNull()?.lineSequence()?.drop(1)?.firstOrNull()?.trim().orEmpty().ifBlank { slides.firstOrNull()?.lineSequence()?.firstOrNull().orEmpty() }
                    "Presentation: ${slides.size} slide${if (slides.size == 1) "" else "s"}. First slide: ${firstTitle.take(60)}"
                }
                "csv", "tsv" -> {
                    val lines = file.readLines(Charsets.UTF_8).filter { it.isNotBlank() }
                    val cols = lines.firstOrNull()?.let { CsvBuilder.parseRows(it).firstOrNull()?.size } ?: 0
                    "CSV: ${lines.size} rows x $cols columns. First row: ${lines.firstOrNull().orEmpty().take(60)}"
                }
                "json" -> {
                    val raw = file.readBytes().toString(Charsets.UTF_8)
                    DataReaders.json(raw)?.summary ?: "JSON data"
                }
                "yaml", "yml" -> DataReaders.yaml(file.readBytes().toString(Charsets.UTF_8)).summary
                "pdf" -> "PDF document, ${file.length()} bytes"
                "docx" -> "DOCX document, ${file.length()} bytes"
                "md", "markdown", "txt" -> file.readBytes().toString(Charsets.UTF_8).take(80).replace(Regex("\\s+"), " ").trim()
                else -> ""
            }
        } catch (e: Exception) { "" }
        return FilePreview(kind, size, preview)
    }
}
