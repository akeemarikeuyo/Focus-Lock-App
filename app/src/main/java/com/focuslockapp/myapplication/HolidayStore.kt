package com.focuslockapp.myapplication

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.telephony.TelephonyManager
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.TimeZone

/**
 * Rest days (weekends and public holidays), when each ad unlock gives more time
 * ([AppLimits.unlockOffer]).
 *
 * The holiday list comes from Nager.Date for the phone's country (SIM, then network, then the
 * language setting). Only the country code and year are sent. Lists are kept in FocusDeviceState
 * (per country and year, the latest fetch and the one before it) and refreshed every 30 days.
 * The switch lives in FocusPrefs (backed up): on by default; turning it on counts from tomorrow.
 */
object HolidayStore {

    private const val KEY_ON = "HOLIDAYS_ON"
    private const val KEY_ON_FROM = "HOLIDAYS_ON_FROM"
    private const val PREFIX_LIST = "HOLIDAYS_LIST_"
    private const val KEY_LAST_TRY = "HOLIDAYS_LAST_TRY"
    private const val KEY_FAILED = "HOLIDAYS_FAILED"

    private const val REFRESH_MS = 30 * LimitHistory.DAY_MS
    private const val RETRY_MS = 60 * 60 * 1000L

    /** Why a day is a rest day: [holiday] is null on an ordinary weekend. */
    data class RestDay(val holiday: Holidays.Holiday?)

    private fun tz(): TimeZone = TimeZone.getDefault()

    // The blocker asks every second or two: keep the answer for the day until something changes.
    @Volatile private var cacheKey: String? = null
    @Volatile private var cacheValue: RestDay? = null

    private fun invalidate() {
        cacheKey = null
    }

    // ------------------------------------------------------------------ switch

    fun isSwitchOn(context: Context) = FocusState.prefs(context).getBoolean(KEY_ON, true)

    /** On from tomorrow, off at once (more time per ad is the looser side). */
    fun setSwitch(context: Context, on: Boolean) {
        val edit = FocusState.prefs(context).edit().putBoolean(KEY_ON, on)
        if (on) edit.putString(KEY_ON_FROM, AppLimits.tomorrow(System.currentTimeMillis(), tz())) else edit.remove(KEY_ON_FROM)
        edit.commit()
        invalidate()
        if (on) refreshIfDue(context, force = true)
    }

    private fun holidaysCount(context: Context, day: String): Boolean {
        val p = FocusState.prefs(context)
        return Holidays.isOn(p.getBoolean(KEY_ON, true), p.getString(KEY_ON_FROM, null), day)
    }

    /** True when the switch is on but only starts counting tomorrow. */
    fun startsTomorrow(context: Context): Boolean =
        isSwitchOn(context) && !holidaysCount(context, AppLimits.today(System.currentTimeMillis(), tz()))

    // ------------------------------------------------------------------ rest days

    /** The rest day of [now] (a weekend, or a public holiday when the switch is on), or null. */
    fun restDay(context: Context, now: Long = System.currentTimeMillis()): RestDay? {
        val day = AppLimits.today(now, tz())
        val key = "$day|${country(context)}"
        if (key == cacheKey) return cacheValue
        val holiday = if (holidaysCount(context, day)) holidayOn(context, day, AppLimits.dayStart(now, tz())) else null
        val value = when {
            holiday != null -> RestDay(holiday)
            AppLimits.isWeekend(day, country(context)) -> RestDay(null)
            else -> null
        }
        cacheValue = value
        cacheKey = key
        return value
    }

    private fun holidayOn(context: Context, day: String, dayStart: Long): Holidays.Holiday? =
        country(context).let { cc -> Holidays.holidayOn(day, lists(context, cc, day.take(4)), dayStart, Holidays.builtIn(cc, day.take(4))) }

    /** The next public holiday from today (this year's and next year's lists), or null. */
    fun nextHoliday(context: Context, now: Long = System.currentTimeMillis()): Holidays.Holiday? {
        val today = AppLimits.today(now, tz())
        val year = today.take(4).toInt()
        val cc = country(context)
        val all = lists(context, cc, "$year") + lists(context, cc, "${year + 1}")
        val builtIn = Holidays.builtIn(cc, "$year") + Holidays.builtIn(cc, "${year + 1}")
        val next = Holidays.next(today, all, builtIn)
        // Today's holiday only shows if it counts today (a list saved today waits until the next one).
        if (next?.day == today && restDay(context, now)?.holiday == null) {
            return Holidays.next(AppLimits.tomorrow(now, tz()), all, builtIn)
        }
        return next
    }

    /** True once this year's list was fetched (even if the country has no holidays listed). */
    fun isLoaded(context: Context): Boolean =
        current(context, country(context), AppLimits.today(System.currentTimeMillis(), tz()).take(4)) != null

    fun lastFetchFailed(context: Context) = FocusState.state(context).getBoolean(KEY_FAILED, false)

    /** "Nigeria" for the country the list is for. */
    fun countryName(context: Context): String {
        val cc = country(context)
        return runCatching { Locale.Builder().setRegion(cc).build().displayCountry }.getOrNull()?.ifBlank { null } ?: cc
    }

    /** "Saturdays" and "Sundays" (or Fridays...) for the phone's country, in English like the app. */
    fun weekendDayNames(context: Context): List<String> {
        val names = java.text.DateFormatSymbols(Locale.ENGLISH).weekdays
        return AppLimits.weekendDays(country(context)).map { names[it] + "s" }
    }

    // ------------------------------------------------------------------ country

    @Volatile private var cachedCountry: String? = null

    fun country(context: Context): String {
        cachedCountry?.let { return it }
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val cc = listOfNotNull(
            runCatching { tm?.simCountryIso }.getOrNull(),
            runCatching { tm?.networkCountryIso }.getOrNull(),
            Locale.getDefault().country,
        ).map { it.trim().uppercase(Locale.ROOT) }.firstOrNull { it.length == 2 && it.all { c -> c in 'A'..'Z' } } ?: "US"
        cachedCountry = cc
        return cc
    }

    // ------------------------------------------------------------------ saved lists

    private fun key(cc: String, year: String) = "$PREFIX_LIST${cc}_$year"

    private fun current(context: Context, cc: String, year: String): Holidays.Saved? =
        Holidays.fromJson(FocusState.state(context).getString(key(cc, year), null))

    private fun lists(context: Context, cc: String, year: String): List<Holidays.Saved> {
        val s = FocusState.state(context)
        return listOfNotNull(
            Holidays.fromJson(s.getString(key(cc, year), null)),
            Holidays.fromJson(s.getString(key(cc, year) + "_PREV", null)),
        )
    }

    private fun store(context: Context, cc: String, year: String, holidays: List<Holidays.Holiday>, now: Long) {
        val s = FocusState.state(context)
        val edit = s.edit()
        val old = s.getString(key(cc, year), null)
        // Keep the list from before today, so a refresh on a holiday doesn't hide that holiday.
        val oldSaved = Holidays.fromJson(old)
        if (old != null && oldSaved != null && oldSaved.fetchedAt < AppLimits.dayStart(now, tz())) {
            edit.putString(key(cc, year) + "_PREV", old)
        }
        edit.putString(key(cc, year), Holidays.toJson(Holidays.Saved(now, holidays))).commit()
        invalidate()
    }

    // ------------------------------------------------------------------ fetching

    /**
     * Fetches this year's list (and next year's in December) when it's missing or 30 days old,
     * at most once an hour. Runs in the background; [onDone] runs on the main thread after.
     */
    fun refreshIfDue(context: Context, force: Boolean = false, onDone: (() -> Unit)? = null) {
        if (!isSwitchOn(context)) return
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val s = FocusState.state(app)
        if (!force && now - s.getLong(KEY_LAST_TRY, 0L) < RETRY_MS) return
        val cc = country(app)
        val today = AppLimits.today(now, tz())
        val year = today.take(4).toInt()
        val years = listOf(year) + if (today.substring(5, 7) == "12") listOf(year + 1) else emptyList()
        val due = years.filter { y -> current(app, cc, "$y")?.let { now - it.fetchedAt > REFRESH_MS } ?: true }
        if (due.isEmpty()) return
        s.edit().putLong(KEY_LAST_TRY, now).apply()
        Thread({
            var failed = false
            for (y in due) {
                val list = fetch(cc, y)
                if (list == null) failed = true else store(app, cc, "$y", list, System.currentTimeMillis())
            }
            FocusState.state(app).edit().putBoolean(KEY_FAILED, failed).apply()
            onDone?.let { Handler(Looper.getMainLooper()).post(it) }
        }, "Holidays").start()
    }

    /** The nationwide holidays, an empty list when the country isn't covered, or null on error. */
    private fun fetch(cc: String, year: Int): List<Holidays.Holiday>? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("https://date.nager.at/api/v3/PublicHolidays/$year/$cc").openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/json")
            }
            when (conn.responseCode) {
                200 -> Holidays.parseNager(conn.inputStream.bufferedReader().use { it.readText() })
                204, 404 -> emptyList()
                else -> null
            }
        } catch (e: Exception) {
            android.util.Log.w("HolidayStore", "Could not load holidays", e)
            null
        } finally {
            conn?.disconnect()
        }
    }
}
