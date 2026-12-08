package com.brainiac.booklark.translate

import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Bergamot, the translator Firefox runs (Marian, from mozilla/translations), in the app's native library
 * `booklark_translate`. Texts cross as UTF-8, several at a time separated by NUL.
 */
object Bergamot {
    private var loaded = false

    /** Loads the native library: [file] when given (a build for this machine, in tests), else the app's own. */
    @Synchronized
    fun load(file: File? = null) {
        if (loaded) return
        try {
            if (file != null) System.load(file.absolutePath) else System.loadLibrary("booklark_translate")
        } catch (e: UnsatisfiedLinkError) {
            throw IOException("The translator couldn't be loaded", e)
        }
        loaded = true
    }

    /** Loads a model from [config] (Marian's YAML), starting [workers] threads the first time. Its handle. */
    @JvmStatic external fun open(config: ByteArray, workers: Int): Long

    /** Translates the NUL-separated [texts] with [handle], then with [then] unless it is 0. */
    @JvmStatic external fun translate(handle: Long, then: Long, texts: ByteArray, html: Boolean): ByteArray

    @JvmStatic external fun close(handle: Long)
}

/**
 * Translates with [Bergamot], loading each model from the folder [folder] gives (its files as [TranslationFile.name]
 * names them) the first time it is needed and keeping the [keep] last used. [workers] threads translate, shared by
 * every model, for the whole process (the first engine made decides how many).
 */
class BergamotEngine(
    private val folder: (TranslationModel) -> File,
    private val workers: Int = defaultWorkers(),
    private val keep: Int = 3,
    library: File? = null,
) : Engine {
    init {
        Bergamot.load(library)
    }

    // translations run side by side under the read lock; a model is loaded or closed only under the write lock, so
    // never while a translation is using it
    private val lock = ReentrantReadWriteLock()
    private val loaded = HashMap<String, Long>()
    private val used = ConcurrentHashMap<String, Long>()

    override fun translate(route: Route, texts: List<String>, html: Boolean): List<String> {
        if (texts.isEmpty()) return emptyList()
        require(route.models.size in 1..2) { "A route has one model or two" }
        val joined = texts.joinToString("\u0000") { it.replace('\u0000', ' ') }.toByteArray(Charsets.UTF_8)
        // (another translation may close a model between its loading and its use: then it is loaded again)
        repeat(3) {
            ensureLoaded(route.models)
            val out = lock.read {
                val handles = route.models.map { loaded[it.key] ?: return@read null }
                Bergamot.translate(handles[0], handles.getOrElse(1) { 0L }, joined, html)
            } ?: return@repeat
            val answers = String(out, Charsets.UTF_8).split('\u0000')
            if (answers.size != texts.size) throw IOException("The translator answered ${answers.size} texts for ${texts.size}")
            return answers
        }
        throw IOException("The translation models were closed while they were wanted")
    }

    private fun ensureLoaded(models: List<TranslationModel>) {
        val now = System.nanoTime()
        models.forEach { used[it.key] = now }
        if (lock.read { models.all { loaded.containsKey(it.key) } }) return
        lock.write {
            for (m in models) {
                if (loaded.containsKey(m.key)) continue
                loaded[m.key] = try {
                    Bergamot.open(config(folder(m), m).toByteArray(Charsets.UTF_8), workers)
                } catch (e: IOException) {
                    throw ModelUnusableException(m, e)
                }
            }
            // the least recently used go, but never one wanted now
            val wanted = models.map { it.key }.toSet()
            val spare = loaded.keys.filter { it !in wanted }.sortedBy { used[it] ?: 0L }
            for (key in spare.take((loaded.size - maxOf(keep, wanted.size)).coerceAtLeast(0))) {
                loaded.remove(key)?.let(Bergamot::close)
            }
        }
    }

    override fun close() = lock.write {
        loaded.values.forEach(Bergamot::close)
        loaded.clear()
    }

    companion object {
        /** Up to four threads, leaving phones with fewer cores one for the screen. */
        fun defaultWorkers(): Int = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 4)

        /**
         * Marian's options for [model] in [dir], as Firefox translates: one beam, alignments for putting HTML's tags
         * back, 8-bit matrix products, and long sentences cut at 128 words.
         */
        fun config(dir: File, model: TranslationModel): String = buildString {
            fun path(kind: String): String {
                val f = model.file(kind) ?: throw IOException("${model.pair} has no $kind")
                return "'" + File(dir, f.name).absolutePath.replace("'", "''") + "'"
            }
            append("models:\n  - ").append(path(TranslationFile.MODEL)).append('\n')
            append("vocabs:\n")
            if (model.file(TranslationFile.VOCAB) != null) {
                repeat(2) { append("  - ").append(path(TranslationFile.VOCAB)).append('\n') }
            } else {
                append("  - ").append(path(TranslationFile.SOURCE_VOCAB)).append('\n')
                append("  - ").append(path(TranslationFile.TARGET_VOCAB)).append('\n')
            }
            if (model.file(TranslationFile.SHORTLIST) != null) {
                append("shortlist:\n  - ").append(path(TranslationFile.SHORTLIST)).append("\n  - false\n")
            }
            append(
                """
                beam-size: 1
                normalize: 1.0
                word-penalty: 0
                max-length-break: 128
                mini-batch-words: 1024
                workspace: 128
                max-length-factor: 2.0
                skip-cost: true
                cpu-threads: 0
                quiet: true
                quiet-translation: true
                gemm-precision: int8shiftAlphaAll
                alignment: soft
                """.trimIndent(),
            )
            append('\n')
        }
    }
}
