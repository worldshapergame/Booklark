package com.worldshaper.bookworm.ui.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.worldshaper.bookworm.core.text.Quotes
import com.worldshaper.bookworm.doc.MuBook
import kotlinx.coroutines.delay

/** One place a search found: the page and the words around it. */
internal data class Found(val page: Int, val snippet: String)

/**
 * Searches the whole book for [initial] (or what is typed), page after page, listing what it finds as it goes.
 * Picking a result goes to its page, where the words are marked.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchSheet(mu: MuBook, pages: Int, initial: String, onPick: (Int, String) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf(initial) }
    var running by remember { mutableStateOf(query) }
    val results = remember { mutableStateListOf<Found>() }
    var progress by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(running) {
        results.clear()
        progress = 0f
        val q = running.trim()
        if (q.length < 2) { progress = 1f; return@LaunchedEffect }
        delay(150)
        for (i in 0 until pages) {
            val t = runCatching { mu.text(i, keep = false).text }.getOrNull() ?: continue
            for (r in Quotes.findAll(t, q)) {
                results += Found(i, Quotes.snippet(t, r))
                if (results.size >= 500) break
            }
            progress = (i + 1f) / pages
            if (results.size >= 500) break
        }
        progress = 1f
    }

    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().heightIn(min = 320.dp)) {
            OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                leadingIcon = { Icon(Icons.Outlined.Search, null) }, singleLine = true, placeholder = { Text("Search the book") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { running = query }),
            )
            if (progress < 1f) LinearProgressIndicator({ progress }, Modifier.fillMaxWidth().padding(16.dp))
            else Text(
                when (results.size) { 0 -> "Nothing found"; 1 -> "Found once"; else -> "Found ${results.size}${if (results.size >= 500) "+" else ""} times" },
                Modifier.padding(horizontal = 20.dp, vertical = 10.dp), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LazyColumn(Modifier.fillMaxWidth()) {
                items(results) { f -> FoundRow(f, running.trim()) { onPick(f.page, running.trim()) } }
            }
        }
    }
}

@Composable
private fun FoundRow(f: Found, query: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 10.dp)) {
        Text("${f.page + 1}", Modifier.width(44.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        val hits = Quotes.findAll(f.snippet, query)
        Text(
            buildAnnotatedString {
                var at = 0
                for (h in hits) {
                    append(f.snippet.substring(at, h.first))
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)) { append(f.snippet.substring(h.first, h.last + 1)) }
                    at = h.last + 1
                }
                append(f.snippet.substring(at))
            },
            style = MaterialTheme.typography.bodyMedium, maxLines = 3,
        )
    }
}
