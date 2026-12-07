package com.worldshaper.bookworm.core.speech

/** A place in the book's text: letter [char] of page [page]'s text. */
data class Mark(val page: Int, val char: Int) : Comparable<Mark> {
    override fun compareTo(other: Mark) = if (page != other.page) page.compareTo(other.page) else char.compareTo(other.char)
}

/** Letters [start] until [end] of page [page]'s text: what is shown on the page while it is read. */
data class Spot(val page: Int, val start: Int, val end: Int)

/** What part of the book is being read, which the player tells apart (a chime and another tone for notes). */
enum class Part { TEXT, HEADING, NOTE, RUNNING }

/**
 * One thing to say: a sentence or part of one, in one [language] (a BCP-47 tag), followed by a pause of [pauseAfter]
 * milliseconds. Every letter of [text] knows where it is in the book, so the sentence and the word being said can be
 * shown on the page ([spots]).
 */
class Utterance internal constructor(
    val text: String,
    val language: String,
    val part: Part,
    private val pages: IntArray,
    private val chars: IntArray,
    val pauseAfter: Int,
) {
    /** Where it begins in the book: its first letter that is on a page. */
    val at: Mark? get() = text.indices.firstOrNull { chars[it] >= 0 }?.let { Mark(pages[it], chars[it]) }

    /** Where it ends: its last letter that is on a page. */
    val end: Mark? get() = text.indices.lastOrNull { chars[it] >= 0 }?.let { Mark(pages[it], chars[it]) }

    /** Where letter [i] of [text] is in the book, or null for one put in between (a space, a number spelt out). */
    fun markOf(i: Int): Mark? = if (i in text.indices && chars[i] >= 0) Mark(pages[i], chars[i]) else null

    /** The stretches of the pages that letters [from] until [to] of [text] come from. */
    fun spots(from: Int = 0, to: Int = text.length): List<Spot> {
        val out = ArrayList<Spot>()
        var page = -1
        var start = -1
        var last = -1
        for (i in from.coerceAtLeast(0) until to.coerceAtMost(text.length)) {
            val c = chars[i]
            if (c < 0) continue
            // a few letters left out between (a hyphen and a line break) still make one stretch
            if (pages[i] == page && c > last && c - last <= 3) { last = c; continue }
            if (page >= 0) out += Spot(page, start, last + 1)
            page = pages[i]; start = c; last = c
        }
        if (page >= 0) out += Spot(page, start, last + 1)
        return out
    }

    internal fun withPause(ms: Int) = Utterance(text, language, part, pages, chars, ms)

    override fun toString() = "Utterance($part, $language, \"$text\", +${pauseAfter}ms)"
}

/** Text being put together for speech, each letter with where it is in the book (page and letter, or -1). */
internal class Traced {
    private val sb = StringBuilder()
    private var pages = IntArray(64)
    private var chars = IntArray(64)

    val text: CharSequence get() = sb
    val length get() = sb.length
    operator fun get(i: Int) = sb[i]
    fun pageOf(i: Int) = pages[i]
    fun charOf(i: Int) = chars[i]
    fun lastOrNull(): Char? = sb.lastOrNull()

    fun add(c: Char, page: Int, char: Int) {
        if (sb.length == pages.size) { pages = pages.copyOf(pages.size * 2); chars = chars.copyOf(chars.size * 2) }
        pages[sb.length] = page
        chars[sb.length] = char
        sb.append(c)
    }

    /** Adds [s], which is not on any page (a space, a pause). */
    fun add(s: CharSequence) { for (c in s) add(c, -1, -1) }

    /** Adds letters [from] until [to] of [other], with where they came from. */
    fun add(other: Traced, from: Int = 0, to: Int = other.length) { for (i in from until to) add(other[i], other.pages[i], other.chars[i]) }

    fun trimEnd() { while (sb.isNotEmpty() && sb.last().isWhitespace()) sb.setLength(sb.length - 1) }

    /** Letters [from] until [to], with spaces and line breaks at either end left out. */
    fun slice(from: Int, to: Int): Traced {
        var a = from
        var b = to
        while (a < b && sb[a].isWhitespace()) a++
        while (b > a && sb[b - 1].isWhitespace()) b--
        return Traced().also { it.add(this, a, b) }
    }

    /**
     * The text with every match of [regex] replaced by what [with] gives for it (null: left as it is). The letters put
     * in are said to come from the letters they replace, in order, so the words are still shown where they are.
     */
    fun replace(regex: Regex, with: (MatchResult) -> String?): Traced {
        val out = Traced()
        var i = 0
        for (m in regex.findAll(sb)) {
            val r = with(m) ?: continue
            out.add(this, i, m.range.first)
            val n = m.range.last - m.range.first + 1
            for ((k, c) in r.withIndex()) {
                val j = m.range.first + if (n == 0) 0 else minOf(k * n / r.length.coerceAtLeast(1), n - 1)
                if (j < length) out.add(c, pages[j], chars[j]) else out.add(c, -1, -1)
            }
            i = m.range.last + 1
        }
        out.add(this, i, length)
        return out
    }

    fun utterance(language: String, part: Part, pauseAfter: Int) =
        Utterance(sb.toString(), language, part, pages.copyOf(sb.length), chars.copyOf(sb.length), pauseAfter)

    override fun toString() = sb.toString()
}
