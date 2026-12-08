package com.brainiac.booklark.enhance

import android.content.Context
import android.util.Log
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

/**
 * Making the pictures in books larger and sharper on the phone (Real-ESRGAN's models on ncnn, see :vision's Upscaler):
 * the model is loaded when first wanted, on a thread of its own, and let go a while after the last picture. What is
 * made is kept under [Storage.enhanced], a folder a book, out of backups.
 */
class Enhancement(private val context: Context, private val storage: Storage) {
    private val thread = Executors.newSingleThreadExecutor { r ->
        Thread(r, "booklark-enhance").apply { priority = Thread.NORM_PRIORITY - 1 }
    }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + thread)
    private var open: Upscaler? = null
    private var idle: Job? = null
    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    /** Which model [book]'s pictures are enhanced with as it is read, or null: they aren't. */
    fun choice(book: Long): Upscaler.Kind? =
        prefs.getString(CHOICE + book, null)?.let { v -> Upscaler.Kind.entries.firstOrNull { it.name == v } }

    fun choose(book: Long, kind: Upscaler.Kind?) {
        prefs.edit().apply { if (kind == null) remove(CHOICE + book) else putString(CHOICE + book, kind.name) }.apply()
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
            Upscaler.open(param, weights, kind).also { open = it }
        }
        try {
            upscaler.upscale(picture, factor, cancelled, progress)
        } finally {
            idle = scope.launch {
                delay(IDLE_MS)
                open?.close()
                open = null
            }
        }
    }

    /** Enhances [book]'s pictures with [kind]'s model as [mu]'s pages are read. */
    fun open(book: BookEntity, mu: MuBook, kind: Upscaler.Kind): BookPictures =
        BookPictures(this, mu, kind, EnhancedPages(File(folder(storage, book), kind.file)))

    /** The room [book]'s enhanced pictures take, with every model. */
    suspend fun size(book: BookEntity): Long = withContext(Dispatchers.IO) {
        folder(storage, book).walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    /** Forgets [book]'s enhanced pictures (the reader makes them again as it goes on). */
    suspend fun forget(book: BookEntity) = withContext(Dispatchers.IO) { forget(storage, book) }

    /** Keeps the pictures made within [LIMIT], [keep] (the pages being read) aside. */
    internal suspend fun trim(keep: (File, Int) -> Boolean) = withContext(Dispatchers.IO) {
        runCatching { EnhancedPages.trim(storage.enhanced, LIMIT, keep) }.onFailure { Log.w(TAG, "couldn't make room", it) }
    }

    companion object {
        const val TAG = "enhance"
        private const val PREFS = "enhance"
        private const val CHOICE = "choice."
        private const val IDLE_MS = 90_000L

        /** The most room enhanced pictures take, all books together. */
        const val LIMIT = 600L * 1024 * 1024

        /** Where [book]'s enhanced pictures are kept. */
        fun folder(storage: Storage, book: BookEntity) = File(storage.enhanced, book.contentHash.take(24))

        /** Forgets [book]'s enhanced pictures, as when it leaves the library or its file is replaced. */
        fun forget(storage: Storage, book: BookEntity) {
            folder(storage, book).deleteRecursively()
        }
    }
}
