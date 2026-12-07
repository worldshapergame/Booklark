package com.brainiac.booklark.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.hypot

/**
 * Finds pages in photos made here: a drawn page put on a table at an angle, lit unevenly, with grain. With
 * BOOKLARK_OCR_OUT, the photos with what was found drawn on them are left there.
 */
class PageFinderTest {
    private val out = System.getenv("BOOKLARK_OCR_OUT")?.let(::File)

    private val page: Raster by lazy {
        val font = Pages.font("DejaVuSerif.ttf", 30f)
        assumeTrue("No DejaVuSerif.ttf here", font != null)
        Pages.page(OcrTest.ENGLISH, font!!).picture
    }

    @Test
    fun findsAPageLyingOnATable() {
        check("table", Quad(Point(230f, 260f), Point(1250f, 300f), Point(1300f, 1760f), Point(170f, 1700f)))
    }

    @Test
    fun findsAPagePhotographedSteeplyInDimLight() {
        // the top of the page further away, the left side in shadow
        check("steep", Quad(Point(420f, 330f), Point(1080f, 310f), Point(1400f, 1850f), Point(110f, 1880f)), dim = 0.55f)
    }

    @Test
    fun findsAPageSeenByACamera() {
        val corners = PageFinder.clockwise(projected(210.0, 297.0, 35.0, 12.0).corners)
        val photo = Pages.photo(page, corners, W, H)
        check("camera", corners, photo)
        val found = PageFinder.refine(photo, PageFinder.find(photo)!!.quad)
        val (w, h) = PageFinder.flatSize(found, W, H, FOCAL)
        assertEquals("$w×$h", 210.0 / 297, w.toDouble() / h, 0.01)
    }

    @Test
    fun findsATurnedPage() {
        check("turned", Quad(Point(560f, 160f), Point(1420f, 610f), Point(900f, 1850f), Point(60f, 1300f)))
    }

    @Test
    fun findsAPageOnALightDesk() {
        check("desk", Quad(Point(230f, 260f), Point(1250f, 300f), Point(1300f, 1760f), Point(170f, 1700f)), table = Pages::desk)
    }

    @Test
    fun aThumbOverAnEdgeDoesNotPullTheSideIn() {
        val corners = Quad(Point(230f, 260f), Point(1250f, 300f), Point(1300f, 1760f), Point(170f, 1700f))
        val photo = Pages.blot(Pages.photo(page, corners, W, H), 215f, 1000f, 120f, 75f, Raster.argb(176f, 124f, 100f))
        check("thumb", corners, photo)
    }

    @Test
    fun thereIsNoPageOnAnEmptyTable() {
        val photo = Raster(W / 2, H / 2, IntArray(W / 2 * (H / 2)) { Pages.wood(it % (W / 2), it / (W / 2)) })
        val found = PageFinder.find(photo)
        assertTrue("found $found", found == null || found.confidence < 0.5f)
    }

    @Test
    fun cornersGoClockwiseFromTheTopLeft() {
        val q = PageFinder.clockwise(listOf(Point(10f, 90f), Point(90f, 10f), Point(5f, 8f), Point(95f, 85f)))
        assertEquals(Quad(Point(5f, 8f), Point(90f, 10f), Point(95f, 85f), Point(10f, 90f)), q)
    }

    @Test
    fun aRoughOutlineKeepsItsCorners() {
        // a square with many points along its sides, slightly uneven
        val pts = ArrayList<Point>()
        for (i in 0 until 50) pts += Point(i * 2f, if (i % 2 == 0) 0f else 0.3f)
        for (i in 0 until 50) pts += Point(100f, i * 2f)
        for (i in 0 until 50) pts += Point(100f - i * 2f, 100f)
        for (i in 0 until 50) pts += Point(0f, 100f - i * 2f)
        val simple = PageFinder.simplified(pts, 1f)
        assertEquals(simple.toString(), 4, simple.size)
        val q = PageFinder.largestQuad(simple)!!
        assertEquals(Quad(Point(0f, 0f), Point(100f, 0f), Point(100f, 100f), Point(0f, 100f)), q)
    }

    @Test
    fun aPagePhotographedSquareOnKeepsItsSides() {
        val q = Quad(Point(100f, 100f), Point(900f, 102f), Point(898f, 1300f), Point(101f, 1298f))
        assertEquals(800 to 1198, PageFinder.flatSize(q, 1000, 1400, maxSide = 4000))
        assertEquals(401 to 600, PageFinder.flatSize(q, 1000, 1400, maxSide = 600))
    }

    @Test
    fun aPagePhotographedAtAnAngleGetsItsShapeBack() {
        // an A4 page seen by a phone's camera at different angles: with the camera's focal length, and (when both
        // pairs of sides lean) without it
        for ((tilt, turn) in listOf(0.0 to 0.0, 25.0 to 0.0, 35.0 to 12.0, 40.0 to 10.0, 50.0 to -20.0, 30.0 to 80.0, 15.0 to 35.0)) {
            val q = PageFinder.clockwise(projected(210.0, 297.0, tilt, turn).corners)
            // turned more than halfway round, the page lies across the photo
            val expected = if (kotlin.math.abs(turn) > 45) 297.0 / 210 else 210.0 / 297
            for (focal in listOf(FOCAL, null)) {
                if (focal == null && turn == 0.0 && tilt != 0.0) continue
                val (w, h) = PageFinder.flatSize(q, W, H, focal, 4000)
                assertEquals("tilt $tilt, turn $turn, focal $focal: $w×$h", expected, w.toDouble() / h, expected * 0.01)
            }
        }
    }

    private fun check(name: String, corners: Quad, dim: Float = 0.3f, table: (Int, Int) -> Int = Pages::wood) =
        check(name, corners, Pages.photo(page, corners, W, H, dim, table = table))

    private fun check(name: String, corners: Quad, photo: Raster) {
        val found = PageFinder.find(photo)
        assertNotNull("No page found in $name", found)
        found!!
        val fine = PageFinder.refine(photo, found.quad)
        out?.let { dir -> Pages.save(drawn(photo, listOf(found.quad to 0xFFFF3030.toInt(), fine to 0xFF20C040.toInt())), File(dir, "page-$name.png")) }
        val diagonal = hypot(W.toFloat(), H.toFloat())
        val rough = off(corners, found.quad)
        val close = off(corners, fine)
        println("$name: confidence ${"%.2f".format(found.confidence)}, corners off by ${"%.1f".format(rough)} px, then ${"%.1f".format(close)} px, bowing ${"%.1f".format(found.bow * 100)}%")
        assertTrue("$name: confidence ${found.confidence}", found.confidence >= 0.7f)
        // a flat sheet isn't taken for a bent page
        assertTrue("$name: bowing ${found.bow}", !found.bent)
        assertTrue("$name: found corners $rough px off", rough <= diagonal * 0.01f)
        assertTrue("$name: refined corners $close px off", close <= diagonal * 0.002f)
        // the order: clockwise on the screen from the corner nearest the top left
        val first = PageFinder.clockwise(corners.corners).tl
        assertTrue("$name: starts at ${fine.tl}, not near $first", fine.tl.distance(first) <= diagonal * 0.002f)
        val c = fine.corners
        val cross = (c[1].x - c[0].x) * (c[2].y - c[1].y) - (c[1].y - c[0].y) * (c[2].x - c[1].x)
        assertTrue("$name: not clockwise", cross > 0)
    }

    /**
     * The corners of a [pw]×[ph] rectangle in a W×H photo taken with a phone's camera (focal length 0.6 of the
     * photo's diagonal), the page tilted away by [tilt] degrees about its middle and turned [turn] degrees on the table,
     * as far away as fills most of the photo.
     */
    private fun projected(pw: Double, ph: Double, tilt: Double, turn: Double): Quad {
        val f = FOCAL.toDouble()
        val a = Math.toRadians(turn)
        val t = Math.toRadians(tilt)
        val d = 1.9 * f * maxOf(pw, ph) / H
        fun project(x0: Double, y0: Double): Point {
            val x1 = x0 * kotlin.math.cos(a) - y0 * kotlin.math.sin(a)
            val y1 = x0 * kotlin.math.sin(a) + y0 * kotlin.math.cos(a)
            val y2 = y1 * kotlin.math.cos(t)
            val z2 = y1 * kotlin.math.sin(t) + d
            return Point((f * x1 / z2 + W / 2.0).toFloat(), (f * y2 / z2 + H / 2.0).toFloat())
        }
        return Quad(project(-pw / 2, -ph / 2), project(pw / 2, -ph / 2), project(pw / 2, ph / 2), project(-pw / 2, ph / 2))
    }

    /** The furthest any corner of [expected] is from the nearest corner of [found]. */
    private fun off(expected: Quad, found: Quad): Float =
        expected.corners.maxOf { e -> found.corners.minOf { it.distance(e) } }

    private fun drawn(photo: Raster, quads: List<Pair<Quad, Int>>): Raster {
        val image = java.awt.image.BufferedImage(photo.width, photo.height, java.awt.image.BufferedImage.TYPE_INT_RGB)
        image.setRGB(0, 0, photo.width, photo.height, photo.pixels, 0, photo.width)
        val g = image.createGraphics()
        g.stroke = java.awt.BasicStroke(3f)
        for ((q, color) in quads) {
            g.color = java.awt.Color(color)
            val c = q.corners
            for (i in 0 until 4) g.drawLine(c[i].x.toInt(), c[i].y.toInt(), c[(i + 1) % 4].x.toInt(), c[(i + 1) % 4].y.toInt())
        }
        g.dispose()
        return Raster(photo.width, photo.height, image.getRGB(0, 0, photo.width, photo.height, null, 0, photo.width))
    }

    private companion object {
        const val W = 1500
        const val H = 2000
        val FOCAL = 0.6f * hypot(W.toFloat(), H.toFloat())
    }
}
