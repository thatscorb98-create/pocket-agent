package com.corbin.pocketagent

import android.content.Intent
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout

/** Media screen: what Rook can read and make, and the plain status of audio and video. */
class MediaActivity : RookScreen("Media") {
    override fun onCreateScreen() {
        renderNow()
    }

    override fun onResume() {
        super.onResume()
        if (created) renderNow()
    }

    override fun renderNow() {
        column.removeAllViews()
        column.addView(label("Read files from the phone", 17f, palette.textPrimary, true))
        column.addView(label("Rook reads photos, screenshots, PDF, TXT, Markdown, CSV, XLSX (sheets and rows), PPTX (slide count and slide text), JSON and YAML (plain keys and values). Summaries show the sheet count and row count, or the slide count.", 14f, palette.textSecondary).apply { setPadding(0, dp(4), 0, dp(10)) })
        column.addView(label("Make real files", 17f, palette.textPrimary, true))
        column.addView(label("PDF, DOCX, CSV, TXT, Markdown, XLSX and PPTX. Sheets have plain text cells, a bold header row and fitted column widths. Slides have one title and plain body text each. Made files are saved in Rook's files folder, appear in the Library, open in the viewer and can be shared to another app.", 14f, palette.textSecondary).apply { setPadding(0, dp(4), 0, dp(10)) })
        column.addView(label("Audio", 17f, palette.textPrimary, true))
        column.addView(label(MediaRules.AUDIO_LINE + " There is no free on-phone speech-to-text path with no sign-up and no key, so Rook does not pretend to read recordings.", 14f, palette.textSecondary).apply { setPadding(0, dp(4), 0, dp(10)) })
        column.addView(label("Video", 17f, palette.textPrimary, true))
        column.addView(label(MediaRules.VIDEO_LINE + " Rook cannot read or make video.", 14f, palette.textSecondary).apply { setPadding(0, dp(4), 0, dp(10)) })
        if (mode == Mode.NORMAL) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
            val library = Button(this).apply {
                text = "Library"
                stateListAnimator = null
                Ui.primaryButton(this, palette, d, 13f)
                setOnClickListener { startActivity(Intent(this@MediaActivity, LibraryActivity::class.java).putExtra("mode", mode.name)) }
            }
            val files = Button(this).apply {
                text = "Files"
                stateListAnimator = null
                Ui.quietButton(this, palette, d, 13f)
                setOnClickListener { startActivity(Intent(this@MediaActivity, FilesActivity::class.java).putExtra("mode", mode.name)) }
            }
            row.addView(library, LinearLayout.LayoutParams(0, dp(44), 1f))
            row.addView(files, LinearLayout.LayoutParams(0, dp(44), 1f).apply { setMargins(dp(8), 0, 0, 0) })
            column.addView(row)
        }
    }
}
