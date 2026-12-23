package com.focuslockapp.myapplication

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Pure rules for the day-by-day history behind the weekly report and the under-limit streak
 * (2.1.0). One [Day] is saved when a day ends; only totals are kept, never app names.
 */
object LimitHistory {

    /** How many days of history to keep. */
    const val KEEP_DAYS = 60

    data class Day(
        val day: String,            // "yyyy-MM-dd"
        val usedMin: Int,           // time in limited apps
        val budgetMin: Int,         // sum of the day's limits (bonus minutes not included)
        val baselineMin: Int,       // typical daily use of the same apps before they were limited
        val ranOut: Boolean,        // some limit reached zero
        val blocks: Int,            // distractions blocked (locks + limits)
        val unlocks: Int,           // "I need more time" used
        val hadLimits: Boolean,
    )

    /**
     * Days in a row with limits on and none reaching zero (a good day), ending yesterday. Today
     * is still running, so it isn't counted yet, but running out today breaks the streak at once.
     * A missing day (no record) breaks it, as does a day without any limits.
     */
    fun underLimitStreak(history: List<Day>, previousDays: List<String>, todayRanOut: Boolean): Int {
        if (todayRanOut) return 0
        val byDay = history.associateBy { it.day }
        var streak = 0
        for (d in previousDays) { // yesterday first
            val rec = byDay[d] ?: break
            if (!rec.hadLimits || rec.ranOut) break
            streak++
        }
        return streak
    }

    data class Week(
        val days: List<Day>,        // oldest first, today (so far) last
        val usedMin: Int,
        val savedMin: Int,          // time below the usual use of the same apps (never negative per day)
        val daysUnder: Int,         // good days (limits on, none ran out)
        val daysWithLimits: Int,
        val blocks: Int,
        val unlocks: Int,
    )

    /** Totals for [days] (oldest first); days without a record count as empty. */
    fun week(history: List<Day>, days: List<String>, today: Day?): Week {
        val byDay = history.associateBy { it.day }
        val list = days.map { d ->
            if (today != null && d == today.day) today
            else byDay[d] ?: Day(d, 0, 0, 0, false, 0, 0, false)
        }
        return Week(
            days = list,
            usedMin = list.sumOf { it.usedMin },
            savedMin = list.filter { it.hadLimits && it.baselineMin > 0 }.sumOf { (it.baselineMin - it.usedMin).coerceAtLeast(0) },
            daysUnder = list.count { it.hadLimits && !it.ranOut },
            daysWithLimits = list.count { it.hadLimits },
            blocks = list.sumOf { it.blocks },
            unlocks = list.sumOf { it.unlocks },
        )
    }

    /** Adds or replaces [day], keeping the newest [KEEP_DAYS], oldest first. */
    fun record(history: List<Day>, day: Day): List<Day> =
        (history.filter { it.day != day.day } + day).sortedBy { it.day }.takeLast(KEEP_DAYS)

    /**
     * The usual use expected between [fromMs] and [nowMs]: a day still in progress (or a limit
     * made part-way through it) is compared with only that share of the daily average.
     */
    fun proratedBaseline(baselineMin: Int, fromMs: Long, nowMs: Long): Int {
        val share = ((nowMs - fromMs).toDouble() / DAY_MS).coerceIn(0.0, 1.0)
        return (baselineMin * share).toInt()
    }

    /** Average daily minutes from [totalMs] measured over [spanMs] (at least one day). */
    fun dailyAverageMin(totalMs: Long, spanMs: Long): Int {
        val days = (spanMs.toDouble() / DAY_MS).coerceAtLeast(1.0)
        return (totalMs / 60_000.0 / days).toInt()
    }

    const val DAY_MS = 24 * 60 * 60 * 1000L

    // ------------------------------------------------------------------ storage

    fun toJson(history: List<Day>): String = buildJsonArray {
        for (d in history) add(buildJsonObject {
            put("day", d.day); put("used", d.usedMin); put("budget", d.budgetMin); put("baseline", d.baselineMin)
            put("ranOut", d.ranOut); put("blocks", d.blocks); put("unlocks", d.unlocks); put("limits", d.hadLimits)
        })
    }.toString()

    fun fromJson(json: String?): List<Day> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            Json.parseToJsonElement(json).jsonArray.mapNotNull { e ->
                val o = e.jsonObject
                try {
                    Day(
                        day = o["day"]!!.jsonPrimitive.content,
                        usedMin = o.int("used"), budgetMin = o.int("budget"), baselineMin = o.int("baseline"),
                        ranOut = o["ranOut"]?.jsonPrimitive?.booleanOrNull ?: false,
                        blocks = o.int("blocks"), unlocks = o.int("unlocks"),
                        hadLimits = o["limits"]?.jsonPrimitive?.booleanOrNull ?: false,
                    )
                } catch (ex: Exception) {
                    null
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun JsonObject.int(key: String) = this[key]?.jsonPrimitive?.intOrNull ?: 0

    // Baselines: typical daily minutes per app before it was limited ("package" -> minutes).
    fun baselinesToJson(map: Map<String, Int>): String =
        JsonObject(map.mapValues { JsonPrimitive(it.value) }).toString()

    fun baselinesFromJson(json: String?): Map<String, Int> = try {
        if (json.isNullOrBlank()) emptyMap()
        else Json.parseToJsonElement(json).jsonObject.mapValues { it.value.jsonPrimitive.intOrNull ?: 0 }
    } catch (e: Exception) {
        emptyMap()
    }
}
