package com.brainiac.booklark.data

import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** A book in a backup with everything kept about it. Ids inside are the ones of the phone the backup was made on. */
@Serializable
data class BookBackup(
    val book: BookEntity,
    val bookmarks: List<BookmarkEntity> = emptyList(),
    val marks: List<AnnotationEntity> = emptyList(),
    val days: List<ReadingDay> = emptyList(),
)

/** What a backup file holds, as `booklark.json` (`bookworm.json` before the app was renamed), its first entry. */
@Serializable
data class BackupManifest(
    val app: String = APP,
    val version: Int = VERSION,
    val made: Long,
    /** Whether the book files and covers are in the backup too, under books/ and covers/. */
    val withFiles: Boolean,
    val folders: List<FolderEntity> = emptyList(),
    val books: List<BookBackup> = emptyList(),
    val settings: List<SettingValue> = emptyList(),
    /** Imported fonts in the backup, under fonts/. */
    val fonts: List<String> = emptyList(),
) {
    val marks get() = books.sumOf { it.marks.size }
    val notes get() = books.sumOf { b -> b.marks.count { !it.note.isNullOrBlank() } }
    val bookmarks get() = books.sumOf { it.bookmarks.size }
    val days get() = books.flatMap { b -> b.days.map { it.day } }.toSet().size

    companion object {
        const val APP = "Booklark"
        const val VERSION = 1
        /** Backups made before the app was renamed say this instead, and are brought back the same way. */
        val APPS = setOf(APP, "Bookworm")
    }
}

/** What bringing back a backup did. */
data class RestoreResult(
    val added: Int = 0,
    val updated: Int = 0,
    /** Books whose files weren't in the backup nor in the library: their notes and places wait until they are imported. */
    val waiting: Int = 0,
    val marks: Int = 0,
    val bookmarks: Int = 0,
)

/** A backup or restore under way, or how the last one went, for the library's banner. */
data class BackupState(
    val running: Boolean = false,
    val restoring: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    /** How it went, once finished. */
    val result: String? = null,
    val failed: Boolean = false,
)

/**
 * Saves the whole library to one zip file and brings it back: folders, books (with their files if wanted), covers,
 * bookmarks, marks and notes, reading time and settings.
 *
 * Bringing a backup back merges it into the library, so it can be done on a phone that already has books, and done
 * twice without doubling anything. Books are recognised by their content, whatever they were called.
 */
class Backups(
    private val db: AppDatabase, private val storage: Storage, private val settings: SettingsStore, private val waitingFile: File,
    private val fonts: Fonts? = null,
) {
    private val _state = MutableStateFlow(BackupState())
    val state: StateFlow<BackupState> = _state
    private val lock = Mutex()

    fun clearFinished() = _state.update { if (it.running) it else BackupState() }

    internal fun started(restoring: Boolean) = _state.update { BackupState(running = true, restoring = restoring) }
    internal fun finished(result: String, failed: Boolean = false) = _state.update { BackupState(result = result, failed = failed) }
    private fun progress(done: Int, total: Int) = _state.update { it.copy(done = done, total = total) }

    /** The total size of the library's book files, to say how big a backup with them would be. */
    suspend fun filesSize(): Long = withContext(Dispatchers.IO) {
        db.books().allNow().flatMap { listOf(it.fileName, it.openName) }.toSet().sumOf { storage.book(it).length() }
    }

    /** Writes a backup to [out] (which is closed). Returns how many books are in it. */
    suspend fun write(out: OutputStream, withFiles: Boolean): Int = withContext(Dispatchers.IO) {
        lock.withLock {
            val books = db.books().allNow()
            val marks = db.annotations().allNow().groupBy { it.bookId }
            val bookmarks = db.bookmarks().allNow().groupBy { it.bookId }
            val days = db.reading().allNow().groupBy { it.bookId }
            val have = books.map { it.contentHash }.toSet()
            val fontFiles = if (withFiles) fonts?.files().orEmpty() else emptyList()
            val manifest = BackupManifest(
                made = System.currentTimeMillis(), withFiles = withFiles, folders = db.folders().allNow(),
                books = books.map { BookBackup(it, bookmarks[it.id].orEmpty(), marks[it.id].orEmpty(), days[it.id].orEmpty()) } +
                    // notes still waiting for their book go along, so they are not lost
                    readWaiting().filter { it.book.contentHash !in have },
                settings = settings.snapshot(),
                fonts = fontFiles.map { it.name },
            )
            val files = if (!withFiles) emptyList() else books.flatMap { b ->
                setOf(b.fileName, b.openName).map { "books/$it" to storage.book(it) } +
                    listOfNotNull(b.coverFile, b.pageCoverFile).map { "covers/$it" to storage.cover(it) }
            }.plus(fontFiles.map { "fonts/${it.name}" to it }).distinctBy { it.first }.filter { it.second.isFile }
            ZipOutputStream(out.buffered(1 shl 16)).use { zip ->
                zip.putNextEntry(ZipEntry(MANIFEST))
                zip.write(json.encodeToString(BackupManifest.serializer(), manifest).encodeToByteArray())
                zip.closeEntry()
                // books are mostly compressed already: squeezing them harder costs time and saves little
                zip.setLevel(Deflater.BEST_SPEED)
                files.forEachIndexed { i, (name, file) ->
                    progress(i, files.size)
                    zip.putNextEntry(ZipEntry(name).apply { time = file.lastModified() })
                    file.inputStream().use { it.copyTo(zip, 1 shl 16) }
                    zip.closeEntry()
                }
            }
            books.size
        }
    }

    /** Reads what a backup holds without bringing anything back, or null when [input] isn't a Booklark (or Bookworm) backup. */
    suspend fun peek(input: InputStream): BackupManifest? = withContext(Dispatchers.IO) {
        runCatching {
            ZipInputStream(input.buffered()).use { zip ->
                val e = zip.nextEntry ?: return@use null
                if (e.name !in MANIFESTS) null else decode(zip)
            }
        }.getOrNull()
    }

    /**
     * Brings back the backup in [input] (which is closed), merged into the library; with [withSettings] its settings
     * replace the phone's.
     */
    suspend fun restore(input: InputStream, withSettings: Boolean): RestoreResult = withContext(Dispatchers.IO) {
        lock.withLock {
            var manifest: BackupManifest? = null
            val copied = ArrayList<File>()
            try {
                ZipInputStream(input.buffered(1 shl 16)).use { zip ->
                    var done = 0
                    var total = 0
                    while (true) {
                        val e = zip.nextEntry ?: break
                        val name = e.name
                        when {
                            name in MANIFESTS -> manifest = decode(zip).also { m ->
                                total = m.fonts.size + m.books.sumOf { b -> setOf(b.book.fileName, b.book.openName).size + listOfNotNull(b.book.coverFile, b.book.pageCoverFile).size }
                                check(m.app in BackupManifest.APPS) { "This file isn't a Booklark backup" }
                                check(m.version <= BackupManifest.VERSION) { "This backup was made by a newer Booklark" }
                            }
                            e.isDirectory -> {}
                            name.startsWith("books/") -> safeName(name.removePrefix("books/"))?.let { take(zip, storage.book(it))?.let(copied::add) }
                            name.startsWith("covers/") -> safeName(name.removePrefix("covers/"))?.let { take(zip, storage.cover(it))?.let(copied::add) }
                            name.startsWith("fonts/") -> safeName(name.removePrefix("fonts/"))
                                ?.takeIf { it.substringAfterLast('.').lowercase() in Fonts.EXTENSIONS }?.let { take(zip, File(storage.fonts, it)) }
                        }
                        if (!e.isDirectory && name !in MANIFESTS) progress(++done, total.coerceAtLeast(done))
                    }
                }
                val m = manifest ?: error("This file isn't a Booklark backup")
                val result = merge(m)
                if (m.fonts.isNotEmpty()) fonts?.refresh()
                if (withSettings) settings.restore(m.settings)
                result
            } finally {
                // files that no book of the library ended up using (a broken backup, a book that failed) go again
                if (copied.isNotEmpty()) {
                    val used = db.books().allNow().flatMap { listOfNotNull(it.fileName, it.openName, it.coverFile, it.pageCoverFile) }.toSet()
                    copied.filter { it.name !in used }.forEach { it.delete() }
                }
            }
        }
    }

    /** Gives a book just imported the notes and places that were waiting for it from an earlier backup. */
    suspend fun claim(hash: String, id: Long) = withContext(Dispatchers.IO) {
        lock.withLock {
            val waiting = readWaiting()
            val mine = waiting.filter { it.book.contentHash == hash }
            if (mine.isEmpty()) return@withLock
            db.withTransaction {
                val book = db.books().get(id) ?: return@withTransaction
                for (b in mine) { mergeInto(book, b.book); addKept(id, b) }
            }
            writeWaiting(waiting - mine.toSet())
        }
    }

    /** How many books have notes waiting for them. */
    suspend fun waiting(): Int = withContext(Dispatchers.IO) { readWaiting().size }

    private suspend fun merge(m: BackupManifest): RestoreResult {
        var r = RestoreResult()
        val waiting = readWaiting().associateBy { it.book.contentHash }.toMutableMap()
        db.withTransaction {
            val folders = placeFolders(m.folders)
            for (b in m.books) {
                val existing = db.books().byHash(b.book.contentHash)
                val id = when {
                    existing != null -> { mergeInto(existing, b.book); r = r.copy(updated = r.updated + 1); existing.id }
                    storage.book(b.book.fileName).isFile && storage.book(b.book.openName).isFile -> {
                        r = r.copy(added = r.added + 1)
                        db.books().insert(b.book.copy(
                            id = 0, folderId = b.book.folderId?.let(folders::get),
                            coverFile = b.book.coverFile?.takeIf { storage.cover(it).isFile },
                            pageCoverFile = b.book.pageCoverFile?.takeIf { storage.cover(it).isFile },
                            coverMode = b.book.coverMode?.takeIf { it != CoverMode.CHOSEN_PAGE || storage.cover(b.book.pageCoverFile ?: "").isFile },
                        ))
                    }
                    else -> {
                        // keep the newest of what was waiting and what came now
                        val before = waiting[b.book.contentHash]
                        waiting[b.book.contentHash] = if (before == null) b else before.copy(
                            bookmarks = (before.bookmarks + b.bookmarks).distinctBy { it.position to it.name },
                            marks = (before.marks + b.marks).distinctBy { markKey(it) },
                            days = (before.days + b.days).groupBy { it.day }.map { (_, d) -> d.maxBy { it.millis } },
                            book = if ((b.book.lastOpened ?: 0) > (before.book.lastOpened ?: 0)) b.book else before.book,
                        )
                        continue
                    }
                }
                val (marks, bookmarks) = addKept(id, b)
                r = r.copy(marks = r.marks + marks, bookmarks = r.bookmarks + bookmarks)
                // notes an earlier backup left waiting for this very book
                waiting.remove(b.book.contentHash)?.let { addKept(id, it) }
            }
        }
        val claimed = db.books().allNow().map { it.contentHash }.toSet()
        val still = waiting.values.filter { it.book.contentHash !in claimed }
        writeWaiting(still)
        return r.copy(waiting = m.books.count { b -> still.any { it.book.contentHash == b.book.contentHash } })
    }

    /** Folders of the backup, made where missing; one with the same name in the same place is used as it is. */
    private suspend fun placeFolders(folders: List<FolderEntity>): Map<Long, Long> {
        val byId = folders.associateBy { it.id }
        val known = db.folders().allNow().toMutableList()
        val placed = HashMap<Long, Long>()
        suspend fun place(f: FolderEntity, depth: Int): Long {
            placed[f.id]?.let { return it }
            // a parent chain longer than the list of folders goes round in circles: start such a folder at the top
            val parent = f.parentId?.let { byId[it] }?.takeIf { depth < folders.size }?.let { place(it, depth + 1) }
            val name = f.name.trim().take(200).ifEmpty { "Folder" }
            val id = known.firstOrNull { it.parentId == parent && it.name.equals(name, ignoreCase = true) }?.id
                ?: db.folders().insert(FolderEntity(parentId = parent, name = name, created = f.created)).also {
                    known += FolderEntity(it, parent, name)
                }
            placed[f.id] = id
            return id
        }
        for (f in folders) place(f, 0)
        return placed
    }

    /** Brings what the backup knows about a book into the one in the library: where you are, if you read it later there. */
    private suspend fun mergeInto(have: BookEntity, from: BookEntity) {
        val newer = (from.lastOpened ?: 0) > (have.lastOpened ?: 0)
        var b = have.copy(favorite = have.favorite || from.favorite)
        if (newer) b = b.copy(
            lastOpened = from.lastOpened, position = from.position ?: b.position, progress = from.progress, status = from.status,
            ribbon = from.ribbon, ribbonFollows = from.ribbonFollows, rightToLeft = from.rightToLeft, reflow = from.reflow,
        )
        if (b.coverMode == null && from.coverMode != null) {
            if (from.coverMode != CoverMode.CHOSEN_PAGE) b = b.copy(coverMode = from.coverMode)
            else if (from.pageCoverFile != null && storage.cover(from.pageCoverFile).isFile)
                b = b.copy(coverMode = from.coverMode, coverPage = from.coverPage, pageCoverFile = from.pageCoverFile)
        }
        if (b != have) db.books().update(b)
    }

    /** Adds the marks, bookmarks and reading days of [b] that book [id] doesn't have yet. Returns marks and bookmarks added. */
    private suspend fun addKept(id: Long, b: BookBackup): Pair<Int, Int> {
        val marks = db.annotations().ofNow(id).associateBy(::markKey)
        var newMarks = 0
        for (a in b.marks) {
            val same = marks[markKey(a)]
            when {
                same == null -> { db.annotations().insert(a.copy(id = 0, bookId = id)); newMarks++ }
                same.note.isNullOrBlank() && !a.note.isNullOrBlank() -> db.annotations().update(same.copy(note = a.note))
            }
        }
        val bookmarks = db.bookmarks().ofNow(id).map { it.position to it.name }.toSet()
        val newBookmarks = b.bookmarks.filter { (it.position to it.name) !in bookmarks }.distinctBy { it.position to it.name }
        for (k in newBookmarks) db.bookmarks().insert(k.copy(id = 0, bookId = id))
        for (d in b.days) {
            db.reading().ensure(id, d.day)
            db.reading().atLeast(id, d.day, d.millis, d.pages)
        }
        return newMarks to newBookmarks.size
    }

    private fun markKey(a: AnnotationEntity) = listOf(a.exact, a.prefix, a.suffix, a.kind.toString())

    private fun readWaiting(): List<BookBackup> =
        if (!waitingFile.isFile) emptyList()
        else runCatching { json.decodeFromString(WAITING, waitingFile.readText()) }.getOrDefault(emptyList())

    private fun writeWaiting(list: List<BookBackup>) {
        if (list.isEmpty()) { waitingFile.delete(); return }
        val tmp = File(waitingFile.path + ".tmp")
        tmp.writeText(json.encodeToString(WAITING, list))
        tmp.renameTo(waitingFile)
    }

    /** Copies the zip's current entry to [to] unless that file is already there (names are made from the content). */
    private fun take(zip: ZipInputStream, to: File): File? {
        if (to.isFile && to.length() > 0) return null
        val part = File(to.path + ".part")
        try {
            part.outputStream().use { zip.copyTo(it, 1 shl 16) }
            if (!part.renameTo(to)) return null
            return to
        } finally {
            part.delete()
        }
    }

    private fun decode(zip: ZipInputStream): BackupManifest {
        val bytes = java.io.ByteArrayOutputStream()
        val buf = ByteArray(1 shl 16)
        while (true) {
            val n = zip.read(buf)
            if (n < 0) break
            bytes.write(buf, 0, n)
            check(bytes.size() <= MAX_MANIFEST) { "This backup's list is too big to read" }
        }
        return json.decodeFromString(BackupManifest.serializer(), bytes.toString(Charsets.UTF_8.name()))
    }

    companion object {
        const val MANIFEST = "booklark.json"
        /** The names the list has had: Bookworm's backups still come back. */
        val MANIFESTS = setOf(MANIFEST, "bookworm.json")
        private const val MAX_MANIFEST = 256 shl 20
        private val WAITING = kotlinx.serialization.builtins.ListSerializer(BookBackup.serializer())
        internal val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /** A file name from inside a backup, if it is a plain name that stays in its folder. */
        internal fun safeName(name: String): String? =
            name.takeIf { it.isNotEmpty() && it.length <= 200 && it != "." && it != ".." && it.all { c -> c.isLetterOrDigit() || c in "._-" } }
    }
}
