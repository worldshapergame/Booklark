package com.worldshaper.bookworm.core

import com.worldshaper.bookworm.core.art.Rgb
import com.worldshaper.bookworm.core.art.Textures
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

class TexturesTest {
    private fun spread(px: IntArray): Float {
        val l = px.map { Rgb.luma(it) }
        return l.max() - l.min()
    }

    @Test fun deterministicOpaqueAndVaried() {
        val all = listOf(
            Textures.wood(200, 40, 7), Textures.cloth(64, 64, 7, 0xFF1F2F4F.toInt()),
            Textures.leather(64, 64, 7, 0xFF6B1E23.toInt()), Textures.linen(64, 64, 7, 0xFF8A6A2A.toInt()),
            Textures.marble(64, 64, 7, 0xFF24452F.toInt()),
        )
        for (px in all) {
            assertTrue(px.all { (it ushr 24) == 0xff }, "opaque")
            assertTrue(spread(px) > 0.03f, "has texture")
            assertTrue(spread(px) < 0.9f, "not noise soup")
        }
        assertContentEquals(Textures.wood(200, 40, 7), Textures.wood(200, 40, 7))
        assertTrue(!Textures.wood(200, 40, 7).contentEquals(Textures.wood(200, 40, 8)))
    }

    @Test fun paperIsQuietSoTypeStaysCrisp() {
        val px = Textures.paper(256, 256, 4, 0xFFF1E6CC.toInt())
        assertTrue(px.all { (it ushr 24) == 0xff }, "opaque")
        val s = spread(px)
        assertTrue(s > 0.01f, "has some texture: $s")
        assertTrue(s < 0.15f, "but very little: $s")
    }

    @Test fun woodKeepsItsSpeciesTone() {
        val walnut = Textures.wood(300, 60, 3, Textures.Wood.WALNUT).map { Rgb.luma(it) }.average()
        val maple = Textures.wood(300, 60, 3, Textures.Wood.MAPLE).map { Rgb.luma(it) }.average()
        assertTrue(maple > walnut + 0.2, "maple is much lighter than walnut")
    }
}
