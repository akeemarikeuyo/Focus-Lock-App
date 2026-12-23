package com.focuslockapp.myapplication

import android.app.Activity
import android.os.Handler
import android.os.Looper
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback

/**
 * Shows [count] rewarded ads one after another, always after the user chose to watch (the
 * opt-in dialog comes first, as AdMob requires). Used for "I need more time" on a used-up limit
 * and for stopping a lock early.
 *
 * Never traps the user: no consent, no ad unit, a failed load or a slow one (8 s) all count as
 * done ([Listener.onDone] with `watched = false`). Closing an ad before the reward is earned calls
 * [Listener.onSkipped] instead.
 */
class RewardedAds(private val activity: Activity, private val unitId: String) {

    interface Listener {
        fun onDone(watched: Boolean)
        fun onSkipped()
        fun onSlow() {}
    }

    private val handler = Handler(Looper.getMainLooper())
    private var flow = 0

    /** Ignore anything still pending (screen closing, a new flow starting). */
    fun cancel() {
        flow++
        handler.removeCallbacksAndMessages(null)
    }

    fun show(count: Int, listener: Listener) {
        cancel()
        next(flow, count, listener)
    }

    private fun next(id: Int, left: Int, listener: Listener) {
        if (id != flow || activity.isFinishing) return
        if (left <= 0) return listener.onDone(watched = true)
        if (unitId.isEmpty() || !AdsConsent.canRequestAds(activity)) return listener.onDone(watched = false)
        AdsConsent.initializeMobileAds(activity)

        val timeout = Runnable {
            if (id == flow) {
                flow++
                listener.onSlow()
                listener.onDone(watched = false)
            }
        }
        handler.postDelayed(timeout, TIMEOUT_MS)

        RewardedAd.load(activity, unitId, AdRequest.Builder().build(), object : RewardedAdLoadCallback() {
            override fun onAdFailedToLoad(error: LoadAdError) {
                handler.removeCallbacks(timeout)
                if (id == flow) listener.onDone(watched = false)
            }

            override fun onAdLoaded(ad: RewardedAd) {
                handler.removeCallbacks(timeout)
                if (id != flow || activity.isFinishing) return
                var earned = false
                ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                    override fun onAdDismissedFullScreenContent() {
                        if (id != flow) return
                        if (earned) next(id, left - 1, listener) else listener.onSkipped()
                    }

                    override fun onAdFailedToShowFullScreenContent(error: AdError) {
                        if (id == flow) listener.onDone(watched = false)
                    }
                }
                ad.show(activity) { earned = true }
            }
        })
    }

    private companion object {
        const val TIMEOUT_MS = 8000L
    }
}
