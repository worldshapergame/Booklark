package com.worldshaper.bookworm.core.text

import java.text.BreakIterator
import java.util.Locale

/**
 * A passage of a book, kept so it is found again after the book is laid out differently (another font size, other
 * margins): the words themselves and a little of what comes before and after them.
 */
data class TextQuote(val exact: String, val prefix: String, val suffix: String)

/**
 * A page's text with the differences between layouts smoothed out: every run of spaces and line breaks is one space,
 * and a word broken with a hyphen at the end of a line is joined up again. [map] gives, for every character of
 * [text], where it came from in the original.
 */
class Normalized(original: String) {
    val text: String
    val map: IntArray

    init {
        val sb = StringBuilder(original.length)
        val m = IntArray(original.length + 1)
        var n = 0
        var i = 0
        while (i < original.length) {
            val c = original[i]
            // a hyphen at a line's end: the word goes on after the break
            if ((c == '-' || c == '­' || c == '‐') && i + 1 < original.length && original[i + 1] == '\n') {
                i += 2
                while (i < original.length && original[i] == ' ') i++
                continue
            }
            if (c == '­') { i++; continue }
            if (c.isWhitespace()) {
                if (sb.isNotEmpty() && sb.last() != ' ') { sb.append(' '); m[n++] = i }
                i++
                continue
            }
            sb.append(c); m[n++] = i
            i++
        }
        while (sb.isNotEmpty() && sb.last() == ' ') { sb.setLength(sb.length - 1); n-- }
        text = sb.toString()
        map = m.copyOf(n + 1).also { it[n] = original.length }
    }

    /** The range of the original text that [start] until [end] of the normalised text came from. */
    fun original(start: Int, end: Int): IntRange {
        if (end <= start) return IntRange.EMPTY
        return map[start]..map[end - 1]
    }
}

/** Which part of a passage a page holds. */
enum class QuotePart { WHOLE, BEGINNING, ENDING }

/** A passage found on a page: [range] of the page's text, and how many letters of its surroundings agree. */
data class QuoteMatch(val range: IntRange, val context: Int, val part: QuotePart)

object Quotes {
    /** How much is kept on either side of a quote to tell apart passages with the same words. */
    const val CONTEXT = 32

    /** The shortest piece of a quote that counts as the part of it on a page, when it runs over the page's end. */
    const val MIN_PART = 12

    /** The quote for [start] until [end] of a page's [text]. */
    fun make(text: String, start: Int, end: Int): TextQuote {
        val before = Normalized(text.substring(0, start)).text
        val exact = Normalized(text.substring(start, end)).text
        val after = Normalized(text.substring(end)).text
        return TextQuote(exact, before.takeLast(CONTEXT).trimStart(), after.take(CONTEXT).trimEnd())
    }

    /**
     * Where [quote] is in a page's [text], as a range of the original characters; null when it isn't there. When the
     * passage runs over from the page before or onto the next one, the part on this page is found.
     */
    fun locate(quote: TextQuote, text: String): IntRange? = find(quote, text)?.range

    /** Like [locate], and also how well the passage's surroundings agree and which part of it is on the page. */
    fun find(quote: TextQuote, text: String): QuoteMatch? {
        val page = Normalized(text)
        val t = page.text
        val q = Normalized(quote.exact).text
        if (q.isEmpty() || t.isEmpty()) return null

        // the whole passage, more than once perhaps: the one whose surroundings match best
        var best = -1
        var bestScore = -1
        var at = t.indexOf(q)
        while (at >= 0) {
            val score = commonSuffix(t.substring(0, at).trimEnd(), quote.prefix) + commonPrefix(t.substring(at + q.length).trimStart(), quote.suffix)
            if (score > bestScore) { best = at; bestScore = score }
            at = t.indexOf(q, at + 1)
        }
        if (best >= 0) return QuoteMatch(page.original(best, best + q.length), bestScore, QuotePart.WHOLE)

        // the passage's beginning, at the end of this page
        for (k in q.length - 1 downTo minOf(MIN_PART, q.length - 1).coerceAtLeast(1)) {
            if (t.endsWith(q.substring(0, k))) {
                return QuoteMatch(page.original(t.length - k, t.length), commonSuffix(t.substring(0, t.length - k).trimEnd(), quote.prefix), QuotePart.BEGINNING)
            }
        }
        // or its end, at the start of this page
        for (k in q.length - 1 downTo minOf(MIN_PART, q.length - 1).coerceAtLeast(1)) {
            if (t.startsWith(q.substring(q.length - k))) {
                return QuoteMatch(page.original(0, k), commonPrefix(t.substring(k).trimStart(), quote.suffix), QuotePart.ENDING)
            }
        }
        return null
    }

    private fun commonSuffix(a: String, b: String): Int {
        var n = 0
        while (n < a.length && n < b.length && a[a.length - 1 - n] == b[b.length - 1 - n]) n++
        return n
    }

    private fun commonPrefix(a: String, b: String): Int {
        var n = 0
        while (n < a.length && n < b.length && a[n] == b[n]) n++
        return n
    }

    /**
     * Every place [query] is in [text], ignoring case and how the lines break, as ranges of the original characters.
     */
    fun findAll(text: String, query: String): List<IntRange> {
        val page = Normalized(text)
        val t = fold(page.text)
        val q = fold(Normalized(query).text)
        if (q.isEmpty()) return emptyList()
        val out = ArrayList<IntRange>()
        var at = t.indexOf(q)
        while (at >= 0) {
            out += page.original(at, at + q.length)
            at = t.indexOf(q, at + q.length)
        }
        return out
    }

    /** A few words either side of [range] of [text], on one line, for a list of search results. */
    fun snippet(text: String, range: IntRange, around: Int = 48): String {
        val from = (range.first - around).coerceAtLeast(0)
        val to = (range.last + 1 + around).coerceAtMost(text.length)
        val s = Normalized(text.substring(from, to)).text
        return (if (from > 0) "…" else "") + s + (if (to < text.length) "…" else "")
    }

    /** Lower case, letter for letter (so positions stay the same), with accents taken off. */
    private fun fold(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) {
            val base = java.text.Normalizer.normalize(c.toString(), java.text.Normalizer.Form.NFD)[0]
            sb.append(base.lowercaseChar())
        }
        return sb.toString()
    }

    /** The word around character [index] of [text] (just that character when it isn't part of a word). */
    fun wordAt(text: String, index: Int, locale: Locale = Locale.getDefault()): IntRange {
        if (text.isEmpty()) return IntRange.EMPTY
        val i = index.coerceIn(0, text.length - 1)
        val it = BreakIterator.getWordInstance(locale)
        it.setText(text)
        val end = it.following(i).let { if (it == BreakIterator.DONE) text.length else it }
        val start = it.previous().let { if (it == BreakIterator.DONE) 0 else it }
        val range = start until end
        return if (range.isEmpty() || text.substring(start, end).isBlank()) i..i else range
    }
}
