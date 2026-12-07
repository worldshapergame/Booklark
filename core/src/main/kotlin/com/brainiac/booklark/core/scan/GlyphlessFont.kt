package com.brainiac.booklark.core.scan

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/**
 * A TrueType font with nothing to draw: two empty glyphs, each half an em wide. The invisible text over a scanned
 * page is set in it, every letter as glyph 1, so that the text can be found, selected and copied while the picture
 * underneath is what shows (the way Tesseract and OCRmyPDF make searchable PDFs).
 */
internal object GlyphlessFont {
    const val NAME = "GlyphLessFont"
    const val UNITS = 1000
    const val ADVANCE = 500
    /**
     * How far letters reach above and below their baseline. Readers that find no descent (0) make one up, so the
     * letters have a usual one, and the text over a word sits on a baseline a fifth of its height up.
     */
    const val ASCENT = 800
    const val DESCENT = -200

    val bytes: ByteArray by lazy { build() }

    private fun table(block: DataOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().also { DataOutputStream(it).block() }.toByteArray()

    private fun build(): ByteArray {
        val tables = sortedMapOf(
            "OS/2" to os2(),
            "cmap" to cmap(),
            "glyf" to ByteArray(0),
            "head" to head(),
            "hhea" to hhea(),
            "hmtx" to table { repeat(2) { writeShort(ADVANCE); writeShort(0) } },
            "loca" to table { repeat(3) { writeShort(0) } },
            "maxp" to maxp(),
            "name" to name(),
            "post" to post(),
        )
        val n = tables.size
        var power = 1
        var log = 0
        while (power * 2 <= n) { power *= 2; log++ }
        val out = ByteArrayOutputStream()
        val d = DataOutputStream(out)
        d.writeInt(0x00010000)
        d.writeShort(n)
        d.writeShort(power * 16)
        d.writeShort(log)
        d.writeShort(n * 16 - power * 16)
        var offset = 12 + 16 * n
        for ((tag, data) in tables) {
            d.writeBytes(tag)
            d.writeInt(checksum(data))
            d.writeInt(offset)
            d.writeInt(data.size)
            offset += (data.size + 3) / 4 * 4
        }
        var headAt = 0
        for ((tag, data) in tables) {
            if (tag == "head") headAt = out.size()
            d.write(data)
            repeat((4 - data.size % 4) % 4) { d.writeByte(0) }
        }
        val font = out.toByteArray()
        // the whole font's checksum comes out at 0xB1B0AFBA with this in head
        val adjust = (0xB1B0AFBAL - (checksum(font).toLong() and 0xFFFFFFFFL)).toInt()
        for (i in 0 until 4) font[headAt + 8 + i] = (adjust ushr (24 - 8 * i)).toByte()
        return font
    }

    private fun checksum(data: ByteArray): Int {
        var sum = 0
        var i = 0
        while (i < data.size) {
            var word = 0
            for (k in 0 until 4) word = (word shl 8) or (if (i + k < data.size) data[i + k].toInt() and 0xFF else 0)
            sum += word
            i += 4
        }
        return sum
    }

    private fun head() = table {
        writeInt(0x00010000) // version
        writeInt(0x00010000) // font revision
        writeInt(0) // checksum adjustment, set once the font is put together
        writeInt(0x5F0F3CF5) // magic number
        writeShort(0x000B) // baseline and left side bearing at 0, whole pixels per em
        writeShort(UNITS)
        writeLong(0) // created
        writeLong(0) // modified
        writeShort(0); writeShort(DESCENT); writeShort(ADVANCE); writeShort(ASCENT) // the box every glyph fits in
        writeShort(0) // mac style
        writeShort(8) // smallest readable size
        writeShort(2) // direction hint
        writeShort(0) // short loca offsets
        writeShort(0) // glyph data format
    }

    private fun hhea() = table {
        writeInt(0x00010000)
        writeShort(ASCENT)
        writeShort(DESCENT)
        writeShort(0) // line gap
        writeShort(ADVANCE) // widest advance
        writeShort(0); writeShort(0); writeShort(0) // bearings and extent
        writeShort(1); writeShort(0); writeShort(0) // upright caret
        repeat(4) { writeShort(0) }
        writeShort(0) // metric data format
        writeShort(2) // advances given for both glyphs
    }

    private fun maxp() = table {
        writeInt(0x00010000)
        writeShort(2) // glyphs
        writeShort(0); writeShort(0); writeShort(0); writeShort(0) // points and contours
        writeShort(2) // zones
        repeat(8) { writeShort(0) }
    }

    private fun os2() = table {
        writeShort(4) // version
        writeShort(ADVANCE) // average width
        writeShort(400) // regular weight
        writeShort(5) // normal width
        writeShort(0) // may be embedded and installed
        for (v in intArrayOf(650, 600, 0, 75, 650, 600, 0, 350, 50, 300)) writeShort(v) // sub/superscripts, strikeout
        writeShort(0) // family class
        write(ByteArray(10)) // panose
        repeat(4) { writeInt(0) } // unicode ranges
        writeBytes("NONE")
        writeShort(0x0040) // regular
        writeShort(0xFFFF); writeShort(0xFFFF) // first and last character
        writeShort(ASCENT); writeShort(DESCENT); writeShort(0) // typographic ascender, descender, gap
        writeShort(ASCENT); writeShort(-DESCENT) // windows ascent and descent
        repeat(2) { writeInt(0) } // code pages
        writeShort(ADVANCE); writeShort(ASCENT) // x-height and cap height
        writeShort(0); writeShort(32); writeShort(0) // default and break characters, context
    }

    /** A Unicode map with no characters in it: the PDF says which glyph each letter is. */
    private fun cmap() = table {
        writeShort(0); writeShort(1) // version, one map
        writeShort(3); writeShort(1); writeInt(12) // Windows Unicode, right after this header
        writeShort(4); writeShort(24); writeShort(0) // format 4, its length, any language
        writeShort(2); writeShort(2); writeShort(0); writeShort(0) // one segment
        writeShort(0xFFFF) // its end
        writeShort(0) // padding
        writeShort(0xFFFF) // its start
        writeShort(1) // delta
        writeShort(0) // range offset
    }

    private fun name() = table {
        val names = listOf(1 to NAME, 2 to "Regular", 4 to NAME, 6 to NAME)
        val strings = names.map { it.second.toByteArray(Charsets.UTF_16BE) }
        writeShort(0)
        writeShort(names.size)
        writeShort(6 + 12 * names.size)
        var at = 0
        for ((i, pair) in names.withIndex()) {
            writeShort(3); writeShort(1); writeShort(0x409); writeShort(pair.first)
            writeShort(strings[i].size); writeShort(at)
            at += strings[i].size
        }
        strings.forEach { write(it) }
    }

    private fun post() = table {
        writeInt(0x00030000) // no glyph names
        writeInt(0) // upright
        writeShort(-100); writeShort(50) // underline
        writeInt(1) // every glyph as wide
        repeat(4) { writeInt(0) }
    }
}
