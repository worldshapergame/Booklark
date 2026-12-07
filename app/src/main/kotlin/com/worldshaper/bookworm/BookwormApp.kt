package com.worldshaper.bookworm

import android.app.Application
import com.worldshaper.bookworm.data.AppDatabase
import com.worldshaper.bookworm.data.Backups
import com.worldshaper.bookworm.data.Fonts
import com.worldshaper.bookworm.data.Importer
import com.worldshaper.bookworm.data.LibraryRepository
import com.worldshaper.bookworm.data.SettingsStore
import com.worldshaper.bookworm.data.Storage
import com.worldshaper.bookworm.mods.Mods
import com.worldshaper.bookworm.speech.Narrator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/** The app's long-lived parts, made once. */
class AppGraph(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db = AppDatabase.open(app)
    val storage = Storage(app)
    val settings = SettingsStore(app)
    val library = LibraryRepository(db, storage)
    val fonts = Fonts(storage.fonts).also { f -> scope.launch { f.refresh() } }
    val backups = Backups(db, storage, settings, File(app.filesDir, "waiting-notes.json"), fonts)
    val importer = Importer(app, db, storage, library, scope, backups::claim)
    init {
        // books imported by older versions may show a blank leaf or a title page as their cover: look again, once
        scope.launch {
            if (!settings.coversFound()) {
                library.findCoversAgain()
                settings.setCoversFound()
            }
        }
    }
    /** The app's connections to the internet, shared. */
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()
    /** The mods added to the app; those turned on are loaded in the background. */
    val mods = Mods(File(app.filesDir, "mods"), http, scope)
    /** Reading aloud: made when first needed (it starts the phone's speech engine). */
    val narrator by lazy { Narrator(app, library, storage, settings, mods) }
}

class BookwormApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
    }
}
