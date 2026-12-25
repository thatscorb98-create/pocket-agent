package com.corbin.pocketagent

import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Phone Laptop screen (v1.12.0): one row for the Windows laptop and simple order buttons.
 * The laptop shows the approval card; this screen only sends orders and shows results.
 * Abliterated shows one line and sends, reads and polls nothing.
 */
class LaptopActivity : RookScreen("Laptop control") {
    private var rowView: TextView? = null
    private var orderView: TextView? = null
    private var noteView: TextView? = null
    private var currentStatus: LaptopControlRules.LaptopRow? = null
    private var currentOrder: LaptopControlRules.OrderRow? = null
    private var refreshing = false
    private var fieldsBuilt = false
    private var folderField: EditText? = null
    private var readField: EditText? = null
    private var writePathField: EditText? = null
    private var writeContentView: EditText? = null
    private var commandField: EditText? = null
    private var appField: EditText? = null
    private var urlField: EditText? = null
    private val handler = Handler(Looper.getMainLooper())
    private val poll = object : Runnable {
        override fun run() {
            if (mode != Mode.ABLITERATED) {
                refreshNow()
                handler.postDelayed(this, LaptopControlRules.POLL_MS)
            }
        }
    }

    override fun onCreateScreen() {
        column.addView(label("Laptop", 17f, palette.textPrimary, true))
        if (mode == Mode.ABLITERATED) {
            renderNow()
            return
        }
        buildUi()
        refreshNow()
    }

    private fun buildUi() {
        fieldsBuilt = true
        val rowCard = card()
        rowCard.addView(label("Windows laptop", 15f, palette.textPrimary, true))
        val row = label("Checking the laptop...", 14f, palette.textOnCard)
        rowView = row
        rowCard.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        val stop = Button(this).apply {
            text = "STOP"
            isAllCaps = false
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            minHeight = dp(48)
            stateListAnimator = null
            setTextColor(0xFFFFFFFF.toInt())
            background = Ui.pressable(Ui.gradient(d, 0xFFD91E1E.toInt(), 0xFFA81414.toInt(), null, 0f, 14f), 0x55FFFFFF)
        }
        stop.setOnClickListener { sendStop() }
        rowCard.addView(stop, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        rowCard.addView(label("STOP stops the running command on the laptop and refuses new orders until the switch on the laptop is turned off and on again.", 12.5f, palette.textSecondary).apply { setPadding(0, dp(6), 0, 0) })
        addCard(rowCard)

        val statusCard = card()
        statusCard.addView(label("Last order", 15f, palette.textPrimary, true))
        val order = label("No orders sent yet.", 13.5f, palette.textOnCard)
        orderView = order
        statusCard.addView(order, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        val note = label("", 13f, palette.textSecondary)
        noteView = note
        statusCard.addView(note, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        addCard(statusCard)

        val listCard = card()
        listCard.addView(label("List a folder or read a file", 15f, palette.textPrimary, true))
        folderField = field("Folder path on the laptop, for example C:\\Users\\Corbin\\Desktop")
        listCard.addView(folderField)
        val listBtn = button("List folder", true)
        listBtn.setOnClickListener { sendOrder("list_folder", path = folderField?.text?.toString().orEmpty()) }
        listCard.addView(listBtn, fullWidth())
        readField = field("Full file path on the laptop")
        listCard.addView(readField)
        val readBtn = button("Read file", false)
        readBtn.setOnClickListener { sendOrder("read_file", path = readField?.text?.toString().orEmpty()) }
        listCard.addView(readBtn, fullWidth())
        addCard(listCard)

        val writeCard = card()
        writeCard.addView(label("Write a file", 15f, palette.textPrimary, true))
        writePathField = field("Full file path on the laptop")
        writeCard.addView(writePathField)
        writeContentView = field("Text to write", multiline = true)
        writeCard.addView(writeContentView)
        val writeBtn = button("Write file", true)
        writeBtn.setOnClickListener { sendOrder("write_file", path = writePathField?.text?.toString().orEmpty(), content = writeContentView?.text?.toString().orEmpty()) }
        writeCard.addView(writeBtn, fullWidth())
        addCard(writeCard)

        val cmdCard = card()
        cmdCard.addView(label("Run a terminal command", 15f, palette.textPrimary, true))
        cmdCard.addView(label("The laptop shows the exact command on its approval card before it runs. Commands run one at a time and time out after 60 seconds.", 13f, palette.textSecondary).apply { setPadding(0, dp(4), 0, 0) })
        commandField = field("Command, for example dir C:\\Users\\Corbin")
        cmdCard.addView(commandField)
        val cmdBtn = button("Ask laptop to run", true)
        cmdBtn.setOnClickListener { sendOrder("run_command", command = commandField?.text?.toString().orEmpty()) }
        cmdCard.addView(cmdBtn, fullWidth())
        addCard(cmdCard)

        val openCard = card()
        openCard.addView(label("Open an app or a URL", 15f, palette.textPrimary, true))
        appField = field("App name or path, for example notepad.exe")
        openCard.addView(appField)
        val appBtn = button("Open app", false)
        appBtn.setOnClickListener { sendOrder("open_app", app = appField?.text?.toString().orEmpty()) }
        openCard.addView(appBtn, fullWidth())
        urlField = field("https://...")
        openCard.addView(urlField)
        val urlBtn = button("Open URL", false)
        urlBtn.setOnClickListener { sendOrder("open_url", url = urlField?.text?.toString().orEmpty()) }
        openCard.addView(urlBtn, fullWidth())
        addCard(openCard)

        val help = card()
        help.addView(label("How control works", 15f, palette.textPrimary, true))
        help.addView(label("Control is OFF on the laptop until you turn on Let Rook control this laptop in desktop Settings. Every order shows an approval card on the laptop with the full path, exact command or URL. Approve runs it once; Deny sends denied back and nothing runs. Only list folder, read file, write file, run terminal command, open app and open URL are allowed. Abliterated sends and reads nothing.", 13f, palette.textSecondary).apply { setPadding(0, dp(4), 0, 0) })
        addCard(help)
    }

    private fun fullWidth(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }

    private fun sendOrder(action: String, path: String = "", content: String = "", command: String = "", app: String = "", url: String = "") {
        if (mode == Mode.ABLITERATED) return
        if (!LaptopControlRules.isAllowedAction(action)) return
        val now = System.currentTimeMillis()
        val rec = LaptopControlRules.orderRecord(
            id = LaptopControlRules.newOrderId(now), action = action, path = path.trim(),
            content = content, command = command.trim(), app = app.trim(), url = url.trim(), createdAt = now
        )
        noteView?.text = "Sending order to the laptop..."
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { SyncManager.submitControlRecord(rec) }
            if (mode == Mode.ABLITERATED) return@launch
            if (!ok) {
                noteView?.text = "Could not send. Check GitHub sign-in and try Sync now in Settings."
                return@launch
            }
            noteView?.text = "Sent. Look at the laptop: approve or deny on the approval card."
            refreshNow()
        }
    }

    private fun sendStop() {
        if (mode == Mode.ABLITERATED) return
        val now = System.currentTimeMillis()
        val rec = LaptopControlRules.stopRecord(now, SyncManager.deviceId())
        noteView?.text = "Sending STOP to the laptop..."
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { SyncManager.submitControlRecord(rec) }
            if (mode == Mode.ABLITERATED) return@launch
            noteView?.text = if (ok) "STOP sent. The laptop stops its command and refuses new orders until its switch is turned off and on again." else "Could not send STOP."
            refreshNow()
        }
    }

    private fun refreshNow() {
        if (mode == Mode.ABLITERATED || refreshing) return
        refreshing = true
        lifecycleScope.launch {
            val records = withContext(Dispatchers.IO) { SyncManager.controlPull() }
            refreshing = false
            if (mode == Mode.ABLITERATED) return@launch
            val now = System.currentTimeMillis()
            currentStatus = LaptopControlRules.latestStatus(records, now)
            currentOrder = LaptopControlRules.latestOrder(records)
            renderNow()
        }
    }

    override fun renderNow() {
        if (mode == Mode.ABLITERATED) {
            column.removeAllViews()
            column.addView(label("Laptop control", 17f, palette.textPrimary, true))
            val c = card()
            c.addView(label(LaptopControlRules.ABLITERATED_LINE + " Nothing is sent, read or logged.", 14f, palette.textOnCard))
            addCard(c)
            return
        }
        if (!fieldsBuilt) return
        rowView?.text = LaptopControlRules.rowLine(currentStatus, false)
        val o = currentOrder
        orderView?.text = if (o == null) {
            "No orders sent yet."
        } else {
            val sb = StringBuilder()
            sb.append(o.asked).append("\n")
            sb.append("Status: ").append(orderStatusWord(o.status)).append("\n")
            if (o.result.isNotBlank()) sb.append("Result: ").append(o.result).append("\n")
            if (o.output.isNotBlank()) sb.append("Output:\n").append(o.output).append("\n")
            if (o.approvedBy.isNotBlank()) sb.append(o.approvedBy)
            sb.toString().trim()
        }
    }

    private fun orderStatusWord(status: String): String = when (status) {
        "pending" -> "Waiting for the laptop"
        "done" -> "Done"
        "failed" -> "Failed"
        "denied" -> "Denied on the laptop"
        "stopped" -> "Stopped"
        "timeout" -> "Timed out"
        "running" -> "Running on the laptop"
        else -> status
    }

    override fun onResume() {
        super.onResume()
        if (mode != Mode.ABLITERATED && fieldsBuilt) {
            handler.removeCallbacks(poll)
            handler.postDelayed(poll, LaptopControlRules.POLL_MS)
            refreshNow()
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(poll)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(poll)
    }
}
