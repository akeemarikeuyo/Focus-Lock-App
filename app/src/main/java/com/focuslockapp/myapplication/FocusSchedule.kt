package com.focuslockapp.myapplication

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Pure time logic for locks, streaks and reminders: no Android classes, and "now" and the time
 * zone are always passed in, so every rule here is covered by plain JUnit tests.
 *
 * Times of day are minutes since midnight (0..1439). A window with start == end means
 * "always on until stopped".
 */
object FocusSchedule {

    /**
     * Alarms can be delivered slightly early. A window that starts within this margin is treated
     * as already started, so an early wake never decides "not inside the window" and goes back
     * to sleep for a whole day.
     */
    const val START_TOLERANCE_MS = 5_000L

    /** Wake alarms are set this long after the start time, for the same reason. */
    const val WAKE_DELAY_MS = 1_000L

    private const val MINUTES_PER_DAY = 24 * 60

    /** A concrete one-off session: [startMillis, endMillis). */
    data class Window(val startMillis: Long, val endMillis: Long)

    fun minuteOfDay(millis: Long, tz: TimeZone): Int {
        val cal = Calendar.getInstance(tz).apply { timeInMillis = millis }
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }

    fun isAlwaysOn(startMin: Int, endMin: Int) = startMin == endMin

    fun isOvernight(startMin: Int, endMin: Int) = startMin > endMin

    /** Is [minute] inside the daily window? Handles windows that cross midnight. */
    fun windowContainsMinute(startMin: Int, endMin: Int, minute: Int): Boolean = when {
        isAlwaysOn(startMin, endMin) -> true
        startMin < endMin -> minute in startMin until endMin
        else -> minute >= startMin || minute < endMin
    }

    /** Repeat Daily: is the daily window active at [now] (or starting within the tolerance)? */
    fun isInDailyWindow(startMin: Int, endMin: Int, now: Long, tz: TimeZone): Boolean =
        windowContainsMinute(startMin, endMin, minuteOfDay(now, tz)) ||
            windowContainsMinute(startMin, endMin, minuteOfDay(now + START_TOLERANCE_MS, tz))

    /** [startMin] on the calendar day of [dayMillis], in [tz]. */
    fun atMinuteOfDay(dayMillis: Long, minute: Int, tz: TimeZone, addDays: Int = 0): Long =
        Calendar.getInstance(tz).apply {
            timeInMillis = dayMillis
            if (addDays != 0) add(Calendar.DAY_OF_YEAR, addDays)
            set(Calendar.HOUR_OF_DAY, minute / 60)
            set(Calendar.MINUTE, minute % 60)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    /** Next time the daily window starts, strictly after [now]. */
    fun nextDailyStart(startMin: Int, now: Long, tz: TimeZone): Long {
        val today = atMinuteOfDay(now, startMin, tz)
        return if (today > now) today else atMinuteOfDay(now, startMin, tz, addDays = 1)
    }

    /** The window that starts on the day of [dayMillis]; its end is on the next day if overnight. */
    fun windowStartingOn(dayMillis: Long, startMin: Int, endMin: Int, tz: TimeZone): Window {
        val start = atMinuteOfDay(dayMillis, startMin, tz)
        val end = atMinuteOfDay(dayMillis, endMin, tz, addDays = if (endMin <= startMin) 1 else 0)
        return Window(start, end)
    }

    /**
     * The concrete window a one-off (non-repeating) session covers, for a session activated at
     * [now]: the window we are in right now (including one that started yesterday evening), or
     * else the next one, which may begin tomorrow.
     *
     * The old code stored only the activation date. A session set at 6 pm for 9 am–5 pm had its
     * "next start" on a different day, so it was switched off the moment it was created.
     */
    fun oneOffWindow(startMin: Int, endMin: Int, now: Long, tz: TimeZone): Window {
        val yesterday = windowStartingOn(atMinuteOfDay(now, 0, tz, addDays = -1), startMin, endMin, tz)
        if (now >= yesterday.startMillis && now < yesterday.endMillis) return yesterday
        val today = windowStartingOn(now, startMin, endMin, tz)
        if (now < today.endMillis) return today
        return windowStartingOn(atMinuteOfDay(now, 0, tz, addDays = 1), startMin, endMin, tz)
    }

    /**
     * One-off sessions saved by version 1.6.x carry only their activation day ("yyyy-MM-dd").
     * Rebuild their window: the overnight window from the day before if it is still running,
     * otherwise the window that starts on the activation day.
     */
    fun legacyOneOffWindow(startMin: Int, endMin: Int, activationDay: String, now: Long, tz: TimeZone): Window? {
        val dayMillis = parseDay(activationDay, tz) ?: return null
        val previous = windowStartingOn(atMinuteOfDay(dayMillis, 0, tz, addDays = -1), startMin, endMin, tz)
        if (isOvernight(startMin, endMin) && now < previous.endMillis) return previous
        return windowStartingOn(dayMillis, startMin, endMin, tz)
    }

    /** One-off session: blocking inside [window], allowing for an early wake alarm. */
    fun isInOneOffWindow(window: Window, now: Long): Boolean =
        now >= window.startMillis - START_TOLERANCE_MS && now < window.endMillis

    fun isOneOffFinished(window: Window, now: Long): Boolean = now >= window.endMillis

    /**
     * When to wake the blocker next: the earliest future start among the active locks, plus
     * [WAKE_DELAY_MS]. Null if nothing is waiting to start.
     */
    fun nextWakeMillis(candidateStarts: List<Long>, now: Long): Long? =
        candidateStarts.filter { it > now }.minOrNull()?.plus(WAKE_DELAY_MS)

    // ------------------------------------------------------------------ days and streaks

    fun dayString(millis: Long, tz: TimeZone, offsetDays: Int = 0): String {
        val cal = Calendar.getInstance(tz).apply {
            timeInMillis = millis
            if (offsetDays != 0) add(Calendar.DAY_OF_YEAR, offsetDays)
        }
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = tz }.format(cal.time)
    }

    fun parseDay(day: String, tz: TimeZone): Long? = try {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = tz; isLenient = false }.parse(day)?.time
    } catch (e: Exception) {
        null
    }

    /** New streak after a focus day on [today]. Unchanged if today was already counted. */
    fun nextStreak(lastFocusDay: String?, currentStreak: Int, today: String, yesterday: String): Int = when (lastFocusDay) {
        today -> currentStreak
        yesterday -> currentStreak + 1
        else -> 1
    }

    /** Streak to display: it lapses once a full day passes with no focus. */
    fun displayedStreak(lastFocusDay: String?, storedStreak: Int, today: String, yesterday: String): Int =
        if (lastFocusDay == today || lastFocusDay == yesterday) storedStreak else 0
}
