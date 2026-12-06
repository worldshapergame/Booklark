package com.worldshaper.bookworm.core.format

/**
 * Every kind of book file the app reads. [opener] is how the file reaches MuPDF:
 * opened directly (with the MIME type MuPDF knows it by), or converted first.
 */
enum class BookFormat(
    val label: String,
    val extensions: List<String>,
    val opener: Opener,
    val mime: String,
    /** Pages are fixed pictures (PDF, comics, scans) rather than text laid out for the screen. */
    val fixedLayout: Boolean,
) {
    PDF("PDF", listOf("pdf"), Opener.MUPDF, "application/pdf", true),
    EPUB("EPUB", listOf("epub", "kepub"), Opener.MUPDF, "application/epub+zip", false),
    MOBI("MOBI", listOf("mobi", "prc", "pdb"), Opener.MUPDF, "application/x-mobipocket-ebook", false),
    AZW3("AZW3", listOf("azw3", "azw", "kf8"), Opener.CONVERT_TO_EPUB, "application/x-mobi8-ebook", false),
    FB2("FB2", listOf("fb2", "fbz"), Opener.MUPDF, "application/x-fictionbook", false),
    XPS("XPS", listOf("xps", "oxps"), Opener.MUPDF, "application/oxps", true),
    CBZ("CBZ", listOf("cbz"), Opener.MUPDF, "application/vnd.comicbook+zip", true),
    CBT("CBT", listOf("cbt"), Opener.MUPDF, "application/x-cbt", true),
    CBR("CBR", listOf("cbr"), Opener.CONVERT_TO_CBZ, "application/vnd.comicbook-rar", true),
    CB7("CB7", listOf("cb7"), Opener.CONVERT_TO_CBZ, "application/x-cb7", true),
    DJVU("DjVu", listOf("djvu", "djv"), Opener.CONVERT_TO_PDF, "image/vnd.djvu", true),
    TXT("TXT", listOf("txt", "text"), Opener.MUPDF, "text/plain", false),
    HTML("HTML", listOf("html", "htm", "xhtml"), Opener.MUPDF, "text/html", false),
    MARKDOWN("Markdown", listOf("md", "markdown"), Opener.MUPDF, "text/markdown", false),
    DOCX("DOCX", listOf("docx"), Opener.CONVERT_TO_EPUB, "application/vnd.openxmlformats-officedocument.wordprocessingml.document", false),
    ODT("ODT", listOf("odt"), Opener.CONVERT_TO_EPUB, "application/vnd.oasis.opendocument.text", false),
    RTF("RTF", listOf("rtf"), Opener.CONVERT_TO_EPUB, "application/rtf", false),
    IMAGE("Image", listOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "tif", "tiff", "jxr", "psd"), Opener.MUPDF, "image/*", true),
    SVG("SVG", listOf("svg"), Opener.MUPDF, "image/svg+xml", true);

    enum class Opener { MUPDF, CONVERT_TO_EPUB, CONVERT_TO_CBZ, CONVERT_TO_PDF }

    companion object {
        private val byExt: Map<String, BookFormat> = entries.flatMap { f -> f.extensions.map { it to f } }.toMap()

        /** Every extension the app accepts (for file pickers and download capture). */
        val allExtensions: Set<String> get() = byExt.keys

        fun fromExtension(name: String): BookFormat? = byExt[name.substringAfterLast('.', "").lowercase()]

        /**
         * The format of a file from its first bytes ([head]: 64 KB, so a MOBI's record list is covered), falling back to its name.
         * The content wins over the name: an .epub that is really a PDF opens as a PDF.
         */
        fun detect(name: String, head: ByteArray): BookFormat? {
            val byName = fromExtension(name)
            fun at(off: Int, sig: String) = head.size >= off + sig.length && sig.indices.all { head[off + it] == sig[it].code.toByte() }
            fun atBytes(off: Int, vararg sig: Int) = head.size >= off + sig.size && sig.indices.all { head[off + it] == sig[it].toByte() }
            val text by lazy { String(head, Charsets.ISO_8859_1).trimStart('﻿', 'ï', '»', '¿', ' ', '\n', '\r', '\t') }
            return when {
                indexOf(head, "%PDF-") in 0..1023 -> PDF
                at(0, "AT&TFORM") -> DJVU
                at(60, "BOOKMOBI") -> if (mobiVersion(head) >= 8) AZW3 else MOBI
                at(60, "TEXtREAd") -> MOBI
                atBytes(0, 0x52, 0x61, 0x72, 0x21, 0x1A, 0x07) -> CBR
                atBytes(0, 0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C) -> CB7
                at(0, "PK\u0003\u0004") -> when {
                    at(30, "mimetypeapplication/epub+zip") -> EPUB
                    else -> byName?.takeIf { it.zipBased } ?: CBZ
                }
                text.startsWith("{\\rtf") -> RTF
                text.startsWith("<?xml") && text.contains("<FictionBook") -> FB2
                text.startsWith("<FictionBook") -> FB2
                text.startsWith("<svg") || (text.startsWith("<?xml") && text.contains("<svg")) -> SVG
                Regex("^(<!doctype html|<html)", RegexOption.IGNORE_CASE).containsMatchIn(text) -> byName.takeIf { it == HTML } ?: HTML
                atBytes(0, 0xFF, 0xD8, 0xFF) || atBytes(0, 0x89, 0x50, 0x4E, 0x47) || at(0, "GIF8") ||
                    (at(0, "RIFF") && at(8, "WEBP")) || at(0, "II*\u0000") || at(0, "MM\u0000*") || at(0, "BM") -> IMAGE
                else -> byName
            }
        }

        private val BookFormat.zipBased get() = this in setOf(EPUB, CBZ, DOCX, ODT, FB2)

        /** The MOBI header's file version: 8 means a KF8 (AZW3) book, which MuPDF does not lay out itself. */
        private fun mobiVersion(head: ByteArray): Int {
            if (head.size < 78) return 0
            val records = ((head[76].toInt() and 0xff) shl 8) or (head[77].toInt() and 0xff)
            if (records == 0 || head.size < 82) return 0
            val rec0 = ((head[78].toInt() and 0xff) shl 24) or ((head[79].toInt() and 0xff) shl 16) or
                ((head[80].toInt() and 0xff) shl 8) or (head[81].toInt() and 0xff)
            val v = rec0 + 16 + 20  // "MOBI" header starts 16 bytes into record 0; version is 20 bytes in
            if (v + 4 > head.size || v < 0) return 0
            if (String(head, rec0 + 16, 4, Charsets.ISO_8859_1) != "MOBI") return 0
            return ((head[v].toInt() and 0xff) shl 24) or ((head[v + 1].toInt() and 0xff) shl 16) or
                ((head[v + 2].toInt() and 0xff) shl 8) or (head[v + 3].toInt() and 0xff)
        }

        private fun indexOf(hay: ByteArray, needle: String): Int {
            val n = needle.toByteArray(Charsets.ISO_8859_1)
            outer@ for (i in 0..hay.size - n.size) {
                for (k in n.indices) if (hay[i + k] != n[k]) continue@outer
                return i
            }
            return -1
        }
    }
}
