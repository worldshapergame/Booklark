package com.brainiac.booklark.ui.library

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.brainiac.booklark.translate.TranslationCatalog
import com.brainiac.booklark.voices.PiperCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Something in the app that isn't its own code, and its licence. [text] is the licence's text in the assets, or [inline]
 * the text itself.
 */
@Immutable
data class Credit(
    val name: String, val version: String, val licence: String, val text: String?, val url: String?, val note: String? = null,
    val inline: String? = null,
)

/** What the About screen shows: the app's version, the commit its source code is at, and everything it is built with. */
@Immutable
data class AboutInfo(val version: String, val commit: String, val credits: List<Credit>, val notices: String) {
    /** The source code of exactly this copy of the app. */
    val sourceUrl: String get() = if (commit.length >= 7 && commit.all { it.isLetterOrDigit() }) "$REPOSITORY/tree/$commit" else REPOSITORY

    companion object {
        const val REPOSITORY = "https://github.com/worldshapergame/Booklark"
        const val PUBLISHER = "Brainiac"
        const val LICENCE = "GNU AGPL 3.0 or later"
        const val LICENCE_TEXT = "licenses/AGPL-3.0-or-later.txt"
        const val GPL_TEXT = "licenses/GPL-3.0-or-later.txt"

        /** Read from the assets the build makes (see app/build.gradle.kts: licensee and AboutAssets). */
        fun load(context: Context): AboutInfo {
            val assets = context.assets
            fun read(path: String): String? = runCatching { assets.open(path).use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
            val texts = assets.list("licenses").orEmpty().toSet()
            fun textFor(id: String) = "$id.txt".takeIf { it in texts }?.let { "licenses/$it" }
            val json = Json { ignoreUnknownKeys = true }
            val credits = ArrayList<Credit>()
            read("about/native.json")?.let { json.parseToJsonElement(it) as? JsonArray }?.forEach { e ->
                val o = e.jsonObject
                credits += Credit(o.str("name") ?: return@forEach, o.str("version").orEmpty(), o.str("spdx").orEmpty(),
                    o.str("text"), o.str("url"), o.str("note"))
            }
            read("app/cash/licensee/artifacts.json")?.let { json.parseToJsonElement(it) as? JsonArray }?.forEach { e ->
                val o = e.jsonObject
                val ids = o["spdxLicenses"]?.jsonArray.orEmpty().mapNotNull { it.jsonObject.str("identifier") }
                val unknown = o["unknownLicenses"]?.jsonArray.orEmpty().map { it.jsonObject }
                // MuPDF names its licence by address only
                val agpl = unknown.any { it.str("url").orEmpty().contains("agpl", ignoreCase = true) }
                // LuaJ names "MIT License" by address only
                val mit = unknown.any { it.str("name").orEmpty().startsWith("MIT", ignoreCase = true) }
                val licence = when {
                    ids.isNotEmpty() -> ids.joinToString(" or ")
                    agpl -> "AGPL-3.0"
                    mit -> "MIT"
                    else -> unknown.firstNotNullOfOrNull { it.str("name") } ?: "see its website"
                }
                // a library's own licence text (with its copyright) when the app carries one, else the licence's
                val text = o.str("artifactId")?.let(::textFor) ?: ids.firstNotNullOfOrNull { textFor(it) }
                    ?: if (agpl) LICENCE_TEXT else if (mit) textFor("MIT") else null
                val name = o.str("name")?.takeIf { it.isNotBlank() && it != "null" } ?: o.str("artifactId") ?: return@forEach
                credits += Credit(name, o.str("version").orEmpty(), licence, text,
                    o["scm"]?.jsonObject?.str("url") ?: unknown.firstNotNullOfOrNull { it.str("url") })
            }
            // the voices downloaded when chosen, and the code ours follows to run them
            credits += Credit("Supertonic 3 voices, by Supertone", "724fb5a", "OpenRAIL-M", SUPERTONIC_LICENCE,
                "https://huggingface.co/Supertone/supertonic-3", note = "downloaded only when you choose to")
            credits += Credit("Supertonic reference code, by Supertone", "", "MIT", "licenses/supertonic-code.txt",
                "https://github.com/supertone-inc/supertonic", note = "how the voices are run")
            credits += Credit("Piper, by the Open Home Foundation", "1.9.0", "GPL-3.0-or-later", GPL_TEXT,
                "https://github.com/OHF-Voice/piper1-gpl", note = "how its voices are run, rewritten in Kotlin")
            val piper = PiperCatalog.BUILT_IN
            credits += Credit("Piper voices, by their makers", piper.revision.take(7), "each its own", null,
                "https://huggingface.co/rhasspy/piper-voices", note = "downloaded only when you choose to",
                inline = "Each Piper voice is shared by its makers under the licence named below, and was trained on the " +
                    "data named. Those downloaded come with their model cards.\n\n" + piper.credits())
            // the text recognition models (and page flattening, for scans), downloaded when a book's pages are pictures,
            // and the code ours follows
            credits += Credit("PaddleOCR text recognition models, by PaddlePaddle", "PP-OCRv6, PP-OCRv5, UVDoc", "Apache-2.0",
                textFor("Apache-2.0"), "https://huggingface.co/PaddlePaddle", note = "downloaded only when you choose to")
            credits += Credit("PaddleOCR, by PaddlePaddle", "", "Apache-2.0", textFor("Apache-2.0"),
                "https://github.com/PaddlePaddle/PaddleOCR", note = "how its models are run, rewritten in Kotlin")
            // the translation models, downloaded for the languages wanted (the translator itself is in the native list)
            credits += Credit("Firefox Translations models, by Mozilla", TranslationCatalog.BUILT_IN.generated.take(10), "MPL-2.0",
                textFor("MPL-2.0"), "https://github.com/mozilla/firefox-translations-models", note = "downloaded only when you choose to")
            // the picture models, in the app (ncnn, which runs them, is in the native list)
            credits += Credit("Real-ESRGAN models, by Xintao Wang", "v0.2.5.0", "BSD-3-Clause", textFor("real-esrgan"),
                "https://github.com/xinntao/Real-ESRGAN", note = "realesr-animevideov3 and realesr-general-x4v3, for making pictures larger")
            val commit = read("about/build.json")?.let { json.parseToJsonElement(it).jsonObject.str("commit") } ?: "unknown"
            val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
            return AboutInfo(version, commit, credits.sortedBy { it.name.lowercase() }, read("about/notices.txt").orEmpty().trim())
        }

        private fun JsonObject.str(key: String): String? = runCatching { this[key]?.jsonPrimitive?.content }.getOrNull()
    }
}

/** The About screen, over the library: loads what it shows from the app's assets. */
@Composable
fun AboutDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val info by produceState<AboutInfo?>(null) { value = withContext(Dispatchers.IO) { AboutInfo.load(context) } }
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        AboutScreen(info, onClose)
    }
}

/** A licence's text, read from the assets ([path]) or given ([inline]): with neither, only where to find it. */
private data class Reading(val title: String, val path: String?, val url: String?, val inline: String? = null)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(info: AboutInfo?, onClose: () -> Unit) {
    var reading by remember { mutableStateOf<Reading?>(null) }
    val uri = LocalUriHandler.current
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(reading?.title ?: "About Booklark") },
                navigationIcon = {
                    if (reading != null) IconButton({ reading = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    else IconButton(onClose) { Icon(Icons.Default.Close, "Close") }
                },
            )
        },
    ) { pad ->
        val r = reading
        when {
            info == null -> Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            r != null -> LicenceText(r, Modifier.padding(pad)) { url -> runCatching { uri.openUri(url) } }
            else -> LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                item {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Booklark", style = MaterialTheme.typography.headlineMedium)
                        Text("Published by ${AboutInfo.PUBLISHER}", style = MaterialTheme.typography.titleSmall)
                        Text("Version ${info.version} · built from ${info.commit.take(10)}", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            "Booklark is free software: you may use it, study and change its source code, and share it, " +
                                "under the GNU Affero General Public License, version 3 or (at your choice) any later version. " +
                                "It comes with no warranty.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton({ runCatching { uri.openUri(info.sourceUrl) } }) { Text("Source code") }
                            OutlinedButton({ reading = Reading(AboutInfo.LICENCE, AboutInfo.LICENCE_TEXT, null) }) { Text("Licence") }
                        }
                        Text("The source code link leads to exactly the version you have.", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider(Modifier.padding(top = 8.dp))
                    Text("Built with", Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary)
                }
                items(info.credits, key = { it.name + it.version }) { c ->
                    ListItem(
                        headlineContent = { Text(c.name) },
                        supportingContent = { Text(listOfNotNull(c.version.ifEmpty { null }, c.licence, c.note).joinToString(" · ")) },
                        modifier = Modifier.clickable { reading = Reading("${c.name}: ${c.licence}", c.text, c.url, c.inline) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                }
                if (info.notices.isNotEmpty()) item {
                    HorizontalDivider(Modifier.padding(top = 8.dp))
                    Text("Notices", Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary)
                    Text(info.notices, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun LicenceText(r: Reading, modifier: Modifier, open: (String) -> Unit) {
    val context = LocalContext.current
    val text by produceState(r.inline, r) {
        r.path?.let { p -> value = withContext(Dispatchers.IO) { runCatching { context.assets.open(p).use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull() } }
    }
    // a paragraph at a time: some notices run to hundreds of pages
    val paragraphs = remember(text) { text?.let { reflow(it).split("\n\n") }.orEmpty() }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        r.url?.let { url -> item { OutlinedButton({ open(url) }) { Text("Website") } } }
        if (text == null && r.path == null && r.inline == null) item { Text("Its licence is on its website.", style = MaterialTheme.typography.bodyMedium) }
        items(paragraphs) { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
}

/**
 * Licence texts come with their lines broken for 80-column terminals: joined into paragraphs for a phone's width,
 * each item of a list ("(a) …", "1. …", "- …") on a line of its own.
 */
internal fun reflow(text: String): String =
    text.replace("\r\n", "\n").split(Regex("\n[ \t]*\n")).map { p ->
        val out = StringBuilder()
        for (line in p.lines().map { it.trim() }.filter { it.isNotEmpty() }) {
            if (out.isNotEmpty()) out.append(if (LIST_ITEM.containsMatchIn(line)) '\n' else ' ')
            out.append(line)
        }
        out.toString()
    }.filter { it.isNotEmpty() }.joinToString("\n\n")

private val LIST_ITEM = Regex("^(\\(?[a-z0-9]{1,3}[).]|[-*•])\\s")
