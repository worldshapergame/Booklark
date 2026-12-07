package com.brainiac.booklark.voices

import java.text.Normalizer
import java.util.Locale

/**
 * Text as Supertonic 3 reads it. The clean-up is the one Supertone's own SDK (MIT licence) does before its model sees
 * text, so the model gets what it was trained on: NFKD letters, plain quotes and dashes, no emoji, a closing mark, and
 * the language as a tag around it.
 */
object SupertonicText {
    /** The languages Supertonic 3 speaks, as its codes (ISO 639-1). */
    val LANGUAGES = listOf(
        "en", "ko", "ja", "ar", "bg", "cs", "da", "de", "el", "es", "et", "fi", "fr", "hi", "hr", "hu", "id", "it",
        "lt", "lv", "nl", "pl", "pt", "ro", "ru", "sk", "sl", "sv", "tr", "uk", "vi",
    )

    /** Supertonic's code for a BCP-47 [tag] ("it-IT" is "it"), or null when it doesn't speak the language. */
    fun language(tag: String): String? {
        val l = Locale.forLanguageTag(tag).language.lowercase()
        val code = when (l) {
            "in" -> "id" // the old code for Indonesian, which older Javas still give
            else -> l
        }
        return code.takeIf { it in LANGUAGES }
    }

    /** The longest stretch it is given at once, in characters: Korean and Japanese pack more into each. */
    fun maxChunk(language: String) = if (language == "ko" || language == "ja") 120 else 300

    private val EMOJI = Regex(
        "[\\x{1F600}-\\x{1F64F}\\x{1F300}-\\x{1F5FF}\\x{1F680}-\\x{1F6FF}\\x{1F700}-\\x{1F77F}\\x{1F780}-\\x{1F7FF}" +
            "\\x{1F800}-\\x{1F8FF}\\x{1F900}-\\x{1F9FF}\\x{1FA00}-\\x{1FA6F}\\x{1FA70}-\\x{1FAFF}\\x{2600}-\\x{26FF}" +
            "\\x{2700}-\\x{27BF}\\x{1F1E6}-\\x{1F1FF}]+",
    )
    private val SYMBOLS = linkedMapOf(
        "–" to "-", "‑" to "-", "—" to "-", "¯" to " ", "_" to " ",
        "“" to "\"", "”" to "\"", "‘" to "'", "’" to "'", "´" to "'", "`" to "'",
        "[" to " ", "]" to " ", "|" to " ", "/" to " ", "#" to " ", "→" to " ", "←" to " ",
    )
    private val SPECIAL = Regex("[♥☆♡©\\\\]")
    private val EXPRESSIONS = linkedMapOf("@" to " at ", "e.g.," to "for example, ", "i.e.," to "that is, ")
    private val SPACE_BEFORE = Regex(" ([,.!?;:'])")
    private val REPEATED_QUOTES = Regex("([\"'`])\\1+")
    private val SPACES = Regex("\\s+")
    private val ENDING = Regex("[.!?;:,'\"')\\]}…。」』】〉》›»]$")

    /** [text] cleaned up and tagged with [language] (one of [LANGUAGES]), as the model reads it. */
    fun prepare(text: String, language: String): String {
        require(language in LANGUAGES) { "Supertonic doesn't speak $language" }
        var t = Normalizer.normalize(text, Normalizer.Form.NFKD)
        t = EMOJI.replace(t, "")
        for ((a, b) in SYMBOLS) t = t.replace(a, b)
        t = SPECIAL.replace(t, "")
        for ((a, b) in EXPRESSIONS) t = t.replace(a, b)
        t = SPACE_BEFORE.replace(t, "$1")
        t = REPEATED_QUOTES.replace(t, "$1")
        t = SPACES.replace(t, " ").trim()
        if (!ENDING.containsMatchIn(t)) t += "."
        return "<$language>$t</$language>"
    }

    /** The model's numbers for [prepared] text, by [indexer] (a code point's number, or -1 for none): unknown letters are left out. */
    fun ids(prepared: String, indexer: IntArray): LongArray {
        val out = LongArray(prepared.length)
        var n = 0
        var i = 0
        while (i < prepared.length) {
            val c = prepared.codePointAt(i)
            i += Character.charCount(c)
            val id = if (c < indexer.size) indexer[c] else -1
            if (id >= 0) out[n++] = id.toLong()
        }
        return out.copyOf(n)
    }

    /**
     * [text] in stretches of at most [max] characters, as ranges of it: whole when it fits, else at sentence ends,
     * then at commas and the like, then between words. Every letter is in one of them; spaces between may not be.
     */
    fun chunks(text: String, max: Int): List<IntRange> {
        val all = trimmed(text, 0, text.length) ?: return emptyList()
        if (all.last - all.first + 1 <= max) return listOf(all)
        val out = ArrayList<IntRange>()
        split(text, all, max, 0, out)
        return out
    }

    /** Where [r] may be cut, from the strongest kind of place to the weakest. */
    private val CUTS = listOf(
        Regex("(?<=[.!?…。！？])\\s+"),
        Regex("(?<=[,;:、，；：])\\s*"),
        Regex("\\s+"),
    )

    private fun split(text: String, r: IntRange, max: Int, level: Int, out: MutableList<IntRange>) {
        if (r.last - r.first + 1 <= max) { out += r; return }
        if (level >= CUTS.size) {
            // one word longer than a stretch: cut it where it must be
            var s = r.first
            while (s <= r.last) { val e = minOf(r.last, s + max - 1); out += s..e; s = e + 1 }
            return
        }
        // the pieces between cuts, packed together while they fit
        val pieces = ArrayList<IntRange>()
        var start = r.first
        for (m in CUTS[level].findAll(text.substring(r.first, r.last + 1))) {
            val end = r.first + m.range.first
            if (end > start) trimmed(text, start, end)?.let(pieces::add)
            start = r.first + m.range.last + 1
        }
        trimmed(text, start, r.last + 1)?.let(pieces::add)
        var current: IntRange? = null
        for (p in pieces) {
            val c = current
            current = when {
                c == null -> p
                p.last - c.first + 1 <= max -> c.first..p.last
                else -> { flush(text, c, max, level, out); p }
            }
        }
        current?.let { flush(text, it, max, level, out) }
    }

    private fun flush(text: String, r: IntRange, max: Int, level: Int, out: MutableList<IntRange>) =
        if (r.last - r.first + 1 <= max) out += r else split(text, r, max, level + 1, out)

    private fun trimmed(text: String, from: Int, until: Int): IntRange? {
        var a = from
        var b = until
        while (a < b && text[a].isWhitespace()) a++
        while (b > a && text[b - 1].isWhitespace()) b--
        return if (a < b) a until b else null
    }
}
