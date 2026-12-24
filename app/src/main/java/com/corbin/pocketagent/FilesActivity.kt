package com.corbin.pocketagent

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

/** Files screen: newest at top, name, format, size, date, with Open, Share and Delete. */
class FilesActivity : AppCompatActivity() {
    private lateinit var list: LinearLayout
    private lateinit var help: TextView
    private lateinit var status: TextView
    private lateinit var title: TextView
    private lateinit var fileStore: FileStore
    private var palette: Palette = Palettes.NORMAL

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_files)
        applyIntentMode(intent.getStringExtra("mode"))
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIntentMode(intent.getStringExtra("mode"))
        render("")
    }

    private fun applyIntentMode(modeName: String?) {
        val mode = if (modeName == Mode.ABLITERATED.name) Mode.ABLITERATED else Mode.NORMAL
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
        root.setBackgroundColor(palette.background)
        title.setTextColor(palette.textPrimary)
        help.setTextColor(palette.textSecondary)
        status.setTextColor(palette.textSecondary)
        render(if (mode == Mode.ABLITERATED) "Incognito files. They are deleted when you leave Abliterated mode." else "")
    }

    private fun render(message: String) {
        list.removeAllViews()
        val files = fileStore.newestFirst()
        help.text = when {
            files.isEmpty() && fileStore.activeDir() == fileStore.tempDir -> "No incognito files."
            files.isEmpty() -> "No files yet."
            fileStore.activeDir() == fileStore.tempDir -> "Newest first. Incognito files are deleted when you leave Abliterated mode."
            else -> "Newest first. Tap Open, Share or Delete."
        }
        status.text = message
        status.visibility = if (message.isBlank()) View.GONE else View.VISIBLE
        val density = resources.displayMetrics.density
        if (files.isEmpty()) {
            val empty = TextView(this)
            empty.text = if (fileStore.activeDir() == fileStore.tempDir) "No incognito files." else "No files yet."
            empty.textSize = 15f
            empty.setTextColor(palette.textSecondary)
            empty.setPadding(0, (24 * density).toInt(), 0, 0)
            list.addView(empty)
            return
        }
        val inflater = LayoutInflater.from(this)
        val dateFormat = SimpleDateFormat("MMM d, HH:mm", Locale.US)
        val metaColor = (palette.textOnCard and 0x00FFFFFF) or 0x99000000.toInt()
        for (file in files) {
            val row = inflater.inflate(R.layout.item_file, list, false)
            val card = row.findViewById<LinearLayout>(R.id.fileCard)
            val name = row.findViewById<TextView>(R.id.fileCardName)
            val meta = row.findViewById<TextView>(R.id.fileCardMeta)
            val open = row.findViewById<Button>(R.id.fileOpenButton)
            val share = row.findViewById<Button>(R.id.fileShareButton)
            val delete = row.findViewById<Button>(R.id.fileDeleteButton)
            card.background = Ui.rounded(density, palette.cardFill, palette.cardStroke, 1f, 18f)
            name.text = file.name
            name.setTextColor(palette.textOnCard)
            val ext = file.name.substringAfterLast('.', "").uppercase(Locale.US).ifBlank { "FILE" }
            meta.text = "$ext \u00B7 ${sizeLabel(file.length())} \u00B7 ${dateFormat.format(Date(file.lastModified()))}"
            meta.setTextColor(metaColor)
            for (b in listOf(open, share, delete)) b.stateListAnimator = null
            open.background = Ui.rounded(density, palette.buttonFill, null, 0f, 12f)
            open.setTextColor(palette.buttonText)
            Ui.glow(open, palette.glow)
            share.background = Ui.rounded(density, palette.inputFill, palette.inputStroke, 1.5f, 12f)
            share.setTextColor(palette.textPrimary)
            delete.background = Ui.rounded(density, palette.inputFill, palette.inputStroke, 1.5f, 12f)
            delete.setTextColor(palette.errorText)
            open.setOnClickListener {
                val r = FileIntents.open(this, file)
                if (r.startsWith("No app") || r.startsWith("Could not")) render(r)
            }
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
