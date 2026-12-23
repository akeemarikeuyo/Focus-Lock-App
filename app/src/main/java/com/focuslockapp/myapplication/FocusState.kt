package com.focuslockapp.myapplication

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Single source of truth for lock state, shared by the home screen, the coach,
 * the boot receiver, the alarms, the watchdog worker and the Quick Settings tile.
 *
 * Two independent locks can be on at the same time:
 *  - Manual focus mode: the user's selected apps, inside the daily start/end window
 *    (every day with Repeat Daily, otherwise one concrete window).
 *  - Coach lock: started from the AI coach, blocks social apps (plus the selected apps)
 *    between LOCK_START_TIME and LOCK_END_TIME.
 *
 * Storage: [prefs] ("FocusPrefs") holds settings and stats and is backed up. [state]
 * ("FocusDeviceState") holds whether a lock is running right now. It is excluded from backup,
 * so restoring onto a new phone never starts a lock nobody asked for.
 */
object FocusState {

    const val PREFS = "FocusPrefs"
    const val STATE_PREFS = "FocusDeviceState"

    // Settings + stats (FocusPrefs, backed up)
    const val KEY_SAVED_APPS = "saved_apps"
    const val KEY_START_HOUR = "START_HOUR"
    const val KEY_START_MIN = "START_MIN"
    const val KEY_END_HOUR = "END_HOUR"
    const val KEY_END_MIN = "END_MIN"
    const val KEY_REPEAT_DAILY = "REPEAT_DAILY"
    const val KEY_BLOCK_COUNT = "BLOCK_COUNT"
    const val KEY_STREAK = "STREAK_DAYS"
    const val KEY_LAST_FOCUS_DAY = "LAST_FOCUS_DAY"

    // Running-lock state (FocusDeviceState, not backed up)
    const val KEY_SERVICE_ACTIVE = "SERVICE_ACTIVE"
    const val KEY_ACTIVATION_DATE = "MANUAL_BLOCK_ACTIVATION_DATE"
    const val KEY_MANUAL_START_MILLIS = "MANUAL_START_MILLIS"
    const val KEY_MANUAL_END_MILLIS = "MANUAL_END_MILLIS"
    const val KEY_AI_LOCKED = "IS_LOCKED"
    const val KEY_AI_START = "LOCK_START_TIME"
    const val KEY_AI_END = "LOCK_END_TIME"
    const val KEY_AI_REASON = "LOCK_REASON"

    private const val KEY_STATE_MIGRATED = "MIGRATED_FROM_FOCUS_PREFS"
    private val MIGRATED_KEYS = listOf(
        KEY_SERVICE_ACTIVE, KEY_ACTIVATION_DATE, KEY_AI_LOCKED, KEY_AI_START, KEY_AI_END, KEY_AI_REASON,
    )

    const val DEFAULT_START_HOUR = 9
    const val DEFAULT_END_HOUR = 17

    private const val AUTO_STOP_REQUEST_CODE = 201
    private const val WAKE_REQUEST_CODE = 202
    private const val ACTIVATE_REQUEST_CODE = 203

    const val ALERT_CHANNEL_ID = "FocusAlertChannel"
    private const val ACTIVATE_NOTIFICATION_ID = 3

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Running-lock state; moved out of [prefs] in 2.0.0 (copied over once on first use). */
    @Synchronized
    fun state(context: Context): SharedPreferences {
        val state = context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
        if (!state.getBoolean(KEY_STATE_MIGRATED, false)) {
            migrateLegacyState(prefs(context), state, keepValues = isInPlaceUpdate(context))
        }
        return state
    }

    /**
     * True when this install was updated from an older version (not freshly installed). A fresh
     * install can still find lock keys in FocusPrefs if Android restored a 1.x backup; those
     * belong to another phone and are dropped instead of migrated.
     */
    private fun isInPlaceUpdate(context: Context): Boolean = try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        info.lastUpdateTime > info.firstInstallTime
    } catch (e: Exception) {
        true
    }

    private fun migrateLegacyState(old: SharedPreferences, state: SharedPreferences, keepValues: Boolean) {
        val all = old.all
        val stateEdit = state.edit()
        val oldEdit = old.edit()
        for (key in MIGRATED_KEYS) {
            if (!all.containsKey(key)) continue
            oldEdit.remove(key)
            if (!keepValues) continue
            when (val value = all[key]) {
                is Boolean -> stateEdit.putBoolean(key, value)
                is Long -> stateEdit.putLong(key, value)
                is String -> stateEdit.putString(key, value)
            }
        }
        stateEdit.putBoolean(KEY_STATE_MIGRATED, true).commit()
        oldEdit.apply()
    }

    private fun tz(): TimeZone = TimeZone.getDefault()

    // ---------------------------------------------------------------- schedule settings

    fun startMinute(context: Context): Int {
        val p = prefs(context)
        return p.getInt(KEY_START_HOUR, DEFAULT_START_HOUR) * 60 + p.getInt(KEY_START_MIN, 0)
    }

    fun endMinute(context: Context): Int {
        val p = prefs(context)
        return p.getInt(KEY_END_HOUR, DEFAULT_END_HOUR) * 60 + p.getInt(KEY_END_MIN, 0)
    }

    fun isRepeatDaily(context: Context) = prefs(context).getBoolean(KEY_REPEAT_DAILY, false)

    // ---------------------------------------------------------------- state queries

    fun isManualActive(context: Context) = state(context).getBoolean(KEY_SERVICE_ACTIVE, false)

    /** Coach lock is set and has not ended yet (it may still be waiting for its start time). */
    fun isAiLockPendingOrActive(context: Context, now: Long = System.currentTimeMillis()): Boolean {
        val s = state(context)
        return s.getBoolean(KEY_AI_LOCKED, false) && now < s.getLong(KEY_AI_END, 0)
    }

    /** Coach lock is currently blocking (allowing for an alarm that fires a moment early). */
    fun isAiLockActive(context: Context, now: Long = System.currentTimeMillis()): Boolean {
        val s = state(context)
        return s.getBoolean(KEY_AI_LOCKED, false) &&
            now >= s.getLong(KEY_AI_START, 0) - FocusSchedule.START_TOLERANCE_MS &&
            now < s.getLong(KEY_AI_END, 0)
    }

    fun aiLockEndMillis(context: Context) = state(context).getLong(KEY_AI_END, 0)
    fun aiLockReason(context: Context): String = state(context).getString(KEY_AI_REASON, null) ?: "Focus"

    /** A lock is on (blocking now or waiting for its start time). Daily limits don't count. */
    fun shouldServiceRun(context: Context) = isManualActive(context) || isAiLockPendingOrActive(context)

    /** Daily limits need the blocker running all day, not only inside lock windows (2.1.0). */
    fun limitsNeedService(context: Context) = LimitStore.hasLimits(context)

    /**
     * The window of a one-off (non-repeating) session; null for Repeat Daily and "always on".
     * Sessions started by 1.6.x have only an activation date: their window is rebuilt and saved.
     */
    fun oneOffWindow(context: Context, now: Long = System.currentTimeMillis()): FocusSchedule.Window? {
        if (isRepeatDaily(context)) return null
        val start = startMinute(context)
        val end = endMinute(context)
        if (FocusSchedule.isAlwaysOn(start, end)) return null
        val s = state(context)
        val endMillis = s.getLong(KEY_MANUAL_END_MILLIS, 0L)
        if (endMillis > 0L) return FocusSchedule.Window(s.getLong(KEY_MANUAL_START_MILLIS, 0L), endMillis)

        val legacyDay = s.getString(KEY_ACTIVATION_DATE, null) ?: return null
        val window = FocusSchedule.legacyOneOffWindow(start, end, legacyDay, now, tz()) ?: return null
        s.edit().putLong(KEY_MANUAL_START_MILLIS, window.startMillis)
            .putLong(KEY_MANUAL_END_MILLIS, window.endMillis).apply()
        return window
    }

    /** Manual focus mode is on AND we are inside its window right now. */
    fun isManualBlockingNow(context: Context, now: Long = System.currentTimeMillis()): Boolean {
        if (!isManualActive(context)) return false
        val start = startMinute(context)
        val end = endMinute(context)
        if (FocusSchedule.isAlwaysOn(start, end)) return true // e.g. 12:00 AM - 12:00 AM
        if (isRepeatDaily(context)) return FocusSchedule.isInDailyWindow(start, end, now, tz())
        val window = oneOffWindow(context, now) ?: return false
        return FocusSchedule.isInOneOffWindow(window, now)
    }

    /** Next time the manual lock starts blocking, or null if it is not waiting to start. */
    fun nextManualStartMillis(context: Context, now: Long = System.currentTimeMillis()): Long? {
        if (!isManualActive(context)) return null
        val start = startMinute(context)
        if (FocusSchedule.isAlwaysOn(start, endMinute(context))) return null
        if (isRepeatDaily(context)) return FocusSchedule.nextDailyStart(start, now, tz())
        return oneOffWindow(context, now)?.startMillis?.takeIf { it > now }
    }

    /** When the lock that is blocking now ends; null if none is blocking or it's "always on". */
    fun blockingEndMillis(context: Context, now: Long = System.currentTimeMillis()): Long? {
        var end = 0L
        if (isAiLockActive(context, now)) end = aiLockEndMillis(context)
        if (isManualBlockingNow(context, now)) end = maxOf(end, manualEndMillis(context, now) ?: return null)
        return end.takeIf { it > now }
    }

    /** Manual session ends at this time today/tonight (for the block screen countdown). */
    fun manualEndMillis(context: Context, now: Long = System.currentTimeMillis()): Long? {
        val start = startMinute(context)
        val end = endMinute(context)
        if (FocusSchedule.isAlwaysOn(start, end)) return null
        oneOffWindow(context, now)?.let { return it.endMillis }
        val todayEnd = FocusSchedule.atMinuteOfDay(now, end, tz())
        return if (todayEnd > now) todayEnd else FocusSchedule.atMinuteOfDay(now, end, tz(), addDays = 1)
    }

    private fun timeFmt() = SimpleDateFormat("h:mm a", Locale.getDefault())

    private fun hm(minuteOfDay: Int): String = timeFmt().format(Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, minuteOfDay / 60); set(Calendar.MINUTE, minuteOfDay % 60)
    }.time)

    /** "today" / "tomorrow" / "Mon 17 Nov" for [millis]. */
    private fun dayLabel(millis: Long, now: Long): String = when (FocusSchedule.dayString(millis, tz())) {
        FocusSchedule.dayString(now, tz()) -> "today"
        FocusSchedule.dayString(now, tz(), 1) -> "tomorrow"
        else -> SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(millis))
    }

    /**
     * Short detail line for the home status card, e.g. "Until 6:40 pm" or
     * "Starts tomorrow at 6:10 pm · ends 6:40 pm".
     */
    fun statusDetail(context: Context): String {
        val now = System.currentTimeMillis()
        val start = startMinute(context)
        val end = endMinute(context)

        if (isAiLockActive(context, now)) {
            return "${aiLockReason(context)} Mode until " + timeFmt().format(Date(aiLockEndMillis(context)))
        }
        if (isManualBlockingNow(context, now)) {
            return if (FocusSchedule.isAlwaysOn(start, end)) "Until you stop it" else "Until " + hm(end)
        }
        if (isAiLockPendingOrActive(context, now)) {
            val aiStart = state(context).getLong(KEY_AI_START, now)
            return "Coach lock starts ${dayLabel(aiStart, now)} at " + timeFmt().format(Date(aiStart))
        }
        val next = nextManualStartMillis(context, now)
        if (next != null) {
            val repeat = if (isRepeatDaily(context)) " · every day" else ""
            return "Starts ${dayLabel(next, now)} at ${hm(start)} · ends ${hm(end)}$repeat"
        }
        return "Pick apps and a time, then tap Activate Lock"
    }

    /** Human-readable status for the toast and the ongoing notification. */
    fun statusText(context: Context): String {
        val now = System.currentTimeMillis()
        val start = startMinute(context)
        val end = endMinute(context)

        if (isAiLockActive(context, now)) {
            return "Coach lock: blocking until " + timeFmt().format(Date(aiLockEndMillis(context)))
        }
        if (isManualBlockingNow(context, now)) {
            return if (FocusSchedule.isAlwaysOn(start, end)) "Blocking until you stop it"
            else "Blocking until " + hm(end)
        }
        if (isAiLockPendingOrActive(context, now) || isManualActive(context)) {
            // e.g. "Scheduled: starts tomorrow at 6:45 pm · ends 6:55 pm"
            return "Scheduled: " + statusDetail(context).replaceFirstChar { it.lowercase() }
        }
        return "Focus mode is off"
    }

    // ---------------------------------------------------------------- manual focus mode

    fun startManualFocus(
        context: Context,
        apps: Set<String>,
        startHour: Int, startMin: Int,
        endHour: Int, endMin: Int,
        repeatDaily: Boolean,
    ) {
        val now = System.currentTimeMillis()
        // Settings are saved so the service restarts identically (reboot, update, tile).
        prefs(context).edit()
            .putStringSet(KEY_SAVED_APPS, apps)
            .putInt(KEY_START_HOUR, startHour).putInt(KEY_START_MIN, startMin)
            .putInt(KEY_END_HOUR, endHour).putInt(KEY_END_MIN, endMin)
            .putBoolean(KEY_REPEAT_DAILY, repeatDaily)
            .commit()

        // A one-off session gets a concrete [start, end) — it may begin tomorrow.
        val window = if (repeatDaily) null
        else FocusSchedule.oneOffWindow(startHour * 60 + startMin, endHour * 60 + endMin, now, tz())
        state(context).edit()
            .putString(KEY_ACTIVATION_DATE, FocusSchedule.dayString(now, tz()))
            .putLong(KEY_MANUAL_START_MILLIS, window?.startMillis ?: 0L)
            .putLong(KEY_MANUAL_END_MILLIS, window?.endMillis ?: 0L)
            .putBoolean(KEY_SERVICE_ACTIVE, true)
            .commit()

        updateAutoStop(context)
        if (isManualBlockingNow(context, now)) markFocusDay(context)
        syncService(context)
    }

    /** Re-starts manual focus from the times and apps already saved (used by the tile). */
    fun startManualFocusFromSaved(context: Context): Boolean {
        val p = prefs(context)
        val apps = p.getStringSet(KEY_SAVED_APPS, emptySet()) ?: emptySet()
        if (apps.isEmpty()) return false
        startManualFocus(
            context, apps,
            p.getInt(KEY_START_HOUR, DEFAULT_START_HOUR), p.getInt(KEY_START_MIN, 0),
            p.getInt(KEY_END_HOUR, DEFAULT_END_HOUR), p.getInt(KEY_END_MIN, 0),
            p.getBoolean(KEY_REPEAT_DAILY, false),
        )
        return true
    }

    /** Stop button: turns off manual focus mode and any coach lock. */
    fun stopAll(context: Context) {
        state(context).edit()
            .putBoolean(KEY_SERVICE_ACTIVE, false)
            .putLong(KEY_MANUAL_START_MILLIS, 0L)
            .putLong(KEY_MANUAL_END_MILLIS, 0L)
            .putBoolean(KEY_AI_LOCKED, false)
            .putLong(KEY_AI_END, 0)
            .commit()
        cancelAutoStop(context)
        cancelWake(context)
        cancelActivationNotification(context)
        // Stops the blocker and the watchdog, unless daily limits still need them.
        syncService(context)
    }

    /** End of a one-off (non-repeating) manual session. Leaves a running coach lock alone. */
    fun endManualSession(context: Context) {
        state(context).edit().putBoolean(KEY_SERVICE_ACTIVE, false)
            .putLong(KEY_MANUAL_START_MILLIS, 0L).putLong(KEY_MANUAL_END_MILLIS, 0L).commit()
        syncService(context)
    }

    // ---------------------------------------------------------------- coach lock

    fun startAiLock(context: Context, startMillis: Long, endMillis: Long, reason: String) {
        state(context).edit()
            .putBoolean(KEY_AI_LOCKED, true)
            .putLong(KEY_AI_START, startMillis)
            .putLong(KEY_AI_END, endMillis)
            .putString(KEY_AI_REASON, reason)
            .commit()
        if (startMillis <= System.currentTimeMillis()) markFocusDay(context)
        syncService(context)
    }

    // ---------------------------------------------------------------- service + alarms

    fun isBlockingNow(context: Context) = isAiLockActive(context) || isManualBlockingNow(context)

    /**
     * The blocker (and its ongoing notification) runs ONLY while something is being blocked.
     * Between windows it is stopped and an alarm wakes it at the next start time. A WorkManager
     * watchdog re-runs this every 15 minutes while a lock is on, in case the phone killed the
     * service or dropped the alarm.
     *
     * Call this whenever lock state may have changed: Start, coach lock, app open, reboot,
     * app update, clock/time zone change, the wake alarm, the watchdog, and when a window ends
     * inside the service.
     */
    fun syncService(context: Context) {
        expireFinishedLocks(context)
        if (isBlockingNow(context)) {
            cancelWake(context)
            startBlockerService(context)
        } else if (limitsNeedService(context)) {
            // Limits are checked all day; the running blocker also notices a lock starting,
            // and the wake alarm stays as a backup.
            startBlockerService(context)
            scheduleNextWake(context)
        } else if (shouldServiceRun(context) && !canSleepBetweenWindows(context)) {
            // No "Alarms & reminders" permission: we can't be woken exactly at the start
            // time, so keep the blocker running (it checks every 30 s between windows).
            startBlockerService(context)
            // Backup trigger: an inexact setAndAllowWhileIdle alarm at the next start, in case
            // the phone maker kills the idle service before the window begins.
            scheduleNextWake(context)
        } else {
            context.stopService(Intent(context, BlockerService::class.java))
            cancelActivationNotification(context)
            scheduleNextWake(context)
        }
        if (shouldServiceRun(context) || limitsNeedService(context)) FocusWatchdogWorker.schedule(context)
        else FocusWatchdogWorker.cancel(context)
        refreshTile(context)
    }

    /** Exact alarms let the blocker sleep between windows. */
    fun canSleepBetweenWindows(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return alarmManager.canScheduleExactAlarms()
    }

    /** Turns off a finished coach lock, and a one-off session once its end time has passed. */
    fun expireFinishedLocks(context: Context) {
        val s = state(context)
        val now = System.currentTimeMillis()
        if (s.getBoolean(KEY_AI_LOCKED, false) && now >= s.getLong(KEY_AI_END, 0)) {
            s.edit().putBoolean(KEY_AI_LOCKED, false).apply()
        }
        if (isManualActive(context) && !isRepeatDaily(context)) {
            val window = oneOffWindow(context, now)
            val alwaysOn = FocusSchedule.isAlwaysOn(startMinute(context), endMinute(context))
            if (!alwaysOn && (window == null || FocusSchedule.isOneOffFinished(window, now))) {
                s.edit().putBoolean(KEY_SERVICE_ACTIVE, false)
                    .putLong(KEY_MANUAL_START_MILLIS, 0L).putLong(KEY_MANUAL_END_MILLIS, 0L).apply()
                cancelAutoStop(context)
            }
        }
    }

    private fun scheduleNextWake(context: Context) {
        val now = System.currentTimeMillis()
        val candidates = mutableListOf<Long>()
        nextManualStartMillis(context, now)?.let { candidates += it }
        if (isAiLockPendingOrActive(context, now)) candidates += state(context).getLong(KEY_AI_START, now)
        val next = FocusSchedule.nextWakeMillis(candidates, now)
        if (next == null) {
            cancelWake(context)
            return
        }
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        try {
            if (canSleepBetweenWindows(context)) {
                // An alarm clock is never deferred by Doze or App Standby buckets (setExact* can
                // be limited to once a day in the "restricted" bucket — why Repeat Daily died
                // after ~2 days), and it lets the receiver start the foreground service.
                val show = PendingIntent.getActivity(
                    context, WAKE_REQUEST_CODE, Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(next, show), wakeIntent(context))
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, wakeIntent(context))
            }
        } catch (e: SecurityException) {
            Log.w("FocusState", "Could not schedule wake alarm", e)
        }
    }

    private fun cancelWake(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        alarmManager.cancel(wakeIntent(context))
    }

    private fun wakeIntent(context: Context) = PendingIntent.getBroadcast(
        context, WAKE_REQUEST_CODE, Intent(context, FocusWakeReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun startBlockerService(context: Context) {
        val intent = Intent(context, BlockerService::class.java)
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                context.startService(intent)
            } else if (BlockerService.isRunning) {
                // Already in the foreground: a plain start just delivers onStartCommand so the
                // service reloads its settings. Allowed because the app has a foreground service.
                // isRunning can be briefly stale while the service is being torn down; then the
                // app is no longer exempt and startService throws, so start it as a foreground
                // service instead (onStartCommand always calls startForeground).
                try {
                    context.startService(intent)
                } catch (e: IllegalStateException) {
                    Log.w("FocusState", "startService refused (service stopping?), using startForegroundService", e)
                    context.startForegroundService(intent)
                }
            } else {
                context.startForegroundService(intent)
            }
            cancelActivationNotification(context)
        } catch (e: Exception) {
            // Android 12+ refuses to start a foreground service from the background in some
            // cases (ForegroundServiceStartNotAllowedException, or IllegalStateException
            // before 12). Don't fail silently: ask the user to tap once to activate.
            Log.w("FocusState", "Could not start BlockerService", e)
            if (isBlockingNow(context)) notifyActivationNeeded(context)
        }
    }

    /** High-priority "tap to activate" notification when the blocker couldn't start by itself. */
    private fun notifyActivationNeeded(context: Context) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        createAlertChannel(context)
        val open = PendingIntent.getActivity(
            context, ACTIVATE_REQUEST_CODE,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = context.getString(R.string.activation_needed_text)
        val notification = NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(ACTIVATE_NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            Log.w("FocusState", "Notification permission missing", e)
        }
    }

    private fun cancelActivationNotification(context: Context) {
        NotificationManagerCompat.from(context).cancel(ACTIVATE_NOTIFICATION_ID)
    }

    fun createAlertChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            ALERT_CHANNEL_ID, context.getString(R.string.channel_alerts_name), NotificationManager.IMPORTANCE_HIGH,
        ).apply { description = context.getString(R.string.channel_alerts_description) }
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    /**
     * One-off sessions end at their end time. Repeating sessions must NOT be stopped there,
     * otherwise "Repeat daily" only ever works for one day.
     */
    fun updateAutoStop(context: Context) {
        val window = if (isManualActive(context)) oneOffWindow(context) else null
        if (window == null || window.endMillis <= System.currentTimeMillis()) {
            cancelAutoStop(context)
            return
        }
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        try {
            if (canSleepBetweenWindows(context)) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, window.endMillis, autoStopIntent(context))
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, window.endMillis, autoStopIntent(context))
            }
        } catch (e: SecurityException) {
            Log.w("FocusState", "Could not schedule auto-stop", e)
        }
    }

    private fun cancelAutoStop(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        alarmManager.cancel(autoStopIntent(context))
    }

    private fun autoStopIntent(context: Context) = PendingIntent.getBroadcast(
        context, AUTO_STOP_REQUEST_CODE, Intent(context, AutoStopReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun refreshTile(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                TileService.requestListeningState(context, ComponentName(context, FocusTileService::class.java))
            } catch (e: Exception) {
                // Tile not added by the user; nothing to refresh.
            }
        }
    }

    // ---------------------------------------------------------------- stats

    /** Lifetime count — no longer reset when a session starts. Limit blocks don't extend the streak. */
    fun recordBlock(context: Context, markFocusDay: Boolean = true) {
        val p = prefs(context)
        p.edit().putInt(KEY_BLOCK_COUNT, p.getInt(KEY_BLOCK_COUNT, 0) + 1).apply()
        if (markFocusDay) markFocusDay(context)
    }

    fun blockCount(context: Context) = prefs(context).getInt(KEY_BLOCK_COUNT, 0)

    /** Counts consecutive days on which a lock was active. */
    fun markFocusDay(context: Context) {
        val p = prefs(context)
        val now = System.currentTimeMillis()
        val today = FocusSchedule.dayString(now, tz())
        val last = p.getString(KEY_LAST_FOCUS_DAY, null)
        if (last == today) return
        val streak = FocusSchedule.nextStreak(last, p.getInt(KEY_STREAK, 0), today, FocusSchedule.dayString(now, tz(), -1))
        p.edit().putString(KEY_LAST_FOCUS_DAY, today).putInt(KEY_STREAK, streak).apply()
    }

    fun focusedToday(context: Context): Boolean =
        prefs(context).getString(KEY_LAST_FOCUS_DAY, null) == FocusSchedule.dayString(System.currentTimeMillis(), tz())

    /** Current streak; 0 if the last focus day was before yesterday. */
    fun streakDays(context: Context): Int {
        val p = prefs(context)
        val now = System.currentTimeMillis()
        return FocusSchedule.displayedStreak(
            p.getString(KEY_LAST_FOCUS_DAY, null), p.getInt(KEY_STREAK, 0),
            FocusSchedule.dayString(now, tz()), FocusSchedule.dayString(now, tz(), -1),
        )
    }
}
