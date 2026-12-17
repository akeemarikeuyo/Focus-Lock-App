package com.focuslockapp.myapplication

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.remoteconfig.remoteConfig
import com.google.firebase.remoteconfig.remoteConfigSettings

/**
 * Firebase Remote Config for the coach's model settings ([CoachModelConfig]).
 * Fetched once per app start in the background; the coach reads the active values per request,
 * so a console change reaches users within about an hour (a minute on debug builds).
 */
object CoachRemoteConfig {

    fun init(debugBuild: Boolean) {
        try {
            val rc = Firebase.remoteConfig
            rc.setConfigSettingsAsync(
                remoteConfigSettings { minimumFetchIntervalInSeconds = if (debugBuild) 60 else 3600 }
            )
            rc.setDefaultsAsync(CoachModelConfig.REMOTE_DEFAULTS)
            rc.fetchAndActivate()
                .addOnSuccessListener { Log.d(TAG, "Remote Config active: ${current()}") }
                .addOnFailureListener { Log.w(TAG, "Remote Config fetch failed; using last or default values", it) }
        } catch (e: Exception) {
            Log.w(TAG, "Remote Config unavailable; coach uses built-in defaults", e)
        }
    }

    /** The coach settings to use now: active console values, validated, else built-in defaults. */
    fun current(): CoachModelConfig.Settings = try {
        val rc = Firebase.remoteConfig
        CoachModelConfig.sanitize(
            rc.getString(CoachModelConfig.KEY_MODEL),
            rc.getString(CoachModelConfig.KEY_THINKING_LEVEL),
            rc.getLong(CoachModelConfig.KEY_TIMEOUT_MS),
        )
    } catch (e: Exception) {
        CoachModelConfig.DEFAULTS
    }

    private const val TAG = "CoachRemoteConfig"
}
