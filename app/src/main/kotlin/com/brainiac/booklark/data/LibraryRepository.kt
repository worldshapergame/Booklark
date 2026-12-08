package com.brainiac.booklark.data

import android.util.Log
import androidx.room.withTransaction
import com.brainiac.booklark.core.library.FolderNode
import com.brainiac.booklark.core.library.FolderTree
import com.brainiac.booklark.core.library.MoveProblem
import com.brainiac.booklark.core.reading.ReadingPosition
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.doc.Reflowed
import com.brainiac.booklark.enhance.Enhancement
import com.brainiac.booklark.scan.ScanStore
import com.brainiac.booklark.speech.Recognition
import com.brainiac.booklark.translation.Translations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** A snapshot of the whole library: every folder and book, with the folder tree's rules ready to use. */
data class Library(val folders: List<FolderEntity>, val books: List<BookEntity>) {
    val tree = FolderTree(folders.map { FolderNode(it.id, it.parentId, it.name) })
    private val booksByFolder = books.groupBy { it.folderId }

    fun booksIn(folder: Long?): List<BookEntity> = booksByFolder[folder].orEmpty()

    /** Books in [folder] and all its subfolders. */
    fun booksWithin(folder: Long): List<BookEntity> = tree.subtree(folder).flatMap { booksByFolder[it].orEmpty() }

    /** Up to [n] books to show on a folder's tile: the most recently opened, then the newest. */
    fun peek(folder: Long, n: Int = 4): List<BookEntity> =
        booksWithin(folder).sortedWith(compareByDescending<BookEntity> { it.lastOpened ?: 0L }.thenByDescending { it.added }).take(n)

    companion object { val EMPTY = Library(emptyList(), emptyList()) }
}

/** Every change to the library's folders and books goes through here. */
class LibraryRepository(private val db: AppDatabase, private val storage: Storage) {
    val library: Flow<Library> = combine(db.folders().all(), db.books().all()) { f, b -> Library(f, b) }

    fun watchBook(id: Long) = db.books().watch(id)
    suspend fun book(id: Long) = db.books().get(id)

    private suspend fun tree() = FolderTree(db.folders().allNow().map { FolderNode(it.id, it.parentId, it.name) })

    suspend fun createFolder(parent: Long?, name: String): Long {
        val clean = tree().freeName(parent, name)
        return db.folders().insert(FolderEntity(parentId = parent, name = clean))
    }

    suspend fun renameFolder(id: Long, name: String) {
        val f = db.folders().get(id) ?: return
        db.folders().update(f.copy(name = tree().freeName(f.parentId, name, except = id)))
    }

    /** Moves folders into [parent]; folders that cannot go there (into themselves) are left and reported. */
    suspend fun moveFolders(ids: List<Long>, parent: Long?): List<Pair<Long, MoveProblem>> = db.withTransaction {
        val t = tree()
        val problems = ids.mapNotNull { id -> t.checkMove(id, parent)?.let { id to it } }
        val ok = ids - problems.map { it.first }.toSet()
        for (id in ok) {
            val f = db.folders().get(id) ?: continue
            db.folders().update(f.copy(parentId = parent, name = FolderTree.uniqueName(f.name,
                t.childrenOf(parent).filter { it.id != id }.map { it.name })))
        }
        problems
    }

    /**
     * Deletes folders and everything below them. With [keepBooks] their books move up to the deleted
     * folder's parent; without it the books and their files are deleted too.
     */
    suspend fun deleteFolders(ids: List<Long>, keepBooks: Boolean) {
        val doomedBooks = ArrayList<BookEntity>()
        db.withTransaction {
            val t = tree()
            for (id in ids) {
                val f = db.folders().get(id) ?: continue
                val all = t.subtree(id)
                val books = db.books().inFolders(all)
                if (keepBooks) db.books().move(books.map { it.id }, f.parentId) else doomedBooks += books
                db.folders().delete(all.reversed())
            }
            if (!keepBooks) db.books().delete(doomedBooks.map { it.id })
        }
        doomedBooks.forEach(::deleteFiles)
    }

    suspend fun moveBooks(ids: List<Long>, folder: Long?) = db.books().move(ids, folder)

    suspend fun deleteBooks(ids: List<Long>) {
        val books = db.books().getAll(ids)
        db.books().delete(ids)
        books.forEach(::deleteFiles)
    }

    suspend fun setFavorite(ids: List<Long>, favorite: Boolean) = db.books().setFavorite(ids, favorite)
    suspend fun setStatus(ids: List<Long>, status: Int) = db.books().setStatus(ids, status)
    suspend fun setLanguage(id: Long, language: String?) = db.books().setLanguage(id, language)
    suspend fun opened(id: Long) = db.books().opened(id)
    suspend fun savePosition(id: Long, position: String, progress: Float, pages: Int) = db.books().savePosition(id, position, progress, pages)
    suspend fun update(book: BookEntity) = db.books().update(book)

    fun bookmarks(book: Long) = db.bookmarks().of(book)
    suspend fun addBookmark(book: Long, name: String, position: String, progress: Float) =
        db.bookmarks().insert(BookmarkEntity(bookId = book, name = name.trim().take(200), position = position, progress = progress))
    suspend fun renameBookmark(id: Long, name: String) = db.bookmarks().rename(id, name.trim().take(200))
    suspend fun deleteBookmark(id: Long) = db.bookmarks().delete(id)

    /** Adds [millis] of reading and [pages] pages read to [book]'s [day] (days counted from 1970 in local time). */
    suspend fun addReading(book: Long, day: Long, millis: Long, pages: Int) {
        if (millis <= 0 && pages <= 0) return
        db.reading().ensure(book, day)
        db.reading().add(book, day, millis, pages)
    }

    fun readingDays(book: Long) = db.reading().of(book)

    fun readingTotals() = db.reading().days()

    fun annotations(book: Long) = db.annotations().of(book)
    suspend fun addAnnotation(a: AnnotationEntity) = db.annotations().insert(a)
    suspend fun updateAnnotation(a: AnnotationEntity) = db.annotations().update(a)
    suspend fun deleteAnnotation(id: Long) = db.annotations().delete(id)

    /** Places, moves or (with null) removes the book's progress ribbon. */
    suspend fun setRibbon(book: Long, position: String?) = db.books().setRibbon(book, position)
    suspend fun setRibbonFollows(book: Long, follows: Boolean) = db.books().setRibbonFollows(book, follows)
    suspend fun setRightToLeft(book: Long, rtl: Boolean) = db.books().setRightToLeft(book, rtl)
    suspend fun setReflow(book: Long, reflow: Boolean) = db.books().setReflow(book, reflow)

    /** Sets how the books' covers are chosen; null follows the library default. */
    suspend fun setCoverMode(ids: List<Long>, mode: CoverMode?) = db.books().setCoverMode(ids, mode?.name)

    /**
     * Makes page [page] of the book (as laid out for thumbnails) its cover; or, given the [at] position of a page
     * in the reader, whichever thumbnail page that text begins on.
     */
    suspend fun usePageAsCover(id: Long, page: Int, at: ReadingPosition? = null) = withContext(Dispatchers.IO) {
        val book = db.books().get(id) ?: return@withContext
        var page = page
        val image = MuBook.open(storage, book).use { mu ->
            mu.layoutForThumbnails()
            if (at != null) page = runCatching { mu.pageOf(at) }.getOrDefault(page)
            page = page.coerceIn(0, (mu.pageCount() - 1).coerceAtLeast(0))
            mu.render(page, BookCovers.WIDTH)
        }
        val name = storage.saveCover(image, "${book.contentHash.take(20)}-p$page.webp")
        db.books().setPageCover(id, page, name)
        book.pageCoverFile?.takeIf { it != name }?.let { storage.cover(it).delete() }
    }

    /**
     * Looks again for the cover of every book in the library, for books imported before blank leaves and pages of
     * text were passed over: their first page may be a blank or a title page. Run once, after the update.
     */
    suspend fun findCoversAgain() = withContext(Dispatchers.IO) {
        for (b in db.books().allNow()) {
            runCatching { findCoverAgain(b) }.onFailure { Log.w("Library", "cover of ${b.title}", it) }
        }
    }

    private suspend fun findCoverAgain(b: BookEntity) {
        val file = storage.book(b.openName)
        if (!file.isFile) return
        val meta = if (file.extension.equals("epub", true)) BookCovers.epubMeta(file) else null
        // an EPUB's own cover image stays, unless it is blank
        meta?.let { BookCovers.declared(file, it) }?.let { it.recycle(); return }
        val namesCover = meta?.coverPath != null
        val found = MuBook.open(storage, b).use { mu -> mu.layoutForThumbnails(); BookCovers.find(mu, mu.pageCount()) }
        if (found != null && found.page == 0 && b.coverFile != null && !namesCover) {
            found.image.recycle() // the first page, as before
            return
        }
        val name = found?.let { storage.saveCover(it.image, "${b.contentHash.take(20)}-c${it.page}.webp") }
        db.books().setCoverFile(b.id, name)
        if (db.books().get(b.id) == null) name?.let { storage.cover(it).delete() } // deleted meanwhile
        b.coverFile?.takeIf { it != name }?.let { storage.cover(it).delete() }
    }

    private fun deleteFiles(b: BookEntity) {
        storage.book(b.fileName).delete()
        if (b.openName != b.fileName) storage.book(b.openName).delete()
        b.coverFile?.let { storage.cover(it).delete() }
        b.pageCoverFile?.let { storage.cover(it).delete() }
        Reflowed.forget(storage, b)
        Recognition.forget(storage, b)
        Translations.forget(storage, b)
        Enhancement.forget(storage, b)
        ScanStore(storage.scans).forget(b.id)
    }
}
