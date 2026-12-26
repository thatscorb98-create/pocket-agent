package com.corbin.pocketagent

import android.content.Context
import android.app.Dialog
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.Html
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Piece 29: Local Reach Workshop dashboard.
 * Reads the same LrwStore workspace as the workshop. Abliterated shows it as off and reads nothing.
 */
class DashboardActivity : AppCompatActivity() {
    private lateinit var store: LrwStore
    private lateinit var palette: Palette
    private var d = 1f
    private lateinit var content: LinearLayout
    private var ws: JSONObject = JSONObject()
    private var data: JSONObject = JSONObject()

    private fun mode(): Mode =
        if (intent.getStringExtra("mode") == Mode.ABLITERATED.name) Mode.ABLITERATED else Mode.NORMAL

    private fun dp(v: Int): Int = (v * d).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = Palettes.forMode(mode())
        d = resources.displayMetrics.density
        store = LrwStore(File(filesDir, "lrw"), incognito = { mode() == Mode.ABLITERATED })

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        Ui.applyEdgeToEdge(this, root, root)
        Ui.styleScreen(root, palette)
        setContentView(root)

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(12), dp(4))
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
            text = "Dashboard"
            textSize = 19f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(palette.textPrimary)
            setPadding(dp(8), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val refresh = Button(this).apply { text = "Refresh"; isAllCaps = false }
        Ui.quietButton(refresh, palette, d, 12f)
        refresh.setOnClickListener {
            if (mode() == Mode.ABLITERATED) return@setOnClickListener
            refreshData()
            Toast.makeText(this, "Refreshed from the saved workspace.", Toast.LENGTH_SHORT).show()
        }
        top.addView(refresh, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)))
        root.addView(top)

        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(2), dp(16), dp(28))
        }
        scroll.addView(content, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0).apply { weight = 1f })

        if (mode() == Mode.ABLITERATED) {
            content.addView(TextView(this).apply {
                text = "Abliterated mode: the Local Reach Workshop dashboard is off. Nothing is read or written. Switch to Normal to open it."
                textSize = 15f
                setTextColor(palette.textPrimary)
                setLineSpacing(dp(3).toFloat(), 1f)
            })
            return
        }
        refreshData()
    }

    private fun refreshData() {
        ws = store.load()
        data = DashboardRules.build(ws)
        buildContent()
    }

    private fun box(title: String?): LinearLayout {
        val b = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
            background = Ui.cardBackground(d, palette.cardTop, palette.cardBottom, palette.cardStroke, 16f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
        }
        if (title != null) {
            b.addView(TextView(this).apply {
                text = title
                textSize = 13f
                setTextColor(palette.textSecondary)
                letterSpacing = 0.04f
                setPadding(0, 0, 0, dp(4))
            })
        }
        return b
    }

    private fun note(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 13f
        setTextColor(palette.textSecondary)
        setLineSpacing(dp(2).toFloat(), 1f)
        setPadding(0, dp(4), 0, dp(2))
    }

    private fun metricRow(parent: LinearLayout, label: String, value: String, key: String, reason: String = "", sub: String = "") {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = dp(48)
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            contentDescription = "$label: $value"
            setPadding(dp(2), dp(6), dp(2), dp(6))
            setOnClickListener { showDetail(key) }
        }
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        line.addView(TextView(this).apply {
            text = label
            textSize = 14.5f
            setTextColor(palette.textOnCard)
            setLineSpacing(dp(2).toFloat(), 1f)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        line.addView(TextView(this).apply {
            text = value
            textSize = 15.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(palette.accentTop)
            gravity = Gravity.END
            setPadding(dp(10), 0, dp(6), 0)
        })
        line.addView(TextView(this).apply {
            text = "›"
            textSize = 18f
            setTextColor(palette.textSecondary)
        })
        row.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (reason.isNotBlank()) row.addView(note(reason))
        if (sub.isNotBlank()) row.addView(note(sub))
        val divider = View(this).apply { setBackgroundColor(palette.divider) }
        parent.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        parent.addView(divider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
    }

    private fun tile(title: String, value: String, key: String): LinearLayout {
        val t = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = Ui.cardBackground(d, palette.cardTop, palette.cardBottom, palette.cardStroke, 14f)
            isClickable = true
            contentDescription = "$title: $value"
            setOnClickListener { showDetail(key) }
        }
        t.addView(TextView(this).apply {
            text = title
            textSize = 13f
            setTextColor(palette.textSecondary)
        })
        t.addView(TextView(this).apply {
            text = value
            textSize = 17f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(palette.textPrimary)
            maxLines = 1
        })
        return t
    }

    private fun buildContent() {
        content.removeAllViews()
        val money = data.optJSONObject("money") ?: JSONObject()
        val funnel = data.optJSONObject("funnel") ?: JSONObject()
        val runs = data.optJSONObject("runs") ?: JSONObject()
        val work = data.optJSONObject("work") ?: JSONObject()
        val chart = data.optJSONObject("chart") ?: JSONObject()

        content.addView(note("Local Reach Workshop · real numbers from the same saved workspace as the workshop."))

        // Short summary row at the top. Each tile is tappable.
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(4), 0, dp(2)) }
        val summary = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        summary.addView(row)
        fun addTile(title: String, value: String, key: String) {
            val t = tile(title, value, key)
            row.addView(t, LinearLayout.LayoutParams(dp(116), dp(68)).apply { marginEnd = dp(8) })
        }
        addTile("Earned", LrwRules.dollars(money.optLong("earnedCents")), "earned")
        addTile("Pending", LrwRules.dollars(money.optLong("pendingCents")), "pending")
        addTile("Leads", funnel.optInt("leads").toString(), "leads")
        addTile("Waiting yes", work.optInt("waitingYes").toString(), "waiting_yes")
        content.addView(summary, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Money
        val mBox = box("Money")
        metricRow(mBox, "Earned to date", LrwRules.dollars(money.optLong("earnedCents")), "earned")
        metricRow(mBox, "Pending (unpaid links)", LrwRules.dollars(money.optLong("pendingCents")), "pending")
        metricRow(mBox, "This month", DashboardRules.moneyText(if (money.isNull("thisMonthCents")) null else money.optLong("thisMonthCents")), "this_month",
            if (money.isNull("thisMonthCents")) money.optString("thisMonthReason") else "")
        metricRow(mBox, "Last month", DashboardRules.moneyText(if (money.isNull("lastMonthCents")) null else money.optLong("lastMonthCents")), "last_month",
            if (money.isNull("lastMonthCents")) money.optString("lastMonthReason") else "")
        metricRow(mBox, "Average per deal", DashboardRules.moneyText(if (money.isNull("avgPerDealCents")) null else money.optLong("avgPerDealCents")), "avg_deal",
            if (money.isNull("avgPerDealCents")) money.optString("avgPerDealReason") else money.optString("avgPerDealReason"))
        if (money.optString("note").isNotBlank()) mBox.addView(note(money.optString("note")))
        content.addView(mBox)

        // Funnel
        val fBox = box("Funnel")
        metricRow(fBox, "Leads found", funnel.optInt("leads").toString(), "leads")
        metricRow(fBox, "Demos built", funnel.optInt("demos").toString(), "demos")
        metricRow(fBox, "Drafts written", funnel.optInt("drafts").toString(), "drafts")
        metricRow(fBox, "Messages sent", funnel.optInt("sent").toString(), "sent")
        metricRow(fBox, "Replies received", if (funnel.isNull("replies")) "—" else funnel.optInt("replies").toString(), "replies",
            funnel.optString("repliesReason"))
        metricRow(fBox, "Deals closed", if (funnel.isNull("deals")) "—" else funnel.optInt("deals").toString(), "deals",
            funnel.optString("dealsReason"))
        val conv = funnel.optJSONArray("conversions") ?: JSONArray()
        val keys = mapOf("Leads" to "demos", "Demos" to "drafts", "Drafts" to "sent", "Sent" to "replies", "Replies" to "deals")
        for (i in 0 until conv.length()) {
            val c = conv.optJSONObject(i) ?: continue
            val from = c.optString("from")
            val to = c.optString("to")
            val pctText = if (c.isNull("pct")) "—" else c.optInt("pct").toString() + "%"
            val why = if (c.isNull("pct")) c.optString("reason") else ""
            metricRow(fBox, "$from → $to", pctText, keys[from] ?: "leads", why)
        }
        content.addView(fBox)

        // Runs
        val rBox = box("Runs")
        metricRow(rBox, "Runs done", runs.optInt("done").toString(), "runs_done")
        metricRow(rBox, "Runs failed", runs.optInt("failed").toString(), "runs_failed",
            if (runs.optInt("failed") == 0) "No failed runs are stored." else "")
        val lastAt = runs.optLong("lastAt")
        val lastTime = if (lastAt > 0L) SimpleDateFormat("MMM d, HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(lastAt)) else "—"
        val lastSub = if (lastAt > 0L) runs.optString("lastResult").lineSequence().firstOrNull().orEmpty().take(120) else "No runs yet."
        metricRow(rBox, "Last run", lastTime, "last_run", sub = lastSub)
        metricRow(rBox, "Average run length", if (runs.isNull("avgMs")) "—" else DashboardRules.durationText(runs.optLong("avgMs")), "avg_run",
            runs.optString("avgReason"))
        metricRow(rBox, "Automatic runs", runs.optInt("auto").toString(), "auto_runs")
        metricRow(rBox, "Manual runs", runs.optInt("manual").toString(), "manual_runs")
        content.addView(rBox)

        // Work
        val wBox = box("Work")
        val topNiche = if (work.isNull("topNiche")) null else work.optJSONObject("topNiche")
        val topSource = if (work.isNull("topSource")) null else work.optJSONObject("topSource")
        metricRow(wBox, "Top niche or service", if (topNiche == null) "—" else "${topNiche.optString("label")} (${topNiche.optInt("count")})", "top_niche",
            if (topNiche == null) work.optString("topNicheReason") else "")
        metricRow(wBox, "Top lead source", if (topSource == null) "—" else "${topSource.optString("label")} (${topSource.optInt("count")})", "top_source",
            if (topSource == null) work.optString("topSourceReason") else "")
        metricRow(wBox, "Leads waiting on your yes", work.optInt("waitingYes").toString(), "waiting_yes")
        content.addView(wBox)

        // Money over time chart (drawn in the app, no chart library)
        val cBox = box("Money over time")
        val months = chart.optJSONArray("months") ?: JSONArray()
        var allKnown = months.length() > 0
        for (i in 0 until months.length()) {
            val m = months.optJSONObject(i) ?: continue
            if (m.isNull("earnedCents") || m.isNull("pendingCents")) allKnown = false
        }
        val reason = chart.optString("reason")
        if (months.length() == 0 || !allKnown) {
            cBox.addView(note(if (reason.isNotBlank()) reason else "No monthly money data is stored yet."))
        } else {
            cBox.addView(DashboardChartView(this, palette, months), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(172)))
            if (chart.optBoolean("zeroReal")) cBox.addView(note("No Stripe payments yet. The $0.00 line is real."))
            for (i in 0 until months.length()) {
                val m = months.optJSONObject(i) ?: continue
                val e = m.optLong("earnedCents")
                val p = m.optLong("pendingCents")
                metricRow(cBox, "${m.optString("label")} · ${m.optInt("runs")} runs", "${LrwRules.dollars(e)} earned",
                    "month:${m.optString("key")}", "Pending ${LrwRules.dollars(p)}")
            }
        }
        content.addView(cBox)
    }

    private fun showDetail(key: String) {
        val det = DashboardRules.detail(ws, key, data)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBackground(d, palette.cardTop, palette.cardBottom, palette.cardStroke, 16f)
            setPadding(dp(18), dp(14), dp(18), dp(10))
        }
        col.addView(TextView(this).apply {
            text = det.optString("title")
            textSize = 17f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(palette.textOnCard)
            setPadding(0, 0, 0, dp(8))
        })
        val items = det.optJSONArray("items") ?: JSONArray()
        for (i in 0 until items.length()) {
            val it = items.optJSONObject(i) ?: continue
            val url = it.optString("url")
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(6), 0, dp(10))
            }
            item.addView(TextView(this).apply {
                text = it.optString("title")
                textSize = 15f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(palette.textOnCard)
            })
            val body = it.optString("body")
            if (body.isNotBlank()) {
                val bodyView = TextView(this).apply {
                    text = body
                    textSize = 14f
                    setTextColor(if (url.isNotBlank()) palette.accentTop else palette.textSecondary)
                    setLineSpacing(dp(2).toFloat(), 1f)
                    if (url.isNotBlank()) {
                        paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
                        isClickable = true
                        setOnClickListener { openUrl(url) }
                    }
                }
                item.addView(bodyView)
            }
            if (url.isNotBlank()) item.setOnClickListener { openUrl(url) }
            col.addView(item)
            col.addView(View(this).apply { setBackgroundColor(palette.divider) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
        }
        if (items.length() == 0) {
            col.addView(TextView(this).apply {
                text = det.optString("emptyReason").ifBlank { "No items are stored for this number." }
                textSize = 14.5f
                setTextColor(palette.textSecondary)
                setLineSpacing(dp(2).toFloat(), 1f)
            })
        }
        var dialog: Dialog? = null
        val close = TextView(this).apply {
            text = "CLOSE"
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(palette.accentTop)
            gravity = Gravity.END
            setPadding(dp(12), dp(14), dp(4), dp(8))
            isClickable = true
            setOnClickListener { dialog?.dismiss() }
        }
        col.addView(close, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val scroll = ScrollView(this).apply { addView(col) }
        val dlg = Dialog(this)
        dialog = dlg
        dlg.setContentView(scroll)
        dlg.window?.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
        dlg.show()
        val w = (resources.displayMetrics.widthPixels * 0.94f).toInt()
        dlg.window?.setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.setCanceledOnTouchOutside(true)
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            Toast.makeText(this, "No app can open this link.", Toast.LENGTH_SHORT).show()
        }
    }
}

/** Small canvas line/bar chart for confirmed money by month. No chart library. */
private class DashboardChartView(context: Context, private val palette: Palette, private val months: JSONArray) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val n = months.length()
        if (n <= 0) return
        val left = 14f * density
        val right = w - 10f * density
        val top = 28f * density
        val base = h - 34f * density
        val plotW = (right - left).coerceAtLeast(1f)
        val slot = plotW / n

        var maxValue = 0L
        for (i in 0 until n) {
            val m = months.optJSONObject(i) ?: continue
            maxValue = maxOf(maxValue, m.optLong("earnedCents") + m.optLong("pendingCents"))
        }
        // Baseline and two light grid lines.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f * density
        paint.color = palette.divider
        canvas.drawLine(left, base, right, base, paint)
        canvas.drawLine(left, top, right, top, paint)
        canvas.drawLine(left, (top + base) / 2f, right, (top + base) / 2f, paint)

        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 13f * density
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

        if (maxValue <= 0L) {
            // Real zero line across every saved month. No fake height.
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3f * density
            paint.color = palette.accentTop
            canvas.drawLine(left + slot / 2f, base, right - slot / 2f, base, paint)
            paint.style = Paint.Style.FILL
            for (i in 0 until n) {
                val m = months.optJSONObject(i) ?: continue
                val cx = left + slot * i + slot / 2f
                canvas.drawCircle(cx, base, 4f * density, paint)
            }
        }
        paint.color = palette.textSecondary
        val valuePaint = Paint(paint)
        valuePaint.textSize = 13f * density
        valuePaint.color = palette.textOnCard
        for (i in 0 until n) {
            val m = months.optJSONObject(i) ?: continue
            val earned = m.optLong("earnedCents")
            val pending = m.optLong("pendingCents")
            val cx = left + slot * i + slot / 2f
            if (maxValue > 0L) {
                val barW = (slot * 0.22f).coerceAtMost(15f * density).coerceAtLeast(4f * density)
                val maxH = base - top
                val eH = (maxH * earned.toFloat() / maxValue.toFloat()).coerceAtLeast(if (earned > 0L) 2f * density else 0f)
                val pH = (maxH * pending.toFloat() / maxValue.toFloat()).coerceAtLeast(if (pending > 0L) 2f * density else 0f)
                paint.color = palette.accentTop
                if (eH > 0f) canvas.drawRoundRect(cx - barW - 2f * density, base - eH, cx - 2f * density, base, 4f * density, 4f * density, paint)
                paint.color = palette.textSecondary
                if (pH > 0f) canvas.drawRoundRect(cx + 2f * density, base - pH, cx + barW + 2f * density, base, 4f * density, 4f * density, paint)
                val total = earned + pending
                val label = if (total > 0L) LrwRules.dollars(total) else "$0.00"
                canvas.drawText(label, cx, base - maxH * total.toFloat() / maxValue.toFloat() - 8f * density, valuePaint)
            } else {
                val label = "$0.00"
                canvas.drawText(label, cx, base - 10f * density, valuePaint)
            }
            paint.color = palette.textSecondary
            canvas.drawText(m.optString("label"), cx, base + 22f * density, paint)
        }
    }
}
