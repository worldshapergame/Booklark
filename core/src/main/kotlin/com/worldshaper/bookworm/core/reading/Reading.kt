package com.worldshaper.bookworm.core.reading

import com.worldshaper.bookworm.core.text.Normalized
import com.worldshaper.bookworm.core.text.QuotePart
import com.worldshaper.bookworm.core.text.Quotes
import com.worldshaper.bookworm.core.text.TextQuote
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.math.roundToInt

/**
 * A place in a book.
 * - Fixed pages (PDFs, comics): the [page].
 * - Reflowable books: the page in the layout it was saved under, and where that page began in a form that outlasts
 *   the layout, a new type size and closing the app: the [chapter], how far through it the page began ([along],
 *   0..1) and the page's first words ([quote]).
 *
 * Stored as "page:N" or "page:N;ch:C;at:A;q:words", the words URL-encoded. Older positions also carried a MuPDF
 * bookmark ("mark:M"); that only meant something while the book stayed open, so it is ignored.
 */
data class ReadingPosition(val page: Int, val chapter: Int? = null, val along: Float? = null, val quote: String? = null) {
    fun format(): String = buildString {
        append("page:").append(page)
        if (chapter != null) append(";ch:").append(chapter)
        if (along != null) append(";at:").append("%.5f".format(java.util.Locale.ROOT, along))
        if (quote != null) append(";q:").append(URLEncoder.encode(quote, "UTF-8"))
    }

    companion object {
        fun parse(s: String?): ReadingPosition? {
            if (s.isNullOrBlank()) return null
            val parts = s.split(';').associate { it.substringBefore(':').trim() to it.substringAfter(':', "").trim() }
            val page = parts["page"]?.toIntOrNull()?.takeIf { it >= 0 } ?: return null
            return ReadingPosition(
                page,
                chapter = parts["ch"]?.toIntOrNull()?.takeIf { it >= 0 },
                along = parts["at"]?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f),
                quote = parts["q"]?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }?.takeIf { it.isNotBlank() },
            )
        }
    }
}

/**
 * Finds a reflowable book's page again from a [ReadingPosition] after the book has been laid out anew: a first guess
 * from how far through its chapter the page began, then the pages around it for its first words, nearest first.
 */
object Relocate {
    /** How many of a page's first letters are kept to find it again. */
    const val QUOTE = 40

    /** How many pages either side of the guess are looked through. */
    const val REACH = 8

    /** A page's first words, from its [text]; null for a page without any. */
    fun quoteOf(text: String): String? = Normalized(text).text.take(QUOTE).trimEnd().ifEmpty { null }

    /** How far through a chapter of [count] pages its page [index] begins. */
    fun along(index: Int, count: Int): Float = if (count <= 0) 0f else (index.toFloat() / count).coerceIn(0f, 1f)

    /** The page of a chapter of [count] pages starting at book page [start] that begins [along] of the way through. */
    fun guess(along: Float, start: Int, count: Int): Int = start + (along * count).roundToInt().coerceIn(0, (count - 1).coerceAtLeast(0))

    /** The pages to look through, the guess first and then outwards, staying within [first]..[last]. */
    fun order(guess: Int, first: Int, last: Int, reach: Int = REACH): List<Int> = buildList {
        if (guess in first..last) add(guess)
        for (d in 1..reach) {
            if (guess - d in first..last) add(guess - d)
            if (guess + d in first..last) add(guess + d)
        }
    }

    /**
     * The page among [pages] (nearest the guess first) where [quote] begins: a page holding all of it beats one whose
     * end holds only its beginning, since a few common words can end many pages. [text] reads a page; null when none.
     */
    inline fun find(quote: String, pages: List<Int>, text: (Int) -> String?): Int? {
        val q = TextQuote(quote, "", "")
        var beginning: Int? = null
        for (p in pages) {
            val t = text(p) ?: continue
            when (Quotes.find(q, t)?.part) {
                QuotePart.WHOLE -> return p
                QuotePart.BEGINNING -> if (beginning == null) beginning = p
                else -> {}
            }
        }
        return beginning
    }
}

/**
 * The progress ribbon: an optional bookmark for how far you have really read, like the silk ribbon of a
 * hardback.
 * - A book opens at its ribbon when it has one, otherwise at the page you were last on.
 * - Reading on from the ribbon's page carries the ribbon along (unless you turned that off). Jumping elsewhere or
 *   flipping back to re-check something leaves it where it is.
 * - You can drag it anywhere, for example back a chapter to re-read it.
 */
object Ribbon {
    /** The page a book opens at. */
    fun startPage(ribbon: Int?, last: Int?, pages: Int): Int = (ribbon ?: last ?: 0).coerceIn(0, (pages - 1).coerceAtLeast(0))

    /**
     * Where the ribbon is after the reader turns from page [from] to page [to]. Only a forward turn of at most
     * [step] pages (2 in a two-page spread) starting on the ribbon's page carries it.
     */
    fun follow(ribbon: Int, from: Int, to: Int, step: Int = 1): Int =
        if (from == ribbon && to > from && to - from <= step) to else ribbon

    /** How far through the book the reader is: the ribbon when there is one, else the page on screen. */
    fun progress(ribbon: Int?, current: Int, pages: Int): Float =
        if (pages <= 1) 1f else ((ribbon ?: current).toFloat() / (pages - 1)).coerceIn(0f, 1f)

    /**
     * Whether to offer moving the ribbon to [current]: the reader has turned [streak] pages forward in a row,
     * somewhere ahead of the ribbon, so they are probably reading on from there rather than looking something up.
     */
    fun offerMove(ribbon: Int, current: Int, streak: Int): Boolean = current > ribbon + 1 && streak >= 3
}
