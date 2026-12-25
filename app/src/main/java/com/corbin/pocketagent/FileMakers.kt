package com.corbin.pocketagent

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Rules for files Fixer makes. Pure values, so unit tests can check them. */
object FileRules {
    const val MAX_FILE_BYTES = 2L * 1024L * 1024L

    val FORMATS = setOf("pdf", "docx", "csv", "txt", "md", "xlsx", "pptx")

    fun normalizeFormat(raw: String): String? {
        val f = raw.trim().lowercase(Locale.US).trimStart('.')
        return when (f) {
            "pdf" -> "pdf"
            "docx" -> "docx"
            "csv" -> "csv"
            "txt", "text" -> "txt"
            "md", "markdown" -> "md"
            "xlsx", "excel", "spreadsheet" -> "xlsx"
            "pptx", "powerpoint", "slides" -> "pptx"
            else -> null
        }
    }

    fun extension(format: String): String = when (format) {
        "markdown" -> "md"
        else -> format
    }

    fun mime(format: String): String = when (format) {
        "pdf" -> "application/pdf"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "csv" -> "text/csv"
        "md" -> "text/markdown"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        else -> "text/plain"
    }

    fun tooLargeMessage(name: String = "That file"): String =
        "Error: $name is too large. Files are capped at 2 MB each."

    /** Makes a safe file name with the format extension, keeping no path separators. */
    fun fileNameFor(rawName: String, format: String): String? {
        val clean = FileStore.sanitizeForFile(rawName) ?: return null
        val ext = extension(format)
        val dot = clean.lastIndexOf('.')
        val currentExt = if (dot > 0) clean.substring(dot + 1).lowercase(Locale.US) else ""
        val recognized = setOf("pdf", "docx", "csv", "txt", "md", "markdown", "text", "log", "json", "xlsx", "pptx", "yaml", "yml")
        val base = if (dot > 0 && currentExt in recognized) clean.substring(0, dot) else clean
        if (base.isBlank()) return null
        return "$base.$ext"
    }
}

/** One inline run of text. Bold runs come from **like this** in the content. */
data class TextSpan(val text: String, val bold: Boolean = false)

enum class BlockKind { TITLE, HEADING, BULLET, PARAGRAPH }

data class DocBlock(val kind: BlockKind, val spans: List<TextSpan>)

/** Reads simple Markdown-like content used by both PDF and DOCX makers. */
object MarkdownDoc {
    fun parse(content: String, fallbackTitle: String): List<DocBlock> {
        val out = mutableListOf<DocBlock>()
        val lines = content.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        var firstContentLine = true
        var titleUsed = false
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val isFirst = firstContentLine
            firstContentLine = false
            when {
                line.startsWith("# ") && !titleUsed -> {
                    titleUsed = true
                    out.add(DocBlock(BlockKind.TITLE, spans(line.removePrefix("# ").trim())))
                }
                line.startsWith("## ") -> out.add(DocBlock(BlockKind.HEADING, spans(line.removePrefix("## ").trim())))
                line.startsWith("# ") -> out.add(DocBlock(BlockKind.HEADING, spans(line.removePrefix("# ").trim())))
                line.startsWith("- ") || line.startsWith("* ") ->
                    out.add(DocBlock(BlockKind.BULLET, spans(line.substring(2).trim())))
                else -> out.add(DocBlock(BlockKind.PARAGRAPH, spans(line)))
            }
            if (isFirst && out.last().kind != BlockKind.TITLE && !titleUsed) {
                // A later "# " line is a heading; the fallback title is added after the loop.
            }
        }
        if (!titleUsed) {
            val title = fallbackTitle.trim().ifBlank { "Untitled" }
            out.add(0, DocBlock(BlockKind.TITLE, listOf(TextSpan(title))))
        }
        return out
    }

    /** Splits **bold** spans from plain text. Unmatched ** stays as plain text. */
    fun spans(line: String): List<TextSpan> {
        if (line.isEmpty()) return emptyList()
        if (!line.contains("**")) return listOf(TextSpan(line, false))
        val markers = mutableListOf<Int>()
        var search = line.indexOf("**")
        while (search >= 0) {
            markers.add(search)
            search = line.indexOf("**", search + 2)
        }
        // An odd number of markers means one is literal. Treat the first as plain text.
        if (markers.size % 2 == 1) markers.removeAt(0)
        if (markers.size < 2) return listOf(TextSpan(line, false))
        val out = mutableListOf<TextSpan>()
        var pos = 0
        var m = 0
        while (m + 1 < markers.size) {
            val open = markers[m]
            val close = markers[m + 1]
            if (open > pos) out.add(TextSpan(line.substring(pos, open), false))
            val boldText = line.substring(open + 2, close)
            if (boldText.isNotEmpty()) out.add(TextSpan(boldText, true))
            pos = close + 2
            m += 2
        }
        if (pos < line.length) out.add(TextSpan(line.substring(pos), false))
        return out
    }
}

/** Pure PDF layout and wrapping so page breaks and line fits can be unit tested without Android. */
object PdfLayout {
    const val PAGE_WIDTH = 595f
    const val PAGE_HEIGHT = 842f
    const val MARGIN_LEFT = 48f
    const val MARGIN_RIGHT = 48f
    const val MARGIN_TOP = 54f
    const val MARGIN_BOTTOM = 58f
    const val CONTENT_BOTTOM = PAGE_HEIGHT - MARGIN_BOTTOM
    const val FOOTER_BASELINE = PAGE_HEIGHT - 26f
    const val TITLE_SIZE = 22f
    const val HEADING_SIZE = 15f
    const val BODY_SIZE = 11f
    const val BULLET_INDENT = 14f

    data class PlacedSpan(val text: String, val bold: Boolean, val x: Float, val baseline: Float, val size: Float)
    data class PlacedLine(val spans: List<PlacedSpan>, val size: Float, val kind: BlockKind, val lineHeight: Float)
    data class Page(val lines: List<PlacedLine>)

    fun sizeFor(kind: BlockKind): Float = when (kind) {
        BlockKind.TITLE -> TITLE_SIZE
        BlockKind.HEADING -> HEADING_SIZE
        BlockKind.BULLET, BlockKind.PARAGRAPH -> BODY_SIZE
    }

    fun lineHeightFor(kind: BlockKind): Float = sizeFor(kind) * 1.45f

    fun spacingBefore(kind: BlockKind): Float = when (kind) {
        BlockKind.TITLE -> 0f
        BlockKind.HEADING -> 10f
        BlockKind.BULLET, BlockKind.PARAGRAPH -> 0f
    }

    fun spacingAfter(kind: BlockKind): Float = when (kind) {
        BlockKind.TITLE -> 16f
        BlockKind.HEADING -> 7f
        BlockKind.BULLET -> 3f
        BlockKind.PARAGRAPH -> 7f
    }

    fun contentWidth(): Float = PAGE_WIDTH - MARGIN_LEFT - MARGIN_RIGHT

    /** Splits one block into wrapped lines using the caller's real text measurer. */
    fun wrapBlock(
        spans: List<TextSpan>,
        kind: BlockKind,
        measure: (String, Boolean, Float) -> Float
    ): List<List<TextSpan>> {
        val size = sizeFor(kind)
        val maxWidth = contentWidth() - if (kind == BlockKind.BULLET) BULLET_INDENT else 0f
        val tokens = mutableListOf<TextSpan>()
        for (span in spans) {
            val parts = Regex("\\s+|\\S+").findAll(span.text).map { it.value }
            for (part in parts) {
                if (part.isBlank()) {
                    tokens.add(TextSpan(" ", span.bold))
                } else if (measure(part, span.bold, size) > maxWidth) {
                    for (piece in breakLongWord(part, span.bold, size, maxWidth, measure)) {
                        tokens.add(TextSpan(piece, span.bold))
                    }
                } else {
                    tokens.add(TextSpan(part, span.bold))
                }
            }
        }
        val lines = mutableListOf<MutableList<TextSpan>>()
        var current = mutableListOf<TextSpan>()
        var currentWidth = 0f

        fun append(tok: TextSpan, w: Float) {
            if (current.isNotEmpty() && current.last().bold == tok.bold) {
                val last = current.removeAt(current.lastIndex)
                current.add(TextSpan(last.text + tok.text, tok.bold))
            } else {
                current.add(tok)
            }
            currentWidth += w
        }

        fun flush() {
            if (current.isNotEmpty()) {
                val last = current.removeAt(current.lastIndex)
                val trimmed = TextSpan(last.text.trimEnd(' '), last.bold)
                if (trimmed.text.isNotEmpty()) current.add(trimmed)
                if (current.isNotEmpty()) lines.add(current)
            }
            current = mutableListOf()
            currentWidth = 0f
        }

        for (tok in tokens) {
            val w = measure(tok.text, tok.bold, size)
            if (tok.text == " ") {
                if (current.isNotEmpty()) append(tok, w)
                continue
            }
            if (current.isNotEmpty() && currentWidth + w > maxWidth + 0.01f) flush()
            append(tok, w)
        }
        flush()
        if (lines.isEmpty()) lines.add(mutableListOf())
        return lines
    }

    private fun breakLongWord(
        word: String,
        bold: Boolean,
        size: Float,
        maxWidth: Float,
        measure: (String, Boolean, Float) -> Float
    ): List<String> {
        val out = mutableListOf<String>()
        var start = 0
        while (start < word.length) {
            var end = start + 1
            while (end <= word.length && measure(word.substring(start, end), bold, size) <= maxWidth) end++
            end = (end - 1).coerceAtLeast(start + 1)
            out.add(word.substring(start, end))
            start = end
        }
        return out
    }

    /** Places wrapped lines on A4 pages. It never places a line below the content bottom margin. */
    fun layout(
        blocks: List<DocBlock>,
        measure: (String, Boolean, Float) -> Float
    ): List<Page> {
        val pages = mutableListOf<MutableList<PlacedLine>>()
        var page = mutableListOf<PlacedLine>()
        var cursor = MARGIN_TOP
        var hasPrevious = false

        fun finishPage() {
            if (page.isNotEmpty()) {
                pages.add(page)
                page = mutableListOf()
            }
            cursor = MARGIN_TOP
        }

        for (block in blocks) {
            val size = sizeFor(block.kind)
            val lineHeight = lineHeightFor(block.kind)
            val wrapped = wrapBlock(block.spans, block.kind, measure)
            if (hasPrevious && page.isNotEmpty()) {
                val before = spacingBefore(block.kind)
                if (cursor + before + lineHeight <= CONTENT_BOTTOM) cursor += before
            }
            for (lineSpans in wrapped) {
                if (page.isNotEmpty() && cursor + lineHeight > CONTENT_BOTTOM + 0.01f) finishPage()
                val baseline = cursor + size
                val placed = mutableListOf<PlacedSpan>()
                val textX = MARGIN_LEFT + if (block.kind == BlockKind.BULLET) BULLET_INDENT else 0f
                if (block.kind == BlockKind.BULLET) {
                    placed.add(PlacedSpan("\u2022", false, MARGIN_LEFT, baseline, size))
                }
                var x = textX
                for (span in lineSpans) {
                    if (span.text.isEmpty()) continue
                    val w = measure(span.text, span.bold, size)
                    val maxRight = PAGE_WIDTH - MARGIN_RIGHT
                    if (x + w > maxRight + 0.5f) {
                        // Should not happen after wrapping, but never draw text off the page.
                        continue
                    }
                    placed.add(PlacedSpan(span.text, span.bold, x, baseline, size))
                    x += w
                }
                page.add(PlacedLine(placed, size, block.kind, lineHeight))
                cursor += lineHeight
            }
            if (page.isNotEmpty()) cursor += spacingAfter(block.kind)
            hasPrevious = true
        }
        if (page.isNotEmpty() || pages.isEmpty()) pages.add(page)
        return pages.map { Page(it) }
    }

    fun fitsOnPage(y: Float, height: Float): Boolean = y + height <= CONTENT_BOTTOM + 0.01f
}

/** Real Android PDF writer. Uses PdfDocument, A4 pages, measured wrapping and page numbers. */
object PdfMaker {
    fun build(content: String, fallbackTitle: String): ByteArray {
        val blocks = MarkdownDoc.parse(content, fallbackTitle)
        val measurePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val measure: (String, Boolean, Float) -> Float = { text, bold, size ->
            measurePaint.textSize = size
            measurePaint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            measurePaint.measureText(text)
        }
        val pages = PdfLayout.layout(blocks, measure)
        val document = PdfDocument()
        try {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            for ((index, pageLayout) in pages.withIndex()) {
                val info = PdfDocument.PageInfo.Builder(
                    PdfLayout.PAGE_WIDTH.toInt(),
                    PdfLayout.PAGE_HEIGHT.toInt(),
                    index + 1
                ).create()
                val page = document.startPage(info)
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)
                for (line in pageLayout.lines) {
                    val color = when (line.kind) {
                        BlockKind.TITLE -> 0xFF0B2447.toInt()
                        BlockKind.HEADING -> 0xFF1F3A68.toInt()
                        else -> 0xFF111111.toInt()
                    }
                    for (span in line.spans) {
                        paint.textSize = span.size
                        paint.typeface = if (span.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                        paint.color = color
                        paint.textAlign = Paint.Align.LEFT
                        canvas.drawText(span.text, span.x, span.baseline, paint)
                    }
                }
                paint.textSize = 9f
                paint.typeface = Typeface.DEFAULT
                paint.color = 0xFF555555.toInt()
                paint.textAlign = Paint.Align.CENTER
                canvas.drawText(
                    "Page ${index + 1} of ${pages.size}",
                    PdfLayout.PAGE_WIDTH / 2f,
                    PdfLayout.FOOTER_BASELINE,
                    paint
                )
                document.finishPage(page)
            }
            val out = ByteArrayOutputStream()
            document.writeTo(out)
            return out.toByteArray()
        } finally {
            document.close()
        }
    }
}

/** Builds a real OOXML .docx zip that opens in Word, Google Docs and LibreOffice. */
object DocxBuilder {
    fun build(content: String, fallbackTitle: String): ByteArray {
        val blocks = MarkdownDoc.parse(content, fallbackTitle)
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            put(zip, "[Content_Types].xml", CONTENT_TYPES)
            put(zip, "_rels/.rels", ROOT_RELS)
            put(zip, "word/document.xml", documentXml(blocks))
            put(zip, "word/styles.xml", STYLES)
            put(zip, "word/numbering.xml", NUMBERING)
            put(zip, "word/_rels/document.xml.rels", DOCUMENT_RELS)
        }
        return out.toByteArray()
    }

    private fun put(zip: ZipOutputStream, name: String, text: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(text.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    fun documentXml(blocks: List<DocBlock>): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
        sb.append("<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><w:body>")
        for (block in blocks) {
            val style = when (block.kind) {
                BlockKind.TITLE -> "Title"
                BlockKind.HEADING -> "Heading1"
                BlockKind.BULLET -> "ListBullet"
                BlockKind.PARAGRAPH -> "Normal"
            }
            sb.append("<w:p><w:pPr><w:pStyle w:val=\"$style\"/>")
            if (block.kind == BlockKind.BULLET) {
                sb.append("<w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"1\"/></w:numPr>")
            }
            sb.append("</w:pPr>")
            for (span in block.spans) {
                if (span.text.isEmpty()) continue
                sb.append("<w:r>")
                if (span.bold) sb.append("<w:rPr><w:b/></w:rPr>")
                sb.append("<w:t xml:space=\"preserve\">").append(escapeXml(span.text)).append("</w:t></w:r>")
            }
            sb.append("</w:p>")
        }
        sb.append("<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/></w:sectPr>")
        sb.append("</w:body></w:document>")
        return sb.toString()
    }

    fun escapeXml(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                else -> if (ch == '\t' || ch == '\n' || ch == '\r' || ch.code >= 0x20) sb.append(ch)
            }
        }
        return sb.toString()
    }

    private const val CONTENT_TYPES = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
        "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
        "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
        "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
        "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
        "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>" +
        "<Override PartName=\"/word/numbering.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml\"/>" +
        "</Types>"

    private const val ROOT_RELS = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
        "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
        "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>" +
        "</Relationships>"

    private const val DOCUMENT_RELS = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
        "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
        "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>" +
        "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering\" Target=\"numbering.xml\"/>" +
        "</Relationships>"

    private const val STYLES = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
        "<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
        "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:cs=\"Calibri\"/><w:sz w:val=\"22\"/><w:szCs w:val=\"22\"/></w:rPr></w:rPrDefault>" +
        "<w:pPrDefault><w:pPr><w:spacing w:after=\"120\" w:line=\"276\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>" +
        "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/><w:qFormat/></w:style>" +
        "<w:style w:type=\"paragraph\" w:styleId=\"Title\"><w:name w:val=\"Title\"/><w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/><w:qFormat/>" +
        "<w:pPr><w:spacing w:after=\"240\"/></w:pPr><w:rPr><w:b/><w:color w:val=\"0B2447\"/><w:sz w:val=\"36\"/><w:szCs w:val=\"36\"/></w:rPr></w:style>" +
        "<w:style w:type=\"paragraph\" w:styleId=\"Heading1\"><w:name w:val=\"heading 1\"/><w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/><w:qFormat/>" +
        "<w:pPr><w:keepNext/><w:spacing w:before=\"240\" w:after=\"120\"/><w:outlineLvl w:val=\"0\"/></w:pPr><w:rPr><w:b/><w:color w:val=\"1F3A68\"/><w:sz w:val=\"28\"/><w:szCs w:val=\"28\"/></w:rPr></w:style>" +
        "<w:style w:type=\"paragraph\" w:styleId=\"ListBullet\"><w:name w:val=\"List Bullet\"/><w:basedOn w:val=\"Normal\"/><w:qFormat/>" +
        "<w:pPr><w:spacing w:after=\"60\"/><w:ind w:left=\"720\" w:hanging=\"360\"/></w:pPr></w:style>" +
        "</w:styles>"

    private const val NUMBERING = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
        "<w:numbering xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
        "<w:abstractNum w:abstractNumId=\"0\"><w:multiLevelType w:val=\"singleLevel\"/>" +
        "<w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/><w:numFmt w:val=\"bullet\"/><w:lvlText w:val=\"\u2022\"/><w:lvlJc w:val=\"left\"/>" +
        "<w:pPr><w:ind w:left=\"720\" w:hanging=\"360\"/></w:pPr><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:hint=\"default\"/></w:rPr></w:lvl>" +
        "</w:abstractNum><w:num w:numId=\"1\"><w:abstractNumId w:val=\"0\"/></w:num></w:numbering>"
}

/** Builds CSV with RFC 4180 quoting, UTF-8 and optional header row. */
object CsvBuilder {
    fun build(content: String): ByteArray {
        val rows = rowsFromJson(content) ?: parseRows(content)
        if (rows.isEmpty()) return ByteArray(0)
        val sb = StringBuilder()
        for (row in rows) {
            sb.append(row.joinToString(",") { escapeField(it) })
            sb.append("\r\n")
        }
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    fun escapeField(value: String): String {
        val needsQuote = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        if (!needsQuote) return value
        return "\"" + value.replace("\"", "\"\"") + "\""
    }

    /** Reads CSV text back using RFC 4180 rules, including commas, quotes and newlines inside fields. */
    fun parseRows(text: String): List<List<String>> {
        val rows = mutableListOf<MutableList<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        field.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(c)
                }
            } else {
                when (c) {
                    '"' -> if (field.isEmpty()) inQuotes = true else field.append(c)
                    ',' -> {
                        row.add(field.toString())
                        field.setLength(0)
                    }
                    '\r' -> {
                        if (i + 1 < text.length && text[i + 1] == '\n') i++
                        row.add(field.toString())
                        field.setLength(0)
                        rows.add(row)
                        row = mutableListOf()
                    }
                    '\n' -> {
                        row.add(field.toString())
                        field.setLength(0)
                        rows.add(row)
                        row = mutableListOf()
                    }
                    else -> field.append(c)
                }
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            row.add(field.toString())
            rows.add(row)
        }
        return rows
    }

    /** CSV content can be JSON rows like [["Name","Note"],["Ada","hi, there"]] or plain CSV text. */
    private fun rowsFromJson(content: String): List<List<String>>? {
        val trimmed = content.trim()
        if (!trimmed.startsWith("[") && !trimmed.startsWith("{")) return null
        return try {
            val arr: JSONArray = if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONObject(trimmed).optJSONArray("rows") ?: return null
            val rows = mutableListOf<List<String>>()
            for (i in 0 until arr.length()) {
                val item = arr.opt(i)
                if (item is JSONArray) {
                    val row = mutableListOf<String>()
                    for (j in 0 until item.length()) row.add(jsonCell(item.opt(j)))
                    rows.add(row)
                } else {
                    return null
                }
            }
            rows
        } catch (e: Exception) {
            null
        }
    }

    private fun jsonCell(v: Any?): String = when (v) {
        null, JSONObject.NULL -> ""
        is String -> v
        else -> v.toString()
    }
}
