package com.focuslockapp.myapplication

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.TimeZone

/**
 * Pure rules for daily app limits (2.1.0): no Android classes, "now", "today" and the time zone
 * are passed in, so every rule is covered by plain JUnit tests (like [FocusSchedule]).
 *
 * A limit is a group of apps sharing one daily budget, e.g. "Socials: 40 min". All limits reset
 * at local midnight. Usage is never stored: it is recomputed from the system's usage events, so
 * it survives the app being killed and matches what Digital Wellbeing shows.
 *
 * First day: a limit created today only counts usage from the moment it was created, so a
 * limit set at 9 pm after a heavy day isn't used up (and undeletable) the moment it's saved.
 * From the next day on, the whole day counts.
 *
 * Anti-cheat: anything that makes a limit stricter applies now; anything that loosens it (more
 * minutes, fewer apps, deleting it, Strict mode off) applies from tomorrow. A limit created
 * today can be deleted at once (that only undoes today's own choice).
 */
object AppLimits {

    const val MIN_MINUTES = 1
    const val MAX_MINUTES = 12 * 60

    /** Read events from this long before midnight, so an app opened at 23:50 counts from 00:00. */
    const val LOOKBACK_MS = 3 * 60 * 60 * 1000L

    /** A loosening change waiting for [fromDay] ("yyyy-MM-dd"). */
    data class Pending(val minutes: Int, val packages: Set<String>, val fromDay: String)

    data class Limit(
        val id: String,
        val name: String,
        val packages: Set<String>,
        val minutes: Int,
        val pending: Pending? = null,
        /** When the limit was created (0 = unknown: count the whole day). */
        val createdAt: Long = 0L,
        /** Deleted by the user: the limit still applies until this day starts. */
        val deleteFromDay: String? = null,
    ) {
        fun isActiveOn(day: String) = deleteFromDay == null || day < deleteFromDay

        /** The limit as it applies on [day]: a pending change is folded in once its day comes. */
        fun on(day: String): Limit =
            if (pending != null && day >= pending.fromDay) copy(minutes = pending.minutes, packages = pending.packages, pending = null)
            else this

        val allowedMs: Long get() = minutes * 60_000L
    }

    // ------------------------------------------------------------------ editing (anti-cheat)

    /**
     * Applies an edit made on [today]. Stricter parts apply now (fewer minutes, added apps);
     * looser parts (more minutes, removed apps) wait until [tomorrow]. The name changes now.
     */
    fun edit(limit: Limit, name: String, packages: Set<String>, minutes: Int, today: String, tomorrow: String): Limit {
        val current = limit.on(today)
        val newMinutes = minutes.coerceIn(MIN_MINUTES, MAX_MINUTES)
        val loosens = newMinutes > current.minutes || !packages.containsAll(current.packages)
        return current.copy(
            name = name,
            minutes = minOf(newMinutes, current.minutes),
            packages = current.packages + packages,
            pending = if (loosens) Pending(newMinutes, packages, tomorrow) else null,
        )
    }

    fun create(id: String, name: String, packages: Set<String>, minutes: Int, now: Long) =
        Limit(id, name, packages, minutes.coerceIn(MIN_MINUTES, MAX_MINUTES), createdAt = now)

    /** Usage counts from midnight, or from creation on the day the limit was created. */
    fun countFrom(limit: Limit, dayStart: Long): Long = maxOf(dayStart, limit.createdAt)

    /**
     * Deleting: a limit created today ([createdDay] == [today]) goes at once; any other limit
     * keeps applying until midnight (returned with [Limit.deleteFromDay] set to [tomorrow]).
     * Null means "remove it now".
     */
    fun delete(limit: Limit, createdDay: String?, today: String, tomorrow: String): Limit? =
        if (createdDay == today) null else limit.copy(deleteFromDay = tomorrow)

    /** "Keep this limit": undoes a delete that hasn't happened yet. */
    fun undelete(limit: Limit) = limit.copy(deleteFromDay = null)

    /** Strict mode turns on at once; turning it off only takes effect from [offFromDay]. */
    fun isStrict(strictOn: Boolean, offFromDay: String?, today: String): Boolean =
        strictOn && (offFromDay == null || today < offFromDay)

    // ------------------------------------------------------------------ usage from events

    // UsageEvents.Event types (raw values, so this file stays free of Android classes).
    const val ACTIVITY_RESUMED = 1
    const val ACTIVITY_PAUSED = 2
    const val SCREEN_NON_INTERACTIVE = 16
    const val KEYGUARD_SHOWN = 17
    const val ACTIVITY_STOPPED = 23
    const val DEVICE_SHUTDOWN = 26

    data class Event(val pkg: String, val className: String?, val time: Long, val type: Int)

    /**
     * Foreground time per package inside [from, to), from events in time order. An app is in
     * front from its first resumed activity until its last one pauses or stops, another app is
     * resumed, or the screen turns off. Intervals still open at [to] count up to [to].
     */
    fun foregroundByPackage(events: Iterable<Event>, from: Long, to: Long): Map<String, Long> {
        val totals = HashMap<String, Long>()
        val resumed = HashMap<String, MutableSet<String>>() // package -> resumed activity classes
        var fg: String? = null
        var since = 0L

        fun close(t: Long) {
            val pkg = fg ?: return
            val start = maxOf(since, from)
            val end = minOf(t, to)
            if (end > start) totals[pkg] = (totals[pkg] ?: 0L) + (end - start)
            fg = null
        }

        for (e in events) {
            if (e.time >= to) break
            when (e.type) {
                ACTIVITY_RESUMED -> {
                    resumed.getOrPut(e.pkg) { HashSet() } += e.className.orEmpty()
                    if (fg != e.pkg) {
                        close(e.time)
                        fg = e.pkg
                        since = e.time
                    }
                }
                ACTIVITY_PAUSED, ACTIVITY_STOPPED -> {
                    val set = resumed[e.pkg]
                    set?.remove(e.className.orEmpty())
                    if (fg == e.pkg && set.isNullOrEmpty()) close(e.time)
                }
                SCREEN_NON_INTERACTIVE, KEYGUARD_SHOWN, DEVICE_SHUTDOWN -> {
                    close(e.time)
                    resumed.clear()
                }
            }
        }
        close(to)
        return totals
    }

    fun usedMs(limit: Limit, byPackage: Map<String, Long>): Long = limit.packages.sumOf { byPackage[it] ?: 0L }

    /**
     * Today's events read at [at], answering "how much has this limit used?" for any start time
     * (midnight, or a limit's creation). [live] adds the time [liveApp] has stayed in front since
     * the read, without reading the events again.
     */
    class Usage private constructor(
        private val events: List<Event>,
        val dayStart: Long,
        val at: Long,
        private val liveApp: String?,
        private val liveNow: Long,
        private val cache: HashMap<Long, Map<String, Long>>,
    ) {
        constructor(events: List<Event>, dayStart: Long, at: Long) : this(events, dayStart, at, null, at, HashMap())

        /** Time of the oldest event read (how far back Android still had data). */
        val firstEventAt: Long? get() = events.firstOrNull()?.time

        fun byPackage(from: Long): Map<String, Long> = cache.getOrPut(from) { foregroundByPackage(events, from, at) }

        fun usedMs(limit: Limit): Long {
            val from = countFrom(limit, dayStart)
            var used = usedMs(limit, byPackage(from))
            if (liveApp != null && liveApp in limit.packages) used += (liveNow - maxOf(at, from)).coerceAtLeast(0L)
            return used
        }

        fun live(app: String?, now: Long) = Usage(events, dayStart, at, app, now, cache)

        /**
         * Time in any of [limits]' apps, each app counted once even if two limits share it
         * (from the earliest start any of those limits counts from). For reports.
         */
        fun unionUsedMs(limits: List<Limit>): Long {
            val from = HashMap<String, Long>()
            for (l in limits) {
                val f = countFrom(l, dayStart)
                for (p in l.packages) from[p] = minOf(from[p] ?: Long.MAX_VALUE, f)
            }
            return from.entries.sumOf { (p, f) -> byPackage(f)[p] ?: 0L }
        }

        companion object {
            val NONE = Usage(emptyList(), 0L, 0L)
        }
    }

    fun remainingMs(limit: Limit, usedMs: Long, bonusMinutes: Int): Long =
        limit.allowedMs + bonusMinutes * 60_000L - usedMs

    // ------------------------------------------------------------------ unlocks ("I need more time")

    data class UnlockOffer(val adsRequired: Int, val bonusMinutes: Int)

    const val MAX_UNLOCKS_PER_DAY = 2

    /**
     * First unlock of the day: 1 ad for 10 min. Second: 2 ads for 5 min. Then none. Strict mode:
     * none. Counted across all limits, so the escape stays rare.
     */
    fun unlockOffer(unlocksToday: Int, strict: Boolean, restDay: Boolean = false, limitMinutes: Int = 0): UnlockOffer? = when {
        strict -> null
        unlocksToday <= 0 -> UnlockOffer(adsRequired = 1, bonusMinutes = if (restDay) restBonus(limitMinutes, 2, 10, 60) else 10)
        unlocksToday == 1 -> UnlockOffer(adsRequired = 2, bonusMinutes = if (restDay) restBonus(limitMinutes, 4, 5, 30) else 5)
        else -> null
    }

    /**
     * Weekend / public-holiday bonus: the first unlock gives half the limit (10 to 60 min), the
     * second a quarter (5 to 30 min). The limit still applies; each ad is just worth more.
     */
    private fun restBonus(limitMinutes: Int, divisor: Int, min: Int, max: Int) =
        (limitMinutes / divisor).coerceIn(min, max)

    /** The bonus minutes of the first and second unlock on a rest day, for the "weekend bonus" notes. */
    fun restBonuses(limitMinutes: Int): Pair<Int, Int> =
        restBonus(limitMinutes, 2, 10, 60) to restBonus(limitMinutes, 4, 5, 30)

    /**
     * The weekend days of [country] (ISO code), as [java.util.Calendar] day-of-week numbers:
     * Saturday and Sunday unless the country rests on other days.
     */
    fun weekendDays(country: String): List<Int> {
        val fri = java.util.Calendar.FRIDAY
        val sat = java.util.Calendar.SATURDAY
        val sun = java.util.Calendar.SUNDAY
        return when (country.uppercase()) {
            // Friday and Saturday.
            "SA", "EG", "KW", "QA", "BH", "OM", "JO", "IL", "IQ", "DZ", "LY", "SD", "YE", "SY", "BD", "MV", "PS" -> listOf(fri, sat)
            "IR" -> listOf(fri)
            "NP" -> listOf(sat)
            "BN" -> listOf(fri, sun)
            else -> listOf(sat, sun)
        }
    }

    /** True if [day] ("yyyy-MM-dd") is a weekend day in [country] (see [weekendDays]). */
    fun isWeekend(day: String, country: String = ""): Boolean {
        val parts = day.split("-").mapNotNull { it.toIntOrNull() }
        if (parts.size != 3) return false
        val c = java.util.GregorianCalendar(TimeZone.getTimeZone("UTC"))
        c.clear()
        c.set(parts[0], parts[1] - 1, parts[2])
        return c.get(java.util.Calendar.DAY_OF_WEEK) in weekendDays(country)
    }

    // ------------------------------------------------------------------ warnings

    const val WARN_NONE = 0
    const val WARN_75_PERCENT = 1
    const val WARN_5_MIN = 2
    const val WARN_1_MIN = 3

    /**
     * Highest warning reached: 75 % used, 5 min left, 1 min left. A level whose threshold is
     * bigger than the whole budget is skipped, so a 5-minute limit doesn't warn "5 min left"
     * the moment the app opens.
     */
    fun warningLevel(budgetMs: Long, remainingMs: Long): Int = when {
        remainingMs <= 0 -> WARN_NONE // the block screen takes over
        remainingMs <= 60_000 && budgetMs > 60_000 -> WARN_1_MIN
        remainingMs <= 5 * 60_000 && budgetMs > 5 * 60_000 -> WARN_5_MIN
        budgetMs - remainingMs >= budgetMs * 3 / 4 && budgetMs >= 8 * 60_000 -> WARN_75_PERCENT
        else -> WARN_NONE
    }

    // ------------------------------------------------------------------ days

    fun today(now: Long, tz: TimeZone) = FocusSchedule.dayString(now, tz)
    fun tomorrow(now: Long, tz: TimeZone) = FocusSchedule.dayString(now, tz, 1)
    fun dayStart(now: Long, tz: TimeZone) = FocusSchedule.atMinuteOfDay(now, 0, tz)
    fun nextReset(now: Long, tz: TimeZone) = FocusSchedule.atMinuteOfDay(now, 0, tz, addDays = 1)

    // ------------------------------------------------------------------ storage format

    fun toJson(limits: List<Limit>): String = buildJsonArray {
        for (l in limits) add(buildJsonObject {
            put("id", l.id)
            put("name", l.name)
            put("minutes", l.minutes)
            put("packages", JsonArray(l.packages.sorted().map { JsonPrimitive(it) }))
            if (l.createdAt > 0) put("createdAt", l.createdAt)
            l.deleteFromDay?.let { put("deleteFromDay", it) }
            l.pending?.let { p ->
                put("pending", buildJsonObject {
                    put("minutes", p.minutes)
                    put("packages", JsonArray(p.packages.sorted().map { JsonPrimitive(it) }))
                    put("fromDay", p.fromDay)
                })
            }
        })
    }.toString()

    /** Unreadable entries are skipped rather than losing every limit. */
    fun fromJson(json: String?): List<Limit> {
        if (json.isNullOrBlank()) return emptyList()
        val array = try {
            Json.parseToJsonElement(json).jsonArray
        } catch (e: Exception) {
            return emptyList()
        }
        return array.mapNotNull { element ->
            try {
                val o = element.jsonObject
                val pending = o["pending"]?.jsonObject?.let { p ->
                    Pending(
                        minutes = p["minutes"]!!.jsonPrimitive.intOrNull!!,
                        packages = p["packages"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet(),
                        fromDay = p["fromDay"]!!.jsonPrimitive.content,
                    )
                }
                Limit(
                    id = o["id"]!!.jsonPrimitive.content,
                    name = o["name"]?.jsonPrimitive?.contentOrNull ?: "Limit",
                    packages = o["packages"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet(),
                    minutes = o["minutes"]!!.jsonPrimitive.intOrNull!!,
                    pending = pending,
                    createdAt = o["createdAt"]?.jsonPrimitive?.longOrNull ?: 0L,
                    deleteFromDay = o["deleteFromDay"]?.jsonPrimitive?.contentOrNull,
                )
            } catch (e: Exception) {
                null
            }
        }
    }
}
