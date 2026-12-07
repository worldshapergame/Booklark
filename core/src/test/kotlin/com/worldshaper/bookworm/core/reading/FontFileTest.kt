package com.worldshaper.bookworm.core.reading

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class FontFileTest {
    /** A font file with just enough in it: names, style bits and an (empty) outline table. */
    private fun font(
        names: List<Triple<Int, Int, String>>, // platform, name id, text (Windows names in UTF-16, Mac in Latin-1)
        weight: Int = 400, fsSelection: Int = 0x40, macStyle: Int = 0, signature: String = "\u0000\u0001\u0000\u0000",
        outlines: String = "glyf",
    ): ByteArray {
        fun u16(o: ByteArrayOutputStream, v: Int) { o.write(v shr 8 and 0xFF); o.write(v and 0xFF) }
        fun u32(o: ByteArrayOutputStream, v: Int) { u16(o, v ushr 16); u16(o, v and 0xFFFF) }
        val name = ByteArrayOutputStream().also { o ->
            val strings = ByteArrayOutputStream()
            u16(o, 0); u16(o, names.size); u16(o, 6 + 12 * names.size)
            for ((platform, id, text) in names) {
                val bytes = if (platform == 3) text.toByteArray(Charsets.UTF_16BE) else text.toByteArray(Charsets.ISO_8859_1)
                u16(o, platform); u16(o, if (platform == 3) 1 else 0); u16(o, if (platform == 3) 0x409 else 0); u16(o, id)
                u16(o, bytes.size); u16(o, strings.size()); strings.write(bytes)
            }
            o.write(strings.toByteArray())
        }.toByteArray()
        val os2 = ByteArray(78).also { it[4] = (weight shr 8).toByte(); it[5] = weight.toByte(); it[62] = (fsSelection shr 8).toByte(); it[63] = fsSelection.toByte() }
        val head = ByteArray(54).also { it[44] = (macStyle shr 8).toByte(); it[45] = macStyle.toByte() }
        val tables = listOf("OS/2" to os2, outlines to ByteArray(4), "head" to head, "name" to name)
        return ByteArrayOutputStream().also { o ->
            o.write(signature.toByteArray(Charsets.ISO_8859_1)); u16(o, tables.size); u16(o, 0); u16(o, 0); u16(o, 0)
            var at = 12 + 16 * tables.size
            for ((tag, data) in tables) { o.write(tag.toByteArray(Charsets.ISO_8859_1)); u32(o, 0); u32(o, at); u32(o, data.size); at += data.size }
            for ((_, data) in tables) o.write(data)
        }.toByteArray()
    }

    @Test fun readsFamilyAndStyle() {
        val f = FontFile.read(font(listOf(Triple(3, 1, "Literata"), Triple(3, 2, "Regular"))))!!
        assertEquals(FontFace("Literata", "Regular", bold = false, italic = false), f)
        assertEquals(0, f.slot)
    }

    @Test fun tellsBoldAndItalicFromTheStyleBits() {
        assertEquals(1, FontFile.read(font(listOf(Triple(3, 1, "A"), Triple(3, 2, "Regular")), weight = 700))!!.slot)
        assertEquals(2, FontFile.read(font(listOf(Triple(3, 1, "A"), Triple(3, 2, "Regular")), fsSelection = 0x01))!!.slot)
        assertEquals(3, FontFile.read(font(listOf(Triple(3, 1, "A"), Triple(3, 2, "Regular")), macStyle = 3))!!.slot)
        // and from its style name when the bits say nothing
        assertEquals(3, FontFile.read(font(listOf(Triple(3, 1, "A"), Triple(3, 2, "Bold Oblique"))))!!.slot)
    }

    @Test fun prefersWindowsEnglishNamesAndKnowsOpenTypeOutlines() {
        val f = FontFile.read(font(listOf(Triple(1, 1, "Mac Name"), Triple(3, 1, "Win Name"), Triple(3, 2, "Italic")), signature = "OTTO", outlines = "CFF "))!!
        assertEquals("Win Name", f.family)
        assertTrue(f.italic)
        // only a Mac name: still read
        assertEquals("Old", FontFile.read(font(listOf(Triple(1, 1, "Old"))))!!.family)
    }

    @Test fun refusesWhatIsNotAUsableFont() {
        assertNull(FontFile.read("not a font at all".toByteArray()))
        assertNull(FontFile.read(font(listOf(Triple(3, 1, "No outlines")), outlines = "xxxx")))
        assertNull(FontFile.read(font(listOf(Triple(3, 2, "Regular")))))
        assertNull(FontFile.read(font(listOf(Triple(3, 1, "Cut short"))).copyOf(40)))
        assertTrue(FontFile.looksLikeFont("OTTO....".toByteArray()))
        assertFalse(FontFile.looksLikeFont("%PDF-1.7".toByteArray()))
    }

    @Test fun theStyleSheetUsesTheChosenFontWithAFallback() {
        val id = CustomFont.idOf("Literata")
        assertEquals("the id doesn't depend on case", id, CustomFont.idOf("LITERATA"))
        val font = CustomFont(id, "Literata", listOf(
            CustomFont.Face("/data/fonts/a1.ttf", bold = false, italic = false),
            CustomFont.Face("/data/fonts/b2.ttf", bold = true, italic = true),
        ))
        val css = ReaderCss.build(TypeSettings(font = ReaderFont.SANS, customFont = id), ReaderTheme.DAY, font)
        assertTrue(css, css.startsWith("@font-face{font-family:\"$id\";src:url(/data/fonts/a1.ttf);font-weight:normal;font-style:normal}"))
        assertTrue(css, "src:url(/data/fonts/b2.ttf);font-weight:bold;font-style:italic}" in css)
        assertTrue(css, "body{font-family:\"$id\",serif !important;" in css)
        assertFalse(css, "sans-serif" in css)

        // a font that isn't there any more, or a path that can't go into CSS: the font chosen before is used
        for (other in listOf(null, font.copy(id = "bwfother"), font.copy(faces = listOf(CustomFont.Face("/a b)c.ttf", false, false))))) {
            val fallback = ReaderCss.build(TypeSettings(font = ReaderFont.SANS, customFont = id), ReaderTheme.DAY, other)
            assertFalse(fallback, "@font-face" in fallback)
            assertTrue(fallback, "body{font-family:sans-serif !important;" in fallback)
        }
    }
}
