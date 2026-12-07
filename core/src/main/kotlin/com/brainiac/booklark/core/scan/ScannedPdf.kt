package com.brainiac.booklark.core.scan

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.OutputStream
import java.security.MessageDigest
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.math.abs
import kotlin.math.hypot

/** A place on a page's picture, in its pixels from the top left. */
data class Spot(val x: Float, val y: Float)

/**
 * A word read on a scanned page: what it says, its four corners on the page's picture (read from [tl], the tops of
 * its letters along [tl]–[tr]), and whether a space follows it on its line.
 */
data class ScannedWord(val text: String, val tl: Spot, val tr: Spot, val br: Spot, val bl: Spot, val spaceAfter: Boolean = true)

/** A scanned page: its picture as a JPEG, its size on paper in points (1/72 inch), and its words in reading order. */
class ScannedPage(val jpeg: ByteArray, val widthPt: Float, val heightPt: Float, val words: List<ScannedWord>)

/**
 * Writes a PDF of scanned pages: each page its picture, with the words read on it laid invisibly over where they
 * are, so the book can be searched and its text selected, copied and read aloud. Pages are written as they come;
 * [close] finishes the file.
 */
class ScannedPdf(
    out: OutputStream,
    private val title: String? = null,
    private val author: String? = null,
    /** The book's language, as a BCP 47 tag ("en", "pt-BR"). */
    private val language: String? = null,
    private val producer: String = "Booklark",
    private val created: ZonedDateTime = ZonedDateTime.now(ZoneOffset.UTC),
) : Closeable {
    private val out = Counting(out)
    private val offsets = ArrayList<Long>()
    private val pages = ArrayList<Int>()
    private val cids = LinkedHashMap<Int, Int>()
    private var closed = false

    init {
        this.out.write("%PDF-1.7\n%âãÏÓ\n".toByteArray(Charsets.ISO_8859_1))
        // objects 1 to 9 are written last, once every page and letter is known
        repeat(FIRST_PAGE_OBJECT - 1) { offsets += -1L }
    }

    fun add(page: ScannedPage) {
        check(!closed) { "The PDF is finished" }
        val image = Jpeg.info(page.jpeg)
        val imageObj = obj { stream(
            "/Type /XObject /Subtype /Image /Width ${image.width} /Height ${image.height} " +
                "/ColorSpace ${if (image.components == 1) "/DeviceGray" else "/DeviceRGB"} /BitsPerComponent 8 /Filter /DCTDecode",
            page.jpeg,
        ) }
        val content = content(page, image)
        val contentObj = obj { stream("/Filter /FlateDecode", deflate(content)) }
        pages += obj {
            dict(
                "/Type /Page /Parent $PAGES 0 R /MediaBox [0 0 ${n(page.widthPt)} ${n(page.heightPt)}] " +
                    "/Resources << /XObject << /Im0 $imageObj 0 R >> /Font << /F0 $FONT 0 R >> >> /Contents $contentObj 0 R",
            )
        }
    }

    /** The page's drawing: its picture filling it, then its words, invisible (render mode 3). */
    private fun content(page: ScannedPage, image: Jpeg.Info): ByteArray {
        val s = StringBuilder()
        s.append("q ${n(page.widthPt)} 0 0 ${n(page.heightPt)} 0 0 cm /Im0 Do Q\n")
        if (page.words.isEmpty()) return s.toString().toByteArray(Charsets.ISO_8859_1)
        val sx = page.widthPt / image.width
        val sy = page.heightPt / image.height
        fun pt(p: Spot) = Spot(p.x * sx, page.heightPt - p.y * sy)
        s.append("BT 3 Tr /F0 1 Tf\n")
        for ((i, w) in page.words.withIndex()) {
            val letters = w.text.codePoints().toArray()
            if (letters.isEmpty()) continue
            val tl = pt(w.tl); val tr = pt(w.tr); val bl = pt(w.bl)
            val ux = tr.x - tl.x
            val uy = tr.y - tl.y
            val length = hypot(ux, uy)
            val height = hypot(tl.x - bl.x, tl.y - bl.y)
            if (length < 0.01f || height < 0.01f) continue
            run(s, letters, bl, ux, uy, tl.x - bl.x, tl.y - bl.y)
            // a space after the word reaches to where the next one starts, when that is a little further along the
            // same line: then copied text has its spaces, and a selected line has no holes
            val next = page.words.getOrNull(i + 1) ?: continue
            if (!w.spaceAfter) continue
            val ntl = pt(next.tl)
            val along = ((ntl.x - tl.x) * ux + (ntl.y - tl.y) * uy) / length
            val across = ((ntl.x - tl.x) * -uy + (ntl.y - tl.y) * ux) / length
            val gap = along - length
            if (gap > 0.01f && gap < height * 3 && abs(across) < height / 2) {
                val start = Spot(bl.x + ux, bl.y + uy)
                run(s, intArrayOf(' '.code), start, ux / length * gap, uy / length * gap, tl.x - bl.x, tl.y - bl.y)
            }
        }
        s.append("ET\n")
        return s.toString().toByteArray(Charsets.ISO_8859_1)
    }

    /**
     * [letters] set invisibly from [origin] (the bottom of their start) so that they reach ([ax], [ay]) along and
     * ([upX], [upY]) up: each glyph is the same width, the run stretched to fit, on a baseline as far up as the
     * font's letters reach below theirs.
     */
    private fun run(s: StringBuilder, letters: IntArray, origin: Spot, ax: Float, ay: Float, upX: Float, upY: Float) {
        val advance = letters.size * GlyphlessFont.ADVANCE / GlyphlessFont.UNITS.toFloat()
        val lift = -GlyphlessFont.DESCENT / GlyphlessFont.UNITS.toFloat()
        val x = origin.x + upX * lift
        val y = origin.y + upY * lift
        s.append("${n(ax / advance)} ${n(ay / advance)} ${n(upX)} ${n(upY)} ${n(x)} ${n(y)} Tm <")
        for (cp in letters) s.append("%04X".format(cid(cp)))
        s.append("> Tj\n")
    }

    private fun cid(codePoint: Int): Int = cids.getOrPut(codePoint) {
        check(cids.size < 0xFFFE) { "Too many different letters for one PDF" }
        cids.size + 1
    }

    override fun close() {
        if (closed) return
        closed = true
        put(CATALOG) {
            dict(buildString {
                append("/Type /Catalog /Pages $PAGES 0 R /ViewerPreferences << /DisplayDocTitle true >>")
                language?.let { append(" /Lang ${text(it)}") }
            })
        }
        put(PAGES) { dict("/Type /Pages /Kids [${pages.joinToString(" ") { "$it 0 R" }}] /Count ${pages.size}") }
        put(INFO) {
            dict(buildString {
                title?.takeIf { it.isNotBlank() }?.let { append("/Title ${text(it)} ") }
                author?.takeIf { it.isNotBlank() }?.let { append("/Author ${text(it)} ") }
                append("/Producer ${text(producer)} /CreationDate ${text(DATE.format(created.withZoneSameInstant(ZoneOffset.UTC)))}")
            })
        }
        put(FONT) {
            dict("/Type /Font /Subtype /Type0 /BaseFont /${GlyphlessFont.NAME} /Encoding /Identity-H /DescendantFonts [$CID_FONT 0 R] /ToUnicode $TO_UNICODE 0 R")
        }
        put(CID_FONT) {
            dict(
                "/Type /Font /Subtype /CIDFontType2 /BaseFont /${GlyphlessFont.NAME} " +
                    "/CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> " +
                    "/FontDescriptor $DESCRIPTOR 0 R /DW ${GlyphlessFont.ADVANCE} /CIDToGIDMap $CID_TO_GID 0 R",
            )
        }
        put(DESCRIPTOR) {
            dict(
                "/Type /FontDescriptor /FontName /${GlyphlessFont.NAME} /Flags 5 " +
                    "/FontBBox [0 ${GlyphlessFont.DESCENT} ${GlyphlessFont.ADVANCE} ${GlyphlessFont.ASCENT}] /ItalicAngle 0 " +
                    "/Ascent ${GlyphlessFont.ASCENT} /Descent ${GlyphlessFont.DESCENT} /CapHeight ${GlyphlessFont.ASCENT} /StemV 80 /FontFile2 $FONT_FILE 0 R",
            )
        }
        put(FONT_FILE) { stream("/Length1 ${GlyphlessFont.bytes.size} /Filter /FlateDecode", deflate(GlyphlessFont.bytes)) }
        put(TO_UNICODE) { stream("/Filter /FlateDecode", deflate(toUnicode())) }
        put(CID_TO_GID) {
            // every letter is glyph 1; CID 0 (unused) stays .notdef
            val map = ByteArray((cids.size + 1) * 2)
            for (c in 1..cids.size) map[c * 2 + 1] = 1
            stream("/Filter /FlateDecode", deflate(map))
        }
        val xref = out.count
        val w = StringBuilder()
        w.append("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
        for (o in offsets) w.append("%010d 00000 n \n".format(o))
        val id = MessageDigest.getInstance("MD5").digest("$title|$author|$created|${pages.size}|$xref".toByteArray())
            .joinToString("") { "%02x".format(it) }
        w.append("trailer\n<< /Size ${offsets.size + 1} /Root $CATALOG 0 R /Info $INFO 0 R /ID [<$id> <$id>] >>\nstartxref\n$xref\n%%EOF\n")
        out.write(w.toString().toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }

    /** Which text each letter (CID) stands for, for search and copying. */
    private fun toUnicode(): ByteArray {
        val s = StringBuilder()
        s.append("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n")
        s.append("/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n")
        s.append("/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n")
        s.append("1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n")
        for (chunk in cids.entries.chunked(100)) {
            s.append("${chunk.size} beginbfchar\n")
            for ((cp, cid) in chunk) {
                s.append("<%04X> <".format(cid))
                String(Character.toChars(cp)).toByteArray(Charsets.UTF_16BE).forEach { s.append("%02X".format(it)) }
                s.append(">\n")
            }
            s.append("endbfchar\n")
        }
        s.append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n")
        return s.toString().toByteArray(Charsets.ISO_8859_1)
    }

    // --- writing objects

    private inner class Body {
        fun dict(entries: String) = out.write("<< $entries >>\n".toByteArray(Charsets.ISO_8859_1))
        fun stream(entries: String, data: ByteArray) {
            out.write("<< $entries /Length ${data.size} >>\nstream\n".toByteArray(Charsets.ISO_8859_1))
            out.write(data)
            out.write("\nendstream\n".toByteArray(Charsets.ISO_8859_1))
        }
    }

    /** A new object, numbered after those written so far. */
    private fun obj(body: Body.() -> Unit): Int {
        offsets += -1L
        val number = offsets.size
        put(number, body)
        return number
    }

    private fun put(number: Int, body: Body.() -> Unit) {
        offsets[number - 1] = out.count
        out.write("$number 0 obj\n".toByteArray(Charsets.ISO_8859_1))
        Body().body()
        out.write("endobj\n".toByteArray(Charsets.ISO_8859_1))
    }

    private class Counting(private val out: OutputStream) : OutputStream() {
        var count = 0L
        override fun write(b: Int) { out.write(b); count++ }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); count += len }
        override fun flush() = out.flush()
        override fun close() = out.close()
    }

    companion object {
        private const val CATALOG = 1
        private const val PAGES = 2
        private const val INFO = 3
        private const val FONT = 4
        private const val CID_FONT = 5
        private const val DESCRIPTOR = 6
        private const val FONT_FILE = 7
        private const val TO_UNICODE = 8
        private const val CID_TO_GID = 9
        private const val FIRST_PAGE_OBJECT = 10

        private val DATE = DateTimeFormatter.ofPattern("'D:'yyyyMMddHHmmss'Z'", Locale.ROOT)

        /** A number as short as it can be written. */
        internal fun n(v: Float): String {
            val s = String.format(Locale.ROOT, "%.4f", v).trimEnd('0').trimEnd('.')
            return if (s == "-0" || s.isEmpty()) "0" else s
        }

        /** A text string: UTF-16 with its byte order mark, in hex, which any text survives. */
        internal fun text(s: String): String =
            "<FEFF" + s.toByteArray(Charsets.UTF_16BE).joinToString("") { "%02X".format(it) } + ">"

        private fun deflate(data: ByteArray): ByteArray {
            val bytes = ByteArrayOutputStream()
            DeflaterOutputStream(bytes, Deflater(Deflater.BEST_COMPRESSION)).use { it.write(data) }
            return bytes.toByteArray()
        }
    }
}

/** What a PDF needs to know of a JPEG: its size and how many colours each pixel has. */
internal object Jpeg {
    class Info(val width: Int, val height: Int, val components: Int)

    fun info(jpeg: ByteArray): Info {
        require(jpeg.size > 4 && jpeg[0] == 0xFF.toByte() && jpeg[1] == 0xD8.toByte()) { "Not a JPEG" }
        var i = 2
        while (i + 4 <= jpeg.size) {
            if (jpeg[i] != 0xFF.toByte()) { i++; continue }
            val marker = jpeg[i + 1].toInt() and 0xFF
            if (marker == 0xFF) { i++; continue }
            if (marker == 0xD8 || marker in 0xD0..0xD7 || marker == 0x01) { i += 2; continue }
            val length = ((jpeg[i + 2].toInt() and 0xFF) shl 8) or (jpeg[i + 3].toInt() and 0xFF)
            // start of frame: any of C0–CF but the tables (C4, C8, CC)
            if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                val height = ((jpeg[i + 5].toInt() and 0xFF) shl 8) or (jpeg[i + 6].toInt() and 0xFF)
                val width = ((jpeg[i + 7].toInt() and 0xFF) shl 8) or (jpeg[i + 8].toInt() and 0xFF)
                val components = jpeg[i + 9].toInt() and 0xFF
                require(components == 1 || components == 3) { "A JPEG with $components colours a pixel" }
                require(width > 0 && height > 0) { "A JPEG with no size" }
                return Info(width, height, components)
            }
            i += 2 + length
        }
        throw IllegalArgumentException("A JPEG without a frame")
    }
}
