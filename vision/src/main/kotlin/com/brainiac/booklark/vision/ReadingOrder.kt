package com.brainiac.booklark.vision

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The order to read the lines of a page in. Lines are gathered into rows; rows one after another with an empty gap
 * running down through all of them hold columns, read one after the other (each of which may hold columns again);
 * everything else is read from the top down, and along each row from the left. Vertical writing, whose lines are
 * columns themselves, is read from the right.
 */
internal object ReadingOrder {
    /** The order of [quads] (each read from its [Quad.tl]) as indices into it. [vertical] marks vertical lines. */
    fun of(quads: List<Quad>, vertical: List<Boolean> = quads.map { false }): List<Int> {
        if (quads.size <= 1) return quads.indices.toList()
        if (vertical.count { it } * 2 > quads.size) {
            // columns of vertical writing: from the right, and down each column
            return quads.indices.sortedWith(compareBy<Int> { -quads[it].bounds().centre.x }.thenBy { quads[it].bounds().top })
        }
        // a photo a little askew: measure the slant of the lines and look at the page as if it were straight
        val angles = quads.indices.filter { !vertical[it] && quads[it].width > quads[it].height * 2 }
            .map { val q = quads[it]; atan2(q.tr.y - q.tl.y, q.tr.x - q.tl.x) }.sorted()
        val slant = if (angles.isEmpty()) 0f else angles[angles.size / 2]
        val c = cos(-slant); val s = sin(-slant)
        val items = quads.mapIndexed { i, q ->
            val straight = q.map { Point(it.x * c - it.y * s, it.x * s + it.y * c) }
            Item(i, straight.bounds(), min(q.height, q.width))
        }
        return order(items).map { it.index }
    }

    internal class Item(val index: Int, val box: Box, val textHeight: Float) {
        /** The middle part of the line from top to bottom, which lines of the same row share. */
        val top get() = box.centre.y - textHeight / 4
        val bottom get() = box.centre.y + textHeight / 4
    }

    private fun order(items: List<Item>): List<Item> {
        if (items.size <= 1) return items
        val rows = rows(items)
        val region = Box(items.minOf { it.box.left }, items.minOf { it.box.top }, items.maxOf { it.box.right }, items.maxOf { it.box.bottom })
        val gapMin = items.map { it.textHeight }.sorted()[items.size / 2] * 0.8f
        val out = ArrayList<Item>(items.size)
        var r = 0
        while (r < rows.size) {
            val columns = columns(rows, r, region, gapMin)
            if (columns == null) {
                out += rows[r].sortedBy { it.box.left }
                r++
                continue
            }
            val (until, middle) = columns
            val all = (r until until).flatMap { rows[it] }
            out += order(all.filter { it.box.centre.x < middle })
            out += order(all.filter { it.box.centre.x >= middle })
            r = until
        }
        return out
    }

    /**
     * Whether the rows from [first] on hold columns: an empty gap running down through them, at least [gapMin] wide
     * with at least 15% of [region] on either side and at least two lines on each. If so, the row after the last of
     * them and the middle of the gap. The gap may be open on one side in a row (a column ending sooner, or lines of
     * the two columns not lining up), as long as the rows together close it.
     */
    private fun columns(rows: List<List<Item>>, first: Int, region: Box, gapMin: Float): Pair<Int, Float>? {
        var free: List<Pair<Float, Float>> = listOf(region.left to region.right)
        var best: Pair<Int, Float>? = null
        var r = first
        while (r < rows.size) {
            free = intersect(free, free(rows[r], region)).filter { (a, b) -> b - a >= gapMin }
            if (free.isEmpty()) break
            r++
            val usable = free.filter { (a, b) -> (a - region.left) >= region.width * 0.15f && (region.right - b) >= region.width * 0.15f }
            if (usable.isEmpty()) continue
            val (a, b) = usable.maxBy { it.second - it.first }
            val middle = (a + b) / 2
            var left = 0
            var right = 0
            for (k in first until r) for (it in rows[k]) if (it.box.centre.x < middle) left++ else right++
            if (left >= 2 && right >= 2) best = r to middle
        }
        return best
    }

    /** Where across [region] nothing of [row] is, as spans from left to right. */
    private fun free(row: List<Item>, region: Box): List<Pair<Float, Float>> {
        val out = ArrayList<Pair<Float, Float>>()
        var reach = region.left
        for (it in row.sortedBy { it.box.left }) {
            if (it.box.left > reach) out += reach to it.box.left
            reach = max(reach, it.box.right)
        }
        if (region.right > reach) out += reach to region.right
        return out
    }

    private fun intersect(a: List<Pair<Float, Float>>, b: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        val out = ArrayList<Pair<Float, Float>>()
        for ((a0, a1) in a) for ((b0, b1) in b) {
            val l = max(a0, b0)
            val r = min(a1, b1)
            if (r > l) out += l to r
        }
        return out
    }

    /** [items] gathered into rows from the top down: lines whose middles overlap, top to bottom, share a row. */
    private fun rows(items: List<Item>): List<List<Item>> {
        val sorted = items.sortedBy { it.top }
        val out = ArrayList<MutableList<Item>>()
        var bottom = Float.NEGATIVE_INFINITY
        for (it in sorted) {
            if (out.isEmpty() || it.top > bottom) {
                out += mutableListOf(it)
                bottom = it.bottom
            } else {
                out.last() += it
                bottom = max(bottom, it.bottom)
            }
        }
        return out
    }
}
