package com.focuslockapp.myapplication

import android.content.Context
import android.util.Log
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * Backup reminder channel. The daily reminder is now scheduled on the device
 * ([DailyReminderWorker]); pushes on [TOPIC] go through [ReminderNotifier] so a user never gets
 * two reminders in one day.
 *
 * 2.0.0 moves to a new topic. Firebase console campaigns on the old "daily_reminder" topic are
 * notification messages: Android shows those itself while the app is in the background, without
 * calling this service, so they can't be de-duplicated. Old topic = users still on 1.x only.
 * Send on [TOPIC] as data-only messages ("title"/"body" keys) so they always reach this code.
 */
class FocusMessagingService : FirebaseMessagingService() {

    override fun onMessageReceived(message: RemoteMessage) {
        if (!ReminderSettings.isEnabled(this)) return
        val title = message.data["title"] ?: message.notification?.title ?: getString(R.string.coach_title)
        val body = message.data["body"] ?: message.notification?.body ?: return
        ReminderNotifier.show(this, title, body)
    }

    override fun onNewToken(token: String) {
        setSubscribed(this, false)
        subscribe(this)
    }

    companion object {
        const val TOPIC = "daily_reminder_v2"
        private const val LEGACY_TOPIC = "daily_reminder"
        private const val KEY_SUBSCRIBED = "FCM_TOPIC_SUBSCRIBED_V2"

        // Kept on the device only (not backed up): a restored phone has its own FCM token.
        private fun isSubscribed(context: Context) = FocusState.state(context).getBoolean(KEY_SUBSCRIBED, false)

        private fun setSubscribed(context: Context, value: Boolean) {
            FocusState.state(context).edit().putBoolean(KEY_SUBSCRIBED, value).apply()
        }

        /** Subscribes once; [MainActivity.onResume] calls this again until it has succeeded. */
        fun subscribeIfNeeded(context: Context) {
            if (!isSubscribed(context)) subscribe(context)
        }

        private fun subscribe(context: Context) {
            val app = context.applicationContext
            val messaging = FirebaseMessaging.getInstance()
            messaging.subscribeToTopic(TOPIC)
                .addOnSuccessListener {
                    setSubscribed(app, true)
                    messaging.unsubscribeFromTopic(LEGACY_TOPIC)
                }
                .addOnFailureListener { Log.w("FocusMessaging", "Topic subscribe failed (will retry on next open)", it) }
        }
    }
}
