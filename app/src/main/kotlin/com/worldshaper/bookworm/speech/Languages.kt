package com.worldshaper.bookworm.speech

import com.google.android.gms.tasks.Tasks
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.worldshaper.bookworm.core.speech.LanguageGuesser
import java.util.Locale
import java.util.MissingResourceException
import java.util.concurrent.TimeUnit

/** ML Kit's language identification, which runs on the phone (its model is in the app). */
class PhoneLanguageGuesser : LanguageGuesser {
    private val client by lazy {
        LanguageIdentification.getClient(LanguageIdentificationOptions.Builder().setConfidenceThreshold(0.05f).build())
    }

    override fun guess(text: String): List<Pair<String, Float>> = runCatching {
        Tasks.await(client.identifyPossibleLanguages(text), 3, TimeUnit.SECONDS).map { it.languageTag to it.confidence }
    }.getOrDefault(emptyList())
}

/**
 * A book's language as a BCP-47 tag, however its file names it: "en", "en_US", "eng", "English", "Italiano". The
 * phone's language when it names none that is known.
 */
fun languageTag(raw: String?): String {
    val fallback = Locale.getDefault().language.ifEmpty { "en" }
    val t = raw?.trim()?.replace('_', '-')?.takeIf { it.isNotEmpty() } ?: return fallback
    val locale = Locale.forLanguageTag(t)
    val lang = locale.language
    if (lang.length == 2) return locale.toLanguageTag()
    // three letters ("eng", "ita") or a name ("English", "Italiano")
    val lower = t.lowercase()
    for (l in Locale.getAvailableLocales()) {
        if (l.language.isEmpty()) continue
        val iso3 = try { l.isO3Language } catch (_: MissingResourceException) { "" }
        if (iso3 == lower || l.getDisplayLanguage(Locale.ENGLISH).lowercase() == lower || l.getDisplayLanguage(l).lowercase() == lower) return l.language
    }
    return fallback
}

/** A language's name in the phone's language: "it" is "Italian". */
fun languageName(tag: String): String =
    Locale.forLanguageTag(tag).getDisplayLanguage(Locale.getDefault()).replaceFirstChar { it.titlecase() }.ifEmpty { tag }
