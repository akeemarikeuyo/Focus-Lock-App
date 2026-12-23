package com.focuslockapp.myapplication

import android.content.Context
import java.util.TimeZone

/**
 * Strict mode, two switches in Settings so people pick what they want:
 * - [Kind.LIMITS]: no "I need more time" when a daily limit runs out.
 * - [Kind.LOCKS]: no "Stop Lock" while a lock is blocking.
 * Turning one on applies at once; turning it off only takes effect the next day, so it can't be
 * switched off in a weak moment.
 *
 * Exception: an "always on until stopped" lock (start time == end time) can still be stopped,
 * otherwise it could never end.
 */
object StrictMode {

    enum class Kind(val keyOn: String, val keyOffFrom: String) {
        LIMITS("LIMITS_STRICT", "LIMITS_STRICT_OFF_FROM"),
        LOCKS("LOCKS_STRICT", "LOCKS_STRICT_OFF_FROM"),
    }

    private fun today() = AppLimits.today(System.currentTimeMillis(), TimeZone.getDefault())
    private fun tomorrow() = AppLimits.tomorrow(System.currentTimeMillis(), TimeZone.getDefault())

    fun isOn(context: Context, kind: Kind): Boolean {
        val p = FocusState.prefs(context)
        return AppLimits.isStrict(p.getBoolean(kind.keyOn, false), p.getString(kind.keyOffFrom, null), today())
    }

    /** True while it is still on today but will be off from tomorrow. */
    fun isTurningOff(context: Context, kind: Kind): Boolean =
        isOn(context, kind) && FocusState.prefs(context).getString(kind.keyOffFrom, null) != null

    fun set(context: Context, kind: Kind, on: Boolean) {
        val edit = FocusState.prefs(context).edit()
        when {
            on -> edit.putBoolean(kind.keyOn, true).remove(kind.keyOffFrom)
            isOn(context, kind) -> edit.putString(kind.keyOffFrom, tomorrow())
            else -> edit.putBoolean(kind.keyOn, false).remove(kind.keyOffFrom)
        }
        edit.apply()
    }

    /** Stop Lock is refused right now: lock Strict mode on and a (time-bound) lock is blocking. */
    fun blocksStopNow(context: Context): Boolean {
        if (!isOn(context, Kind.LOCKS) || !FocusState.isBlockingNow(context)) return false
        if (FocusState.isAiLockActive(context)) return true
        // Manual lock only: "always on until stopped" stays stoppable.
        return !FocusSchedule.isAlwaysOn(FocusState.startMinute(context), FocusState.endMinute(context))
    }
}
