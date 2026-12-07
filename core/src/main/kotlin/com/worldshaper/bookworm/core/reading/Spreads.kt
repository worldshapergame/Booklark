package com.worldshaper.bookworm.core.reading

/**
 * How a book's pages are put on screen: one at a time, or two side by side like an open book. A *sheet* is what is on
 * screen at once; turning goes a sheet at a time. With [coverAlone] (printed books, comics) the first page stands on
 * its own on the second side, so the pages that face each other in print face each other here too.
 */
data class Spreads(val pages: Int, val double: Boolean = false, val coverAlone: Boolean = false) {
    private val shift = if (double && coverAlone) 1 else 0

    /** How many sheets the book has (at least one, so an empty book still has somewhere to be). */
    val sheets: Int = when {
        pages <= 0 -> 1
        !double -> pages
        else -> (pages - 1 + shift) / 2 + 1
    }

    /** The sheet page [page] is on. */
    fun sheetOf(page: Int): Int {
        val p = page.coerceIn(0, (pages - 1).coerceAtLeast(0))
        return if (!double) p else (p + shift) / 2
    }

    /** The pages of [sheet] by side: the first side (left, or right in a book read right to left) and the second. */
    fun sides(sheet: Int): Pair<Int?, Int?> {
        val s = sheet.coerceIn(0, sheets - 1)
        if (!double) return (if (pages > 0) s else null) to null
        val first = 2 * s - shift
        return first.takeIf { it in 0 until pages } to (first + 1).takeIf { it in 0 until pages }
    }

    /** The pages on [sheet], in order. */
    fun pagesOf(sheet: Int): List<Int> = sides(sheet).toList().filterNotNull()

    /** The first page on [sheet]: where the reader is, for saving the place and everything else that counts pages. */
    fun firstPage(sheet: Int): Int = pagesOf(sheet).firstOrNull() ?: 0

    /** The last page on [sheet]. */
    fun lastPage(sheet: Int): Int = pagesOf(sheet).lastOrNull() ?: 0

    companion object {
        /** Whether a screen [width]×[height] (dp) is wide enough for two pages side by side. */
        fun roomForTwo(width: Float, height: Float): Boolean = width >= 560f && width > height * 1.15f
    }
}
