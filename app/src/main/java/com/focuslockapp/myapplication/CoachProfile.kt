package com.focuslockapp.myapplication

import android.content.Context

/** The coach's memory of the user ("UserPrefs") plus the chat history. */
object CoachProfile {
    private const val PREFS = "UserPrefs"
    private const val KEY_NAME = "USER_NAME"
    private const val KEY_EMAIL = "USER_EMAIL"
    private const val KEY_AWAITING_EMAIL = "AWAITING_OPTIONAL_EMAIL"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun userName(context: Context): String? = prefs(context).getString(KEY_NAME, null)

    fun setUserName(context: Context, name: String) {
        prefs(context).edit().putString(KEY_NAME, name).apply()
    }

    fun setEmail(context: Context, email: String) {
        prefs(context).edit().putString(KEY_EMAIL, email).apply()
    }

    /** The coach just offered email updates; the next message may be an address (or anything else). */
    fun markEmailOffered(context: Context) {
        prefs(context).edit().putBoolean(KEY_AWAITING_EMAIL, true).apply()
    }

    fun isAwaitingEmail(context: Context) = prefs(context).getBoolean(KEY_AWAITING_EMAIL, false)

    fun clearEmailOffer(context: Context) {
        prefs(context).edit().remove(KEY_AWAITING_EMAIL).apply()
    }

    /** Forget name and email (the coach starts over). */
    fun reset(context: Context) {
        prefs(context).edit().clear().apply()
    }

    fun clearChat(context: Context) = ChatHistory.clear(context)
}
