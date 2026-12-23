package com.focuslockapp.myapplication

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import java.util.TimeZone
import java.util.UUID

/**
 * Daily app limits on this phone: the limits themselves and Strict mode (FocusPrefs, backed up,
 * like the schedule), and today's counters (FocusDeviceState, not backed up): unlocks used,
 * bonus minutes per limit, warnings already shown. Counters reset when the day changes.
 *
 * Which apps were used, and for how long, never leaves the phone (privacy policy + Data safety).
 */
object LimitStore {

    private const val KEY_LIMITS = "APP_LIMITS_V1"
    private const val KEY_STRICT = "LIMITS_STRICT"
    private const val KEY_STRICT_OFF_FROM = "LIMITS_STRICT_OFF_FROM"

    private const val KEY_DAY = "LIMITS_DAY"
    private const val KEY_UNLOCKS = "LIMITS_UNLOCKS"
    private const val PREFIX_BONUS = "LIMITS_BONUS_"
    private const val PREFIX_WARNED = "LIMITS_WARNED_"
    private const val PREFIX_REACHED = "LIMITS_REACHED_"

    private fun tz(): TimeZone = TimeZone.getDefault()
    fun today(now: Long = System.currentTimeMillis()) = AppLimits.today(now, tz())
    private fun tomorrow(now: Long = System.currentTimeMillis()) = AppLimits.tomorrow(now, tz())

    // The blocker reads limits every second or two: keep the parsed list until the next save.
    @Volatile private var cachedJson: String? = null
    @Volatile private var cached: List<AppLimits.Limit> = emptyList()

    /** Limits as saved (pending changes not folded in). */
    private fun saved(context: Context): List<AppLimits.Limit> {
        val json = FocusState.prefs(context).getString(KEY_LIMITS, null)
        if (json != cachedJson) {
            cached = AppLimits.fromJson(json)
            cachedJson = json
        }
        return cached
    }

    /** Limits as they apply today. */
    fun limits(context: Context, now: Long = System.currentTimeMillis()): List<AppLimits.Limit> {
        val day = today(now)
        return saved(context).map { it.on(day) }
    }

    fun limit(context: Context, id: String): AppLimits.Limit? = limits(context).firstOrNull { it.id == id }

    /** The saved limit, with any change still waiting for tomorrow. */
    fun savedLimit(context: Context, id: String): AppLimits.Limit? = saved(context).firstOrNull { it.id == id }

    fun hasLimits(context: Context) = saved(context).isNotEmpty()

    private fun save(context: Context, limits: List<AppLimits.Limit>) {
        FocusState.prefs(context).edit().putString(KEY_LIMITS, AppLimits.toJson(limits)).commit()
        // The blocker must run whenever a limit exists (and may stop when the last one goes).
        FocusState.syncService(context)
    }

    fun create(context: Context, name: String, packages: Set<String>, minutes: Int): AppLimits.Limit {
        val limit = AppLimits.create(UUID.randomUUID().toString(), name, packages, minutes, System.currentTimeMillis())
        save(context, saved(context) + limit)
        return limit
    }

    /** Saves an edit with the anti-cheat rules; returns the limit as it now stands. */
    fun update(context: Context, id: String, name: String, packages: Set<String>, minutes: Int): AppLimits.Limit? {
        val now = System.currentTimeMillis()
        var result: AppLimits.Limit? = null
        val updated = saved(context).map {
            if (it.id != id) it
            else AppLimits.edit(it, name, packages, minutes, today(now), tomorrow(now)).also { e -> result = e }
        }
        save(context, updated)
        return result
    }

    /** False (nothing deleted) while the limit is used up for today. */
    fun delete(context: Context, id: String): Boolean {
        val limit = limit(context, id) ?: return true
        if (!AppLimits.canDelete(remainingMs(context, limit, usageToday(context)))) return false
        save(context, saved(context).filter { it.id != id })
        return true
    }

    // ------------------------------------------------------------------ strict mode

    fun isStrict(context: Context): Boolean {
        val p = FocusState.prefs(context)
        return AppLimits.isStrict(p.getBoolean(KEY_STRICT, false), p.getString(KEY_STRICT_OFF_FROM, null), today())
    }

    /** The day Strict mode turns off, if switching it off is waiting for tomorrow. */
    fun strictOffFrom(context: Context): String? {
        val p = FocusState.prefs(context)
        return if (p.getBoolean(KEY_STRICT, false)) p.getString(KEY_STRICT_OFF_FROM, null) else null
    }

    fun setStrict(context: Context, on: Boolean) {
        val edit = FocusState.prefs(context).edit()
        if (on) {
            edit.putBoolean(KEY_STRICT, true).remove(KEY_STRICT_OFF_FROM)
        } else if (isStrict(context)) {
            edit.putString(KEY_STRICT_OFF_FROM, tomorrow()) // off from tomorrow
        } else {
            edit.putBoolean(KEY_STRICT, false).remove(KEY_STRICT_OFF_FROM)
        }
        edit.apply()
    }

    // ------------------------------------------------------------------ today's counters

    /** Today's counters, cleared on the first read of a new day. */
    private fun daily(context: Context): android.content.SharedPreferences {
        val s = FocusState.state(context)
        val day = today()
        if (s.getString(KEY_DAY, null) != day) {
            val edit = s.edit()
            for (key in s.all.keys) {
                if (key.startsWith(PREFIX_BONUS) || key.startsWith(PREFIX_WARNED) || key.startsWith(PREFIX_REACHED)) edit.remove(key)
            }
            edit.putInt(KEY_UNLOCKS, 0).putString(KEY_DAY, day).commit()
        }
        return s
    }

    fun unlocksToday(context: Context) = daily(context).getInt(KEY_UNLOCKS, 0)
    fun bonusMinutes(context: Context, id: String) = daily(context).getInt(PREFIX_BONUS + id, 0)

    fun unlockOffer(context: Context): AppLimits.UnlockOffer? =
        AppLimits.unlockOffer(unlocksToday(context), isStrict(context))

    fun grantUnlock(context: Context, id: String, bonusMinutes: Int) {
        val s = daily(context)
        s.edit()
            .putInt(KEY_UNLOCKS, s.getInt(KEY_UNLOCKS, 0) + 1)
            .putInt(PREFIX_BONUS + id, s.getInt(PREFIX_BONUS + id, 0) + bonusMinutes)
            .commit()
    }

    fun warnedLevel(context: Context, id: String) = daily(context).getInt(PREFIX_WARNED + id, AppLimits.WARN_NONE)
    fun setWarnedLevel(context: Context, id: String, level: Int) {
        daily(context).edit().putInt(PREFIX_WARNED + id, level).apply()
    }

    /** True the first time a limit runs out today (for the once-a-day analytics event). */
    fun markReachedOnce(context: Context, id: String): Boolean {
        val s = daily(context)
        if (s.getBoolean(PREFIX_REACHED + id, false)) return false
        s.edit().putBoolean(PREFIX_REACHED + id, true).apply()
        return true
    }

    // ------------------------------------------------------------------ usage

    private val USEFUL_EVENTS = setOf(
        AppLimits.ACTIVITY_RESUMED, AppLimits.ACTIVITY_PAUSED, AppLimits.ACTIVITY_STOPPED,
        AppLimits.SCREEN_NON_INTERACTIVE, AppLimits.KEYGUARD_SHOWN, AppLimits.DEVICE_SHUTDOWN,
    )

    /** Today's foreground usage. Empty without Usage access. */
    @Suppress("DEPRECATION")
    fun usageToday(context: Context, now: Long = System.currentTimeMillis()): AppLimits.Usage {
        val dayStart = AppLimits.dayStart(now, tz())
        return try {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val events = usm.queryEvents(dayStart - AppLimits.LOOKBACK_MS, now)
            val list = ArrayList<AppLimits.Event>()
            val e = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                if (e.eventType in USEFUL_EVENTS) list += AppLimits.Event(e.packageName, e.className, e.timeStamp, e.eventType)
            }
            AppLimits.Usage(list, dayStart, now)
        } catch (e: Exception) {
            AppLimits.Usage(emptyList(), dayStart, now)
        }
    }

    fun remainingMs(context: Context, limit: AppLimits.Limit, usage: AppLimits.Usage): Long =
        AppLimits.remainingMs(limit, usage.usedMs(limit), bonusMinutes(context, limit.id))

    fun nextResetMillis(now: Long = System.currentTimeMillis()) = AppLimits.nextReset(now, tz())

    /** "28 of 40 min" (bonus included in the total once an unlock was used). */
    fun meterText(context: Context, limit: AppLimits.Limit, usage: AppLimits.Usage): String {
        val usedMin = (usage.usedMs(limit) / 60_000).toInt()
        val total = limit.minutes + bonusMinutes(context, limit.id)
        return "${minOf(usedMin, total)} of ${formatMinutes(total)}"
    }

    /** "40 min", "1 h", "1 h 30 min". */
    fun formatMinutes(minutes: Int): String {
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h == 0 -> "$m min"
            m == 0 -> "$h h"
            else -> "$h h $m min"
        }
    }
}
