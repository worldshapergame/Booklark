package com.brainiac.booklark

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.system.Os
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.brainiac.booklark.audiobook.AudiobookMaker
import com.brainiac.booklark.audiobook.Audiobooks
import com.brainiac.booklark.data.AppDatabase
import com.brainiac.booklark.data.Backups
import com.brainiac.booklark.data.Fonts
import com.brainiac.booklark.data.Importer
import com.brainiac.booklark.data.LibraryRepository
import com.brainiac.booklark.data.SettingsStore
import com.brainiac.booklark.data.Storage
import com.brainiac.booklark.mods.Mods
import com.brainiac.booklark.nativelib.EspeakData
import com.brainiac.booklark.scan.ScanMaker
import com.brainiac.booklark.scan.Scans
import com.brainiac.booklark.speech.EspeakPhonemizer
import com.brainiac.booklark.speech.Narrator
import com.brainiac.booklark.speech.PiperVoices
import com.brainiac.booklark.speech.Recognition
import com.brainiac.booklark.speech.SupertonicVoices
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.update.Updates
import com.brainiac.booklark.voices.ModelPack
import com.brainiac.booklark.voices.PiperCatalog
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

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
    /** Voice models downloaded when wanted, and the voices they bring: Supertonic's, and Piper's. */
    val models = VoiceModels(app, http)
    val supertonic = SupertonicVoices(models)
    val piper = PiperVoices(models, EspeakPhonemizer(EspeakData(app)))

    /** Measures how fast [pack] speaks on this phone, once downloaded. */
    suspend fun time(pack: ModelPack) {
        if (!models.speaks(pack)) return
        if (pack.id.startsWith(PiperCatalog.PACK_PREFIX)) piper.time(pack) else supertonic.time()
    }

    /** The text of pages that are pictures, recognised to be read aloud. */
    val recognition = Recognition(models, storage)

    /** Reading aloud: made when first needed (it starts the phone's speech engine). */
    private val narrating = lazy { Narrator(app, library, storage, settings, mods, models, supertonic, piper, recognition) }
    val narrator by narrating

    /** Whether a voice is reading aloud now (without starting one to ask). */
    val reading: Boolean get() = narrating.isInitialized() && narrator.state.value?.playing == true

    /** Audiobooks made from books, and those being made. */
    val audiobooks = Audiobooks(app)
    val audiobookMaker by lazy { AudiobookMaker(narrator, storage, recognition) }

    /** Books scanned with the camera or made from photos, and the job making them. */
    val scans by lazy { Scans(app, storage.scans, models, recognition) }
    val scanMaker by lazy { ScanMaker(scans.store, scans.scanner, models, importer, library, storage) }

    /** Builds from GitHub updating themselves (not the Play build). */
    val updates = Updates(app, http)
}

class BooklarkApp : Application() {
    companion object {
        const val NO_TELEMETRY = "ORT_DISABLE_TELEMETRY"
    }

    lateinit var graph: AppGraph
        private set

    /** How many of Booklark's screens are on view. */
    @Volatile var shown = 0
        private set

    override fun onCreate() {
        super.onCreate()
        // ONNX Runtime (the on-device voices) sends Microsoft telemetry unless told not to before it starts
        runCatching { Os.setenv(NO_TELEMETRY, "1", true) }
        graph = AppGraph(this)
        val updates = graph.updates
        if (updates.enabled) {
            updates.inUse = { shown > 0 || graph.reading || busy() }
            updates.schedule()
            registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
                override fun onActivityStarted(a: Activity) { shown++ }
                override fun onActivityStopped(a: Activity) {
                    shown--
                    // Booklark left (not just turned): a downloaded update goes in now, if it is to update by itself
                    if (shown == 0 && !a.isChangingConfigurations) Handler(Looper.getMainLooper()).postDelayed({
                        graph.scope.launch(Dispatchers.IO) { updates.installIfIdle() }
                    }, 3000)
                }
                override fun onActivityCreated(a: Activity, saved: Bundle?) {}
                override fun onActivityResumed(a: Activity) {}
                override fun onActivityPaused(a: Activity) {}
                override fun onActivitySaveInstanceState(a: Activity, out: Bundle) {}
                override fun onActivityDestroyed(a: Activity) {}
            })
        }
    }

    /** An audiobook or a book from a scan being made: closing Booklark would lose the work done on it. */
    private fun busy(): Boolean = WorkManager.isInitialized() && runCatching {
        val work = WorkManager.getInstance(this)
        listOf(Audiobooks.TAG, Scans.TAG).any { tag -> work.getWorkInfosByTag(tag).get().any { it.state == WorkInfo.State.RUNNING } }
    }.getOrDefault(true)
}
