package com.brainiac.booklark.data

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import java.io.File

/** Where the app keeps book files, covers and scratch space (all private to the app). */
class Storage(context: Context) {
    val books = File(context.filesDir, "books").apply { mkdirs() }
    val covers = File(context.filesDir, "covers").apply { mkdirs() }
    /** Fonts the reader imported. */
    val fonts = File(context.filesDir, "fonts").apply { mkdirs() }
    val scratch = File(context.cacheDir, "import").apply { mkdirs() }
    /** PDFs reflowed into flowing text, one folder per book (made again when the system clears the cache). */
    val reflowed = File(context.cacheDir, "reflow")

    /** The text recognised on books' pages that are pictures, a folder a book: kept out of backups, as it can be read again. */
    val recognised = File(context.noBackupFilesDir, "recognised")

    /** Books being scanned, and the scans of books made so (photos, pages, what was read): kept out of backups too. */
    val scans = File(context.noBackupFilesDir, "scans")

    /** Books' translations: what was translated, and the translated books made from it. Out of backups: made again. */
    val translations = File(context.noBackupFilesDir, "translations")

    /** Books' pictures made larger and sharper as they are read: out of backups too, as they can be made again. */
    val enhanced = File(context.noBackupFilesDir, "enhanced")

    fun book(name: String) = File(books, name)
    fun cover(name: String) = File(covers, name)

    /**
     * Whether book [b]'s file is on this phone. Google's backup brings back the library without book files (they'd
     * pass its 25 MB), so after a restore a book can be listed whose file is still to be added again.
     */
    fun hasFile(b: BookEntity) = book(b.openName).isFile

    /** Stores [bitmap] as the cover image [name] (WebP) and returns the name. */
    fun saveCover(bitmap: Bitmap, name: String): String {
        val tmp = File(covers, "$name.tmp")
        tmp.outputStream().use { out ->
            @Suppress("DEPRECATION")
            bitmap.compress(if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP, 86, out)
        }
        tmp.renameTo(cover(name))
        return name
    }
}
