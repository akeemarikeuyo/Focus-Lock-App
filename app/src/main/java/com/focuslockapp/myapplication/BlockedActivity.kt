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
    private lateinit var ads: RewardedAds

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
        ads = RewardedAds(this, AdUnits.REWARDED_LIMIT_UNLOCK)

        val quotes = resources.getStringArray(R.array.block_quotes)
        findViewById<TextView>(R.id.tvBlockedQuote).text = "“${quotes.random()}”"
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
        ads.cancel()
        val limitId = intent.getStringExtra(EXTRA_LIMIT_ID)
        val limit = limitId?.let { LimitStore.limit(this, it) }
        if (limit != null) renderLimit(limit) else renderLock()
    }

    private fun renderLock() {
        findViewById<TextView>(R.id.tvBlockedRemaining).text = formatDuration(remainingLockMinutes())
        // Which lock is this? A coach lock carries its own name ("Study", "Sleep"...).
        val modeName = if (FocusState.isAiLockActive(this)) FocusState.aiLockReason(this) else getString(R.string.blocked_mode_default)
        findViewById<TextView>(R.id.tvBlockedMode).text = getString(R.string.blocked_mode_lock, modeName.uppercase())
        findViewById<TextView>(R.id.tvBlockedTitle).setText(R.string.blocked_title_lock)
        findViewById<TextView>(R.id.tvBlockedUntil).setText(R.string.blocked_until_lock)
        findViewById<View>(R.id.btnBlockedMoreTime).visibility = View.GONE
        findViewById<View>(R.id.tvBlockedNote).visibility = View.GONE
        // Leave enough time to read the quote, then go home automatically.
        handler.postDelayed({ goHome() }, 4000)
    }

    private fun renderLimit(limit: AppLimits.Limit) {
        val now = System.currentTimeMillis()
        val total = limit.minutes + LimitStore.bonusMinutes(this, limit.id)
        findViewById<TextView>(R.id.tvBlockedMode).setText(R.string.blocked_mode_limit)
        findViewById<TextView>(R.id.tvBlockedTitle).text =
            getString(R.string.blocked_title_limit, LimitStore.formatMinutes(this, total), limit.name)
        val untilReset = ((LimitStore.nextResetMillis(now) - now + 59_999) / 60_000).toInt()
        findViewById<TextView>(R.id.tvBlockedRemaining).text = formatDuration(untilReset)
        findViewById<TextView>(R.id.tvBlockedUntil).setText(R.string.blocked_until_limit)

        val more = findViewById<Button>(R.id.btnBlockedMoreTime)
        val note = findViewById<TextView>(R.id.tvBlockedNote)
        note.visibility = View.VISIBLE
        val strict = LimitStore.isStrict(this)
        val offer = LimitStore.unlockOffer(this, limit)
        when {
            strict -> {
                more.visibility = View.GONE
                note.setText(R.string.blocked_strict)
            }
            offer == null -> {
                more.visibility = View.GONE
                note.text = getString(R.string.blocked_no_unlocks, AppLimits.MAX_UNLOCKS_PER_DAY)
            }
            else -> {
                more.visibility = View.VISIBLE
                more.isEnabled = true
                more.setText(R.string.more_time)
                note.text = offerText(offer)
                more.setOnClickListener { confirmMoreTime(limit, offer) }
            }
        }
        // With an offer on screen the user is deciding: don't snatch the screen away.
        if (offer == null || strict) handler.postDelayed({ goHome() }, 6000)
    }

    private fun offerText(offer: AppLimits.UnlockOffer): String {
        val text = resources.getQuantityString(R.plurals.offer_ads, offer.adsRequired, offer.adsRequired, offer.bonusMinutes)
        val rest = HolidayStore.restDay(this) ?: return text
        return rest.holiday?.let { getString(R.string.rest_offer_holiday, it.name, text) } ?: getString(R.string.rest_offer_weekend, text)
    }

    /** Friction first: a moment to reconsider before the escape hatch. */
    private fun confirmMoreTime(limit: AppLimits.Limit, offer: AppLimits.UnlockOffer) {
        val left = AppLimits.MAX_UNLOCKS_PER_DAY - LimitStore.unlocksToday(this)
        val last = if (left <= 1) getString(R.string.last_unlock) else getString(R.string.unlocks_per_day, AppLimits.MAX_UNLOCKS_PER_DAY)
        AlertDialog.Builder(this)
            .setTitle(R.string.worth_it_title)
            .setMessage(getString(R.string.worth_it_message, limit.name, LimitStore.formatMinutes(this, limit.minutes), offerText(offer), last))
            .setPositiveButton(resources.getQuantityString(R.plurals.watch_ads, offer.adsRequired, offer.adsRequired)) { _, _ ->
                startAdFlow(limit, offer)
            }
            .setNegativeButton(R.string.stay_focused) { _, _ -> goHome() }
            .show()
    }

    private fun startAdFlow(limit: AppLimits.Limit, offer: AppLimits.UnlockOffer) {
        findViewById<Button>(R.id.btnBlockedMoreTime).apply { isEnabled = false; setText(R.string.loading_ad) }
        ads.show(offer.adsRequired, object : RewardedAds.Listener {
            // Watched, or no ad available: either way the time is given (the daily cap still applies).
            override fun onDone(watched: Boolean) = grant(limit, offer, watched)

            override fun onSkipped() {
                Toast.makeText(this@BlockedActivity, R.string.watch_whole_ad, Toast.LENGTH_SHORT).show()
                render() // offer again
            }

            override fun onSlow() {
                Toast.makeText(this@BlockedActivity, R.string.ad_slow_granted, Toast.LENGTH_SHORT).show()
            }
        })
    }

    private fun grant(limit: AppLimits.Limit, offer: AppLimits.UnlockOffer, watched: Boolean) {
        if (isFinishing) return
        LimitStore.grantUnlock(this, limit.id, offer.bonusMinutes)
        // No app or group names in analytics (privacy policy).
        FirebaseAnalytics.getInstance(this).logEvent("limit_unlock") {
            param("ads", offer.adsRequired.toLong())
            param("watched", if (watched) 1L else 0L)
        }
        Toast.makeText(this, getString(R.string.bonus_granted, offer.bonusMinutes, limit.name), Toast.LENGTH_LONG).show()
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
        ads.cancel()
        handler.removeCallbacksAndMessages(null)
    }

    companion object {
        const val EXTRA_LIMIT_ID = "limit_id"
        const val EXTRA_PACKAGE = "package"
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
