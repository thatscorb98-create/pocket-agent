package com.corbin.pocketagent

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle

/**
 * Watches app foreground/background for the app lock.
 * Going to the background locks an unlocked app again. Coming back to an unlocked-but-now-locked
 * app puts the opaque LockActivity shield on top before anything can be read or tapped.
 */
class RookApp : Application(), Application.ActivityLifecycleCallbacks {
    private var started = 0

    override fun onCreate() {
        super.onCreate()
        AppLock.init(AppLockPrefs.enabled(this))
        registerActivityLifecycleCallbacks(this)
    }

    override fun onActivityStarted(activity: Activity) {
        started++
    }

    override fun onActivityStopped(activity: Activity) {
        started = (started - 1).coerceAtLeast(0)
        if (started == 0) {
            when (AppLock.machine.state) {
                LockState.UNLOCKED -> AppLock.machine.onAppBackground()
                LockState.LOCKED -> AppLock.promptOnNextResume = true
                LockState.PROMPTING, LockState.OFF -> {}
            }
        }
    }

    override fun onActivityResumed(activity: Activity) {
        if (activity is LockActivity) return
        if (!AppLockPrefs.enabled(this)) return
        if (!AppLock.machine.needsLock || AppLock.shieldShowing) return
        if (activity.isFinishing) return
        AppLock.shieldShowing = true
        try {
            activity.startActivity(Intent(activity, LockActivity::class.java))
        } catch (e: Exception) {
            AppLock.shieldShowing = false
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}
}
