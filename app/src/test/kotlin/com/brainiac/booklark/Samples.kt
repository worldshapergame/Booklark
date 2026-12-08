package com.brainiac.booklark

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import com.brainiac.booklark.data.AppDatabase
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.BookStatus
import com.brainiac.booklark.data.CoverMode
import com.brainiac.booklark.data.FolderEntity
import com.brainiac.booklark.data.Storage

/** A made-up library for screenshots: folders, subfolders, and books with and without cover images. */
object Samples {
    private var n = 0

    /** A first-page cover: a coloured page with the title set on it, like a scanned title page. */
    fun drawCover(storage: Storage, title: String, author: String, bg: Int, ink: Int): String {
        val bmp = Bitmap.createBitmap(420, 630, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(bg)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink }
        c.drawCircle(210f, 300f, 120f, Paint(p).apply { alpha = 60 })
        c.drawRect(40f, 70f, 380f, 76f, p)
        p.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        p.textSize = 44f
        p.textAlign = Paint.Align.CENTER
        var y = 160f
        for (line in title.split(' ').chunked(2).map { it.joinToString(" ") }) { c.drawText(line, 210f, y, p); y += 54f }
        p.typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
        p.textSize = 26f
        c.drawText(author, 210f, 560f, p)
        return storage.saveCover(bmp, "sample-${n++}.webp")
    }

    private fun book(folder: Long?, title: String, author: String, cover: String? = null, status: Int = BookStatus.NEW,
                     progress: Float = 0f, fav: Boolean = false, opened: Long? = null, mode: CoverMode? = null) = BookEntity(
        folderId = folder, title = title, author = author, format = "PDF", fileName = "x${n}.pdf", openName = "x${n}.pdf",
        originalName = "$title.pdf", size = 1_000_000, contentHash = "hash-${n++}-$title", pageCount = 300, coverFile = cover,
        status = status, progress = progress, favorite = fav, lastOpened = opened, coverMode = mode,
    )

    suspend fun seed(db: AppDatabase, storage: Storage) {
        val f = db.folders()
        val fiction = f.insert(FolderEntity(parentId = null, name = "Fiction"))
        val fantasy = f.insert(FolderEntity(parentId = fiction, name = "Fantasy"))
        val classics = f.insert(FolderEntity(parentId = fiction, name = "Classics"))
        val science = f.insert(FolderEntity(parentId = null, name = "Science"))
        val comics = f.insert(FolderEntity(parentId = null, name = "Comics"))
        f.insert(FolderEntity(parentId = null, name = "Italiano"))
        val now = System.currentTimeMillis()
        val b = db.books()
        listOf(
            book(null, "The Silent Orchard", "Maren Holt", drawCover(storage, "The Silent Orchard", "Maren Holt", 0xFF27413A.toInt(), 0xFFF3E7C8.toInt()),
                BookStatus.READING, 0.42f, opened = now),
            book(null, "A Short History of Light", "Idris Calloway", status = BookStatus.READING, progress = 0.15f, opened = now - 1000),
            book(null, "Notes on Tidal Engines", "R. Okafor", drawCover(storage, "Notes on Tidal Engines", "R. Okafor", 0xFFE9E1D0.toInt(), 0xFF1D2B44.toInt()),
                BookStatus.FINISHED, 1f),
            book(null, "La Città dei Venti", "Elena Moretti", fav = true),
            book(null, "Field Guide to Moss", "Anouk Verbeek"),
            book(null, "Copper and Salt", "T. Lindqvist", drawCover(storage, "Copper and Salt", "T. Lindqvist", 0xFF8C3B2A.toInt(), 0xFFFBEFD9.toInt()),
                BookStatus.READING, 0.71f, opened = now - 5000),
            book(null, "The Cartographer's Daughter", "Sofia Branco", drawCover(storage, "Cartographer", "Sofia Branco", 0xFF333333.toInt(), 0xFFFFFFFF.toInt()),
                mode = CoverMode.TITLE),
            book(null, "Winter Mathematics", "Jun Takeda"),
            book(fantasy, "The Glass Wyvern", "Ada Penhallow", drawCover(storage, "The Glass Wyvern", "Ada Penhallow", 0xFF3B2E5A.toInt(), 0xFFE8D9FF.toInt())),
            book(fantasy, "Thornwick Hollow", "Ada Penhallow"),
            book(fantasy, "Seven Lanterns", "Kofi Mensah", drawCover(storage, "Seven Lanterns", "Kofi Mensah", 0xFF0F3B4C.toInt(), 0xFFFFD27A.toInt())),
            book(fantasy, "The Ash Crown", "Ilse Varga"),
            book(fantasy, "Moonrise over Hale", "Ilse Varga"),
            book(classics, "Letters from a Lighthouse", "Anonymous"),
            book(classics, "The Ferryman's Almanac", "J. W. Ashdown", drawCover(storage, "Ferryman's Almanac", "J. W. Ashdown", 0xFFD8C9A3.toInt(), 0xFF3A2A12.toInt())),
            book(fiction, "Small Rooms", "Hana Ito"),
            book(science, "Rivers of the Sky", "M. Delacroix", drawCover(storage, "Rivers of the Sky", "M. Delacroix", 0xFF1E5AA8.toInt(), 0xFFFFFFFF.toInt())),
            book(science, "The Patient Atom", "Lena Fischer"),
            book(science, "Counting Forests", "P. Nakamura"),
            book(comics, "Sprocket & Pim, Vol. 1", "Dee Marlow", drawCover(storage, "Sprocket and Pim", "Dee Marlow", 0xFFF2C14E.toInt(), 0xFF202020.toInt())),
            book(comics, "Sprocket & Pim, Vol. 2", "Dee Marlow", drawCover(storage, "Sprocket and Pim 2", "Dee Marlow", 0xFF4EA5F2.toInt(), 0xFF202020.toInt())),
        ).forEach { b.insert(it); storage.book(it.openName).writeText("%PDF-1.4 (a sample's file)") }
    }
}
