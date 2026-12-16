package com.focuslockapp.myapplication

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * On-device daily reminder. WorkManager jobs survive reboots and OEM app-sleep, unlike the
 * old self-re-arming AlarmManager alarm (which died after a few days) — and they don't need a
 * server push to arrive. Each run shows at most one reminder, then queues the next day's run.
 */
class DailyReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        if (ReminderSettings.isEnabled(context)) {
            ReminderNotifier.runDailyCheck(context)
        }
        // Queue tomorrow's run after this one finishes (APPEND keeps this run from being cancelled).
        schedule(context, replace = false, fromWorker = true)
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "daily_reminder"

        /**
         * [replace]: true after the reminder time, clock or time zone changed; false on app start
         * (keep the pending run so it isn't pushed back).
         */
        fun schedule(context: Context, replace: Boolean, fromWorker: Boolean = false) {
            val workManager = WorkManager.getInstance(context)
            if (!ReminderSettings.isEnabled(context)) {
                workManager.cancelUniqueWork(WORK_NAME)
                return
            }
            val now = System.currentTimeMillis()
            val next = ReminderLogic.nextReminderMillis(ReminderSettings.minuteOfDay(context), now, TimeZone.getDefault())
            val request = OneTimeWorkRequestBuilder<DailyReminderWorker>()
                .setInitialDelay(next - now, TimeUnit.MILLISECONDS)
                .build()
            val policy = when {
                fromWorker -> ExistingWorkPolicy.APPEND_OR_REPLACE
                replace -> ExistingWorkPolicy.REPLACE
                else -> ExistingWorkPolicy.KEEP
            }
            workManager.enqueueUniqueWork(WORK_NAME, policy, request)
        }
    }
}

/** User's reminder preferences (Settings screen). Stored in FocusPrefs, so they're backed up. */
object ReminderSettings {
    private const val KEY_ENABLED = "REMINDER_ENABLED"
    private const val KEY_HOUR = "REMINDER_HOUR"
    private const val KEY_MINUTE = "REMINDER_MINUTE"

    fun isEnabled(context: Context) = FocusState.prefs(context).getBoolean(KEY_ENABLED, true)

    fun hour(context: Context) = FocusState.prefs(context).getInt(KEY_HOUR, ReminderLogic.DEFAULT_HOUR)
    fun minute(context: Context) = FocusState.prefs(context).getInt(KEY_MINUTE, ReminderLogic.DEFAULT_MINUTE)
    fun minuteOfDay(context: Context) = hour(context) * 60 + minute(context)

    fun setEnabled(context: Context, enabled: Boolean) {
        FocusState.prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        DailyReminderWorker.schedule(context, replace = true)
    }

    fun setTime(context: Context, hour: Int, minute: Int) {
        FocusState.prefs(context).edit().putInt(KEY_HOUR, hour).putInt(KEY_MINUTE, minute).apply()
        DailyReminderWorker.schedule(context, replace = true)
    }
}
