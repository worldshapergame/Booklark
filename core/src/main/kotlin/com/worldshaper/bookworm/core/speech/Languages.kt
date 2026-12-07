package com.worldshaper.bookworm.core.speech

import java.lang.Character.UnicodeScript

/**
 * Guesses which language a piece of text is in (ML Kit's language identification on the phone): BCP-47 tags with how
 * sure it is of each (0..1), likeliest first. "und" or nothing when it can't tell.
 */
fun interface LanguageGuesser {
    fun guess(text: String): List<Pair<String, Float>>
}

/** Letters [start] until [end] of a sentence, to be said in [language]. */
data class Segment(val start: Int, val end: Int, val language: String)

/**
 * Which language each part of a sentence is in, so each is read by a voice that speaks it. A sentence is split where
 * the script changes (Latin, Cyrillic, Chinese and Japanese, Arabic...), and words in the book's own script are
 * split again at quotations and brackets, where a passage in another language usually is. A part is said in another
 * language than the book's only when it is long enough to tell and the guess is sure; then a few words more in that
 * language (a short reply, a name) keep its voice, while single foreign words and names in the book's own text don't
 * change it.
 */
class Languages(book: String, private val guesser: LanguageGuesser? = null) {
    /** The book's language, as a BCP-47 tag ("en", "it", "zh"). */
    val book: String = book.ifBlank { "en" }
    private val bookScript = scriptOf(this.book)

    /** The language of the passage being read when it isn't the book's. */
    private var passage: String? = null

    fun segments(text: CharSequence): List<Segment> {
        val runs = scriptRuns(text)
        val out = ArrayList<Segment>()
        for (r in runs) {
            if (r.script == bookScript || r.script == null) {
                // the book's own script: quotations and brackets may be in another language using it
                for ((a, b) in clauses(text, r.start, r.end)) out += Segment(a, b, sameScript(text.subSequence(a, b).toString()))
            } else {
                out += Segment(r.start, r.end, otherScript(r.script, text.subSequence(r.start, r.end).toString()))
            }
        }
        return merge(out, text)
    }

    /** The language of a part in the book's own script. */
    private fun sameScript(text: String): String {
        val g = guesser ?: return book
        val words = words(text)
        val guesses = usable(g.guess(text)).filter { scriptOf(it.first) == bookScript }
        val top = guesses.firstOrNull()
        val foreign = top != null && !sameLanguage(top.first, book)
        return when {
            // long enough to tell, and sure of it: a passage in another language
            words >= 3 && foreign && top!!.second >= 0.8f && (guesses.firstOrNull { sameLanguage(it.first, book) }?.second ?: 0f) < 0.15f ->
                top.first.also { passage = it }
            // a few words more of the passage being read ("Oui." after a French sentence)
            words < 3 && passage != null && guesses.any { sameLanguage(it.first, passage!!) && it.second >= 0.3f } -> passage!!
            else -> { if (words >= 3) passage = null; book }
        }
    }

    /** The language of a part in another script than the book's. */
    private fun otherScript(script: Script, text: String): String {
        val default = script.language(book)
        val g = guesser ?: return default
        if (words(text) < 2 && script != Script.HAN) return default
        val top = usable(g.guess(text)).firstOrNull { scriptOf(it.first) == script || (script == Script.HAN && it.first.startsWith("ja")) }
        return if (top != null && top.second >= 0.5f) top.first else default
    }

    /** Segments next to each other in the same language joined, and the spaces between them given to the first. */
    private fun merge(segments: List<Segment>, text: CharSequence): List<Segment> {
        val out = ArrayList<Segment>()
        for (s in segments) {
            val last = out.lastOrNull()
            if (last != null && last.language == s.language) out[out.size - 1] = last.copy(end = s.end)
            else out += s
        }
        // a segment without a letter in it (a number, a dash) goes with the one before
        val kept = ArrayList<Segment>()
        for (s in out) {
            val last = kept.lastOrNull()
            if (last != null && (s.start until s.end).none { text[it].isLetter() }) kept[kept.size - 1] = last.copy(end = s.end)
            else if (last != null && last.language == s.language) kept[kept.size - 1] = last.copy(end = s.end)
            else kept += s
        }
        return kept
    }

    private class Run(val start: Int, var end: Int, val script: Script?)

    /** [text] split where its script changes; spaces, numbers and punctuation go with the letters before them. */
    private fun scriptRuns(text: CharSequence): List<Run> {
        val out = ArrayList<Run>()
        var i = 0
        while (i < text.length) {
            val cp = Character.codePointAt(text, i)
            val n = Character.charCount(cp)
            val s = scriptOf(cp)
            val last = out.lastOrNull()
            when {
                last == null -> out += Run(i, i + n, s)
                s == null || s == last.script -> last.end = i + n
                last.script == null -> out[out.size - 1] = Run(last.start, i + n, s)
                // kanji and kana are both Japanese
                (s == Script.KANA && last.script == Script.HAN) || (s == Script.HAN && last.script == Script.KANA) ->
                    out[out.size - 1] = Run(last.start, i + n, Script.KANA)
                else -> out += Run(i, i + n, s)
            }
            i += n
        }
        return out
    }

    /** [start] until [end] split at quotations and brackets that hold a few words. */
    private fun clauses(text: CharSequence, start: Int, end: Int): List<Pair<Int, Int>> {
        if (guesser == null) return listOf(start to end)
        val out = ArrayList<Pair<Int, Int>>()
        var from = start
        var i = start
        while (i < end) {
            val close = PAIRS[text[i]]
            if (close != null && (text[i] != '\'' || i == start || !text[i - 1].isLetter())) {
                val j = (i + 1 until end).firstOrNull { text[it] == close && (close != '\'' || it + 1 >= end || !text[it + 1].isLetter()) }
                if (j != null && words(text.subSequence(i + 1, j)) >= 2) {
                    if (i > from) out += from to i
                    out += i to j + 1
                    from = j + 1
                    i = j + 1
                    continue
                }
            }
            i++
        }
        if (from < end) out += from to end
        return out.filter { (a, b) -> b > a }
    }

    internal enum class Script(private val default: String) {
        LATIN("en"), CYRILLIC("ru"), GREEK("el"), ARABIC("ar"), HEBREW("he"), HAN("zh"), KANA("ja"), HANGUL("ko"),
        THAI("th"), DEVANAGARI("hi"), BENGALI("bn"), TAMIL("ta"), TELUGU("te"), GEORGIAN("ka"), ARMENIAN("hy"), OTHER("en");

        /** The language a part in this script is in when nothing better is known: the book's, if it is written so. */
        fun language(book: String): String = when {
            scriptOf(book) == this -> book
            this == HAN && book.startsWith("ja") -> book
            else -> default
        }
    }

    companion object {
        private val PAIRS = mapOf('"' to '"', '“' to '”', '„' to '“', '«' to '»', '»' to '«', '‘' to '’', '\'' to '\'', '(' to ')', '[' to ']', '「' to '」', '『' to '』')

        internal fun scriptOf(cp: Int): Script? = when (UnicodeScript.of(cp)) {
            UnicodeScript.COMMON, UnicodeScript.INHERITED, UnicodeScript.UNKNOWN -> null
            UnicodeScript.LATIN -> Script.LATIN
            UnicodeScript.CYRILLIC -> Script.CYRILLIC
            UnicodeScript.GREEK -> Script.GREEK
            UnicodeScript.ARABIC -> Script.ARABIC
            UnicodeScript.HEBREW -> Script.HEBREW
            UnicodeScript.HAN -> Script.HAN
            UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA -> Script.KANA
            UnicodeScript.HANGUL -> Script.HANGUL
            UnicodeScript.THAI -> Script.THAI
            UnicodeScript.DEVANAGARI -> Script.DEVANAGARI
            UnicodeScript.BENGALI -> Script.BENGALI
            UnicodeScript.TAMIL -> Script.TAMIL
            UnicodeScript.TELUGU -> Script.TELUGU
            UnicodeScript.GEORGIAN -> Script.GEORGIAN
            UnicodeScript.ARMENIAN -> Script.ARMENIAN
            else -> Script.OTHER
        }

        /** The script language [tag] is written in. */
        internal fun scriptOf(tag: String): Script {
            val t = tag.lowercase()
            if (t.endsWith("-latn")) return Script.LATIN
            return when (t.substringBefore('-')) {
                "ru", "uk", "bg", "sr", "be", "mk", "kk", "ky", "tg", "mn" -> Script.CYRILLIC
                "el" -> Script.GREEK
                "ar", "fa", "ur", "ps", "ug" -> Script.ARABIC
                "he", "yi", "iw" -> Script.HEBREW
                "zh" -> Script.HAN
                "ja" -> Script.KANA
                "ko" -> Script.HANGUL
                "th" -> Script.THAI
                "hi", "mr", "ne", "sa" -> Script.DEVANAGARI
                "bn", "as" -> Script.BENGALI
                "ta" -> Script.TAMIL
                "te" -> Script.TELUGU
                "ka" -> Script.GEORGIAN
                "hy" -> Script.ARMENIAN
                else -> Script.LATIN
            }
        }

        /** Guesses that name a language: not "und", not a language written in another script than its own ("ru-Latn"). */
        private fun usable(guesses: List<Pair<String, Float>>) =
            guesses.filter { (tag, _) -> tag != "und" && !tag.endsWith("-Latn", ignoreCase = true) }.sortedByDescending { it.second }

        private fun sameLanguage(a: String, b: String) = a.substringBefore('-').equals(b.substringBefore('-'), ignoreCase = true)

        /** Words in [text]; each Chinese or Japanese character counts as one. */
        internal fun words(text: CharSequence): Int {
            var n = 0
            var inWord = false
            for (c in text) {
                val cjk = c.code in 0x3040..0x30FF || c.code in 0x4E00..0x9FFF || c.code in 0xAC00..0xD7AF
                if (cjk) { n++; inWord = false; continue }
                if (c.isLetter()) { if (!inWord) n++; inWord = true } else if (c != '\'' && c != '’' && c != '-') inWord = false
            }
            return n
        }
    }
}
