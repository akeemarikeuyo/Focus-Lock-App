package com.focuslockapp.myapplication

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.TimeZone

/**
 * Shows the daily reminder, whoever triggers it (the on-device worker or an FCM push), at most
 * once per local day: [KEY_LAST_REMINDER_DAY] is shared by both paths.
 */
object ReminderNotifier {

    const val CHANNEL_ID = "DailyReminderChannel"
    private const val KEY_LAST_REMINDER_DAY = "LAST_REMINDER_DAY"
    private const val KEY_RECENT_QUOTES = "RECENT_REMINDER_QUOTES"
    private const val REQUEST_CODE = 100

    private fun today() = FocusSchedule.dayString(System.currentTimeMillis(), TimeZone.getDefault())

    /** Called by [DailyReminderWorker]: nag, celebrate the streak, or stay quiet. */
    fun runDailyCheck(context: Context) {
        val now = System.currentTimeMillis()
        val tz = TimeZone.getDefault()
        val p = FocusState.prefs(context)
        val today = today()
        if (reminderAlreadyInTray(context)) markSent(context, today)

        val decision = ReminderLogic.decide(
            lastReminderDay = p.getString(KEY_LAST_REMINDER_DAY, null),
            today = today,
            focusedToday = FocusState.focusedToday(context),
            streakDays = FocusState.streakDays(context),
            withinSendWindow = ReminderLogic.isWithinSendWindow(ReminderSettings.minuteOfDay(context), now, tz),
        )
        when (decision) {
            ReminderLogic.Decision.NAG -> show(context, context.getString(R.string.coach_title), nextQuote(context))
            ReminderLogic.Decision.CELEBRATE ->
                show(context, context.getString(R.string.coach_title), ReminderLogic.celebration(FocusState.streakDays(context)))
            else -> Log.d("Reminder", "Skipped daily reminder: $decision")
        }
    }

    /** Rotates through the quote pool without repeating any of the last few. */
    private fun nextQuote(context: Context): String {
        val quotes = ReminderLogic.quotes(context.getString(R.string.app_name))
        val p = FocusState.prefs(context)
        val recent = ReminderLogic.decodeRecent(p.getString(KEY_RECENT_QUOTES, null))
        val index = ReminderLogic.pickQuoteIndex(quotes.size, recent)
        p.edit().putString(KEY_RECENT_QUOTES, ReminderLogic.encodeRecent(ReminderLogic.updatedRecent(recent, index, quotes.size))).apply()
        return quotes[index]
    }

    /**
     * Shows a reminder unless one was already shown today. Returns true if it was shown.
     * Used by both the worker and [FocusMessagingService].
     */
    fun show(context: Context, title: String, body: String): Boolean {
        val today = today()
        if (FocusState.prefs(context).getString(KEY_LAST_REMINDER_DAY, null) == today) return false
        if (!canNotify(context)) return false
        createChannel(context)

        val open = PendingIntent.getActivity(
            context, REQUEST_CODE,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        return try {
            NotificationManagerCompat.from(context).notify(ReminderLogic.notificationIdForDay(today), notification)
            markSent(context, today)
            true
        } catch (e: SecurityException) {
            Log.w("Reminder", "Notification permission missing", e)
            false
        }
    }

    private fun markSent(context: Context, day: String) {
        FocusState.prefs(context).edit().putString(KEY_LAST_REMINDER_DAY, day).apply()
    }

    /**
     * A push shown by the system while the app was in the background never reaches our code.
     * If one from today is still in the tray, count today as done.
     */
    private fun reminderAlreadyInTray(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        val startOfDay = FocusSchedule.atMinuteOfDay(System.currentTimeMillis(), 0, TimeZone.getDefault())
        return try {
            manager.activeNotifications.any { it.notification.channelId == CHANNEL_ID && it.postTime >= startOfDay }
        } catch (e: Exception) {
            false
        }
    }

    fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /** Must exist before the first push arrives, or Android files it under "Miscellaneous". */
    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID, context.getString(R.string.channel_reminders_name), NotificationManager.IMPORTANCE_HIGH,
        ).apply { description = context.getString(R.string.channel_reminders_description) }
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }
}
