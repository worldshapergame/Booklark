package com.brainiac.booklark.scan

import com.brainiac.booklark.core.scan.ScanSession
import java.io.File

/**
 * Where scans are kept, each in a folder of its own with its photos, the pages made from them, what was read on
 * those, and its [ScanSession]: the one being scanned ([draft]), those being made into books, and those of books
 * made (so that pages can be added to them later). Kept out of backups: the book itself is what is backed up.
 */
class ScanStore(val root: File) {
    init { root.mkdirs() }

    /** The scan being made now, before it becomes a book. */
    val draft: File get() = File(root, DRAFT)

    /** The scan [book] was made from. */
    fun ofBook(book: Long) = File(root, "$BOOK$book")

    /** Whether [book] was made by scanning (and so can have pages added). */
    fun hasScan(book: Long) = File(ofBook(book), SESSION).isFile

    fun load(dir: File): ScanSession? = runCatching { File(dir, SESSION).takeIf { it.isFile }?.readText() }.getOrNull()?.let(ScanSession::fromJson)

    fun save(dir: File, session: ScanSession) {
        dir.mkdirs()
        val tmp = File(dir, "$SESSION.tmp")
        tmp.writeText(session.toJson())
        if (!tmp.renameTo(File(dir, SESSION))) {
            File(dir, SESSION).delete()
            tmp.renameTo(File(dir, SESSION))
        }
    }

    /**
     * The draft, moved aside to be made into a book while another is scanned: the folder it now is in. The job making
     * it moves it on to [ofBook] once the book is in the library.
     */
    fun setAside(): File {
        val to = File(root, "$MAKING${System.currentTimeMillis()}")
        check(draft.renameTo(to)) { "The scan couldn't be put aside to be made" }
        return to
    }

    /** The scan in [dir] is the one [book] was made from: kept under it. */
    fun belongsTo(dir: File, book: Long): File {
        val to = ofBook(book)
        if (dir == to) return to
        to.deleteRecursively()
        check(dir.renameTo(to)) { "The scan couldn't be kept with its book" }
        return to
    }

    /** Lets go of everything kept in [dir] that its session no longer has: photos taken away, pages made before. */
    fun tidy(dir: File, session: ScanSession) {
        val keep = HashSet<String>()
        keep += SESSION
        keep += BEFORE
        for (p in session.photos) {
            keep += p.file
            for (i in 0 until 2) { keep += p.pageFile(i); keep += p.textFile(i) }
        }
        dir.listFiles()?.forEach { f -> if (f.isFile && f.name !in keep && !f.name.endsWith(".tmp")) f.delete() }
    }

    /** Throws away the scan [book] was made from (the book was deleted). */
    fun forget(book: Long) {
        ofBook(book).deleteRecursively()
    }

    /** The scans set aside to be made that no job is making any more (the app was stopped on them). */
    fun leftAside(): List<File> = root.listFiles()?.filter { it.isDirectory && it.name.startsWith(MAKING) }.orEmpty()

    companion object {
        const val SESSION = "scan.json"
        /** The session as it was before pages were added to a book's scan, to go back to. */
        const val BEFORE = "scan.before.json"
        private const val DRAFT = "draft"
        private const val BOOK = "book-"
        private const val MAKING = "making-"
    }
}
