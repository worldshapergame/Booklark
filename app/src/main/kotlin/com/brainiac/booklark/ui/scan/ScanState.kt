package com.brainiac.booklark.ui.scan

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.brainiac.booklark.core.scan.ScanPhoto
import com.brainiac.booklark.core.scan.ScanSession
import com.brainiac.booklark.scan.ScanMaker
import com.brainiac.booklark.scan.ScanStore
import com.brainiac.booklark.scan.Scanner
import com.brainiac.booklark.scan.Scans
import com.brainiac.booklark.vision.Ocr
import com.brainiac.booklark.vision.OcrPacks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * A scan on screen, being made or added to: its session (kept on disk after every change, so nothing is lost if the
 * app is stopped), its photos made into pages one after another in the background, and what each change to a page
 * does. [book] is the book whose pages are being added to (null: a new book).
 */
class ScanState(
    private val scans: Scans,
    val dir: File,
    val book: Long?,
    private val scope: CoroutineScope,
    start: ScanSession,
    /** The book's scan as it was before any pages were added (null for a new book). */
    private val original: ScanSession? = null,
) {
    var session by mutableStateOf(start)
        private set

    /** The photo being made into its pages now. */
    var making by mutableStateOf<Int?>(null)
        private set

    /** Something that went wrong, to be said once. */
    var message by mutableStateOf<String?>(null)

    /** How many pages the book had before any were added (0 for a new book). */
    val before: Int = original?.pages?.size ?: 0

    private val saves = MutableStateFlow(start)
    private val saver: Job = scope.launch(Dispatchers.IO) { saves.collect { runCatching { scans.store.save(dir, it) } } }
    private var worker: Job? = null
    private val failed = HashSet<Pair<Int, Int>>()

    init {
        makeWaiting()
    }

    private fun set(s: ScanSession) {
        session = s
        saves.value = s
        makeWaiting()
    }

    /** Makes the photos without pages yet into theirs, one after another. */
    private fun makeWaiting() {
        if (worker?.isActive == true) return
        worker = scope.launch {
            while (true) {
                val p = session.photos.firstOrNull { it.pages == 0 && (it.id to it.rev) !in failed } ?: break
                making = p.id
                try {
                    val m = scans.scanner.make(dir, p)
                    session = session.made(p.id, p.rev, m.pages, m.quad, m.bent, m.flattened).also { saves.value = it }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed += p.id to p.rev
                    message = "A photo couldn't be made into a page: ${e.message ?: e.javaClass.simpleName}"
                }
            }
            making = null
        }
    }

    /** A photo taken, kept in [file] in the scan's folder. */
    fun took(file: File, focal: Float?) = set(session.added(file.name, focal))

    /** A name for the next photo's file. */
    fun photoFile(): File = File(dir, "photo-${System.currentTimeMillis()}-${session.photos.size}.jpg")

    /** Photos chosen from the phone's: copied into the scan, each to be made into its page. */
    suspend fun picked(context: Context, uris: List<Uri>) {
        var added = 0
        for (u in uris) {
            val f = withContext(Dispatchers.IO) {
                dir.mkdirs()
                val f = photoFile()
                runCatching {
                    context.contentResolver.openInputStream(u)?.use { i -> f.outputStream().use { o -> i.copyTo(o) } } ?: error("gone")
                    Scanner.size(f) ?: error("not a picture")
                    f
                }.getOrElse { f.delete(); null }
            }
            if (f != null) {
                set(session.added(f.name))
                added++
            }
        }
        if (added < uris.size) message = if (added == 0) "Those couldn't be read as pictures" else "${uris.size - added} of them couldn't be read as pictures"
    }

    fun turn(id: Int, by: Int) = set(session.changed(id) { it.copy(turn = ((it.turn + by) % 4 + 4) % 4) })

    fun clean(id: Int, on: Boolean) = set(session.changed(id) { it.copy(clean = on) })

    fun split(id: Int, split: ScanPhoto.Split) = set(session.changed(id) { it.copy(split = split) })

    /** The page's corners set by hand (x, y of each, in the photo's pixels), or found again (null). */
    fun corners(id: Int, quad: List<Float>?) = set(session.changed(id) { it.copy(quad = quad, found = false) })

    fun remove(id: Int) = set(session.removed(id))

    fun move(id: Int, to: Int) = set(session.moved(id, to))

    /** The curved pages, made again now that the flattener is here. */
    fun flattenCurved() {
        var s = session
        for (p in s.curved) s = s.again(p.id)
        if (s != session) set(s)
    }

    /** The title the first page suggests, read as [language] (null: none, or its text can't be read yet). */
    suspend fun suggestTitle(language: String): String? {
        val (photo, _, i) = session.pages.firstOrNull() ?: return null
        if (scans.missing(language).isNotEmpty()) return null
        return withContext(Dispatchers.Default) {
            var ocr: Ocr? = null
            try {
                ScanMaker.suggestTitle({
                    Ocr(scans.models.dir(OcrPacks.TEXT), OcrPacks.scriptFor(language)?.let(scans.models::dir), threads = 2).also { ocr = it }
                }, dir, photo, i, language)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } finally {
                ocr?.close()
            }
        }
    }

    /**
     * Makes the book: what is on screen is done with, and the job making the book takes the scan over. [title] blank:
     * the first page suggests one.
     */
    suspend fun make(title: String, folder: Long?, language: String, wifiOnly: Boolean) {
        worker?.cancelAndJoin()
        saver.cancelAndJoin()
        val s = session.copy(title = title.trim(), folder = folder, language = language)
        withContext(Dispatchers.IO) {
            scans.store.save(dir, s)
            val to = if (book == null) scans.store.setAside() else dir
            scans.make(to, title.trim(), wifiOnly)
        }
    }

    /**
     * Leaves the scan. A new one is kept as it is, to be gone on with next time, unless [throwAway]; pages added to a
     * book's scan are taken away again when [throwAway].
     */
    suspend fun leave(throwAway: Boolean) {
        worker?.cancelAndJoin()
        saver.cancelAndJoin()
        withContext(Dispatchers.IO) {
            if (!throwAway) {
                scans.store.save(dir, session)
            } else if (book == null) {
                dir.deleteRecursively()
            } else if (original != null) {
                scans.store.save(dir, original)
                File(dir, ScanStore.BEFORE).delete()
                scans.store.tidy(dir, original)
            }
        }
    }

    /** Whether leaving would lose anything: photos taken, or a book's pages changed. */
    val changed: Boolean get() = if (original == null) session.photos.isNotEmpty() else session != original

    companion object {
        /**
         * The scan to show: a new one in the draft folder (the one from before, unless [fresh]), or [book]'s, with
         * what it was kept aside so that the pages added can be taken away again.
         */
        suspend fun open(scans: Scans, book: Long?, fresh: Boolean, scope: CoroutineScope): ScanState = withContext(Dispatchers.IO) {
            val store = scans.store
            if (book == null) {
                val dir = store.draft
                if (fresh) dir.deleteRecursively()
                dir.mkdirs()
                val s = store.load(dir) ?: ScanSession().also { store.save(dir, it) }
                ScanState(scans, dir, null, scope, s)
            } else {
                val dir = store.ofBook(book)
                val s = store.load(dir) ?: ScanSession(book = book)
                // a book's pages are added to as they were: kept aside, to go back to (unless they were already)
                val before = File(dir, ScanStore.BEFORE)
                val original = before.takeIf { it.isFile }?.readText()?.let(ScanSession::fromJson) ?: s.also { before.writeText(it.toJson()) }
                ScanState(scans, dir, book, scope, s, original)
            }
        }

        /** How many photos the scan left from before has (0: none). */
        suspend fun leftFromBefore(scans: Scans): Int = withContext(Dispatchers.IO) { scans.store.load(scans.store.draft)?.photos?.size ?: 0 }
    }
}
