package com.brainiac.booklark.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.brainiac.booklark.core.library.FolderNode
import com.brainiac.booklark.core.library.FolderTree
import com.brainiac.booklark.core.library.ShelfPaths
import com.brainiac.booklark.core.library.ShelvedBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext

/**
 * Keeps the library's book files where [LibraryPlace] says: inside Booklark, or in a folder of the phone that the Files
 * app and a computer see (Documents or Download, then Booklark), laid out as the library is ([ShelfPaths]). There,
 * books are put where they belong as the library changes: a book added (which comes in inside Booklark) is moved out,
 * a book moved to another folder or renamed follows, a folder renamed or moved takes its books along, and folders left
 * empty go. A converted copy a book is read from (a CBR made a CBZ, a Word file an EPUB) stays inside Booklark.
 */
class LibraryPlaces(private val context: Context, private val storage: Storage, private val folder: (LibraryPlace) -> File? = ::sharedFolder) {
    private val places get() = storage.places
    private val lock = Mutex()

    /** Books being moved to another place: where, and how many of how many are done. */
    data class Moving(val to: LibraryPlace, val done: Int, val total: Int)

    private val _moving = MutableStateFlow<Moving?>(null)
    val moving: StateFlow<Moving?> = _moving

    /** Where the books are kept. */
    val place: LibraryPlace get() = places.place

    /** The folder books are kept in, when it is one of the phone's. */
    fun folderOf(place: LibraryPlace): File? = folder(place)

    /**
     * Whether books can be put in the phone's folders only with the storage permission: on Android 10 and older (11 on
     * lets an app keep its own files in Documents and Download without it).
     */
    val needsLeave: Boolean
        get() = Build.VERSION.SDK_INT < 30 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED

    /** Starts moving the books to [to] in the background (with a notification); they are found wherever they are meanwhile. */
    fun move(to: LibraryPlace) {
        val request = OneTimeWorkRequestBuilder<PlaceWorker>().setInputData(workDataOf(PlaceWorker.TO to to.name)).build()
        WorkManager.getInstance(context).enqueueUniqueWork(PlaceWorker.WORK, ExistingWorkPolicy.REPLACE, request)
    }

    /** Puts each of [library]'s books where it belongs, when they are kept in a folder of the phone. */
    suspend fun arrange(library: Library) = lock.withLock {
        withContext(Dispatchers.IO) {
            val root = places.root
            if (places.place != LibraryPlace.INSIDE && root != null) arrangeIn(library, root, null)
        }
    }

    /** Moves every book of [library] to [to], telling [progress] how many are done; the books that couldn't be moved. */
    suspend fun moveAll(library: Library, to: LibraryPlace, progress: suspend (done: Int, total: Int) -> Unit = { _, _ -> }): Int = lock.withLock {
        withContext(Dispatchers.IO) {
            val total = library.books.size
            _moving.value = Moving(to, 0, total)
            try {
                val root = folder(to)
                val oldRoot = places.root
                places.setPlace(to, root)
                val failed = if (root == null) {
                    var done = 0
                    var missed = 0
                    for (b in library.books) {
                        coroutineContext.ensureActive()
                        if (places.file(b.fileName) != null && !put(b.fileName, File(storage.books, b.fileName), inside = true)) missed++
                        done++
                        _moving.value = Moving(to, done, total)
                        progress(done, total)
                    }
                    // names no longer in the library are forgotten
                    for (n in places.names()) if (places.file(n)?.isFile != true) places.set(n, null)
                    missed
                } else {
                    arrangeIn(library, root) { done -> _moving.value = Moving(to, done, total); progress(done, total) }
                }
                // the folder the books were in goes, when nothing is left in it
                if (oldRoot != null && oldRoot.path != root?.path) prune(oldRoot, oldRoot.parentFile)
                failed
            } finally {
                _moving.value = null
            }
        }
    }

    /** Puts [library]'s books under [root] where [ShelfPaths] says; the number that couldn't be. */
    private suspend fun arrangeIn(library: Library, root: File, progress: (suspend (Int) -> Unit)?): Int {
        val books = library.books
        val tree = FolderTree(library.folders.map { FolderNode(it.id, it.parentId, it.name) })
        val want = ShelfPaths.of(books.map { ShelvedBook(it.id, it.folderId, it.title, it.author, extension(it)) }, tree)
        // names no longer in the library are forgotten (their files went with their books)
        val known = books.mapTo(HashSet()) { it.fileName }
        for (n in places.names() - known) places.set(n, null)
        var failed = 0
        var done = 0
        // books whose place another is leaving wait for it to go; books going round in a ring (two swapping names)
        // are broken by one stepping aside first; a place taken by a file that isn't a book's gets another name
        var waiting: List<BookEntity> = books.filter { b -> want[b.id]?.let { storage.book(b.fileName).path != File(root, it).path } == true }
        done = books.size - waiting.size
        progress?.invoke(done)
        val aside = HashSet<Long>()
        while (waiting.isNotEmpty()) {
            coroutineContext.ensureActive()
            val later = ArrayList<BookEntity>()
            var moved = false
            for (b in waiting) {
                val target = File(root, want.getValue(b.id))
                if (target.exists()) { later += b; continue }
                if (!put(b.fileName, target, inside = false)) failed++
                moved = true
                done++
                progress?.invoke(done)
            }
            if (!moved && later.isNotEmpty()) {
                val b = later.removeAt(0)
                val target = File(root, want.getValue(b.id))
                val ours = b.id !in aside && books.any { o -> o.id != b.id && storage.book(o.fileName).path == target.path }
                if (ours) {
                    aside += b.id
                    // aside for a moment, then where it belongs once the other has gone
                    if (put(b.fileName, File(target.parentFile, ".${b.fileName}.moving"), inside = false)) later += b else { failed++; done++ }
                } else {
                    if (!put(b.fileName, File(target.parentFile, "${target.nameWithoutExtension} (${b.id}).${target.extension}"), inside = false)) failed++
                    done++
                    progress?.invoke(done)
                }
            }
            waiting = later
        }
        prune(root)
        return failed
    }

    /** Moves the book stored as [name] to [to] (inside Booklark when [inside]); whether it is there. */
    private fun put(name: String, to: File, inside: Boolean): Boolean {
        val from = storage.book(name)
        if (from.path == to.path) return true
        if (!from.isFile) {
            // already there (a move stopped before it was noted), or not on this phone at all
            if (to.isFile) places.set(name, if (inside) null else to)
            return to.isFile
        }
        return try {
            to.parentFile?.mkdirs()
            if (!from.renameTo(to)) {
                // another disk (inside Booklark and the phone's folders are): copied, then the old one let go
                val part = File(to.parentFile, ".${to.name}.part")
                from.copyTo(part, overwrite = true)
                if (part.length() != from.length() || !part.renameTo(to)) {
                    part.delete()
                    throw IOException("couldn't be written")
                }
                places.set(name, if (inside) null else to)
                from.delete()
            } else {
                places.set(name, if (inside) null else to)
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Folders under [dir] with nothing left in them go, and [dir] itself when it is under [stopAt]. */
    private fun prune(dir: File, stopAt: File? = null) {
        if (dir == storage.books) return
        dir.listFiles()?.filter { it.isDirectory }?.forEach { prune(it, dir) }
        if (stopAt != null && dir.path.startsWith(stopAt.path + File.separator) && dir.list()?.isEmpty() == true) dir.delete()
    }

    private fun extension(b: BookEntity): String =
        b.originalName.substringAfterLast('.', "").takeIf { it.isNotEmpty() && it.length <= 8 } ?: b.fileName.substringAfterLast('.', "")

    companion object {
        /** Booklark's folder in the phone's [place] folder (Documents or Download). */
        fun sharedFolder(place: LibraryPlace): File? =
            place.shared?.let { File(Environment.getExternalStoragePublicDirectory(it), "Booklark") }
    }
}
