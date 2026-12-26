package com.corbin.pocketagent

import android.app.KeyguardManager
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings shows the built-in key status (never the key), stores an optional
 * custom OpenAI-compatible endpoint for Abliterated mode, and opens "What I remember".
 */
class SettingsActivity : AppCompatActivity() {
    private var pendingLockOn: Boolean? = null

    private val lockLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val want = pendingLockOn
        pendingLockOn = null
        if (want != null && result.resultCode == Activity.RESULT_OK) {
            AppLockPrefs.setEnabled(this, want)
            updateLockUi(null)
        } else {
            updateLockUi(
                when (want) {
                    true -> AppLockRules.CANCEL_TURN_ON_LINE
                    false -> AppLockRules.CANCEL_TURN_OFF_LINE
                    else -> null
                }
            )
        }
    }

    /** Shows the saved app-lock state, or one plain message when something just happened. */
    private fun updateLockUi(message: String?) {
        val status = findViewById<TextView>(R.id.lockStatus) ?: return
        val button = findViewById<Button>(R.id.lockButton) ?: return
        val on = AppLockPrefs.enabled(this)
        status.text = message ?: if (on) AppLockRules.ON_LINE else AppLockRules.OFF_LINE
        button.text = if (on) "Turn off" else "Turn on"
        val p = Palettes.NORMAL
        val d = resources.displayMetrics.density
        if (on) Ui.dangerButton(button, p, d, 12f) else Ui.primaryButton(button, p, d, 12f)
    }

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
        val cardIds = listOf(R.id.settingsCardBuiltin, R.id.settingsCardCustom, R.id.settingsCardHands, R.id.settingsCardLock, R.id.settingsCardMemory, R.id.settingsCardSync, R.id.settingsCardLaptop, R.id.settingsCardEmail)
        for (id in cardIds) {
            findViewById<android.view.View>(id).background = Ui.cardBackground(d, p.cardTop, p.cardBottom, p.cardStroke, 20f)
        }
        val iconIds = listOf(R.id.settingsIconBuiltin, R.id.settingsIconCustom, R.id.settingsIconHands, R.id.settingsIconLock, R.id.settingsIconMemory, R.id.settingsIconSync, R.id.settingsIconLaptop, R.id.settingsIconEmail)
        for (id in iconIds) {
            val iv = findViewById<android.widget.ImageView>(id)
            iv.imageTintList = android.content.res.ColorStateList.valueOf(p.accentTop)
        }
        val titleIds = listOf(R.id.settingsTitleBuiltin, R.id.settingsTitleCustom, R.id.settingsTitleHands, R.id.settingsTitleLock, R.id.settingsTitleMemory, R.id.settingsTitleSync, R.id.settingsTitleLaptop, R.id.settingsTitleEmail)
        for (id in titleIds) findViewById<TextView>(id).setTextColor(p.textPrimary)
        val labelIds = listOf(R.id.settingsLabelUrl, R.id.settingsLabelKey, R.id.settingsLabelModel, R.id.settingsHelpMemory, R.id.lockHelp, R.id.syncStatus, R.id.laptopControlStatus, R.id.emailStatus)
        for (id in labelIds) findViewById<TextView>(id).setTextColor(if (id == R.id.settingsHelpMemory || id == R.id.lockHelp || id == R.id.syncStatus || id == R.id.laptopControlStatus || id == R.id.emailStatus) p.textSecondary else p.textPrimary)
        val laptopStatus = findViewById<TextView>(R.id.laptopControlStatus)
        val laptopButton = findViewById<Button>(R.id.laptopButton)
        Ui.quietButton(laptopButton, p, d, 12f)
        if (mode == Mode.ABLITERATED) {
            laptopStatus.text = LaptopControlRules.ABLITERATED_LINE
            laptopButton.isEnabled = false
        } else {
            laptopStatus.text = "Send orders to Rook on your Windows laptop. Control is off until you turn it on in desktop Settings."
            laptopButton.isEnabled = true
            laptopButton.setOnClickListener {
                startActivity(Intent(this, LaptopActivity::class.java).putExtra("mode", mode.name))
            }
        }
        val syncStatus = findViewById<TextView>(R.id.syncStatus)
        fun showSyncStatus() {
            syncStatus.text = if (mode == Mode.ABLITERATED) SyncRules.SYNC_OFF_ABLITERATED
            else SyncManager.statusLine(this)
        }
        showSyncStatus()
        OwnEmailRuntime.init(this)
        val emailStatus = findViewById<TextView>(R.id.emailStatus)
        val emailCopy = findViewById<Button>(R.id.emailCopyButton)
        Ui.quietButton(emailCopy, p, d, 12f)
        fun showEmail() {
            if (mode == Mode.ABLITERATED) {
                emailStatus.text = OwnEmailRules.ABL_OFF
                emailCopy.visibility = android.view.View.GONE
                return
            }
            val address = OwnEmailRuntime.address()
            if (address.isNotBlank()) {
                emailStatus.text = address
                emailCopy.visibility = android.view.View.VISIBLE
                emailCopy.isEnabled = true
                emailCopy.setOnClickListener {
                    val cm = getSystemService(android.content.ClipboardManager::class.java)
                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("Rook email", address))
                    Toast.makeText(this, "Address copied.", Toast.LENGTH_SHORT).show()
                }
            } else {
                emailStatus.text = "Setting up Rook's address..."
                emailCopy.visibility = android.view.View.GONE
            }
        }
        showEmail()
        if (mode == Mode.NORMAL) {
            lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    try { OwnEmailRuntime.service().ensureInbox() } catch (e: Exception) { }
                }
                if (!isFinishing && !isDestroyed) showEmail()
            }
        }
        val syncNow = findViewById<Button>(R.id.syncNowButton)
        Ui.quietButton(syncNow, p, d, 12f)
        syncNow.setOnClickListener {
            if (mode == Mode.NORMAL) SyncManager.syncNow {
                if (!isFinishing && !isDestroyed) {
                    showSyncStatus()
                    OwnEmailRuntime.onPulled()
                    showEmail()
                }
            }
        }
        Ui.primaryButton(findViewById(R.id.lockButton), p, d, 12f)

        val builtinStatus = findViewById<TextView>(R.id.builtinStatus)
        builtinStatus.text = BuiltInKeys.statusLine() +
            if (BuiltInKeys.hasAny()) "" else "\nNormal mode will say so on the chat screen."
        findViewById<TextView>(R.id.aboutText).text =
            "Rook ${BuildConfig.VERSION_NAME} \u00B7 package com.corbin.pocketagent\nSame package id, so updates install in place and keep your chats. Built in the cloud by GitHub Actions."
        updateLockUi(null)
        findViewById<Button>(R.id.lockButton).setOnClickListener {
            val km = getSystemService(KeyguardManager::class.java)
            if (km == null || !AppLockRules.canEnable(km.isDeviceSecure)) {
                // Keep it off when the phone has no lock screen.
                if (AppLockPrefs.enabled(this)) AppLockPrefs.setEnabled(this, false)
                updateLockUi(AppLockRules.NO_LOCK_LINE)
                return@setOnClickListener
            }
            val want = !AppLockPrefs.enabled(this)
            val prompt = try {
                km.createConfirmDeviceCredentialIntent(
                    if (want) "Turn on app lock" else "Turn off app lock",
                    "Use your phone lock screen password"
                )
            } catch (e: Exception) {
                null
            }
            if (prompt == null) {
                updateLockUi(AppLockRules.PROMPT_FAILED_LINE)
                return@setOnClickListener
            }
            pendingLockOn = want
            try {
                lockLauncher.launch(prompt)
            } catch (e: Exception) {
                pendingLockOn = null
                updateLockUi(AppLockRules.PROMPT_FAILED_LINE)
            }
        }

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
