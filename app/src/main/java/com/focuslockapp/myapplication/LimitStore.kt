package com.focuslockapp.myapplication

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.SharedPreferences
import java.util.TimeZone
import java.util.UUID

/**
 * Daily app limits on this phone.
 *  - FocusPrefs (backed up, like the schedule): the limits.
 *  - FocusDeviceState (not backed up): today's counters (unlocks, bonus minutes, warnings shown,
 *    limits that ran out), the day-by-day history for the weekly report, and each app's usual
 *    daily use before it was limited ("baseline", for "time saved").
 * Counters roll over on the first read of a new day, which also saves the finished day.
 *
 * Which apps were used, and for how long, never leaves the phone (privacy policy + Data safety).
 */
object LimitStore {

    private const val KEY_LIMITS = "APP_LIMITS_V1"

    private const val KEY_DAY = "LIMITS_DAY"
    private const val KEY_UNLOCKS = "LIMITS_UNLOCKS"
    private const val KEY_BLOCKS_AT_START = "LIMITS_BLOCKS_AT_DAY_START"
    private const val PREFIX_BONUS = "LIMITS_BONUS_"
    private const val PREFIX_WARNED = "LIMITS_WARNED_"
    private const val PREFIX_REACHED = "LIMITS_REACHED_"
    private const val KEY_HISTORY = "LIMITS_HISTORY_V1"
    private const val KEY_BASELINES = "LIMITS_BASELINES_V1"

    private fun tz(): TimeZone = TimeZone.getDefault()
    fun today(now: Long = System.currentTimeMillis()) = AppLimits.today(now, tz())
    private fun tomorrow(now: Long = System.currentTimeMillis()) = AppLimits.tomorrow(now, tz())

    // The blocker reads limits every second or two: keep the parsed list until the next save.
    @Volatile private var cachedJson: String? = null
    @Volatile private var cached: List<AppLimits.Limit> = emptyList()

    /** Limits as saved (pending changes not folded in, deleted ones still there until midnight). */
    private fun saved(context: Context): List<AppLimits.Limit> {
        val json = FocusState.prefs(context).getString(KEY_LIMITS, null)
        if (json != cachedJson) {
            cached = AppLimits.fromJson(json)
            cachedJson = json
        }
        return cached
    }

    /** Limits as they apply on the day of [now]. */
    fun limits(context: Context, now: Long = System.currentTimeMillis()): List<AppLimits.Limit> {
        val day = today(now)
        return saved(context).filter { it.isActiveOn(day) }.map { it.on(day) }
    }

    fun limit(context: Context, id: String): AppLimits.Limit? = limits(context).firstOrNull { it.id == id }

    /** The saved limit, with any change still waiting for tomorrow. */
    fun savedLimit(context: Context, id: String): AppLimits.Limit? = saved(context).firstOrNull { it.id == id }

    fun hasLimits(context: Context) = limits(context).isNotEmpty()

    private fun save(context: Context, limits: List<AppLimits.Limit>) {
        // Deleted limits whose day has come are dropped for good.
        val day = today()
        FocusState.prefs(context).edit().putString(KEY_LIMITS, AppLimits.toJson(limits.filter { it.isActiveOn(day) })).commit()
        // The blocker must run whenever a limit exists (and may stop when the last one goes).
        FocusState.syncService(context)
    }

    fun create(context: Context, name: String, packages: Set<String>, minutes: Int): AppLimits.Limit {
        val limit = AppLimits.create(UUID.randomUUID().toString(), name, packages, minutes, System.currentTimeMillis())
        save(context, saved(context) + limit)
        learnBaselinesInBackground(context, packages)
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
        learnBaselinesInBackground(context, packages)
        return result
    }

    /**
     * Deletes a limit. One created today goes at once (returns true); any other keeps applying
     * until midnight (returns false) and can be kept with [undelete].
     */
    fun delete(context: Context, id: String): Boolean {
        val limit = savedLimit(context, id) ?: return true
        val now = System.currentTimeMillis()
        val createdDay = limit.createdAt.takeIf { it > 0 }?.let { AppLimits.today(it, tz()) }
        val result = AppLimits.delete(limit, createdDay, today(now), tomorrow(now))
        save(context, if (result == null) saved(context).filter { it.id != id } else saved(context).map { if (it.id == id) result else it })
        return result == null
    }

    fun undelete(context: Context, id: String) {
        save(context, saved(context).map { if (it.id == id) AppLimits.undelete(it) else it })
    }

    fun isDeleting(context: Context, id: String) = savedLimit(context, id)?.deleteFromDay != null

    // ------------------------------------------------------------------ strict mode

    fun isStrict(context: Context) = StrictMode.isOn(context, StrictMode.Kind.LIMITS)

    // ------------------------------------------------------------------ today's counters

    /** Today's counters, rolled over (and the finished day saved) on the first read of a new day. */
    @Synchronized
    private fun daily(context: Context): SharedPreferences {
        val s = FocusState.state(context)
        val day = today()
        val previous = s.getString(KEY_DAY, null)
        if (previous != day) {
            // Snapshot yesterday's counters before clearing them.
            val all = s.all
            val reached = all.keys.filter { it.startsWith(PREFIX_REACHED) && all[it] == true }.map { it.removePrefix(PREFIX_REACHED) }.toSet()
            val bonus = all.keys.filter { it.startsWith(PREFIX_BONUS) }
                .associate { it.removePrefix(PREFIX_BONUS) to ((all[it] as? Int) ?: 0) }
            val unlocks = (all[KEY_UNLOCKS] as? Int) ?: 0
            val blocksAtStart = (all[KEY_BLOCKS_AT_START] as? Int) ?: FocusState.blockCount(context)

            val edit = s.edit()
            for (key in all.keys) {
                if (key.startsWith(PREFIX_BONUS) || key.startsWith(PREFIX_WARNED) || key.startsWith(PREFIX_REACHED)) edit.remove(key)
            }
            edit.putInt(KEY_UNLOCKS, 0).putString(KEY_DAY, day)
                .putInt(KEY_BLOCKS_AT_START, FocusState.blockCount(context)).commit()

            if (previous != null) {
                try {
                    saveFinishedDays(context, s, previous, day, reached, bonus, unlocks, FocusState.blockCount(context) - blocksAtStart)
                } catch (e: Exception) {
                    android.util.Log.w("LimitStore", "Could not save day history", e)
                }
            }
        } else if (!s.contains(KEY_BLOCKS_AT_START)) {
            // Day started on a build without this counter: count blocks from now on.
            s.edit().putInt(KEY_BLOCKS_AT_START, FocusState.blockCount(context)).apply()
        }
        return s
    }

    fun unlocksToday(context: Context) = daily(context).getInt(KEY_UNLOCKS, 0)
    fun bonusMinutes(context: Context, id: String) = daily(context).getInt(PREFIX_BONUS + id, 0)

    /** The next unlock for [limit]: worth more on weekends and public holidays. */
    fun unlockOffer(context: Context, limit: AppLimits.Limit): AppLimits.UnlockOffer? =
        AppLimits.unlockOffer(unlocksToday(context), isStrict(context), HolidayStore.restDay(context) != null, limit.minutes)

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

    // ------------------------------------------------------------------ history (weekly report, streak)

    fun history(context: Context): List<LimitHistory.Day> {
        daily(context) // makes sure yesterday has been saved
        return LimitHistory.fromJson(FocusState.state(context).getString(KEY_HISTORY, null))
    }

    /**
     * Saves [previous] (and any days after it the phone skipped, up to a week) from the usage
     * events, which Android keeps for several days.
     */
    private fun saveFinishedDays(
        context: Context, s: SharedPreferences, previous: String, today: String,
        reached: Set<String>, bonus: Map<String, Int>, unlocks: Int, blocks: Int,
    ) {
        var history = LimitHistory.fromJson(s.getString(KEY_HISTORY, null))
        var dayMillis = FocusSchedule.parseDay(previous, tz()) ?: return
        var first = true
        var guard = 0
        while (guard++ < 8) {
            val d = AppLimits.today(dayMillis, tz())
            if (d >= today) break
            val record = if (first) dayRecord(context, d, dayMillis, reached, bonus, unlocks, blocks.coerceAtLeast(0))
            else dayRecord(context, d, dayMillis, emptySet(), emptyMap(), 0, 0)
            history = LimitHistory.record(history, record)
            first = false
            dayMillis = FocusSchedule.atMinuteOfDay(dayMillis, 0, tz(), addDays = 1)
        }
        s.edit().putString(KEY_HISTORY, LimitHistory.toJson(history)).apply()
    }

    private fun dayRecord(
        context: Context, day: String, dayMillis: Long,
        reached: Set<String>, bonus: Map<String, Int>, unlocks: Int, blocks: Int,
    ): LimitHistory.Day {
        val start = AppLimits.dayStart(dayMillis, tz())
        val end = AppLimits.nextReset(dayMillis, tz())
        val limits = saved(context).filter { it.isActiveOn(day) && it.createdAt < end }.map { it.on(day) }
        val usage = usage(context, start, end)
        return dayRecordFrom(context, day, limits, usage, reached, bonus, unlocks, blocks)
    }

    private fun dayRecordFrom(
        context: Context, day: String, limits: List<AppLimits.Limit>, usage: AppLimits.Usage,
        reached: Set<String>, bonus: Map<String, Int>, unlocks: Int, blocks: Int,
    ): LimitHistory.Day {
        val ranOut = limits.any { it.id in reached } ||
            limits.any { usage.usedMs(it) >= it.allowedMs + (bonus[it.id] ?: 0) * 60_000L }
        val baselines = baselines(context)
        val packages = limits.flatMap { it.packages }.toSet()
        return LimitHistory.Day(
            day = day,
            usedMin = (usage.unionUsedMs(limits) / 60_000).toInt(),
            budgetMin = limits.sumOf { it.minutes },
            baselineMin = packages.sumOf { baselines[it] ?: 0 },
            ranOut = ranOut,
            blocks = blocks,
            unlocks = unlocks,
            hadLimits = limits.isNotEmpty(),
        )
    }

    /** Today so far, in the same shape as a saved day. */
    fun todayRecord(context: Context, usage: AppLimits.Usage): LimitHistory.Day {
        val s = daily(context)
        val limits = limits(context)
        val reached = limits.filter { s.getBoolean(PREFIX_REACHED + it.id, false) }.map { it.id }.toSet()
        val bonus = limits.associate { it.id to s.getInt(PREFIX_BONUS + it.id, 0) }
        val blocks = FocusState.blockCount(context) - s.getInt(KEY_BLOCKS_AT_START, FocusState.blockCount(context))
        val record = dayRecordFrom(context, today(), limits, usage, reached, bonus, s.getInt(KEY_UNLOCKS, 0), blocks.coerceAtLeast(0))
        // Today isn't over: "time saved" compares with the usual use from the first limit's start until now.
        val from = limits.minOfOrNull { AppLimits.countFrom(it, usage.dayStart) } ?: usage.dayStart
        return record.copy(baselineMin = LimitHistory.proratedBaseline(record.baselineMin, from, System.currentTimeMillis()))
    }

    /** Days in a row under all limits (see [LimitHistory.underLimitStreak]). */
    fun underLimitStreak(context: Context, usage: AppLimits.Usage): Int {
        val now = System.currentTimeMillis()
        val previousDays = (1..LimitHistory.KEEP_DAYS).map { FocusSchedule.dayString(now, tz(), -it) }
        return LimitHistory.underLimitStreak(history(context), previousDays, todayRecord(context, usage).ranOut)
    }

    /** The last 7 days, today included. */
    fun week(context: Context, usage: AppLimits.Usage): LimitHistory.Week {
        val now = System.currentTimeMillis()
        val days = (6 downTo 0).map { FocusSchedule.dayString(now, tz(), -it) }
        return LimitHistory.week(history(context), days, todayRecord(context, usage))
    }

    // ------------------------------------------------------------------ baselines ("time saved")

    private fun baselines(context: Context): Map<String, Int> =
        LimitHistory.baselinesFromJson(FocusState.state(context).getString(KEY_BASELINES, null))

    /** Learns how much each newly limited app was used per day over the last week. */
    private fun learnBaselinesInBackground(context: Context, packages: Set<String>) {
        val app = context.applicationContext
        Thread({
            try {
                val known = baselines(app)
                val missing = packages - known.keys
                if (missing.isEmpty()) return@Thread
                val now = System.currentTimeMillis()
                val from = now - 7 * LimitHistory.DAY_MS
                val usage = usage(app, from, now, lookback = 0L)
                val span = now - (usage.firstEventAt ?: now)
                val byPackage = usage.byPackage(from)
                val learned = missing.associateWith { LimitHistory.dailyAverageMin(byPackage[it] ?: 0L, span) }
                FocusState.state(app).edit()
                    .putString(KEY_BASELINES, LimitHistory.baselinesToJson(baselines(app) + learned)).apply()
            } catch (e: Exception) {
                android.util.Log.w("LimitStore", "Could not learn baselines", e)
            }
        }, "LimitBaselines").start()
    }

    // ------------------------------------------------------------------ usage

    private val USEFUL_EVENTS = setOf(
        AppLimits.ACTIVITY_RESUMED, AppLimits.ACTIVITY_PAUSED, AppLimits.ACTIVITY_STOPPED,
        AppLimits.SCREEN_NON_INTERACTIVE, AppLimits.KEYGUARD_SHOWN, AppLimits.DEVICE_SHUTDOWN,
    )

    /** Today's foreground usage. Empty without Usage access. */
    fun usageToday(context: Context, now: Long = System.currentTimeMillis()): AppLimits.Usage =
        usage(context, AppLimits.dayStart(now, tz()), now)

    /** Foreground usage for [start, end), reading events from [lookback] earlier. */
    @Suppress("DEPRECATION")
    private fun usage(context: Context, start: Long, end: Long, lookback: Long = AppLimits.LOOKBACK_MS): AppLimits.Usage {
        return try {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val events = usm.queryEvents(start - lookback, end)
            val list = ArrayList<AppLimits.Event>()
            val e = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                if (e.eventType in USEFUL_EVENTS) list += AppLimits.Event(e.packageName, e.className, e.timeStamp, e.eventType)
            }
            AppLimits.Usage(list, start, end)
        } catch (e: Exception) {
            AppLimits.Usage(emptyList(), start, end)
        }
    }

    fun remainingMs(context: Context, limit: AppLimits.Limit, usage: AppLimits.Usage): Long =
        AppLimits.remainingMs(limit, usage.usedMs(limit), bonusMinutes(context, limit.id))

    fun nextResetMillis(now: Long = System.currentTimeMillis()) = AppLimits.nextReset(now, tz())

    /** "28 of 40 min" (bonus included in the total once an unlock was used). */
    fun meterText(context: Context, limit: AppLimits.Limit, usage: AppLimits.Usage): String {
        val usedMin = (usage.usedMs(limit) / 60_000).toInt()
        val total = limit.minutes + bonusMinutes(context, limit.id)
        return context.getString(R.string.limit_meter, minOf(usedMin, total), formatMinutes(context, total))
    }

    /** "40 min", "1 h", "1 h 30 min". */
    fun formatMinutes(context: Context, minutes: Int): String {
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h == 0 -> context.getString(R.string.duration_min, m)
            m == 0 -> context.getString(R.string.duration_h, h)
            else -> context.getString(R.string.duration_h_min, h, m)
        }
    }
}
