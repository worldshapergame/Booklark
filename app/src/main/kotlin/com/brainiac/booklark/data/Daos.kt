package com.brainiac.booklark.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders") fun all(): Flow<List<FolderEntity>>
    @Query("SELECT * FROM folders") suspend fun allNow(): List<FolderEntity>
    @Query("SELECT * FROM folders WHERE id = :id") suspend fun get(id: Long): FolderEntity?
    @Insert suspend fun insert(folder: FolderEntity): Long
    @Update suspend fun update(folder: FolderEntity)
    @Query("UPDATE folders SET parentId = :parent WHERE id IN (:ids)") suspend fun move(ids: List<Long>, parent: Long?)
    @Query("DELETE FROM folders WHERE id IN (:ids)") suspend fun delete(ids: List<Long>)
}


@Dao
interface BookDao {
    @Query("SELECT * FROM books") fun all(): Flow<List<BookEntity>>
    @Query("SELECT * FROM books") suspend fun allNow(): List<BookEntity>
    @Query("SELECT * FROM books WHERE id = :id") suspend fun get(id: Long): BookEntity?
    @Query("SELECT * FROM books WHERE id = :id") fun watch(id: Long): Flow<BookEntity?>
    @Query("SELECT * FROM books WHERE contentHash = :hash") suspend fun byHash(hash: String): BookEntity?
    @Query("SELECT * FROM books WHERE id IN (:ids)") suspend fun getAll(ids: List<Long>): List<BookEntity>
    @Query("SELECT * FROM books WHERE folderId IN (:folders)") suspend fun inFolders(folders: List<Long>): List<BookEntity>
    @Insert suspend fun insert(book: BookEntity): Long
    @Update suspend fun update(book: BookEntity)
    @Query("UPDATE books SET coverMode = :mode WHERE id IN (:ids)") suspend fun setCoverMode(ids: List<Long>, mode: String?)
    @Query("UPDATE books SET coverFile = :file WHERE id = :id") suspend fun setCoverFile(id: Long, file: String?)
    @Query("UPDATE books SET coverMode = 'CHOSEN_PAGE', coverPage = :page, pageCoverFile = :file WHERE id = :id")
    suspend fun setPageCover(id: Long, page: Int, file: String)
    @Query("UPDATE books SET folderId = :folder WHERE id IN (:ids)") suspend fun move(ids: List<Long>, folder: Long?)
    @Query("UPDATE books SET favorite = :fav WHERE id IN (:ids)") suspend fun setFavorite(ids: List<Long>, fav: Boolean)
    @Query("UPDATE books SET status = :status WHERE id IN (:ids)") suspend fun setStatus(ids: List<Long>, status: Int)
    @Query("UPDATE books SET language = :language WHERE id = :id") suspend fun setLanguage(id: Long, language: String?)
    @Query("UPDATE books SET lastOpened = :time, status = CASE WHEN status = 0 THEN 1 ELSE status END WHERE id = :id")
    suspend fun opened(id: Long, time: Long = System.currentTimeMillis())
    @Query("UPDATE books SET position = :position, progress = :progress, pageCount = CASE WHEN :pages > 0 THEN :pages ELSE pageCount END, status = CASE WHEN :progress >= 0.995 THEN 2 ELSE status END WHERE id = :id")
    suspend fun savePosition(id: Long, position: String, progress: Float, pages: Int)
    @Query("DELETE FROM books WHERE id IN (:ids)") suspend fun delete(ids: List<Long>)
    @Query("UPDATE books SET ribbon = :ribbon WHERE id = :id") suspend fun setRibbon(id: Long, ribbon: String?)
    @Query("UPDATE books SET ribbonFollows = :follows WHERE id = :id") suspend fun setRibbonFollows(id: Long, follows: Boolean)
    @Query("UPDATE books SET rightToLeft = :rtl WHERE id = :id") suspend fun setRightToLeft(id: Long, rtl: Boolean)
    @Query("UPDATE books SET reflow = :reflow WHERE id = :id") suspend fun setReflow(id: Long, reflow: Boolean)
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks WHERE bookId = :book ORDER BY progress, created") fun of(book: Long): Flow<List<BookmarkEntity>>
    @Query("SELECT * FROM bookmarks") suspend fun allNow(): List<BookmarkEntity>
    @Query("SELECT * FROM bookmarks WHERE bookId = :book") suspend fun ofNow(book: Long): List<BookmarkEntity>
    @Insert suspend fun insert(bookmark: BookmarkEntity): Long
    @Query("UPDATE bookmarks SET name = :name WHERE id = :id") suspend fun rename(id: Long, name: String)
    @Query("DELETE FROM bookmarks WHERE id = :id") suspend fun delete(id: Long)
}

@Dao
interface AnnotationDao {
    @Query("SELECT * FROM annotations WHERE bookId = :book ORDER BY progress, created") fun of(book: Long): Flow<List<AnnotationEntity>>
    @Query("SELECT * FROM annotations") suspend fun allNow(): List<AnnotationEntity>
    @Query("SELECT * FROM annotations WHERE bookId = :book") suspend fun ofNow(book: Long): List<AnnotationEntity>
    @Insert suspend fun insert(a: AnnotationEntity): Long
    @Update suspend fun update(a: AnnotationEntity)
    @Query("DELETE FROM annotations WHERE id = :id") suspend fun delete(id: Long)
}


@Dao
interface ReadingDao {
    @Query("INSERT OR IGNORE INTO reading_days(bookId, day, millis, pages) VALUES(:book, :day, 0, 0)")
    suspend fun ensure(book: Long, day: Long)

    @Query("UPDATE reading_days SET millis = millis + :millis, pages = pages + :pages WHERE bookId = :book AND day = :day")
    suspend fun add(book: Long, day: Long, millis: Long, pages: Int)

    /** Keeps the larger of what is there and what is given: bringing back the same backup twice counts nothing twice. */
    @Query("UPDATE reading_days SET millis = MAX(millis, :millis), pages = MAX(pages, :pages) WHERE bookId = :book AND day = :day")
    suspend fun atLeast(book: Long, day: Long, millis: Long, pages: Int)

    @Query("SELECT * FROM reading_days") suspend fun allNow(): List<ReadingDay>

    @Query("SELECT * FROM reading_days WHERE bookId = :book ORDER BY day")
    fun of(book: Long): Flow<List<ReadingDay>>

    @Query("SELECT day, SUM(millis) AS millis, SUM(pages) AS pages FROM reading_days GROUP BY day ORDER BY day")
    fun days(): Flow<List<DayTotal>>
}

@Dao
interface LoanDao {
    /** The loans, the one ending soonest first. */
    @Query("SELECT * FROM loans ORDER BY until") fun all(): Flow<List<LoanEntity>>

    @Query("SELECT * FROM loans WHERE item = :item") suspend fun get(item: String): LoanEntity?

    @Upsert suspend fun put(loan: LoanEntity)

    @Query("DELETE FROM loans WHERE item = :item") suspend fun remove(item: String)
}
