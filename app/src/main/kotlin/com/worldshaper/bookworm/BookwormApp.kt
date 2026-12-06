package com.worldshaper.bookworm

import android.app.Application
import com.worldshaper.bookworm.data.AppDatabase
import com.worldshaper.bookworm.data.Importer
import com.worldshaper.bookworm.data.LibraryRepository
import com.worldshaper.bookworm.data.SettingsStore
import com.worldshaper.bookworm.data.Storage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers

/** The app's long-lived parts, made once. */
class AppGraph(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db = AppDatabase.open(app)
    val storage = Storage(app)
    val settings = SettingsStore(app)
    val library = LibraryRepository(db, storage)
    val importer = Importer(app, db, storage, library, scope)
}

class BookwormApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
    }
}
