package com.corbin.pocketagent

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.WorkManager
import kotlinx.coroutines.CoroutineScope
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Android does not deliver other apps' WorkManager BOOT_COMPLETED receiver here (it stays disabled),
 * so this receiver wakes Fixer at boot and re-enqueues the active jobs from SQLite.
 * Each job keeps its own unique WorkManager name, so re-enqueueing replaces the same work safely.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext
        JobApp.context = app
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = MemoryDb(app)
                val now = System.currentTimeMillis()
                val jobs = db.activeJobs()
                Log.i("FixerJob", "BOOT reschedule check action=$action active=${jobs.size}")
                for (job in jobs) {
                    val delay = (job.nextRunAt - now).coerceAtLeast(0L)
                    try {
                        if (job.periodic) {
                            WorkManagerOps.enqueuePeriodic(job.uniqueName, job.id, job.intervalMinutes, delay)
                        } else {
                            WorkManagerOps.enqueueOnce(job.uniqueName, job.id, delay)
                        }
                        Log.i("FixerJob", "BOOT rescheduled job id=${job.id} delayMs=$delay periodic=${job.periodic}")
                    } catch (e: Exception) {
                        Log.i("FixerJob", "BOOT reschedule failed id=${job.id}: ${e.message}")
                    }
                }
                try {
                    val lrwDir = File(app.filesDir, "lrw")
                    val lrwStore = LrwStore(lrwDir)
                    LrwAlarmScheduler.schedule(app, lrwStore.load())
                    Log.i("RookLrw", "BOOT rescheduled LRW alarm")
                } catch (e: Exception) {
                }
                try {
                    TimerScheduler(db, TimerAlarmOps).rearmAll()
                    Log.i("FixerTimer", "BOOT rescheduled timers")
                } catch (e: Exception) {
                    Log.i("FixerTimer", "BOOT timer rearm failed: ${e.message}")
                }
                try {
                    WorkManager.getInstance(app)
                } catch (e: Exception) {
                }
            } catch (e: Exception) {
                Log.i("FixerJob", "BOOT receiver error: ${e.message}")
            } finally {
                try {
                    pending.finish()
                } catch (e: Exception) {
                }
            }
        }
    }
}
