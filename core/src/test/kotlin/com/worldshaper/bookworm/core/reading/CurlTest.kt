package com.worldshaper.bookworm.core.reading

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CurlTest {
    private val w = 1000f
    private val h = 1600f

    @Test fun anUntouchedPageIsJustThePage() {
        val c = Curl(w, h, w, h, w, h, 60f)
        assertFalse(c.lifted)
        assertEquals(Curl.Seen.Front(300f, 400f, 1f), c.at(300f, 400f))
        assertEquals(0f, c.amount)
    }

    @Test fun theLiftedCornerShowsAtTheFingerBackSideUp() {
        for (r in listOf(0f, 40f, 80f)) {
            val c = Curl(w, h, w, h, 400f, 1300f, r)
            val seen = assertIs<Curl.Seen.Back>(c.at(400f, 1300f), "radius $r")
            assertTrue(abs(seen.x - w) < 1f && abs(seen.y - h) < 1f, "radius $r: the corner should be under the finger, got $seen")
        }
    }

    @Test fun farFromTheCurlThePageIsFlatAndBeyondItThePageBelowShows() {
        val c = Curl(w, h, w, h, 200f, h, 60f)
        assertEquals(Curl.Seen.Front(50f, 800f, 1f), c.at(50f, 800f))
        assertIs<Curl.Seen.Nothing>(c.at(990f, 800f))
    }

    @Test fun aSmallLiftMakesASmallCurlThatStaysAtTheEdge() {
        val c = Curl(w, h, w, h, w - 20f, h - 10f, 60f)
        assertTrue(c.radius < 10f)
        assertEquals(Curl.Seen.Front(500f, 800f, 1f), c.at(500f, 800f))
    }

    @Test fun thePaperIsNeverStretched() {
        // every point of the flat or curled front comes from somewhere on the page, and the back never repeats the front
        val c = Curl(w, h, w, h, 300f, 1100f, 70f)
        var backs = 0
        for (y in 0..h.toInt() step 40) for (x in 0..w.toInt() step 40) {
            when (val s = c.at(x.toFloat(), y.toFloat())) {
                is Curl.Seen.Front -> assertTrue(s.x in -0.5f..w + 0.5f && s.y in -0.5f..h + 0.5f)
                is Curl.Seen.Back -> { backs++; assertTrue(c.across(s.x, s.y) > 0f, "the back comes from the lifted part") }
                Curl.Seen.Nothing -> {}
            }
        }
        assertTrue(backs > 50)
    }

    @Test fun aPlainFoldCutsThePageInTwoAlongTheMiddleOfCornerAndFinger() {
        val c = Curl(w, h, w, h, 400f, h, 0f)
        assertEquals(700f, c.originX, 0.01f)
        val flat = c.side(flat = true)
        val lifted = c.side(flat = false)
        // the page is cut at x = 700
        assertTrue(flat.toList().chunked(2).all { it[0] <= 700.01f })
        assertTrue(lifted.toList().chunked(2).all { it[0] >= 699.99f })
        assertEquals(w * h, area(flat) + area(lifted), 1f)
    }

    @Test fun keysTurnAlongAnArcFromTheCornerToTheFarSide() {
        assertEquals(w to h, Curl.path(w, h, h, 0f))
        val (mx, my) = Curl.path(w, h, h, 0.5f)
        assertEquals(0f, mx, 0.01f)
        assertTrue(my < h)
        assertEquals(-w, Curl.path(w, h, h, 1f).first, 0.01f)
        val done = Curl(w, h, w, h, -w, h, 60f)
        assertEquals(1f, done.amount)
        for (y in 0..h.toInt() step 100) for (x in 0..w.toInt() step 50) assertIs<Curl.Seen.Nothing>(done.at(x.toFloat(), y.toFloat()))
    }

    @Test fun aDraggedCornerStaysWithinReachOfTheSpine() {
        val (x, y) = Curl.reach(w, h, -900f, 600f)
        assertEquals(w, hypot(x, y - h), 0.5f)
        assertEquals(200f to 1500f, Curl.reach(w, h, 200f, 1500f))
    }

    private fun area(p: FloatArray): Float {
        var a = 0f
        val n = p.size / 2
        for (i in 0 until n) {
            val j = (i + 1) % n
            a += p[i * 2] * p[j * 2 + 1] - p[j * 2] * p[i * 2 + 1]
        }
        return abs(a) / 2
    }
}
