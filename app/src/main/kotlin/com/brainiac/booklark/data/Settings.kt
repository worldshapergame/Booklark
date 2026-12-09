package com.brainiac.booklark.data

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import com.brainiac.booklark.core.reading.ReaderFont
import com.brainiac.booklark.core.reading.PageTurn
import com.brainiac.booklark.core.reading.ReaderTheme
import com.brainiac.booklark.core.reading.TapLayout
import com.brainiac.booklark.core.reading.TypeSettings
import com.brainiac.booklark.core.speech.NoteTime
import com.brainiac.booklark.core.speech.RunningText
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore("settings")

/** One stored setting, as it goes into a backup: its key, its type (b, i, l, f, d or s) and its value. */
@Serializable
data class SettingValue(val key: String, val type: String, val value: JsonPrimitive)

enum class LibraryView { SHELF, GRID, LIST }
enum class LibrarySort { RECENT, TITLE, AUTHOR, ADDED, PROGRESS }
enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class ShelfWood { WALNUT, OAK, MAPLE, EBONY }

data class AppSettings(
    val libraryView: LibraryView = LibraryView.SHELF,
    val librarySort: LibrarySort = LibrarySort.RECENT,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val shelfWood: ShelfWood = ShelfWood.WALNUT,
    /** Size of covers in the library, 80..160 % of normal. */
    val coverScale: Int = 100,
    /** What books show as their cover unless a book has its own choice: the first page, or a title cover. */
    val defaultCover: CoverMode = CoverMode.FIRST_PAGE,
)

/** How books are read aloud. */
data class ListenPrefs(
    /** How fast, 0.5..3 times a voice's own pace. */
    val speed: Float = 1f,
    /** How high, 0.5..2 times a voice's own pitch. */
    val pitch: Float = 1f,
    val running: RunningText = RunningText.ONCE,
    val notes: NoteTime = NoteTime.AFTER_WORD,
    /** Show the word being said, as well as the sentence. */
    val words: Boolean = true,
    /** Turn the pages along with the voice. */
    val follow: Boolean = true,
    /** Use the online voices that mods add when there is a connection; the phone's own voices otherwise. */
    val online: Boolean = true,
    /**
     * The voice that reads every book, as a [com.brainiac.booklark.speech.Voice.key] ("engine:voice"); null for the
     * best there is for each book. Where it can't speak a book's language, the same kind of voice that can does.
     */
    val voice: String? = null,
    /**
     * Tell passages in another language within the book's own alphabet (a French quote in an English book) and read
     * them in theirs. Off by default: most books are in one language, and a guess can be wrong. Other alphabets
     * (Greek, Japanese) are always read by a voice that knows them.
     */
    val detect: Boolean = false,
) {
    companion object {
        const val MIN_SPEED = 0.5f
        const val MAX_SPEED = 3f

        /**
         * The one voice from the voices once chosen for each language ("it=cloud:it-IT-giulia;en=system:en-us-x"):
         * the one for the phone's language, else the first.
         */
        fun voiceFromOld(old: String?, language: String = java.util.Locale.getDefault().language): String? {
            val m = old.orEmpty().split(';').mapNotNull { e ->
                val i = e.indexOf('=')
                if (i <= 0 || i == e.length - 1) null else e.substring(0, i) to e.substring(i + 1)
            }
            return m.firstOrNull { it.first.substringBefore('-') == language }?.second ?: m.firstOrNull()?.second
        }
    }
}

/** How books look and behave while reading. The same for every book. */
data class ReaderPrefs(
    val theme: ReaderTheme = ReaderTheme.PAPER,
    val type: TypeSettings = TypeSettings(),
    /** Side margin around reflowable text, in dp. */
    val margin: Int = 22,
    /** Recolour PDFs and scans with the theme too (comics and photos are always shown as they are). */
    val toneFixedPages: Boolean = true,
    /** Cut the blank margins off PDF and scan pages so the print is bigger. */
    val trimMargins: Boolean = false,
    /** Fixed pages fill the screen's width; taps and keys move down the page before turning it. */
    val fitWidth: Boolean = false,
    val statusBar: Boolean = true,
    val keepScreenOn: Boolean = true,
    val volumeKeys: Boolean = true,
    val fullScreen: Boolean = true,
    val tapLayout: TapLayout = TapLayout.SIDES,
    val turn: PageTurn = PageTurn.CURL,
    /** Screen brightness while reading, 0..1, or below 0 to follow the system. */
    val brightness: Float = -1f,
    /** Turning pages by themselves: seconds a page. */
    val autoSeconds: Int = 30,
    /** Scrolling by itself: dp a second. */
    val autoSpeed: Int = 24,
    /** Two pages side by side when the screen is wide (a phone turned sideways). */
    val spreads: Boolean = true,
) {
    companion object {
        val MARGINS = 0..56
        val AUTO_SECONDS = 5..300
        val AUTO_SPEED = 4..200
    }
}

/** The app's settings, stored with DataStore. */
class SettingsStore(private val context: Context) {
    private object K {
        val view = stringPreferencesKey("library_view")
        val sort = stringPreferencesKey("library_sort")
        val theme = stringPreferencesKey("theme_mode")
        val wood = stringPreferencesKey("shelf_wood")
        val coverScale = intPreferencesKey("cover_scale")
        val defaultCover = stringPreferencesKey("default_cover")
        /** Set once the covers of books imported by older versions were looked for again. */
        val coversFound = booleanPreferencesKey("covers_found_v1")
        /** Voice models are downloaded over Wi-Fi only. */
        val modelsWifiOnly = booleanPreferencesKey("models_wifi_only")
    }

    private object R {
        val theme = stringPreferencesKey("reader_theme")
        val font = stringPreferencesKey("reader_font")
        val size = intPreferencesKey("reader_size")
        val lineSpacing = intPreferencesKey("reader_line_spacing")
        val paragraphSpacing = intPreferencesKey("reader_paragraph_spacing")
        val indent = booleanPreferencesKey("reader_indent")
        val justify = booleanPreferencesKey("reader_justify")
        val hyphenate = booleanPreferencesKey("reader_hyphenate")
        val bookStyles = booleanPreferencesKey("reader_book_styles")
        val margin = intPreferencesKey("reader_margin")
        val tone = booleanPreferencesKey("reader_tone_fixed")
        val trim = booleanPreferencesKey("reader_trim_margins")
        val fitWidth = booleanPreferencesKey("reader_fit_width")
        val autoSeconds = intPreferencesKey("reader_auto_seconds")
        val autoSpeed = intPreferencesKey("reader_auto_speed")
        val statusBar = booleanPreferencesKey("reader_status_bar")
        val screenOn = booleanPreferencesKey("reader_keep_screen_on")
        val volumeKeys = booleanPreferencesKey("reader_volume_keys")
        val fullScreen = booleanPreferencesKey("reader_full_screen")
        val taps = stringPreferencesKey("reader_tap_layout")
        val turn = stringPreferencesKey("reader_page_turn")
        // a new name: a brightness kept under the old one (often set by a stray drag on the edge) is forgotten, and the phone's is used
        val brightness = floatPreferencesKey("reader_brightness_chosen")
        val customFont = stringPreferencesKey("reader_custom_font")
        val spreads = booleanPreferencesKey("reader_spreads")
    }

    private object L {
        val speed = floatPreferencesKey("listen_speed")
        val pitch = floatPreferencesKey("listen_pitch")
        val running = stringPreferencesKey("listen_running")
        val notes = stringPreferencesKey("listen_notes")
        val words = booleanPreferencesKey("listen_words")
        val follow = booleanPreferencesKey("listen_follow")
        val online = booleanPreferencesKey("listen_online")
        /** No longer used: a setting of the online voices the app once had of its own (removed when the settings are saved). */
        val oldEdgeVersion = stringPreferencesKey("listen_edge_version")
        /** A voice for each language, before one voice read everything. */
        val oldVoices = stringPreferencesKey("listen_voices")
        val voice = stringPreferencesKey("listen_voice")
        val detect = booleanPreferencesKey("listen_detect")
    }

    private inline fun <reified E : Enum<E>> Preferences.enum(key: Preferences.Key<String>, default: E): E =
        this[key]?.let { v -> enumValues<E>().firstOrNull { it.name == v } } ?: default

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        val d = AppSettings()
        AppSettings(
            libraryView = p.enum(K.view, d.libraryView),
            librarySort = p.enum(K.sort, d.librarySort),
            themeMode = p.enum(K.theme, d.themeMode),
            shelfWood = p.enum(K.wood, d.shelfWood),
            coverScale = p[K.coverScale] ?: d.coverScale,
            defaultCover = p.enum(K.defaultCover, d.defaultCover),
        )
    }

    val reader: Flow<ReaderPrefs> = context.dataStore.data.map { parseReader(it) }

    private fun parseReader(p: Preferences): ReaderPrefs {
        val d = ReaderPrefs(); val t = d.type
        return ReaderPrefs(
            theme = p.enum(R.theme, d.theme),
            type = TypeSettings(
                font = p.enum(R.font, t.font),
                size = (p[R.size] ?: t.size).coerceIn(TypeSettings.MIN_SIZE, TypeSettings.MAX_SIZE),
                lineSpacing = (p[R.lineSpacing] ?: t.lineSpacing).coerceIn(TypeSettings.LINE_SPACINGS),
                paragraphSpacing = p[R.paragraphSpacing] ?: t.paragraphSpacing,
                indent = p[R.indent] ?: t.indent,
                justify = p[R.justify] ?: t.justify,
                hyphenate = p[R.hyphenate] ?: t.hyphenate,
                bookStyles = p[R.bookStyles] ?: t.bookStyles,
                customFont = p[R.customFont]?.takeIf { it.isNotBlank() },
            ),
            margin = (p[R.margin] ?: d.margin).coerceIn(ReaderPrefs.MARGINS),
            toneFixedPages = p[R.tone] ?: d.toneFixedPages,
            trimMargins = p[R.trim] ?: d.trimMargins,
            fitWidth = p[R.fitWidth] ?: d.fitWidth,
            autoSeconds = (p[R.autoSeconds] ?: d.autoSeconds).coerceIn(ReaderPrefs.AUTO_SECONDS),
            autoSpeed = (p[R.autoSpeed] ?: d.autoSpeed).coerceIn(ReaderPrefs.AUTO_SPEED),
            statusBar = p[R.statusBar] ?: d.statusBar,
            keepScreenOn = p[R.screenOn] ?: d.keepScreenOn,
            volumeKeys = p[R.volumeKeys] ?: d.volumeKeys,
            fullScreen = p[R.fullScreen] ?: d.fullScreen,
            tapLayout = p.enum(R.taps, d.tapLayout),
            turn = p.enum(R.turn, d.turn),
            brightness = p[R.brightness] ?: d.brightness,
            spreads = p[R.spreads] ?: d.spreads,
        )
    }

    val listen: Flow<ListenPrefs> = context.dataStore.data.map { parseListen(it) }

    private fun parseListen(p: Preferences): ListenPrefs {
        val d = ListenPrefs()
        return ListenPrefs(
            speed = (p[L.speed] ?: d.speed).coerceIn(ListenPrefs.MIN_SPEED, ListenPrefs.MAX_SPEED),
            pitch = (p[L.pitch] ?: d.pitch).coerceIn(0.5f, 2f),
            running = p.enum(L.running, d.running),
            notes = p.enum(L.notes, d.notes),
            words = p[L.words] ?: d.words,
            follow = p[L.follow] ?: d.follow,
            online = p[L.online] ?: d.online,
            voice = if (L.voice in p) p[L.voice]?.takeIf { it.isNotEmpty() } else ListenPrefs.voiceFromOld(p[L.oldVoices]),
            detect = p[L.detect] ?: d.detect,
        )
    }

    suspend fun updateListen(change: (ListenPrefs) -> ListenPrefs) {
        context.dataStore.edit { p ->
            val l = change(parseListen(p))
            p[L.speed] = l.speed
            p[L.pitch] = l.pitch
            p[L.running] = l.running.name
            p[L.notes] = l.notes.name
            p[L.words] = l.words
            p[L.follow] = l.follow
            p[L.online] = l.online
            p.remove(L.oldEdgeVersion)
            p.remove(L.oldVoices)
            p[L.voice] = l.voice.orEmpty()
            p[L.detect] = l.detect
        }
    }

    /** Changes the reader's settings with [change] applied to the current ones. */
    suspend fun updateReader(change: (ReaderPrefs) -> ReaderPrefs) {
        context.dataStore.edit { p -> write(p, change(parseReader(p))) }
    }

    private fun write(p: MutablePreferences, r: ReaderPrefs) {
        p[R.theme] = r.theme.name
        p[R.font] = r.type.font.name
        p[R.size] = r.type.size
        p[R.lineSpacing] = r.type.lineSpacing
        p[R.paragraphSpacing] = r.type.paragraphSpacing
        p[R.indent] = r.type.indent
        p[R.justify] = r.type.justify
        p[R.hyphenate] = r.type.hyphenate
        p[R.bookStyles] = r.type.bookStyles
        r.type.customFont?.let { p[R.customFont] = it } ?: p.remove(R.customFont)
        p[R.margin] = r.margin
        p[R.tone] = r.toneFixedPages
        p[R.trim] = r.trimMargins
        p[R.fitWidth] = r.fitWidth
        p[R.autoSeconds] = r.autoSeconds
        p[R.autoSpeed] = r.autoSpeed
        p[R.statusBar] = r.statusBar
        p[R.screenOn] = r.keepScreenOn
        p[R.volumeKeys] = r.volumeKeys
        p[R.fullScreen] = r.fullScreen
        p[R.taps] = r.tapLayout.name
        p[R.turn] = r.turn.name
        p[R.brightness] = r.brightness
        p[R.spreads] = r.spreads
    }

    suspend fun setView(v: LibraryView) = context.dataStore.edit { it[K.view] = v.name }
    suspend fun setSort(v: LibrarySort) = context.dataStore.edit { it[K.sort] = v.name }
    suspend fun setTheme(v: ThemeMode) = context.dataStore.edit { it[K.theme] = v.name }
    suspend fun setWood(v: ShelfWood) = context.dataStore.edit { it[K.wood] = v.name }
    suspend fun setCoverScale(v: Int) = context.dataStore.edit { it[K.coverScale] = v.coerceIn(80, 160) }
    suspend fun setDefaultCover(v: CoverMode) = context.dataStore.edit { it[K.defaultCover] = v.name }

    /** Whether voice models wait for Wi-Fi to download (they are hundreds of megabytes). */
    val modelsWifiOnly: Flow<Boolean> = context.dataStore.data.map { it[K.modelsWifiOnly] ?: true }
    suspend fun setModelsWifiOnly(v: Boolean) = context.dataStore.edit { it[K.modelsWifiOnly] = v }

    /** Whether the library's covers were already looked for again after the update that skips blank pages. */
    suspend fun coversFound(): Boolean = context.dataStore.data.first()[K.coversFound] == true
    suspend fun setCoversFound() = context.dataStore.edit { it[K.coversFound] = true }

    /** Every setting, for a backup. Keys starting with "secret_" never leave the phone. */
    suspend fun snapshot(): List<SettingValue> = context.dataStore.data.first().asMap().mapNotNull { (k, v) ->
        if (k.name.startsWith("secret_")) return@mapNotNull null
        when (v) {
            is Boolean -> SettingValue(k.name, "b", JsonPrimitive(v))
            is Int -> SettingValue(k.name, "i", JsonPrimitive(v))
            is Long -> SettingValue(k.name, "l", JsonPrimitive(v))
            is Float -> SettingValue(k.name, "f", JsonPrimitive(v))
            is Double -> SettingValue(k.name, "d", JsonPrimitive(v))
            is String -> SettingValue(k.name, "s", JsonPrimitive(v))
            else -> null
        }
    }.sortedBy { it.key }

    /** Takes the settings of a backup; settings it doesn't have stay as they are. */
    suspend fun restore(values: List<SettingValue>) {
        context.dataStore.edit { p ->
            for (s in values) {
                if (s.key.isBlank() || s.key.startsWith("secret_")) continue
                val v = s.value
                when (s.type) {
                    "b" -> v.booleanOrNull?.let { p[booleanPreferencesKey(s.key)] = it }
                    "i" -> v.intOrNull?.let { p[intPreferencesKey(s.key)] = it }
                    "l" -> v.longOrNull?.let { p[longPreferencesKey(s.key)] = it }
                    "f" -> v.floatOrNull?.let { p[floatPreferencesKey(s.key)] = it }
                    "d" -> v.doubleOrNull?.let { p[doublePreferencesKey(s.key)] = it }
                    "s" -> if (v.isString) p[stringPreferencesKey(s.key)] = v.content
                }
            }
        }
    }
}
