package com.corbin.pocketagent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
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
import java.io.RandomAccessFile

/** In-app file viewer. Rook never hands a tapped file to another app. */
class FileViewerActivity : AppCompatActivity() {
    private lateinit var fileStore: FileStore
    private lateinit var palette: Palette
    private lateinit var mode: Mode
    private lateinit var title: TextView
    private lateinit var content: FrameLayout
    private var shownFile: File? = null

    private var textFile: File? = null
    private var textLoaded = 0
    private var textWrap = true
    private var textBuffer = StringBuilder()
    private var textBox: TextView? = null
    private var textStatus: TextView? = null

    private var imageList: List<File> = emptyList()
    private var imageIndex = 0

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
        if (!file.isFile) {
            showMessage("That file is no longer here.")
            return
        }
        if (file.length() == 0L) {
            val meta = FileViewerRules.infoText(file.name, 0L, file.lastModified()).substringBefore("\n\nRook cannot")
            showMessage("This file is empty (0 bytes).\n\n" + meta)
            return
        }
        content.setBackgroundColor(Color.TRANSPARENT)
        when (FileViewerRules.kind(file.name)) {
            "image" -> renderImagePager(file)
            "text" -> renderTextReader(file)
            "pdf" -> renderPdfPager(file)
            "xlsx" -> safeRender("Rook could not read this spreadsheet. It may be damaged.") { renderXlsx(file) }
            "pptx" -> safeRender("Rook could not read this presentation. It may be damaged.") { renderPptx(file) }
            "docx" -> safeRender("Rook could not read this Word file. It may be damaged.") { renderDocx(file) }
            else -> showMessage(FileViewerRules.infoText(file.name, file.length(), file.lastModified(), contentResolver.getType(android.net.Uri.fromFile(file)).orEmpty()))
        }
    }

    private fun safeRender(errorText: String, block: () -> Unit) {
        try {
            block()
        } catch (e: OutOfMemoryError) {
            showMessage("That file is too large to preview on this phone.")
        } catch (e: Exception) {
            showMessage(errorText)
        }
    }

    private fun showMessage(text: String) {
        content.removeAllViews()
        val tv = TextView(this)
        tv.text = text
        tv.textSize = 15f
        tv.setTextColor(palette.textSecondary)
        tv.setLineSpacing(0f, 1.15f)
        tv.setTextIsSelectable(true)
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

    private fun simpleText(text: String, sizeSp: Float, color: Int): TextView {
        val tv = TextView(this)
        tv.text = text
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        tv.setTextColor(color)
        tv.setLineSpacing(0f, 1.16f)
        tv.setTextIsSelectable(true)
        return tv
    }

    // ---------- Text reader (txt, md, csv, json, yaml, log, code) ----------
    private fun renderTextReader(file: File) {
        textFile = file
        textLoaded = 0
        textWrap = true
        textBuffer = StringBuilder()
        loadTextChunk(file)
        buildTextScreen(file)
    }

    private fun loadTextChunk(file: File): Boolean {
        val total = file.length()
        if (textLoaded >= total || textLoaded >= FileViewerRules.MAX_LOADED_BYTES) return false
        val want = minOf(FileViewerRules.PAGE_BYTES.toLong(), total - textLoaded, (FileViewerRules.MAX_LOADED_BYTES - textLoaded).toLong()).toInt()
        if (want <= 0) return false
        val bytes = RandomAccessFile(file, "r").use { raf ->
            raf.seek(textLoaded.toLong())
            ByteArray(want).also { raf.readFully(it) }
        }
        textLoaded += bytes.size
        var chunk = String(bytes, Charsets.UTF_8)
        if (textLoaded.toLong() >= total && FileViewerRules.ext(file.name) == "json") {
            chunk = SheetReader.prettyJson(chunk) ?: chunk
        }
        textBuffer.append(chunk)
        return true
    }

    private fun textStatusLine(file: File): String {
        val note = FileViewerRules.partialNotice(textLoaded.toLong(), file.length())
        if (note != null) return note
        if (file.length() > FileViewerRules.MAX_LOADED_BYTES) {
            return "Showing the first ${FileViewerRules.sizeLabel(textLoaded.toLong())} of ${FileViewerRules.sizeLabel(file.length())}. This file is only partly shown."
        }
        return ""
    }

    private fun buildTextScreen(file: File) {
        content.removeAllViews()
        val shell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(2), dp(8), dp(2))
            gravity = Gravity.CENTER_VERTICAL
        }
        fun barButton(label: String, click: () -> Unit) {
            val b = Button(this)
            b.text = label
            b.isAllCaps = false
            b.setTextColor(palette.accentText)
            b.setBackgroundColor(Color.TRANSPARENT)
            b.textSize = 12f
            b.setPadding(dp(8), dp(2), dp(8), dp(2))
            b.minWidth = 0
            b.minimumWidth = 0
            b.setOnClickListener { click() }
            bar.addView(b)
        }
        barButton(if (textWrap) "No wrap" else "Wrap") {
            textWrap = !textWrap
            buildTextScreen(file)
        }
        barButton("Copy all") {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(file.name, textBuffer.toString()))
            val partial = textLoaded.toLong() < file.length()
            Toast.makeText(this, if (partial) "Copied the shown part of ${file.name}." else "Copied all of ${file.name}.", Toast.LENGTH_SHORT).show()
        }
        barButton("Share") {
            val r = FileIntents.share(this, file)
            if (r.startsWith("Could not")) Toast.makeText(this, r, Toast.LENGTH_LONG).show()
        }
        shell.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val status = simpleText(textStatusLine(file), 12f, palette.textSecondary)
        status.setPadding(dp(14), dp(2), dp(14), dp(4))
        textStatus = status
        shell.addView(status, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val tv = TextView(this)
        tv.text = textBuffer.toString().ifEmpty { "This file is empty." }
        tv.typeface = Typeface.MONOSPACE
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        tv.setTextColor(palette.textPrimary)
        tv.setTextIsSelectable(true)
        tv.setLineSpacing(0f, 1.12f)
        tv.setPadding(dp(14), dp(8), dp(14), dp(28))
        tv.setHorizontallyScrolling(!textWrap)
        textBox = tv
        val hscroll = HorizontalScrollView(this)
        hscroll.isFillViewport = textWrap
        hscroll.addView(tv, ViewGroup.LayoutParams(
            if (textWrap) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        val vscroll = ScrollView(this)
        vscroll.isFillViewport = true
        vscroll.addView(hscroll, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        vscroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            val child = vscroll.getChildAt(0)
            if (child != null && scrollY + vscroll.height >= child.height - dp(120)) {
                if (loadTextChunk(file)) {
                    textBox?.text = textBuffer.toString()
                    textStatus?.text = textStatusLine(file)
                }
            }
        }
        shell.addView(vscroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        content.addView(shell, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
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

    // ---------- PPTX ----------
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
            val lines = slide.substringAfter('\n').trim().lines()
            if (lines.isNotEmpty()) {
                val t = simpleText(lines.first(), 17f, palette.textPrimary)
                t.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                t.setPadding(0, 0, 0, dp(6))
                box.addView(t)
                val rest = lines.drop(1).joinToString("\n").trim()
                if (rest.isNotEmpty()) {
                    val body = simpleText(rest, 15f, palette.textPrimary)
                    body.setPadding(0, 0, 0, dp(10))
                    box.addView(body)
                }
            }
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

    // ---------- Image pager (pinch, pan, double tap, swipe between folder images) ----------
    private fun renderImagePager(file: File) {
        val all = fileStore.newestFirst().filter { FileViewerRules.isImage(it.name) }
        imageList = if (all.any { it.name == file.name }) all else listOf(file)
        imageIndex = imageList.indexOfFirst { it.name == file.name }.coerceAtLeast(0)
        showImage(imageIndex)
    }

    private fun showImage(index: Int) {
        if (imageList.isEmpty()) return
        val i = index.coerceIn(0, imageList.size - 1)
        imageIndex = i
        val file = imageList[i]
        shownFile = file
        title.text = file.name
        title.setTextColor(Color.WHITE)
        content.removeAllViews()
        content.setBackgroundColor(Color.BLACK)
        findViewById<View>(R.id.viewerRoot).setBackgroundColor(Color.BLACK)
        findViewById<View>(R.id.viewerDivider).setBackgroundColor(0xFF1A1A1A.toInt())
        val loading = simpleText("Opening image…", 14f, Color.LTGRAY)
        loading.setPadding(dp(20), dp(20), dp(20), dp(20))
        content.addView(loading, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { decodeImage(file) }
            if (isFinishing || isDestroyed) return@launch
            if (bmp == null) {
                showMessage("Rook could not read this image. It may be damaged or in an unsupported format.")
                return@launch
            }
            content.removeAllViews()
            content.setBackgroundColor(Color.BLACK)
            val box = LinearLayout(this@FileViewerActivity).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.BLACK)
            }
            val zoom = ZoomImageView(this@FileViewerActivity)
            zoom.setBackgroundColor(Color.BLACK)
            zoom.setImageBitmap(bmp)
            if (imageList.size > 1) {
                zoom.onSwipeLeft = { if (imageIndex < imageList.size - 1) showImage(imageIndex + 1) }
                zoom.onSwipeRight = { if (imageIndex > 0) showImage(imageIndex - 1) }
            }
            box.addView(zoom, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            val label = TextView(this@FileViewerActivity)
            label.text = if (imageList.size > 1) "${i + 1} of ${imageList.size} · swipe for next or previous image" else "Pinch to zoom · drag to pan · double tap to zoom or reset"
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            label.setTextColor(Color.LTGRAY)
            label.gravity = Gravity.CENTER_HORIZONTAL
            label.setPadding(dp(8), dp(6), dp(8), dp(10))
            box.addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            content.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
    }

    private fun decodeImage(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val maxSide = 4096
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    // ---------- PDF pager (PdfRenderer, page by page, swipe, pinch zoom) ----------
    private var pdfFile: File? = null
    private var pdfIndex = 0
    private var pdfCount = 0
    private var pdfZoom: ZoomImageView? = null
    private var pdfLabel: TextView? = null

    private fun renderPdfPager(file: File) {
        pdfFile = file
        pdfIndex = 0
        content.removeAllViews()
        val loading = simpleText("Opening PDF…", 15f, palette.textSecondary)
        loading.setPadding(dp(20), dp(20), dp(20), dp(20))
        content.addView(loading, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) { runCatching { pdfPageCount(file) }.getOrNull() }
            if (isFinishing || isDestroyed) return@launch
            if (count == null || count <= 0) {
                showMessage("Rook could not read this PDF. It may be encrypted, damaged, or password protected.")
                return@launch
            }
            pdfCount = count
            buildPdfScreen(file)
        }
    }

    private fun buildPdfScreen(file: File) {
        content.removeAllViews()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val zoom = ZoomImageView(this)
        zoom.setBackgroundColor(Color.BLACK)
        zoom.onSwipeLeft = { if (pdfIndex < pdfCount - 1) showPdfPage(file, pdfIndex + 1) }
        zoom.onSwipeRight = { if (pdfIndex > 0) showPdfPage(file, pdfIndex - 1) }
        pdfZoom = zoom
        box.addView(zoom, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val label = TextView(this)
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        label.setTextColor(palette.textSecondary)
        label.gravity = Gravity.CENTER_HORIZONTAL
        label.setPadding(dp(8), dp(6), dp(8), dp(10))
        pdfLabel = label
        box.addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        content.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        showPdfPage(file, 0)
    }

    private fun showPdfPage(file: File, index: Int) {
        val i = index.coerceIn(0, maxOf(0, pdfCount - 1))
        pdfIndex = i
        pdfLabel?.text = "Page ${i + 1} of $pdfCount · swipe for next or previous page"
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { runCatching { renderPdfPage(file, i, 1800) }.getOrNull() }
            if (isFinishing || isDestroyed) return@launch
            if (bmp == null) {
                showMessage("Rook could not read page ${i + 1} of this PDF. It may be encrypted, damaged, or password protected.")
                return@launch
            }
            pdfZoom?.setImageBitmap(bmp)
        }
    }

    private fun pdfPageCount(file: File): Int {
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        try {
            PdfRenderer(pfd).use { renderer -> return renderer.pageCount }
        } finally {
            runCatching { pfd.close() }
        }
    }

    private fun renderPdfPage(file: File, index: Int, targetWidth: Int): Bitmap {
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        try {
            PdfRenderer(pfd).use { renderer ->
                return renderer.openPage(index).use { page ->
                    val scale = targetWidth.toFloat() / page.width.toFloat().coerceAtLeast(1f)
                    val w = targetWidth.coerceAtLeast(1)
                    val h = (page.height * scale).toInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, Matrix().apply { setScale(scale, scale) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            }
        } finally {
            runCatching { pfd.close() }
        }
    }
}
