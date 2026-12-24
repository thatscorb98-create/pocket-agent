package com.corbin.pocketagent

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.work.WorkManager

/** Plain scheduled list: newest at top, job text, when it runs next, Cancel button. */
class ScheduledActivity : AppCompatActivity() {
    private lateinit var list: LinearLayout
    private lateinit var help: TextView
    private lateinit var status: TextView
    private lateinit var title: TextView
    private lateinit var db: MemoryDb
    private var palette: Palette = Palettes.NORMAL

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_scheduled)
        val root = findViewById<View>(R.id.scheduledRoot)
        val content = findViewById<View>(R.id.scheduledContent)
        palette = Palettes.forMode(if (intent.getStringExtra("mode") == Mode.ABLITERATED.name) Mode.ABLITERATED else Mode.NORMAL)
        db = MemoryDb(this)
        JobApp.context = applicationContext
        title = findViewById(R.id.scheduledTitle)
        help = findViewById(R.id.scheduledHelp)
        status = findViewById(R.id.scheduledStatus)
        list = findViewById(R.id.scheduledList)
        Ui.applyEdgeToEdge(this, root, content)
        root.setBackgroundColor(palette.background)
        title.setTextColor(palette.textPrimary)
        help.setTextColor(palette.textSecondary)
        status.setTextColor(palette.textSecondary)
        render("")
    }

    private fun render(message: String) {
        list.removeAllViews()
        val jobs = (db as JobStore).activeJobs()
        help.text = if (jobs.isEmpty()) "No scheduled jobs yet." else "Newest first. Tap Cancel to remove a job."
        status.text = message
        status.visibility = if (message.isBlank()) View.GONE else View.VISIBLE
        val density = resources.displayMetrics.density
        if (jobs.isEmpty()) {
            val empty = TextView(this)
            empty.text = "No scheduled jobs."
            empty.textSize = 15f
            empty.setTextColor(palette.textSecondary)
            empty.setPadding(0, (24 * density).toInt(), 0, 0)
            list.addView(empty)
            return
        }
        val inflater = LayoutInflater.from(this)
        for (job in jobs) {
            val row = inflater.inflate(R.layout.item_scheduled, list, false)
            val card = row.findViewById<LinearLayout>(R.id.scheduledCard)
            val jobText = row.findViewById<TextView>(R.id.scheduledJobText)
            val next = row.findViewById<TextView>(R.id.scheduledNextText)
            val cancel = row.findViewById<Button>(R.id.scheduledCancelButton)
            card.background = Ui.rounded(density, palette.cardFill, palette.cardStroke, 1f, 18f)
            jobText.text = job.what
            jobText.setTextColor(palette.textOnCard)
            val repeat = if (job.periodic) "  Repeats every ${job.intervalMinutes} minutes." else ""
            next.text = "Runs next: ${JobText.formatNextLong(job.nextRunAt)}.${if (job.periodic) "\n" + repeat.trim() else ""}"
            next.setTextColor(palette.textSecondary)
            cancel.stateListAnimator = null
            cancel.background = Ui.rounded(density, palette.inputFill, palette.inputStroke, 1.5f, 12f)
            cancel.setTextColor(palette.textPrimary)
            cancel.setOnClickListener {
                try {
                    WorkManager.getInstance(this).cancelUniqueWork(job.uniqueName)
                } catch (e: Exception) {
                }
                db.deactivateJob(job.id)
                render("Cancelled: ${JobText.shortLine(job.what, 44)}")
            }
            list.addView(row)
        }
    }
}
