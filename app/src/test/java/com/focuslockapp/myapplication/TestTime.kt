package com.focuslockapp.myapplication

import java.util.Calendar
import java.util.TimeZone

/** Builds instants in a fixed zone so tests don't depend on the machine's clock or zone. */
object TestTime {
    val LAGOS: TimeZone = TimeZone.getTimeZone("Africa/Lagos")          // no DST
    val NEW_YORK: TimeZone = TimeZone.getTimeZone("America/New_York")   // has DST

    fun at(tz: TimeZone, year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int = 0): Long =
        Calendar.getInstance(tz).apply {
            clear()
            set(year, month - 1, day, hour, minute, second)
        }.timeInMillis

    fun fields(tz: TimeZone, millis: Long): List<Int> = Calendar.getInstance(tz).run {
        timeInMillis = millis
        listOf(get(Calendar.YEAR), get(Calendar.MONTH) + 1, get(Calendar.DAY_OF_MONTH), get(Calendar.HOUR_OF_DAY), get(Calendar.MINUTE))
    }

    fun hm(h: Int, m: Int = 0) = h * 60 + m
}
