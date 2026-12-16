package com.focuslockapp.myapplication

import com.focuslockapp.myapplication.CoachRateLimiter.MAX_MESSAGE_LENGTH
import com.focuslockapp.myapplication.CoachRateLimiter.MAX_REQUESTS_PER_DAY
import com.focuslockapp.myapplication.CoachRateLimiter.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoachRateLimiterTest {

    private val now = 1_800_000_000_000L
    private val longAgo = now - 60 * 60_000

    @Test fun allowsANormalMessage() {
        assertEquals(Result.Allowed, CoachRateLimiter.evaluate(20, now, longAgo, 0))
        assertEquals(Result.Allowed, CoachRateLimiter.evaluate(20, now, 0L, 0)) // never asked before
    }

    @Test fun rejectsOverlongMessages() {
        assertEquals(Result.Allowed, CoachRateLimiter.evaluate(MAX_MESSAGE_LENGTH, now, longAgo, 0))
        assertTrue(CoachRateLimiter.evaluate(MAX_MESSAGE_LENGTH + 1, now, longAgo, 0) is Result.Denied)
    }

    @Test fun enforcesTheCooldownAndSaysHowLongToWait() {
        val denied = CoachRateLimiter.evaluate(10, now, now - 3_000, 0)
        assertTrue(denied is Result.Denied)
        assertTrue((denied as Result.Denied).reason.contains("7 seconds"))
        assertEquals(Result.Allowed, CoachRateLimiter.evaluate(10, now, now - CoachRateLimiter.MIN_SECONDS_BETWEEN_REQUESTS * 1000L, 0))
    }

    @Test fun clockMovedBackwardsDoesNotLockTheUserOut() {
        assertEquals(Result.Allowed, CoachRateLimiter.evaluate(10, now, now + 3_600_000, 0))
    }

    @Test fun enforcesTheDailyCap() {
        assertEquals(Result.Allowed, CoachRateLimiter.evaluate(10, now, longAgo, MAX_REQUESTS_PER_DAY - 1))
        assertTrue(CoachRateLimiter.evaluate(10, now, longAgo, MAX_REQUESTS_PER_DAY) is Result.Denied)
    }

    @Test fun countResetsOnANewDay() {
        assertEquals(7, CoachRateLimiter.countForDay("2026-12-16", 7, "2026-12-16"))
        assertEquals(0, CoachRateLimiter.countForDay("2026-12-15", 7, "2026-12-16"))
        assertEquals(0, CoachRateLimiter.countForDay(null, 7, "2026-12-16"))
    }

    @Test fun remainingNeverGoesNegative() {
        assertEquals(MAX_REQUESTS_PER_DAY, CoachRateLimiter.remaining(0))
        assertEquals(0, CoachRateLimiter.remaining(MAX_REQUESTS_PER_DAY + 5))
    }
}
