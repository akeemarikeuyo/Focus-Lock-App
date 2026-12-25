package com.focuslockapp.myapplication

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/**
 * Daily-limit checks for [BlockerService]. Reading a whole day of usage events is too heavy for
 * every 500 ms check, so it is read when a limited app comes to the front or leaves it, once a
 * minute while one stays in front, and at midnight. Between reads the time in front is added on.
 */
class LimitEnforcer(private val context: Context) {

    private var usage: AppLimits.Usage = AppLimits.Usage.NONE
    private var usageAt = 0L
    private var usageDay = ""
    private var lastApp: String? = null

    /** Limits that apply today; empty when there are none. */
    fun limits(now: Long) = LimitStore.limits(context, now)

    fun hasLimits() = LimitStore.hasLimits(context)

    fun isLimited(app: String?, now: Long) = app != null && limits(now).any { app in it.packages }

    /** Forget cached usage (screen back on, a new lock window...). */
    fun invalidate() {
        usageAt = 0L
    }

    private fun refreshIfNeeded(now: Long, app: String?, limits: List<AppLimits.Limit>) {
        val day = LimitStore.today(now)
        val limitedNow = app != null && limits.any { app in it.packages }
        val limitedBefore = lastApp != null && limits.any { lastApp in it.packages }
        val stale = usageAt == 0L || day != usageDay ||
            (app != lastApp && (limitedNow || limitedBefore)) ||
            (limitedNow && now - usageAt > REFRESH_MS)
        lastApp = app
        if (!stale) return
        usage = LimitStore.usageToday(context, now)
        usageAt = now
        usageDay = day
    }

    /** Usage per package right now: the last read plus the time [app] has been in front since. */
    private fun liveUsage(now: Long, app: String?): AppLimits.Usage =
        if (app == null || usageAt == 0L) usage else usage.live(app, now)

    /**
     * Checks [app] against today's limits. Returns the limit it has used up (block it), or null.
     * Also posts the 75 % / 5 min / 1 min warnings.
     */
    fun check(now: Long, app: String?): AppLimits.Limit? {
        val limits = limits(now)
        if (limits.isEmpty()) return null
        refreshIfNeeded(now, app, limits)
        if (app == null) return null
        val live = liveUsage(now, app)
        var exhausted: AppLimits.Limit? = null
        for (limit in limits) {
            if (app !in limit.packages) continue
            val remaining = LimitStore.remainingMs(context, limit, live)
            if (remaining <= 0) {
                exhausted = limit
                break
            }
            maybeWarn(limit, remaining)
        }
        return exhausted
    }

    /** "Socials: 12 min left today" for the tightest limit on [app], or a summary of all limits. */
    fun statusText(now: Long, app: String?): String? {
        val limits = limits(now)
        if (limits.isEmpty()) return null
        val live = liveUsage(now, app)
        val mine = limits.filter { app != null && app in it.packages }
        if (mine.isNotEmpty()) {
            val tightest = mine.minBy { LimitStore.remainingMs(context, it, live) }
            val left = ((LimitStore.remainingMs(context, tightest, live) + 59_999) / 60_000).toInt().coerceAtLeast(0)
            return context.getString(R.string.limit_left_status, tightest.name, LimitStore.formatMinutes(context, left))
        }
        val busiest = limits.maxBy { live.usedMs(it).toDouble() / it.allowedMs }
        return context.getString(R.string.limit_summary_status, busiest.name, LimitStore.meterText(context, busiest, live))
    }

    /** True when [app] is limited and has [NEAR_LIMIT_MS] or less left today (or none). */
    fun isNearLimit(now: Long, app: String?): Boolean {
        if (app == null) return false
        val live = liveUsage(now, app)
        return limits(now).any { app in it.packages && LimitStore.remainingMs(context, it, live) <= NEAR_LIMIT_MS }
    }

    /** Widget lines from the cached usage (no extra event reads). */
    fun widgetLines(now: Long, app: String?): List<String> = LimitsWidget.lines(context, liveUsage(now, app))

    private fun maybeWarn(limit: AppLimits.Limit, remainingMs: Long) {
        val budget = limit.allowedMs + LimitStore.bonusMinutes(context, limit.id) * 60_000L
        val level = AppLimits.warningLevel(budget, remainingMs)
        if (level == AppLimits.WARN_NONE || level <= LimitStore.warnedLevel(context, limit.id)) return
        LimitStore.setWarnedLevel(context, limit.id, level)
        val left = ((remainingMs + 59_999) / 60_000).toInt()
        val text = when (level) {
            AppLimits.WARN_1_MIN -> context.getString(R.string.warn_1_min, limit.name)
            AppLimits.WARN_5_MIN -> restBonusNote(limit, context.getString(R.string.warn_5_min, limit.name))
            else -> context.getString(R.string.warn_75, limit.name, LimitStore.formatMinutes(context, left))
        }
        notify(limit, text)
    }

    /** On a weekend or holiday, adds what the next unlock is worth. */
    private fun restBonusNote(limit: AppLimits.Limit, text: String): String {
        if (HolidayStore.restDay(context) == null) return text
        val offer = LimitStore.unlockOffer(context, limit) ?: return text
        val worth = context.resources.getQuantityString(R.plurals.offer_ads, offer.adsRequired, offer.adsRequired, offer.bonusMinutes)
        return context.getString(R.string.warn_rest_bonus, text, worth)
    }

    private fun notify(limit: AppLimits.Limit, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        createChannel(context)
        val open = PendingIntent.getActivity(
            context, 300, Intent(context, LimitsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("⏳ ${limit.name}")
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter(2 * 60_000L)
            .build()
        try {
            // One notification per limit: a newer warning replaces the older one.
            NotificationManagerCompat.from(context).notify(WARNING_ID_BASE + (limit.id.hashCode() and 0xFFFF), notification)
        } catch (e: SecurityException) {
            // Notifications were turned off.
        }
    }

    companion object {
        private const val REFRESH_MS = 60_000L
        const val NEAR_LIMIT_MS = 5 * 60_000L
        private const val CHANNEL_ID = "LimitWarningsChannel"
        private const val WARNING_ID_BASE = 10_000

        fun createChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val channel = NotificationChannel(
                CHANNEL_ID, context.getString(R.string.channel_limits_name), NotificationManager.IMPORTANCE_HIGH,
            ).apply { description = context.getString(R.string.channel_limits_description) }
            context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }
}
