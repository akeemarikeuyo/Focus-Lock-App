package com.focuslockapp.myapplication

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Daily limits: today's meters, add / edit, the weekly report and the Strict mode status. */
class LimitsActivity : AppCompatActivity() {

    private lateinit var container: LinearLayout
    private var appNames: Map<String, String> = emptyMap()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_limits)
        container = findViewById(R.id.limitsContainer)

        findViewById<View>(R.id.btnLimitsBack).setOnClickListener { finish() }
        findViewById<View>(R.id.btnAddLimit).setOnClickListener {
            startActivity(Intent(this, LimitEditActivity::class.java))
        }
        findViewById<View>(R.id.btnWeek).setOnClickListener {
            startActivity(Intent(this, WeeklyReportActivity::class.java))
        }
        findViewById<View>(R.id.tvLimitsSetupWarning).setOnClickListener {
            startActivity(Intent(this, SetupActivity::class.java).putExtra(SetupActivity.EXTRA_BUTTON_TEXT, getString(R.string.done)))
        }
        // Strict mode now covers locks too, so its switch lives in Settings.
        findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.switchHolidays)
            .setOnCheckedChangeListener { button, on ->
                if (!button.isPressed || on == HolidayStore.isSwitchOn(this)) return@setOnCheckedChangeListener
                HolidayStore.setSwitch(this, on)
                renderRestCard()
                if (on) HolidayStore.refreshIfDue(this, onDone = { if (!isDestroyed) renderRestCard() })
            }
        findViewById<View>(R.id.tvStrictStatus).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        lifecycleScope.launch {
            appNames = withContext(Dispatchers.IO) {
                AppCatalog.load(this@LimitsActivity, withIcons = false).associate { it.packageName to it.name }
            }
            refresh()
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
        askNotificationsOnce()
        // First limit made: offer the widget (skipped while the notification prompt is up).
        if (LimitStore.hasLimits(this) && !notificationPromptShowing) WidgetPrompt.offerOnce(this)
        notificationPromptShowing = false
    }

    private var notificationPromptShowing = false

    private fun refresh() {
        findViewById<View>(R.id.tvLimitsSetupWarning).visibility =
            if (LimitStore.hasLimits(this) && !SetupPermissions.isReady(this)) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.tvStrictStatus).setText(
            if (StrictMode.isOn(this, StrictMode.Kind.LIMITS)) R.string.limits_strict_on else R.string.limits_strict_off
        )

        renderRestCard()
        HolidayStore.refreshIfDue(this, onDone = { if (!isDestroyed) renderRestCard() })

        lifecycleScope.launch {
            val usage = withContext(Dispatchers.IO) { LimitStore.usageToday(this@LimitsActivity) }
            if (isFinishing || isDestroyed) return@launch
            renderLimits(usage)
        }
    }

    private fun renderLimits(usage: AppLimits.Usage) {
        container.removeAllViews()
        val limits = LimitStore.limits(this)
        findViewById<View>(R.id.tvLimitsEmpty).visibility = if (limits.isEmpty()) View.VISIBLE else View.GONE
        val inflater = LayoutInflater.from(this)
        for (limit in limits) {
            val row = inflater.inflate(R.layout.item_limit, container, false)
            val remaining = LimitStore.remainingMs(this, limit, usage)
            row.findViewById<TextView>(R.id.tvLimitName).text = limit.name
            row.findViewById<TextView>(R.id.tvLimitMeter).text =
                if (remaining <= 0) getString(R.string.limit_used_up) else LimitStore.meterText(this, limit, usage)
            val budget = limit.allowedMs + LimitStore.bonusMinutes(this, limit.id) * 60_000L
            val used = usage.usedMs(limit)
            row.findViewById<LinearProgressIndicator>(R.id.progressLimit).apply {
                setProgressCompat(((used * 1000) / budget.coerceAtLeast(1)).toInt().coerceIn(0, 1000), false)
                setIndicatorColor(getColor(if (remaining <= 0) R.color.brand_danger else R.color.brand_primary))
            }
            val names = limit.packages.map { appNames[it] ?: it.substringAfterLast('.') }.sorted()
            row.findViewById<TextView>(R.id.tvLimitApps).text = when (names.size) {
                0 -> getString(R.string.limit_no_apps)
                in 1..4 -> names.joinToString(", ")
                else -> getString(R.string.limit_apps_more, names.take(3).joinToString(", "), names.size - 3)
            }
            val saved = LimitStore.savedLimit(this, limit.id)
            val pendingText = when {
                saved?.deleteFromDay != null -> getString(R.string.limit_deleting)
                saved?.pending != null -> getString(
                    R.string.limit_pending, LimitStore.formatMinutes(this, saved.pending.minutes), saved.pending.packages.size,
                )
                else -> null
            }
            if (pendingText != null) {
                row.findViewById<TextView>(R.id.tvLimitPending).apply {
                    visibility = View.VISIBLE
                    text = pendingText
                }
            }
            row.setOnClickListener {
                startActivity(Intent(this, LimitEditActivity::class.java).putExtra(LimitEditActivity.EXTRA_LIMIT_ID, limit.id))
            }
            container.addView(row)
        }
    }

    /** What weekends and public holidays bring, and the holidays switch. */
    private fun renderRestCard() {
        val rest = HolidayStore.restDay(this)
        findViewById<TextView>(R.id.tvRestTitle).text = when {
            rest == null -> getString(R.string.rest_card_title_weekday)
            rest.holiday != null -> getString(R.string.rest_card_title_holiday, rest.holiday.name)
            else -> getString(R.string.rest_card_title_weekend)
        }
        val days = HolidayStore.weekendDayNames(this)
        val body = getString(R.string.rest_card_body, days.joinToString(", "))
        findViewById<TextView>(R.id.tvRestBody).text =
            if (LimitStore.isStrict(this)) body + "\n\n" + getString(R.string.rest_card_strict) else body

        val on = HolidayStore.isSwitchOn(this)
        val country = HolidayStore.countryName(this)
        findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.switchHolidays).apply {
            text = getString(R.string.holidays_switch, country)
            isChecked = on
        }
        val next = if (on) HolidayStore.nextHoliday(this) else null
        findViewById<TextView>(R.id.tvHolidayInfo).text = when {
            !on -> getString(R.string.holidays_off, days.joinToString(getString(R.string.and_separator)))
            next != null -> {
                val date = FocusSchedule.parseDay(next.day, java.util.TimeZone.getDefault())?.let {
                    val pattern = android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), "EEEdMMM")
                    java.text.SimpleDateFormat(pattern, java.util.Locale.getDefault()).format(java.util.Date(it))
                } ?: next.day
                val line = getString(R.string.holidays_next, next.name, date)
                if (HolidayStore.startsTomorrow(this)) line + "\n" + getString(R.string.holidays_starts_tomorrow) else line
            }
            HolidayStore.isLoaded(this) -> getString(R.string.holidays_none, country)
            HolidayStore.lastFetchFailed(this) -> getString(R.string.holidays_failed)
            else -> getString(R.string.holidays_loading)
        }
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /** Limit warnings are notifications: ask once (shared with the first-lock prompt). */
    private fun askNotificationsOnce() {
        if (Build.VERSION.SDK_INT < 33 || !LimitStore.hasLimits(this)) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val prefs = FocusState.prefs(this)
        if (prefs.getBoolean("REQUESTED_NOTIF_PERMISSION", false)) return
        prefs.edit().putBoolean("REQUESTED_NOTIF_PERMISSION", true).apply()
        notificationPromptShowing = true
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
