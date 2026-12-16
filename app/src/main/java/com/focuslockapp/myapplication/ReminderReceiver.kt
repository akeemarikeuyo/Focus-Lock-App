package com.focuslockapp.myapplication

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Receives a leftover 9am alarm set by versions before 1.6 (once, then MainActivity cancels it).
 * Daily reminders now come from [DailyReminderWorker]; this just hands off to it.
 */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (ReminderSettings.isEnabled(context)) ReminderNotifier.runDailyCheck(context)
    }
}
