package com.worldshaper.bookworm.core.reading

/**
 * Where the reader jumped from, so they can go back (and forward again), like a browser. Only jumps count:
 * following a link, picking a chapter, a bookmark or a search result, dragging the scrubber. Turning pages doesn't.
 */
class History(private val limit: Int = 50) {
    private val back = ArrayDeque<Int>()
    private val forward = ArrayDeque<Int>()

    val canGoBack get() = back.isNotEmpty()
    val canGoForward get() = forward.isNotEmpty()

    /** The page going back would return to. */
    val backTo: Int? get() = back.lastOrNull()
    val forwardTo: Int? get() = forward.lastOrNull()

    /** A jump from page [from] to page [to]. */
    fun jumped(from: Int, to: Int) {
        if (from == to) return
        if (back.lastOrNull() != from) back.addLast(from)
        while (back.size > limit) back.removeFirst()
        forward.clear()
    }

    /** Goes back from page [current]: the page to show, or null when there is nowhere to go back to. */
    fun back(current: Int): Int? {
        val to = back.removeLastOrNull() ?: return null
        if (forward.lastOrNull() != current) forward.addLast(current)
        return to
    }

    fun forward(current: Int): Int? {
        val to = forward.removeLastOrNull() ?: return null
        if (back.lastOrNull() != current) back.addLast(current)
        return to
    }
}

/** What can be typed to go somewhere in a book: a page number ("120"), or how far through it ("45%", "45 %", "0.45"). */
object GoTo {
    /** The page (from 0) that [input] means in a book of [pages] pages, or null when it means nothing. */
    fun parse(input: String, pages: Int): Int? {
        val s = input.trim().replace(',', '.')
        if (s.isEmpty() || pages <= 0) return null
        if (s.endsWith("%")) {
            val p = s.dropLast(1).trim().toDoubleOrNull() ?: return null
            if (p < 0 || p > 100) return null
            return ((p / 100.0) * pages).toInt().coerceIn(0, pages - 1)
        }
        if (s.contains('.')) {
            val f = s.toDoubleOrNull() ?: return null
            if (f < 0 || f > 1) return null
            return (f * pages).toInt().coerceIn(0, pages - 1)
        }
        val n = s.toIntOrNull() ?: return null
        return if (n in 1..pages) n - 1 else null
    }
}
