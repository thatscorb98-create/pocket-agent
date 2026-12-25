package com.corbin.pocketagent

import android.app.KeyguardManager
import android.content.Context

/** Stores only one on/off choice for the app lock. Never stores a password. */
object AppLockPrefs {
    private const val PREFS = "rook_app_lock"
    private const val KEY_ON = "enabled"

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, false)

    fun setEnabled(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply()
        if (on) AppLock.machine.markUnlocked() else AppLock.machine.disable()
    }

    /** True when the phone has a lock screen (PIN, pattern, password or biometric). */
    fun hasDeviceLock(context: Context): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return false
        return km.isDeviceSecure
    }
}

enum class LockState { OFF, LOCKED, PROMPTING, UNLOCKED }

/**
 * Pure app-lock state machine. No Android types, so unit tests can drive every path.
 *
 * OFF / UNLOCKED: the screen is visible.
 * LOCKED / PROMPTING: the opaque shield covers the screen. The shield stays until a prompt succeeds.
 */
class AppLockMachine(enabled: Boolean = false) {
    var state: LockState = if (enabled) LockState.LOCKED else LockState.OFF
        private set

    val isCovered: Boolean get() = state == LockState.LOCKED || state == LockState.PROMPTING

    /** True when the app must put the shield up before anything else. */
    val needsLock: Boolean get() = state == LockState.LOCKED

    /** The app went to the background (not because our own credential prompt is showing). */
    fun onAppBackground() {
        if (state == LockState.UNLOCKED) state = LockState.LOCKED
    }

    /** Starts one credential prompt. Returns false when no prompt should start. */
    fun beginPrompt(): Boolean {
        if (state != LockState.LOCKED) return false
        state = LockState.PROMPTING
        return true
    }

    /** Result of the device credential prompt. Cancelling keeps the shield up. */
    fun promptResult(success: Boolean) {
        if (state != LockState.PROMPTING) return
        state = if (success) LockState.UNLOCKED else LockState.LOCKED
    }

    /** The credential prompt was dismissed without a result. */
    fun promptCancelled() {
        if (state == LockState.PROMPTING) state = LockState.LOCKED
    }

    /** Called when the lock was just turned on in Settings: that prompt already passed. */
    fun markUnlocked() {
        state = LockState.UNLOCKED
    }

    fun disable() {
        state = LockState.OFF
    }

    /** Keeps the machine in step with the saved setting. */
    fun syncFromPrefs(enabled: Boolean) {
        if (!enabled) state = LockState.OFF
        else if (state == LockState.OFF) state = LockState.UNLOCKED
    }
}

/** Plain lines shared by Settings, LockActivity and the unit tests. */
object AppLockRules {
    const val NO_LOCK_LINE = "No phone lock screen is set. Set a phone screen lock first, then turn this on."
    const val CANCEL_TURN_ON_LINE = "Cancelled. The app lock stays off."
    const val CANCEL_TURN_OFF_LINE = "Cancelled. The app lock stays on."
    const val STAYS_LOCKED_LINE = "Rook stays locked. Tap Unlock to try again."
    const val ON_LINE = "On. Rook asks for your phone password when you open or come back to the app."
    const val OFF_LINE = "Off. Rook opens without a phone password."
    const val PROMPT_FAILED_LINE = "This phone cannot show the lock screen prompt."

    fun canEnable(hasDeviceLock: Boolean): Boolean = hasDeviceLock
}

/** Process-wide lock session. It lives only in memory, so process death resets it to locked. */
object AppLock {
    @Volatile
    var machine = AppLockMachine(false)

    @Volatile
    var shieldShowing = false

    @Volatile
    var promptOnNextResume = false

    fun init(enabled: Boolean) {
        machine = AppLockMachine(enabled)
        shieldShowing = false
        promptOnNextResume = false
    }
}
