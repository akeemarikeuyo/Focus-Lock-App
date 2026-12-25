package com.focuslockapp.myapplication

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Pure rules for public holidays (no Android classes, tested in plain JUnit).
 *
 * The list comes from the free Nager.Date service (one request per country and year, only the
 * country code and year are sent). Only nationwide holidays count: ones marked global, or (for
 * countries such as the UK where none are) ones shared by at least half of the regions listed.
 *
 * Anti-cheat: a holiday only counts if the list was saved before that day began, so turning the
 * list on during a holiday morning doesn't bring that same day's bonus.
 */
object Holidays {

    data class Holiday(val day: String, val name: String)

    /** A saved list: when it was fetched and its holidays. */
    data class Saved(val fetchedAt: Long, val holidays: List<Holiday>)

    /** Parses a Nager.Date `PublicHolidays/{year}/{country}` answer into nationwide holidays. */
    fun parseNager(json: String): List<Holiday> {
        val array = try {
            Json.parseToJsonElement(json).jsonArray
        } catch (e: Exception) {
            return emptyList()
        }
        data class Raw(val day: String, val name: String, val global: Boolean, val regions: List<String>)
        val raws = array.mapNotNull { el ->
            try {
                val o = el.jsonObject
                val types = o["types"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
                if (types.isNotEmpty() && "Public" !in types) return@mapNotNull null
                Raw(
                    day = o["date"]!!.jsonPrimitive.content,
                    name = o["localName"]?.jsonPrimitive?.contentOrNull ?: o["name"]?.jsonPrimitive?.contentOrNull ?: "",
                    global = o["global"]?.jsonPrimitive?.booleanOrNull ?: true,
                    regions = (o["counties"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty(),
                )
            } catch (e: Exception) {
                null
            }
        }
        val allRegions = raws.flatMap { it.regions }.toSet()
        return raws
            .filter { it.global || (allRegions.isNotEmpty() && it.regions.size * 2 >= allRegions.size) }
            .distinctBy { it.day }
            .map { Holiday(it.day, it.name) }
            .sortedBy { it.day }
    }

    /**
     * The holiday on [day]: from [builtIn] (shipped with the app, so always known in time), else
     * from the newest of [lists] (the same country and year, current and previous fetch) saved
     * before [dayStart]. A list refreshed on the day itself waits a day.
     */
    fun holidayOn(day: String, lists: List<Saved>, dayStart: Long, builtIn: List<Holiday> = emptyList()): Holiday? =
        builtIn.firstOrNull { it.day == day }
            ?: lists.filter { it.fetchedAt < dayStart }.maxByOrNull { it.fetchedAt }?.holidays?.firstOrNull { it.day == day }

    /** The next holiday on or after [today]. */
    fun next(today: String, lists: List<Saved>, builtIn: List<Holiday> = emptyList()): Holiday? =
        (builtIn + lists.flatMap { it.holidays }).filter { it.day >= today }.minByOrNull { it.day }

    /** Holidays shipped with the app for [country], [year] (fills gaps in the downloaded list). */
    fun builtIn(country: String, year: String): List<Holiday> =
        BUILT_IN[country].orEmpty().filter { it.day.startsWith(year) }

    /**
     * Nigeria: Nager.Date has no Eid / Maulud and only lists the Monday when Christmas or Boxing
     * Day falls on a weekend. Eid and Maulud follow the moon, so these are estimates (the Federal
     * Government confirms a few days before); a weekend holiday's Monday (or Tuesday) is the
     * substitute day off under the Public Holidays Act. Update each year.
     */
    private val BUILT_IN: Map<String, List<Holiday>> = mapOf(
        "NG" to listOf(
            Holiday("2026-12-26", "Boxing Day"),
            Holiday("2026-12-28", "Boxing Day holiday"),
            Holiday("2027-03-10", "Eid-el-Fitr"),
            Holiday("2027-03-11", "Eid-el-Fitr holiday"),
            Holiday("2027-05-17", "Eid-el-Kabir"),
            Holiday("2027-05-18", "Eid-el-Kabir holiday"),
            Holiday("2027-08-15", "Eid-el-Maulud"),
            Holiday("2027-08-16", "Eid-el-Maulud holiday"),
            Holiday("2027-12-25", "Christmas Day"),
            Holiday("2027-12-26", "Boxing Day"),
            Holiday("2027-12-27", "Christmas Day holiday"),
            Holiday("2027-12-28", "Boxing Day holiday"),
            Holiday("2028-02-27", "Eid-el-Fitr"),
            Holiday("2028-02-28", "Eid-el-Fitr holiday"),
            Holiday("2028-05-05", "Eid-el-Kabir"),
            Holiday("2028-05-06", "Eid-el-Kabir holiday"),
            Holiday("2028-08-03", "Eid-el-Maulud"),
        ),
    )

    /**
     * The holidays switch: turning it on counts from tomorrow ([onFromDay]); off applies at once.
     */
    fun isOn(on: Boolean, onFromDay: String?, today: String): Boolean =
        on && (onFromDay == null || today >= onFromDay)

    fun toJson(saved: Saved): String = buildJsonObject {
        put("fetchedAt", saved.fetchedAt)
        put("holidays", buildJsonArray {
            for (h in saved.holidays) add(buildJsonObject {
                put("day", h.day)
                put("name", h.name)
            })
        })
    }.toString()

    fun fromJson(json: String?): Saved? {
        if (json.isNullOrBlank()) return null
        return try {
            val o = Json.parseToJsonElement(json).jsonObject
            Saved(
                fetchedAt = o["fetchedAt"]!!.jsonPrimitive.longOrNull!!,
                holidays = o["holidays"]!!.jsonArray.map {
                    val h = it.jsonObject
                    Holiday(h["day"]!!.jsonPrimitive.content, h["name"]?.jsonPrimitive?.contentOrNull ?: "")
                },
            )
        } catch (e: Exception) {
            null
        }
    }
}
