package com.worldshaper.bookworm.core.reading

/**
 * A place in a book: the page, plus for reflowable books a MuPDF bookmark that finds the same text again after
 * the book is laid out at another size (the page number alone would drift). Stored as "page:N" or "page:N;mark:M".
 */
data class ReadingPosition(val page: Int, val mark: Long? = null) {
    fun format(): String = if (mark != null) "page:$page;mark:$mark" else "page:$page"

    companion object {
        fun parse(s: String?): ReadingPosition? {
            if (s.isNullOrBlank()) return null
            val parts = s.split(';').associate { it.substringBefore(':').trim() to it.substringAfter(':', "").trim() }
            val page = parts["page"]?.toIntOrNull()?.takeIf { it >= 0 } ?: return null
            return ReadingPosition(page, parts["mark"]?.toLongOrNull())
        }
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
