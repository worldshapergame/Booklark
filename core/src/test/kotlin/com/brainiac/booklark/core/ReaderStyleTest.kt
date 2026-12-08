package com.brainiac.booklark.core

import com.brainiac.booklark.core.art.Rgb
import com.brainiac.booklark.core.reading.PageTone
import com.brainiac.booklark.core.reading.ReaderCss
import com.brainiac.booklark.core.reading.ReaderFont
import com.brainiac.booklark.core.reading.ReaderTheme
import com.brainiac.booklark.core.reading.TypeSettings
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReaderStyleTest {
    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()

    private fun near(a: Int, b: Int, tol: Int = 2) {
        for (shift in listOf(16, 8, 0)) {
            val x = a shr shift and 0xFF; val y = b shr shift and 0xFF
            assertTrue(abs(x - y) <= tol, "%08x vs %08x".format(a, b))
        }
    }

    @Test fun lightThemesMapWhiteToPaperAndBlackToInk() {
        for (t in ReaderTheme.entries.filter { !it.dark && it != ReaderTheme.DAY }) {
            val m = PageTone.matrix(t)!!
            near(PageTone.apply(m, white), t.paper)
            near(PageTone.apply(m, black), t.ink)
        }
        assertNull(PageTone.matrix(ReaderTheme.DAY), "day shows pages as they are")
    }

    @Test fun darkThemesTurnTypeLightAndKeepHues() {
        for (t in ReaderTheme.entries.filter { it.dark }) {
            val m = PageTone.matrix(t)!!
            near(PageTone.apply(m, white), t.paper)
            near(PageTone.apply(m, black), t.ink)
            assertTrue(Rgb.luma(PageTone.apply(m, black)) > Rgb.luma(PageTone.apply(m, white)) + 0.4f, "${t.name}: type light on dark")
            // a red diagram line stays red rather than turning cyan as a plain inversion would
            val red = PageTone.apply(m, 0xFFC0201A.toInt())
            assertTrue((red shr 16 and 0xFF) > (red shr 8 and 0xFF) && (red shr 16 and 0xFF) > (red and 0xFF), "${t.name}: red stays red, got %08x".format(red))
        }
    }

    @Test fun alphaIsLeftAlone() {
        val m = PageTone.matrix(ReaderTheme.NIGHT)!!
        assertEquals(0x80, PageTone.apply(m, 0x80FFFFFF.toInt()) ushr 24)
    }

    @Test fun cssForcesThemeInkAndChosenType() {
        val css = ReaderCss.build(TypeSettings(font = ReaderFont.SERIF, lineSpacing = 160, justify = false), ReaderTheme.NIGHT)
        assertTrue("color:#bdb29e !important" in css)
        assertTrue("font-family:serif !important" in css)
        assertTrue("line-height:1.6 !important" in css)
        assertTrue("text-align:left !important" in css)
        assertTrue("@page{margin:0 !important}" in css)
    }

    @Test fun translationsSideBySideAreInASofterInk() {
        for (t in ReaderTheme.entries) {
            val css = ReaderCss.build(TypeSettings(), t)
            val rule = Regex("""span\.booklark-tr,span\.booklark-tr \*\{color:#([0-9a-f]{6}) !important\}""").find(css)
            assertTrue(rule != null, "$t: $css")
            val soft = rule.groupValues[1].toInt(16) or (0xFF shl 24)
            // between the ink and the paper, nearer the ink
            for (shift in listOf(16, 8, 0)) {
                val i = t.ink shr shift and 0xFF; val p = t.paper shr shift and 0xFF; val c = soft shr shift and 0xFF
                assertTrue(c in minOf(i, p)..maxOf(i, p), "$t")
                assertTrue(abs(c - i) <= abs(c - p) + 1, "$t")
            }
            assertTrue(soft != t.ink || t.ink == t.paper, "$t")
        }
    }

    @Test fun booksOwnFontIsKept() {
        val css = ReaderCss.build(TypeSettings(font = ReaderFont.BOOK), ReaderTheme.DAY)
        assertFalse("font-family" in css)
        assertTrue("text-align:justify" in css)
    }
}

class PagePictureTest {
    private fun fill(n: Int, f: (Int) -> Int) = IntArray(n) { f(it) or 0xFF000000.toInt() }

    @Test fun scansAndLineArtAreNotPhotos() {
        // mostly paper with a few dark strokes of type
        val scan = fill(1000) { if (it % 9 == 0) 0x202020 else 0xF4F0E8 }
        kotlin.test.assertFalse(com.brainiac.booklark.core.reading.PagePicture.isPhoto(scan))
    }

    @Test fun colourAndGreyPhotosAre() {
        val colour = fill(1000) { if (it % 2 == 0) 0x3070C0 else 0xC08030 }
        val grey = fill(1000) { val v = 40 + (it * 7) % 180; (v shl 16) or (v shl 8) or v }
        kotlin.test.assertTrue(com.brainiac.booklark.core.reading.PagePicture.isPhoto(colour))
        kotlin.test.assertTrue(com.brainiac.booklark.core.reading.PagePicture.isPhoto(grey))
    }
}

class TapLayoutTest {
    @Test fun zones() {
        val l = com.brainiac.booklark.core.reading.TapLayout.SIDES
        kotlin.test.assertEquals(com.brainiac.booklark.core.reading.TapAction.BACK, l.action(10f, 500f, 300f, 600f))
        kotlin.test.assertEquals(com.brainiac.booklark.core.reading.TapAction.MENU, l.action(150f, 500f, 300f, 600f))
        kotlin.test.assertEquals(com.brainiac.booklark.core.reading.TapAction.FORWARD, l.action(290f, 10f, 300f, 600f))
        val f = com.brainiac.booklark.core.reading.TapLayout.FORWARD
        kotlin.test.assertEquals(com.brainiac.booklark.core.reading.TapAction.FORWARD, f.action(10f, 500f, 300f, 600f))
        val v = com.brainiac.booklark.core.reading.TapLayout.TOP_BOTTOM
        kotlin.test.assertEquals(com.brainiac.booklark.core.reading.TapAction.BACK, v.action(150f, 50f, 300f, 600f))
        kotlin.test.assertEquals(com.brainiac.booklark.core.reading.TapAction.FORWARD, v.action(150f, 590f, 300f, 600f))
    }
}
