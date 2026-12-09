package com.brainiac.booklark

import android.app.Application
import android.system.Os
import coil3.ImageLoader
import com.brainiac.booklark.audiobook.AudiobookMaker
import com.brainiac.booklark.audiobook.Audiobooks
import com.brainiac.booklark.data.AppDatabase
import com.brainiac.booklark.data.Backups
import com.brainiac.booklark.data.Fonts
import com.brainiac.booklark.data.Importer
import com.brainiac.booklark.data.LibraryPlaces
import com.brainiac.booklark.data.LibraryRepository
import com.brainiac.booklark.data.SettingsStore
import com.brainiac.booklark.data.Storage
import com.brainiac.booklark.enhance.Enhancement
import com.brainiac.booklark.mods.Mods
import com.brainiac.booklark.nativelib.EspeakData
import com.brainiac.booklark.scan.ScanMaker
import com.brainiac.booklark.scan.Scans
import com.brainiac.booklark.sources.BookDownloads
import com.brainiac.booklark.sources.CatalogClient
import com.brainiac.booklark.sources.Catalogs
import com.brainiac.booklark.sources.Loans
import com.brainiac.booklark.speech.EspeakPhonemizer
import com.brainiac.booklark.speech.Narrator
import com.brainiac.booklark.speech.PiperVoices
import com.brainiac.booklark.speech.Recognition
import com.brainiac.booklark.speech.SupertonicVoices
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.translation.GeminiSettings
import com.brainiac.booklark.translation.KeystoreSealer
import com.brainiac.booklark.translation.PageTranslations
import com.brainiac.booklark.translation.Translations
import com.brainiac.booklark.ui.common.Art
import com.brainiac.booklark.ui.sources.WebCovers
import com.brainiac.booklark.voices.ModelPack
import com.brainiac.booklark.voices.PiperCatalog
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import okhttp3.Cache
import okhttp3.OkHttpClient

/** The app's long-lived parts, made once. */
@OptIn(kotlinx.coroutines.FlowPreview::class)
class AppGraph(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db = AppDatabase.open(app)
    val storage = Storage(app)
    val settings = SettingsStore(app)
    val library = LibraryRepository(db, storage)
    val fonts = Fonts(storage.fonts).also { f -> scope.launch { f.refresh() } }
    val backups = Backups(db, storage, settings, File(app.filesDir, "waiting-notes.json"), fonts)
    val importer = Importer(app, db, storage, library, scope, backups::claim)
    /** Where the books' files are kept, and keeping them there as the library changes. */
    val libraryPlaces = LibraryPlaces(app, storage)
    init {
        // books kept in a folder of the phone are put where the library says, a moment after each change
        scope.launch {
            library.library.debounce(1_500).collect { lib -> runCatching { libraryPlaces.arrange(lib) } }
        }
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
    val narrator by lazy { Narrator(app, library, storage, settings, mods, models, supertonic, piper, recognition, translations, pageTranslations) }

    /** Audiobooks made from books, and those being made. */
    val audiobooks = Audiobooks(app)
    val audiobookMaker by lazy { AudiobookMaker(narrator, storage, recognition, translations, pageTranslations) }

    /** Books scanned with the camera or made from photos, and the job making them. */
    val scans by lazy { Scans(app, storage.scans, models, recognition) }
    val scanMaker by lazy { ScanMaker(scans.store, scans.scanner, models, importer, library, storage) }

    /** Books translated on the phone, and the jobs translating them. */
    internal val translationsMade = lazy { Translations(app, models, storage, scope, gemini) }
    val translations by translationsMade
    /** The reader's own Gemini key, when they give one, and how it is used. */
    val gemini by lazy { GeminiSettings(app, http) }
    /** Fixed pages translated where they stand. */
    val pageTranslations by lazy { PageTranslations(translations, recognition) }

    /** Books' pictures made larger and sharper as they are read. */
    internal val enhancementMade = lazy { Enhancement(app, storage) }
    val enhancement by enhancementMade

    /** The catalogues books are found in (sign-ins sealed by the phone's Keystore), and the downloads into the library. */
    val catalogs by lazy {
        val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull() ?: "dev"
        Catalogs(File(app.noBackupFilesDir, "catalogs"), CatalogClient(http, "Booklark/$version (Android e-book reader)"), KeystoreSealer("booklark.catalogs"))
    }
    val bookDownloads by lazy { BookDownloads(app) }
    val loans by lazy { Loans(db.loans(), catalogs.client) }
    /** Catalogues' covers, fetched over the catalogues' connection and kept a while. */
    val webCovers: ImageLoader by lazy {
        val client = catalogs.client.client.newBuilder().cache(Cache(File(app.cacheDir, "web-covers"), 30L shl 20)).build()
        ImageLoader.Builder(app).components { add(WebCovers(client)) }.build()
    }

    /**
     * Android asked for memory back at [level] (see [Trimmable]): the models at rest are let go of (those not made yet
     * stay unmade), and once the app has been in the background a while, the pictures kept for drawing too.
     */
    fun trim(level: Int) {
        if (Trimmable.asksForModels(level)) {
            supertonic.trim()
            piper.trim()
            recognition.trim()
            if (translationsMade.isInitialized()) translations.trim()
            if (enhancementMade.isInitialized()) enhancement.trim()
        }
        if (Trimmable.asksForPictures(level)) Art.trim()
    }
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

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::graph.isInitialized) graph.trim(level)
    }
}
