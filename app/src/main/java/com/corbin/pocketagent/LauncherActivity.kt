package com.corbin.pocketagent

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

/**
 * Tiny entry point behind both launcher icons (LauncherNormal and LauncherAbliterated).
 *
 * The launcher aliases are enabled/disabled to switch the icon. Android finishes any task whose
 * launching component gets disabled, so the aliases must never own the real task. This activity
 * hands the task straight to MainActivity and finishes. The running component is then
 * MainActivity, which is never disabled, so switching the icon is safe in both directions.
 */
class LauncherActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val lockOn = AppLockPrefs.enabled(this) && AppLock.machine.needsLock
        val next = if (lockOn) {
            Intent(this, LockActivity::class.java).putExtra(LockActivity.EXTRA_START_MAIN, true)
        } else {
            Intent(this, MainActivity::class.java)
        }
        startActivity(next.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        finish()
        overridePendingTransition(0, 0)
    }
}
