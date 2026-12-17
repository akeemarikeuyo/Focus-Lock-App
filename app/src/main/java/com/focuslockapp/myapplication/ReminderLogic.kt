package com.focuslockapp.myapplication

import java.util.TimeZone
import kotlin.random.Random

/** Pure rules for the daily reminder (no Android classes, unit tested). */
object ReminderLogic {

    const val DEFAULT_HOUR = 9
    const val DEFAULT_MINUTE = 0

    /**
     * A worker that runs very late skips the day instead of nagging at night. 6 h, because deep
     * Doze / App Standby can delay WorkManager by 3–5 hours and that should still send the reminder.
     */
    const val LATE_GRACE_MINUTES = 6 * 60

    /** WorkManager never runs early, but allow a little clock skew. */
    const val EARLY_GRACE_MINUTES = 15

    enum class Decision { NAG, CELEBRATE, SKIP_ALREADY_SENT, SKIP_FOCUSED, SKIP_OUTSIDE_WINDOW }

    /** Next reminder time strictly after [now]. */
    fun nextReminderMillis(reminderMinute: Int, now: Long, tz: TimeZone): Long =
        FocusSchedule.nextDailyStart(reminderMinute, now, tz)

    /** Is [now] close enough to the reminder time to send it? Handles times near midnight. */
    fun isWithinSendWindow(reminderMinute: Int, now: Long, tz: TimeZone): Boolean {
        val minutesPerDay = 24 * 60
        val minute = FocusSchedule.minuteOfDay(now, tz)
        val after = ((minute - reminderMinute) % minutesPerDay + minutesPerDay) % minutesPerDay
        return after <= LATE_GRACE_MINUTES || after >= minutesPerDay - EARLY_GRACE_MINUTES
    }

    fun decide(
        lastReminderDay: String?,
        today: String,
        focusedToday: Boolean,
        streakDays: Int,
        withinSendWindow: Boolean,
    ): Decision = when {
        lastReminderDay == today -> Decision.SKIP_ALREADY_SENT
        !withinSendWindow -> Decision.SKIP_OUTSIDE_WINDOW
        focusedToday && streakDays >= 2 -> Decision.CELEBRATE
        focusedToday -> Decision.SKIP_FOCUSED
        else -> Decision.NAG
    }

    /**
     * One notification ID per day ("2026-12-16" -> 20261216), so an unread reminder from
     * yesterday isn't silently replaced by today's.
     */
    fun notificationIdForDay(day: String): Int = day.filter { it.isDigit() }.toIntOrNull() ?: 200

    /** How many recent quotes to avoid repeating. */
    fun recentWindow(poolSize: Int) = (poolSize / 2).coerceIn(0, 7)

    /** Random quote index that isn't one of the [recent] ones (if the pool allows). */
    fun pickQuoteIndex(poolSize: Int, recent: List<Int>, random: Random = Random.Default): Int {
        require(poolSize > 0)
        val avoid = recent.takeLast(recentWindow(poolSize)).toSet()
        val choices = (0 until poolSize).filter { it !in avoid }.ifEmpty { (0 until poolSize).toList() }
        return choices[random.nextInt(choices.size)]
    }

    fun updatedRecent(recent: List<Int>, picked: Int, poolSize: Int): List<Int> =
        (recent + picked).takeLast(recentWindow(poolSize).coerceAtLeast(1))

    fun encodeRecent(recent: List<Int>) = recent.joinToString(",")

    fun decodeRecent(raw: String?): List<Int> =
        raw.orEmpty().split(",").mapNotNull { it.trim().toIntOrNull() }

    fun quotes(appName: String): List<String> = listOf(
        // Focus
        "Social media won't pay your rent. Open $appName.",
        "You have goals. Your phone is killing them. Let's focus.",
        "Are you productive today, or just busy? Check in.",
        "Don't let the algorithm control your day. Lock in with $appName.",
        "Your future self is watching what you do right now.",
        "One more scroll won't fix anything. Open $appName and start.",
        // Deep work
        "Great work requires deep focus. Cheap dopamine does not.",
        "Deadlines do not move just because you got distracted. Get back to work.",
        "Are you building your future, or just watching someone else's?",
        "The algorithm is getting richer while you get distracted. Take your time back.",
        "You are one focused session away from a breakthrough. Drop the phone.",
        "Every notification you ignore is a decision to keep building.",
        "Small, focused hours compound. Start one now.",
        // Tough love
        "Motivation is a lie. Discipline is the only way. Activate your lock.",
        "The pain of discipline weighs ounces. The pain of regret weighs tons. Pick one.",
        "No one is coming to save your deadlines. It is entirely on you.",
        "Are you going to let a piece of glass and plastic ruin your goals today?",
        "Comfort is the enemy of progress. Lock in for 30 minutes.",
        "You don't need more time. You need fewer distractions. Start now.",
        // Check-ins
        "Quick check-in: what are you avoiding right now?",
        "How many hours did you actually focus today? Be honest.",
        "This is your reminder — not your permission to keep scrolling.",
    )

    fun celebration(streakDays: Int): String =
        "🔥 $streakDays-day focus streak! You already focused today. Keep it going."
}
