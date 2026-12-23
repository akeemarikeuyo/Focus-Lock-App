package com.focuslockapp.myapplication

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/**
 * Home screen widget: lock status and time left on each daily limit ("Socials · 12 min left").
 * Updated by the blocker while it runs (only when the text changes), when the app opens, and
 * every 30 minutes by Android.
 */
class LimitsWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        updateAll(context)
    }

    companion object {
        @Volatile private var lastContent: Pair<String, List<String>>? = null

        private fun ids(context: Context): IntArray = try {
            AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, LimitsWidget::class.java))
        } catch (e: Exception) {
            IntArray(0)
        }

        fun hasWidgets(context: Context) = ids(context).isNotEmpty()

        /** Reads today's usage off the main thread, then redraws every widget. */
        fun updateAll(context: Context) {
            if (!hasWidgets(context)) return
            val app = context.applicationContext
            Thread({
                val usage = LimitStore.usageToday(app)
                push(app, FocusState.statusText(app), lines(app, usage), force = true)
            }, "LimitsWidget").start()
        }

        fun lines(context: Context, usage: AppLimits.Usage): List<String> =
            LimitStore.limits(context).map { limit ->
                val remaining = LimitStore.remainingMs(context, limit, usage)
                if (remaining <= 0) context.getString(R.string.widget_used_up, limit.name)
                else context.getString(
                    R.string.widget_left, limit.name,
                    LimitStore.formatMinutes(context, ((remaining + 59_999) / 60_000).toInt()),
                )
            }

        /** Redraws the widgets if the content changed (or [force]). Cheap to call often. */
        fun push(context: Context, status: String, lines: List<String>, force: Boolean = false) {
            val content = status to lines
            if (!force && content == lastContent) return
            val widgetIds = ids(context)
            if (widgetIds.isEmpty()) return
            lastContent = content

            val views = RemoteViews(context.packageName, R.layout.widget_limits)
            views.setTextViewText(R.id.tvWidgetStatus, status)
            views.setTextViewText(
                R.id.tvWidgetLimits,
                if (lines.isEmpty()) context.getString(R.string.widget_no_limits) else lines.joinToString("\n"),
            )
            val target = if (lines.isEmpty()) LimitsActivity::class.java else MainActivity::class.java
            views.setOnClickPendingIntent(
                R.id.widgetRoot,
                PendingIntent.getActivity(
                    context, 400, Intent(context, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            AppWidgetManager.getInstance(context).updateAppWidget(widgetIds, views)
        }
    }
}
