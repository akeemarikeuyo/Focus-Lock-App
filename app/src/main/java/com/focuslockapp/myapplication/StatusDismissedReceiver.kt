package com.focuslockapp.myapplication

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * The user swiped the status notification away (Android 14+ allows it for a foreground
 * service). [BlockerService] then keeps it hidden until it matters again: a few minutes left
 * on a limit in the app in front, or a lock starting.
 */
class StatusDismissedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        FocusState.state(context).edit().putBoolean(KEY, true).apply()
    }

    companion object {
        const val KEY = "STATUS_NOTIFICATION_DISMISSED"

        fun isDismissed(context: Context) = FocusState.state(context).getBoolean(KEY, false)

        fun clear(context: Context) {
            FocusState.state(context).edit().putBoolean(KEY, false).apply()
        }
    }
}
