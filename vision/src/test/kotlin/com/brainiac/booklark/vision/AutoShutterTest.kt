package com.brainiac.booklark.vision

import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Taking pages by themselves while scanning: the frames a camera would show (small, as they are looked at), ten a
 * second, of pages laid on a table, held still or not, turned for the next.
 */
class AutoShutterTest {
    private val font by lazy { Pages.font("DejaVuSerif.ttf", 30f).also { assumeTrue("No DejaVuSerif here", it != null) }!! }
    private val first by lazy { Pages.page(OcrTest.ENGLISH, font).picture.fitted(620, 880) }
    private val second by lazy { Pages.page(OcrTest.EUROPEAN, font, title = "Chapter Two").picture.fitted(620, 880) }
    private val where = Quad(Point(60f, 70f), Point(300f, 80f), Point(310f, 410f), Point(50f, 400f))

    private fun frame(page: Raster?, corners: Quad = where, seed: Long = 1): Raster =
        if (page == null) Raster(W, H, IntArray(W * H) { i -> Pages.wood(i % W, i / W) })
        else Pages.photo(page, corners, W, H, seed = seed)

    /** What the shutter says to each frame, one every 100 ms from [start]. */
    private fun AutoShutter.see(frames: List<Raster>, start: Long): List<AutoShutter.Stage> = frames.mapIndexed { i, f ->
        val found = PageFinder.find(f)
        frame(found, W, H, found?.let { AutoShutter.look(f, it.quad) }, start + i * 100L).stage
    }

    private fun jittered(i: Int): Quad {
        val r = java.util.Random(i.toLong())
        return where.map { Point(it.x + (r.nextFloat() - 0.5f) * 30f, it.y + (r.nextFloat() - 0.5f) * 30f) }
    }

    @Test
    fun aPageHeldStillIsTakenOnce() {
        val shutter = AutoShutter()
        val stages = shutter.see(List(30) { frame(first, seed = it.toLong()) }, 0)
        println(stages)
        assertEquals(1, stages.count { it == AutoShutter.Stage.TAKE }, stages.toString())
        // after the moment it must be held still for, not before
        assertTrue(stages.indexOf(AutoShutter.Stage.TAKE) in 7..9, stages.toString())
        assertEquals(AutoShutter.Stage.TAKEN, stages.last())
    }

    @Test
    fun aShakingPageIsNotTaken() {
        val stages = AutoShutter().see(List(30) { frame(first, jittered(it), seed = it.toLong()) }, 0)
        println(stages)
        assertTrue(AutoShutter.Stage.TAKE !in stages, stages.toString())
        assertTrue(stages.count { it == AutoShutter.Stage.HOLD_STILL } > 20, stages.toString())
    }

    @Test
    fun theNextPageIsTakenWhenItComes() {
        val shutter = AutoShutter()
        // the first page taken and left lying
        var stages = shutter.see(List(20) { frame(first, seed = it.toLong()) }, 0)
        assertEquals(1, stages.count { it == AutoShutter.Stage.TAKE }, stages.toString())
        // another put in its place, without the camera losing sight of a page: it looks different
        val a = PageFinder.find(frame(first))!!
        val b = PageFinder.find(frame(second))!!
        val moved = where.map { Point(it.x + 4f, it.y - 3f) }
        val c = PageFinder.find(frame(first, moved, seed = 3))!!
        println("the same page: ${AutoShutter.alike(AutoShutter.look(frame(first), a.quad), AutoShutter.look(frame(first, seed = 7), a.quad))}, " +
            "moved a little: ${AutoShutter.alike(AutoShutter.look(frame(first), a.quad), AutoShutter.look(frame(first, moved, seed = 3), c.quad))}, " +
            "another: ${AutoShutter.alike(AutoShutter.look(frame(first), a.quad), AutoShutter.look(frame(second), b.quad))}")
        stages = shutter.see(List(20) { frame(second, seed = it.toLong()) }, 2000)
        println(stages)
        assertEquals(1, stages.count { it == AutoShutter.Stage.TAKE }, stages.toString())
        // a hand over it a moment while it is turned, and the same page again: taken again (it was turned back)
        stages = shutter.see(List(5) { frame(null) } + List(20) { frame(second, seed = it.toLong()) }, 4000)
        println(stages)
        assertEquals(AutoShutter.Stage.LOOKING, stages.first())
        assertEquals(1, stages.count { it == AutoShutter.Stage.TAKE }, stages.toString())
        // only a glimpse of the table: still the page taken
        stages = shutter.see(List(2) { frame(null) } + List(20) { frame(second, seed = it.toLong()) }, 7000)
        assertTrue(AutoShutter.Stage.TAKE !in stages, stages.toString())
    }

    @Test
    fun aPageTakenByHandIsNotTakenAgain() {
        val shutter = AutoShutter()
        val f = frame(first)
        val found = PageFinder.find(f)!!
        shutter.took(AutoShutter.look(f, found.quad))
        val stages = shutter.see(List(20) { frame(first, seed = it.toLong()) }, 0)
        assertTrue(stages.all { it == AutoShutter.Stage.TAKEN }, stages.toString())
    }

    companion object {
        private const val W = 360
        private const val H = 480
    }
}
