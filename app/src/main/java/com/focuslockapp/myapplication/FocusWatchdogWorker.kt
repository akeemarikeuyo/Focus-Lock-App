package com.focuslockapp.myapplication

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Self-healing check every 15 minutes while a lock is on. Phone makers kill background services
 * and drop alarms; WorkManager jobs survive reboots and app-sleep, so this re-runs
 * [FocusState.syncService], which restarts the blocker or re-arms the next wake alarm.
 */
class FocusWatchdogWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        FocusState.syncService(applicationContext)
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "focus_watchdog"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<FocusWatchdogWorker>(15, TimeUnit.MINUTES).build()
            // KEEP: re-scheduling on every sync must not reset the 15-minute period.
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }
}
