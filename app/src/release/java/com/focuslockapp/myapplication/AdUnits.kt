package com.focuslockapp.myapplication

/**
 * Release builds: AdMob rewarded units. An empty string means no ad is requested and the user
 * gets what they asked for without one (never trap the user).
 */
object AdUnits {
    /** "Limit unlock" (created 23 Dec 2026): "I need more time" on the daily-limit screen. */
    const val REWARDED_LIMIT_UNLOCK = "ca-app-pub-4473657267431851/2788583190"

    /**
     * Stopping a lock early (replaces the "Focus_Stop_Button" interstitial in 2.1.0).
     * TODO(2.1.0): create a Rewarded unit "Stop lock early" in AdMob and use its id here, so the
     * two placements report separately. Until then it shares the Limit unlock unit.
     */
    const val REWARDED_STOP_EARLY = REWARDED_LIMIT_UNLOCK
}
