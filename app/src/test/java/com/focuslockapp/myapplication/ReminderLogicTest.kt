package com.focuslockapp.myapplication

import com.focuslockapp.myapplication.ReminderLogic.Decision
import com.focuslockapp.myapplication.TestTime.LAGOS
import com.focuslockapp.myapplication.TestTime.at
import com.focuslockapp.myapplication.TestTime.hm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ReminderLogicTest {

    @Test fun nextReminder_isTodayOrTomorrowAtTheChosenTime() {
        assertEquals(at(LAGOS, 2026, 12, 16, 9, 0), ReminderLogic.nextReminderMillis(hm(9), at(LAGOS, 2026, 12, 16, 7, 0), LAGOS))
        assertEquals(at(LAGOS, 2026, 12, 17, 9, 0), ReminderLogic.nextReminderMillis(hm(9), at(LAGOS, 2026, 12, 16, 9, 0), LAGOS))
        assertEquals(at(LAGOS, 2026, 12, 17, 20, 30), ReminderLogic.nextReminderMillis(hm(20, 30), at(LAGOS, 2026, 12, 16, 21, 0), LAGOS))
    }

    @Test fun sendWindow_allowsLateRunsButNotNightNags() {
        val nine = hm(9)
        assertTrue(ReminderLogic.isWithinSendWindow(nine, at(LAGOS, 2026, 12, 16, 9, 0), LAGOS))
        // Deep Doze can delay the worker 3–5 hours: still send. LATE_GRACE_MINUTES = 6 h.
        assertTrue(ReminderLogic.isWithinSendWindow(nine, at(LAGOS, 2026, 12, 16, 14, 0), LAGOS))
        assertTrue(ReminderLogic.isWithinSendWindow(nine, at(LAGOS, 2026, 12, 16, 15, 0), LAGOS))
        assertFalse(ReminderLogic.isWithinSendWindow(nine, at(LAGOS, 2026, 12, 16, 15, 1), LAGOS))
        assertFalse(ReminderLogic.isWithinSendWindow(nine, at(LAGOS, 2026, 12, 16, 23, 0), LAGOS))
        assertTrue(ReminderLogic.isWithinSendWindow(nine, at(LAGOS, 2026, 12, 16, 8, 50), LAGOS))
        assertFalse(ReminderLogic.isWithinSendWindow(nine, at(LAGOS, 2026, 12, 16, 8, 30), LAGOS))
    }

    @Test fun sendWindow_reminderNearMidnight() {
        assertTrue(ReminderLogic.isWithinSendWindow(hm(23, 30), at(LAGOS, 2026, 12, 17, 1, 0), LAGOS))
        assertTrue(ReminderLogic.isWithinSendWindow(hm(23, 30), at(LAGOS, 2026, 12, 17, 5, 30), LAGOS))
        assertFalse(ReminderLogic.isWithinSendWindow(hm(23, 30), at(LAGOS, 2026, 12, 17, 5, 31), LAGOS))
    }

    @Test fun decide_neverTwiceADay() {
        assertEquals(Decision.SKIP_ALREADY_SENT, ReminderLogic.decide("2026-12-16", "2026-12-16", false, 0, true))
        assertEquals(Decision.SKIP_ALREADY_SENT, ReminderLogic.decide("2026-12-16", "2026-12-16", true, 5, true))
    }

    @Test fun decide_nagsWhenNotFocusedYet() {
        assertEquals(Decision.NAG, ReminderLogic.decide("2026-12-15", "2026-12-16", false, 0, true))
        assertEquals(Decision.NAG, ReminderLogic.decide(null, "2026-12-16", false, 0, true))
    }

    @Test fun decide_celebratesAStreakInsteadOfNagging() {
        assertEquals(Decision.CELEBRATE, ReminderLogic.decide(null, "2026-12-16", true, 3, true))
        assertEquals(Decision.SKIP_FOCUSED, ReminderLogic.decide(null, "2026-12-16", true, 1, true))
    }

    @Test fun decide_skipsOutsideTheSendWindow() {
        assertEquals(Decision.SKIP_OUTSIDE_WINDOW, ReminderLogic.decide(null, "2026-12-16", false, 0, false))
    }

    @Test fun notificationId_isDifferentEachDay() {
        assertEquals(20261216, ReminderLogic.notificationIdForDay("2026-12-16"))
        assertNotEquals(ReminderLogic.notificationIdForDay("2026-12-16"), ReminderLogic.notificationIdForDay("2026-12-17"))
    }

    @Test fun quotePicker_neverRepeatsARecentQuote() {
        val size = ReminderLogic.quotes("omaLOCK").size
        val random = Random(42)
        var recent = emptyList<Int>()
        repeat(500) {
            val picked = ReminderLogic.pickQuoteIndex(size, recent, random)
            assertTrue(picked in 0 until size)
            assertFalse("repeated $picked within $recent", picked in recent)
            recent = ReminderLogic.updatedRecent(recent, picked, size)
            assertTrue(recent.size <= ReminderLogic.recentWindow(size))
        }
    }

    @Test fun quotePicker_tinyPoolsStillWork() {
        assertEquals(0, ReminderLogic.pickQuoteIndex(1, listOf(0)))
        val two = ReminderLogic.pickQuoteIndex(2, listOf(0, 1))
        assertTrue(two in 0..1)
    }

    @Test fun recentQuotes_roundTripThroughPrefsString() {
        val recent = listOf(3, 14, 0)
        assertEquals(recent, ReminderLogic.decodeRecent(ReminderLogic.encodeRecent(recent)))
        assertEquals(emptyList<Int>(), ReminderLogic.decodeRecent(null))
        assertEquals(listOf(1, 2), ReminderLogic.decodeRecent("1,x,2,"))
    }

    @Test fun quotes_areRebrandedAndUnique() {
        val quotes = ReminderLogic.quotes("omaLOCK")
        assertTrue(quotes.size >= 15)
        assertEquals(quotes.size, quotes.toSet().size)
        assertTrue(quotes.any { "omaLOCK" in it })
        assertTrue(quotes.none { "Focus Lock" in it })
    }
}
