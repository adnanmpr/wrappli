package net.wzmn.wrappli.manager

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * Wrappli's own language: like the phone, or one of the languages it is translated into. On
 * Android 13+ it is Android's per-app language (the same as Settings → Apps → Wrappli → Language,
 * so either place changes both); before that it is kept here and applied to each screen.
 */
object LanguageSetting {
    /** The translated languages (BCP 47), each shown in its own name. */
    val TAGS = listOf(
        "en", "ar", "de", "es", "fa", "fr", "he", "hi", "id", "it", "ja", "ko",
        "nl", "pl", "pt", "ru", "tr", "uk", "vi", "zh-CN", "zh-TW",
    )
    private const val KEY = "language"

    /** The chosen language, or "" for the phone's. */
    fun current(context: Context): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java)?.applicationLocales?.get(0)?.let(::tagOf).orEmpty()
        } else {
            prefs(context).getString(KEY, "").orEmpty()
        }

    /** On Android 13+ Android makes the screens again by itself; before, the caller does. */
    fun set(context: Context, tag: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java)?.applicationLocales =
                if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
        } else {
            prefs(context).edit().putString(KEY, tag).apply()
        }
    }

    /** For each screen's attachBaseContext (before Android 13). */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val tag = prefs(base).getString(KEY, "").orEmpty()
        if (tag.isEmpty()) return base
        val config = Configuration(base.resources.configuration)
        config.setLocales(LocaleList(Locale.forLanguageTag(tag)))
        return base.createConfigurationContext(config)
    }

    /**
     * For each screen's onCreate (before Android 13): right to left or left to right by its language. A window takes its
     * direction from the phone's language, and when the screen is made again it keeps the one it had.
     */
    fun direct(activity: android.app.Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
        activity.window.decorView.layoutDirection = activity.resources.configuration.layoutDirection
    }

    /** "Deutsch", "עברית", "中文（台灣）"… */
    fun name(tag: String): String {
        val l = Locale.forLanguageTag(tag)
        val n = if (tag.contains('-')) l.getDisplayName(l) else l.getDisplayLanguage(l)
        return n.replaceFirstChar { it.titlecase(l) }
    }

    /** Matches [TAGS] (Android may say "iw" or "in" for Hebrew and Indonesian). */
    private fun tagOf(l: Locale): String {
        val t = l.toLanguageTag().replace("iw", "he").replace(Regex("^in\\b"), "id")
        return TAGS.firstOrNull { it.equals(t, true) } ?: TAGS.firstOrNull { it.equals(l.language.replace("iw", "he").replace("in", "id"), true) } ?: t
    }

    private fun prefs(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
}
