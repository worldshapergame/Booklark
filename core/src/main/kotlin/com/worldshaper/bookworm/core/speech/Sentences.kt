package com.worldshaper.bookworm.core.speech

/**
 * Splitting text into sentences to say one at a time. A full stop after an abbreviation ("Mr.", "e.g.") or an
 * initial ("J. R. R.") doesn't end one; a line break (verse, an address) does. Sentences too long to say in one
 * breath are split again where a clause ends.
 */
object Sentences {
    /** Sentences longer than this are split where a clause ends. */
    const val LONGEST = 280

    private const val ENDS = ".!?…。！？"
    private const val WIDE_ENDS = "。！？"
    private const val CLOSERS = "\"'”’»)]」』"
    private const val OPENERS = "\"'“‘«([¿¡「『—–-"

    private val ABBREVIATIONS = setOf(
        "mr", "mrs", "ms", "dr", "st", "prof", "sr", "jr", "vs", "etc", "eg", "ie", "cf", "no", "vol", "vols", "p", "pp",
        "ch", "chap", "fig", "figs", "ed", "eds", "trans", "rev", "gen", "col", "capt", "lt", "sgt", "mt", "ft", "approx",
        "dept", "est", "inc", "ltd", "co", "corp", "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep", "sept", "oct",
        "nov", "dec", "mme", "mlle", "mm", "hr", "fr", "frau", "sig", "sra", "sr", "dott", "dott.ssa", "sig.ra", "sgr",
        "z.b", "bzw", "usw", "ca", "vgl", "s", "art", "nr", "op", "al",
    )

    /** The sentences of [text], as ranges of it without the spaces around them. */
    fun split(text: CharSequence, longest: Int = LONGEST): List<IntRange> {
        val out = ArrayList<IntRange>()
        var start = 0
        var i = 0
        fun end(at: Int) {
            trimmed(text, start, at)?.let { r -> clauses(text, r, longest, out) }
            start = at
        }
        while (i < text.length) {
            val c = text[i]
            if (c == '\n') { end(i); i++; continue }
            if (c in ENDS) {
                var j = i + 1
                while (j < text.length && (text[j] in ENDS || text[j] in CLOSERS)) j++
                if (c in WIDE_ENDS) { end(j); i = j; continue }
                if (j >= text.length) break
                if (!text[j].isWhitespace()) { i = j; continue }
                var k = j
                while (k < text.length && text[k].isWhitespace() && text[k] != '\n') k++
                val next = text.getOrNull(k)
                val newSentence = next == null || next == '\n' || next.isUpperCase() || next.isDigit() || next in OPENERS || !next.isLetter()
                if (newSentence && !(c == '.' && j == i + 1 && abbreviated(text, i))) { end(j); i = k; continue }
                i = j
                continue
            }
            i++
        }
        end(text.length)
        return out
    }

    /** Whether the full stop at [dot] ends an abbreviation or an initial, not a sentence. */
    private fun abbreviated(text: CharSequence, dot: Int): Boolean {
        var a = dot
        while (a > 0 && (text[a - 1].isLetter() || text[a - 1] == '.')) a--
        val word = text.subSequence(a, dot).toString()
        if (word.isEmpty()) return false
        val letters = word.replace(".", "")
        // an initial ("J.") or letters with stops between them ("e.g.", "U.S.")
        if (letters.length == 1 && letters[0].isUpperCase()) return true
        if (word.contains('.') && letters.length <= 4) return true
        return word.lowercase() in ABBREVIATIONS || letters.lowercase() in ABBREVIATIONS
    }

    private fun trimmed(text: CharSequence, from: Int, to: Int): IntRange? {
        var a = from
        var b = to
        while (a < b && text[a].isWhitespace()) a++
        while (b > a && text[b - 1].isWhitespace()) b--
        return if (a < b) a until b else null
    }

    /** [r] split where clauses end until no part is longer than [longest]. */
    private fun clauses(text: CharSequence, r: IntRange, longest: Int, out: MutableList<IntRange>) {
        var from = r.first
        val to = r.last + 1
        while (to - from > longest) {
            val cut = cut(text, from, from + longest)
            trimmed(text, from, cut)?.let { out += it }
            from = cut
        }
        trimmed(text, from, to)?.let { out += it }
    }

    /** Where to break the text between [from] and [limit]: after a semicolon, colon, dash or comma, or at a space. */
    private fun cut(text: CharSequence, from: Int, limit: Int): Int {
        val least = from + (limit - from) / 3
        for (marks in listOf(";", ":", "—–", ",")) {
            for (i in limit - 1 downTo least) {
                if (text[i] in marks && i + 1 < text.length && text[i + 1].isWhitespace()) return i + 1
                if (text[i] in "—–" && marks == "—–" && i > 0 && text[i - 1].isWhitespace()) return i
            }
        }
        for (i in limit - 1 downTo least) if (text[i].isWhitespace()) return i
        return limit
    }
}
