package com.brainiac.booklark.enhance

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.brainiac.booklark.Trimmable
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.Storage
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.vision.Ncnn
import com.brainiac.booklark.vision.Raster
import com.brainiac.booklark.vision.Upscaler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

/**
 * Making the pictures in books larger and sharper on the phone (Real-ESRGAN's models on ncnn, see :vision's Upscaler):
 * the model is loaded when first wanted, on a thread of its own, and let go a while after the last picture. What is
 * made is kept under [Storage.enhanced], a folder a book, out of backups.
 */
class Enhancement(private val context: Context, private val storage: Storage) : Trimmable {
    private val thread = Executors.newSingleThreadExecutor { r ->
        Thread(r, "booklark-enhance").apply { priority = Thread.NORM_PRIORITY - 1 }
    }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + thread)
    private var open: Upscaler? = null
    private var idle: Job? = null
    private var used = 0L
    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    /** Which model [book]'s pictures are enhanced with as it is read, or null: they aren't. */
    fun choice(book: Long): Upscaler.Kind? =
        prefs.getString(CHOICE + book, null)?.let { v -> Upscaler.Kind.entries.firstOrNull { it.name == v } }

    fun choose(book: Long, kind: Upscaler.Kind?) {
        prefs.edit().apply { if (kind == null) remove(CHOICE + book) else putString(CHOICE + book, kind.name) }.apply()
    }

    /** Whether [book]'s pages are cleaned up as they are drawn (see [com.brainiac.booklark.core.reading.PageClean]). */
    fun cleans(book: Long): Boolean = prefs.getBoolean(CLEAN + book, false)

    fun setCleans(book: Long, on: Boolean) {
        prefs.edit().apply { if (on) putBoolean(CLEAN + book, true) else remove(CLEAN + book) }.apply()
    }

    private var where: String? = null

    /** What pictures are made larger on: the graphics chip's name, or "" for the processor (null: it can't be loaded). */
    suspend fun runsOn(): String? = withContext(thread) {
        where ?: runCatching { Ncnn.load(); Ncnn.gpu().orEmpty() }
            .onFailure { Log.w(TAG, "no upscaling library", it) }.getOrNull()?.also { where = it }
    }

    /** [picture] made [factor] times larger with [kind]'s model (2 or 4), on the enhancing thread. */
    suspend fun upscale(
        kind: Upscaler.Kind, picture: Raster, factor: Int, cancelled: () -> Boolean = { false }, progress: (Float) -> Unit = {},
    ): Raster = withContext(thread) {
        idle?.cancel()
        idle = null
        val upscaler = open?.takeIf { it.kind == kind } ?: run {
            open?.close()
            open = null
            Ncnn.load()
            val param = context.assets.open("upscale/${kind.file}.param").use { it.readBytes() }
            val weights = context.assets.open("upscale/${kind.file}.bin").use { it.readBytes() }
            // half the processor's cores at most, so the page being read keeps turning smoothly
            Upscaler.open(param, weights, kind, threads = THREADS).also { open = it }
        }
        try {
            upscaler.upscale(picture, factor, cancelled, progress)
        } finally {
            used = SystemClock.elapsedRealtime()
            idle = scope.launch {
                delay(IDLE_MS)
                open?.close()
                open = null
            }
        }
    }

    override fun trim() {
        scope.launch { if (open != null && Trimmable.rested(used)) { idle?.cancel(); open?.close(); open = null } }
    }

    /** The books open for enhancing: the pages they are on are kept when room is made. */
    private val live = CopyOnWriteArraySet<BookPictures>()

    /** Enhances [book]'s pictures with [kind]'s model as [mu]'s pages are read (until [BookPictures.close]). */
    fun open(book: BookEntity, mu: MuBook, kind: Upscaler.Kind): BookPictures =
        BookPictures(this, mu, kind, EnhancedPages(File(folder(storage, book), kind.file))).also { live += it }

    internal fun closed(pictures: BookPictures) { live -= pictures }

    /** A lock a page of pictures made with a model (the page's folder and number). */
    private val making = ConcurrentHashMap<String, Mutex>()

    /** Runs [block] with page [page] of the pictures in [dir] to itself. */
    internal suspend fun <T> alone(dir: File, page: Int, block: suspend () -> T): T =
        making.getOrPut("${dir.path}#$page") { Mutex() }.withLock { block() }

    /** The room [book]'s enhanced pictures take, with every model. */
    suspend fun size(book: BookEntity): Long = withContext(Dispatchers.IO) {
        folder(storage, book).walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    /** Forgets [book]'s enhanced pictures (the reader makes them again as it goes on). */
    suspend fun forget(book: BookEntity) = withContext(Dispatchers.IO) { forget(storage, book) }

    /** Keeps the pictures made within [LIMIT], the pages of the books open (being read, or copied) aside. */
    internal suspend fun makeRoom() = withContext(Dispatchers.IO) {
        runCatching { EnhancedPages.trim(storage.enhanced, LIMIT) { dir, page -> live.any { it.keeps(dir, page) } } }
            .onFailure { Log.w(TAG, "couldn't make room", it) }
    }

    // ---- enhanced copies ----

    enum class Phase { WAITING, ENHANCING, SAVING, DONE, FAILED }

    /**
     * A copy of a book with its pictures enhanced being made ([EnhanceCopyWorker]) with [kind]'s model, as a
     * [CopyPlan.Kind]: what is being done, the [share] done, and once it is, its file's [name], the [place] it was saved
     * in (null: only in the library) and the book it [made] in the library.
     */
    data class Copy(
        val book: Long, val kind: Upscaler.Kind, val format: CopyPlan.Kind, val phase: Phase, val share: Float = 0f,
        val problem: String? = null, val name: String? = null, val place: String? = null, val made: Long? = null,
    ) {
        val running get() = phase != Phase.DONE && phase != Phase.FAILED
    }

    private val _copies = MutableStateFlow<Map<Long, Copy>>(emptyMap())
    val copies: StateFlow<Map<Long, Copy>> = _copies.asStateFlow()

    internal fun report(c: Copy) = _copies.update { it + (c.book to c) }

    /** What a copy of [book], open as [mu], is made as; null: none can be (a book of flowing text, say). */
    suspend fun copyKind(book: BookEntity, mu: MuBook): CopyPlan.Kind? =
        if (mu.reflowable) null else CopyPlan.kindOf(book.format, book.openName, runCatching { mu.pageCount() }.getOrDefault(2))

    /**
     * How large a copy of [book] (open as [mu]) with its pictures enhanced with [kind]'s model comes to at most, from a
     * few of its pages: the pictures made already as they are, the others as large as they would be.
     */
    suspend fun estimate(book: BookEntity, mu: MuBook, kind: Upscaler.Kind): Long {
        val pages = EnhancedPages(File(folder(storage, book), kind.file))
        val count = mu.pageCount()
        val sampled = CopyPlan.samples(count).map { i ->
            val done = withContext(Dispatchers.IO) { pages.page(i) }
            done?.pictures?.sumOf { File(pages.dir, it.file).length() }
                ?: BookPictures.wanted(mu.pictures(i)).sumOf { (p, f) -> CopyPlan.bytesFor(p.width, p.height, f) }
        }
        return CopyPlan.estimate(withContext(Dispatchers.IO) { storage.book(book.openName).length() }, count, sampled)
    }

    /**
     * Makes a copy of [book] with all its pictures enhanced with [kind]'s model, as [format], in the background. It is
     * saved where audiobooks go and added to the library beside the book.
     */
    fun saveCopy(book: BookEntity, kind: Upscaler.Kind, format: CopyPlan.Kind) {
        if (_copies.value[book.id]?.running == true) return
        report(Copy(book.id, kind, format, Phase.WAITING))
        val request = OneTimeWorkRequestBuilder<EnhanceCopyWorker>()
            .setInputData(workDataOf(EnhanceCopyWorker.BOOK to book.id, EnhanceCopyWorker.KIND to kind.name))
            .addTag(TAG)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(copyName(book.id), ExistingWorkPolicy.KEEP, request)
    }

    fun stopCopy(book: Long) {
        WorkManager.getInstance(context).cancelUniqueWork(copyName(book))
        _copies.update { it - book }
    }

    /** Forgets how the last copy of [book] went (once it is said). */
    fun forgetCopy(book: Long) = _copies.update { m -> if (m[book]?.running == false) m - book else m }

    companion object {
        const val TAG = "enhance"
        private const val PREFS = "enhance"
        private const val CHOICE = "choice."
        private const val CLEAN = "clean."
        private val THREADS = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)
        private const val IDLE_MS = 90_000L

        /** The most room enhanced pictures take, all books together. */
        const val LIMIT = 600L * 1024 * 1024

        /** Where [book]'s enhanced pictures are kept. */
        fun folder(storage: Storage, book: BookEntity) = File(storage.enhanced, book.contentHash.take(24))

        fun copyName(book: Long) = "enhanced-copy:$book"

        /** Forgets [book]'s enhanced pictures, as when it leaves the library or its file is replaced. */
        fun forget(storage: Storage, book: BookEntity) {
            folder(storage, book).deleteRecursively()
        }
    }
}
