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
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        finish()
        overridePendingTransition(0, 0)
    }
}
