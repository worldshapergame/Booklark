package com.worldshaper.bookworm.ui.reader

import android.content.Intent
import android.net.Uri
import android.text.Html
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Looking things up online: Wiktionary for words, Wikipedia for names and things. */
object Lookups {
    /** One sense of a word. */
    data class Sense(val partOfSpeech: String, val definition: String, val example: String?)

    data class Article(val title: String, val description: String?, val extract: String, val url: String?)

    private const val AGENT = "Bookworm/1.0 (Android e-book reader)"

    private suspend fun get(url: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val c = URL(url).openConnection() as HttpURLConnection
            c.setRequestProperty("User-Agent", AGENT)
            c.setRequestProperty("Accept", "application/json")
            c.connectTimeout = 8000
            c.readTimeout = 8000
            try { if (c.responseCode == 200) c.inputStream.bufferedReader().readText() else null } finally { c.disconnect() }
        }.getOrNull()
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun plain(html: String) = Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT).toString().trim()

    /** What [word] means, in the book's [language] first. Null when it couldn't be looked up (offline). */
    suspend fun define(word: String, language: String): List<Sense>? {
        val w = word.trim().trim { !it.isLetterOrDigit() }
        if (w.isEmpty()) return emptyList()
        // English Wiktionary describes words of every language, grouped by language code
        val body = get("https://en.wiktionary.org/api/rest_v1/page/definition/${enc(w)}")
            ?: get("https://en.wiktionary.org/api/rest_v1/page/definition/${enc(w.lowercase())}")
            ?: return null
        val json = JSONObject(body)
        val keys = json.keys().asSequence().toList()
        val order = listOf(language) + keys.filter { it != language }
        val out = ArrayList<Sense>()
        for (k in order) {
            val entries = json.optJSONArray(k) ?: continue
            for (i in 0 until entries.length()) {
                val e = entries.getJSONObject(i)
                val pos = e.optString("partOfSpeech") + if (k != language) " · ${e.optString("language")}" else ""
                val defs = e.optJSONArray("definitions") ?: continue
                for (j in 0 until defs.length()) {
                    val d = defs.getJSONObject(j)
                    val text = plain(d.optString("definition"))
                    if (text.isEmpty()) continue
                    val ex = d.optJSONArray("examples")?.takeIf { it.length() > 0 }?.optString(0)?.let { plain(it) }
                    out += Sense(pos, text, ex)
                }
            }
            if (out.size >= 12) break
        }
        return out
    }

    /** The opening of the Wikipedia article on [title], in the book's [language]. Null when offline. */
    suspend fun wikipedia(title: String, language: String): Article? {
        val t = title.trim().replace('\n', ' ')
        val body = get("https://$language.wikipedia.org/api/rest_v1/page/summary/${enc(t)}")
            ?: get("https://$language.wikipedia.org/api/rest_v1/page/summary/${enc(t.replaceFirstChar { it.uppercase() })}")
            ?: return null
        val json = JSONObject(body)
        return Article(
            json.optString("title", t), json.optString("description").takeIf { it.isNotBlank() }, json.optString("extract"),
            json.optJSONObject("content_urls")?.optJSONObject("mobile")?.optString("page"),
        )
    }
}

enum class LookupKind { DICTIONARY, WIKIPEDIA }

/** The meaning of a word, or the Wikipedia summary of a passage, with a way out to other apps. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LookupSheet(kind: LookupKind, text: String, language: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    ModalBottomSheet(onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().heightIn(min = 200.dp).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp)) {
            when (kind) {
                LookupKind.DICTIONARY -> {
                    val senses by produceState<Result<List<Lookups.Sense>?>?>(null, text) { value = runCatching { Lookups.define(text, language) } }
                    Text(text.trim(), style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Serif)
                    Spacer(Modifier.height(8.dp))
                    val r = senses
                    when {
                        r == null -> CircularProgressIndicator(Modifier.padding(24.dp))
                        r.getOrNull() == null -> Text("Couldn't reach Wiktionary. A dictionary app on the phone can look it up.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        r.getOrNull()!!.isEmpty() -> Text("No definition found.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else -> {
                            var last: String? = null
                            var n = 0
                            for (s in r.getOrNull()!!) {
                                if (s.partOfSpeech != last) {
                                    last = s.partOfSpeech; n = 0
                                    Text(s.partOfSpeech, Modifier.padding(top = 10.dp, bottom = 2.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                }
                                n++
                                Text("$n. ${s.definition}", Modifier.padding(vertical = 2.dp), style = MaterialTheme.typography.bodyMedium)
                                if (s.example != null) Text(s.example, Modifier.padding(start = 16.dp, bottom = 4.dp), fontStyle = FontStyle.Italic,
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Row {
                        TextButton({ Sharing.processText(context, text) }) { Text("Other dictionaries…") }
                        TextButton({ open(context, "https://en.wiktionary.org/wiki/${Uri.encode(text.trim())}") }) { Text("Wiktionary") }
                    }
                }
                LookupKind.WIKIPEDIA -> {
                    val article by produceState<Result<Lookups.Article?>?>(null, text) { value = runCatching { Lookups.wikipedia(text, language) } }
                    val r = article
                    when {
                        r == null -> CircularProgressIndicator(Modifier.padding(24.dp))
                        r.getOrNull() == null -> Text("Nothing on Wikipedia for “${text.trim()}”, or it couldn't be reached.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else -> {
                            val a = r.getOrNull()!!
                            Text(a.title, style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Serif)
                            if (a.description != null) Text(a.description, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.height(10.dp))
                            Text(a.extract, style = MaterialTheme.typography.bodyMedium)
                            if (a.url != null) TextButton({ open(context, a.url) }) { Text("Read the whole article") }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

private fun open(context: android.content.Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
