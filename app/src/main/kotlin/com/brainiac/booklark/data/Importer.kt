package com.brainiac.booklark.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import com.brainiac.booklark.core.format.BookFormat
import com.brainiac.booklark.core.library.FolderImportPlan
import com.brainiac.booklark.core.meta.BookMeta
import com.brainiac.booklark.core.meta.TitleGuess
import com.brainiac.booklark.doc.Conversions
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.doc.Reflowed
import com.brainiac.booklark.enhance.Enhancement
import com.brainiac.booklark.speech.Recognition
import com.brainiac.booklark.translation.Translations
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** Progress of the imports running now, for the library's banner. */
data class ImportState(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val current: String? = null,
    val added: Int = 0,
    /** Books whose file wasn't on the phone (after a restore) and is back in its place. */
    val restored: Int = 0,
    val duplicates: Int = 0,
    val failed: List<String> = emptyList(),
    /** The single book just imported from "Open with", to open right away. */
    val openNow: Long? = null,
)

/** Brings book files into the library: copies, recognises, converts, reads metadata and covers. */
class Importer(
    private val context: Context,
    private val db: AppDatabase,
    private val storage: Storage,
    private val repo: LibraryRepository,
    private val scope: CoroutineScope,
    /** Called with each new book's content hash and id, so notes waiting for it from a backup find it. */
    private val added: suspend (hash: String, id: Long) -> Unit = { _, _ -> },
) {
    private val _state = MutableStateFlow(ImportState())
    val state: StateFlow<ImportState> = _state
    private val lock = Mutex()

    fun clearFinished() = _state.update { if (it.running) it else ImportState() }
    fun consumeOpenNow() = _state.update { it.copy(openNow = null) }

    /** Imports documents picked by the user into [folder]; with [openSingle] a lone new book opens straight away. */
    fun importUris(uris: List<Uri>, folder: Long?, openSingle: Boolean = false) {
        if (uris.isEmpty()) return
        begin(uris.size)
        scope.launch(Dispatchers.IO) {
            lock.withLock {
                var last: Long? = null
                for (u in uris) last = importOne(displayName(u) ?: u.lastPathSegment ?: "book", folder) { context.contentResolver.openInputStream(u) } ?: last
                finish(if (openSingle && uris.size == 1) last else null)
            }
        }
    }

    /** Imports a whole device folder, recreating its subfolders inside [folder]. */
    fun importTree(tree: Uri, folder: Long?) {
        scope.launch(Dispatchers.IO) {
            lock.withLock {
                val root = DocumentFile.fromTreeUri(context, tree) ?: return@withLock
                val files = ArrayList<Pair<String, DocumentFile>>()
                fun walk(dir: DocumentFile, path: String) {
                    for (f in dir.listFiles()) {
                        val name = f.name ?: continue
                        if (f.isDirectory) walk(f, "$path$name/")
                        else if (BookFormat.fromExtension(name) != null || name.endsWith(".zip", true)) files += "$path$name" to f
                    }
                }
                walk(root, "")
                begin(files.size)
                val plan = FolderImportPlan(root.name ?: "Imported", files.map { it.first })
                val ids = HashMap<List<String>, Long>()
                for (p in plan.folders) {
                    val parent = if (p.size == 1) folder else ids.getValue(p.dropLast(1))
                    ids[p] = repo.createFolder(parent, p.last())
                }
                files.forEachIndexed { i, (_, doc) ->
                    importOne(doc.name ?: "book", ids.getValue(plan.targets[i])) { context.contentResolver.openInputStream(doc.uri) }
                }
                finish(null)
            }
        }
    }

    /** Imports a file the app made or downloaded itself (scans, downloads). Returns the book's id. */
    suspend fun importFile(file: File, name: String, folder: Long?): Long? = withContext(Dispatchers.IO) {
        lock.withLock {
            begin(1)
            importOne(name, folder) { file.inputStream() }.also { finish(null) }
        }
    }

    /**
     * Puts the file the reader picked at [uri] in the place of book [id]'s, which isn't on this phone (Google's backup
     * brought the library back without its files). The same file comes back as it was; another copy of the book takes
     * its place, keeping its place in the library, notes and where it was being read. A file that is another book of the
     * library already is refused.
     */
    fun bringBack(id: Long, uri: Uri): Job = scope.launch(Dispatchers.IO) {
        lock.withLock {
            val book = db.books().get(id) ?: return@withLock
            begin(1)
            importOne(displayName(uri) ?: uri.lastPathSegment ?: "book", book.folderId, into = book) { context.contentResolver.openInputStream(uri) }
            finish(null)
        }
    }

    /**
     * Puts the book file [file] in the place of book [id]'s, keeping the book itself (its place in the library, its
     * notes, where it was being read): pages were added to a scanned book. False when the book is gone or the file
     * isn't one this app knows.
     */
    suspend fun replace(id: Long, file: File): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            val book = db.books().get(id) ?: return@withLock false
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { inp ->
                val buf = ByteArray(1 shl 16)
                while (true) { val n = inp.read(buf); if (n < 0) break; digest.update(buf, 0, n) }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            val format = BookFormat.detect(file.name, readHead(file, 1 shl 16)) ?: return@withLock false
            val key = hash.take(20)
            val stored = "$key.${format.extensions.first()}"
            file.copyTo(storage.book(stored), overwrite = true)
            val info = try {
                inspect(storage.book(stored), format, key)
            } catch (e: Throwable) {
                if (stored != book.fileName) storage.book(stored).delete()
                Log.w("Importer", "the new file of book $id couldn't be opened", e)
                return@withLock false
            }
            db.books().update(book.copy(
                fileName = stored, openName = stored, size = storage.book(stored).length(), contentHash = hash,
                pageCount = info.pages, coverFile = info.cover ?: book.coverFile,
            ))
            if (book.fileName != stored) storage.book(book.fileName).delete()
            if (book.openName != book.fileName && book.openName != stored) storage.book(book.openName).delete()
            book.coverFile?.takeIf { it != info.cover && info.cover != null }?.let { storage.cover(it).delete() }
            Reflowed.forget(storage, book)
            Recognition.forget(storage, book)
            Translations.forget(storage, book)
            Enhancement.forget(storage, book)
            true
        }
    }

    private fun begin(n: Int) = _state.update {
        if (it.running) it.copy(total = it.total + n) else ImportState(running = true, total = n)
    }

    private fun finish(openNow: Long?) = _state.update { it.copy(running = false, current = null, openNow = openNow) }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    /**
     * Returns the id of the book (new, or the one already in the library), or null when it failed. A book already in
     * the library whose file isn't on the phone gets it back. With [into], the file goes in that book's place.
     */
    private suspend fun importOne(name: String, folder: Long?, into: BookEntity? = null, open: () -> InputStream?): Long? {
        _state.update { it.copy(current = name) }
        val tmp = File.createTempFile("import", ".tmp", storage.scratch)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val input = open() ?: error("cannot read")
            input.use { inp -> tmp.outputStream().use { out ->
                val buf = ByteArray(1 shl 16)
                while (true) { val n = inp.read(buf); if (n < 0) break; digest.update(buf, 0, n); out.write(buf, 0, n) }
            } }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            val existing = db.books().byHash(hash)
            if (existing != null && into != null && existing.id != into.id)
                error("this file is “${existing.title}”, which is in the library already")
            val target = existing ?: into
            if (target != null) {
                if (existing != null && storage.hasFile(existing)) {
                    _state.update { it.copy(done = it.done + 1, duplicates = it.duplicates + 1) }
                } else {
                    bringBack(target, store(name, tmp, hash), hash)
                    _state.update { it.copy(done = it.done + 1, restored = it.restored + 1) }
                }
                return target.id
            }
            val s = store(name, tmp, hash)
            val (title, author) = TitleGuess.choose(s.info.meta, s.fileName)
            val id = db.books().insert(BookEntity(
                folderId = folder, title = title, author = author, series = s.info.meta.series, seriesIndex = s.info.meta.seriesIndex,
                language = s.info.meta.language, format = s.format.name, fileName = s.stored, openName = s.openName, originalName = s.fileName,
                size = storage.book(s.stored).length(), contentHash = hash, pageCount = s.info.pages, coverFile = s.info.cover,
            ))
            runCatching { added(hash, id) }.onFailure { Log.w("Importer", "notes waiting for $name", it) }
            _state.update { it.copy(done = it.done + 1, added = it.added + 1) }
            return id
        } catch (e: Throwable) {
            Log.w("Importer", "import of $name failed", e)
            _state.update { it.copy(done = it.done + 1, failed = it.failed + "$name: ${e.message ?: e.javaClass.simpleName}") }
            return null
        } finally {
            tmp.delete()
        }
    }

    /** A book file put in storage: its format, the name it came with, the names it is kept and opened by, what it holds. */
    private class Stored(val format: BookFormat, val fileName: String, val stored: String, val openName: String, val info: Inspection)

    /** Keeps the file [tmp] (named [name], content [hash]) in storage, converted where MuPDF needs it, and looks inside. */
    private suspend fun store(name: String, tmp: File, hash: String): Stored {
        var fileName = name
        var src = tmp
        // a zip holding one book (".fb2.zip"): take the book out
        if (name.endsWith(".zip", true)) {
            Conversions.singleBookInZip(tmp, BookFormat.allExtensions - setOf("jpg", "jpeg", "png", "gif", "webp", "bmp"))?.let { entry ->
                val inner = File.createTempFile("import", ".tmp", storage.scratch)
                Conversions.extract(tmp, entry, inner)
                src = inner; fileName = entry.substringAfterLast('/')
            }
        }
        val head = readHead(src, 1 shl 16)
        val format = BookFormat.detect(fileName, head) ?: error("not a book file this app knows")
        val key = hash.take(20)
        val stored = "$key.${format.extensions.first()}"
        src.copyTo(storage.book(stored), overwrite = true)
        if (src != tmp) src.delete()
        val openName = convert(format, stored, key, TitleGuess.fromFileName(fileName))
        return Stored(format, fileName, stored, openName, inspect(storage.book(openName), format, key))
    }

    /**
     * Book [book]'s file wasn't on the phone: [s] takes its place. Its title, folder, notes and place stay; its cover
     * stays when the picture is here (a cover chosen from a page, say), else the file's own. Another copy of the book
     * ([hash] not the book's) changes the book's hash, and what was worked out from the old copy is forgotten.
     */
    private suspend fun bringBack(book: BookEntity, s: Stored, hash: String) {
        val cover = book.coverFile?.takeIf { storage.cover(it).isFile } ?: s.info.cover
        db.books().update(book.copy(
            format = s.format.name, fileName = s.stored, openName = s.openName, size = storage.book(s.stored).length(),
            contentHash = hash, pageCount = s.info.pages.takeIf { it > 0 } ?: book.pageCount,
            coverFile = cover, pageCoverFile = book.pageCoverFile?.takeIf { storage.cover(it).isFile },
        ))
        s.info.cover?.takeIf { it != cover }?.let { storage.cover(it).delete() }
        if (hash != book.contentHash) {
            for (old in setOf(book.fileName, book.openName) - setOf(s.stored, s.openName)) storage.book(old).delete()
            Reflowed.forget(storage, book)
            Recognition.forget(storage, book)
            Translations.forget(storage, book)
            Enhancement.forget(storage, book)
        }
    }

    /** Makes the file MuPDF will open, when the original needs converting. Returns its name. */
    private fun convert(format: BookFormat, stored: String, key: String, fallbackTitle: String): String = when (format.opener) {
        BookFormat.Opener.MUPDF -> stored
        BookFormat.Opener.CONVERT_TO_CBZ -> "$key.open.cbz".also { out ->
            if (format == BookFormat.CBR) Conversions.cbrToCbz(storage.book(stored), storage.book(out))
            else Conversions.cb7ToCbz(storage.book(stored), storage.book(out))
        }
        BookFormat.Opener.CONVERT_TO_PDF, BookFormat.Opener.CONVERT_TO_EPUB -> if (format in Conversions.documents) {
            "$key.open.epub".also { out -> Conversions.documentToEpub(format, storage.book(stored), storage.book(out), fallbackTitle) }
        } else
            NativeConversions.convert(format, storage.book(stored), storage, key) ?: error("${format.label} books are not supported yet")
    }

    private class Inspection(val meta: BookMeta, val pages: Int, val cover: String?)

    /** Metadata, page count and a cover image for a newly stored book. */
    private suspend fun inspect(file: File, format: BookFormat, key: String): Inspection {
        var meta = BookMeta()
        var coverBitmap: Bitmap? = null
        if (file.extension.equals("epub", true)) {
            BookCovers.epubMeta(file)?.let { meta = it }
            coverBitmap = BookCovers.declared(file, meta)
        }
        var pages = 0
        runCatching {
            MuBook.open(file, MuBook.mimeFor(format)).use { book ->
                book.layoutForThumbnails()
                pages = book.pageCount()
                meta = meta.copy(
                    title = meta.title ?: book.meta(MuBook.META_TITLE),
                    author = meta.author ?: book.meta(MuBook.META_AUTHOR),
                )
                // no cover image of its own: the first picture among the opening pages, past any blank leaves
                if (coverBitmap == null) coverBitmap = BookCovers.find(book, pages)?.image
            }
        }.onFailure { if (format.opener != BookFormat.Opener.MUPDF || pages == 0) throw it }
        val cover = coverBitmap?.let { storage.saveCover(it, "$key.webp") }
        return Inspection(meta, pages, cover)
    }

    private fun readHead(f: File, n: Int): ByteArray = f.inputStream().use { inp ->
        val buf = ByteArray(n)
        var got = 0
        while (got < n) { val r = inp.read(buf, got, n - got); if (r < 0) break; got += r }
        buf.copyOf(got)
    }

}

/** Conversions that need native code (DjVu, AZW3). Filled in by the native module. */
object NativeConversions {
    var converter: ((BookFormat, File, Storage, String) -> String?)? = null
    fun convert(format: BookFormat, src: File, storage: Storage, key: String): String? = converter?.invoke(format, src, storage, key)
}
