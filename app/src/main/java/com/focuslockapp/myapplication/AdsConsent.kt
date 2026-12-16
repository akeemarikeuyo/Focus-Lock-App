package com.focuslockapp.myapplication

import android.app.Activity
import android.content.Context
import android.util.Log
import com.google.android.gms.ads.MobileAds
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Google User Messaging Platform (UMP): asks EEA/UK users for ad consent before any ad request,
 * as AdMob requires. Outside those regions the form is never shown and ads load right away.
 */
object AdsConsent {

    private val mobileAdsStarted = AtomicBoolean(false)

    private fun info(context: Context): ConsentInformation = UserMessagingPlatform.getConsentInformation(context)

    /** True once consent (or "not required") is known; never request ads before this. */
    fun canRequestAds(context: Context) = info(context).canRequestAds()

    /**
     * Refreshes consent and shows the consent form if it's needed, then calls [onReady] if ads
     * may be requested. Safe to call on every screen: the form shows at most when required.
     */
    fun gather(activity: Activity, onReady: () -> Unit) {
        val consent = info(activity)
        consent.requestConsentInfoUpdate(
            activity, ConsentRequestParameters.Builder().build(),
            {
                UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { error ->
                    if (error != null) Log.w("AdsConsent", "Consent form: ${error.message}")
                    if (consent.canRequestAds()) {
                        initializeMobileAds(activity)
                        onReady()
                    }
                }
            },
            { error ->
                Log.w("AdsConsent", "Consent update failed: ${error.message}")
                // Use the consent stored from last time, if there is one.
                if (consent.canRequestAds()) {
                    initializeMobileAds(activity)
                    onReady()
                }
            },
        )
        // Consent from a previous session lets ads start loading without waiting for the network.
        if (consent.canRequestAds()) initializeMobileAds(activity)
    }

    /** "Ad privacy choices" must be offered in Settings when the user's region requires it. */
    fun isPrivacyOptionsRequired(context: Context) =
        info(context).privacyOptionsRequirementStatus == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED

    fun showPrivacyOptions(activity: Activity) {
        UserMessagingPlatform.showPrivacyOptionsForm(activity) { error ->
            if (error != null) Log.w("AdsConsent", "Privacy options: ${error.message}")
        }
    }

    /** Starts the Mobile Ads SDK once per process, off the main thread. */
    fun initializeMobileAds(context: Context) {
        if (!mobileAdsStarted.compareAndSet(false, true)) return
        val app = context.applicationContext
        Thread({ MobileAds.initialize(app) {} }, "MobileAdsInit").start()
    }
}
