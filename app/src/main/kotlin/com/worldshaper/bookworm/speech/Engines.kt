package com.worldshaper.bookworm.speech

import java.util.Locale

/**
 * Speech as sound: 16-bit mono PCM at [rate] samples a second, and where each word of the text said begins in it.
 */
class Sound(val pcm: ShortArray, val rate: Int, val words: List<WordAt>) {
    val millis: Long get() = pcm.size * 1000L / rate.coerceAtLeast(1)
}

/** Letters [start] until [end] of the text said begin to be heard at sample [frame]. */
data class WordAt(val start: Int, val end: Int, val frame: Int)

/** A voice of an engine: [id] is the engine's own name for it, [language] a BCP-47 tag. */
data class Voice(
    val engine: String, val id: String, val name: String, val language: String,
    val online: Boolean = false, val female: Boolean? = null, val quality: Int = 0,
) {
    /** How it is stored in the settings: "engine:id". */
    val key get() = "$engine:$id"

    /** The language's name and the voice's own name: "Italian (Italy) · Isabella". */
    val label: String get() {
        val l = Locale.forLanguageTag(language)
        return "${l.getDisplayName(Locale.getDefault()).replaceFirstChar { it.titlecase() }} · $name"
    }
}

/** An engine couldn't say something now: no connection, refused, no voice for the language. Another one is tried. */
class SpeechUnavailable(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Something that turns text into speech. */
interface SpeechEngine {
    val id: String

    /** Its voices; online ones only when they can be reached. */
    suspend fun voices(): List<Voice>

    /** [text] said by [voice] at [speed] times its pace and [pitch] times its pitch. Throws [SpeechUnavailable]. */
    suspend fun say(text: String, voice: Voice, speed: Float, pitch: Float): Sound

    /** Lets go of what it holds (a connection, a model). */
    fun close() {}
}

/** Whether [voice] speaks [language]: the same language, the region too when both have one. */
internal fun speaks(voice: Voice, language: String): Boolean {
    val a = Locale.forLanguageTag(voice.language)
    val b = Locale.forLanguageTag(language)
    if (!a.language.equals(b.language, ignoreCase = true)) return false
    return b.country.isEmpty() || a.country.isEmpty() || a.country.equals(b.country, ignoreCase = true)
}

/**
 * The voice for [language] among [voices]: the one chosen in the settings ([chosen], a [Voice.key]) if it is there,
 * else the best of that language, from the phone's region when there is one (an Italian in Italy gets Italian from
 * Italy, an English reader in Britain British English).
 */
internal fun pickVoice(voices: List<Voice>, language: String, chosen: String?, region: String = Locale.getDefault().country): Voice? {
    chosen?.let { k -> voices.firstOrNull { it.key == k && speaks(it, language) }?.let { return it } }
    val same = voices.filter { speaks(it, language) }
    if (same.isEmpty()) return null
    val tagRegion = Locale.forLanguageTag(language).country
    return same.maxWithOrNull(
        compareBy<Voice>(
            { tagRegion.isNotEmpty() && Locale.forLanguageTag(it.language).country.equals(tagRegion, true) },
            { Locale.forLanguageTag(it.language).country.equals(region, true) },
            // the region a language is mostly spoken in, when the phone's isn't one of them
            { Locale.forLanguageTag(it.language).country.equals(HOME[Locale.forLanguageTag(language).language], true) },
            { it.quality },
            { it.female == true },
        ),
    )
}

/** Where a language's voices are most at home, when nothing else says. */
private val HOME = mapOf(
    "en" to "US", "it" to "IT", "fr" to "FR", "de" to "DE", "es" to "ES", "pt" to "BR", "ru" to "RU", "zh" to "CN",
    "ja" to "JP", "ko" to "KR", "ar" to "SA", "nl" to "NL", "sv" to "SE", "pl" to "PL", "el" to "GR", "he" to "IL",
    "hi" to "IN", "tr" to "TR", "uk" to "UA", "cs" to "CZ", "da" to "DK", "fi" to "FI", "nb" to "NO", "hu" to "HU",
)
