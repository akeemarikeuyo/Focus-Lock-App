package com.focuslockapp.myapplication

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * Permission checks and the Settings screens that grant them.
 *
 * Required for blocking: usage access + display over other apps (asked on the first lock).
 * Reliability (asked in context, and listed in Settings → Reliability check): exact alarms,
 * unrestricted battery, notifications.
 */
object SetupPermissions {

    /** Lets omaLOCK see which app is in front. */
    fun hasUsageAccess(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /** Lets omaLOCK show the block screen over other apps. */
    fun hasOverlay(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun isReady(context: Context) = hasUsageAccess(context) && hasOverlay(context)

    fun doneCount(context: Context) = listOf(hasUsageAccess(context), hasOverlay(context)).count { it }

    /** "Alarms & reminders" (Android 12+); always true before that. */
    fun hasExactAlarms(context: Context) = FocusState.canSleepBetweenWindows(context)

    fun hasUnrestrictedBattery(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun hasNotifications(context: Context) = ReminderNotifier.canNotify(context)

    // ------------------------------------------------------------------ settings intents

    fun usageAccessIntents(context: Context) = listOf(
        // Many phones jump straight to our entry with the package URI; fall back to the list.
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).setData(packageUri(context)),
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
    )

    fun overlayIntents(context: Context) = listOf(
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).setData(packageUri(context)),
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
    )

    fun exactAlarmIntents(context: Context): List<Intent> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).setData(packageUri(context)), appDetails(context))
        } else listOf(appDetails(context))

    /**
     * Play policy prefers sending users to the setting over requesting the exemption directly.
     * App info → Battery → Unrestricted is the most reliable path across phone makers.
     */
    fun batteryIntents(context: Context) = listOf(
        appDetails(context),
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
    )

    fun notificationIntents(context: Context): List<Intent> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            listOf(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                appDetails(context),
            )
        } else listOf(appDetails(context))

    private fun appDetails(context: Context) =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(packageUri(context))

    private fun packageUri(context: Context) = Uri.parse("package:${context.packageName}")

    /** Opens the first intent that resolves. Returns false if none did. */
    fun openFirst(context: Context, intents: List<Intent>): Boolean {
        for (intent in intents) {
            try {
                context.startActivity(intent)
                return true
            } catch (e: Exception) {
                // Try the next one.
            }
        }
        return false
    }
}
