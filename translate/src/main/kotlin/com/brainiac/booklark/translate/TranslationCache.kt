package com.brainiac.booklark.translate

import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * Translations already made, so nothing is translated twice: one file per book and language, added to and never
 * rewritten. Each is kept under a [key] made of the text and the models that translated it, so new models translate
 * afresh. A record cut short (the app was stopped while it was written) is dropped when the file is next opened.
 */
class TranslationCache(private val file: File) : Closeable {
    private val entries = HashMap<Key, String>()
    private var out: RandomAccessFile? = null

    init {
        load()
    }

    @Synchronized
    operator fun get(key: Key): String? = entries[key]

    /** Keeps [translation] under [key], on disk too (a failure to write only means it isn't kept for next time). */
    @Synchronized
    fun put(key: Key, translation: String) {
        if (entries.put(key, translation) == translation) return
        try {
            val raf = out ?: RandomAccessFile(file.apply { parentFile?.mkdirs() }, "rw").also {
                if (it.length() == 0L) it.write(MAGIC)
                it.seek(it.length())
                out = it
            }
            val bytes = translation.toByteArray(Charsets.UTF_8)
            val record = java.nio.ByteBuffer.allocate(Key.SIZE + 4 + bytes.size)
            record.put(key.bytes).putInt(bytes.size).put(bytes)
            raf.write(record.array())
        } catch (_: IOException) {
        }
    }

    @get:Synchronized
    val size: Int get() = entries.size

    @Synchronized
    override fun close() {
        runCatching { out?.close() }
        out = null
    }

    private fun load() {
        if (!file.isFile) return
        var good = 0L
        try {
            DataInputStream(file.inputStream().buffered(1 shl 16)).use { input ->
                val magic = ByteArray(MAGIC.size)
                input.readFully(magic)
                if (!magic.contentEquals(MAGIC)) { file.delete(); return }
                good = MAGIC.size.toLong()
                while (true) {
                    val key = ByteArray(Key.SIZE)
                    if (input.read(key, 0, 1) < 1) break
                    input.readFully(key, 1, Key.SIZE - 1)
                    val n = input.readInt()
                    if (n < 0 || n > MAX) throw IOException("A record says it is $n bytes")
                    val bytes = ByteArray(n)
                    input.readFully(bytes)
                    entries[Key(key)] = String(bytes, Charsets.UTF_8)
                    good += Key.SIZE + 4 + n
                }
            }
        } catch (_: EOFException) {
        } catch (_: IOException) {
        }
        // anything after the last whole record is cut away, so what is added next starts cleanly
        if (good < file.length()) runCatching { RandomAccessFile(file, "rw").use { it.setLength(good) } }
    }

    /** 16 bytes of SHA-256 of what a translation was made from. */
    class Key internal constructor(internal val bytes: ByteArray) {
        override fun equals(other: Any?) = other is Key && other.bytes.contentEquals(bytes)
        override fun hashCode() = bytes.contentHashCode()

        companion object {
            const val SIZE = 16

            /** The key of [text] translated along [route], as HTML or not. */
            fun of(route: Route, html: Boolean, text: String): Key = of(route.key, html, text)

            /** The key of [text] translated by what [by] names (a route's models, or a translator off the phone). */
            fun of(by: String, html: Boolean, text: String): Key {
                val md = MessageDigest.getInstance("SHA-256")
                md.update(by.toByteArray(Charsets.UTF_8))
                md.update(if (html) 1 else 0)
                md.update(text.toByteArray(Charsets.UTF_8))
                return Key(md.digest().copyOf(SIZE))
            }
        }
    }

    companion object {
        private val MAGIC = "BLTC1\n".toByteArray(Charsets.US_ASCII)
        private const val MAX = 16 shl 20
    }
}
