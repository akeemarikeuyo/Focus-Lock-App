package com.focuslockapp.myapplication

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewPromptTest {
    private val day = 24L * 60 * 60 * 1000

    private fun ask(
        focus: Int = 0, under: Int = 0, blocks: Int = 0,
        installed: Long = 10 * day, since: Long? = null, times: Int = 0,
    ) = ReviewPrompt.shouldAsk(focus, under, blocks, installed, since, times)

    @Test fun asksAfterAGoodStreakOnceSettledIn() {
        assertTrue(ask(focus = 3))
        assertTrue(ask(under = 3))
        assertTrue(ask(blocks = 20))
    }

    @Test fun neverAsksWithoutAGoodMoment() = assertFalse(ask(focus = 2, under = 2, blocks = 19))

    @Test fun waitsThreeDaysAfterInstall() = assertFalse(ask(focus = 5, installed = 2 * day))

    @Test fun waitsSixtyDaysBetweenAsks() {
        assertFalse(ask(focus = 5, since = 59 * day))
        assertTrue(ask(focus = 5, since = 60 * day))
    }

    @Test fun stopsAfterThreeAsks() = assertFalse(ask(focus = 5, times = 3))
}
