package com.brainiac.booklark.enhance

import android.util.Log
import com.artifex.mupdf.fitz.Buffer
import com.artifex.mupdf.fitz.ColorSpace
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.Image
import com.artifex.mupdf.fitz.Matrix
import com.artifex.mupdf.fitz.PDFDocument
import com.artifex.mupdf.fitz.PDFObject
import com.artifex.mupdf.fitz.PDFPage
import com.artifex.mupdf.fitz.PDFProcessor
import com.artifex.mupdf.fitz.Shade
import com.brainiac.booklark.doc.PagePicture
import java.io.Closeable
import java.io.File
import java.util.Locale

/**
 * A PDF made a copy of with its pictures enhanced, in [work] (a copy of the book's file, changed in place): each page's
 * content is read for where its pictures are drawn, and a picture enhanced at that place has its image replaced by the
 * enhanced one, in the same object, so every page drawing it and everything else in the file (text, drawings, links,
 * contents, forms) stays as it was. Pictures inside forms or written into the content itself stay as they are.
 *
 * MuPDF lets one thread at a time use a document: the caller keeps to one.
 */
internal class PdfCopy(private val work: File) : Closeable {
    private var doc: PDFDocument = open()

    /** The image objects replaced already (pictures used on several pages are done once). */
    private val replaced = HashSet<Int>()

    /** The bytes of images replaced and not yet written to [work]. */
    private var pending = 0L

    /** Pictures replaced in all. */
    var count = 0
        private set

    /** The first enhanced picture that couldn't be put in, and why: what is said when none could. */
    var problem: String? = null
        private set

    init {
        // a file MuPDF had to mend can't be added to: written out whole once first
        if (!doc.canBeSavedIncrementally()) rewrite()
    }

    private fun open(): PDFDocument =
        Document.openDocument(work.path).asPDF() ?: error("not a PDF")

    private fun rewrite() {
        val tmp = File(work.path + ".whole")
        doc.save(tmp.path, "")
        doc.destroy()
        if (!tmp.renameTo(work)) { tmp.delete(); error("couldn't write the copy") }
        doc = open()
    }

    /** Page [index]'s pictures [enhanced] (each where it is drawn, and its enhanced file) put in place of theirs. */
    fun put(index: Int, enhanced: List<Pair<PagePicture, File>>) {
        if (enhanced.isEmpty()) return
        val page = doc.loadPage(index) as PDFPage
        try {
            val drawn = ArrayList<Drawn>()
            val walker = Walker(CopyPlan.Placing(page.transform), drawn)
            page.process(walker)
            var found = 0
            for (d in drawn) {
                if (d.number in replaced) { found++; continue }
                val file = enhanced.firstOrNull { (p, _) -> p.isAt(d.width, d.height, d.at) }?.second ?: continue
                found++
                runCatching { replace(d.ref, file) }
                    .onSuccess { if (it) { replaced += d.number; count++ } else note(index, "${d.name} is a kind of picture left as it is") }
                    .onFailure {
                        Log.w(Enhancement.TAG, "page ${index + 1}: ${d.name} not replaced", it)
                        note(index, "${d.name} not replaced: ${it.message ?: it.javaClass.simpleName}")
                    }
            }
            if (found == 0) {
                note(
                    index,
                    "enhanced " + enhanced.joinToString { (p, _) -> said(p.width, p.height, p.at) } +
                        "; drawn " + drawn.joinToString { "${it.name} " + said(it.width, it.height, it.at) }.ifEmpty { "none" } +
                        walker.lost.joinToString(prefix = "; not followed ").takeIf { walker.lost.isNotEmpty() }.orEmpty(),
                )
            }
        } finally {
            page.destroy()
        }
        // what was added is written out now and then, so a long book never sits in memory
        if (pending > FLUSH) {
            doc.save(work.path, "incremental")
            doc.destroy()
            doc = open()
            pending = 0
        }
    }

    private fun note(index: Int, what: String) {
        Log.w(Enhancement.TAG, "page ${index + 1}: $what")
        if (problem == null) problem = "page ${index + 1}: $what"
    }

    private fun said(w: Int, h: Int, m: Matrix) =
        "$w×$h at [%.1f %.1f %.1f %.1f %.1f %.1f]".format(Locale.ROOT, m.a, m.b, m.c, m.d, m.e, m.f)

    /** Writes the copy to [out], the images replaced left out. */
    fun finish(out: File) {
        doc.save(out.path, "garbage=compact")
    }

    override fun close() {
        runCatching { doc.destroy() }
    }

    /** Puts [file]'s picture in the place of the image object [ref]: false when it is one left alone. */
    private fun replace(ref: PDFObject, file: File): Boolean {
        // MuPDF says what is a stream only of a reference to it (an object looked up has no number to ask by)
        if (!ref.isStream) return false
        val old = ref.resolve()
        // stencils, and pictures made see-through by colour (whose colours the enhanced copy doesn't keep exactly)
        if (old.get("ImageMask")?.asBoolean() == true || old.get("Mask")?.isArray == true || (old.get("SMaskInData")?.asInteger() ?: 0) != 0) return false
        val image = Image(file.path)
        val added = try { doc.addImage(image) } finally { image.destroy() }
        try {
            val made = added.resolve()
            val raw = added.readRawStream()
            // the old picture's own description goes; what is said of it besides (its soft mask, optional content,
            // metadata, structure) stays, as do the objects pointing to it
            for (key in PIXELS) old.delete(key)
            for (key in made) {
                val k = key.asName()
                if (k != "Length") old.put(k, made.get(k))
            }
            val buffer = Buffer(raw.size)
            try {
                buffer.writeBytes(raw)
                old.writeRawStream(buffer)
            } finally {
                buffer.destroy()
            }
            pending += raw.size
            return true
        } finally {
            doc.deleteObject(added.asIndirect())
        }
    }

    /** A picture drawn by a page's content: its name there, its object, size in pixels and place on the page. */
    private class Drawn(val name: String, val ref: PDFObject, val number: Int, val width: Int, val height: Int, val at: Matrix)

    /** Reads a page's content for its pictures (the operators that move them; nothing is drawn). */
    private class Walker(private val placing: CopyPlan.Placing, private val drawn: MutableList<Drawn>) : PDFProcessor() {
        private val resources = ArrayList<PDFObject>()
        private var given = 0

        /** Pictures drawn that couldn't be followed to their image object, and why. */
        val lost = ArrayList<String>()

        override fun pushResources(res: PDFObject?) { given++; if (res != null && !res.isNull) resources.add(res) }
        override fun popResources() { if (resources.isNotEmpty()) resources.removeAt(resources.size - 1) }
        override fun op_q() = placing.save()
        override fun op_Q() = placing.restore()
        override fun op_cm(a: Float, b: Float, c: Float, d: Float, e: Float, f: Float) = placing.transform(Matrix(a, b, c, d, e, f))

        // MuPDF decodes no image for a processor that doesn't ask (image is null): its size is read from its object
        override fun op_Do_image(name: String?, image: Image?) {
            if (name == null) { lost += "a picture without a name"; return }
            val pictures = resources.lastOrNull()?.get("XObject")
            if (pictures == null || pictures.isNull) { lost += "$name (no pictures among the resources; given $given, kept ${resources.size})"; return }
            val ref = pictures.get(name)
            if (ref == null || ref.isNull || !ref.isIndirect) { lost += "$name (not an object of its own)"; return }
            val obj = ref.resolve()
            if (image?.imageMask ?: (obj.get("ImageMask")?.asBoolean() == true)) return
            val width = image?.width ?: obj.get("Width").asInteger()
            val height = image?.height ?: obj.get("Height").asInteger()
            if (width <= 0 || height <= 0) { lost += "$name (${width}×$height)"; return }
            drawn += Drawn(name, ref, ref.asIndirect(), width, height, placing.placed())
        }

        // the rest move nothing; every object they are given may be null (MuPDF loads only what is asked for)
        override fun op_gs(name: String?, extGState: PDFObject?) = Unit
        override fun op_w(lineWidth: Float) = Unit
        override fun op_j(lineJoin: Float) = Unit
        override fun op_J(lineCap: Float) = Unit
        override fun op_M(miterLimit: Float) = Unit
        override fun op_d(array: FloatArray?, phase: Float) = Unit
        override fun op_ri(intent: String?) = Unit
        override fun op_i(flatness: Float) = Unit
        override fun op_m(x: Float, y: Float) = Unit
        override fun op_l(x: Float, y: Float) = Unit
        override fun op_c(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) = Unit
        override fun op_v(x2: Float, y2: Float, x3: Float, y3: Float) = Unit
        override fun op_y(x1: Float, y1: Float, x3: Float, y3: Float) = Unit
        override fun op_h() = Unit
        override fun op_re(x: Float, y: Float, w: Float, h: Float) = Unit
        override fun op_S() = Unit
        override fun op_s() = Unit
        override fun op_F() = Unit
        override fun op_f() = Unit
        override fun op_fstar() = Unit
        override fun op_B() = Unit
        override fun op_Bstar() = Unit
        override fun op_b() = Unit
        override fun op_bstar() = Unit
        override fun op_n() = Unit
        override fun op_W() = Unit
        override fun op_Wstar() = Unit
        override fun op_BT() = Unit
        override fun op_ET() = Unit
        override fun op_Tc(charSpace: Float) = Unit
        override fun op_Tw(wordSpace: Float) = Unit
        override fun op_Tz(scale: Float) = Unit
        override fun op_TL(leading: Float) = Unit
        override fun op_Tf(name: String?, size: Float) = Unit
        override fun op_Tr(render: Float) = Unit
        override fun op_Ts(rise: Float) = Unit
        override fun op_Td(tx: Float, ty: Float) = Unit
        override fun op_TD(tx: Float, ty: Float) = Unit
        override fun op_Tm(a: Float, b: Float, c: Float, d: Float, e: Float, f: Float) = Unit
        override fun op_Tstar() = Unit
        override fun op_TJ(array: Array<Any>?) = Unit
        override fun op_Tj(str: String?) = Unit
        override fun op_Tj(str: ByteArray?) = Unit
        override fun op_squote(str: String?) = Unit
        override fun op_squote(str: ByteArray?) = Unit
        override fun op_dquote(aw: Float, ac: Float, str: String?) = Unit
        override fun op_dquote(aw: Float, ac: Float, str: ByteArray?) = Unit
        override fun op_d0(wx: Float, wy: Float) = Unit
        override fun op_d1(wx: Float, wy: Float, llx: Float, lly: Float, urx: Float, ury: Float) = Unit
        override fun op_CS(name: String?, cs: ColorSpace?) = Unit
        override fun op_cs(name: String?, cs: ColorSpace?) = Unit
        override fun op_SC_color(color: FloatArray?) = Unit
        override fun op_sc_color(color: FloatArray?) = Unit
        override fun op_SC_pattern(name: String?, idx: Int, color: FloatArray?) = Unit
        override fun op_sc_pattern(name: String?, idx: Int, color: FloatArray?) = Unit
        override fun op_SC_shade(name: String?) = Unit
        override fun op_sc_shade(name: String?) = Unit
        override fun op_G(gray: Float) = Unit
        override fun op_g(gray: Float) = Unit
        override fun op_RG(r: Float, g: Float, b: Float) = Unit
        override fun op_rg(r: Float, g: Float, b: Float) = Unit
        override fun op_K(c: Float, m: Float, y: Float, k: Float) = Unit
        override fun op_k(c: Float, m: Float, y: Float, k: Float) = Unit
        override fun op_BI(image: Image?) = Unit
        override fun op_sh(name: String?, shade: Shade?) = Unit
        override fun op_Do_form(name: String?, form: PDFObject?, pageResources: PDFObject?) = Unit
        override fun op_MP(tag: String?) = Unit
        override fun op_DP(tag: String?, raw: PDFObject?) = Unit
        override fun op_BMC(tag: String?) = Unit
        override fun op_BDC(tag: String?, raw: PDFObject?) = Unit
        override fun op_EMC() = Unit
        override fun op_BX() = Unit
        override fun op_EX() = Unit
    }

    companion object {
        /** An image's keys that describe its pixels, which the enhanced picture says anew. */
        private val PIXELS = listOf(
            "Width", "Height", "BitsPerComponent", "ColorSpace", "Filter", "DecodeParms", "Decode", "Alternates",
            "Length", "DL", "F", "FFilter", "FDecodeParms", "SMaskInData",
        )

        /** Bytes of new pictures kept in memory before they are written out. */
        private const val FLUSH = 32L * 1024 * 1024
    }
}
