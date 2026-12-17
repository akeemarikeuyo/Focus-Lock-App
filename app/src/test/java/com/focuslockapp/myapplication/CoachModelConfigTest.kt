package com.focuslockapp.myapplication

import com.focuslockapp.myapplication.CoachModelConfig.DEFAULTS
import com.focuslockapp.myapplication.CoachModelConfig.DEFAULT_MODEL
import com.focuslockapp.myapplication.CoachModelConfig.DEFAULT_THINKING_LEVEL
import com.focuslockapp.myapplication.CoachModelConfig.DEFAULT_TIMEOUT_MS
import com.focuslockapp.myapplication.CoachModelConfig.sanitize
import org.junit.Assert.assertEquals
import org.junit.Test

class CoachModelConfigTest {

    @Test
    fun missingValuesGiveDefaults() {
        assertEquals(DEFAULTS, sanitize(null, null, null))
        assertEquals(DEFAULTS, sanitize("", "", 0))
    }

    @Test
    fun builtInDefaultsAreTheMeasuredFastModel() {
        assertEquals("gemini-3.5-flash-lite", DEFAULT_MODEL)
        assertEquals("MINIMAL", DEFAULT_THINKING_LEVEL)
        assertEquals(20_000L, DEFAULT_TIMEOUT_MS)
    }

    @Test
    fun validConsoleValuesAreUsed() {
        val s = sanitize("gemini-4-hydrogen", "low", 30_000)
        assertEquals(CoachModelConfig.Settings("gemini-4-hydrogen", "LOW", 30_000), s)
    }

    @Test
    fun modelNameIsTrimmedAndLowercased() {
        assertEquals("gemini-3.8-flash", sanitize("  Gemini-3.8-Flash ", null, null).model)
    }

    @Test
    fun badModelNamesFallBackToDefault() {
        for (bad in listOf("gpt-5", "gemini", "gemini-", "gemini 3 flash", "models/gemini-3.5-flash", "gemini-3.5-flash?x=1")) {
            assertEquals(bad, DEFAULT_MODEL, sanitize(bad, "HIGH", 10_000).model)
        }
    }

    @Test
    fun unknownThinkingLevelFallsBackButKeepsOtherValues() {
        val s = sanitize("gemini-3.8-flash", "turbo", 10_000)
        assertEquals(CoachModelConfig.Settings("gemini-3.8-flash", DEFAULT_THINKING_LEVEL, 10_000), s)
    }

    @Test
    fun timeoutIsClampedToFiveToSixtySeconds() {
        assertEquals(5_000L, sanitize(null, null, 100).timeoutMs)
        assertEquals(60_000L, sanitize(null, null, 600_000).timeoutMs)
        assertEquals(DEFAULT_TIMEOUT_MS, sanitize(null, null, -1).timeoutMs)
    }
}
