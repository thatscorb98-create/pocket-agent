package com.corbin.pocketagent

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Phone screen for saved share pages: public link only shown here to Corbin, Copy link and Remove page. */
class SharedPagesActivity : RookScreen("Shared pages") {
    private val scope = CoroutineScope(Dispatchers.Main)
    private lateinit var store: SharedPagesStore
    private lateinit var db: MemoryDb

    override fun onCreateScreen() {
        db = MemoryDb(this)
        GitHubSession.store = GitHubSession.store ?: PrefsGitHubStore(this)
        GitHubSession.store?.let { DebugGitHubSeed.apply(this, it) }
        store = SharedPagesStore(File(filesDir, "shared_pages.json"))
        rebuild()
    }

    override fun onResume() {
        super.onResume()
        if (created) rebuild()
    }

    override fun renderNow() { rebuild() }

    private fun rebuild() {
        column.removeAllViews()
        if (mode == Mode.ABLITERATED) {
            column.addView(label("Share is off in Abliterated mode.", 17f, palette.textPrimary, true))
            column.addView(label("No page is read, made or published.", 14f, palette.textSecondary).apply { setPadding(0, dp(6), 0, 0) })
            return
        }
        column.addView(label("Shared pages", 24f, palette.textPrimary, true))
        column.addView(label("Pages stay on this phone as a saved copy. The public link is shown only here to you.", 13.5f, palette.textSecondary).apply { setPadding(0, dp(4), 0, dp(6)) })
        val pages = store.all()
        if (pages.isEmpty()) {
            column.addView(label("No shared pages yet. Long-press a finished answer and tap Share to make one.", 15f, palette.textSecondary).apply { setPadding(0, dp(18), 0, 0) })
            return
        }
        for (p in pages) addPageCard(p)
        column.addView(Button(this).apply {
            text = "Refresh"
            stateListAnimator = null
            Ui.quietButton(this, palette, d, 12f)
            setOnClickListener { rebuild() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(14) })
    }

    private fun addPageCard(p: SharedPage) {
        val c = card()
        c.addView(label(p.title.ifBlank { PageRules.FALLBACK_TITLE }, 16f, palette.textPrimary, true))
        c.addView(label("Saved ${p.dateText}", 12.5f, palette.textSecondary).apply { setPadding(0, dp(2), 0, 0) })
        if (p.published && p.url.isNotBlank()) {
            c.addView(label("Public link", 12f, palette.textSecondary, true).apply { setPadding(0, dp(8), 0, 0) })
            c.addView(label(p.url, 13f, palette.textPrimary).apply { setPadding(0, dp(2), 0, 0) })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(Button(this).apply {
                text = "Copy link"
                stateListAnimator = null
                Ui.quietButton(this, palette, d, 11f)
                setOnClickListener { copyLink(p.url) }
            }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) })
            row.addView(Button(this).apply {
                text = "Open link"
                stateListAnimator = null
                Ui.quietButton(this, palette, d, 11f)
                setOnClickListener { openLink(p.url) }
            }, LinearLayout.LayoutParams(0, dp(40), 1f))
            c.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
            c.addView(Button(this).apply {
                text = "Remove page"
                stateListAnimator = null
                Ui.quietButton(this, palette, d, 11f)
                setOnClickListener { removePage(p) }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(8) })
        } else {
            c.addView(label("Not published. A saved copy is on this phone.", 13.5f, palette.errorText).apply { setPadding(0, dp(8), 0, 0) })
            if (p.error.isNotBlank()) c.addView(label(p.error, 13f, palette.textSecondary).apply { setPadding(0, dp(4), 0, 0) })
            c.addView(Button(this).apply {
                text = "Publish again"
                stateListAnimator = null
                Ui.quietButton(this, palette, d, 11f)
                setOnClickListener { publishAgain(p) }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(8) })
            c.addView(Button(this).apply {
                text = "Delete saved copy"
                stateListAnimator = null
                Ui.quietButton(this, palette, d, 11f)
                setOnClickListener {
                    store.remove(p.id)
                    rebuild()
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(6) })
        }
        addCard(c)
    }

    private fun publishAgain(p: SharedPage) {
        scope.launch {
            val service = PagesService()
            val out = withContext(Dispatchers.IO) { SharePages.publish(p, service) }
            store.upsert(out)
            if (out.published && out.url.isNotBlank()) {
                try {
                    val botId = BotPrefs.active(this@SharedPagesActivity, BotRules.ROOK_ID)
                    db.addLibrary(botId, LibraryRules.PAGE, LibraryRules.titleFromText(p.content), out.url, out.url, System.currentTimeMillis())
                    SyncHooks.saved()
                } catch (e: Exception) { }
            }
            if (out.published) Toast.makeText(this@SharedPagesActivity, "Page published.", Toast.LENGTH_SHORT).show()
            else Toast.makeText(this@SharedPagesActivity, out.error, Toast.LENGTH_LONG).show()
            rebuild()
        }
    }

    private fun removePage(p: SharedPage) {
        scope.launch {
            val service = PagesService()
            val out = withContext(Dispatchers.IO) { SharePages.remove(p, service) }
            if (out.error.startsWith(SharePages.REMOVE_FAILED_PREFIX)) {
                store.upsert(out)
                Toast.makeText(this@SharedPagesActivity, out.error, Toast.LENGTH_LONG).show()
            } else {
                store.remove(p.id)
                try {
                    for (it in db.libraryItems(0L)) if (it.kind == LibraryRules.PAGE && it.ref == p.url) db.deleteLibrary(it.id)
                    SyncHooks.saved()
                } catch (e: Exception) { }
                rebuild()
                showRemovedDialog(p.url)
            }
        }
    }

    /** After Remove page, keeps a way to open the old link fresh and see that it is gone. */
    private fun showRemovedDialog(url: String) {
        val d = AlertDialog.Builder(this)
            .setTitle("Page removed")
            .setMessage("The page file was deleted. The public link no longer works.")
            .setPositiveButton("OK", null)
            .setNeutralButton("Open link") { _, _ -> openLink(PageRules.afterRemoveUrl(url)) }
            .create()
        d.setOnShowListener {
            val p = palette
            fun walk(v: android.view.View) {
                if (v is Button) v.setTextColor(p.accentTop)
                else if (v is TextView) v.setTextColor(p.textPrimary)
                if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            d.window?.decorView?.let { walk(it) }
            d.window?.setBackgroundDrawable(Ui.cardBackground(resources.displayMetrics.density, p.cardTop, p.cardBottom, p.cardStroke, 20f, 1f))
        }
        d.show()
    }

    private fun copyLink(url: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("Rook page link", url))
        Toast.makeText(this, "Link copied.", Toast.LENGTH_SHORT).show()
    }

    private fun openLink(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            Toast.makeText(this, "Could not open the browser.", Toast.LENGTH_SHORT).show()
        }
    }
}
