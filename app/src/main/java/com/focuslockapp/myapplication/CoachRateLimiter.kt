package com.focuslockapp.myapplication

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Client-side limits on coach AI requests.
 *
 * This keeps normal users from burning through the Gemini quota, but it lives on the
 * device, so clearing app data resets it. The real enforcement belongs on the backend.
 */
object CoachRateLimiter {

    const val MAX_REQUESTS_PER_DAY = 20
    const val MIN_SECONDS_BETWEEN_REQUESTS = 10
    const val MAX_MESSAGE_LENGTH = 300

    private const val PREFS = "CoachLimits"
    private const val KEY_DAY = "DAY"
    private const val KEY_COUNT = "COUNT"
    private const val KEY_LAST_REQUEST = "LAST_REQUEST_MS"

    sealed class Result {
        object Allowed : Result()
        data class Denied(val reason: String) : Result()
    }

    /** The rules, with no storage: unit tested. */
    fun evaluate(messageLength: Int, now: Long, lastRequestMs: Long, countToday: Int): Result {
        if (messageLength > MAX_MESSAGE_LENGTH) {
            return Result.Denied(
                "That's a long one! Keep it under $MAX_MESSAGE_LENGTH characters so I can stay sharp."
            )
        }
        val elapsedMs = now - lastRequestMs
        // A clock moved backwards (elapsedMs < 0) must not lock the user out.
        if (elapsedMs in 0 until MIN_SECONDS_BETWEEN_REQUESTS * 1000L) {
            val wait = MIN_SECONDS_BETWEEN_REQUESTS - elapsedMs / 1000
            return Result.Denied("Slow down a little 🙂 Try again in $wait seconds.")
        }
        if (countToday >= MAX_REQUESTS_PER_DAY) {
            return Result.Denied(
                "You've used all $MAX_REQUESTS_PER_DAY coach messages for today. " +
                    "Time to put the phone down and focus. See you tomorrow! 💪"
            )
        }
        return Result.Allowed
    }

    /** Requests counted today; the counter resets when the stored day isn't today. */
    fun countForDay(storedDay: String?, storedCount: Int, today: String): Int =
        if (storedDay == today) storedCount else 0

    fun remaining(countToday: Int): Int = (MAX_REQUESTS_PER_DAY - countToday).coerceAtLeast(0)

    fun check(context: Context, message: String): Result {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return evaluate(message.length, System.currentTimeMillis(), prefs.getLong(KEY_LAST_REQUEST, 0L), todaysCount(context))
    }

    /** Call right before a request is sent to the API. */
    fun recordRequest(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_DAY, today())
            .putInt(KEY_COUNT, todaysCount(context) + 1)
            .putLong(KEY_LAST_REQUEST, System.currentTimeMillis())
            .apply()
    }

    fun remainingToday(context: Context): Int = remaining(todaysCount(context))

    private fun todaysCount(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return countForDay(prefs.getString(KEY_DAY, null), prefs.getInt(KEY_COUNT, 0), today())
    }

    private fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
}
