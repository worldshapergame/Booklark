package com.brainiac.booklark.speech

import com.brainiac.booklark.core.speech.LanguageGuesser
import com.brainiac.booklark.nativelib.Cld2
import java.util.Locale
import java.util.MissingResourceException

/**
 * Language identification on the phone, with CLD2 (in the app's native library). Its shares of the text become the
 * guesses' confidence, halved when CLD2 isn't sure, so a short or mixed piece doesn't change the voice on its own.
 * The book's language is not given to CLD2 as a hint: [com.brainiac.booklark.core.speech.Languages] already
 * leans towards it, and the hint would turn a short reply in the passage's language ("Oui.") into the book's.
 */
class PhoneLanguageGuesser : LanguageGuesser {
    override fun guess(text: String): List<Pair<String, Float>> = runCatching {
        val result = Cld2.detect(text)
        val total = result.languages.sumOf { it.second.toDouble() }.toFloat()
        if (total <= 0f) emptyList()
        else result.languages.map { (tag, share) -> tag to share / total * (if (result.reliable) 1f else 0.5f) }
    }.getOrDefault(emptyList())
}

/**
 * A book's language as a BCP-47 tag, however its file names it: "en", "en_US", "eng", "English", "Italiano". The
 * phone's language when it names none that is known.
 */
fun languageTag(raw: String?): String = knownLanguageTag(raw) ?: Locale.getDefault().language.ifEmpty { "en" }

/** [languageTag], or null when [raw] names no language that is known. */
fun knownLanguageTag(raw: String?): String? {
    val t = raw?.trim()?.replace('_', '-')?.takeIf { it.isNotEmpty() } ?: return null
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
    return null
}

/** A language's name in the phone's language: "it" is "Italian". */
fun languageName(tag: String): String =
    Locale.forLanguageTag(tag).getDisplayLanguage(Locale.getDefault()).replaceFirstChar { it.titlecase() }.ifEmpty { tag }
