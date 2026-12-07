package com.brainiac.booklark.vision

import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GeometryTest {
    private fun near(expected: Point, actual: Point, tolerance: Float = 1e-3f) =
        assertTrue(abs(expected.x - actual.x) <= tolerance && abs(expected.y - actual.y) <= tolerance, "$expected ≠ $actual")

    @Test
    fun aHomographyTakesCornersToCorners() {
        val from = listOf(Point(0f, 0f), Point(100f, 0f), Point(100f, 140f), Point(0f, 140f))
        val to = listOf(Point(12f, 30f), Point(410f, 18f), Point(440f, 600f), Point(5f, 580f))
        val h = Homography.between(from, to)
        from.zip(to).forEach { (a, b) -> near(b, h.map(a)) }
        // straight lines stay straight: the middle of an edge lands on the edge between its corners' images
        val m = h.map(50f, 0f)
        val cross = (to[1].x - to[0].x) * (m.y - to[0].y) - (to[1].y - to[0].y) * (m.x - to[0].x)
        assertTrue(abs(cross) < 1e-1f)
    }

    @Test
    fun theHullIsTheOutsideOnly() {
        val points = listOf(Point(0f, 0f), Point(4f, 0f), Point(4f, 3f), Point(0f, 3f), Point(2f, 1f), Point(1f, 2f), Point(2f, 0f))
        val hull = Shapes.hull(points)
        assertEquals(setOf(Point(0f, 0f), Point(4f, 0f), Point(4f, 3f), Point(0f, 3f)), hull.toSet())
        assertEquals(4, hull.size)
    }

    @Test
    fun theSmallestRectangleOfATurnedBox() {
        val a = Math.toRadians(20.0)
        val c = cos(a).toFloat(); val s = sin(a).toFloat()
        fun turned(x: Float, y: Float) = Point(200 + x * c - y * s, 100 + x * s + y * c)
        val inside = (0..40).flatMap { i -> (0..10).map { j -> turned(i * 5f, j * 3f) } }
        val (rect, side) = Shapes.smallestRectangle(Shapes.hull(inside))
        assertEquals(30f, side, 0.01f)
        assertEquals(200f, rect.width, 0.05f)
        assertEquals(30f, rect.height, 0.05f)
        near(turned(0f, 0f), rect.tl, 0.01f)
        near(turned(200f, 30f), rect.br, 0.01f)
    }

    @Test
    fun cornersAreOrderedAsPaddleOcrOrdersThem() {
        val q = Quad.ordered(listOf(Point(10f, 50f), Point(90f, 12f), Point(8f, 10f), Point(95f, 55f)))
        assertEquals(Quad(Point(8f, 10f), Point(90f, 12f), Point(95f, 55f), Point(10f, 50f)), q)
    }

    @Test
    fun partsOfAQuadFollowItsSlant() {
        val q = Quad(Point(0f, 0f), Point(100f, 10f), Point(98f, 40f), Point(-2f, 30f))
        val half = q.part(0.5f, 1f)
        near(Point(50f, 5f), half.tl)
        near(q.tr, half.tr)
        near(q.br, half.br)
        near(Point(48f, 35f), half.bl)
        assertTrue(q.contains(50f, 20f))
        assertFalse(q.contains(50f, 1f))
        assertFalse(q.contains(120f, 20f))
    }

    @Test
    fun startingLaterTurnsTheReading() {
        val q = Quad(Point(0f, 0f), Point(10f, 0f), Point(10f, 50f), Point(0f, 50f))
        val down = q.startingLater(1)
        assertEquals(q.tr, down.tl)
        assertEquals(50f, down.width)
        assertEquals(q, q.startingLater(4))
        assertEquals(q.startingLater(3), q.startingLater(-1))
    }
}
