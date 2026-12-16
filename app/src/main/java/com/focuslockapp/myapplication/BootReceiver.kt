package com.focuslockapp.myapplication

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Re-syncs locks and reminders whenever alarms may have been lost or are now wrong:
 * reboot, app update, the clock or time zone changing, and the "Alarms & reminders"
 * permission being granted or revoked.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in HANDLED_ACTIONS) return

        // Older versions set a local 9am alarm that re-armed itself; make sure it's gone.
        MainActivity.cancelLegacyReminderAlarm(context)

        // Starts the blocker if a window is active now, otherwise re-arms the wake alarm.
        FocusState.syncService(context)
        FocusState.updateAutoStop(context)

        // A new clock or time zone moves "9:00 local time"; WorkManager keeps the old delay.
        DailyReminderWorker.schedule(context, replace = true)
    }

    private companion object {
        val HANDLED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, // "android.intent.action.TIME_SET"
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
        )
    }
}
