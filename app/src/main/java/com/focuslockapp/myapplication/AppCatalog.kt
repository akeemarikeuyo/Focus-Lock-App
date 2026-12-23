package com.focuslockapp.myapplication

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import android.os.Build

/** Launcher apps on this phone, for the limit editor and the coach. Call off the main thread. */
object AppCatalog {

    data class App(
        val name: String,
        val packageName: String,
        val isSocial: Boolean,
        val isGame: Boolean,
        val icon: Drawable?,
    )

    /** Same keywords as the home screen's "Select Socials". */
    private val SOCIAL_KEYWORDS = listOf(
        "instagram", "tiktok", "zhiliaoapp", "musically",
        "facebook", "twitter", "snapchat",
        "whatsapp", "telegram", "youtube", "netflix", "pinterest",
        "reddit", "discord", "wechat",
    )

    fun isSocial(pkg: String) = SOCIAL_KEYWORDS.any { pkg.contains(it) }

    /** Messaging people rely on to communicate: never selected by the Socials presets. */
    private val MESSAGING_KEYWORDS = listOf("whatsapp", "telegram")

    fun isMessaging(pkg: String) = MESSAGING_KEYWORDS.any { pkg.contains(it) }

    /** Socials preset: social apps minus messaging (WhatsApp, Telegram), like "Select Socials". */
    fun isSocialPreset(app: App) = app.isSocial && !isMessaging(app.packageName)

    @Suppress("DEPRECATION")
    private fun isGame(info: ApplicationInfo): Boolean =
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && info.category == ApplicationInfo.CATEGORY_GAME) ||
            (info.flags and ApplicationInfo.FLAG_IS_GAME) != 0

    fun load(context: Context, withIcons: Boolean = true): List<App> {
        val pm = context.packageManager
        // Launcher apps only: works with the manifest's <queries> block (no QUERY_ALL_PACKAGES).
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(launcherIntent, 0)
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter {
                val pkg = it.packageName
                pkg != context.packageName && pkg != "com.android.settings" && pkg != "com.android.phone" && !pkg.contains("launcher")
            }
            .map { info ->
                App(
                    name = info.loadLabel(pm)?.toString() ?: info.packageName,
                    packageName = info.packageName,
                    isSocial = isSocial(info.packageName),
                    isGame = isGame(info),
                    icon = if (withIcons) info.loadIcon(pm) else null,
                )
            }
            .sortedWith(compareByDescending<App> { it.isSocial }.thenByDescending { it.isGame }.thenBy { it.name.lowercase() })
    }

    /**
     * Apps the coach meant by [query]: "socials" / "games" presets, or app names separated by
     * commas or "and" ("TikTok, Instagram and YouTube"), matched by name or package.
     */
    fun match(apps: List<App>, query: String): List<App> {
        val q = query.lowercase()
        val result = LinkedHashSet<App>()
        if ("social" in q) result += apps.filter { isSocialPreset(it) }
        if ("game" in q) result += apps.filter { it.isGame }
        val names = q.split(",", " and ", "&", "/").map { it.trim() }.filter { it.length >= 2 }
        for (name in names) {
            if ("social" in name || "game" in name) continue
            val compact = name.replace(" ", "")
            result += apps.filter {
                val label = it.name.lowercase()
                label == name ||
                    (compact.length >= 3 && (label.replace(" ", "").contains(compact) || it.packageName.contains(compact))) ||
                    (compact == "x" && it.packageName == "com.twitter.android")
            }
        }
        return result.toList()
    }
}
