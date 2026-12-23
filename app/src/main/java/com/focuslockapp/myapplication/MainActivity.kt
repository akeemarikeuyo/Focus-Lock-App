package com.focuslockapp.myapplication

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.TimePickerDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.cardview.widget.CardView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.firebase.analytics.FirebaseAnalytics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var appList: RecyclerView
    private lateinit var btnStart: Button
    private lateinit var btnStop: Button
    private lateinit var btnStartTime: Button
    private lateinit var btnEndTime: Button
    private lateinit var checkRepeat: CompoundButton
    private lateinit var tvAttemptsCount: TextView

    private var adView: AdView? = null
    private var mInterstitialAd: InterstitialAd? = null
    private var isStopPending = false
    private val adWaitHandler = Handler(Looper.getMainLooper())
    private var adWaitRunnable: Runnable? = null

    private lateinit var firebaseAnalytics: FirebaseAnalytics

    data class AppItem(
        val name: String,
        val packageName: String,
        val isSocial: Boolean,
        val icon: Drawable,
    )

    /** One row: the app plus whether it's selected (immutable, so DiffUtil can compare rows). */
    data class AppRow(val item: AppItem, val selected: Boolean)

    private val appItems = ArrayList<AppItem>()
    private val selectedPackages = LinkedHashSet<String>()
    private var searchQuery = ""
    private val appListAdapter = AppListAdapter { row -> onAppClicked(row) }

    private val socialPackages = listOf(
        "instagram", "tiktok", "zhiliaoapp", "musically",
        "facebook", "twitter", "snapchat",
        "whatsapp", "telegram", "youtube", "netflix", "pinterest",
        "reddit", "discord", "wechat"
    )

    private var startHour = FocusState.DEFAULT_START_HOUR; private var startMin = 0
    private var endHour = FocusState.DEFAULT_END_HOUR; private var endMin = 0

    companion object {
        private const val AD_WAIT_TIMEOUT_MS = 6000L
        private const val KEY_RELIABILITY_PROMPT_SHOWN = "RELIABILITY_PROMPT_SHOWN"
        private const val STATE_PENDING_RELIABILITY = "pendingReliabilityFollowUp"

        /**
         * Versions before 1.6 set a local 9am alarm that re-armed itself daily — and silently
         * died once the app was put to sleep. Cancel it so nobody gets the reminder twice
         * (daily reminders now come from DailyReminderWorker).
         */
        fun cancelLegacyReminderAlarm(context: Context) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pendingIntent = PendingIntent.getBroadcast(
                context, 100, Intent(context, ReminderReceiver::class.java),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            ) ?: return
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Survives a rotation/theme change while the notification prompt is open.
        pendingReliabilityFollowUp = savedInstanceState?.getBoolean(STATE_PENDING_RELIABILITY) ?: false
        // Firebase is initialized once in FocusLockApp.
        firebaseAnalytics = FirebaseAnalytics.getInstance(this)
        firebaseAnalytics.logEvent(FirebaseAnalytics.Event.APP_OPEN, null)

        setContentView(R.layout.activity_main)
        adView = findViewById(R.id.adView)

        // Ads only after consent is known (EEA/UK users see Google's consent form once).
        AdsConsent.gather(this) {
            if (isFinishing || isDestroyed) return@gather
            adView?.loadAd(AdRequest.Builder().build())
            if (mInterstitialAd == null) loadPunishmentAd()
        }

        findViewById<CardView>(R.id.cardDistractionShare)?.setOnClickListener { shareScore() }

        initUI()

        try {
            cancelLegacyReminderAlarm(this)
            enableBootReceiver()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun shareScore() {
        val streak = FocusState.streakDays(this)
        val streakText = if (streak >= 2) " and I'm on a $streak-day focus streak 🔥" else ""
        val playStoreLink = "https://play.google.com/store/apps/details?id=$packageName"
        val shareMessage = getString(R.string.share_message, FocusState.blockCount(this), streakText, playStoreLink)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            putExtra(Intent.EXTRA_TEXT, shareMessage)
            type = "text/plain"
        }
        startActivity(Intent.createChooser(sendIntent, "Flex your Focus Score"))
        firebaseAnalytics.logEvent("share_score_clicked", null)
    }

    private fun enableBootReceiver() {
        val receiver = ComponentName(this, BootReceiver::class.java)
        packageManager.setComponentEnabledSetting(
            receiver,
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP
        )
    }

    // Re-checks the status card while the screen is open (e.g. "Scheduled" -> "Blocking now").
    private val uiRefreshHandler = Handler(Looper.getMainLooper())
    private val uiRefreshRunnable = object : Runnable {
        override fun run() {
            refreshStats()
            uiRefreshHandler.postDelayed(this, 30_000)
        }
    }

    override fun onResume() {
        super.onResume()
        adView?.resume()
        // If a lock should be running but its service was killed, bring it back. (From the
        // foreground this is always allowed, which also clears any "tap to activate" alert.)
        FocusState.syncService(this)
        // Retry the reminder topic until it has succeeded once.
        FocusMessagingService.subscribeIfNeeded(this)
        uiRefreshHandler.removeCallbacks(uiRefreshRunnable)
        uiRefreshHandler.post(uiRefreshRunnable)
    }

    override fun onPause() {
        adView?.pause()
        super.onPause()
        uiRefreshHandler.removeCallbacks(uiRefreshRunnable)
    }

    override fun onDestroy() {
        adView?.destroy()
        adView = null
        adWaitRunnable?.let { adWaitHandler.removeCallbacks(it) }
        super.onDestroy()
    }

    /** Setup checklist; when it returns OK both required permissions are granted. */
    private var startLockAfterSetup = false
    private val setupLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val shouldStart = startLockAfterSetup
        startLockAfterSetup = false
        if (result.resultCode == RESULT_OK && shouldStart && SetupPermissions.isReady(this)) {
            startBlockingService()
            firebaseAnalytics.logEvent("focus_mode_started", null)
        }
        refreshStats()
    }

    private fun openSetup(thenStartLock: Boolean) {
        startLockAfterSetup = thenStartLock
        val intent = Intent(this, SetupActivity::class.java)
        if (!thenStartLock) intent.putExtra(SetupActivity.EXTRA_BUTTON_TEXT, "Done")
        setupLauncher.launch(intent)
    }

    /** Stats card, status card, and which main button is shown. */
    private fun refreshStats() {
        if (!::tvAttemptsCount.isInitialized) return
        val count = FocusState.blockCount(this)
        tvAttemptsCount.text = "$count"
        findViewById<TextView>(R.id.tvAttemptsTitle)?.text =
            if (count == 1) "distraction blocked" else "distractions blocked"
        val streak = FocusState.streakDays(this)
        findViewById<TextView>(R.id.tvStreak)?.text = when (streak) {
            0 -> "Start a focus session to begin a streak"
            1 -> "🔥 1-day focus streak"
            else -> "🔥 $streak-day focus streak"
        }

        // Status card
        val blockingNow = FocusState.isBlockingNow(this)
        val lockOn = FocusState.shouldServiceRun(this)
        val ready = SetupPermissions.isReady(this)
        val (title, colorRes) = when {
            lockOn && !ready -> "Blocking paused" to R.color.brand_danger
            blockingNow -> "Blocking now" to R.color.status_on
            lockOn -> "Scheduled" to R.color.status_scheduled
            !ready -> "Setup needed" to R.color.status_scheduled
            else -> "Lock is off" to R.color.status_off
        }
        val detail = when {
            lockOn && !ready -> "A permission was turned off. Tap to fix."
            !lockOn && !ready -> "${SetupPermissions.doneCount(this)} of 2 quick steps done · tap to finish"
            else -> FocusState.statusDetail(this)
        }
        findViewById<TextView>(R.id.tvStatusTitle)?.text = title
        findViewById<TextView>(R.id.tvStatusDetail)?.text = detail
        findViewById<View>(R.id.viewStatusDot)?.background?.mutate()?.setTint(getColor(colorRes))
        findViewById<View>(R.id.cardStatus)?.setOnClickListener {
            if (!SetupPermissions.isReady(this)) openSetup(thenStartLock = false)
        }

        // One main button: Activate when off, Stop (with ad hint) when on
        btnStart.visibility = if (lockOn) View.GONE else View.VISIBLE
        btnStop.visibility = if (lockOn) View.VISIBLE else View.GONE
        findViewById<View>(R.id.tvStopHint)?.visibility = if (lockOn) View.VISIBLE else View.GONE

        // Schedule can't be edited while manual focus mode is on — make that visible.
        val editable = !FocusState.isManualActive(this)
        val alpha = if (editable) 1f else 0.45f
        btnStartTime.alpha = alpha
        btnEndTime.alpha = alpha
        checkRepeat.alpha = alpha
        updateSelectedCount()
        refreshLimitsCard()
    }

    /** "Socials 28 of 40 min · Games 5 of 30 min" (usage is read off the main thread). */
    private fun refreshLimitsCard() {
        val tv = findViewById<TextView>(R.id.tvLimitsDetail) ?: return
        if (!LimitStore.hasLimits(this)) {
            tv.text = getString(R.string.limits_card_empty)
            return
        }
        lifecycleScope.launch {
            val usage = withContext(Dispatchers.IO) { LimitStore.usageToday(this@MainActivity) }
            if (isFinishing || isDestroyed) return@launch
            tv.text = when {
                !SetupPermissions.isReady(this@MainActivity) -> "Paused: a permission is off. Tap to fix."
                else -> LimitStore.limits(this@MainActivity).joinToString(" · ") { limit ->
                    if (LimitStore.remainingMs(this@MainActivity, limit, usage) <= 0) "${limit.name} used up"
                    else "${limit.name} ${LimitStore.meterText(this@MainActivity, limit, usage)}"
                }
            }
        }
    }

    private fun updateSelectedCount() {
        val count = selectedPackages.size
        findViewById<TextView>(R.id.tvSelectedCount)?.text = when (count) {
            0 -> "No apps selected"
            1 -> "1 app selected"
            else -> "$count apps selected"
        }
    }

    /** True (and tells the user) if focus mode is on, so its schedule can't be edited. */
    private fun blockIfLocked(): Boolean {
        if (!FocusState.isManualActive(this)) return false
        Toast.makeText(this, "Stop the lock first to change apps or times.", Toast.LENGTH_SHORT).show()
        return true
    }

    private fun initUI() {
        appList = findViewById(R.id.appList)
        btnStart = findViewById(R.id.btnStartBlock)
        btnStop = findViewById(R.id.btnStopBlock)
        btnStartTime = findViewById(R.id.btnStartTime)
        btnEndTime = findViewById(R.id.btnEndTime)
        checkRepeat = findViewById(R.id.checkRepeat)
        tvAttemptsCount = findViewById(R.id.tvAttemptsCount)

        findViewById<Button>(R.id.btnSelectSocial)?.setOnClickListener {
            if (blockIfLocked()) return@setOnClickListener
            val isSelecting = (it as Button).text.toString() == "Select Socials"
            for (item in appItems) {
                // Messaging (WhatsApp, Telegram) is how people reach you: never bulk-selected.
                if (item.isSocial && !AppCatalog.isMessaging(item.packageName)) {
                    if (isSelecting) selectedPackages += item.packageName else selectedPackages -= item.packageName
                }
            }
            submitAppList()
            updateSelectedCount()
            it.text = if (isSelecting) "Unselect Socials" else "Select Socials"
        }

        findViewById<EditText>(R.id.etAppSearch)?.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString().orEmpty()
                submitAppList()
            }
        })

        findViewById<View>(R.id.btnCoach)?.setOnClickListener {
            startActivity(Intent(this, ChatActivity::class.java))
        }
        findViewById<View>(R.id.btnSettings)?.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<View>(R.id.cardLimits)?.setOnClickListener {
            startActivity(Intent(this, LimitsActivity::class.java))
        }

        loadSavedSettings()
        btnStartTime.setOnClickListener { if (!blockIfLocked()) showTimePicker(true) }
        btnEndTime.setOnClickListener { if (!blockIfLocked()) showTimePicker(false) }

        checkRepeat.setOnClickListener {
            // Changing the schedule mid-session would be a free way out of the lock.
            if (blockIfLocked()) {
                checkRepeat.isChecked = FocusState.isRepeatDaily(this)
            } else {
                FocusState.prefs(this).edit().putBoolean(FocusState.KEY_REPEAT_DAILY, checkRepeat.isChecked).apply()
            }
        }

        btnStart.setOnClickListener {
            if (selectedPackages.isEmpty()) {
                // Ask for apps first, so nobody does setup only to hit "select an app".
                Toast.makeText(this, "Select at least one app to lock first.", Toast.LENGTH_SHORT).show()
            } else if (!SetupPermissions.isReady(this)) {
                openSetup(thenStartLock = true)
            } else {
                startBlockingService()
                firebaseAnalytics.logEvent("focus_mode_started", null)
            }
        }

        btnStop.setOnClickListener { showAdAndStop() }

        appList.layoutManager = LinearLayoutManager(this)
        appList.addItemDecoration(androidx.recyclerview.widget.DividerItemDecoration(this, LinearLayoutManager.VERTICAL))
        appList.adapter = appListAdapter
        loadInstalledApps()
    }

    private fun onAppClicked(row: AppRow) {
        // The running lock uses the apps saved at Start; editing now would only confuse.
        if (blockIfLocked()) return
        val pkg = row.item.packageName
        if (!selectedPackages.remove(pkg)) selectedPackages += pkg
        submitAppList()
        updateSelectedCount()
    }

    private fun loadPunishmentAd() {
        if (!AdsConsent.canRequestAds(this)) return
        InterstitialAd.load(this, "ca-app-pub-4473657267431851/7118665351", AdRequest.Builder().build(),
            object : InterstitialAdLoadCallback() {
                override fun onAdFailedToLoad(adError: LoadAdError) {
                    mInterstitialAd = null
                    // If the user is waiting on this load to unlock, don't leave them stuck.
                    if (isStopPending) cancelAdWaitAndUnlock("Couldn't load an ad — unlocking anyway.")
                }
                override fun onAdLoaded(interstitialAd: InterstitialAd) {
                    mInterstitialAd = interstitialAd
                    if (isStopPending) {
                        isStopPending = false
                        adWaitRunnable?.let { adWaitHandler.removeCallbacks(it) }
                        adWaitRunnable = null
                        showAdAndStop()
                    }
                }
            })
    }

    /** Stops the block immediately, cancelling any pending ad-wait timeout, with a toast explaining why. */
    private fun cancelAdWaitAndUnlock(message: String) {
        isStopPending = false
        adWaitRunnable?.let { adWaitHandler.removeCallbacks(it) }
        adWaitRunnable = null
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        stopBlockingService()
    }

    private fun showAdAndStop() {
        val ad = mInterstitialAd
        if (ad != null) {
            ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                override fun onAdDismissedFullScreenContent() {
                    stopBlockingService()
                    mInterstitialAd = null
                    loadPunishmentAd()
                }
                override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                    stopBlockingService()
                    mInterstitialAd = null
                }
            }
            ad.show(this)
        } else if (!AdsConsent.canRequestAds(this)) {
            // No ad consent yet (or the form failed): never trap the user in a lock.
            stopBlockingService()
        } else {
            isStopPending = true
            // Never make the user wait indefinitely for an ad — give up and unlock after a few seconds.
            adWaitRunnable?.let { adWaitHandler.removeCallbacks(it) }
            val runnable = Runnable {
                if (isStopPending) cancelAdWaitAndUnlock("Ad took too long to load — unlocking anyway.")
            }
            adWaitRunnable = runnable
            adWaitHandler.postDelayed(runnable, AD_WAIT_TIMEOUT_MS)
            Toast.makeText(this, "Loading Ad... Please wait ⏳", Toast.LENGTH_SHORT).show()
            loadPunishmentAd()
        }
    }

    private fun loadSavedSettings() {
        val prefs = FocusState.prefs(this)
        startHour = prefs.getInt(FocusState.KEY_START_HOUR, FocusState.DEFAULT_START_HOUR)
        startMin = prefs.getInt(FocusState.KEY_START_MIN, 0)
        endHour = prefs.getInt(FocusState.KEY_END_HOUR, FocusState.DEFAULT_END_HOUR)
        endMin = prefs.getInt(FocusState.KEY_END_MIN, 0)
        checkRepeat.isChecked = FocusState.isRepeatDaily(this)
        updateTimeButton(btnStartTime, startHour, startMin, true)
        updateTimeButton(btnEndTime, endHour, endMin, false)
    }

    private fun saveTimeSettings() {
        FocusState.prefs(this).edit()
            .putInt(FocusState.KEY_START_HOUR, startHour)
            .putInt(FocusState.KEY_START_MIN, startMin)
            .putInt(FocusState.KEY_END_HOUR, endHour)
            .putInt(FocusState.KEY_END_MIN, endMin)
            .apply()
    }

    private fun showTimePicker(isStart: Boolean) {
        val listener = TimePickerDialog.OnTimeSetListener { _, hour, minute ->
            if (isStart) { startHour = hour; startMin = minute; updateTimeButton(btnStartTime, startHour, startMin, true) }
            else { endHour = hour; endMin = minute; updateTimeButton(btnEndTime, endHour, endMin, false) }
            saveTimeSettings()
        }
        TimePickerDialog(this, listener, if (isStart) startHour else endHour, if (isStart) startMin else endMin, false).show()
    }

    private fun updateTimeButton(btn: Button, hour: Int, min: Int, isStart: Boolean) {
        val cal = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, min) }
        btn.text = (if (isStart) "Start: " else "End: ") + SimpleDateFormat("h:mm a", Locale.getDefault()).format(cal.time)
    }

    private fun startBlockingService() {
        if (selectedPackages.isEmpty()) {
            Toast.makeText(this, "Select at least one app to lock first.", Toast.LENGTH_SHORT).show()
            return
        }
        // Saves apps + times + repeat (so a reboot/update/tile restart behaves the same),
        // starts the service, and schedules auto-stop only for one-off sessions.
        FocusState.startManualFocus(
            this, selectedPackages.toSet(),
            startHour, startMin, endHour, endMin,
            checkRepeat.isChecked,
        )
        refreshStats()
        // Say whether blocking has started or is waiting for the start time.
        val blockingNow = FocusState.isManualBlockingNow(this)
        val title = if (blockingNow) "Focus Mode active 🔒" else "Focus Mode scheduled 🔒"
        Toast.makeText(this, "$title\n${FocusState.statusText(this)}", Toast.LENGTH_LONG).show()
        afterActivationFollowUp(needsToWakeLater = checkRepeat.isChecked || !blockingNow)
    }

    /**
     * Optional asks, at most ONE per lock activation, in this order: notifications (needed for
     * the "tap to activate" fallback and reminders), the reliability check when the lock must
     * start by itself later (Repeat Daily or a future start), the Quick Settings tile, battery.
     */
    private fun afterActivationFollowUp(needsToWakeLater: Boolean) {
        if (askNotificationsOnce()) {
            // The first lock asks for notifications; if it must also start by itself later,
            // show the reliability check as soon as the user answers instead of next time.
            pendingReliabilityFollowUp = needsToWakeLater
            return
        }
        if (needsToWakeLater && suggestReliabilityOnce()) return
        if (suggestQuickSettingsTileOnce()) return
        maybeSuggestUnrestrictedBattery()
    }

    /** Set while the notification prompt is up and the reliability check should follow it. */
    private var pendingReliabilityFollowUp = false

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            // Granted or not (status is shown in Settings), continue with the reliability check.
            if (pendingReliabilityFollowUp) {
                pendingReliabilityFollowUp = false
                suggestReliabilityOnce()
            }
        }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_PENDING_RELIABILITY, pendingReliabilityFollowUp)
    }

    /** Android 13+ one-tap system prompt, asked once, right after the first lock. */
    private fun askNotificationsOnce(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return false
        val prefs = FocusState.prefs(this)
        if (prefs.getBoolean("REQUESTED_NOTIF_PERMISSION", false)) return false
        prefs.edit().putBoolean("REQUESTED_NOTIF_PERMISSION", true).apply()
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        return true
    }

    /**
     * A lock that has to start by itself later (tomorrow, or every day) depends on exact alarms
     * and on the phone not putting the app to sleep. Ask right away, once, if either is missing.
     */
    private fun suggestReliabilityOnce(): Boolean {
        val prefs = FocusState.prefs(this)
        if (prefs.getBoolean(KEY_RELIABILITY_PROMPT_SHOWN, false)) return false
        val needsAlarms = !SetupPermissions.hasExactAlarms(this)
        val needsBattery = !SetupPermissions.hasUnrestrictedBattery(this)
        if (!needsAlarms && !needsBattery) return false
        prefs.edit().putBoolean(KEY_RELIABILITY_PROMPT_SHOWN, true).apply()

        val steps = buildList {
            if (needsAlarms) add("• ${getString(R.string.perm_exact_alarm)}: ${getString(R.string.perm_exact_alarm_desc).lowercase()}")
            if (needsBattery) add("• ${getString(R.string.perm_battery)}: ${getString(R.string.perm_battery_desc).lowercase()}")
        }
        AlertDialog.Builder(this)
            .setTitle("Make sure your lock starts on time ⏰")
            .setMessage(
                "This lock has to start by itself later. Two settings make that reliable:\n\n" +
                    steps.joinToString("\n") + "\n\nYou can change these any time in ⚙️ Settings."
            )
            .setPositiveButton("Turn on") { _, _ ->
                when {
                    // Both missing: Settings → Reliability check has a Fix button for each,
                    // so the user can do both in one place.
                    needsAlarms && needsBattery -> startActivity(Intent(this, SettingsActivity::class.java))
                    needsAlarms -> SetupPermissions.openFirst(this, SetupPermissions.exactAlarmIntents(this))
                    else -> SetupPermissions.openFirst(this, SetupPermissions.batteryIntents(this))
                }
            }
            .setNegativeButton("Not now", null)
            .show()
        return true
    }

    /**
     * Optional, asked once: phone makers (Samsung especially) put apps to sleep after a few
     * days unused, which can delay locks and reminders.
     */
    private fun maybeSuggestUnrestrictedBattery() {
        val prefs = FocusState.prefs(this)
        if (prefs.getBoolean("BATTERY_PROMPT_SHOWN", false)) return
        if (SetupPermissions.hasUnrestrictedBattery(this)) return
        prefs.edit().putBoolean("BATTERY_PROMPT_SHOWN", true).apply()

        AlertDialog.Builder(this)
            .setTitle("Keep your locks reliable 🔋")
            .setMessage(
                "Your phone may put ${getString(R.string.app_name)} to sleep to save battery, which can " +
                    "delay locks and your daily reminder.\n\nOn the next screen, tap Battery and choose Unrestricted."
            )
            .setPositiveButton("Open settings") { _, _ ->
                SetupPermissions.openFirst(this, SetupPermissions.batteryIntents(this))
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    /**
     * Tiles never appear in Quick Settings on their own — they sit in the Edit list. Offer it
     * once: a one-tap system prompt on Android 13+, a short how-to before. Returns true if shown.
     */
    private fun suggestQuickSettingsTileOnce(): Boolean {
        val prefs = FocusState.prefs(this)
        if (prefs.getBoolean("TILE_PROMPT_SHOWN", false)) return false
        prefs.edit().putBoolean("TILE_PROMPT_SHOWN", true).apply()
        val appName = getString(R.string.app_name)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                getSystemService(android.app.StatusBarManager::class.java)?.requestAddTileService(
                    ComponentName(this, FocusTileService::class.java),
                    appName,
                    android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_notification),
                    mainExecutor,
                ) { /* added, already there, or dismissed — nothing else to do */ }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        } else {
            AlertDialog.Builder(this)
                .setTitle("Tip: start focus in one tap ⚡")
                .setMessage(
                    "Add $appName to your Quick Settings:\n\n" +
                        "1. Swipe down twice from the top of the screen.\n" +
                        "2. Tap the ✏️ Edit (pencil) button.\n" +
                        "3. Drag the $appName tile into your tiles."
                )
                .setPositiveButton("Got it", null)
                .show()
        }
        return true
    }

    private fun stopBlockingService() {
        FocusState.stopAll(this)
        refreshStats()
        Toast.makeText(this, "Lock stopped", Toast.LENGTH_SHORT).show()
    }

    private fun loadInstalledApps() {
        val savedApps = FocusState.prefs(this).getStringSet(FocusState.KEY_SAVED_APPS, emptySet()) ?: emptySet()
        selectedPackages.addAll(savedApps)

        lifecycleScope.launch {
            val loadedItems = withContext(Dispatchers.IO) {
                val pm = packageManager
                // Launcher apps only — works with the manifest's <queries> block, so the app
                // doesn't need the Play-restricted QUERY_ALL_PACKAGES permission.
                val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val launchable = pm.queryIntentActivities(launcherIntent, 0)
                    .map { it.activityInfo.applicationInfo }
                    .distinctBy { it.packageName }
                val items = ArrayList<AppItem>()
                for (info in launchable) {
                    val pkg = info.packageName
                    if (pkg == packageName || pkg == "com.android.settings" || pkg == "com.android.phone" || pkg.contains("launcher")) continue
                    val name = info.loadLabel(pm)?.toString() ?: pkg
                    val icon = info.loadIcon(pm) ?: pm.defaultActivityIcon
                    items.add(AppItem(name, pkg, socialPackages.any { pkg.contains(it) }, icon))
                }
                items.sortWith(
                    compareByDescending<AppItem> { it.packageName in savedApps }
                        .thenByDescending { it.isSocial }
                        .thenBy { it.name.lowercase() }
                )
                items
            }
            appItems.clear()
            appItems.addAll(loadedItems)
            // Forget saved apps that were uninstalled.
            selectedPackages.retainAll(loadedItems.map { it.packageName }.toSet())
            submitAppList()
            updateSelectedCount()
        }
    }

    private fun submitAppList() {
        val visible = if (searchQuery.isBlank()) appItems
        else appItems.filter { it.name.contains(searchQuery, ignoreCase = true) }
        appListAdapter.submitList(visible.map { AppRow(it, it.packageName in selectedPackages) })
    }

    private class AppListAdapter(
        private val onClick: (AppRow) -> Unit,
    ) : ListAdapter<AppRow, AppListAdapter.Holder>(DIFF) {

        class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val icon: ImageView = view.findViewById(R.id.ivAppIcon)
            val name: TextView = view.findViewById(R.id.tvAppName)
            val selected: CheckBox = view.findViewById(R.id.cbAppSelected)
            val socialTag: TextView = view.findViewById(R.id.tvSocialTag)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_app, parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val row = getItem(position)
            holder.icon.setImageDrawable(row.item.icon)
            holder.name.text = row.item.name
            // Social apps get a small tag instead of blue text (which looked like a link).
            holder.socialTag.visibility = if (row.item.isSocial) View.VISIBLE else View.GONE
            holder.selected.isChecked = row.selected
            holder.itemView.setOnClickListener {
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onClick(getItem(pos))
            }
        }

        private companion object {
            val DIFF = object : DiffUtil.ItemCallback<AppRow>() {
                override fun areItemsTheSame(old: AppRow, new: AppRow) = old.item.packageName == new.item.packageName
                override fun areContentsTheSame(old: AppRow, new: AppRow) =
                    old.selected == new.selected && old.item.name == new.item.name && old.item.isSocial == new.item.isSocial
            }
        }
    }
}
