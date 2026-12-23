package com.focuslockapp.myapplication

import com.focuslockapp.myapplication.LimitHistory.Day
import org.junit.Assert.assertEquals
import org.junit.Test

class LimitHistoryTest {

    private fun good(d: String, used: Int = 20, baseline: Int = 0) = Day(d, used, 40, baseline, false, 2, 0, true)
    private fun bad(d: String) = Day(d, 45, 40, 0, true, 5, 1, true)
    private fun noLimits(d: String) = Day(d, 0, 0, 0, false, 1, 0, false)

    // yesterday first
    private val before = listOf("2026-12-22", "2026-12-21", "2026-12-20", "2026-12-19", "2026-12-18")

    @Test fun streak_countsGoodDaysEndingYesterday() {
        val h = listOf(bad("2026-12-19"), good("2026-12-20"), good("2026-12-21"), good("2026-12-22"))
        assertEquals(3, LimitHistory.underLimitStreak(h, before, todayRanOut = false))
    }

    @Test fun streak_runningOutTodayResetsIt() {
        val h = listOf(good("2026-12-21"), good("2026-12-22"))
        assertEquals(0, LimitHistory.underLimitStreak(h, before, todayRanOut = true))
    }

    @Test fun streak_missingDayOrDayWithoutLimitsBreaksIt() {
        assertEquals(1, LimitHistory.underLimitStreak(listOf(good("2026-12-22"), good("2026-12-20")), before, false))
        assertEquals(0, LimitHistory.underLimitStreak(listOf(noLimits("2026-12-22"), good("2026-12-21")), before, false))
        assertEquals(0, LimitHistory.underLimitStreak(emptyList(), before, false))
    }

    @Test fun week_totalsAndTimeSaved() {
        val days = listOf("2026-12-17", "2026-12-18", "2026-12-19", "2026-12-20", "2026-12-21", "2026-12-22", "2026-12-23")
        val history = listOf(
            good("2026-12-20", used = 30, baseline = 90),   // saved 60
            bad("2026-12-21"),                              // no baseline: nothing claimed
            good("2026-12-22", used = 100, baseline = 90),  // over the usual: 0, never negative
        )
        val today = good("2026-12-23", used = 10, baseline = 90) // saved 80 so far
        val w = LimitHistory.week(history, days, today)
        assertEquals(7, w.days.size)
        assertEquals(30 + 45 + 100 + 10, w.usedMin)
        assertEquals(140, w.savedMin)
        assertEquals(3, w.daysUnder)
        assertEquals(4, w.daysWithLimits)
        assertEquals(2 + 5 + 2 + 2, w.blocks)
        assertEquals(1, w.unlocks)
        assertEquals("2026-12-23", w.days.last().day)
    }

    @Test fun record_replacesSameDayAndKeepsTheNewest() {
        var h = emptyList<Day>()
        for (i in 1..70) h = LimitHistory.record(h, good("2026-%02d-%02d".format(1 + (i - 1) / 28, 1 + (i - 1) % 28)))
        assertEquals(LimitHistory.KEEP_DAYS, h.size)
        h = LimitHistory.record(h, bad(h.last().day))
        assertEquals(LimitHistory.KEEP_DAYS, h.size)
        assertEquals(true, h.last().ranOut)
    }

    @Test fun dailyAverage_overTheDaysActuallyCovered() {
        assertEquals(60, LimitHistory.dailyAverageMin(7 * 60 * 60_000L, 7 * LimitHistory.DAY_MS))
        assertEquals(120, LimitHistory.dailyAverageMin(120 * 60_000L, 2 * 60 * 60_000L)) // under a day counts as one
    }

    @Test fun json_roundTrips() {
        val h = listOf(good("2026-12-22", 20, 90), bad("2026-12-23"), noLimits("2026-12-24"))
        assertEquals(h, LimitHistory.fromJson(LimitHistory.toJson(h)))
        assertEquals(emptyList<Day>(), LimitHistory.fromJson("{oops"))
        val b = mapOf("com.instagram.android" to 75, "com.zhiliaoapp.musically" to 120)
        assertEquals(b, LimitHistory.baselinesFromJson(LimitHistory.baselinesToJson(b)))
    }

    @Test
    fun proratedBaseline_comparesOnlyTheElapsedShareOfTheDay() {
        val day = LimitHistory.DAY_MS
        assertEquals(0, LimitHistory.proratedBaseline(240, 0, 0))
        assertEquals(60, LimitHistory.proratedBaseline(240, 0, day / 4))
        assertEquals(240, LimitHistory.proratedBaseline(240, 0, day))
        assertEquals(240, LimitHistory.proratedBaseline(240, 0, 2 * day))
        assertEquals(1, LimitHistory.proratedBaseline(234, 0, 12 * 60_000L)) // limit made 12 min ago
    }
}
