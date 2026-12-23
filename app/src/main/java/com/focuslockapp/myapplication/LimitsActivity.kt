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
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Daily limits: today's meters, add / edit, Strict mode. */
class LimitsActivity : AppCompatActivity() {

    private lateinit var container: LinearLayout
    private lateinit var switchStrict: MaterialSwitch
    private var appNames: Map<String, String> = emptyMap()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_limits)
        container = findViewById(R.id.limitsContainer)
        switchStrict = findViewById(R.id.switchStrict)

        findViewById<View>(R.id.btnLimitsBack).setOnClickListener { finish() }
        findViewById<View>(R.id.btnAddLimit).setOnClickListener {
            startActivity(Intent(this, LimitEditActivity::class.java))
        }
        findViewById<View>(R.id.tvLimitsSetupWarning).setOnClickListener {
            startActivity(Intent(this, SetupActivity::class.java).putExtra(SetupActivity.EXTRA_BUTTON_TEXT, "Done"))
        }
        switchStrict.setOnClickListener { onStrictToggled(switchStrict.isChecked) }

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
    }

    private fun onStrictToggled(on: Boolean) {
        if (on) {
            AlertDialog.Builder(this)
                .setTitle("Turn on Strict mode?")
                .setMessage("When a limit runs out, there will be no way to get more time until midnight. Turning it off later only takes effect the next day.")
                .setPositiveButton("Turn on") { _, _ ->
                    LimitStore.setStrict(this, true)
                    refresh()
                }
                .setNegativeButton("Cancel") { _, _ -> refresh() }
                .setOnCancelListener { refresh() }
                .show()
        } else {
            LimitStore.setStrict(this, false)
            refresh()
        }
    }

    private fun refresh() {
        findViewById<View>(R.id.tvLimitsSetupWarning).visibility =
            if (LimitStore.hasLimits(this) && !SetupPermissions.isReady(this)) View.VISIBLE else View.GONE

        // Strict mode: on (maybe "off from tomorrow"), or off.
        val offFrom = LimitStore.strictOffFrom(this)
        switchStrict.isChecked = LimitStore.isStrict(this) && offFrom == null
        findViewById<TextView>(R.id.tvStrictHint).text =
            if (offFrom != null && LimitStore.isStrict(this)) "Strict mode stays on until midnight, then turns off."
            else getString(R.string.limits_strict_hint)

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
                if (remaining <= 0) "Used up · resets at midnight" else LimitStore.meterText(this, limit, usage)
            val budget = limit.allowedMs + LimitStore.bonusMinutes(this, limit.id) * 60_000L
            val used = usage.usedMs(limit)
            row.findViewById<LinearProgressIndicator>(R.id.progressLimit).apply {
                setProgressCompat(((used * 1000) / budget.coerceAtLeast(1)).toInt().coerceIn(0, 1000), false)
                setIndicatorColor(getColor(if (remaining <= 0) R.color.brand_danger else R.color.brand_primary))
            }
            val names = limit.packages.map { appNames[it] ?: it.substringAfterLast('.') }.sorted()
            row.findViewById<TextView>(R.id.tvLimitApps).text = when (names.size) {
                0 -> "No apps"
                in 1..4 -> names.joinToString(", ")
                else -> names.take(3).joinToString(", ") + " +${names.size - 3} more"
            }
            LimitStore.savedLimit(this, limit.id)?.pending?.let { p ->
                row.findViewById<TextView>(R.id.tvLimitPending).apply {
                    visibility = View.VISIBLE
                    text = "From tomorrow: ${LimitStore.formatMinutes(p.minutes)} · ${p.packages.size} apps"
                }
            }
            row.setOnClickListener {
                startActivity(Intent(this, LimitEditActivity::class.java).putExtra(LimitEditActivity.EXTRA_LIMIT_ID, limit.id))
            }
            container.addView(row)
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
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
