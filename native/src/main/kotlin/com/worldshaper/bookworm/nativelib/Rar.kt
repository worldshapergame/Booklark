package com.worldshaper.bookworm.nativelib

import java.io.File
import java.io.IOException

/** RAR archives (RAR 1.5 to 4, and RAR 5), read with libarchive (BSD). Encrypted archives are not supported. */
object Rar {
    init {
        System.loadLibrary("bookworm_native")
    }

    /** Room left free on the disk when unpacking. */
    private const val RESERVE = 64L shl 20

    /**
     * Unpacks every file in [archive] into [dir] as files named 0, 1, 2... in the archive's order, and returns their
     * names in the archive ("pages/001.jpg"). Directories and links are skipped. Throws an [IOException] when the
     * archive is damaged or encrypted, or doesn't fit on the disk.
     */
    @Throws(IOException::class)
    fun extract(archive: File, dir: File): List<String> {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("can't create $dir")
        val raw = extractInto(archive.path, dir.path, (dir.usableSpace - RESERVE).coerceAtLeast(0))
        return String(raw, Charsets.UTF_8).split('\u0000').dropLast(1)
    }

    @JvmStatic
    private external fun extractInto(src: String, dest: String, limit: Long): ByteArray
}
