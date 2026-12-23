package com.focuslockapp.myapplication

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.firebase.analytics.FirebaseAnalytics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * The last 7 days: time saved (or used) on limited apps, days under the limits, distractions
 * blocked, the under-limit streak, and a bar per day. "Share my week" sends a picture card.
 * Everything is computed on the phone; nothing here is uploaded.
 */
class WeeklyReportActivity : AppCompatActivity() {

    private var week: LimitHistory.Week? = null
    private var underStreak = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_weekly_report)
        findViewById<View>(R.id.btnReportBack).setOnClickListener { finish() }
        findViewById<View>(R.id.btnReportShare).setOnClickListener { share() }

        lifecycleScope.launch {
            val (w, streak) = withContext(Dispatchers.IO) {
                val usage = LimitStore.usageToday(this@WeeklyReportActivity)
                LimitStore.week(this@WeeklyReportActivity, usage) to LimitStore.underLimitStreak(this@WeeklyReportActivity, usage)
            }
            if (isFinishing || isDestroyed) return@launch
            week = w
            underStreak = streak
            render(w, streak)
        }
    }

    private fun dayLabel(day: String, pattern: String): String {
        val millis = FocusSchedule.parseDay(day, TimeZone.getDefault()) ?: return day
        return SimpleDateFormat(pattern, Locale.getDefault()).format(java.util.Date(millis))
    }

    private fun range(w: LimitHistory.Week) =
        getString(R.string.report_range, dayLabel(w.days.first().day, "d MMM"), dayLabel(w.days.last().day, "d MMM"))

    /** Hero line + its subtitle: time saved, else time on limited apps, else blocks. */
    private fun hero(w: LimitHistory.Week): Pair<String, String> = when {
        w.savedMin > 0 -> getString(R.string.report_saved, LimitStore.formatMinutes(this, w.savedMin)) to
            getString(R.string.report_saved_sub)
        w.daysWithLimits > 0 -> getString(R.string.report_used, LimitStore.formatMinutes(this, w.usedMin)) to
            getString(R.string.report_used_sub)
        else -> w.blocks.toString() to getString(R.string.report_blocked_label)
    }

    private fun render(w: LimitHistory.Week, streak: Int) {
        findViewById<TextView>(R.id.tvReportRange).text = range(w)
        val (title, sub) = hero(w)
        findViewById<TextView>(R.id.tvReportHero).text = title
        findViewById<TextView>(R.id.tvReportHeroSub).text = sub

        stat(R.id.statDaysUnder, getString(R.string.report_days_under, w.daysUnder, w.daysWithLimits), R.string.report_days_under_label)
        stat(R.id.statBlocked, w.blocks.toString(), R.string.report_blocked_label)
        stat(R.id.statStreak, streak.toString(), R.string.report_streak_label)
        stat(R.id.statUnlocks, w.unlocks.toString(), R.string.report_unlocks_label)

        val container = findViewById<LinearLayout>(R.id.reportDays)
        container.removeAllViews()
        val scale = w.days.maxOf { maxOf(it.usedMin, it.budgetMin) }.coerceAtLeast(1)
        for (d in w.days) {
            val row = LayoutInflater.from(this).inflate(R.layout.item_report_day, container, false)
            row.findViewById<TextView>(R.id.tvDayName).text = dayLabel(d.day, "EEE")
            row.findViewById<LinearProgressIndicator>(R.id.progressDay).apply {
                setProgressCompat((d.usedMin * 1000 / scale).coerceIn(0, 1000), false)
                setIndicatorColor(getColor(if (d.ranOut) R.color.brand_danger else R.color.brand_primary))
            }
            row.findViewById<TextView>(R.id.tvDayMinutes).text =
                if (d.hadLimits) LimitStore.formatMinutes(this, d.usedMin) else "–"
            container.addView(row)
        }
        findViewById<View>(R.id.tvReportNoLimits).visibility = if (w.daysWithLimits == 0) View.VISIBLE else View.GONE
    }

    private fun stat(id: Int, value: String, labelRes: Int) {
        val v = findViewById<View>(id)
        v.findViewById<TextView>(R.id.tvStatValue).text = value
        v.findViewById<TextView>(R.id.tvStatLabel).setText(labelRes)
    }

    // ------------------------------------------------------------------ share card

    private fun share() {
        val w = week ?: return
        val summary = when {
            w.savedMin > 0 -> getString(R.string.report_share_saved, LimitStore.formatMinutes(this, w.savedMin))
            else -> getString(R.string.report_share_blocked, w.blocks)
        }
        val link = "https://play.google.com/store/apps/details?id=$packageName"
        val send = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, getString(R.string.report_share_text, summary, link))
        val image = try {
            renderCard(w)
        } catch (e: Exception) {
            null
        }
        if (image != null) {
            send.type = "image/png"
            send.putExtra(Intent.EXTRA_STREAM, image)
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } else {
            send.type = "text/plain"
        }
        startActivity(Intent.createChooser(send, getString(R.string.report_share_chooser)))
        FirebaseAnalytics.getInstance(this).logEvent("week_shared", null)
    }

    /** Draws the card layout to a PNG in cache/shared/ and returns a content:// link to it. */
    private fun renderCard(w: LimitHistory.Week): android.net.Uri {
        val card = LayoutInflater.from(this).inflate(R.layout.view_share_card, null, false)
        val (title, sub) = hero(w)
        card.findViewById<TextView>(R.id.tvCardRange).text = range(w)
        card.findViewById<TextView>(R.id.tvCardHero).text = title
        card.findViewById<TextView>(R.id.tvCardHeroSub).text = sub
        card.findViewById<TextView>(R.id.tvCardStats).text = listOf(
            "✅ ${getString(R.string.report_days_under, w.daysUnder, w.daysWithLimits)} ${getString(R.string.report_days_under_label)}",
            "🔒 ${w.blocks} ${getString(R.string.report_blocked_label)}",
            "🔥 $underStreak ${getString(R.string.report_streak_label)}",
        ).joinToString("\n")

        val width = 1080
        val height = 1350
        card.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        card.layout(0, 0, width, height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        card.draw(Canvas(bitmap))

        val dir = File(cacheDir, "shared").apply { mkdirs() }
        val file = File(dir, "omalock-week.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
    }
}
