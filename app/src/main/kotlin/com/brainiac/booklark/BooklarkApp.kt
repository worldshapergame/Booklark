package com.brainiac.booklark

import android.app.Application
import android.system.Os
import com.brainiac.booklark.data.AppDatabase
import com.brainiac.booklark.data.Backups
import com.brainiac.booklark.data.Fonts
import com.brainiac.booklark.data.Importer
import com.brainiac.booklark.data.LibraryRepository
import com.brainiac.booklark.data.SettingsStore
import com.brainiac.booklark.data.Storage
import com.brainiac.booklark.mods.Mods
import com.brainiac.booklark.speech.Narrator
import com.brainiac.booklark.speech.SupertonicVoices
import com.brainiac.booklark.speech.VoiceModels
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
    /** Voice models downloaded when wanted, and the voices of Supertonic, one of them. */
    val models = VoiceModels(app, http)
    val supertonic = SupertonicVoices(models)
    /** Reading aloud: made when first needed (it starts the phone's speech engine). */
    val narrator by lazy { Narrator(app, library, storage, settings, mods, models, supertonic) }
}

class BooklarkApp : Application() {
    companion object {
        const val NO_TELEMETRY = "ORT_DISABLE_TELEMETRY"
    }

    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        // ONNX Runtime (the on-device voices) sends Microsoft telemetry unless told not to before it starts
        runCatching { Os.setenv(NO_TELEMETRY, "1", true) }
        graph = AppGraph(this)
    }
}
