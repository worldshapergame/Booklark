package com.worldshaper.bookworm.ui.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import com.worldshaper.bookworm.core.text.PageText
import com.worldshaper.bookworm.core.text.QuotePart
import com.worldshaper.bookworm.core.text.Quotes
import com.worldshaper.bookworm.core.text.TextQuote
import com.worldshaper.bookworm.data.AnnotationEntity
import com.worldshaper.bookworm.doc.MuBook
import kotlin.math.abs

/**
 * Where each page is on the screen, so a touch can be turned into a place in the page's text and a place in the
 * text back into a spot on the screen. Pages report themselves with [spot].
 */
internal class PageSpots {
    private class Spot {
        var coords: LayoutCoordinates? = null
        var map: () -> PageMap? = { null }
    }

    private val spots = HashMap<Int, Spot>()

    private fun live(index: Int): Pair<LayoutCoordinates, PageMap>? {
        val s = spots[index] ?: return null
        val c = s.coords?.takeIf { it.isAttached } ?: return null
        return c to (s.map() ?: return null)
    }

    /** The point on page [index] (in its points) under [window], a position in the window. */
    fun toPage(index: Int, window: Offset): Offset? = live(index)?.let { (c, m) -> m.toPage(c.windowToLocal(window)) }

    /** Where the point ([x], [y]) of page [index] is in the window. */
    fun toWindow(index: Int, x: Float, y: Float): Offset? = live(index)?.let { (c, m) -> c.localToWindow(m.toScreen(x, y)) }

    /** How many pixels a point of page [index] is drawn across. */
    fun pixelsPerPoint(index: Int): Float = live(index)?.second?.pixelsPerPoint ?: 1f

    /** The page under [window], of those on screen. */
    /** Whether page [index] is laid out under [window]. */
    fun covers(index: Int, window: Offset): Boolean {
        val c = spots[index]?.coords?.takeIf { it.isAttached } ?: return false
        val p = c.windowToLocal(window)
        return p.x >= 0f && p.y >= 0f && p.x <= c.size.width && p.y <= c.size.height
    }

    fun pageAt(window: Offset): Int? = spots.entries.firstOrNull { (_, s) ->
        val c = s.coords?.takeIf { it.isAttached } ?: return@firstOrNull false
        val p = c.windowToLocal(window)
        p.x >= 0f && p.y >= 0f && p.x <= c.size.width && p.y <= c.size.height
    }?.key

    /** Reports page [index] as laid out where this modifier is, with its points drawn through [map]. */
    @Composable
    fun spot(index: Int, map: () -> PageMap?): Modifier {
        val s = remember(index) { Spot() }
        SideEffect { s.map = map }
        DisposableEffect(s) {
            spots[index] = s
            onDispose { if (spots[index] === s) spots.remove(index) }
        }
        return Modifier.onPlaced { s.coords = it }
    }
}

/** A mark found on a page: which mark, which characters of the page's text it covers and where they are. */
internal class MarkOnPage(val mark: AnnotationEntity, val range: IntRange, val rects: List<FloatArray>) {
    /** Whether the point ([x], [y]) of the page is on the mark, give or take [slack] points. */
    fun covers(x: Float, y: Float, slack: Float) = rects.any { r -> x >= r[0] - slack && x <= r[2] + slack && y >= r[1] - slack && y <= r[3] + slack }
}

/**
 * Finds the page or pages each mark is on. A mark remembers the page it was made on, which a new layout can move a
 * page or two, so the pages around it are looked through for its words, trusting the words around them most.
 * Results are kept until the book is laid out again (a new [MarkPlaces] is made then).
 */
internal class MarkPlaces(private val mu: MuBook, private val pages: Int) {
    private val found = HashMap<Long, Pair<AnnotationEntity, List<Pair<Int, IntRange>>>>()

    suspend fun place(mark: AnnotationEntity, near: Int): List<Pair<Int, IntRange>> {
        found[mark.id]?.let { (m, at) -> if (m.exact == mark.exact && m.position == mark.position) return at }
        val q = TextQuote(mark.exact, mark.prefix, mark.suffix)
        val tried = ((near - 1)..(near + 3)).filter { it in 0 until pages }.mapNotNull { p ->
            Quotes.find(q, runCatching { mu.text(p) }.getOrNull()?.text ?: return@mapNotNull null)?.let { p to it }
        }
        // all of it on one page: the page whose surrounding words agree most, then the nearest
        val whole = tried.filter { it.second.part == QuotePart.WHOLE }
            .maxWithOrNull(compareBy({ it.second.context }, { -abs(it.first - near) }))
        val at = if (whole != null) listOf(whole.first to whole.second.range)
        else {
            // or its beginning at the end of one page and its end at the start of the next
            val pair = tried.firstOrNull { (p, m) -> m.part == QuotePart.BEGINNING && tried.any { it.first == p + 1 && it.second.part == QuotePart.ENDING } }
            if (pair == null) emptyList()
            else listOf(pair.first to pair.second.range, (pair.first + 1) to tried.first { it.first == pair.first + 1 }.second.range)
        }
        found[mark.id] = mark to at
        return at
    }

    /** The marks on the pages around [page], page by page. */
    suspend fun around(page: Int, marks: List<AnnotationEntity>, nearPages: Map<Long, Int>): Map<Int, List<MarkOnPage>> {
        val out = HashMap<Int, MutableList<MarkOnPage>>()
        for (m in marks) {
            val near = nearPages[m.id] ?: continue
            if (abs(near - page) > 4) continue
            for ((p, r) in place(m, near)) {
                if (abs(p - page) > 1) continue
                val text = runCatching { mu.text(p) }.getOrNull() ?: continue
                out.getOrPut(p) { ArrayList() } += MarkOnPage(m, r, text.rects(r))
            }
        }
        return out
    }
}

/** Page [index]'s text, once read (and only when [wanted]). */
@Composable
internal fun pageText(mu: MuBook, index: Int, wanted: Boolean): PageText? {
    val text by produceState<PageText?>(null, mu, index, wanted) {
        if (wanted) value = runCatching { mu.text(index) }.getOrNull()
    }
    return text
}

/**
 * What to draw on page [index]: its marks, the passage being selected, what a search found there and what is being
 * read aloud. The page's
 * text is read only when the selection or a search is on it; marks come with their places already found.
 */
@Composable
internal fun marksOn(
    mu: MuBook, index: Int, marks: List<MarkOnPage>?, selected: Selected?, found: FoundOn?,
    /** Where the sentence and the word being read aloud are on this page. */
    said: List<FloatArray>? = null, saying: List<FloatArray>? = null,
): List<Placed> {
    val sel = selected?.takeIf { it.page == index }
    val hits = found?.takeIf { it.page == index }
    val text = pageText(mu, index, sel != null || hits != null)
    return remember(text, marks, sel, hits, said, saying) {
        buildList {
            said?.let { add(Placed(null, SAID_KIND, SaidColor, it)) }
            saying?.let { add(Placed(null, SAYING_KIND, SaidColor, it)) }
            marks?.forEach { m -> add(Placed(m.mark.id, m.mark.kind, m.mark.color, m.rects, !m.mark.note.isNullOrBlank())) }
            if (text != null) {
                hits?.let { h -> Quotes.findAll(text.text, h.query).forEach { add(Placed(null, FOUND_KIND, FoundColor, text.rects(it))) } }
                sel?.let { add(Placed(null, SELECTION_KIND, SelectionColor, text.rects(it.range))) }
            }
        }
    }
}

/** A search's words, shown on the page it was found on. */
internal data class FoundOn(val page: Int, val query: String)

/** Where a piece of the screen is laid out, kept for turning touches into places on it. */
internal class Where {
    var coords: LayoutCoordinates? = null
    private fun live() = coords?.takeIf { it.isAttached }
    fun toWindow(local: Offset): Offset? = live()?.localToWindow(local)
    fun fromWindow(window: Offset): Offset? = live()?.windowToLocal(window)
    /** Its height in pixels, once laid out. */
    val height: Int? get() = live()?.size?.height
    val modifier: Modifier = Modifier.onPlaced { coords = it }
}
