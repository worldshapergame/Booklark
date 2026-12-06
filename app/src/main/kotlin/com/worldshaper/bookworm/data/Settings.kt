package com.worldshaper.bookworm.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore("settings")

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

/** The app's settings, stored with DataStore. */
class SettingsStore(private val context: Context) {
    private object K {
        val view = stringPreferencesKey("library_view")
        val sort = stringPreferencesKey("library_sort")
        val theme = stringPreferencesKey("theme_mode")
        val wood = stringPreferencesKey("shelf_wood")
        val coverScale = intPreferencesKey("cover_scale")
        val defaultCover = stringPreferencesKey("default_cover")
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

    suspend fun setView(v: LibraryView) = context.dataStore.edit { it[K.view] = v.name }
    suspend fun setSort(v: LibrarySort) = context.dataStore.edit { it[K.sort] = v.name }
    suspend fun setTheme(v: ThemeMode) = context.dataStore.edit { it[K.theme] = v.name }
    suspend fun setWood(v: ShelfWood) = context.dataStore.edit { it[K.wood] = v.name }
    suspend fun setCoverScale(v: Int) = context.dataStore.edit { it[K.coverScale] = v.coerceIn(80, 160) }
    suspend fun setDefaultCover(v: CoverMode) = context.dataStore.edit { it[K.defaultCover] = v.name }
}
