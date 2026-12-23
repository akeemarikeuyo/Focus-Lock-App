package com.focuslockapp.myapplication

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Build
import androidx.appcompat.app.AlertDialog
import com.google.firebase.analytics.FirebaseAnalytics

/**
 * Offers the home screen widget once: after the first lock or the first daily limit.
 * Seeing time left on the home screen brings people back to the app.
 */
object WidgetPrompt {
    private const val KEY_SHOWN = "WIDGET_PROMPT_SHOWN"

    /** Returns true if the offer was shown (so callers don't stack another prompt on top). */
    fun offerOnce(activity: Activity): Boolean {
        val prefs = FocusState.prefs(activity)
        if (prefs.getBoolean(KEY_SHOWN, false) || LimitsWidget.hasWidgets(activity)) return false
        prefs.edit().putBoolean(KEY_SHOWN, true).apply()
        val analytics = FirebaseAnalytics.getInstance(activity)
        val manager = AppWidgetManager.getInstance(activity)
        val canPin = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.isRequestPinAppWidgetSupported
        AlertDialog.Builder(activity)
            .setTitle(R.string.widget_prompt_title)
            .setMessage(if (canPin) R.string.widget_prompt_message else R.string.widget_prompt_manual)
            .setPositiveButton(if (canPin) R.string.widget_prompt_add else R.string.got_it) { _, _ ->
                if (canPin && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    // The launcher shows its own "Add to home screen" sheet.
                    manager.requestPinAppWidget(ComponentName(activity, LimitsWidget::class.java), null, null)
                    analytics.logEvent("widget_prompt_add", null)
                }
            }
            .setNegativeButton(if (canPin) R.string.not_now else 0, null)
            .show()
        analytics.logEvent("widget_prompt_shown", null)
        return true
    }
}
