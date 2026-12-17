package com.focuslockapp.myapplication

/**
 * Which Gemini model the coach uses, and how. Values come from Firebase Remote Config
 * (see [CoachRemoteConfig]) so a slow or retired model can be swapped from the console
 * without a Play update. Pure Kotlin so the validation rules are unit tested.
 */
object CoachModelConfig {

    // Remote Config parameter keys. Create them in Firebase console → Remote Config.
    const val KEY_MODEL = "coach_model"
    const val KEY_THINKING_LEVEL = "coach_thinking_level"
    const val KEY_TIMEOUT_MS = "coach_timeout_ms"

    // Built-in defaults: used before the first fetch, offline, or when a console value is invalid.
    // Measured on device, Dec 2026: gemini-3.5-flash-lite + MINIMAL answers in ~2-5 s and calls the
    // scheduling tool correctly (gemini-3.5-flash timed out at 30 s+, gemini-3.8-flash errored or hung).
    const val DEFAULT_MODEL = "gemini-3.5-flash-lite"
    const val DEFAULT_THINKING_LEVEL = "MINIMAL"
    const val DEFAULT_TIMEOUT_MS = 20_000L

    const val MIN_TIMEOUT_MS = 5_000L
    const val MAX_TIMEOUT_MS = 60_000L

    val THINKING_LEVELS = setOf("MINIMAL", "LOW", "MEDIUM", "HIGH")

    /** Model names look like "gemini-3.5-flash-lite" or "gemini-4-hydrogen". */
    private val MODEL_NAME = Regex("^gemini-[a-z0-9][a-z0-9.\\-]{0,62}$")

    data class Settings(val model: String, val thinkingLevel: String, val timeoutMs: Long)

    val DEFAULTS = Settings(DEFAULT_MODEL, DEFAULT_THINKING_LEVEL, DEFAULT_TIMEOUT_MS)

    /** In-app defaults handed to Remote Config. */
    val REMOTE_DEFAULTS: Map<String, Any> = mapOf(
        KEY_MODEL to DEFAULT_MODEL,
        KEY_THINKING_LEVEL to DEFAULT_THINKING_LEVEL,
        KEY_TIMEOUT_MS to DEFAULT_TIMEOUT_MS,
    )

    /**
     * Turns raw console values into safe settings: a malformed model name or unknown thinking level
     * falls back to the default (each value on its own), and the timeout is kept within 5-60 s.
     */
    fun sanitize(model: String?, thinkingLevel: String?, timeoutMs: Long?): Settings {
        val m = model?.trim()?.lowercase().takeIf { it != null && MODEL_NAME.matches(it) } ?: DEFAULT_MODEL
        val t = thinkingLevel?.trim()?.uppercase().takeIf { it in THINKING_LEVELS } ?: DEFAULT_THINKING_LEVEL
        val ms = timeoutMs?.takeIf { it > 0 }?.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS) ?: DEFAULT_TIMEOUT_MS
        return Settings(m, t, ms)
    }
}
