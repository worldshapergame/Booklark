package com.brainiac.booklark.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/** A folder of the library. Folders nest without limit; a null parent is the top level. */
@Serializable
@Entity(
    tableName = "folders",
    indices = [Index("parentId")],
    foreignKeys = [ForeignKey(entity = FolderEntity::class, parentColumns = ["id"], childColumns = ["parentId"], onDelete = ForeignKey.CASCADE)],
)
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val parentId: Long?,
    val name: String,
    val created: Long = System.currentTimeMillis(),
)

/** Reading state of a book. */
object BookStatus {
    const val NEW = 0
    const val READING = 1
    const val FINISHED = 2
}

/** What a book shows as its cover in the library. */
enum class CoverMode {
    /** The book's own cover: the image an EPUB declares, or the first picture among its opening pages, past blank
     *  leaves. A book that opens with text alone has none and shows a generated cover. (The name is kept: it is stored.) */
    FIRST_PAGE,
    /** A page picked by the reader ([BookEntity.coverPage]). */
    CHOSEN_PAGE,
    /** A generated binding with the title and author stamped on it. */
    TITLE,
}

/** One book of the library and everything the app remembers about it. */
@Serializable
@Entity(
    tableName = "books",
    indices = [Index("folderId"), Index(value = ["contentHash"], unique = true), Index("lastOpened")],
    foreignKeys = [ForeignKey(entity = FolderEntity::class, parentColumns = ["id"], childColumns = ["folderId"], onDelete = ForeignKey.SET_NULL)],
)
data class BookEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val folderId: Long?,
    val title: String,
    val author: String? = null,
    val series: String? = null,
    val seriesIndex: Float? = null,
    val language: String? = null,
    /** [com.brainiac.booklark.core.format.BookFormat] name of the original file. */
    val format: String,
    /** The original file in managed storage (under files/books). */
    val fileName: String,
    /** What MuPDF opens: the original, or a converted copy (CBR to CBZ, DjVu to PDF...). */
    val openName: String,
    val originalName: String,
    val size: Long,
    /** SHA-256 of the file: the same book imported twice is recognised. */
    val contentHash: String,
    val pageCount: Int = 0,
    /** The book's own cover image under files/covers, or null when it has none (a generated cover is shown). */
    val coverFile: String? = null,
    /** How the cover is chosen; null follows the library-wide default. */
    val coverMode: CoverMode? = null,
    /** The page shown when [coverMode] is [CoverMode.CHOSEN_PAGE], and its image under files/covers. */
    @ColumnInfo(defaultValue = "0") val coverPage: Int = 0,
    val pageCoverFile: String? = null,
    val added: Long = System.currentTimeMillis(),
    val lastOpened: Long? = null,
    /** 0..1 through the book. */
    val progress: Float = 0f,
    /** The page last on screen, as a [com.brainiac.booklark.core.reading.ReadingPosition]. */
    val position: String? = null,
    /** The progress ribbon, if placed: the book opens here instead (see [com.brainiac.booklark.core.reading.Ribbon]). */
    val ribbon: String? = null,
    /** Whether the ribbon moves along as you read on from it. */
    @ColumnInfo(defaultValue = "1") val ribbonFollows: Boolean = true,
    val status: Int = BookStatus.NEW,
    val favorite: Boolean = false,
    @ColumnInfo(defaultValue = "0") val borrowed: Boolean = false,
    val loanUntil: Long? = null,
    /** Pages turn the other way, for manga and books in Arabic or Hebrew script. */
    @ColumnInfo(defaultValue = "0") val rightToLeft: Boolean = false,
    /** A PDF's text is shown reflowed, laid out like an EPUB, instead of its pages. */
    @ColumnInfo(defaultValue = "0") val reflow: Boolean = false,
)

/** A bookmark with a name of the reader's choosing. */
@Serializable
@Entity(
    tableName = "bookmarks",
    indices = [Index("bookId")],
    foreignKeys = [ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["bookId"], onDelete = ForeignKey.CASCADE)],
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val name: String,
    /** A [com.brainiac.booklark.core.reading.ReadingPosition]. */
    val position: String,
    /** 0..1 through the book when it was made, for ordering. */
    val progress: Float,
    val created: Long = System.currentTimeMillis(),
)

/** How a passage is marked. */
object MarkKind {
    const val HIGHLIGHT = 0
    const val UNDERLINE = 1
    const val STRIKE = 2
}

/**
 * A marked passage, with or without a note. The passage is kept as its words and a little context
 * ([com.brainiac.booklark.core.text.TextQuote]) so it is found again whatever the layout; [position] says roughly where.
 */
@Serializable
@Entity(
    tableName = "annotations",
    indices = [Index("bookId")],
    foreignKeys = [ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["bookId"], onDelete = ForeignKey.CASCADE)],
)
data class AnnotationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    /** The page it starts on, as a [com.brainiac.booklark.core.reading.ReadingPosition]. */
    val position: String,
    /** 0..1 through the book, for ordering and for showing where it is. */
    val progress: Float,
    val exact: String,
    val prefix: String,
    val suffix: String,
    val kind: Int = MarkKind.HIGHLIGHT,
    /** ARGB colour of the mark. */
    val color: Int,
    val note: String? = null,
    val created: Long = System.currentTimeMillis(),
)


/** How long a book was read on one day, and how many pages were read through. */
@Serializable
@Entity(
    tableName = "reading_days",
    primaryKeys = ["bookId", "day"],
    foreignKeys = [ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["bookId"], onDelete = ForeignKey.CASCADE)],
)
data class ReadingDay(
    val bookId: Long,
    /** The day, counted from 1970-01-01 in the phone's time zone. */
    val day: Long,
    val millis: Long,
    val pages: Int,
)

/** All books' reading on one day. */
data class DayTotal(val day: Long, val millis: Long, val pages: Int)

/**
 * A book borrowed from the Internet Archive: only what is needed to find it again and say when the loan ends. The
 * book itself is read on archive.org and never kept.
 */
@Entity(tableName = "loans")
data class LoanEntity(
    /** The Archive's item identifier. */
    @PrimaryKey val item: String,
    val title: String,
    /** Its authors, joined with ", ". */
    val authors: String?,
    val added: Long,
    /** When the loan ends (milliseconds since 1970). */
    val until: Long,
)
