package com.focuslockapp.myapplication

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.analytics.logEvent

/**
 * The block screen. Two kinds:
 *  - Lock (schedule or coach): counts down to the end of the lock, goes home by itself.
 *  - Daily limit used up ([EXTRA_LIMIT_ID]): counts down to midnight and, unless Strict mode is
 *    on, offers "I need more time": a short friction step, then rewarded ad(s) for a few minutes
 *    (at most 2 unlocks a day, see [AppLimits.unlockOffer]).
 */
class BlockedActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())

    /** Bumped whenever an ad flow starts or ends, so late ad callbacks are ignored. */
    private var adFlowId = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 1. Remove animation so the red screen appears INSTANTLY
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }

        setContentView(R.layout.activity_blocked)
        // Always dark red, so always light status/nav bar icons (even in light mode).
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        findViewById<TextView>(R.id.tvBlockedQuote).text = "“${BLOCK_QUOTES.random()}”"
        findViewById<View>(R.id.btnBlockedHome).setOnClickListener { goHome() }

        // --- DISABLE BACK BUTTON (MODERN WAY) ---
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Back would return to the blocked app — only "Back to home" leaves this screen.
            }
        })

        render()
    }

    /** singleInstance: a second block (e.g. a different limit) reuses this screen. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        render()
    }

    private fun render() {
        handler.removeCallbacksAndMessages(null)
        adFlowId++
        val limitId = intent.getStringExtra(EXTRA_LIMIT_ID)
        val limit = limitId?.let { LimitStore.limit(this, it) }
        if (limit != null) renderLimit(limit) else renderLock()
    }

    private fun renderLock() {
        findViewById<TextView>(R.id.tvBlockedRemaining).text = formatDuration(remainingLockMinutes())
        // Which lock is this? A coach lock carries its own name ("Study", "Sleep"...).
        val modeName = if (FocusState.isAiLockActive(this)) FocusState.aiLockReason(this) else "Focus"
        findViewById<TextView>(R.id.tvBlockedMode).text = "${modeName.uppercase()} MODE"
        findViewById<TextView>(R.id.tvBlockedTitle).text = "This app is locked right now"
        findViewById<TextView>(R.id.tvBlockedUntil).text = "until it unlocks"
        findViewById<View>(R.id.btnBlockedMoreTime).visibility = View.GONE
        findViewById<View>(R.id.tvBlockedNote).visibility = View.GONE
        // Leave enough time to read the quote, then go home automatically.
        handler.postDelayed({ goHome() }, 4000)
    }

    private fun renderLimit(limit: AppLimits.Limit) {
        val now = System.currentTimeMillis()
        val total = limit.minutes + LimitStore.bonusMinutes(this, limit.id)
        findViewById<TextView>(R.id.tvBlockedMode).text = "DAILY LIMIT"
        findViewById<TextView>(R.id.tvBlockedTitle).text =
            "You've used your ${LimitStore.formatMinutes(total)} of ${limit.name} today"
        val untilReset = ((LimitStore.nextResetMillis(now) - now + 59_999) / 60_000).toInt()
        findViewById<TextView>(R.id.tvBlockedRemaining).text = formatDuration(untilReset)
        findViewById<TextView>(R.id.tvBlockedUntil).text = "until midnight, when it resets"

        val more = findViewById<Button>(R.id.btnBlockedMoreTime)
        val note = findViewById<TextView>(R.id.tvBlockedNote)
        note.visibility = View.VISIBLE
        val offer = LimitStore.unlockOffer(this)
        when {
            LimitStore.isStrict(this) -> {
                more.visibility = View.GONE
                note.text = "Strict mode is on: no unlocks. See you at midnight."
            }
            offer == null -> {
                more.visibility = View.GONE
                note.text = "You've used today's ${AppLimits.MAX_UNLOCKS_PER_DAY} unlocks. See you at midnight."
            }
            else -> {
                more.visibility = View.VISIBLE
                more.isEnabled = true
                more.text = "I need more time"
                note.text = offerText(offer)
                more.setOnClickListener { confirmMoreTime(limit, offer) }
            }
        }
        // With an offer on screen the user is deciding: don't snatch the screen away.
        if (offer == null || LimitStore.isStrict(this)) handler.postDelayed({ goHome() }, 6000)
    }

    private fun offerText(offer: AppLimits.UnlockOffer): String {
        val ads = if (offer.adsRequired == 1) "1 short ad" else "${offer.adsRequired} short ads"
        return "$ads = ${offer.bonusMinutes} more minutes"
    }

    /** Friction first: a moment to reconsider before the escape hatch. */
    private fun confirmMoreTime(limit: AppLimits.Limit, offer: AppLimits.UnlockOffer) {
        val left = AppLimits.MAX_UNLOCKS_PER_DAY - LimitStore.unlocksToday(this)
        AlertDialog.Builder(this)
            .setTitle("Is it worth it?")
            .setMessage(
                "You set ${limit.name} to ${LimitStore.formatMinutes(limit.minutes)} a day to take your time back.\n\n" +
                    "Watch ${offerText(offer)} of ${limit.name}. " +
                    (if (left <= 1) "This is your last unlock today." else "You have $left unlocks a day.")
            )
            .setPositiveButton(if (offer.adsRequired == 1) "Watch ad" else "Watch ${offer.adsRequired} ads") { _, _ ->
                startAdFlow(limit, offer)
            }
            .setNegativeButton("Stay focused") { _, _ -> goHome() }
            .show()
    }

    private fun startAdFlow(limit: AppLimits.Limit, offer: AppLimits.UnlockOffer) {
        val flow = ++adFlowId
        findViewById<Button>(R.id.btnBlockedMoreTime).apply { isEnabled = false; text = "Loading ad…" }
        showAds(flow, offer.adsRequired) { grant(limit, offer) }
    }

    /** Shows [left] rewarded ads one after another, then [onDone]. No ad available: [onDone]. */
    private fun showAds(flow: Int, left: Int, onDone: () -> Unit) {
        if (flow != adFlowId || isFinishing) return
        if (left <= 0) return onDone()
        // No consent, or no ad unit configured: never trap the user (the daily cap still applies).
        if (AdUnits.REWARDED_LIMIT_UNLOCK.isEmpty() || !AdsConsent.canRequestAds(this)) return onDone()
        AdsConsent.initializeMobileAds(this)

        val timeout = Runnable {
            if (flow == adFlowId) {
                adFlowId++
                Toast.makeText(this, "Ad took too long to load — here's your time anyway.", Toast.LENGTH_SHORT).show()
                onDone()
            }
        }
        handler.postDelayed(timeout, AD_WAIT_TIMEOUT_MS)

        RewardedAd.load(this, AdUnits.REWARDED_LIMIT_UNLOCK, AdRequest.Builder().build(), object : RewardedAdLoadCallback() {
            override fun onAdFailedToLoad(error: LoadAdError) {
                handler.removeCallbacks(timeout)
                if (flow == adFlowId) onDone()
            }

            override fun onAdLoaded(ad: RewardedAd) {
                handler.removeCallbacks(timeout)
                if (flow != adFlowId || isFinishing) return
                var earned = false
                ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                    override fun onAdDismissedFullScreenContent() {
                        if (earned) {
                            showAds(flow, left - 1, onDone)
                        } else if (flow == adFlowId) {
                            Toast.makeText(this@BlockedActivity, "Watch the whole ad to get more time.", Toast.LENGTH_SHORT).show()
                            render() // offer again
                        }
                    }

                    override fun onAdFailedToShowFullScreenContent(error: AdError) {
                        if (flow == adFlowId) onDone()
                    }
                }
                ad.show(this@BlockedActivity) { earned = true }
            }
        })
    }

    private fun grant(limit: AppLimits.Limit, offer: AppLimits.UnlockOffer) {
        if (isFinishing) return
        adFlowId++
        LimitStore.grantUnlock(this, limit.id, offer.bonusMinutes)
        // No app or group names in analytics (privacy policy).
        FirebaseAnalytics.getInstance(this).logEvent("limit_unlock") { param("ads", offer.adsRequired.toLong()) }
        Toast.makeText(this, "+${offer.bonusMinutes} minutes of ${limit.name}. Make them count.", Toast.LENGTH_LONG).show()
        val pkg = intent.getStringExtra(EXTRA_PACKAGE)
        val launch = pkg?.let { packageManager.getLaunchIntentForPackage(it) }
        if (launch == null) {
            goHome()
            return
        }
        startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finishAndRemoveTask()
    }

    override fun onDestroy() {
        super.onDestroy()
        adFlowId++
        handler.removeCallbacksAndMessages(null)
    }

    companion object {
        const val EXTRA_LIMIT_ID = "limit_id"
        const val EXTRA_PACKAGE = "package"
        private const val AD_WAIT_TIMEOUT_MS = 8000L

        private val BLOCK_QUOTES = listOf(
            "Great work requires deep focus. Cheap dopamine does not.",
            "Your future self is watching what you do right now.",
            "You don't need more time. You need fewer distractions.",
            "Discipline is choosing what you want most over what you want now.",
            "One more scroll won't fix anything. Get back to it.",
            "Small, focused hours compound.",
            "The algorithm can wait. Your goals can't.",
            "Comfort is the enemy of progress.",
        )
    }

    private fun formatDuration(minutes: Int): String = when {
        minutes >= 24 * 60 -> "∞" // "always on until stopped" schedule
        else -> buildString {
            val hours = minutes / 60
            val mins = minutes % 60
            if (hours > 0) append("${hours}h ")
            if (mins > 0 || hours == 0) append("${mins}m")
        }.trim()
    }

    /**
     * Time left on whichever lock ends LAST. A coach lock uses its exact end time; manual focus
     * mode counts down to its daily end time. (Previously this always used the manual end
     * time, so a coach lock ending at 18:00 could show "11h remaining".)
     */
    private fun remainingLockMinutes(): Int {
        val now = System.currentTimeMillis()
        var minutes = 0

        if (FocusState.isAiLockActive(this, now)) {
            minutes = ((FocusState.aiLockEndMillis(this) - now + 59_999) / 60_000).toInt()
        }

        if (FocusState.isManualBlockingNow(this, now)) {
            // null = "always on until stopped"
            val end = FocusState.manualEndMillis(this, now) ?: return 24 * 60
            minutes = maxOf(minutes, ((end - now + 59_999) / 60_000).toInt())
        }
        return minutes
    }

    private fun goHome() {
        if (isFinishing) return
        val startMain = Intent(Intent.ACTION_MAIN)
        startMain.addCategory(Intent.CATEGORY_HOME)
        startMain.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        startActivity(startMain)

        // Kill this activity so it doesn't stay in the back stack
        finishAndRemoveTask()
    }
}
