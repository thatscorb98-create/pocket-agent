package com.corbin.pocketagent

import android.app.AlertDialog
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Small shared helpers for the v1.3.0 screens. */
internal object BotUi {
    fun chip(activity: AppCompatActivity, palette: Palette, text: String, selected: Boolean, color: Int = palette.accentTop): TextView =
        TextView(activity).apply {
            this.text = text
            textSize = 13f
            setTextColor(if (selected) palette.accentText else palette.textPrimary)
            background = if (selected) Ui.gradient(activity.resources.displayMetrics.density, palette.accentTop, palette.accentBottom, null, 0f, 12f)
            else Ui.rounded(activity.resources.displayMetrics.density, palette.trackFill, palette.cardStroke, 1f, 12f)
            setPadding((12 * activity.resources.displayMetrics.density).toInt(), (7 * activity.resources.displayMetrics.density).toInt(), (12 * activity.resources.displayMetrics.density).toInt(), (7 * activity.resources.displayMetrics.density).toInt())
            isClickable = true
        }

    fun wrapChips(activity: AppCompatActivity, chips: List<View>): LinearLayout {
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val params = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = (6 * activity.resources.displayMetrics.density).toInt()
        }
        for (c in chips.take(3)) row.addView(c, params)
        return row
    }

    fun date(at: Long): String = SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(at))
}

/** Reads the readable preview of a stored file. Works offline, never touches the network. */
internal object FileTexts {
    fun read(file: File, kind: String): String {
        return try {
            when (kind) {
                LibraryRules.IMAGE -> {
                    val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.absolutePath, b)
                    if (b.outWidth > 0) "${b.outWidth}x${b.outHeight}" else ""
                }
                LibraryRules.SHEET -> {
                    when (file.name.substringAfterLast('.', "").lowercase(Locale.US)) {
                        "csv", "tsv" -> file.readText().take(4000)
                        "xlsx" -> SheetReader.readXlsx(file.readBytes()).joinToString(" ") { sh -> sh.name + " " + SheetReader.toMarkdown(sh.rows.take(8), 12) }.take(4000)
                        else -> ""
                    }
                }
                LibraryRules.SLIDE -> SheetReader.readPptx(file.readBytes()).joinToString(" ") { it.replace("\n", " ") }.take(4000)
                LibraryRules.OTHER -> ""
                else -> file.readText().take(4000)
            }
        } catch (e: Exception) {
            ""
        }
    }
}

// =====================================================================================
// Bots screen: create, rename, recolour, archive, switch, group chats
// =====================================================================================
class BotsActivity : RookScreen("Bots") {
    private lateinit var db: MemoryDb
    private var formOpen = false
    private var editId = -1L
    private var nameIn: EditText? = null
    private var jobIn: EditText? = null
    private var color: String = "blue"
    private var groupFormOpen = false
    private var groupNameIn: EditText? = null
    private var groupPick = mutableSetOf<Long>()

    override fun onCreateScreen() {
        db = MemoryDb(this)
        if (mode == Mode.NORMAL && intent.getBooleanExtra("new_bot", false)) {
            val bots = db.bots()
            formOpen = true
            editId = -1L
            color = BotColors.keys[(bots.size) % BotColors.keys.size]
        }
        renderNow()
    }

    override fun onResume() {
        super.onResume()
        if (created) renderNow()
    }

    override fun renderNow() {
        column.removeAllViews()
        statusCard(message)
        val bots = db.bots()
        val incognito = mode == Mode.ABLITERATED
        column.addView(label(
            if (incognito) "Abliterated mode belongs to the phone, not a bot. Bots, memory and skills are off here. An incognito group chat can hold at most 2 bots and nothing from it is saved."
            else "Each bot has its own chat, memory shelf and skills. Tap a bot name in the chat header to come back here. Rook is the primary bot and cannot be deleted.",
            14f, palette.textSecondary
        ))
        val activeId = BotRules.resolveActive(bots, BotPrefs.active(this)).id

        // Tabs on the bots screen: Bots list and the active bot's private Library.
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val botsTab = BotUi.chip(this@BotsActivity, palette, "Bots", true)
        botsTab.setOnClickListener { renderNow() }
        tabs.addView(botsTab, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
        val libTab = BotUi.chip(this@BotsActivity, palette, "Library", false)
        libTab.setOnClickListener {
            startActivity(Intent(this, LibraryActivity::class.java).putExtra("mode", mode.name).putExtra("bot_id", activeId))
        }
        tabs.addView(libTab, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(4) })
        column.addView(tabs, gapTop(10))

        if (!incognito) {
            val newBtn = button(if (formOpen) "Close form" else "New bot", !formOpen)
            newBtn.setOnClickListener {
                formOpen = !formOpen
                if (formOpen) { editId = -1L; nameIn = null; jobIn = null; color = BotColors.keys[(bots.size) % BotColors.keys.size] }
                renderNow()
            }
            column.addView(newBtn, gapTop(12))
        }

        if (formOpen && !incognito) {
            val c = card()
            val editBot = if (editId > 0) db.bot(editId) else null
            c.addView(label(if (editId > 0) "Edit bot" else "Create a bot", 16f, palette.textPrimary, true))
            nameIn = field("Name", nameIn?.text?.toString() ?: editBot?.name.orEmpty())
            jobIn = field("One-line job (what is this bot for?)", jobIn?.text?.toString() ?: editBot?.job.orEmpty())
            c.addView(nameIn, gapTop(8))
            c.addView(jobIn, gapTop(8))
            c.addView(label("Colour", 13f, palette.textSecondary).apply { layoutParams = gapTop(10) })
            val colorRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            for (chunk in BotColors.keys.chunked(3)) {
                val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                for (k in chunk) {
                    val chip = BotUi.chip(this@BotsActivity, palette, BotColors.label(k), color == k)
                    chip.setOnClickListener { color = k; renderNow() }
                    line.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
                }
                colorRow.addView(line, gapTop(4))
            }
            c.addView(colorRow, gapTop(6))
            val save = button(if (editId > 0) "Save changes" else "Create bot")
            save.setOnClickListener {
                closeKeyboard()
                val name = nameIn?.text?.toString().orEmpty().trim()
                val job = jobIn?.text?.toString().orEmpty().trim()
                val err = BotRules.validate(name, job, bots, editId)
                if (err != null) {
                    message = err
                } else if (editId > 0) {
                    db.updateBot(editId, name, job, color)
                    SyncHooks.saved()
                    message = "Saved $name."
                    formOpen = false; editId = -1L; nameIn = null; jobIn = null
                } else {
                    val id = db.addBot(name, job, color, System.currentTimeMillis())
                    SyncHooks.saved()
                    message = "Created $name. Tap Switch to chat with it."
                    formOpen = false; nameIn = null; jobIn = null
                    if (id > 0) BotPrefs.setActive(this, BotPrefs.active(this)) // active bot stays until Corbin taps Switch
                }
                renderNow()
            }
            val cancel = button("Cancel", false)
            cancel.setOnClickListener { formOpen = false; editId = -1L; nameIn = null; jobIn = null; renderNow() }
            c.addView(buttonRow(save, cancel))
            addCard(c)
        }

        for (b in bots) {
            val c = card()
            val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val dot = View(this).apply { background = Ui.rounded(d, BotColors.of(b.color), null, 0f, 6f) }
            head.addView(dot, LinearLayout.LayoutParams(dp(12), dp(12)))
            val title = label(b.name, 16f, palette.textPrimary, true)
            title.setPadding(dp(8), 0, 0, 0)
            head.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val tag = when {
                b.id == BotRules.ROOK_ID -> "Primary"
                b.archived -> "Archived"
                b.id == activeId && !incognito -> "Active"
                else -> ""
            }
            if (tag.isNotBlank()) {
                val tv = BotUi.chip(this, palette, tag, tag == "Active")
                head.addView(tv)
            }
            c.addView(head)
            if (b.job.isNotBlank()) c.addView(label(b.job, 13.5f, palette.textSecondary).apply { layoutParams = gapTop(4) })
            val facts = db.factsFor(b.id).size
            val skillCount = db.skills(b.id).size
            val msgs = db.recentMessagesFor(b.id, 1000).size
            c.addView(label("$facts memory fact(s) · $skillCount skill(s) · $msgs chat message(s)", 12f, palette.textSecondary).apply { layoutParams = gapTop(4) })
            if (incognito) {
                c.addView(label("Switching and editing are off in Abliterated mode.", 12.5f, palette.textSecondary).apply { layoutParams = gapTop(6) })
                addCard(c)
                continue
            }
            val row1 = mutableListOf<Button>()
            if (b.id != activeId && !b.archived) {
                val sw = button("Switch")
                sw.setOnClickListener {
                    BotPrefs.setActive(this, b.id)
                    message = "Switched to ${b.name}. Open the chat to talk with it."
                    renderNow()
                }
                row1.add(sw)
            }
            val ed = button("Edit", false)
            ed.setOnClickListener {
                formOpen = true; editId = b.id; nameIn = null; jobIn = null; color = b.color
                renderNow()
            }
            row1.add(ed)
            val sk = button("Skills", false)
            sk.setOnClickListener { startActivity(Intent(this, SkillsActivity::class.java).putExtra("mode", mode.name).putExtra("bot_id", b.id)) }
            row1.add(sk)
            val lib = button("Library", false)
            lib.setOnClickListener { startActivity(Intent(this, LibraryActivity::class.java).putExtra("mode", mode.name).putExtra("bot_id", b.id)) }
            row1.add(lib)
            c.addView(buttonRow(*row1.toTypedArray()))
            if (BotRules.canArchive(b)) {
                val arch = button(if (b.archived) "Unarchive" else "Archive", false)
                arch.setOnClickListener {
                    db.setBotArchived(b.id, !b.archived)
                    SyncHooks.saved()
                    if (!b.archived && BotPrefs.active(this) == b.id) BotPrefs.setActive(this, BotRules.ROOK_ID)
                    message = if (b.archived) "Unarchived ${b.name}." else "Archived ${b.name}. Its chat, memory and skills are kept."
                    renderNow()
                }
                c.addView(arch, gapTop(8))
            } else {
                c.addView(label("Rook is the primary bot. It always exists and cannot be archived or deleted.", 12f, palette.textSecondary).apply { layoutParams = gapTop(8) })
            }
            addCard(c)
        }

        // Group chats
        val head = label("Group chats", 16f, palette.textPrimary, true).apply { layoutParams = gapTop(20) }
        column.addView(head)
        column.addView(label(
            if (incognito) "Incognito group chat: pick up to 2 bots. Messages are not saved anywhere."
            else "2 to 6 bots in one thread. Each bot can hand work to another with send_message, at most 3 hand-offs per message from you.",
            13f, palette.textSecondary
        ))
        if (!incognito) {
            for (t in db.threads()) {
                val c = card()
                c.addView(label(t.name, 15f, palette.textPrimary, true))
                val names = t.botIds.mapNotNull { id -> db.bot(id)?.name }.joinToString(", ")
                c.addView(label(names.ifBlank { "No bots" }, 12.5f, palette.textSecondary).apply { layoutParams = gapTop(3) })
                val open = button("Open chat")
                open.setOnClickListener { openThread(t.id) }
                val del = button("Delete", false)
                del.setOnClickListener {
                    db.deleteThread(t.id)
                    message = "Deleted group chat ${t.name}."
                    renderNow()
                }
                c.addView(buttonRow(open, del))
                addCard(c)
            }
        }
        val newGroup = button(if (groupFormOpen) "Close group form" else if (incognito) "New incognito group chat" else "New group chat", !groupFormOpen)
        newGroup.setOnClickListener { groupFormOpen = !groupFormOpen; groupNameIn = null; groupPick = mutableSetOf(); renderNow() }
        column.addView(newGroup, gapTop(12))

        if (groupFormOpen) {
            val c = card()
            c.addView(label(if (incognito) "Incognito group chat (max 2 bots)" else "New group chat", 15f, palette.textPrimary, true))
            groupNameIn = field("Group name", groupNameIn?.text?.toString().orEmpty())
            c.addView(groupNameIn, gapTop(8))
            val cap = GroupRules.maxBots(incognito)
            c.addView(label("Pick bots ($cap max)", 13f, palette.textSecondary).apply { layoutParams = gapTop(8) })
            val activeBots = bots.filter { !it.archived }
            for (b in activeBots) {
                val selected = b.id in groupPick
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                row.setPadding(0, dp(4), 0, dp(4))
                val dot = View(this).apply { background = Ui.rounded(d, BotColors.of(b.color), null, 0f, 6f) }
                row.addView(dot, LinearLayout.LayoutParams(dp(10), dp(10)))
                val tv = label((if (selected) "[x] " else "[ ] ") + b.name, 14f, if (selected) palette.textPrimary else palette.textSecondary)
                tv.setPadding(dp(8), 0, 0, 0)
                row.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.setOnClickListener {
                    if (selected) groupPick.remove(b.id)
                    else if (groupPick.size < cap) groupPick.add(b.id)
                    else message = if (incognito) "Abliterated mode allows at most $cap bots in the thread." else "A group chat allows at most $cap bots."
                    renderNow()
                }
                c.addView(row)
            }
            val create = button("Create group")
            create.setOnClickListener {
                closeKeyboard()
                val gname = groupNameIn?.text?.toString().orEmpty().trim()
                val ids = groupPick.toList()
                val err = GroupRules.validateThread(gname, ids, incognito)
                if (err != null) {
                    message = err
                    renderNow()
                } else if (incognito) {
                    groupFormOpen = false
                    startActivity(Intent(this, GroupChatActivity::class.java)
                        .putExtra("mode", mode.name).putExtra("thread_id", -1L).putExtra("name", gname)
                        .putExtra("bot_ids", ids.joinToString(",")))
                } else {
                    val id = db.addThread(gname, ids, System.currentTimeMillis())
                    groupFormOpen = false
                    message = "Created group chat $gname."
                    if (id > 0) openThread(id) else renderNow()
                }
            }
            val cancel = button("Cancel", false)
            cancel.setOnClickListener { groupFormOpen = false; renderNow() }
            c.addView(buttonRow(create, cancel))
            addCard(c)
        }
    }

    private fun openThread(threadId: Long) {
        startActivity(Intent(this, GroupChatActivity::class.java)
            .putExtra("mode", mode.name).putExtra("thread_id", threadId))
    }
}

// =====================================================================================
// Skills screen: list, add, edit, delete, copy to another bot
// =====================================================================================
class SkillsActivity : RookScreen("Skills") {
    private lateinit var db: MemoryDb
    private var botId: Long = BotRules.ROOK_ID
    private var editId = -1L
    private var nameIn: EditText? = null
    private var whenIn: EditText? = null
    private var stepsIn: EditText? = null

    override fun onCreateScreen() {
        db = MemoryDb(this)
        botId = intent.getLongExtra("bot_id", BotPrefs.active(this, BotRules.ROOK_ID))
        if (db.bot(botId) == null) botId = BotRules.ROOK_ID
        renderNow()
    }

    override fun onResume() {
        super.onResume()
        if (created) renderNow()
    }

    override fun renderNow() {
        column.removeAllViews()
        statusCard(message)
        val bots = db.bots().filter { !it.archived }
        val incognito = mode == Mode.ABLITERATED
        column.addView(label(
            if (incognito) "Abliterated mode belongs to the phone. Nothing from this session is saved to any bot's skills."
            else "Skills belong to one bot. A skill is a finished method in plain words: name, when to use, steps. The bot calls use_skill(name) to load it in a turn, and its reply says which skill it used.",
            14f, palette.textSecondary
        ))
        if (incognito) return
        val botRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }.apply { layoutParams = gapTop(10) }
        for (b in bots) {
            val chip = BotUi.chip(this@SkillsActivity, palette, b.name, b.id == botId)
            chip.setOnClickListener { botId = b.id; editId = -1L; nameIn = null; whenIn = null; stepsIn = null; renderNow() }
            botRow.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
        }
        column.addView(botRow)
        val bot = db.bot(botId) ?: return
        val skills = db.skills(botId)
        column.addView(label("${bot.name}: ${skills.size} skill(s)", 13f, palette.textSecondary).apply { layoutParams = gapTop(10) })

        val add = button(if (editId == -1L && stepsIn != null) "Close form" else "Write a skill by hand")
        add.setOnClickListener {
            if (editId == -1L && stepsIn != null) { stepsIn = null; nameIn = null; whenIn = null }
            else { editId = -1L; nameIn = null; whenIn = null; stepsIn = field("Steps in plain words", "") }
            renderNow()
        }
        column.addView(add, gapTop(10))

        if (stepsIn != null || editId > 0) {
            val c = card()
            c.addView(label(if (editId > 0) "Edit skill for ${bot.name}" else "New skill for ${bot.name}", 15f, palette.textPrimary, true))
            if (nameIn == null) nameIn = field("Name")
            if (whenIn == null) whenIn = field("When to use it")
            if (stepsIn == null) stepsIn = field("Steps in plain words", "")
            stepsIn!!.minLines = 4
            c.addView(nameIn, gapTop(8))
            c.addView(whenIn, gapTop(8))
            c.addView(stepsIn, gapTop(8))
            val save = button(if (editId > 0) "Save changes" else "Save skill")
            save.setOnClickListener {
                closeKeyboard()
                val name = nameIn?.text?.toString().orEmpty().trim()
                val w = whenIn?.text?.toString().orEmpty().trim()
                val s = stepsIn?.text?.toString().orEmpty().trim()
                val err = SkillRules.validate(name, w, s, db.skills(botId), editId)
                if (err != null) {
                    message = err
                } else {
                    if (editId > 0) db.updateSkill(editId, name, w, s, System.currentTimeMillis())
                    else db.addSkill(botId, name, w, s, System.currentTimeMillis())
                    SyncHooks.saved()
                    message = "Saved skill \"$name\" for ${bot.name}."
                    editId = -1L; nameIn = null; whenIn = null; stepsIn = null
                }
                renderNow()
            }
            val cancel = button("Cancel", false)
            cancel.setOnClickListener { editId = -1L; nameIn = null; whenIn = null; stepsIn = null; renderNow() }
            c.addView(buttonRow(save, cancel))
            addCard(c)
        }

        if (skills.isEmpty()) {
            column.addView(label("No skills saved for ${bot.name} yet.", 14f, palette.textSecondary).apply { layoutParams = gapTop(16) })
            return
        }
        for (s in skills) {
            val c = card()
            c.addView(label(s.name, 15.5f, palette.textPrimary, true))
            if (s.whenToUse.isNotBlank()) c.addView(label("When: ${s.whenToUse}", 13f, palette.textSecondary).apply { layoutParams = gapTop(4) })
            c.addView(label(s.steps, 14f, palette.textOnCard).apply { layoutParams = gapTop(6) })
            val edit = button("Edit", false)
            edit.setOnClickListener {
                editId = s.id
                nameIn = field("Name", s.name)
                whenIn = field("When to use it", s.whenToUse)
                stepsIn = field("Steps in plain words", s.steps, multiline = true)
                renderNow()
            }
            val copy = button("Copy", false)
            copy.setOnClickListener { copyDialog(s, bots.filter { it.id != botId }) }
            val del = dangerButton("Delete")
            del.setOnClickListener { db.deleteSkill(s.id); SyncHooks.saved(); message = "Deleted skill \"${s.name}\"."; renderNow() }
            c.addView(buttonRow(edit, copy, del))
            addCard(c)
        }
    }

    private fun copyDialog(skill: Skill, others: List<Bot>) {
        if (others.isEmpty()) {
            message = "No other bot to copy \"${skill.name}\" to. Create a bot first."
            renderNow()
            return
        }
        val names = others.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Copy \"${skill.name}\" to")
            .setItems(names) { _, which ->
                val target = others[which]
                val id = db.copySkill(skill.id, target.id, System.currentTimeMillis())
                message = if (id > 0) "Copied \"${skill.name}\" to ${target.name}." else "Could not copy \"${skill.name}\"."
                renderNow()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}

// =====================================================================================
// Search screen: one field across chats, bots, files, skills, routines, run history
// =====================================================================================
class SearchActivity : RookScreen("Search") {
    private lateinit var db: MemoryDb
    private var queryIn: EditText? = null
    private var results: List<SearchGroup> = emptyList()
    private var searched = false
    private var lastQuery = ""

    override fun onCreateScreen() {
        db = MemoryDb(this)
        renderNow()
    }

    override fun onResume() {
        super.onResume()
        if (created && searched) renderNow()
    }

    override fun renderNow() {
        column.removeAllViews()
        column.addView(label("Search works offline over what is stored on this phone: chats, bots, files, skills, routines and run history.", 13.5f, palette.textSecondary))
        val q = queryIn?.text?.toString().orEmpty()
        queryIn = field("Search everything stored", q)
        queryIn?.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        queryIn?.setOnEditorActionListener { _, _, _ -> doSearch(); true }
        column.addView(queryIn, gapTop(10))
        val go = button("Search")
        go.setOnClickListener { closeKeyboard(); doSearch() }
        column.addView(go, gapTop(10))
        if (!searched) {
            column.addView(label(SearchEngine.emptyMessage(""), 14f, palette.textSecondary).apply { layoutParams = gapTop(16) })
            return
        }
        if (results.isEmpty()) {
            column.addView(label(SearchEngine.emptyMessage(lastQuery), 14f, palette.textSecondary).apply { layoutParams = gapTop(16) })
            return
        }
        val total = results.sumOf { it.hits.size }
        column.addView(label("$total result(s) for \"$lastQuery\"", 13f, palette.textSecondary).apply { layoutParams = gapTop(14) })
        for (g in results) {
            column.addView(label(g.kind.label, 15f, palette.textPrimary, true).apply { layoutParams = gapTop(16) })
            for (h in g.hits) {
                val c = card()
                c.addView(label(h.title, 14.5f, palette.textPrimary, true))
                if (h.snippet.isNotBlank()) c.addView(label(h.snippet, 13.5f, palette.textOnCard).apply { layoutParams = gapTop(3) })
                c.addView(label("${h.botName} · ${BotUi.date(h.at)}", 12f, palette.textSecondary).apply { layoutParams = gapTop(4) })
                c.isClickable = true
                c.setOnClickListener { open(h) }
                addCard(c)
            }
        }
    }

    private fun doSearch() {
        val q = queryIn?.text?.toString().orEmpty().trim()
        lastQuery = q
        searched = true
        results = if (q.isBlank()) emptyList() else SearchEngine.search(q, collect())
        renderNow()
    }

    private fun collect(): SearchData {
        val bots = db.bots()
        val chats = db.botMessages() + db.groupSearchRows()
        val docsDir = getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS) ?: File(filesDir, "documents")
        val store = FileStore(docsDir, File(cacheDir, "incognito_files")) { false }
        val meta = db.fileMeta()
        val names = bots.associate { it.id to it.name }
        val files = store.newestFirst().map { f ->
            val m = meta[f.name]
            val bid = m?.first ?: BotRules.ROOK_ID
            val kind = LibraryRules.kindOf(f.name)
            FileRow(f.name, bid, names[bid] ?: "Rook", m?.second ?: f.lastModified(), kind, FileTexts.read(f, kind))
        }
        val skills = db.allSkills()
        val routines = db.activeJobs().map { RoutineRow(it.id, "Scheduled job", it.what, "${it.whenText} · ${if (it.periodic) "repeats every ${it.intervalMinutes} min" else "one time"}", it.createdAt) } +
            db.automations().map { RoutineRow(it.id, "Task", it.title, "${it.kind}: ${it.instruction} (${it.state})", it.createdAt) }
        val runs = db.allAutomationRuns(100).map { (r, title) -> RunRow(r.id, r.taskId, title, r.status, r.result, if (r.finishedAt > 0) r.finishedAt else r.startedAt) } +
            db.allJobResults().map { RunRow(it.id, it.jobId, "Job: ${it.jobText}", "done", it.resultText, it.createdAt) }
        return SearchData(bots, chats, files, skills, routines, runs)
    }

    private fun open(h: SearchHit) {
        when (h.kind) {
            SearchKind.BOT -> startActivity(Intent(this, BotsActivity::class.java).putExtra("mode", mode.name))
            SearchKind.CHAT -> {
                val botId = h.ref.toLongOrNull() ?: BotRules.ROOK_ID
                startActivity(Intent(this, MainActivity::class.java).setAction("com.corbin.pocketagent.OPEN_BOT").putExtra("bot_id", botId))
            }
            SearchKind.FILE -> startActivity(Intent(this, FileViewerActivity::class.java).putExtra("name", h.ref).putExtra("mode", mode.name))
            SearchKind.SKILL -> startActivity(Intent(this, SkillsActivity::class.java).putExtra("mode", mode.name).putExtra("bot_id", h.ref.toLongOrNull() ?: BotRules.ROOK_ID))
            SearchKind.ROUTINE -> startActivity(Intent(this, ScheduledActivity::class.java).putExtra("mode", mode.name))
            SearchKind.RUN -> startActivity(Intent(this, TasksActivity::class.java).putExtra("mode", mode.name))
        }
    }
}

// =====================================================================================
// Per-bot Library screen: every item one bot made or was given, grouped by recency.
// =====================================================================================
class LibraryActivity : RookScreen("Library") {
    private lateinit var db: MemoryDb
    private lateinit var fileStore: FileStore
    private var kindFilter: String = LibraryRules.ALL
    private var botFilter: Long = 0L
    private var perBot: Boolean = false
    private var query: String = ""
    private var searchIn: EditText? = null

    override fun onCreateScreen() {
        db = MemoryDb(this)
        val docsDir = getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS) ?: File(filesDir, "documents")
        fileStore = FileStore(docsDir, File(cacheDir, "incognito_files")) { false }
        val requested = intent.getLongExtra("bot_id", 0L)
        if (requested > 0L) {
            perBot = true
            botFilter = requested
        }
        renderNow()
    }

    override fun onResume() {
        super.onResume()
        if (created) renderNow()
    }

    override fun renderNow() {
        column.removeAllViews()
        statusCard(message)
        if (mode == Mode.ABLITERATED) {
            column.addView(label(
                "Library is off in Abliterated mode. Nothing is recorded and nothing is listed.",
                15f, palette.textSecondary
            ))
            return
        }
        val bots = db.bots()
        val names = bots.associate { it.id to it.name }
        ensureItems(bots)
        val base = db.libraryItems(0L).filter { if (perBot) it.botId == botFilter else true }
        val scoped = if (!perBot && botFilter > 0L) base.filter { it.botId == botFilter } else base
        val scopeName = if (perBot) (names[botFilter] ?: "This bot") else if (botFilter > 0L) (names[botFilter] ?: "Bot") else "All bots"
        column.addView(label(
            if (perBot) "$scopeName's Library. Private to this bot: files, pages, images, links and results it made or was given. Long-press an item to pin, rename or delete."
            else "Every bot's Library in one place. Pick a bot below to see only its private items. Long-press an item to pin, rename or delete.",
            13.5f, palette.textSecondary
        ))

        // Search by title or bot name.
        val current = searchIn?.text?.toString() ?: query
        val sf = field("Search title or bot name", current)
        searchIn = sf
        column.addView(sf, gapTop(10))
        val doSearch = button("Search")
        doSearch.setOnClickListener {
            closeKeyboard()
            query = searchIn?.text?.toString().orEmpty().trim()
            renderNow()
        }
        val clear = button("Clear", false)
        clear.setOnClickListener {
            closeKeyboard()
            query = ""
            searchIn?.setText("")
            renderNow()
        }
        column.addView(buttonRow(doSearch, clear))

        // Bot filter (all-bots menu entry only). A bot's own Library tab is locked to that bot.
        if (!perBot) {
            val botRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val entries = listOf(0L to "All bots") + bots.map { it.id to it.name }
            for ((id, nm) in entries) {
                val chip = BotUi.chip(this@LibraryActivity, palette, nm, botFilter == id)
                chip.setOnClickListener { botFilter = id; renderNow() }
                botRow.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
            }
            val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(botRow) }
            column.addView(hs, gapTop(10))
        }

        // Type filters with counts.
        val counts = LibraryRules.counts(scoped)
        val kindRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((k, labelText) in LibraryRules.typeChips) {
            val chip = BotUi.chip(this@LibraryActivity, palette, "$labelText ${counts[k] ?: 0}", kindFilter == k)
            chip.setOnClickListener { kindFilter = k; renderNow() }
            kindRow.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        }
        val kindHs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(kindRow) }
        column.addView(kindHs, gapTop(8))

        column.addView(label("$scopeName: ${scoped.size} item(s)", 12.5f, palette.textSecondary).apply { layoutParams = gapTop(8) })

        val filtered = LibraryRules.filterEntries(scoped, kindFilter, query, names)
        if (filtered.isEmpty()) {
            val empty = when {
                scoped.isEmpty() -> if (perBot) "$scopeName's Library is empty. Files, images, pages and results this bot makes appear here." else "No Library items yet. Files, images, pages and results each bot makes appear here."
                query.isNotBlank() -> "No items match \"$query\" in $scopeName's Library."
                else -> "No ${LibraryRules.typeChips.firstOrNull { it.first == kindFilter }?.second?.lowercase(Locale.US) ?: "items"} in $scopeName's Library."
            }
            column.addView(label(empty, 14f, palette.textSecondary).apply { layoutParams = gapTop(18) })
            return
        }

        // Pinned row at the top.
        val pinned = LibraryRules.pinned(filtered)
        if (pinned.isNotEmpty()) {
            column.addView(label("Pinned", 15.5f, palette.textPrimary, true).apply { layoutParams = gapTop(16) })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (item in pinned) {
                val pc = card()
                pc.layoutParams = LinearLayout.LayoutParams(dp(168), ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(10) }
                val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                head.addView(typeIcon(item.kind), LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(6) })
                val t = label(item.title.take(38), 13.5f, palette.textPrimary, true)
                t.maxLines = 2
                t.ellipsize = android.text.TextUtils.TruncateAt.END
                head.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                pc.addView(head)
                pc.addView(label("${LibraryRules.kindLabel(item.kind)} · ${names[item.botId] ?: "Rook"} · pinned", 11.5f, palette.textSecondary).apply { layoutParams = gapTop(4) })
                pc.setOnClickListener { openItem(item) }
                pc.setOnLongClickListener { showItemMenu(item); true }
                row.addView(pc)
            }
            val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) }
            column.addView(hs, gapTop(8))
        }

        // Recency groups, newest first. Pinned items are not repeated.
        val now = System.currentTimeMillis()
        for ((groupName, rows) in LibraryRules.grouped(LibraryRules.unpinned(filtered), now)) {
            column.addView(label(groupName, 15.5f, palette.textPrimary, true).apply { layoutParams = gapTop(16) })
            for (item in rows) addItemCard(item, names[item.botId] ?: "Rook")
        }
    }

    private fun ensureItems(bots: List<Bot>) {
        try {
            val ids = bots.map { it.id }.toSet()
            val existing = db.libraryItems(0L).map { Triple(it.botId, it.kind, it.ref) }.toHashSet()
            for ((name, pair) in db.fileMeta()) {
                if (pair.first !in ids) continue
                val kind = LibraryRules.libraryKindOf(name)
                if (Triple(pair.first, kind, name) in existing) continue
                if (fileStore.find(name) != null) db.addLibrary(pair.first, kind, name, name, "", pair.second)
            }
            for (r in db.syncMessageRows()) {
                if (r.role != "assistant" || r.botId !in ids) continue
                for (url in LibraryRules.extractLinks(r.content)) {
                    if (Triple(r.botId, LibraryRules.LINK, url) in existing) continue
                    db.addLibrary(r.botId, LibraryRules.LINK, LibraryRules.host(url), url, LibraryRules.previewLine(r.content), r.createdAt)
                }
            }
        } catch (e: Exception) { }
    }

    private fun typeIcon(kind: String): ImageView = ImageView(this).apply {
        setImageResource(when (kind) {
            LibraryRules.PAGE -> R.drawable.ic_globe
            LibraryRules.IMAGE -> R.drawable.ic_library
            LibraryRules.LINK -> R.drawable.ic_share
            LibraryRules.RESULT -> R.drawable.ic_star
            else -> R.drawable.ic_file
        })
        imageTintList = android.content.res.ColorStateList.valueOf(palette.accentTop)
        contentDescription = LibraryRules.kindLabel(kind)
    }

    private fun factFor(item: LibraryEntry): String {
        return when (item.kind) {
            LibraryRules.FILE -> {
                val f = fileStore.find(item.ref)
                if (f != null) LibraryRules.fileFact(item.ref, f.length()) else "File · missing"
            }
            LibraryRules.IMAGE -> {
                val f = fileStore.find(item.ref)
                if (f == null) "Image · missing"
                else {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    try { BitmapFactory.decodeFile(f.absolutePath, opts) } catch (e: Exception) { }
                    if (opts.outWidth > 0 && opts.outHeight > 0) "Image · ${opts.outWidth} x ${opts.outHeight}"
                    else "Image · ${LibraryRules.sizeText(f.length())}"
                }
            }
            LibraryRules.PAGE -> LibraryRules.pageFact(item.ref.ifBlank { item.preview })
            LibraryRules.LINK -> LibraryRules.linkFact(item.ref)
            LibraryRules.RESULT -> "Result · " + (item.preview.ifBlank { LibraryRules.previewLine(item.ref) })
            else -> item.preview
        }
    }

    private fun addItemCard(item: LibraryEntry, botName: String) {
        val c = card()
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        if (item.kind == LibraryRules.IMAGE) {
            val f = fileStore.find(item.ref)
            val bm = if (f != null) try { BitmapFactory.decodeFile(f.absolutePath) } catch (e: Exception) { null } else null
            if (bm != null) {
                val iv = ImageView(this)
                iv.setImageBitmap(bm)
                iv.scaleType = ImageView.ScaleType.CENTER_CROP
                head.addView(iv, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(10) })
            } else head.addView(typeIcon(item.kind), LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(10) })
        } else head.addView(typeIcon(item.kind), LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(10) })
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = label(item.title, 14.5f, palette.textPrimary, true)
        title.maxLines = 2
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        titles.addView(title)
        titles.addView(label("${LibraryRules.kindLabel(item.kind)} · $botName · ${BotUi.date(item.at)}", 12f, palette.textSecondary).apply { layoutParams = gapTop(2) })
        head.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        c.addView(head)
        val fact = factFor(item)
        if (fact.isNotBlank()) {
            val ft = label(fact, 13f, palette.textOnCard)
            ft.maxLines = 2
            ft.ellipsize = android.text.TextUtils.TruncateAt.END
            c.addView(ft, gapTop(6))
        }
        c.isClickable = true
        c.setOnClickListener { openItem(item) }
        c.setOnLongClickListener { showItemMenu(item); true }
        addCard(c)
    }

    private fun openItem(item: LibraryEntry) {
        when (item.kind) {
            LibraryRules.FILE, LibraryRules.IMAGE -> {
                if (item.ref.isBlank()) { message = "That file has no name."; renderNow() }
                else startActivity(Intent(this, FileViewerActivity::class.java).putExtra("name", item.ref).putExtra("mode", mode.name))
            }
            LibraryRules.PAGE, LibraryRules.LINK -> {
                if (item.ref.isBlank()) { message = "That link is empty."; renderNow() }
                else startActivity(Intent(this, BrowserActivity::class.java).putExtra("url", item.ref).putExtra("mode", mode.name))
            }
            LibraryRules.RESULT -> {
                startActivity(Intent(this, MainActivity::class.java).setAction("com.corbin.pocketagent.OPEN_BOT").putExtra("bot_id", item.botId))
            }
        }
    }

    private fun showItemMenu(item: LibraryEntry) {
        val options = arrayOf(if (item.pinned) "Unpin" else "Pin", "Rename", "Delete")
        AlertDialog.Builder(this)
            .setTitle(item.title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        try {
                            db.setLibraryPinned(item.id, !item.pinned, System.currentTimeMillis())
                            SyncHooks.saved()
                            message = if (item.pinned) "Unpinned \"${item.title}\"." else "Pinned \"${item.title}\"."
                        } catch (e: Exception) { message = "Could not update the pin." }
                        renderNow()
                    }
                    1 -> renameDialog(item)
                    2 -> deleteDialog(item)
                }
            }
            .show()
    }

    private fun renameDialog(item: LibraryEntry) {
        val input = field("New title", item.title)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), 0)
            addView(input)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Rename item")
            .setView(box)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val title = input.text.toString().trim()
            if (title.isEmpty()) {
                input.error = "Type a title."
            } else {
                try {
                    db.renameLibrary(item.id, title, System.currentTimeMillis())
                    SyncHooks.saved()
                    message = "Renamed to \"$title\"."
                } catch (e: Exception) { message = "Could not rename the item." }
                dialog.dismiss()
                renderNow()
            }
        }
    }

    private fun deleteDialog(item: LibraryEntry) {
        if (item.kind == LibraryRules.PAGE) {
            AlertDialog.Builder(this)
                .setTitle("Delete shared page?")
                .setMessage("Remove \"${item.title}\" from the Library?\n\nThis page is public at:\n${item.ref}\n\nTap \"Remove page too\" to delete the public page as well. Tap \"Keep page\" to remove only the Library item.")
                .setPositiveButton("Remove page too") { _, _ -> deleteItem(item, deletePublicPage = true) }
                .setNegativeButton("Keep page") { _, _ ->
                    try {
                        db.deleteLibrary(item.id)
                        SyncHooks.saved()
                        message = "Deleted \"${item.title}\" from the Library. The public page is still up."
                    } catch (e: Exception) { message = "Could not delete the item." }
                    renderNow()
                }
                .setNeutralButton("Cancel", null)
                .show()
            return
        }
        val messageText = when (item.kind) {
            LibraryRules.FILE, LibraryRules.IMAGE -> "Delete \"${item.title}\" from this bot's Library and from the Files folder?"
            else -> "Remove \"${item.title}\" from this bot's Library?"
        }
        AlertDialog.Builder(this)
            .setTitle(if (item.kind == LibraryRules.FILE || item.kind == LibraryRules.IMAGE) "Delete file?" else "Delete item?")
            .setMessage(messageText)
            .setPositiveButton("Delete") { _, _ -> deleteItem(item, deletePublicPage = false) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun deleteItem(item: LibraryEntry, deletePublicPage: Boolean) {
        if (item.kind == LibraryRules.PAGE && deletePublicPage) {
            lifecycleScope.launch {
                val pages = SharedPagesStore(File(filesDir, "shared_pages.json"))
                val page = pages.all().firstOrNull { it.url == item.ref }
                if (page == null) {
                    try {
                        db.deleteLibrary(item.id)
                        SyncHooks.saved()
                        message = "Deleted \"${item.title}\" from the Library. No saved public page matched it, so nothing was removed online."
                    } catch (e: Exception) { message = "Could not delete the item." }
                    renderNow()
                    return@launch
                }
                val out = withContext(Dispatchers.IO) { SharePages.remove(page, PagesService()) }
                if (out.error.isEmpty()) {
                    try {
                        pages.remove(page.id)
                        db.deleteLibrary(item.id)
                        SyncHooks.saved()
                        message = "Deleted \"${item.title}\" and removed the public page."
                    } catch (e: Exception) { message = "Removed the public page, but could not delete the Library item." }
                } else {
                    message = out.error + " The item is still in the Library."
                }
                renderNow()
            }
            return
        }
        try {
            if (item.kind == LibraryRules.FILE || item.kind == LibraryRules.IMAGE) {
                fileStore.find(item.ref)?.delete()
                db.syncFileDelete(item.ref)
            }
            db.deleteLibrary(item.id)
            SyncHooks.saved()
            message = "Deleted \"${item.title}\"."
        } catch (e: Exception) {
            message = "Could not delete \"${item.title}\"."
        }
        renderNow()
    }
}

// =====================================================================================
// Group chat: 2-6 bots in one thread, @ mention, hand-offs capped at 3
// =====================================================================================
class GroupChatActivity : AppCompatActivity() {
    private lateinit var palette: Palette
    private var mode: Mode = Mode.NORMAL
    private lateinit var db: MemoryDb
    private lateinit var fileStore: FileStore
    private lateinit var column: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var sendButton: Button
    private lateinit var titleView: TextView
    private lateinit var subView: TextView
    private lateinit var statusView: TextView
    private var threadId: Long = -1L
    private var threadName: String = "Group chat"
    private var bots: List<Bot> = emptyList()
    private var busy = false
    private var activeJob: Job? = null
    private val client = ModelClient()
    private val messages = mutableListOf<GroupMessage>()

    private val incognito: Boolean get() = mode == Mode.ABLITERATED

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        JobApp.context = applicationContext
        mode = if (intent.getStringExtra("mode") == Mode.ABLITERATED.name) Mode.ABLITERATED else Mode.NORMAL
        palette = Palettes.forMode(mode)
        db = MemoryDb(this)
        val docsDir = getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS) ?: File(filesDir, "documents")
        fileStore = FileStore(docsDir, File(cacheDir, "incognito_files")) { incognito }
        threadId = intent.getLongExtra("thread_id", -1L)
        val thread = if (threadId > 0) db.thread(threadId) else null
        val ids: List<Long> = thread?.botIds ?: db.threadBotIds(intent.getStringExtra("bot_ids").orEmpty())
        threadName = thread?.name ?: intent.getStringExtra("name") ?: "Group chat"
        val allBots = db.bots()
        bots = ids.mapNotNull { id -> allBots.firstOrNull { it.id == id } }
        if (incognito) bots = bots.take(GroupRules.ABL_MAX_BOTS)

        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val root = FrameLayout(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), 0)
        }
        root.addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
        Ui.applyEdgeToEdge(this, root, content) { scrollToBottom() }
        root.background = Ui.screenBackground(palette)

        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(56) }
        val back = ImageButton(this).apply { setImageResource(R.drawable.ic_arrow_back); contentDescription = "Back"; background = null }
        Ui.iconButton(back, palette, d)
        back.setOnClickListener { finish() }
        bar.addView(back, LinearLayout.LayoutParams(dp(40), dp(40)))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), 0, 0, 0) }
        titleView = TextView(this).apply { text = threadName; textSize = 17f; setTypeface(typeface, Typeface.BOLD); setTextColor(palette.textPrimary) }
        subView = TextView(this).apply {
            text = bots.joinToString(", ") { it.name } + if (incognito) " · incognito" else ""
            textSize = 12f
            setTextColor(palette.textSecondary)
        }
        titles.addView(titleView)
        titles.addView(subView)
        bar.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(bar)

        scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(16)) }
        scroll.addView(column)
        content.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0).apply { weight = 1f })

        statusView = TextView(this).apply {
            textSize = 12.5f
            setTextColor(palette.textSecondary)
            visibility = View.GONE
            setPadding(0, dp(4), 0, dp(4))
        }
        content.addView(statusView)

        val inputBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.gradient(d, palette.inputBarFill, palette.inputFill, palette.inputBarStroke, 1f, 24f)
            Ui.elevate(this, d, 6f, null)
            setPadding(dp(12), dp(4), dp(6), dp(4))
        }
        input = EditText(this).apply {
            hint = if (incognito) "Incognito group: @ name to mention..." else "Message the group, @ name to mention..."
            textSize = 15f
            setTextColor(palette.inputText)
            setHintTextColor(palette.inputHint)
            background = null
            setSingleLine(false)
            maxLines = 4
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        inputBar.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        sendButton = Button(this).apply {
            text = "Send"; isAllCaps = false; textSize = 13f; minWidth = 0; minHeight = dp(40); stateListAnimator = null
            Ui.primaryButton(this, palette, d, 14f)
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        sendButton.setOnClickListener { send() }
        inputBar.addView(sendButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        content.addView(inputBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })

        if (!incognito && threadId > 0) {
            messages.addAll(db.groupMessages(threadId))
        }
        if (messages.isEmpty()) addSystem("Group chat: ${bots.joinToString(", ") { it.name }}. Mention a bot with @Name, or just send; every bot answers. At most ${GroupRules.MAX_HANDOFFS} hand-offs per message.")
        else renderAll()
    }

    private fun addSystem(text: String) {
        messages.add(GroupMessage(-1L, threadId, 0L, "", "", text, false, System.currentTimeMillis()))
        renderAll()
    }

    private fun addBubble(bot: Bot, text: String) {
        val m = GroupMessage(-1L, threadId, bot.id, bot.name, bot.color, text, false, System.currentTimeMillis())
        if (!incognito && threadId > 0) {
            val id = db.addGroupMessage(threadId, bot.id, bot.name, bot.color, text, false, m.at)
            messages.add(m.copy(id = id))
        } else messages.add(m)
        renderAll()
    }

    private fun addUser(text: String) {
        val m = GroupMessage(-1L, threadId, 0L, "You", "", text, true, System.currentTimeMillis())
        if (!incognito && threadId > 0) {
            val id = db.addGroupMessage(threadId, 0L, "You", "", text, true, m.at)
            messages.add(m.copy(id = id))
        } else messages.add(m)
        renderAll()
    }

    private fun renderAll() {
        column.removeAllViews()
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        for (m in messages) {
            if (m.isUser) {
                val tv = TextView(this).apply {
                    text = m.text
                    textSize = 15f
                    setTextColor(palette.textOnUser)
                    setLineSpacing(3f * d, 1f)
                    background = Ui.cardBackground(d, palette.userTop, palette.userBottom, palette.userStroke, 20f)
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                }
                column.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.END
                    topMargin = dp(8)
                })
            } else if (m.botId == 0L) {
                val tv = TextView(this).apply {
                    text = m.text
                    textSize = 12.5f
                    setTextColor(palette.textSecondary)
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(6), dp(4), dp(6), dp(4))
                }
                column.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
            } else {
                val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                val name = TextView(this).apply {
                    text = m.senderName
                    textSize = 12.5f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(BotColors.of(m.color))
                    setPadding(dp(4), 0, 0, dp(2))
                }
                box.addView(name)
                val tv = TextView(this).apply {
                    text = m.text
                    textSize = 15f
                    setTextColor(palette.textOnCard)
                    setLineSpacing(3f * d, 1f)
                    background = Ui.cardBackground(d, palette.cardTop, palette.cardBottom, BotColors.of(m.color), 20f)
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                }
                box.addView(tv)
                column.addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(8)
                    marginEnd = dp(24)
                })
            }
        }
        scrollToBottom()
    }

    private fun scrollToBottom() {
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun setStatus(text: String) {
        statusView.text = text
        statusView.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
    }

    private fun send() {
        if (busy) return
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        if (bots.size < GroupRules.MIN_BOTS) {
            addSystem("This group needs at least ${GroupRules.MIN_BOTS} bots. Go back to Bots and add another bot.")
            return
        }
        input.setText("")
        addUser(text)
        val scope = if (mode == Mode.ABLITERATED) listOfNotNull(CustomEndpointStore.endpoint(this) ?: BuiltInKeys.abliteratedEndpoint())
        else BuiltInKeys.normalEndpoints()
        if (scope.isEmpty()) {
            addSystem(if (incognito) "Abliterated mode needs its built-in model key or a custom endpoint in Settings."
            else "This build has no built-in model key, so the bots cannot answer.")
            return
        }
        busy = true
        sendButton.isEnabled = false
        sendButton.alpha = 0.55f
        val queueTargets = GroupRules.targets(text, bots)
        activeJob = lifecycleScope.launch {
            var handoffsDone = 0
            var mentionNote = if (GroupRules.mentions(text, bots).isNotEmpty()) "" else ""
            val queue = ArrayDeque<Pair<Bot, String>>()
            for (b in queueTargets) queue.add(b to text)
            try {
                while (queue.isNotEmpty()) {
                    val (bot, incoming) = queue.removeFirst()
                    setStatus("${bot.name} is thinking...")
                    val team = GroupTeamOps(bots, bot.name, GroupRules.MAX_HANDOFFS - handoffsDone)
                    val used = mutableListOf<String>()
                    val botMemory = MemoryService(db, incognito = { incognito }, botId = bot.id)
                    val tools = ToolRunner(
                        memory = botMemory,
                        files = fileStore,
                        team = team,
                        agentName = bot.name,
                        depth = 1,
                        onSkillUsed = { n -> used.add(n) }
                    )
                    val skills = if (incognito) emptyList() else db.skills(bot.id)
                    val memBlock = if (incognito) "" else botMemory.promptBlock(incoming)
                    val system = BotPrompt.group(bot, memBlock, skills, bots.filter { it.id != bot.id }, GroupRules.MAX_HANDOFFS - handoffsDone)
                    val history = listOf(ChatMessage("user", incoming))
                    val reply = Agent(client).run(
                        endpoints = scope,
                        maxSteps = 8,
                        history = history,
                        tools = tools,
                        system = system,
                        onStepStart = { label -> setStatus("${bot.name}: ${label.take(50)}") },
                        onStepEnd = { _, _, _ -> }
                    )
                    val shown = reply + SkillRules.feedbackLine(used)
                    addBubble(bot, shown)
                    if (team.limitHit) addSystem(GroupRules.limitReachedLine(GroupRules.MAX_HANDOFFS))
                    for ((toName, hText) in team.handoffs) {
                        val target = bots.firstOrNull { it.name.equals(toName, ignoreCase = true) }
                        handoffsDone++
                        if (target != null) {
                            addSystem("${bot.name} → ${target.name}: ${hText.replace(Regex("\\s+"), " ").take(140)}")
                            queue.add(target to GroupRules.handoffMessage(bot, hText))
                        }
                    }
                }
                if (handoffsDone >= GroupRules.MAX_HANDOFFS) addSystem("Hand-off cap reached (${GroupRules.MAX_HANDOFFS}). Waiting for Corbin.")
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                addSystem("Model call failed: ${e.message ?: "unknown error"}")
            } finally {
                setStatus("")
                busy = false
                sendButton.isEnabled = true
                sendButton.alpha = 1f
                activeJob = null
            }
        }
    }

    override fun onDestroy() {
        activeJob?.cancel()
        super.onDestroy()
    }
}
