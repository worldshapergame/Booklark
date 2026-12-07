package com.worldshaper.bookworm

import android.content.Intent
import android.net.Uri
import android.os.Bundle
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
import androidx.lifecycle.viewmodel.compose.viewModel
import com.worldshaper.bookworm.data.AppSettings
import com.worldshaper.bookworm.ui.library.LibraryModel
import com.worldshaper.bookworm.ui.library.LibraryScreen
import com.worldshaper.bookworm.ui.reader.KeyRouter
import com.worldshaper.bookworm.ui.reader.ReaderScreen
import com.worldshaper.bookworm.ui.theme.BookwormTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private val graph get() = (application as BookwormApp).graph
    /** A book asked for from outside the app: the notification of the book being read aloud. */
    private val asked = MutableStateFlow<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) receive(intent)
        setContent {
            val settings by graph.settings.settings.collectAsStateWithLifecycle(AppSettings())
            val imports by graph.importer.state.collectAsStateWithLifecycle()
            BookwormTheme(settings.themeMode) {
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
        val uris: List<Uri> = when (intent.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
        if (uris.isNotEmpty()) graph.importer.importUris(uris, null, openSingle = uris.size == 1)
    }

    companion object {
        /** Opens the book with this id. */
        const val EXTRA_BOOK = "com.worldshaper.bookworm.BOOK"
    }
}
