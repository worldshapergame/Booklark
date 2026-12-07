package com.worldshaper.bookworm.mods

import java.io.File

/** What a mod keeps between runs (`storage.get`/`set`): a file for each key, in the mod's own folder, 10 MB at most. */
internal class ModStorage(private val dir: File) {
    private fun file(key: ByteArray): File {
        if (key.isEmpty() || key.size > MAX_KEY) throw ModException("storage keys are 1 to $MAX_KEY bytes")
        return File(dir, ModApi.hex(key))
    }

    fun get(key: ByteArray): ByteArray? = file(key).takeIf { it.isFile }?.readBytes()

    fun set(key: ByteArray, value: ByteArray?) {
        val f = file(key)
        if (value == null) { f.delete(); return }
        val others = dir.listFiles()?.filter { it != f }?.sumOf { it.length() } ?: 0L
        if (others + value.size > MAX_BYTES) throw ModException("storage is full (${MAX_BYTES / 1024 / 1024} MB)")
        dir.mkdirs()
        val tmp = File(dir, f.name + ".new")
        tmp.writeBytes(value)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    companion object {
        const val MAX_KEY = 100
        const val MAX_BYTES = 10L * 1024 * 1024
    }
}

/** A mod's log: what it said with `log`, and what went wrong, newest last; kept short. */
class ModLog(private val file: File) {
    @Synchronized fun add(line: String) {
        file.parentFile?.mkdirs()
        val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date())
        file.appendText("$stamp  ${line.take(2000).replace("\n", "\n    ")}\n")
        if (file.length() > MAX) {
            val text = file.readText()
            file.writeText(text.substring(text.indexOf('\n', text.length - MAX / 2).coerceAtLeast(0) + 1))
        }
    }

    @Synchronized fun read(): String = if (file.isFile) file.readText() else ""

    @Synchronized fun clear() { file.delete() }

    companion object {
        const val MAX = 64 * 1024
    }
}
