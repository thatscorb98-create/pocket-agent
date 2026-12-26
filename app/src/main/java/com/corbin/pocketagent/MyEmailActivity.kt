package com.corbin.pocketagent

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Piece 33: Rook's own email address, inbox and approval-gated send/reply.
 * Plain text only; no remote images are loaded. Abliterated shows only "Email: off".
 */
class MyEmailActivity : AppCompatActivity() {
    private var mode: Mode = Mode.NORMAL
    private fun incognito(): Boolean = mode == Mode.ABLITERATED

    private lateinit var palette: Palette
    private var d = 1f
    private lateinit var addressText: TextView
    private lateinit var emailStatus: TextView
    private lateinit var retryButton: Button
    private lateinit var fromLine: TextView
    private lateinit var toEdit: EditText
    private lateinit var subjectEdit: EditText
    private lateinit var bodyEdit: EditText
    private lateinit var composeStatus: TextView
    private lateinit var sentState: TextView
    private lateinit var inboxStatus: TextView
    private lateinit var inboxContainer: LinearLayout
    private lateinit var openCard: LinearLayout
    private lateinit var openText: TextView
    private lateinit var openReply: Button
    private lateinit var openRead: Button
    private lateinit var openDelete: Button
    private lateinit var scroll: ScrollView

    private var messages: List<EmailMessage> = emptyList()
    private var openMessage: EmailMessage? = null
    private val draftId = "my-email-draft"
    private var loading = false

    private fun dp(v: Int): Int = (v * d).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = if (intent?.getStringExtra("mode") == Mode.ABLITERATED.name) Mode.ABLITERATED else Mode.NORMAL
        palette = Palettes.forMode(mode)
        d = resources.displayMetrics.density
        OwnEmailRuntime.init(this)

        scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }
        Ui.applyEdgeToEdge(this, scroll, scroll)
        Ui.styleScreen(scroll, palette)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(28))
        }
        scroll.addView(column, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(scroll)

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
        }
        val back = ImageButton(this).apply {
            setImageResource(R.drawable.ic_arrow_back)
            background = null
            contentDescription = "Back"
            setOnClickListener { finish() }
        }
        Ui.iconButton(back, palette, d)
        top.addView(back, LinearLayout.LayoutParams(dp(40), dp(40)))
        top.addView(TextView(this).apply {
            text = "My email"
            textSize = 19f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.textPrimary)
            setPadding(dp(8), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        column.addView(top)

        if (mode == Mode.ABLITERATED) {
            val card = card()
            card.addView(TextView(this).apply {
                text = "My email"
                textSize = 16f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(palette.textPrimary)
            })
            card.addView(TextView(this).apply {
                text = OwnEmailRules.ABL_OFF
                textSize = 18f
                setTextColor(palette.textPrimary)
                setPadding(0, dp(8), 0, 0)
            })
            card.addView(TextView(this).apply {
                text = "Abliterated mode: email is off. Rook has no address here, creates no inbox, reads no mail and sends nothing."
                textSize = 14f
                setTextColor(palette.textSecondary)
                setPadding(0, dp(6), 0, 0)
                setLineSpacing(dp(2).toFloat(), 1f)
            })
            column.addView(card)
            return
        }

        // Small "My email" card with Copy.
        val emailCard = card()
        emailCard.addView(TextView(this).apply {
            text = "My email"
            textSize = 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.textPrimary)
        })
        val addressRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        addressText = TextView(this).apply {
            text = if (incognito()) OwnEmailRules.ABL_OFF else "Setting up Rook's address..."
            textSize = 17f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.textPrimary)
            setTextIsSelectable(true)
        }
        addressRow.addView(addressText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val copy = Button(this).apply { text = "Copy"; isAllCaps = false }
        Ui.quietButton(copy, palette, d, 12f)
        copy.setOnClickListener {
            val address = OwnEmailRuntime.address()
            if (address.isBlank()) {
                Toast.makeText(this, "No address to copy yet.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val cm = getSystemService(ClipboardManager::class.java)
            cm?.setPrimaryClip(ClipData.newPlainText("Rook email", address))
            Toast.makeText(this, "Address copied.", Toast.LENGTH_SHORT).show()
        }
        addressRow.addView(copy, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)))
        emailCard.addView(addressRow)
        emailStatus = TextView(this).apply {
            text = "Rook sends and receives here. Only Corbin's yes on the approval card sends email."
            textSize = 13f
            setTextColor(palette.textSecondary)
            setPadding(0, dp(4), 0, 0)
        }
        emailCard.addView(emailStatus)
        retryButton = Button(this).apply { text = "Try again"; isAllCaps = false; visibility = View.GONE }
        Ui.quietButton(retryButton, palette, d, 12f)
        retryButton.setOnClickListener { loadMail(showStatus = true) }
        emailCard.addView(retryButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply { topMargin = dp(4) })
        column.addView(emailCard)

        // Compose card: Rook writes, Corbin reads the full draft, then approves or denies.
        val composeCard = card()
        composeCard.addView(TextView(this).apply {
            text = "Write an email"
            textSize = 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.textPrimary)
        })
        fromLine = TextView(this).apply {
            text = "From: ${OwnEmailRuntime.address().ifBlank { "(no address yet)" }}"
            textSize = 13f
            setTextColor(palette.textSecondary)
            setPadding(0, dp(4), 0, dp(6))
        }
        composeCard.addView(fromLine)
        toEdit = field("Recipient email", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, false)
        composeCard.addView(toEdit)
        subjectEdit = field("Subject", InputType.TYPE_CLASS_TEXT, false)
        composeCard.addView(subjectEdit)
        bodyEdit = field("Write your message", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, true)
        composeCard.addView(bodyEdit)
        composeStatus = TextView(this).apply {
            text = ""
            textSize = 13f
            setTextColor(palette.textSecondary)
            setPadding(0, dp(6), 0, 0)
        }
        composeCard.addView(composeStatus)
        sentState = TextView(this).apply {
            text = ""
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.textPrimary)
            setPadding(0, dp(6), 0, 0)
            visibility = View.GONE
        }
        composeCard.addView(sentState)
        val review = Button(this).apply { text = "Review draft"; isAllCaps = false }
        Ui.primaryButton(review, palette, d, 12f)
        review.setOnClickListener { reviewDraft() }
        composeCard.addView(review, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(8) })
        column.addView(composeCard)

        // Opened message card: whole plain-text body only.
        openCard = card()
        openCard.visibility = View.GONE
        openText = TextView(this).apply {
            textSize = 14f
            setTextColor(palette.textPrimary)
            setLineSpacing(dp(2).toFloat(), 1f)
            setTextIsSelectable(true)
        }
        openCard.addView(openText)
        val openRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        openRead = Button(this).apply { text = "Mark read"; isAllCaps = false }
        openReply = Button(this).apply { text = "Reply"; isAllCaps = false }
        openDelete = Button(this).apply { text = "Delete"; isAllCaps = false }
        for (b in listOf(openRead, openReply, openDelete)) Ui.quietButton(b, palette, d, 11f)
        openRead.setOnClickListener { markOpenRead() }
        openReply.setOnClickListener { replyToOpen() }
        openDelete.setOnClickListener { confirmDeleteOpen() }
        openRow.addView(openRead, LinearLayout.LayoutParams(0, dp(40), 1f))
        openRow.addView(openReply, LinearLayout.LayoutParams(0, dp(40), 1f))
        openRow.addView(openDelete, LinearLayout.LayoutParams(0, dp(40), 1f))
        openCard.addView(openRow)
        column.addView(openCard)

        // Inbox list.
        val inboxHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, 0)
        }
        inboxHead.addView(TextView(this).apply {
            text = "Inbox"
            textSize = 17f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.textPrimary)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val refresh = Button(this).apply { text = "Refresh"; isAllCaps = false }
        Ui.quietButton(refresh, palette, d, 12f)
        refresh.setOnClickListener { loadInboxOnly() }
        inboxHead.addView(refresh, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)))
        column.addView(inboxHead)
        inboxStatus = TextView(this).apply {
            text = ""
            textSize = 13f
            setTextColor(palette.textSecondary)
            setPadding(0, dp(2), 0, dp(4))
        }
        column.addView(inboxStatus)
        inboxContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(inboxContainer)

        restoreDraft()
        loadMail(showStatus = true)
    }

    override fun onPause() {
        super.onPause()
        if (mode == Mode.NORMAL) saveLocalDraft(silent = true)
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = Ui.cardBackground(d, palette.cardTop, palette.cardBottom, palette.cardStroke, 20f)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12)
        }
    }

    private fun field(hint: String, inputType: Int, multiline: Boolean): EditText = EditText(this).apply {
        this.hint = hint
        this.inputType = inputType
        setTextColor(palette.textPrimary)
        setHintTextColor(palette.textSecondary)
        textSize = 14f
        setSingleLine(!multiline)
        if (multiline) {
            minLines = 4
            gravity = Gravity.TOP
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
        }
    }

    private fun restoreDraft() {
        val draft = OwnEmailRuntime.service().drafts().firstOrNull { it.optString("id") == draftId } ?: return
        toEdit.setText(draft.optString("to"))
        subjectEdit.setText(draft.optString("subject"))
        bodyEdit.setText(draft.optString("text"))
        composeStatus.text = "Saved draft loaded. Nothing has been sent."
    }

    private fun saveLocalDraft(silent: Boolean = false): Boolean {
        if (mode == Mode.ABLITERATED) return false
        val to = toEdit.text.toString().trim()
        val subject = subjectEdit.text.toString().trim()
        val body = bodyEdit.text.toString().trim()
        if (to.isBlank() && subject.isBlank() && body.isBlank()) return false
        OwnEmailRuntime.service().keepDraft(draftId, to, subject, body, "not sent")
        if (!silent) composeStatus.text = "Draft saved on this phone. Nothing has been sent."
        return true
    }

    private fun loadMail(showStatus: Boolean) {
        if (loading || mode == Mode.ABLITERATED) return
        loading = true
        lifecycleScope.launch {
            val svc = OwnEmailRuntime.service()
            val inbox = withContext(Dispatchers.IO) { svc.ensureInbox() }
            loading = false
            if (isFinishing || isDestroyed) return@launch
            if (inbox == null) {
                addressText.text = OwnEmailRules.UNAVAILABLE
                emailStatus.text = "Rook's own address is not ready right now."
                retryButton.visibility = View.VISIBLE
                fromLine.text = "From: (no address yet)"
                if (showStatus) inboxStatus.text = OwnEmailRules.unavailableLine()
                renderInbox()
                return@launch
            }
            addressText.text = inbox.address
            emailStatus.text = "Rook sends and receives here. Only Corbin's yes on the approval card sends email."
            retryButton.visibility = View.GONE
            fromLine.text = "From: ${inbox.address}"
            loadInboxOnly()
        }
    }

    private fun loadInboxOnly() {
        if (mode == Mode.ABLITERATED) return
        lifecycleScope.launch {
            val svc = OwnEmailRuntime.service()
            if (OwnEmailRuntime.address().isBlank()) {
                val inbox = withContext(Dispatchers.IO) { svc.ensureInbox() }
                if (isFinishing || isDestroyed) return@launch
                if (inbox == null) {
                    addressText.text = OwnEmailRules.UNAVAILABLE
                    fromLine.text = "From: (no address yet)"
                    retryButton.visibility = View.VISIBLE
                    inboxStatus.text = OwnEmailRules.unavailableLine()
                    renderInbox()
                    return@launch
                }
                addressText.text = inbox.address
                fromLine.text = "From: ${inbox.address}"
                retryButton.visibility = View.GONE
            }
            inboxStatus.text = "Loading inbox..."
            val list = withContext(Dispatchers.IO) { svc.listMessages(20) }
            if (isFinishing || isDestroyed) return@launch
            if (list == null) {
                inboxStatus.text = "Email is not available right now. The draft is saved."
                renderInbox()
                return@launch
            }
            messages = list
            inboxStatus.text = if (list.isEmpty()) "No messages yet." else "${list.size} message" + (if (list.size == 1) "" else "s") + " in Rook's inbox."
            renderInbox()
        }
    }

    private fun renderInbox() {
        inboxContainer.removeAllViews()
        if (messages.isEmpty()) {
            inboxContainer.addView(TextView(this).apply {
                text = "No messages to show."
                textSize = 13f
                setTextColor(palette.textSecondary)
                setPadding(0, dp(4), 0, dp(4))
            })
            return
        }
        for (m in messages) {
            val row = card()
            row.addView(TextView(this).apply {
                text = m.from.ifBlank { "(unknown sender)" }
                textSize = 13f
                setTextColor(palette.textSecondary)
            })
            row.addView(TextView(this).apply {
                text = m.subject + if (m.unread) "  · unread" else ""
                textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(palette.textPrimary)
                setPadding(0, dp(2), 0, 0)
            })
            val whenText = OwnEmailRules.formatTime(m.timestamp)
            if (whenText.isNotBlank()) {
                row.addView(TextView(this).apply {
                    text = whenText
                    textSize = 12f
                    setTextColor(palette.textSecondary)
                })
            }
            if (m.preview.isNotBlank()) {
                row.addView(TextView(this).apply {
                    text = m.preview
                    textSize = 13f
                    setTextColor(palette.textSecondary)
                    setPadding(0, dp(4), 0, 0)
                })
            }
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(6), 0, 0)
            }
            val read = Button(this).apply { text = "Read"; isAllCaps = false }
            val del = Button(this).apply { text = "Delete"; isAllCaps = false }
            Ui.quietButton(read, palette, d, 12f)
            Ui.quietButton(del, palette, d, 12f)
            read.setOnClickListener { openMail(m) }
            del.setOnClickListener { confirmDelete(m) }
            actions.addView(read, LinearLayout.LayoutParams(0, dp(40), 1f))
            actions.addView(del, LinearLayout.LayoutParams(0, dp(40), 1f))
            row.addView(actions)
            inboxContainer.addView(row)
        }
    }

    private fun openMail(m: EmailMessage) {
        lifecycleScope.launch {
            val svc = OwnEmailRuntime.service()
            val full = withContext(Dispatchers.IO) { svc.readMessage(m.id) }
            if (isFinishing || isDestroyed) return@launch
            if (full == null) {
                inboxStatus.text = OwnEmailRules.UNAVAILABLE
                return@launch
            }
            openMessage = full
            val whenText = OwnEmailRules.formatTime(full.timestamp)
            openText.text = "From: ${full.from}\nTo: Rook <${OwnEmailRuntime.address()}>\nSubject: ${full.subject}" +
                (if (whenText.isNotBlank()) "\nTime: $whenText" else "") +
                "\n\n${full.body}"
            openCard.visibility = View.VISIBLE
            openRead.text = if (full.unread) "Mark read" else "Marked read"
            openRead.isEnabled = full.unread
            inboxStatus.text = "Opened one message. Plain text only."
            // Mark read as soon as Corbin opens it.
            if (full.unread) {
                val ok = withContext(Dispatchers.IO) { svc.markRead(full.id) }
                if (!isFinishing && !isDestroyed && ok) {
                    messages = messages.map { if (it.id == full.id) it.copy(unread = false) else it }
                    openMessage = full.copy(unread = false)
                    openRead.text = "Marked read"
                    openRead.isEnabled = false
                    renderInbox()
                }
            }
        }
    }

    private fun markOpenRead() {
        val m = openMessage ?: return
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { OwnEmailRuntime.service().markRead(m.id) }
            if (isFinishing || isDestroyed) return@launch
            if (!ok) {
                inboxStatus.text = OwnEmailRules.UNAVAILABLE
                return@launch
            }
            messages = messages.map { if (it.id == m.id) it.copy(unread = false) else it }
            openMessage = m.copy(unread = false)
            openRead.text = "Marked read"
            openRead.isEnabled = false
            inboxStatus.text = "Message marked read."
            renderInbox()
        }
    }

    private fun replyToOpen() {
        val m = openMessage ?: return
        val to = OwnEmailRules.senderAddress(m.from)
        toEdit.setText(to)
        subjectEdit.setText(if (m.subject.startsWith("Re:", ignoreCase = true)) m.subject else "Re: ${m.subject}")
        bodyEdit.setText("\n\n--- Original message ---\nFrom: ${m.from}\n\n${m.body}")
        composeStatus.text = "Reply draft ready in the Write an email card. Review it before send."
        sentState.visibility = View.GONE
        saveLocalDraft(silent = true)
        scroll.post { scroll.smoothScrollTo(0, 0) }
    }

    private fun confirmDelete(m: EmailMessage) {
        val dialog = AlertDialog.Builder(this)
            .setTitle("Delete message?")
            .setMessage("Delete \"${m.subject}\" permanently from Rook's inbox?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) { OwnEmailRuntime.service().deleteMessage(m.id) }
                    if (isFinishing || isDestroyed) return@launch
                    if (!ok) {
                        inboxStatus.text = OwnEmailRules.UNAVAILABLE
                        return@launch
                    }
                    messages = messages.filterNot { it.id == m.id }
                    if (openMessage?.id == m.id) {
                        openMessage = null
                        openCard.visibility = View.GONE
                    }
                    inboxStatus.text = "Message deleted."
                    renderInbox()
                }
            }
            .show()
        styleDialogText(dialog)
    }

    private fun confirmDeleteOpen() {
        openMessage?.let { confirmDelete(it) }
    }

    private fun reviewDraft() {
        val to = toEdit.text.toString().trim()
        val subject = subjectEdit.text.toString().trim()
        val body = bodyEdit.text.toString().trim()
        sentState.visibility = View.GONE
        if (!Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$").matches(to)) {
            composeStatus.text = "Enter a real recipient email address first. Nothing was sent."
            return
        }
        if (subject.isEmpty() || body.isEmpty()) {
            composeStatus.text = "Write a subject and the whole message first. Nothing was sent."
            return
        }
        OwnEmailRuntime.service().keepDraft(draftId, to, subject, body, "ready for review")
        val from = OwnEmailRuntime.address()
        if (from.isBlank()) {
            composeStatus.text = OwnEmailRules.unavailableLine()
            loadMail(showStatus = false)
            return
        }
        OwnEmailRuntime.service().sendLimitMessage()?.let {
            composeStatus.text = it
            return
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Send this email?")
            .setMessage(OwnEmailRules.approvalDetail(from, to, subject, body))
            .setNegativeButton("Deny") { _, _ ->
                OwnEmailRuntime.service().keepDraft(draftId, to, subject, body, "not sent")
                composeStatus.text = "Denied. Nothing was sent. The draft is saved."
            }
            .setPositiveButton("Approve & send") { _, _ -> sendDraft(from, to, subject, body) }
            .show()
        styleDialogText(dialog)
    }

    private fun sendDraft(from: String, to: String, subject: String, body: String) {
        composeStatus.text = "Sending from $from to $to..."
        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) { OwnEmailRuntime.service().send(to, subject, body) }
            if (isFinishing || isDestroyed) return@launch
            if (outcome.ok) {
                OwnEmailRuntime.service().deleteDraft(draftId)
                toEdit.setText("")
                subjectEdit.setText("")
                bodyEdit.setText("")
                composeStatus.text = "Sent. Nothing else was sent."
                sentState.text = "Sent\nFrom: $from\nTo: $to\nSubject: $subject"
                sentState.visibility = View.VISIBLE
                openMessage = null
                openCard.visibility = View.GONE
                loadInboxOnly()
            } else {
                OwnEmailRuntime.service().keepDraft(draftId, to, subject, body, "not sent")
                composeStatus.text = outcome.line
            }
        }
    }

    private fun styleDialogText(dialog: AlertDialog) {
        val ink = 0xFF111827.toInt()
        fun walk(v: View) {
            if (v is TextView) v.setTextColor(ink)
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        dialog.window?.decorView?.let { walk(it) }
    }
}
