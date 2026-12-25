package com.corbin.pocketagent

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.BackgroundColorSpan
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.min

/** In-app file viewer. Rook never hands a tapped file to another app. */
class FileViewerActivity : AppCompatActivity() {
    private lateinit var fileStore: FileStore
    private lateinit var palette: Palette
    private lateinit var mode: Mode
    private lateinit var title: TextView
    private lateinit var content: FrameLayout
    private var shownFile: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_viewer)

        mode = if (intent.getStringExtra("mode") == Mode.ABLITERATED.name) Mode.ABLITERATED else Mode.NORMAL
        palette = Palettes.forMode(mode)
        val docsDir = getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS) ?: File(filesDir, "documents")
        fileStore = FileStore(docsDir, File(cacheDir, "incognito_files")) { mode == Mode.ABLITERATED }

        val root = findViewById<View>(R.id.viewerRoot)
        val contentView = findViewById<View>(R.id.viewerContent)
        title = findViewById(R.id.viewerTitle)
        content = findViewById(R.id.viewerBody)
        Ui.applyEdgeToEdge(this, root, contentView)
        Ui.styleScreen(root, palette)
        root.background = Ui.screenBackground(palette)
        title.setTextColor(palette.textPrimary)
        content.setBackgroundColor(Color.TRANSPARENT)
        findViewById<View>(R.id.viewerDivider).setBackgroundColor(palette.divider)
        val density = resources.displayMetrics.density
        Ui.iconButton(findViewById<ImageButton>(R.id.viewerBackButton), palette, density)
        findViewById<View>(R.id.viewerBackButton).setOnClickListener { finish() }
        val share = findViewById<ImageButton>(R.id.viewerShareButton)
        Ui.iconButton(share, palette, density)
        share.setOnClickListener {
            val f = shownFile ?: return@setOnClickListener
            val r = FileIntents.share(this, f)
            if (r.startsWith("Could not")) Toast.makeText(this, r, Toast.LENGTH_LONG).show()
        }

        val name = intent.getStringExtra("name").orEmpty()
        val file = fileStore.find(name)
        if (file == null) {
            title.text = name.ifBlank { "File" }
            showMessage("That file is no longer here.")
            return
        }
        shownFile = file
        title.text = file.name
        render(file)
    }

    private fun render(file: File) {
        val ext = file.extension.lowercase()
        try {
            when (ext) {
                "md", "markdown" -> renderMarkdown(file)
                "csv" -> renderCsv(file)
                "xlsx" -> renderXlsx(file)
                "pptx" -> renderPptx(file)
                "txt", "log", "json", "tsv", "yaml", "yml" -> renderText(file)
                "png", "jpg", "jpeg", "webp", "gif", "bmp" -> renderImage(file)
                "pdf" -> renderPdf(file)
                "docx" -> renderDocx(file)
                else -> showMessage("Rook cannot preview .$ext files yet. Tap Share to send this file to another app.")
            }
        } catch (e: OutOfMemoryError) {
            showMessage("That file is too large to preview on this phone.")
        } catch (e: Exception) {
            showMessage("Rook could not open this file: ${e.message ?: "unknown error"}")
        }
    }

    private fun showMessage(text: String) {
        content.removeAllViews()
        val tv = TextView(this)
        tv.text = text
        tv.textSize = 15f
        tv.setTextColor(palette.textSecondary)
        tv.setLineSpacing(0f, 1.15f)
        val pad = dp(20)
        tv.setPadding(pad, pad, pad, pad)
        content.addView(tv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun addScroll(view: View) {
        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.clipToPadding = false
        scroll.addView(view)
        content.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    // ---------- Markdown ----------
    private fun renderMarkdown(file: File) {
        val blocks = MarkdownViewer.parse(file.readText(Charsets.UTF_8))
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(28))
        }
        if (blocks.isEmpty()) {
            box.addView(simpleText("This Markdown file is empty.", 15f, palette.textSecondary))
        }
        for (block in blocks) {
            when (block.kind) {
                MdKind.CODE -> box.addView(codeView(block.spans.joinToString("") { it.text }))
                MdKind.BULLET -> box.addView(blockText("•  ", block.spans, 15f, palette.textPrimary, 8))
                MdKind.NUMBERED -> box.addView(blockText("${block.ordinal}.  ", block.spans, 15f, palette.textPrimary, 8))
                MdKind.H1 -> box.addView(blockText("", block.spans, 17f, palette.textPrimary, 16, bold = true, topPad = 12))
                MdKind.H2 -> box.addView(blockText("", block.spans, 15f, palette.textPrimary, 12, bold = true, topPad = 12))
                MdKind.H3 -> box.addView(blockText("", block.spans, 15f, palette.textPrimary, 8, bold = true, topPad = 10))
                MdKind.QUOTE -> box.addView(blockText("", block.spans, 15f, palette.textSecondary, 8, italicAll = true))
                MdKind.PARAGRAPH -> box.addView(blockText("", block.spans, 15f, palette.textPrimary, 6))
            }
        }
        addScroll(box)
    }

    private fun blockText(
        prefix: String,
        spans: List<MdSpan>,
        sizeSp: Float,
        color: Int,
        bottomPad: Int,
        bold: Boolean = false,
        italicAll: Boolean = false,
        topPad: Int = 0
    ): TextView {
        val tv = TextView(this)
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        tv.setTextColor(color)
        tv.setLineSpacing(0f, 1.18f)
        tv.setTextIsSelectable(prefix.isEmpty())
        tv.setPadding(0, dp(topPad), 0, dp(bottomPad))
        if (bold) tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        val ssb = SpannableStringBuilder()
        ssb.append(prefix)
        for (s in spans) {
            val start = ssb.length
            ssb.append(s.text)
            val end = ssb.length
            if (s.bold || bold) ssb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (s.italic || italicAll) ssb.setSpan(StyleSpan(Typeface.ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (s.code) {
                ssb.setSpan(TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                ssb.setSpan(BackgroundColorSpan(palette.stepFill), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            val url = s.linkUrl
            if (url != null) {
                ssb.setSpan(ViewerLinkSpan(url), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                ssb.setSpan(ForegroundColorSpan(palette.accentTop), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                ssb.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        if (spans.any { it.linkUrl != null }) {
            tv.movementMethod = LinkMovementMethod.getInstance()
            tv.highlightColor = Color.TRANSPARENT
        }
        tv.text = ssb
        return tv
    }

    private inner class ViewerLinkSpan(private val url: String) : ClickableSpan() {
        override fun onClick(widget: View) {
            startActivity(
                android.content.Intent(this@FileViewerActivity, BrowserActivity::class.java)
                    .putExtra("url", url)
                    .putExtra("mode", mode.name)
            )
        }

        override fun updateDrawState(ds: TextPaint) {
            ds.isUnderlineText = true
            ds.color = palette.accentTop
        }
    }

    private fun codeView(text: String): TextView {
        val tv = TextView(this)
        tv.text = text
        tv.typeface = Typeface.MONOSPACE
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        tv.setTextColor(palette.stepText)
        tv.setLineSpacing(0f, 1.15f)
        tv.setTextIsSelectable(true)
        tv.setPadding(dp(12), dp(10), dp(12), dp(10))
        tv.background = Ui.gradient(resources.displayMetrics.density, palette.stepFill, palette.stepFill, palette.stepStroke, 1f, 12f)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(10)
        tv.layoutParams = lp
        return tv
    }

    private fun simpleText(text: String, sizeSp: Float, color: Int): TextView {
        val tv = TextView(this)
        tv.text = text
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        tv.setTextColor(color)
        tv.setLineSpacing(0f, 1.16f)
        tv.setTextIsSelectable(true)
        return tv
    }

    // ---------- DOCX ----------
    private fun renderDocx(file: File) {
        val blocks = DocxReader.parse(file.readBytes())
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(28))
        }
        if (blocks.isEmpty()) box.addView(simpleText("This Word file has no readable text.", 15f, palette.textSecondary))
        for (block in blocks) {
            val tv = TextView(this)
            tv.setLineSpacing(0f, 1.18f)
            tv.setTextIsSelectable(true)
            val ssb = SpannableStringBuilder()
            if (block.kind == DocxKind.LIST) ssb.append("•  ")
            for (run in block.runs) {
                val start = ssb.length
                ssb.append(run.text)
                val end = ssb.length
                if (run.bold) ssb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            tv.text = ssb
            when (block.kind) {
                DocxKind.TITLE -> {
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                    tv.setTextColor(palette.textPrimary)
                    tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                    tv.setPadding(0, dp(4), 0, dp(14))
                }
                DocxKind.HEADING -> {
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    tv.setTextColor(palette.textPrimary)
                    tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                    tv.setPadding(0, dp(12), 0, dp(8))
                }
                DocxKind.LIST -> {
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    tv.setTextColor(palette.textPrimary)
                    tv.setPadding(dp(6), 0, 0, dp(7))
                }
                DocxKind.PARAGRAPH -> {
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    tv.setTextColor(palette.textPrimary)
                    tv.setPadding(0, 0, 0, dp(9))
                }
            }
            box.addView(tv)
        }
        addScroll(box)
    }

    // ---------- CSV ----------
    private fun renderCsv(file: File) {
        val rows = CsvBuilder.parseRows(file.readText(Charsets.UTF_8))
        if (rows.isEmpty()) {
            showMessage("This CSV file is empty.")
            return
        }
        val d = resources.displayMetrics.density
        val table = TableLayout(this)
        table.setPadding(dp(12), dp(12), dp(12), dp(20))
        val header = rows.firstOrNull() ?: emptyList()
        val widest = rows.maxOfOrNull { it.size } ?: 0
        for ((rIndex, row) in rows.withIndex()) {
            val tr = TableRow(this)
            val isHeader = rIndex == 0 && rows.size > 1
            for (c in 0 until widest) {
                val value = row.getOrNull(c).orEmpty()
                val cell = TextView(this)
                cell.text = value
                cell.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                cell.setLineSpacing(0f, 1.12f)
                cell.maxWidth = dp(230)
                cell.minWidth = dp(96)
                cell.setPadding(dp(10), dp(9), dp(10), dp(9))
                if (isHeader) {
                    cell.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                    cell.setTextColor(palette.accentText)
                    cell.background = Ui.gradient(d, palette.accentTop, palette.accentBottom, palette.divider, 0.8f, 0f)
                } else {
                    cell.setTextColor(palette.textOnCard)
                    val fill = if (rIndex % 2 == 0) palette.cardTop else palette.cardBottom
                    cell.background = Ui.gradient(d, fill, fill, palette.divider, 0.8f, 0f)
                }
                val lp = TableRow.LayoutParams()
                lp.width = ViewGroup.LayoutParams.WRAP_CONTENT
                lp.height = ViewGroup.LayoutParams.MATCH_PARENT
                tr.addView(cell, lp)
            }
            table.addView(tr)
        }
        val hscroll = HorizontalScrollView(this)
        hscroll.isFillViewport = true
        hscroll.addView(table)
        val vscroll = ScrollView(this)
        vscroll.isFillViewport = true
        vscroll.addView(hscroll, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        content.addView(vscroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    // ---------- XLSX ----------
    private fun renderXlsx(file: File) {
        val sheets = SheetReader.readFile(file)
        if (sheets.isEmpty() || sheets.all { it.rows.isEmpty() }) {
            showMessage("This spreadsheet has no readable cells.")
            return
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(20))
        }
        for (sh in sheets) {
            val name = simpleText(sh.name + "  (" + SheetReader.dimensions(sh.rows) + ")", 14f, palette.textPrimary)
            name.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            name.setPadding(dp(14), dp(12), dp(14), dp(6))
            box.addView(name)
            box.addView(sheetTable(sh.rows))
        }
        addScroll(box)
    }

    private fun renderPptx(file: File) {
        val slides = SheetReader.readPptx(file.readBytes())
        if (slides.isEmpty()) {
            showMessage("This PowerPoint file has no readable text.")
            return
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(28))
        }
        for ((i, slide) in slides.withIndex()) {
            val head = simpleText("Slide ${i + 1}", 14f, palette.textSecondary)
            head.setPadding(0, dp(8), 0, dp(4))
            box.addView(head)
            val body = simpleText(slide, 15f, palette.textPrimary)
            body.setPadding(0, 0, 0, dp(10))
            box.addView(body)
        }
        addScroll(box)
    }

    private fun sheetTable(rows: List<List<String>>): HorizontalScrollView {
        val d = resources.displayMetrics.density
        val table = TableLayout(this)
        table.setPadding(dp(12), dp(4), dp(12), dp(12))
        val widest = rows.maxOfOrNull { it.size } ?: 0
        for ((rIndex, row) in rows.withIndex()) {
            val tr = TableRow(this)
            val isHeader = rIndex == 0 && rows.size > 1
            for (c in 0 until widest) {
                val value = row.getOrNull(c).orEmpty()
                val cell = TextView(this)
                cell.text = value
                cell.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                cell.setLineSpacing(0f, 1.12f)
                cell.maxWidth = dp(230)
                cell.minWidth = dp(96)
                cell.setPadding(dp(10), dp(9), dp(10), dp(9))
                if (isHeader) {
                    cell.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                    cell.setTextColor(palette.accentText)
                    cell.background = Ui.gradient(d, palette.accentTop, palette.accentBottom, palette.divider, 0.8f, 0f)
                } else {
                    cell.setTextColor(palette.textOnCard)
                    val fill = if (rIndex % 2 == 0) palette.cardTop else palette.cardBottom
                    cell.background = Ui.gradient(d, fill, fill, palette.divider, 0.8f, 0f)
                }
                val lp = TableRow.LayoutParams()
                lp.width = ViewGroup.LayoutParams.WRAP_CONTENT
                lp.height = ViewGroup.LayoutParams.MATCH_PARENT
                tr.addView(cell, lp)
            }
            table.addView(tr)
        }
        val hscroll = HorizontalScrollView(this)
        hscroll.isFillViewport = true
        hscroll.addView(table)
        return hscroll
    }

    // ---------- Plain text ----------
    private fun renderText(file: File) {
        val raw = file.readBytes()
        val whole = if (raw.size > 2 * 1024 * 1024) null else String(raw, Charsets.UTF_8)
        val text = if (whole == null) String(raw, 0, 2 * 1024 * 1024, Charsets.UTF_8) + "\n\n[File cut at 2 MB for preview.]"
            else if (file.extension.lowercase() == "json") SheetReader.prettyJson(whole) ?: whole else whole
        val tv = simpleText(text.ifEmpty { "This file is empty." }, 13f, palette.textPrimary)
        tv.typeface = Typeface.MONOSPACE
        tv.setPadding(dp(18), dp(16), dp(18), dp(28))
        addScroll(tv)
    }

    // ---------- Image ----------
    private fun renderImage(file: File) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            showMessage("Rook could not read this image.")
            return
        }
        var sample = 1
        val maxSide = 2400
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeFile(file.absolutePath, opts)
        if (bmp == null) {
            showMessage("Rook could not read this image.")
            return
        }
        val zoom = ZoomImageView(this)
        zoom.setBackgroundColor(Color.BLACK)
        zoom.setImageBitmap(bmp)
        content.setBackgroundColor(Color.BLACK)
        findViewById<View>(R.id.viewerRoot).setBackgroundColor(Color.BLACK)
        findViewById<View>(R.id.viewerDivider).setBackgroundColor(0xFF1A1A1A.toInt())
        content.addView(zoom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    // ---------- PDF ----------
    private fun renderPdf(file: File) {
        val loading = simpleText("Opening PDF…", 15f, palette.textSecondary)
        loading.setPadding(dp(20), dp(20), dp(20), dp(20))
        content.removeAllViews()
        content.addView(loading)
        lifecycleScope.launch {
            val width = resources.displayMetrics.widthPixels.coerceAtLeast(720)
            val result = withContext(Dispatchers.IO) { runCatching { renderPdfPages(file, width) } }
            if (isFinishing || isDestroyed) return@launch
            val ok = result.getOrNull()
            if (ok == null) {
                showMessage("Rook could not read this PDF. It may be damaged or password protected.")
                return@launch
            }
            val (pages, total) = ok
            if (pages.isEmpty()) {
                showMessage("This PDF has no pages.")
                return@launch
            }
            val box = LinearLayout(this@FileViewerActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(10), dp(10), dp(24))
            }
            for ((i, bmp) in pages.withIndex()) {
                val iv = ImageView(this@FileViewerActivity)
                iv.adjustViewBounds = true
                iv.setImageBitmap(bmp)
                iv.background = Ui.rounded(resources.displayMetrics.density, Color.WHITE, palette.divider, 0.8f, 4f)
                Ui.elevate(iv, resources.displayMetrics.density, 3f, palette.glow)
                box.addView(iv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                val label = TextView(this@FileViewerActivity)
                label.text = "Page ${i + 1} of ${pages.size}"
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                label.setTextColor(palette.textSecondary)
                label.gravity = Gravity.CENTER_HORIZONTAL
                label.setPadding(0, dp(6), 0, dp(16))
                box.addView(label)
            }
            if (total > pages.size) {
                val note = simpleText("Showing the first ${pages.size} of $total pages.", 13f, palette.textSecondary)
                note.setPadding(dp(8), dp(4), dp(8), dp(12))
                box.addView(note)
            }
            content.removeAllViews()
            addScroll(box)
        }
    }

    private fun renderPdfPages(file: File, targetWidth: Int): Pair<List<Bitmap>, Int> {
        val out = ArrayList<Bitmap>()
        val pfd: ParcelFileDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        try {
            PdfRenderer(pfd).use { renderer ->
                val total = renderer.pageCount
                if (total <= 0) return emptyList<Bitmap>() to 0
                val count = min(total, 40)
                for (i in 0 until count) {
                    renderer.openPage(i).use { page ->
                        val scale = targetWidth.toFloat() / page.width.toFloat()
                        val w = targetWidth.coerceAtLeast(1)
                        val h = (page.height * scale).toInt().coerceAtLeast(1)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, Matrix().apply { setScale(scale, scale) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        out.add(bmp)
                    }
                }
                return out to total
            }
        } finally {
            runCatching { pfd.close() }
        }
    }
}
