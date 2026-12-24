package com.corbin.pocketagent

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Files screen: newest at top, name, format, size, date, with View (inside Rook), Share and Delete. */
class FilesActivity : AppCompatActivity() {
    private lateinit var list: LinearLayout
    private lateinit var help: TextView
    private lateinit var status: TextView
    private lateinit var title: TextView
    private lateinit var fileStore: FileStore
    private var palette: Palette = Palettes.NORMAL
    private var mode: Mode = Mode.NORMAL

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_files)
        applyIntentMode(intent.getStringExtra("mode"))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIntentMode(intent.getStringExtra("mode"))
        render("")
    }

    private fun applyIntentMode(modeName: String?) {
        mode = if (modeName == Mode.ABLITERATED.name) Mode.ABLITERATED else Mode.NORMAL
        palette = Palettes.forMode(mode)
        val docsDir = getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS) ?: File(filesDir, "documents")
        fileStore = FileStore(docsDir, File(cacheDir, "incognito_files")) { mode == Mode.ABLITERATED }
        val root = findViewById<View>(R.id.filesRoot)
        val content = findViewById<View>(R.id.filesContent)
        title = findViewById(R.id.filesTitle)
        help = findViewById(R.id.filesHelp)
        status = findViewById(R.id.filesStatus)
        list = findViewById(R.id.filesList)
        Ui.applyEdgeToEdge(this, root, content)
        root.background = Ui.screenBackground(palette)
        title.setTextColor(palette.textPrimary)
        help.setTextColor(palette.textSecondary)
        status.setTextColor(palette.textSecondary)
        val d = resources.displayMetrics.density
        Ui.iconButton(findViewById(R.id.filesBackButton), palette, d)
        findViewById<android.view.View>(R.id.filesBackButton).setOnClickListener { finish() }
        render(if (mode == Mode.ABLITERATED) "Incognito files. They are deleted when you leave Abliterated mode." else "")
    }

    private fun openViewer(file: File) {
        startActivity(
            Intent(this, FileViewerActivity::class.java)
                .putExtra("name", file.name)
                .putExtra("mode", mode.name)
        )
    }

    private fun render(message: String) {
        list.removeAllViews()
        val files = fileStore.newestFirst()
        help.text = when {
            files.isEmpty() && fileStore.activeDir() == fileStore.tempDir -> "Incognito files are deleted when you leave Abliterated mode."
            files.isEmpty() -> "Documents and pictures Rook makes appear here."
            fileStore.activeDir() == fileStore.tempDir -> "Newest first. Tap a card to view it inside Rook. Incognito files are deleted when you leave Abliterated mode."
            else -> "Newest first. Tap a card to view it inside Rook."
        }
        status.text = message
        status.visibility = if (message.isBlank()) View.GONE else View.VISIBLE
        val density = resources.displayMetrics.density
        if (files.isEmpty()) {
            val empty = TextView(this)
            empty.text = if (fileStore.activeDir() == fileStore.tempDir) "No incognito files yet." else "No files yet. Ask Rook to make a document or draw a picture."
            empty.textSize = 15f
            empty.setTextColor(palette.textSecondary)
            empty.gravity = android.view.Gravity.CENTER_HORIZONTAL
            empty.setLineSpacing((3 * density), 1f)
            empty.setPadding((16 * density).toInt(), (32 * density).toInt(), (16 * density).toInt(), 0)
            list.addView(empty)
            return
        }
        val inflater = LayoutInflater.from(this)
        val dateFormat = SimpleDateFormat("MMM d, HH:mm", Locale.US)
        val metaColor = palette.textSecondary
        for (file in files) {
            val row = inflater.inflate(R.layout.item_file, list, false)
            val card = row.findViewById<LinearLayout>(R.id.fileCard)
            val name = row.findViewById<TextView>(R.id.fileCardName)
            val meta = row.findViewById<TextView>(R.id.fileCardMeta)
            val open = row.findViewById<Button>(R.id.fileOpenButton)
            val share = row.findViewById<Button>(R.id.fileShareButton)
            val delete = row.findViewById<Button>(R.id.fileDeleteButton)
            card.background = Ui.cardBackground(density, palette.cardTop, palette.cardBottom, palette.cardStroke, 20f)
            Ui.elevate(card, density, 1f, null)
            row.findViewById<android.widget.ImageView>(R.id.fileCardIcon).imageTintList =
                android.content.res.ColorStateList.valueOf(palette.accentTop)
            name.text = file.name
            name.setTextColor(palette.textOnCard)
            val ext = file.name.substringAfterLast('.', "").uppercase(Locale.US).ifBlank { "FILE" }
            meta.text = "$ext \u00B7 ${sizeLabel(file.length())} \u00B7 ${dateFormat.format(Date(file.lastModified()))}"
            meta.setTextColor(metaColor)
            open.text = "View"
            open.stateListAnimator = null
            Ui.primaryButton(open, palette, density, 12f)
            Ui.quietButton(share, palette, density, 12f)
            Ui.dangerButton(delete, palette, density, 12f)
            card.setOnClickListener { openViewer(file) }
            open.setOnClickListener { openViewer(file) }
            share.setOnClickListener {
                val r = FileIntents.share(this, file)
                render(r)
            }
            delete.setOnClickListener {
                val ok = file.delete()
                render(if (ok) "Deleted ${file.name}." else "Could not delete ${file.name}.")
            }
            list.addView(row)
        }
    }

    private fun sizeLabel(bytes: Long): String = when {
        bytes < 1024L -> "$bytes bytes"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }
}
