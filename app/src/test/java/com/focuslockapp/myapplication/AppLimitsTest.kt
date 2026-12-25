package com.focuslockapp.myapplication

import com.focuslockapp.myapplication.AppLimits.ACTIVITY_PAUSED
import com.focuslockapp.myapplication.AppLimits.ACTIVITY_RESUMED
import com.focuslockapp.myapplication.AppLimits.ACTIVITY_STOPPED
import com.focuslockapp.myapplication.AppLimits.Event
import com.focuslockapp.myapplication.AppLimits.SCREEN_NON_INTERACTIVE
import com.focuslockapp.myapplication.TestTime.LAGOS
import com.focuslockapp.myapplication.TestTime.NEW_YORK
import com.focuslockapp.myapplication.TestTime.at
import com.focuslockapp.myapplication.TestTime.fields
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLimitsTest {

    private val min = 60_000L
    private val tiktok = "com.zhiliaoapp.musically"
    private val insta = "com.instagram.android"
    private val socials = AppLimits.Limit("s", "Socials", setOf(tiktok, insta), 40)

    private fun resumed(pkg: String, t: Long, cls: String = "Main") = Event(pkg, cls, t, ACTIVITY_RESUMED)
    private fun paused(pkg: String, t: Long, cls: String = "Main") = Event(pkg, cls, t, ACTIVITY_PAUSED)

    // ------------------------------------------------------------------ usage from events

    @Test fun usage_sumsForegroundIntervals() {
        val events = listOf(
            resumed(tiktok, 0), paused(tiktok, 10 * min),
            resumed(insta, 20 * min), paused(insta, 25 * min),
            resumed(tiktok, 30 * min), paused(tiktok, 33 * min),
        )
        val by = AppLimits.foregroundByPackage(events, 0, 60 * min)
        assertEquals(13 * min, by[tiktok])
        assertEquals(5 * min, by[insta])
        assertEquals(18 * min, AppLimits.usedMs(socials, by))
    }

    @Test fun usage_openIntervalCountsUpToNow() {
        val by = AppLimits.foregroundByPackage(listOf(resumed(tiktok, 50 * min)), 0, 57 * min)
        assertEquals(7 * min, by[tiktok])
    }

    @Test fun usage_appOpenBeforeMidnightCountsFromMidnight() {
        val midnight = 100 * min
        val by = AppLimits.foregroundByPackage(listOf(resumed(tiktok, midnight - 10 * min), paused(tiktok, midnight + 5 * min)), midnight, midnight + 60 * min)
        assertEquals(5 * min, by[tiktok])
    }

    @Test fun usage_switchingAppsEndsThePreviousOne() {
        // Some phones log the next app's resume before the previous app's pause.
        val events = listOf(resumed(tiktok, 0), resumed("com.android.chrome", 4 * min), paused(tiktok, 4 * min + 100))
        assertEquals(4 * min, AppLimits.foregroundByPackage(events, 0, 60 * min)[tiktok])
    }

    @Test fun usage_activityChangeInsideAppKeepsCounting() {
        // Feed -> comments: the new activity resumes before the old one pauses.
        val events = listOf(
            resumed(tiktok, 0, "Feed"),
            resumed(tiktok, 3 * min, "Comments"),
            paused(tiktok, 3 * min + 50, "Feed"),
            Event(tiktok, "Comments", 8 * min, ACTIVITY_STOPPED),
        )
        assertEquals(8 * min, AppLimits.foregroundByPackage(events, 0, 60 * min)[tiktok])
    }

    @Test fun usage_screenOffStopsTheClock() {
        val events = listOf(resumed(tiktok, 0), Event("android", null, 6 * min, SCREEN_NON_INTERACTIVE))
        assertEquals(6 * min, AppLimits.foregroundByPackage(events, 0, 60 * min)[tiktok])
    }

    @Test fun usage_eventsAfterNowIgnored() {
        val by = AppLimits.foregroundByPackage(listOf(resumed(tiktok, 0), paused(tiktok, 90 * min)), 0, 30 * min)
        assertEquals(30 * min, by[tiktok])
    }

    // ------------------------------------------------------------------ first day: count from creation

    @Test fun firstDay_limitCreatedTonightIgnoresEarlierUse() {
        val midnight = at(LAGOS, 2026, 12, 23, 0, 0)
        val created = at(LAGOS, 2026, 12, 23, 21, 0)
        // 2 hours of TikTok in the afternoon, then 5 minutes after the limit was made.
        val events = listOf(
            resumed(tiktok, at(LAGOS, 2026, 12, 23, 14, 0)), paused(tiktok, at(LAGOS, 2026, 12, 23, 16, 0)),
            resumed(tiktok, at(LAGOS, 2026, 12, 23, 21, 10)), paused(tiktok, at(LAGOS, 2026, 12, 23, 21, 15)),
        )
        val usage = AppLimits.Usage(events, midnight, at(LAGOS, 2026, 12, 23, 22, 0))
        val fresh = AppLimits.create("n", "Socials", setOf(tiktok), 30, created)
        val old = fresh.copy(createdAt = 0L)
        assertEquals(5 * min, usage.usedMs(fresh))
        assertEquals(125 * min, usage.usedMs(old))
        assertEquals(25 * min, AppLimits.remainingMs(fresh, usage.usedMs(fresh), 0))
    }

    @Test fun firstDay_nextDayCountsFromMidnight() {
        val created = at(LAGOS, 2026, 12, 23, 21, 0)
        val nextMidnight = at(LAGOS, 2026, 12, 24, 0, 0)
        val limit = AppLimits.create("n", "Socials", setOf(tiktok), 30, created)
        assertEquals(nextMidnight, AppLimits.countFrom(limit, nextMidnight))
        assertEquals(created, AppLimits.countFrom(limit, at(LAGOS, 2026, 12, 23, 0, 0)))
    }

    @Test fun liveUsage_addsTimeInFrontSinceTheRead_fromCreationAtTheEarliest() {
        val usage = AppLimits.Usage(listOf(resumed(tiktok, 0)), 0L, 10 * min)
        val limit = socials.copy(createdAt = 0L)
        assertEquals(10 * min, usage.usedMs(limit))
        assertEquals(13 * min, usage.live(tiktok, 13 * min).usedMs(limit))
        assertEquals(10 * min, usage.live("com.android.chrome", 13 * min).usedMs(limit)) // not in the group
        // Created after the read: only the time since creation counts.
        assertEquals(1 * min, usage.live(tiktok, 13 * min).usedMs(limit.copy(createdAt = 12 * min)))
    }

    // ------------------------------------------------------------------ remaining time

    @Test fun remaining_includesBonusMinutes() {
        assertEquals(10 * min, AppLimits.remainingMs(socials, 30 * min, 0))
        assertEquals(0L, AppLimits.remainingMs(socials, 40 * min, 0))
        assertEquals(10 * min, AppLimits.remainingMs(socials, 40 * min, 10))
    }

    @Test fun delete_limitFromAnEarlierDayKeepsApplyingUntilMidnight() {
        val deleted = AppLimits.delete(socials, "2026-12-20", "2026-12-23", "2026-12-24")!!
        assertTrue(deleted.isActiveOn("2026-12-23"))
        assertFalse(deleted.isActiveOn("2026-12-24"))
        assertTrue(AppLimits.undelete(deleted).isActiveOn("2026-12-24"))
        // Unknown creation day (limits saved before 2.1.0 builds): treated as an earlier day.
        assertEquals("2026-12-24", AppLimits.delete(socials, null, "2026-12-23", "2026-12-24")!!.deleteFromDay)
    }

    @Test fun delete_limitCreatedTodayGoesAtOnce() {
        assertNull(AppLimits.delete(socials, "2026-12-23", "2026-12-23", "2026-12-24"))
    }

    // ------------------------------------------------------------------ anti-cheat edits

    @Test fun edit_loweringAppliesNow() {
        val e = AppLimits.edit(socials, "Socials", socials.packages, 20, "2026-12-23", "2026-12-24")
        assertEquals(20, e.minutes)
        assertNull(e.pending)
    }

    @Test fun edit_raisingWaitsForTomorrow() {
        val e = AppLimits.edit(socials, "Socials", socials.packages, 90, "2026-12-23", "2026-12-24")
        assertEquals(40, e.on("2026-12-23").minutes)
        assertEquals(90, e.on("2026-12-24").minutes)
        assertEquals(90, e.on("2026-12-30").minutes)
        assertNull(e.on("2026-12-24").pending)
    }

    @Test fun edit_addingAppsAppliesNow_removingWaits() {
        val yt = "com.google.android.youtube"
        val added = AppLimits.edit(socials, "Socials", socials.packages + yt, 40, "2026-12-23", "2026-12-24")
        assertEquals(setOf(tiktok, insta, yt), added.packages)
        assertNull(added.pending)

        val removed = AppLimits.edit(socials, "Socials", setOf(tiktok), 40, "2026-12-23", "2026-12-24")
        assertEquals(setOf(tiktok, insta), removed.on("2026-12-23").packages) // Instagram still limited today
        assertEquals(setOf(tiktok), removed.on("2026-12-24").packages)
    }

    @Test fun edit_lowerAfterPendingRaiseCancelsTheRaise() {
        val raised = AppLimits.edit(socials, "Socials", socials.packages, 90, "2026-12-23", "2026-12-24")
        val lowered = AppLimits.edit(raised, "Socials", socials.packages, 30, "2026-12-23", "2026-12-24")
        assertEquals(30, lowered.minutes)
        assertNull(lowered.pending)
    }

    @Test fun edit_raiseAndLowerTogether_strictPartNowLoosePartTomorrow() {
        // 40 -> 20 minutes but Instagram removed: 20 min now for both apps, tomorrow 20 min TikTok only.
        val e = AppLimits.edit(socials, "Socials", setOf(tiktok), 20, "2026-12-23", "2026-12-24")
        assertEquals(20, e.minutes)
        assertEquals(setOf(tiktok, insta), e.packages)
        assertEquals(AppLimits.Pending(20, setOf(tiktok), "2026-12-24"), e.pending)
    }

    @Test fun edit_minutesClamped() {
        assertEquals(AppLimits.MIN_MINUTES, AppLimits.create("x", "X", setOf(tiktok), 0, 0L).minutes)
        assertEquals(AppLimits.MAX_MINUTES, AppLimits.create("x", "X", setOf(tiktok), 99_999, 0L).minutes)
    }

    @Test fun strict_turningOffWaitsForTomorrow() {
        assertTrue(AppLimits.isStrict(true, null, "2026-12-23"))
        assertTrue(AppLimits.isStrict(true, "2026-12-24", "2026-12-23"))
        assertFalse(AppLimits.isStrict(true, "2026-12-24", "2026-12-24"))
        assertFalse(AppLimits.isStrict(false, null, "2026-12-23"))
    }

    // ------------------------------------------------------------------ unlocks

    @Test fun unlock_escalatesThenStops() {
        assertEquals(AppLimits.UnlockOffer(1, 10), AppLimits.unlockOffer(0, strict = false))
        assertEquals(AppLimits.UnlockOffer(2, 5), AppLimits.unlockOffer(1, strict = false))
        assertNull(AppLimits.unlockOffer(2, strict = false))
        assertNull(AppLimits.unlockOffer(5, strict = false))
    }

    @Test fun unlock_noneInStrictMode() {
        assertNull(AppLimits.unlockOffer(0, strict = true))
        assertNull(AppLimits.unlockOffer(0, strict = true, restDay = true, limitMinutes = 60))
    }

    @Test fun unlock_restDayGivesHalfThenQuarter() {
        assertEquals(AppLimits.UnlockOffer(1, 30), AppLimits.unlockOffer(0, false, restDay = true, limitMinutes = 60))
        assertEquals(AppLimits.UnlockOffer(2, 15), AppLimits.unlockOffer(1, false, restDay = true, limitMinutes = 60))
        assertNull(AppLimits.unlockOffer(2, false, restDay = true, limitMinutes = 60))
        // Weekdays ignore the limit's size.
        assertEquals(AppLimits.UnlockOffer(1, 10), AppLimits.unlockOffer(0, false, restDay = false, limitMinutes = 60))
    }

    @Test fun unlock_restDayHasFloorAndCap() {
        assertEquals(10 to 5, AppLimits.restBonuses(15))   // never less than a weekday unlock
        assertEquals(60 to 30, AppLimits.restBonuses(180)) // capped
        assertEquals(20 to 10, AppLimits.restBonuses(40))
    }

    @Test fun isWeekend_saturdayAndSundayOnly() {
        assertTrue(AppLimits.isWeekend("2026-12-26"))  // Saturday
        assertTrue(AppLimits.isWeekend("2026-12-27"))  // Sunday
        assertFalse(AppLimits.isWeekend("2026-12-25")) // Friday
        assertFalse(AppLimits.isWeekend("2026-12-28")) // Monday
        assertFalse(AppLimits.isWeekend("not a day"))
        assertTrue(AppLimits.isWeekend("2026-12-26", "NG"))
    }

    @Test fun isWeekend_followsTheCountry() {
        assertTrue(AppLimits.isWeekend("2026-12-25", "SA"))  // Friday in Saudi Arabia
        assertTrue(AppLimits.isWeekend("2026-12-26", "SA"))  // Saturday
        assertFalse(AppLimits.isWeekend("2026-12-27", "SA")) // Sunday is a work day there
        assertTrue(AppLimits.isWeekend("2026-12-25", "IR"))
        assertFalse(AppLimits.isWeekend("2026-12-26", "IR"))
        assertTrue(AppLimits.isWeekend("2026-12-27", "AE"))  // the UAE rests Saturday and Sunday
    }

    // ------------------------------------------------------------------ warnings

    @Test fun warnings_levelsForA40MinuteLimit() {
        val budget = 40 * min
        assertEquals(AppLimits.WARN_NONE, AppLimits.warningLevel(budget, 20 * min))
        assertEquals(AppLimits.WARN_75_PERCENT, AppLimits.warningLevel(budget, 10 * min))
        assertEquals(AppLimits.WARN_5_MIN, AppLimits.warningLevel(budget, 5 * min))
        assertEquals(AppLimits.WARN_1_MIN, AppLimits.warningLevel(budget, 59_000))
        assertEquals(AppLimits.WARN_NONE, AppLimits.warningLevel(budget, 0))
    }

    @Test fun warnings_shortLimitSkipsThresholdsBiggerThanTheBudget() {
        // A 5-minute limit must not say "5 min left" the moment the app opens.
        assertEquals(AppLimits.WARN_NONE, AppLimits.warningLevel(5 * min, 5 * min))
        assertEquals(AppLimits.WARN_1_MIN, AppLimits.warningLevel(5 * min, 50_000))
        // A 1-minute test limit gets no warnings at all.
        assertEquals(AppLimits.WARN_NONE, AppLimits.warningLevel(1 * min, 30_000))
    }

    // ------------------------------------------------------------------ reset at midnight

    @Test fun reset_isNextLocalMidnight() {
        val now = at(LAGOS, 2026, 12, 23, 21, 15)
        assertEquals(listOf(2026, 12, 24, 0, 0), fields(LAGOS, AppLimits.nextReset(now, LAGOS)))
        assertEquals(listOf(2026, 12, 23, 0, 0), fields(LAGOS, AppLimits.dayStart(now, LAGOS)))
        assertEquals("2026-12-23", AppLimits.today(now, LAGOS))
        assertEquals("2026-12-24", AppLimits.tomorrow(now, LAGOS))
    }

    @Test fun reset_handlesDstChange() {
        // US clocks go back on 1 Nov 2026: that day has 25 hours.
        val now = at(NEW_YORK, 2026, 11, 1, 12, 0)
        assertEquals(listOf(2026, 11, 2, 0, 0), fields(NEW_YORK, AppLimits.nextReset(now, NEW_YORK)))
        assertEquals(25 * 60 * min, AppLimits.nextReset(now, NEW_YORK) - AppLimits.dayStart(now, NEW_YORK))
    }

    // ------------------------------------------------------------------ storage

    @Test fun json_roundTrip() {
        val withPending = AppLimits.edit(socials, "Socials", setOf(tiktok), 90, "2026-12-23", "2026-12-24")
            .copy(deleteFromDay = "2026-12-25")
        val games = AppLimits.Limit("g", "Games \"fun\"", setOf("com.supercell.clashroyale"), 30, createdAt = 1_766_520_000_000L)
        val back = AppLimits.fromJson(AppLimits.toJson(listOf(withPending, games)))
        assertEquals(listOf(withPending, games), back)
    }

    @Test fun json_badInputGivesNoLimitsOrSkipsBadEntries() {
        assertEquals(emptyList<AppLimits.Limit>(), AppLimits.fromJson(null))
        assertEquals(emptyList<AppLimits.Limit>(), AppLimits.fromJson("not json"))
        val mixed = """[{"id":"a","name":"A","minutes":10,"packages":["x.y"]},{"name":"broken"}]"""
        assertEquals(listOf(AppLimits.Limit("a", "A", setOf("x.y"), 10)), AppLimits.fromJson(mixed))
    }
}
