package com.focuslockapp.myapplication

import android.Manifest
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.materialswitch.MaterialSwitch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Settings + reliability diagnostics: live checkmarks with one-tap fixes for everything locks
 * and reminders depend on, the daily reminder, coach data, privacy and the app version.
 * Every check is re-read in onResume, so coming back from Android Settings updates the ticks.
 */
class SettingsActivity : AppCompatActivity() {

    private class Check(
        val titleRes: Int,
        val descRes: Int,
        val required: Boolean,
        val isOk: () -> Boolean,
        val fix: () -> Unit,
    )

    private lateinit var checks: List<Check>
    private lateinit var rows: List<View>
    private lateinit var switchReminder: MaterialSwitch
    private lateinit var btnReminderTime: Button

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        findViewById<View>(R.id.btnSettingsBack).setOnClickListener { finish() }

        checks = listOf(
            Check(R.string.perm_usage, R.string.perm_usage_desc, true, { SetupPermissions.hasUsageAccess(this) }) {
                hint(); SetupPermissions.openFirst(this, SetupPermissions.usageAccessIntents(this))
            },
            Check(R.string.perm_overlay, R.string.perm_overlay_desc, true, { SetupPermissions.hasOverlay(this) }) {
                hint(); SetupPermissions.openFirst(this, SetupPermissions.overlayIntents(this))
            },
            Check(R.string.perm_exact_alarm, R.string.perm_exact_alarm_desc, false, { SetupPermissions.hasExactAlarms(this) }) {
                SetupPermissions.openFirst(this, SetupPermissions.exactAlarmIntents(this))
            },
            Check(R.string.perm_battery, R.string.perm_battery_desc, false, { SetupPermissions.hasUnrestrictedBattery(this) }) {
                Toast.makeText(this, "Tap Battery, then choose Unrestricted", Toast.LENGTH_LONG).show()
                SetupPermissions.openFirst(this, SetupPermissions.batteryIntents(this))
            },
            Check(R.string.perm_notifications, R.string.perm_notifications_desc, false, { SetupPermissions.hasNotifications(this) }) {
                requestNotifications()
            },
        )
        val container = findViewById<LinearLayout>(R.id.permissionRows)
        rows = checks.map { check ->
            LayoutInflater.from(this).inflate(R.layout.item_permission_row, container, false).also { row ->
                row.findViewById<TextView>(R.id.tvPermTitle).setText(check.titleRes)
                row.findViewById<TextView>(R.id.tvPermDesc).setText(check.descRes)
                row.findViewById<View>(R.id.btnPermFix).setOnClickListener { check.fix() }
                container.addView(row)
            }
        }

        // Daily reminder
        switchReminder = findViewById(R.id.switchReminder)
        btnReminderTime = findViewById(R.id.btnReminderTime)
        switchReminder.isChecked = ReminderSettings.isEnabled(this)
        switchReminder.setOnCheckedChangeListener { _, enabled ->
            ReminderSettings.setEnabled(this, enabled)
            if (enabled && !SetupPermissions.hasNotifications(this)) requestNotifications()
            refresh()
        }
        btnReminderTime.setOnClickListener {
            TimePickerDialog(this, { _, hour, minute ->
                ReminderSettings.setTime(this, hour, minute)
                refresh()
            }, ReminderSettings.hour(this), ReminderSettings.minute(this), false).show()
        }

        // Coach
        findViewById<View>(R.id.btnResetCoach).setOnClickListener {
            confirm("Reset coach profile?", "The coach forgets your name and email and the chat is cleared.") {
                CoachProfile.reset(this)
                CoachProfile.clearChat(this)
                Toast.makeText(this, "Coach profile reset", Toast.LENGTH_SHORT).show()
            }
        }
        findViewById<View>(R.id.btnClearChat).setOnClickListener {
            confirm("Clear chat?", "Your conversation with the coach will be deleted.") {
                CoachProfile.clearChat(this)
                Toast.makeText(this, "Chat cleared", Toast.LENGTH_SHORT).show()
            }
        }

        // Support, privacy + version (pages live on akanniola.com/omalock)
        bindLink(R.id.btnSupport, getString(R.string.support_url))
        bindLink(R.id.btnPrivacyPolicy, getString(R.string.privacy_policy_url))
        findViewById<View>(R.id.btnPrivacyOptions).setOnClickListener { AdsConsent.showPrivacyOptions(this) }
        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (e: Exception) {
            null
        }
        findViewById<TextView>(R.id.tvVersion).text = getString(R.string.version_label, version ?: "")
    }

    override fun onResume() {
        super.onResume()
        refresh()
        // Locks may depend on what was just granted (e.g. exact alarms let the blocker sleep).
        FocusState.syncService(this)
    }

    private fun refresh() {
        var missingRequired = 0
        var missingOptional = 0
        checks.zip(rows).forEach { (check, row) ->
            val ok = check.isOk()
            if (!ok) if (check.required) missingRequired++ else missingOptional++
            row.findViewById<TextView>(R.id.tvPermIcon).text = when {
                ok -> "✅"
                check.required -> "❌"
                else -> "⚠️"
            }
            row.findViewById<View>(R.id.btnPermFix).visibility = if (ok) View.GONE else View.VISIBLE
        }
        findViewById<TextView>(R.id.tvReliabilitySummary).text = when {
            missingRequired > 0 -> "Blocking can't work until the ❌ items are on."
            missingOptional > 0 -> getString(R.string.settings_reliability_hint)
            else -> "All set — locks and reminders are as reliable as they can be. ✅"
        }

        val enabled = ReminderSettings.isEnabled(this)
        btnReminderTime.isEnabled = enabled
        btnReminderTime.alpha = if (enabled) 1f else 0.5f
        val time = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, ReminderSettings.hour(this@SettingsActivity))
            set(Calendar.MINUTE, ReminderSettings.minute(this@SettingsActivity))
        }.time
        btnReminderTime.text = getString(R.string.reminder_time, SimpleDateFormat("h:mm a", Locale.getDefault()).format(time))

        findViewById<View>(R.id.btnPrivacyOptions).visibility =
            if (AdsConsent.isPrivacyOptionsRequired(this)) View.VISIBLE else View.GONE
    }

    /**
     * Android 13+: ask with the system prompt while Android still allows it; once the user has
     * said no twice (or turned notifications off), only App Notification Settings can fix it.
     */
    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            val prefs = FocusState.prefs(this)
            val askedBefore = prefs.getBoolean("REQUESTED_NOTIF_PERMISSION", false)
            if (!askedBefore || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                prefs.edit().putBoolean("REQUESTED_NOTIF_PERMISSION", true).apply()
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        openNotificationSettings()
    }

    private fun openNotificationSettings() {
        Toast.makeText(this, "Turn on notifications for ${getString(R.string.app_name)}", Toast.LENGTH_LONG).show()
        SetupPermissions.openFirst(this, SetupPermissions.notificationIntents(this))
    }

    /** A text button that opens [url] in the browser; hidden if the URL is blank. */
    private fun bindLink(buttonId: Int, url: String) {
        findViewById<View>(buttonId).apply {
            visibility = if (url.isBlank()) View.GONE else View.VISIBLE
            setOnClickListener {
                SetupPermissions.openFirst(this@SettingsActivity, listOf(Intent(Intent.ACTION_VIEW, Uri.parse(url))))
            }
        }
    }

    private fun hint() {
        Toast.makeText(this, getString(R.string.setup_find_app_hint, getString(R.string.app_name)), Toast.LENGTH_LONG).show()
    }

    private fun confirm(title: String, message: String, onConfirm: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("OK") { _, _ -> onConfirm() }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
