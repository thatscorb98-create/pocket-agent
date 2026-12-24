package com.corbin.pocketagent

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/**
 * Settings shows the built-in key status (never the key), stores an optional
 * custom OpenAI-compatible endpoint for Abliterated mode, and opens "What I remember".
 */
class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        val mode = when (intent.getStringExtra("mode")) {
            Mode.ABLITERATED.name -> Mode.ABLITERATED
            else -> Mode.NORMAL
        }
        val root = findViewById<android.view.View>(R.id.settingsRoot)
        val p = Palettes.forMode(mode)
        val d = resources.displayMetrics.density
        Ui.applyEdgeToEdge(this, root, root)
        Ui.styleScreen(root, p)

        Ui.iconButton(findViewById(R.id.settingsBackButton), p, d)
        findViewById<android.view.View>(R.id.settingsBackButton).setOnClickListener { finish() }
        val cardIds = listOf(R.id.settingsCardBuiltin, R.id.settingsCardCustom, R.id.settingsCardHands, R.id.settingsCardMemory)
        for (id in cardIds) {
            findViewById<android.view.View>(id).background = Ui.cardBackground(d, p.cardTop, p.cardBottom, p.cardStroke, 20f)
        }
        val iconIds = listOf(R.id.settingsIconBuiltin, R.id.settingsIconCustom, R.id.settingsIconHands, R.id.settingsIconMemory)
        for (id in iconIds) {
            val iv = findViewById<android.widget.ImageView>(id)
            iv.imageTintList = android.content.res.ColorStateList.valueOf(p.accentTop)
        }
        val titleIds = listOf(R.id.settingsTitleBuiltin, R.id.settingsTitleCustom, R.id.settingsTitleHands, R.id.settingsTitleMemory)
        for (id in titleIds) findViewById<TextView>(id).setTextColor(p.textPrimary)
        val labelIds = listOf(R.id.settingsLabelUrl, R.id.settingsLabelKey, R.id.settingsLabelModel, R.id.settingsHelpMemory)
        for (id in labelIds) findViewById<TextView>(id).setTextColor(if (id == R.id.settingsHelpMemory) p.textSecondary else p.textPrimary)

        val builtinStatus = findViewById<TextView>(R.id.builtinStatus)
        builtinStatus.text = BuiltInKeys.statusLine() +
            if (BuiltInKeys.hasAny()) "" else "\nNormal mode will say so on the chat screen."
        findViewById<TextView>(R.id.aboutText).text =
            "Rook 1.1.1 \u00B7 package com.corbin.pocketagent\nSame package id, so updates install in place and keep your chats. Built in the cloud by GitHub Actions."

        val baseUrl = findViewById<EditText>(R.id.customBaseUrl)
        val key = findViewById<EditText>(R.id.customKey)
        val model = findViewById<EditText>(R.id.customModel)

        val raw = CustomEndpointStore.raw(this)
        baseUrl.setText(raw.baseUrl)
        key.setText(raw.key)
        model.setText(raw.model)

        findViewById<Button>(R.id.saveButton).setOnClickListener {
            val u = baseUrl.text.toString().trim()
            val k = key.text.toString().trim()
            val m = model.text.toString().trim()
            CustomEndpointStore.save(this, u, k, m)
            val ok = Endpoints.custom(u, k, m) != null
            val msg = if (ok) {
                "Custom endpoint saved. It now overrides the built-in Abliterated model."
            } else {
                "Saved, but incomplete. The built-in Abliterated model stays in use until base URL, key and model are all set."
            }
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            finish()
        }

        findViewById<Button>(R.id.clearCustomButton).setOnClickListener {
            CustomEndpointStore.clear(this)
            Toast.makeText(this, "Custom endpoint cleared. The built-in Abliterated model is used again.", Toast.LENGTH_SHORT).show()
            finish()
        }

        val screenStatus = findViewById<TextView>(R.id.screenControlStatus)
        screenStatus.text = if (PhoneAccessibilityService.isEnabled(this)) {
            "Screen control: ON. Rook can work the phone when you ask for a phone task."
        } else {
            "Screen control: OFF. Rook cannot read the screen or tap for you until you turn it on."
        }
        findViewById<Button>(R.id.screenControlButton).setOnClickListener {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (e: Exception) {
                Toast.makeText(this, "Could not open Accessibility settings.", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<Button>(R.id.memoryButton).setOnClickListener {
            startActivity(
                Intent(this, MemoryActivity::class.java)
                    .putExtra("mode", mode.name)
            )
        }
    }
}
