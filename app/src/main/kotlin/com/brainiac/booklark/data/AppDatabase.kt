package com.brainiac.booklark.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [FolderEntity::class, BookEntity::class, BookmarkEntity::class, AnnotationEntity::class, ReadingDay::class, LoanEntity::class],
    version = 6,
    exportSchema = true,
    // 2: books.rightToLeft; 3: annotations; 4: reading_days; 6: loans
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6)],
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun folders(): FolderDao
    abstract fun books(): BookDao
    abstract fun bookmarks(): BookmarkDao
    abstract fun annotations(): AnnotationDao
    abstract fun reading(): ReadingDao
    abstract fun loans(): LoanDao

    companion object {
        fun open(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "library.db").build()

        /** An in-memory database (tests and previews). */
        fun inMemory(context: Context): AppDatabase =
            Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }
}
