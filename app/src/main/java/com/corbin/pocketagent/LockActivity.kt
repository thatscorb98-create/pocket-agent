package com.corbin.pocketagent

import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

/**
 * Opaque shield shown whenever the app lock is on and the app is not unlocked.
 * It uses the standard Android device credential prompt (KeyguardManager) and never stores a password.
 * Cancelling the prompt leaves this shield on top so nothing behind it can be read or tapped.
 */
class LockActivity : AppCompatActivity() {
    private lateinit var status: TextView
    private lateinit var unlockButton: Button

    private val confirmLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val ok = result.resultCode == RESULT_OK
        AppLock.machine.promptResult(ok)
        if (ok) {
            AppLock.shieldShowing = false
            if (intent.getBooleanExtra(EXTRA_START_MAIN, false)) {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                )
            }
            finish()
            overridePendingTransition(0, 0)
        } else {
            status.text = AppLockRules.STAYS_LOCKED_LINE
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLock.shieldShowing = true
        setContentView(R.layout.activity_lock)
        val root = findViewById<View>(R.id.lockRoot)
        val p = Palettes.NORMAL
        Ui.applyEdgeToEdge(this, root, root)
        root.background = Ui.screenBackground(p)
        val d = resources.displayMetrics.density
        val icon = findViewById<android.widget.ImageView>(R.id.lockIcon)
        icon.imageTintList = android.content.res.ColorStateList.valueOf(p.accentTop)
        findViewById<TextView>(R.id.lockTitle).setTextColor(p.textPrimary)
        findViewById<TextView>(R.id.lockBody).setTextColor(p.textSecondary)
        status = findViewById(R.id.lockStatus)
        status.setTextColor(p.errorText)
        unlockButton = findViewById(R.id.lockUnlockButton)
        unlockButton.stateListAnimator = null
        Ui.primaryButton(unlockButton, p, d, 14f)
        unlockButton.setOnClickListener { startPrompt() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // The shield never goes away with Back. Only a correct phone credential removes it.
            }
        })

        if (savedInstanceState == null) startPrompt()
    }

    override fun onResume() {
        super.onResume()
        AppLock.shieldShowing = true
        if (AppLock.promptOnNextResume && AppLock.machine.needsLock) {
            AppLock.promptOnNextResume = false
            startPrompt()
        }
    }

    override fun onDestroy() {
        if (isFinishing) AppLock.shieldShowing = false
        super.onDestroy()
    }

    private fun startPrompt() {
        if (!AppLockPrefs.enabled(this)) {
            AppLock.machine.disable()
            finish()
            return
        }
        val km = getSystemService(KeyguardManager::class.java)
        if (km == null || !km.isDeviceSecure) {
            status.text = "No phone lock screen is set. Rook stays locked. Set a phone lock screen, then try again."
            return
        }
        val prompt = try {
            km.createConfirmDeviceCredentialIntent("Unlock Rook", "Use your phone lock screen password")
        } catch (e: Exception) {
            null
        }
        if (prompt == null) {
            status.text = "This phone cannot show the lock screen prompt. Rook stays locked."
            return
        }
        if (!AppLock.machine.beginPrompt()) return
        try {
            confirmLauncher.launch(prompt)
        } catch (e: Exception) {
            AppLock.machine.promptResult(false)
            status.text = "This phone cannot show the lock screen prompt. Rook stays locked."
        }
    }

    companion object {
        const val EXTRA_START_MAIN = "startMain"
    }
}
