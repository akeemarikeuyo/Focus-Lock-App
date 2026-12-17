package com.focuslockapp.myapplication

import android.app.Application
import android.content.pm.ApplicationInfo
import android.util.Log
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging

class FocusLockApp : Application() {
    override fun onCreate() {
        super.onCreate()
        FirebaseApp.initializeApp(this)
        // Must run before any Firebase AI call so every request carries an App Check token.
        AppCheckSetup.install()

        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        // Background fetch of the coach's model settings; the coach uses built-in defaults until then.
        CoachRemoteConfig.init(debugBuild = isDebuggable)

        // Debug builds only: mark the developer's own phones as AdMob test devices so tapping or
        // viewing ads while testing can't be flagged as invalid traffic. Release builds rely on
        // the test devices registered in the AdMob console instead.
        if (isDebuggable) {
            MobileAds.setRequestConfiguration(
                RequestConfiguration.Builder().setTestDeviceIds(ADMOB_TEST_DEVICES).build()
            )
        }
        // Start the Ads SDK once, in the background — only if consent is already known.
        // Otherwise the first screen gathers consent first (AdsConsent.gather).
        if (AdsConsent.canRequestAds(this)) AdsConsent.initializeMobileAds(this)

        // Channels must exist before the first notification (or push) arrives.
        ReminderNotifier.createChannel(this)
        FocusState.createAlertChannel(this)

        // On-device daily reminder (KEEP: doesn't push back a pending run).
        DailyReminderWorker.schedule(this, replace = false)
        FocusMessagingService.subscribeIfNeeded(this)
        if (isDebuggable) {
            FirebaseMessaging.getInstance().token.addOnSuccessListener {
                Log.d("FocusMessaging", "FCM token (debug only): $it")
            }
        }
    }

    private companion object {
        // Hashed IDs printed by the Ads SDK in Logcat ("Use RequestConfiguration...setTestDeviceIds").
        val ADMOB_TEST_DEVICES = listOf(
            "83A3300D3E84981FC69695E19F504C95", // Galaxy S24 Ultra (SM-S928B)
        )
    }
}
