package com.focuslockapp.myapplication

import android.app.Activity
import android.util.Log
import com.google.android.play.core.review.ReviewManagerFactory
import com.google.firebase.analytics.FirebaseAnalytics

/**
 * Google Play's in-app review card, asked only after a good moment and rarely:
 *  - a 3+ day focus streak, a 3+ day under-limit streak, or 20+ distractions blocked;
 *  - the app installed for 3+ days;
 *  - at most once every 60 days and 3 times in total.
 * Play adds its own quota on top and may show nothing; the app can't tell, and doesn't need to.
 */
object ReviewPrompt {

    private const val KEY_LAST = "REVIEW_LAST_ASKED"
    private const val KEY_COUNT = "REVIEW_ASK_COUNT"
    private const val KEY_GOOD_LIMIT_DAYS = "REVIEW_UNDER_LIMIT_STREAK"
    private const val DAY_MS = 24 * 60 * 60 * 1000L

    /** Pure rule, for tests. */
    fun shouldAsk(
        focusStreak: Int, underLimitStreak: Int, blocks: Int,
        installedMs: Long, sinceLastAskMs: Long?, timesAsked: Int,
    ): Boolean {
        val goodMoment = focusStreak >= 3 || underLimitStreak >= 3 || blocks >= 20
        val settledIn = installedMs >= 3 * DAY_MS
        val notRecently = sinceLastAskMs == null || sinceLastAskMs >= 60 * DAY_MS
        return goodMoment && settledIn && notRecently && timesAsked < 3
    }

    /** The home screen saves the latest under-limit streak here (it's computed off the main thread). */
    fun rememberUnderLimitStreak(activity: Activity, days: Int) {
        FocusState.prefs(activity).edit().putInt(KEY_GOOD_LIMIT_DAYS, days).apply()
    }

    fun maybeAsk(activity: Activity) {
        val prefs = FocusState.prefs(activity)
        val now = System.currentTimeMillis()
        val installed = try {
            activity.packageManager.getPackageInfo(activity.packageName, 0).firstInstallTime
        } catch (e: Exception) {
            now
        }
        val last = prefs.getLong(KEY_LAST, 0L).takeIf { it > 0 }
        if (!shouldAsk(
                FocusState.streakDays(activity), prefs.getInt(KEY_GOOD_LIMIT_DAYS, 0), FocusState.blockCount(activity),
                now - installed, last?.let { now - it }, prefs.getInt(KEY_COUNT, 0),
            )
        ) return

        prefs.edit().putLong(KEY_LAST, now).putInt(KEY_COUNT, prefs.getInt(KEY_COUNT, 0) + 1).apply()
        val manager = ReviewManagerFactory.create(activity)
        manager.requestReviewFlow().addOnCompleteListener { request ->
            if (!request.isSuccessful || activity.isFinishing || activity.isDestroyed) {
                Log.w("ReviewPrompt", "Review flow unavailable", request.exception)
                return@addOnCompleteListener
            }
            manager.launchReviewFlow(activity, request.result)
            FirebaseAnalytics.getInstance(activity).logEvent("review_prompt_shown", null)
        }
    }
}
