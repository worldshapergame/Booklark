package com.worldshaper.bookworm.core.reading

import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Counts time spent reading. The time between two signs of reading (a page turned, a step down a zoomed page) is
 * counted, but no more than [idleCap] of it: a book left open on the table doesn't read itself.
 */
class ReadingClock(private val idleCap: Long = 4 * 60_000L) {
    private var last: Long? = null
    private var millis = 0L
    private var pages = 0

    /** The reader is on screen again, at [now] (milliseconds). */
    fun resume(now: Long) {
        last = now
    }

    /** Something was read at [now]; [page] when it was a page read through to the next. */
    fun read(now: Long, page: Boolean) = read(now, if (page) 1 else 0)

    /** Something was read at [now], and [read] pages were read through (two at a time when they are shown side by side). */
    fun read(now: Long, read: Int) {
        val l = last
        if (l != null && now > l) millis += min(now - l, idleCap)
        last = now
        pages += read.coerceAtLeast(0)
    }

    /** The reader is off screen: the time since the last page counts, up to the cap. */
    fun pause(now: Long) {
        read(now, page = false)
        last = null
    }

    /** What has been counted since last taken: milliseconds and pages. */
    fun take(): Pair<Long, Int> = (millis to pages).also { millis = 0; pages = 0 }
}

/** How fast a book is being read, and how long the rest will take at that pace. */
object ReadingPace {
    /** Too little reading to tell the pace from. */
    private const val MIN_PAGES = 5
    private const val MIN_MILLIS = 2 * 60_000L

    /** Milliseconds a page, from [millis] spent reading [pages] pages; null until there is enough to go on. */
    fun perPage(millis: Long, pages: Int): Long? = if (pages < MIN_PAGES || millis < MIN_MILLIS) null else millis / pages

    /** How long [pages] more pages take at [perPage]. */
    fun left(pages: Int, perPage: Long): Long = pages.coerceAtLeast(0) * perPage

    /** "under a minute", "12 min", "1 h 5 min", "3 h", with no-break spaces so a duration stays on one line. */
    fun words(millis: Long): String {
        val minutes = (millis / 60_000.0).roundToLong()
        val text = when {
            minutes < 1 -> "under a minute"
            minutes < 60 -> "$minutes min"
            minutes % 60 == 0L -> "${minutes / 60} h"
            else -> "${minutes / 60} h ${minutes % 60} min"
        }
        return text.replace(' ', '\u00A0')
    }
}
