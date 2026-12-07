package com.brainiac.booklark.speech

import java.util.Locale

/**
 * Speech as sound: 16-bit mono PCM at [rate] samples a second, and where each word of the text said begins in it.
 */
class Sound(val pcm: ShortArray, val rate: Int, val words: List<WordAt>) {
    val millis: Long get() = pcm.size * 1000L / rate.coerceAtLeast(1)
}

/** Letters [start] until [end] of the text said begin to be heard at sample [frame]. */
data class WordAt(val start: Int, val end: Int, val frame: Int)

/**
 * A voice of an engine: [id] is the engine's own name for it, [language] a BCP-47 tag. A [multilingual] voice says
 * other languages too, in their own pronunciation. Voices of an engine with the same [persona] are one speaker in
 * different languages (Supertonic's Female 1 speaks each of its languages).
 */
data class Voice(
    val engine: String, val id: String, val name: String, val language: String,
    val online: Boolean = false, val female: Boolean? = null, val quality: Int = 0, val multilingual: Boolean = false,
    val persona: String? = null,
) {
    /** How it is stored in the settings: "engine:id". */
    val key get() = "$engine:$id"

    /** The language's name and the voice's own name: "Italian (Italy) · Giulia". */
    val label: String get() {
        val l = Locale.forLanguageTag(language)
        return "${l.getDisplayName(Locale.getDefault()).replaceFirstChar { it.titlecase() }} · $name"
    }
}

/**
 * An engine couldn't say something now: no connection, refused, no voice for the language. Another one is tried.
 * When [engineDown] the engine itself can't be reached, and is left alone for a while.
 */
class SpeechUnavailable(message: String, cause: Throwable? = null, val engineDown: Boolean = false) : Exception(message, cause)

/** Something that turns text into speech. */
interface SpeechEngine {
    val id: String

    /** It needs a connection. */
    val online: Boolean get() = false

    /** Its voices; online ones only when they can be reached. */
    suspend fun voices(): List<Voice>

    /** [text] said by [voice] at [speed] times its pace and [pitch] times its pitch. Throws [SpeechUnavailable]. */
    suspend fun say(text: String, voice: Voice, speed: Float, pitch: Float): Sound

    /**
     * Who made [voice] and under which licence, for where speech made with it is shared (an audiobook's description);
     * null when nothing needs saying.
     */
    fun credit(voice: Voice): String? = null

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
 * else the best of that language: from the language's own region when it has one, then from the phone's (an Italian
 * in Italy gets Italian from Italy, an English reader in Britain British English); another region's rather than none.
 */
internal fun pickVoice(voices: List<Voice>, language: String, chosen: String?, region: String = Locale.getDefault().country): Voice? {
    chosen?.let { k -> voices.firstOrNull { it.key == k && speaks(it, language) }?.let { return it } }
    val same = voices.filter { sameLanguage(it.language, language) }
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

/**
 * Who says a passage in [language] of a book in [book], in the order to try them. [lists] are the voices of the
 * engines that can be used now, the preferred engine first; [chosen] the one voice chosen to read everything (a
 * [Voice.key]), if any. The reading voice is the chosen one, or, with none chosen (or it can't be used now), the best
 * for the book's language.
 * 1. the reading voice, when it speaks the passage's language (whatever the region) or is multilingual;
 * 2. else its twin in that language: the same engine's voice of the same persona, or of the same sex;
 * 3. each engine's best for the language.
 * When nothing says the language at all, the same for the book's language.
 */
internal fun candidates(lists: List<List<Voice>>, language: String, book: String, chosen: String?): List<Voice> {
    val all = lists.flatten()
    val reading = chosen?.let { k -> all.firstOrNull { it.key == k } } ?: lists.firstNotNullOfOrNull { pickVoice(it, book, null) }
    val out = LinkedHashSet<Voice>()
    fun add(lang: String) {
        if (reading != null) {
            if (reading.multilingual || sameLanguage(reading.language, lang)) out += reading
            else twin(all, reading, lang)?.let { out += it }
        }
        for (l in lists) pickVoice(l, lang, null)?.let { out += it }
    }
    add(language)
    if (out.isEmpty()) add(book)
    return out.toList()
}

/** The voice of [voice]'s engine that is most like it in [language]: the same persona, else the same sex. */
internal fun twin(all: List<Voice>, voice: Voice, language: String): Voice? {
    val own = all.filter { it.engine == voice.engine && sameLanguage(it.language, language) }
    return voice.persona?.let { p -> pickVoice(own.filter { it.persona == p }, language, null) }
        ?: voice.female?.let { f -> pickVoice(own.filter { it.female == f }, language, null) }
}

/** Whether [a] and [b] are the same language, whatever their regions. */
internal fun sameLanguage(a: String, b: String) = Locale.forLanguageTag(a).language.equals(Locale.forLanguageTag(b).language, ignoreCase = true)

/**
 * Engines that failed are left alone for a while: 30 seconds, then twice as long each time it fails again, up to five
 * minutes; once one works again it is forgiven. Times are from [clock], in ms.
 */
internal class Backoff(private val clock: () -> Long, private val first: Long = 30_000L, private val most: Long = 300_000L) {
    private class Rest(val until: Long, val wait: Long)
    private val resting = HashMap<String, Rest>()

    @Synchronized fun ready(engine: String): Boolean = resting[engine]?.let { clock() >= it.until } ?: true

    /** [engine] failed: whether it was working until now (the first failure since it last worked). */
    @Synchronized fun failed(engine: String): Boolean {
        val before = resting[engine]
        val wait = before?.let { (it.wait * 2).coerceAtMost(most) } ?: first
        resting[engine] = Rest(clock() + wait, wait)
        return before == null
    }

    /** [engine] worked: whether it had been failing. */
    @Synchronized fun worked(engine: String): Boolean = resting.remove(engine) != null

    @Synchronized fun forget(engine: String) { resting.remove(engine) }
}
