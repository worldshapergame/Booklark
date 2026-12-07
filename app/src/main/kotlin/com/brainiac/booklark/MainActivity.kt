package com.brainiac.booklark

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.brainiac.booklark.data.AppSettings
import com.brainiac.booklark.ui.audiobook.AudiobooksDialog
import com.brainiac.booklark.ui.library.LibraryModel
import com.brainiac.booklark.ui.library.LibraryScreen
import com.brainiac.booklark.ui.library.ModsDialog
import com.brainiac.booklark.ui.reader.KeyRouter
import com.brainiac.booklark.ui.reader.ReaderScreen
import com.brainiac.booklark.ui.theme.BooklarkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val graph get() = (application as BooklarkApp).graph
    /** A book asked for from outside the app: the notification of the book being read aloud. */
    private val asked = MutableStateFlow<Long?>(null)
    /** A mod opened from another app ("Open with" on a .blmod file, or a .bwmod from before the app was renamed), to be offered for adding. */
    private val modFile = MutableStateFlow<Uri?>(null)
    /** The list of audiobooks asked for (a tap on the notification that one is made). */
    private val audiobooks = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) receive(intent)
        setContent {
            val settings by graph.settings.settings.collectAsStateWithLifecycle(AppSettings())
            val imports by graph.importer.state.collectAsStateWithLifecycle()
            BooklarkTheme(settings.themeMode) {
                var reading by rememberSaveable { mutableStateOf<Long?>(null) }
                // a book opened from another app (or shared to us) opens as soon as it is imported
                LaunchedEffect(imports.openNow) { imports.openNow?.let { graph.importer.consumeOpenNow(); reading = it } }
                val book by asked.collectAsStateWithLifecycle()
                LaunchedEffect(book) { book?.let { asked.value = null; reading = it } }
                val model = viewModel { LibraryModel(graph) }
                when (val id = reading) {
                    null -> LibraryScreen(model, graph) { reading = it }
                    else -> key(id) { ReaderScreen(graph, id) { reading = null } }
                }
                val mod by modFile.collectAsStateWithLifecycle()
                mod?.let { uri -> key(uri) { ModsDialog(graph, uri) { modFile.value = null } } }
                val made by audiobooks.collectAsStateWithLifecycle()
                if (made) AudiobooksDialog(graph) { audiobooks.value = false }
            }
        }
    }

    // the reader may take hardware keys (volume keys turn pages)
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = KeyRouter.dispatch(event) || super.dispatchKeyEvent(event)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    /** "Open with" and "Share" from other apps: the files are imported into the library (and opened if there is one). */
    private fun receive(intent: Intent) {
        intent.getLongExtra(EXTRA_BOOK, -1L).takeIf { it >= 0 }?.let { asked.value = it; return }
        if (intent.getBooleanExtra(EXTRA_AUDIOBOOKS, false)) { audiobooks.value = true; return }
        val uris: List<Uri> = when (intent.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
        if (uris.isEmpty()) return
        if (uris.size == 1 && intent.action != Intent.ACTION_SEND_MULTIPLE) {
            // a .blmod (or an older .bwmod) is a mod to add, not a book: look at its name first
            lifecycleScope.launch {
                val name = withContext(Dispatchers.IO) { displayName(uris[0]) }
                if (MOD_EXTENSIONS.any { name.endsWith(it, ignoreCase = true) }) modFile.value = uris[0]
                else graph.importer.importUris(uris, null, openSingle = true)
            }
            return
        }
        graph.importer.importUris(uris, null, openSingle = uris.size == 1)
    }

    private fun displayName(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment.orEmpty()

    companion object {
        /** Opens the book with this id. */
        const val EXTRA_BOOK = "com.brainiac.booklark.BOOK"

        /** Opens the list of audiobooks. */
        const val EXTRA_AUDIOBOOKS = "com.brainiac.booklark.AUDIOBOOKS"

        /** A mod's file ends in .blmod; Bookworm's .bwmod files still work. */
        val MOD_EXTENSIONS = listOf(".blmod", ".bwmod")
    }
}
