package com.focuslockapp.myapplication

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HolidaysTest {

    @Test fun parse_keepsNationwidePublicHolidays() {
        val json = """[
          {"date":"2026-12-25","localName":"Christmas Day","name":"Christmas Day","global":true,"counties":null,"types":["Public"]},
          {"date":"2026-12-24","localName":"Bank closing","name":"Bank closing","global":true,"counties":null,"types":["Bank"]},
          {"date":"2026-12-26","localName":"Boxing Day","name":"Boxing Day","global":true,"counties":null,"types":["Public"]},
          {"date":"2026-12-25","localName":"Dup","name":"Dup","global":true,"counties":null,"types":["Public"]}
        ]"""
        assertEquals(
            listOf(Holidays.Holiday("2026-12-25", "Christmas Day"), Holidays.Holiday("2026-12-26", "Boxing Day")),
            Holidays.parseNager(json),
        )
    }

    @Test fun parse_regionalHolidaysNeedHalfTheRegions() {
        // Like the UK: nothing is global, so a holiday counts if at least half of the regions share it.
        val json = """[
          {"date":"2026-12-25","localName":"Christmas Day","global":false,"counties":["GB-ENG","GB-NIR","GB-SCT","GB-WLS"],"types":["Public"]},
          {"date":"2026-11-30","localName":"St Andrew's Day","global":false,"counties":["GB-SCT"],"types":["Public"]},
          {"date":"2026-08-31","localName":"Summer bank holiday","global":false,"counties":["GB-ENG","GB-WLS"],"types":["Public"]}
        ]"""
        assertEquals(listOf("2026-08-31", "2026-12-25"), Holidays.parseNager(json).map { it.day })
    }

    @Test fun parse_badOrEmptyAnswerIsEmpty() {
        assertTrue(Holidays.parseNager("").isEmpty())
        assertTrue(Holidays.parseNager("{oops").isEmpty())
    }

    @Test fun holidayOn_onlyFromAListSavedBeforeTheDay() {
        val dayStart = 1_000_000L
        val xmas = Holidays.Holiday("2026-12-25", "Christmas Day")
        val early = Holidays.Saved(dayStart - 1, listOf(xmas))
        val sameDay = Holidays.Saved(dayStart + 5, listOf(xmas))
        assertEquals(xmas, Holidays.holidayOn("2026-12-25", listOf(early), dayStart))
        assertNull(Holidays.holidayOn("2026-12-25", listOf(sameDay), dayStart))
        assertNull(Holidays.holidayOn("2026-12-24", listOf(early), dayStart))
        assertNull(Holidays.holidayOn("2026-12-25", emptyList(), dayStart))
    }

    @Test fun holidayOn_usesTheNewestListBeforeTheDay() {
        val dayStart = 1_000_000L
        // The previous list had Eid on the 20th; a later fetch (still before the day) moved it.
        val old = Holidays.Saved(10, listOf(Holidays.Holiday("2027-03-20", "Eid")))
        val newer = Holidays.Saved(20, listOf(Holidays.Holiday("2027-03-21", "Eid")))
        assertNull(Holidays.holidayOn("2027-03-20", listOf(newer, old), dayStart))
        // A refresh on the day itself is ignored: the older list still counts.
        val today = Holidays.Saved(dayStart + 1, emptyList())
        assertEquals("Eid", Holidays.holidayOn("2027-03-21", listOf(today, newer), dayStart)?.name)
    }

    @Test fun builtIn_fillsNigeriaGapsAndWinsOverTheDownload() {
        val downloaded = listOf(Holidays.Saved(5, listOf(Holidays.Holiday("2026-12-28", "Boxing Day"))))
        val builtIn = Holidays.builtIn("NG", "2026")
        // Shipped with the app: counts even though no list was saved before the day.
        assertEquals("Boxing Day", Holidays.holidayOn("2026-12-26", emptyList(), 0, builtIn)?.name)
        assertEquals("Boxing Day holiday", Holidays.holidayOn("2026-12-28", downloaded, 1_000, builtIn)?.name)
        assertEquals("Eid-el-Fitr", Holidays.holidayOn("2027-03-10", emptyList(), 0, Holidays.builtIn("NG", "2027"))?.name)
        assertTrue(Holidays.builtIn("GH", "2027").isEmpty())
        assertTrue(Holidays.builtIn("NG", "2027").all { it.day.startsWith("2027") })
        assertEquals("Boxing Day", Holidays.next("2026-12-26", downloaded, builtIn)?.name)
    }

    @Test fun next_isTheFirstFromToday() {
        val lists = listOf(
            Holidays.Saved(1, listOf(Holidays.Holiday("2026-12-25", "Christmas Day"), Holidays.Holiday("2026-12-26", "Boxing Day"))),
            Holidays.Saved(1, listOf(Holidays.Holiday("2027-01-01", "New Year's Day"))),
        )
        assertEquals("Christmas Day", Holidays.next("2026-12-25", lists)?.name)
        assertEquals("New Year's Day", Holidays.next("2026-12-27", lists)?.name)
        assertNull(Holidays.next("2027-01-02", lists))
    }

    @Test fun isOn_turningOnWaitsUntilTomorrow() {
        assertTrue(Holidays.isOn(true, null, "2026-12-25"))
        assertFalse(Holidays.isOn(true, "2026-12-26", "2026-12-25"))
        assertTrue(Holidays.isOn(true, "2026-12-26", "2026-12-26"))
        assertFalse(Holidays.isOn(false, null, "2026-12-25"))
    }

    @Test fun json_roundTrips() {
        val saved = Holidays.Saved(123L, listOf(Holidays.Holiday("2026-12-25", "Christmas Day")))
        assertEquals(saved, Holidays.fromJson(Holidays.toJson(saved)))
        assertNull(Holidays.fromJson("garbage"))
        assertNull(Holidays.fromJson(null))
    }
}
