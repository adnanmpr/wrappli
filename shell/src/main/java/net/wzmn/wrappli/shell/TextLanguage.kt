package net.wzmn.wrappli.shell

import android.content.Context
import android.os.Build
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage as Detected

/** The language of a text, as Android finds it on the device itself (Android 10+, and only where it has a language model). */
object TextLanguage {
    /** Language tags and how likely each is (0–1), likeliest first; empty: not known. Not on the main thread. */
    fun of(ctx: Context, text: String): List<Pair<String, Float>> {
        if (Build.VERSION.SDK_INT < 29 || text.isBlank()) return emptyList()
        return runCatching {
            val found = ctx.getSystemService(TextClassificationManager::class.java).textClassifier.detectLanguage(Detected.Request.Builder(text.take(2000)).build())
            (0 until found.localeHypothesisCount).map { found.getLocale(it) }.map { chromeTag(it.toLanguageTag()) to found.getConfidenceScore(it) }.filter { it.first != "und" }
        }.getOrDefault(emptyList())
    }

    /** As Chrome names languages: `fr`, and only Chinese with its kind. */
    fun chromeTag(tag: String): String {
        val l = java.util.Locale.forLanguageTag(tag.trim().replace('_', '-'))
        return when (val p = l.toLanguageTag().substringBefore('-').lowercase()) {
            "zh" -> if (l.script == "Hant" || l.country in setOf("TW", "HK", "MO")) "zh-TW" else "zh-CN"
            else -> p
        }
    }
}
