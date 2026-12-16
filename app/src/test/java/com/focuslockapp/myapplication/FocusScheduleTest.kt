package com.focuslockapp.myapplication

import com.focuslockapp.myapplication.TestTime.LAGOS
import com.focuslockapp.myapplication.TestTime.NEW_YORK
import com.focuslockapp.myapplication.TestTime.at
import com.focuslockapp.myapplication.TestTime.fields
import com.focuslockapp.myapplication.TestTime.hm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusScheduleTest {

    private val nineToFive = hm(9) to hm(17)
    private val overnight = hm(22) to hm(7)

    // ------------------------------------------------------------------ same-day windows

    @Test fun sameDayWindow_insideAndOutside() {
        val (s, e) = nineToFive
        assertTrue(FocusSchedule.windowContainsMinute(s, e, hm(9)))
        assertTrue(FocusSchedule.windowContainsMinute(s, e, hm(12, 30)))
        assertTrue(FocusSchedule.windowContainsMinute(s, e, hm(16, 59)))
        assertFalse(FocusSchedule.windowContainsMinute(s, e, hm(17)))   // end is exclusive
        assertFalse(FocusSchedule.windowContainsMinute(s, e, hm(8, 59)))
        assertFalse(FocusSchedule.windowContainsMinute(s, e, hm(23)))
    }

    @Test fun sameDayWindow_dailyCheckAtRealTimes() {
        val (s, e) = nineToFive
        assertTrue(FocusSchedule.isInDailyWindow(s, e, at(LAGOS, 2026, 12, 16, 9, 0), LAGOS))
        assertTrue(FocusSchedule.isInDailyWindow(s, e, at(LAGOS, 2026, 12, 16, 16, 59, 59), LAGOS))
        assertFalse(FocusSchedule.isInDailyWindow(s, e, at(LAGOS, 2026, 12, 16, 17, 0), LAGOS))
        assertFalse(FocusSchedule.isInDailyWindow(s, e, at(LAGOS, 2026, 12, 16, 7, 0), LAGOS))
    }

    // ------------------------------------------------------------------ overnight windows

    @Test fun overnightWindow_crossesMidnight() {
        val (s, e) = overnight
        assertTrue(FocusSchedule.isOvernight(s, e))
        assertTrue(FocusSchedule.windowContainsMinute(s, e, hm(22)))
        assertTrue(FocusSchedule.windowContainsMinute(s, e, hm(23, 59)))
        assertTrue(FocusSchedule.windowContainsMinute(s, e, hm(0)))
        assertTrue(FocusSchedule.windowContainsMinute(s, e, hm(6, 59)))
        assertFalse(FocusSchedule.windowContainsMinute(s, e, hm(7)))
        assertFalse(FocusSchedule.windowContainsMinute(s, e, hm(12)))
        assertFalse(FocusSchedule.windowContainsMinute(s, e, hm(21, 59)))
    }

    @Test fun alwaysOnWindow_coversEveryMinute() {
        assertTrue(FocusSchedule.isAlwaysOn(hm(0), hm(0)))
        for (minute in listOf(0, 1, 600, 1439)) assertTrue(FocusSchedule.windowContainsMinute(hm(8), hm(8), minute))
    }

    // ------------------------------------------------------------------ Repeat Daily over many days

    @Test fun repeatDaily_keepsWorkingForTwoWeeks() {
        val (s, e) = nineToFive
        for (day in 1..14) {
            assertTrue("day $day 10:00", FocusSchedule.isInDailyWindow(s, e, at(LAGOS, 2026, 12, day, 10, 0), LAGOS))
            assertFalse("day $day 18:00", FocusSchedule.isInDailyWindow(s, e, at(LAGOS, 2026, 12, day, 18, 0), LAGOS))
            // After the window ends, the next wake is the following morning — never "nothing".
            val afterEnd = at(LAGOS, 2026, 12, day, 17, 0)
            val next = FocusSchedule.nextDailyStart(s, afterEnd, LAGOS)
            assertEquals(at(LAGOS, 2026, 12, day + 1, 9, 0), next)
        }
    }

    @Test fun repeatDaily_overnightAcrossMonthAndYearEnd() {
        val (s, e) = overnight
        assertTrue(FocusSchedule.isInDailyWindow(s, e, at(LAGOS, 2026, 12, 31, 23, 30), LAGOS))
        assertTrue(FocusSchedule.isInDailyWindow(s, e, at(LAGOS, 2027, 1, 1, 3, 0), LAGOS))
        assertFalse(FocusSchedule.isInDailyWindow(s, e, at(LAGOS, 2027, 1, 1, 8, 0), LAGOS))
        assertEquals(at(LAGOS, 2027, 1, 1, 22, 0), FocusSchedule.nextDailyStart(s, at(LAGOS, 2027, 1, 1, 8, 0), LAGOS))
    }

    @Test fun nextDailyStart_todayTomorrowAndExactlyAtStart() {
        val nine = hm(9)
        assertEquals(at(LAGOS, 2026, 12, 16, 9, 0), FocusSchedule.nextDailyStart(nine, at(LAGOS, 2026, 12, 16, 8, 0), LAGOS))
        assertEquals(at(LAGOS, 2026, 12, 17, 9, 0), FocusSchedule.nextDailyStart(nine, at(LAGOS, 2026, 12, 16, 9, 0), LAGOS))
        assertEquals(at(LAGOS, 2026, 12, 17, 9, 0), FocusSchedule.nextDailyStart(nine, at(LAGOS, 2026, 12, 16, 12, 0), LAGOS))
    }

    @Test fun nextDailyStart_staysAtLocalTimeAcrossDst() {
        // US clocks spring forward on Sun 8 Mar 2026 (that day is 23 hours long).
        val next = FocusSchedule.nextDailyStart(hm(9), at(NEW_YORK, 2026, 3, 7, 10, 0), NEW_YORK)
        assertEquals(listOf(2026, 3, 8, 9, 0), fields(NEW_YORK, next))
        val after = FocusSchedule.nextDailyStart(hm(9), at(NEW_YORK, 2026, 3, 8, 10, 0), NEW_YORK)
        assertEquals(listOf(2026, 3, 9, 9, 0), fields(NEW_YORK, after))
    }

    // ------------------------------------------------------------------ early wake alarm tolerance

    @Test fun earlyAlarm_withinToleranceCountsAsStarted() {
        val (s, e) = nineToFive
        val early = at(LAGOS, 2026, 12, 16, 9, 0) - 3_000 // alarm delivered 3 s early
        assertTrue(FocusSchedule.isInDailyWindow(s, e, early, LAGOS))
        val tooEarly = at(LAGOS, 2026, 12, 16, 9, 0) - 60_000
        assertFalse(FocusSchedule.isInDailyWindow(s, e, tooEarly, LAGOS))
    }

    @Test fun earlyAlarm_toleranceDoesNotExtendTheEnd() {
        val (s, e) = nineToFive
        assertFalse(FocusSchedule.isInDailyWindow(s, e, at(LAGOS, 2026, 12, 16, 17, 0), LAGOS))
        assertFalse(FocusSchedule.isInDailyWindow(s, e, at(LAGOS, 2026, 12, 16, 17, 0) + 2_000, LAGOS))
    }

    @Test fun wakeAlarm_setJustAfterTheStart() {
        val now = at(LAGOS, 2026, 12, 16, 18, 0)
        val start = at(LAGOS, 2026, 12, 17, 9, 0)
        assertEquals(start + FocusSchedule.WAKE_DELAY_MS, FocusSchedule.nextWakeMillis(listOf(start), now))
        // Woken at start + delay, we are inside the window.
        assertTrue(FocusSchedule.isInDailyWindow(nineToFive.first, nineToFive.second, start + FocusSchedule.WAKE_DELAY_MS, LAGOS))
    }

    @Test fun wakeAlarm_picksEarliestFutureStartOrNothing() {
        val now = 1_000_000L
        assertEquals(1_500_000L + FocusSchedule.WAKE_DELAY_MS, FocusSchedule.nextWakeMillis(listOf(2_000_000L, 1_500_000L, 500_000L), now))
        assertNull(FocusSchedule.nextWakeMillis(listOf(500_000L, now), now))
        assertNull(FocusSchedule.nextWakeMillis(emptyList(), now))
    }

    // ------------------------------------------------------------------ one-off sessions

    @Test fun oneOff_setInTheEveningForTomorrowMorning_isNotSwitchedOff() {
        // The 1.6.x bug: 9-17 set at 18:00 was "finished" immediately.
        val (s, e) = nineToFive
        val activatedAt = at(LAGOS, 2026, 12, 16, 18, 0)
        val window = FocusSchedule.oneOffWindow(s, e, activatedAt, LAGOS)
        assertEquals(at(LAGOS, 2026, 12, 17, 9, 0), window.startMillis)
        assertEquals(at(LAGOS, 2026, 12, 17, 17, 0), window.endMillis)
        assertFalse(FocusSchedule.isOneOffFinished(window, activatedAt))
        assertFalse(FocusSchedule.isInOneOffWindow(window, activatedAt))
        // Overnight it's still pending; tomorrow at 10 it blocks; at 17:00 it's over for good.
        assertFalse(FocusSchedule.isOneOffFinished(window, at(LAGOS, 2026, 12, 17, 3, 0)))
        assertTrue(FocusSchedule.isInOneOffWindow(window, at(LAGOS, 2026, 12, 17, 10, 0)))
        assertTrue(FocusSchedule.isOneOffFinished(window, at(LAGOS, 2026, 12, 17, 17, 0)))
        assertFalse(FocusSchedule.isInOneOffWindow(window, at(LAGOS, 2026, 12, 18, 10, 0)))
    }

    @Test fun oneOff_setBeforeTheWindowToday() {
        val (s, e) = nineToFive
        val window = FocusSchedule.oneOffWindow(s, e, at(LAGOS, 2026, 12, 16, 7, 0), LAGOS)
        assertEquals(at(LAGOS, 2026, 12, 16, 9, 0), window.startMillis)
        assertEquals(at(LAGOS, 2026, 12, 16, 17, 0), window.endMillis)
    }

    @Test fun oneOff_setDuringTheWindow_blocksNowUntilTheEnd() {
        val (s, e) = nineToFive
        val now = at(LAGOS, 2026, 12, 16, 13, 0)
        val window = FocusSchedule.oneOffWindow(s, e, now, LAGOS)
        assertTrue(FocusSchedule.isInOneOffWindow(window, now))
        assertEquals(at(LAGOS, 2026, 12, 16, 17, 0), window.endMillis)
    }

    @Test fun oneOff_overnight_setInTheEvening() {
        val (s, e) = overnight
        val window = FocusSchedule.oneOffWindow(s, e, at(LAGOS, 2026, 12, 16, 23, 0), LAGOS)
        assertEquals(at(LAGOS, 2026, 12, 16, 22, 0), window.startMillis)
        assertEquals(at(LAGOS, 2026, 12, 17, 7, 0), window.endMillis)
    }

    @Test fun oneOff_overnight_setAfterMidnight_usesLastNightsWindow() {
        val (s, e) = overnight
        val now = at(LAGOS, 2026, 12, 17, 1, 0)
        val window = FocusSchedule.oneOffWindow(s, e, now, LAGOS)
        assertEquals(at(LAGOS, 2026, 12, 16, 22, 0), window.startMillis)
        assertEquals(at(LAGOS, 2026, 12, 17, 7, 0), window.endMillis)
        assertTrue(FocusSchedule.isInOneOffWindow(window, now))
    }

    @Test fun oneOff_overnight_setInTheMorning_startsTonight() {
        val (s, e) = overnight
        val window = FocusSchedule.oneOffWindow(s, e, at(LAGOS, 2026, 12, 16, 8, 0), LAGOS)
        assertEquals(at(LAGOS, 2026, 12, 16, 22, 0), window.startMillis)
        assertEquals(at(LAGOS, 2026, 12, 17, 7, 0), window.endMillis)
    }

    @Test fun oneOff_earlyAlarmTolerance() {
        val window = FocusSchedule.Window(at(LAGOS, 2026, 12, 17, 9, 0), at(LAGOS, 2026, 12, 17, 17, 0))
        assertTrue(FocusSchedule.isInOneOffWindow(window, window.startMillis - 4_000))
        assertFalse(FocusSchedule.isInOneOffWindow(window, window.startMillis - 10_000))
    }

    // ------------------------------------------------------------------ sessions saved by 1.6.x

    @Test fun legacyOneOff_rebuildsWindowFromActivationDay() {
        val (s, e) = nineToFive
        val window = FocusSchedule.legacyOneOffWindow(s, e, "2026-12-16", at(LAGOS, 2026, 12, 16, 10, 0), LAGOS)
        assertNotNull(window)
        assertEquals(at(LAGOS, 2026, 12, 16, 9, 0), window!!.startMillis)
        assertEquals(at(LAGOS, 2026, 12, 16, 17, 0), window.endMillis)
        assertTrue(FocusSchedule.isOneOffFinished(window, at(LAGOS, 2026, 12, 17, 10, 0)))
    }

    @Test fun legacyOneOff_overnightStartedTheEveningBefore() {
        val (s, e) = overnight
        val window = FocusSchedule.legacyOneOffWindow(s, e, "2026-12-17", at(LAGOS, 2026, 12, 17, 2, 0), LAGOS)!!
        assertEquals(at(LAGOS, 2026, 12, 16, 22, 0), window.startMillis)
        assertEquals(at(LAGOS, 2026, 12, 17, 7, 0), window.endMillis)
    }

    @Test fun legacyOneOff_badDateIsIgnored() {
        assertNull(FocusSchedule.legacyOneOffWindow(hm(9), hm(17), "not-a-date", 0L, LAGOS))
    }

    // ------------------------------------------------------------------ days and streaks

    @Test fun dayString_offsetsAcrossYearEnd() {
        val newYear = at(LAGOS, 2027, 1, 1, 0, 30)
        assertEquals("2027-01-01", FocusSchedule.dayString(newYear, LAGOS))
        assertEquals("2026-12-31", FocusSchedule.dayString(newYear, LAGOS, -1))
        assertEquals("2027-01-02", FocusSchedule.dayString(newYear, LAGOS, 1))
    }

    @Test fun streak_growsOnConsecutiveDays() {
        assertEquals(1, FocusSchedule.nextStreak(null, 0, "2026-12-16", "2026-12-15"))
        assertEquals(4, FocusSchedule.nextStreak("2026-12-15", 3, "2026-12-16", "2026-12-15"))
    }

    @Test fun streak_sameDayDoesNotDoubleCount() {
        assertEquals(3, FocusSchedule.nextStreak("2026-12-16", 3, "2026-12-16", "2026-12-15"))
    }

    @Test fun streak_resetsAfterAMissedDay() {
        assertEquals(1, FocusSchedule.nextStreak("2026-12-13", 9, "2026-12-16", "2026-12-15"))
    }

    @Test fun displayedStreak_lapsesAfterAFullDayWithoutFocus() {
        assertEquals(5, FocusSchedule.displayedStreak("2026-12-16", 5, "2026-12-16", "2026-12-15"))
        assertEquals(5, FocusSchedule.displayedStreak("2026-12-15", 5, "2026-12-16", "2026-12-15"))
        assertEquals(0, FocusSchedule.displayedStreak("2026-12-14", 5, "2026-12-16", "2026-12-15"))
        assertEquals(0, FocusSchedule.displayedStreak(null, 0, "2026-12-16", "2026-12-15"))
    }
}
