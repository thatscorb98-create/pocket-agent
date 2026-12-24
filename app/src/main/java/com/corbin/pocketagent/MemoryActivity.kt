package com.corbin.pocketagent

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/** Small "what I remember" screen: facts newest first, each with a delete button. */
class MemoryActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_memory)

        val mode = when (intent.getStringExtra("mode")) {
            Mode.ABLITERATED.name -> Mode.ABLITERATED
            else -> Mode.NORMAL
        }
        val incognito = mode == Mode.ABLITERATED
        val p = Palettes.forMode(mode)
        val d = resources.displayMetrics.density
        val root = findViewById<View>(R.id.memoryRoot)
        Ui.applyEdgeToEdge(this, root, root)
        Ui.styleScreen(root, p)
        Ui.iconButton(findViewById(R.id.memoryBackButton), p, d)
        findViewById<android.view.View>(R.id.memoryBackButton).setOnClickListener { finish() }

        val memory = MemoryService(MemoryDb(this), incognito = { incognito })
        val help = findViewById<TextView>(R.id.memoryHelp)
        val empty = findViewById<TextView>(R.id.memoryEmpty)
        val list = findViewById<LinearLayout>(R.id.memoryList)
        help.setTextColor(p.textSecondary)
        empty.setTextColor(p.textSecondary)

        fun refresh() {
            list.removeAllViews()
            val facts = memory.facts()
            if (incognito) {
                empty.text = "Memory is off in incognito mode. Nothing is kept."
                empty.visibility = View.VISIBLE
                return
            }
            if (facts.isEmpty()) {
                empty.text = "Nothing remembered yet. Ask Rook to remember something."
                empty.visibility = View.VISIBLE
                return
            }
            empty.visibility = View.GONE
            for (f in facts) {
                val row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = android.view.Gravity.CENTER_VERTICAL
                row.background = Ui.cardBackground(d, p.cardTop, p.cardBottom, p.cardStroke, 16f)
                Ui.elevate(row, d, 1f, null)
                row.setPadding((16 * d).toInt(), (12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt())
                val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                lp.topMargin = (10 * d).toInt()
                row.layoutParams = lp

                val tv = TextView(this)
                tv.text = f.text
                tv.setTextColor(p.textOnCard)
                tv.textSize = 15f
                tv.setLineSpacing((3 * d), 1f)
                row.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

                val del = Button(this)
                del.text = "Delete"
                del.isAllCaps = false
                del.textSize = 12f
                del.minWidth = 0
                del.minHeight = 0
                del.setPadding((12 * d).toInt(), (6 * d).toInt(), (12 * d).toInt(), (6 * d).toInt())
                del.stateListAnimator = null
                Ui.dangerButton(del, p, d, 12f)
                del.setOnClickListener {
                    memory.deleteFact(f.id)
                    refresh()
                }
                val dlp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                dlp.leftMargin = (10 * d).toInt()
                row.addView(del, dlp)

                list.addView(row)
            }
        }
        refresh()
    }
}
