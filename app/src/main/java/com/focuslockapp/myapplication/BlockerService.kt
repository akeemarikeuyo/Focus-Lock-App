package com.focuslockapp.myapplication

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.firebase.analytics.FirebaseAnalytics
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Foreground service that sends the user to the block screen when a blocked app comes to the
 * front. Battery rules:
 *  - Screen off: no checks at all (nothing can be opened).
 *  - Inside a lock window, or while an app with a daily limit is in front: check every 500 ms.
 *  - Daily limits set, no lock window: check every 2 s (2.1.0).
 *  - Waiting for a window (only when exact alarms aren't allowed): check every 30 s and don't
 *    read usage events at all.
 */
class BlockerService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var blockedPackages: Set<String> = emptySet()
    private var loopScheduled = false

    // Foreground-app detection: seeded from a stats snapshot, then kept current via cheap
    // incremental UsageEvents queries. Re-seeded whenever checking resumes.
    private var currentForegroundApp: String? = null
    private var lastEventCheckTime = 0L
    private var wasBlocking = false

    private lateinit var firebaseAnalytics: FirebaseAnalytics
    private var lastMarkedFocusDay: String? = null
    private lateinit var limits: LimitEnforcer

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> pauseLoop()
                Intent.ACTION_SCREEN_ON -> {
                    reseedForegroundApp()
                    limits.invalidate() // the screen-off time must not count as time in an app
                    resumeLoop()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        firebaseAnalytics = FirebaseAnalytics.getInstance(this)
        limits = LimitEnforcer(this)
        loadConfigFromPrefs()
        reseedForegroundApp()

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        // Screen broadcasts are system-only; NOT_EXPORTED keeps other apps from sending them.
        ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundWithNotification()
        // Everything is saved to prefs before the service is started (see FocusState), so the
        // service restarts identically after a reboot, an app update or a tile tap.
        loadConfigFromPrefs()
        if (isScreenInteractive()) resumeLoop()
        return START_STICKY
    }

    private fun loadConfigFromPrefs() {
        blockedPackages = FocusState.prefs(this).getStringSet(FocusState.KEY_SAVED_APPS, emptySet())?.toSet() ?: emptySet()
    }

    private fun isScreenInteractive(): Boolean =
        (getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive ?: true

    private fun resumeLoop() {
        if (loopScheduled) return
        loopScheduled = true
        handler.post(checkRunnable)
    }

    private fun pauseLoop() {
        loopScheduled = false
        handler.removeCallbacks(checkRunnable)
    }

    private val checkRunnable = object : Runnable {
        override fun run() {
            if (!loopScheduled) return
            val delay = checkAndBlock()
            if (loopScheduled) handler.postDelayed(this, delay)
        }
    }

    private fun reseedForegroundApp() {
        currentForegroundApp = queryCurrentForegroundAppFromStats()
        lastEventCheckTime = System.currentTimeMillis()
    }

    private fun queryCurrentForegroundAppFromStats(): String? = try {
        val usageStatsManager = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val time = System.currentTimeMillis()
        usageStatsManager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, time - 60_000, time)
            ?.maxByOrNull { it.lastTimeUsed }?.packageName
    } catch (e: Exception) {
        null
    }

    /** One check. Returns how long to wait before the next one. */
    private fun checkAndBlock(): Long {
        val now = System.currentTimeMillis()

        // --- 1. IS ANYTHING BEING BLOCKED RIGHT NOW? ---
        val isAiActive = FocusState.isAiLockActive(this, now)
        val isManualActive = FocusState.isManualBlockingNow(this, now)
        val lockActive = isAiActive || isManualActive
        val limitsActive = limits.hasLimits()
        if (!lockActive && !limitsActive) {
            wasBlocking = false
            if (FocusState.canSleepBetweenWindows(this)) {
                // Window over (or not started): shut down — the notification goes away — and
                // let FocusState set an alarm for the next start time. Also expires old locks.
                FocusState.syncService(this)
                return IDLE_INTERVAL_MS
            }
            // No exact-alarm permission: stay up and wait for the next window, cheaply.
            FocusState.expireFinishedLocks(this)
            if (!FocusState.shouldServiceRun(this)) {
                FocusState.refreshTile(this)
                stopSelf()
            } else {
                refreshStatusNotification(now, lockActive = false)
            }
            return IDLE_INTERVAL_MS
        }

        // Entering a window (or the service just started for limits): forget whatever was in
        // front hours ago and start fresh.
        if (!wasBlocking) {
            wasBlocking = true
            reseedForegroundApp()
            limits.invalidate()
        }
        updateCurrentForegroundApp()
        refreshStatusNotification(now, lockActive)
        if (lockActive) markFocusDayOnce()

        val currentApp = currentForegroundApp
        // Keeps usage reads and warnings current even while omaLOCK itself is in front.
        val usedUp = if (limitsActive && currentApp != packageName) limits.check(now, currentApp) else null
        val idleDelay = when {
            lockActive -> ACTIVE_INTERVAL_MS
            limits.isLimited(currentApp, now) -> ACTIVE_INTERVAL_MS
            else -> LIMITS_INTERVAL_MS
        }
        if (currentApp == null || currentApp == packageName) return idleDelay // never block ourselves

        // --- 2. THE ACTIVE BLOCK LIST ---
        // Selected apps are blocked by either lock; the coach lock also adds social apps.
        val blocked = when {
            isAiActive -> blockedPackages + SOCIAL_PACKAGES
            isManualActive -> blockedPackages
            else -> emptySet()
        }

        // --- 3. BLOCK THE APP ---
        if (currentApp in blocked) {
            FocusState.recordBlock(this)
            // Counts blocks only: which app was blocked stays on the phone (privacy policy + Data safety).
            firebaseAnalytics.logEvent("distraction_blocked", null)
            showBlockScreen(Intent(this, BlockedActivity::class.java))
        } else if (usedUp != null) {
            // --- 4. DAILY LIMIT USED UP ---
            FocusState.recordBlock(this, markFocusDay = false)
            // No app or group names in analytics (privacy policy).
            if (LimitStore.markReachedOnce(this, usedUp.id)) firebaseAnalytics.logEvent("limit_reached", null)
            showBlockScreen(
                Intent(this, BlockedActivity::class.java)
                    .putExtra(BlockedActivity.EXTRA_LIMIT_ID, usedUp.id)
                    .putExtra(BlockedActivity.EXTRA_PACKAGE, currentApp)
            )
        }
        return idleDelay
    }

    private fun showBlockScreen(intent: Intent) {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        // Our block screen is now in front. Without this, the next checks would still see
        // the blocked app (its foreground event arrives first) and count it 2-3 times.
        currentForegroundApp = packageName
    }

    private fun markFocusDayOnce() {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        if (lastMarkedFocusDay == today) return
        lastMarkedFocusDay = today
        FocusState.markFocusDay(this)
    }

    /** Advances [currentForegroundApp] using only the events since the last check. */
    @Suppress("DEPRECATION") // MOVE_TO_FOREGROUND is required for minSdk 24; ACTIVITY_RESUMED (same value) only exists from API 29
    private fun updateCurrentForegroundApp() {
        val now = System.currentTimeMillis()
        try {
            val usageStatsManager = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val usageEvents = usageStatsManager.queryEvents(lastEventCheckTime, now)
            val event = UsageEvents.Event()
            while (usageEvents.hasNextEvent()) {
                usageEvents.getNextEvent(event)
                if (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    currentForegroundApp = event.packageName
                }
            }
        } catch (e: Exception) {
            // Usage access revoked mid-session; the home screen shows "Blocking paused".
        }
        lastEventCheckTime = now
    }

    private var lastStatusText: String? = null
    private var lastStatusCheck = 0L
    private var statusWasImportant = false

    private var inForeground = false

    private fun startForegroundWithNotification() {
        // Already in the foreground and the user swiped the notification away: a new command
        // (opening the app, saving a limit) mustn't bring it back.
        if (inForeground && StatusDismissedReceiver.isDismissed(this)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, getString(R.string.channel_service_name), NotificationManager.IMPORTANCE_LOW,
            )
            channel.setSound(null, null)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val status = currentStatusText(System.currentTimeMillis(), FocusState.isBlockingNow(this))
        lastStatusText = status
        startForeground(NOTIFICATION_ID, buildNotification(status))
        if (!inForeground) StatusDismissedReceiver.clear(this) // a fresh start always shows it
        inForeground = true
    }

    /** A running lock first; otherwise the daily-limit meter; otherwise the lock schedule. */
    private fun currentStatusText(now: Long, lockActive: Boolean): String {
        if (!lockActive && ::limits.isInitialized) limits.statusText(now, currentForegroundApp)?.let { return it }
        return FocusState.statusText(this)
    }

    /**
     * Keeps the ongoing notification honest: "Scheduled: starts at 6:50 PM" vs
     * "Blocking until 6:30 AM". Checked every 5 s at most; only re-posted when the text changes.
     *
     * Once the user swipes it away it stays hidden (re-posting is what would bring it back)
     * until it matters: a lock starts blocking, or the app in front is down to its last few
     * minutes. Then it shows again and updates as usual until swiped away again.
     */
    private fun refreshStatusNotification(now: Long, lockActive: Boolean) {
        if (now - lastStatusCheck < 5_000) return
        lastStatusCheck = now
        if (LimitsWidget.hasWidgets(this)) {
            LimitsWidget.push(this, FocusState.statusText(this), limits.widgetLines(now, currentForegroundApp))
        }
        val important = lockActive || (::limits.isInitialized && limits.isNearLimit(now, currentForegroundApp))
        val becameImportant = important && !statusWasImportant
        statusWasImportant = important
        val status = currentStatusText(now, lockActive)
        if (StatusDismissedReceiver.isDismissed(this)) {
            if (!becameImportant) return
            StatusDismissedReceiver.clear(this)
        } else if (status == lastStatusText) {
            return
        }
        lastStatusText = status
        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification(status))
    }

    /**
     * Shown in full on the lock screen too (status only, nothing private). While a lock is
     * blocking it counts down to the unlock and, on Android 16+, asks to be a Live Update
     * (status bar chip / Samsung Now Bar) so the lock stays in sight.
     */
    private fun buildNotification(status: String): android.app.Notification {
        val lockEnd = FocusState.blockingEndMillis(this)
        // The status is the title: Samsung's lock screen shows only the title (and the countdown).
        // The app name is already in the notification header.
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(status)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            // Its own group: Android 16 otherwise bundles it into an "omaLOCK" summary, which
            // hides the text on the lock screen and keeps it out of Live Updates / the Now Bar.
            .setGroup("omalock_status")
            // Swiped away (Android 14+): stay hidden until a lock or the last few minutes of a limit.
            .setDeleteIntent(
                PendingIntent.getBroadcast(
                    this, 1, Intent(this, StatusDismissedReceiver::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )
        if (lockEnd != null) {
            builder.setWhen(lockEnd).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            if (Build.VERSION.SDK_INT >= 36) {
                builder.addExtras(android.os.Bundle().apply {
                    putBoolean("android.requestPromotedOngoing", true) // Notification.EXTRA_REQUEST_PROMOTED_ONGOING
                })
            }
        }
        // With "Hide content" on (Samsung default for many people) the lock screen shows only
        // this public version, so give it the same status line and countdown.
        val publicTitle = if (lockEnd != null) {
            getString(R.string.notif_locked_until, java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(lockEnd)))
        } else status
        val publicVersion = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(publicTitle)
            .setSmallIcon(R.drawable.ic_notification)
        if (lockEnd != null) {
            publicVersion.setWhen(lockEnd).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
        }
        builder.setPublicVersion(publicVersion.build())
        return builder.build()
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        pauseLoop()
        try {
            unregisterReceiver(screenReceiver)
        } catch (e: IllegalArgumentException) {
            // Never registered.
        }
    }

    companion object {
        /** True while the service is alive in this process (so callers can avoid an FGS re-start). */
        @Volatile
        var isRunning = false
            private set

        private const val CHANNEL_ID = "FocusServiceChannel"
        private const val NOTIFICATION_ID = 1
        const val ACTIVE_INTERVAL_MS = 500L
        const val IDLE_INTERVAL_MS = 30_000L
        const val LIMITS_INTERVAL_MS = 2_000L

        // Blocked automatically during a coach lock.
        private val SOCIAL_PACKAGES = setOf(
            "com.instagram.android",       // Instagram
            "com.facebook.katana",         // Facebook
            "com.zhiliaoapp.musically",    // TikTok
            "com.ss.android.ugc.trill",    // TikTok (Global)
            "com.snapchat.android",        // Snapchat
            "com.twitter.android",         // X (Twitter)
            "com.reddit.frontpage",        // Reddit
            "com.google.android.youtube",  // YouTube
            "com.netflix.mediaclient",     // Netflix
            "com.discord",                 // Discord
        )
    }
}
