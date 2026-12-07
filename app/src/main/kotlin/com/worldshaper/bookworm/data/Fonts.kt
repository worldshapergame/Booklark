package com.worldshaper.bookworm.data

import com.worldshaper.bookworm.core.reading.CustomFont
import com.worldshaper.bookworm.core.reading.FontFace
import com.worldshaper.bookworm.core.reading.FontFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * Fonts the reader brought in (TrueType and OpenType files), kept under files/fonts and grouped into families by the
 * names inside them. A family has up to four faces: regular, bold, italic and bold italic.
 */
class Fonts(private val dir: File) {
    private val _families = MutableStateFlow<List<CustomFont>>(emptyList())
    val families: StateFlow<List<CustomFont>> = _families
    private val lock = Mutex()

    /** Reads the folder again (after a restore brought fonts back, say). */
    suspend fun refresh() = withContext(Dispatchers.IO) { lock.withLock { _families.value = scan() } }

    /**
     * Brings in the font [open] gives, called [name]. A face the family already had is replaced. Returns its family,
     * or throws with a message for the reader when the file isn't a font this app can use.
     */
    suspend fun add(name: String, open: () -> InputStream?): CustomFont = withContext(Dispatchers.IO) {
        lock.withLock {
            dir.mkdirs()
            val part = File(dir, "adding.part")
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                (open() ?: error("Couldn't read $name")).use { inp ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(1 shl 16)
                        var total = 0L
                        while (true) {
                            val n = inp.read(buf); if (n < 0) break
                            total += n
                            check(total <= MAX_SIZE) { "$name is too big to be a font" }
                            digest.update(buf, 0, n); out.write(buf, 0, n)
                        }
                    }
                }
                val bytes = part.readBytes()
                val face = FontFile.read(bytes) ?: error("$name isn't a TrueType or OpenType font")
                val ext = when (String(bytes, 0, 4, Charsets.ISO_8859_1)) { "OTTO" -> "otf"; "ttcf" -> "ttc"; else -> "ttf" }
                val file = File(dir, digest.digest().take(10).joinToString("") { "%02x".format(it) } + ".$ext")
                // the face this one replaces goes
                faces().filter { (f, other) -> other != file && f.family.equals(face.family, true) && f.slot == face.slot }.forEach { it.second.delete() }
                if (!file.exists()) part.renameTo(file) else part.delete()
                _families.value = scan()
                _families.value.first { it.id == CustomFont.idOf(face.family) }
            } finally {
                part.delete()
            }
        }
    }

    /** Removes a family and its files. */
    suspend fun remove(id: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            faces().filter { (f, _) -> CustomFont.idOf(f.family) == id }.forEach { it.second.delete() }
            _families.value = scan()
        }
    }

    /** The font files, for a backup. */
    fun files(): List<File> = dir.listFiles { f -> f.isFile && f.extension in EXTENSIONS }?.sortedBy { it.name }.orEmpty()

    private fun faces(): List<Pair<FontFace, File>> = files().mapNotNull { f ->
        if (f.length() > MAX_SIZE) null else FontFile.read(f.readBytes())?.let { it to f }
    }

    private fun scan(): List<CustomFont> = faces()
        .groupBy { it.first.family.lowercase() }
        .map { (_, faces) ->
            // two files for the same face: the newer one counts
            val kept = faces.groupBy { it.first.slot }.map { (_, same) -> same.maxBy { it.second.lastModified() } }.sortedBy { it.first.slot }
            val family = kept.first().first.family
            CustomFont(CustomFont.idOf(family), family, kept.map { (f, file) -> CustomFont.Face(file.absolutePath, f.bold, f.italic) })
        }
        .sortedBy { it.name.lowercase() }

    companion object {
        private const val MAX_SIZE = 64L shl 20
        val EXTENSIONS = setOf("ttf", "otf", "ttc")
    }
}
