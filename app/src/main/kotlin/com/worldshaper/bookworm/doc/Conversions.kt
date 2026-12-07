package com.worldshaper.bookworm.doc

import org.apache.commons.compress.archivers.sevenz.SevenZFile
import com.worldshaper.bookworm.core.convert.Docx
import com.worldshaper.bookworm.core.convert.EpubWriter
import com.worldshaper.bookworm.core.convert.Odt
import com.worldshaper.bookworm.core.convert.Rtf
import com.worldshaper.bookworm.core.format.BookFormat
import com.worldshaper.bookworm.nativelib.Rar
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory

/** Turns formats MuPDF does not open into ones it does. */
object Conversions {
    /** Word, OpenDocument and RTF files: converted to EPUB on import (MuPDF doesn't read them). */
    val documents = setOf(BookFormat.DOCX, BookFormat.ODT, BookFormat.RTF)

    fun documentToEpub(format: BookFormat, src: File, dst: File, fallbackTitle: String) {
        val book = when (format) {
            BookFormat.DOCX -> Docx.toEpub(src, fallbackTitle)
            BookFormat.ODT -> Odt.toEpub(src, fallbackTitle)
            BookFormat.RTF -> Rtf.toEpub(src, fallbackTitle)
            else -> error("${format.label} is not a document format")
        }
        dst.outputStream().buffered().use { EpubWriter.write(book, it) }
    }

    private val imageExt = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "tif", "tiff", "jxr")

    private fun isImage(name: String) = name.substringAfterLast('.', "").lowercase() in imageExt

    /** Comic pages in reading order: natural sort of their paths ("2.jpg" before "10.jpg"). */
    private fun order(names: List<String>) = names.sortedWith(compareBy(com.worldshaper.bookworm.core.library.NaturalOrder) { it })

    /** A RAR comic (CBR) re-packed as a CBZ with the same pages in the same order. */
    fun cbrToCbz(src: File, dst: File) {
        val dir = createTempDirectory("cbr").toFile()
        try {
            val pages = Rar.extract(src, dir).withIndex().filter { isImage(it.value) }
                .associate { (i, name) -> name.replace('\\', '/') to File(dir, i.toString()) }
            ZipOutputStream(dst.outputStream().buffered()).use { zip ->
                order(pages.keys.toList()).forEachIndexed { i, name ->
                    zip.putNextEntry(ZipEntry("%05d.%s".format(i, name.substringAfterLast('.').lowercase())))
                    pages.getValue(name).inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    /** A 7-Zip comic (CB7) re-packed as a CBZ. */
    fun cb7ToCbz(src: File, dst: File) {
        SevenZFile.builder().setFile(src).get().use { sz ->
            val pages = HashMap<String, ByteArray>()
            var e = sz.nextEntry
            while (e != null) {
                if (!e.isDirectory && isImage(e.name)) pages[e.name] = sz.getInputStream(e).readBytes()
                e = sz.nextEntry
            }
            ZipOutputStream(dst.outputStream().buffered()).use { zip ->
                order(pages.keys.toList()).forEachIndexed { i, name ->
                    zip.putNextEntry(ZipEntry("%05d.%s".format(i, name.substringAfterLast('.').lowercase())))
                    zip.write(pages.getValue(name))
                    zip.closeEntry()
                }
            }
        }
    }

    /**
     * A zip that holds exactly one book file (".fb2.zip" and the like): the name of that entry, else null.
     */
    fun singleBookInZip(src: File, accepted: Set<String>): String? = runCatching {
        ZipFile(src).use { z ->
            val books = z.entries().asSequence().filter { !it.isDirectory && it.name.substringAfterLast('.').lowercase() in accepted }.toList()
            books.singleOrNull()?.name
        }
    }.getOrNull()

    fun extract(src: File, entry: String, dst: File) {
        ZipFile(src).use { z -> z.getInputStream(z.getEntry(entry)).use { inp -> dst.outputStream().use { inp.copyTo(it) } } }
    }

    /** Bytes of one entry of a zip (an EPUB's OPF or cover), or null. */
    fun zipEntry(src: File, entry: String): ByteArray? = runCatching {
        ZipFile(src).use { z -> z.getEntry(entry)?.let { e -> z.getInputStream(e).use { it.readBytes() } } }
    }.getOrNull()
}
