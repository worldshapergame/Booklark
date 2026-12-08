package com.brainiac.booklark.ui.library

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.brainiac.booklark.AppGraph
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.translate.TranslationCatalog
import com.brainiac.booklark.voices.ModelPack
import com.brainiac.booklark.voices.Packs
import com.brainiac.booklark.voices.PiperLicences
import com.brainiac.booklark.voices.PiperVoice
import com.brainiac.booklark.voices.SupertonicText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** Where Supertonic's licence is in the app, to be read before it is downloaded. */
const val SUPERTONIC_LICENCE = "licenses/Supertonic-3-OpenRAIL-M.txt"

/**
 * Voices and models, over the whole screen: the voice models that can be downloaded (Supertonic, and each of Piper's
 * voices), each one's download, and its licence. Supertonic's is shown, with what it may not be used for, before it is
 * downloaded; a Piper voice's licence and credit are a tap away.
 */
@Composable
fun VoicesDialog(graph: AppGraph, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pack = Packs.SUPERTONIC_3
    val models = graph.models
    val state by remember(pack) { models.state(pack) }.collectAsStateWithLifecycle(null)
    val installed by remember { models.installedIds() }.collectAsStateWithLifecycle(emptySet())
    val wifiOnly by graph.settings.modelsWifiOnly.collectAsStateWithLifecycle(true)
    val licence by produceState<String?>(null) {
        value = withContext(Dispatchers.IO) { runCatching { context.assets.open(SUPERTONIC_LICENCE).use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull() }
    }
    fun asset(path: String) = runCatching { context.assets.open(path).use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
    var agreeing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ModelPack?>(null) }
    var reading by remember { mutableStateOf<Pair<String, String?>?>(null) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    // the download's progress is shown in a notification, which needs leave on Android 13 and later
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun download(p: ModelPack) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        models.download(p, wifiOnly)
    }
    fun credit(v: PiperVoice) {
        val p = graph.piper.pack(v)
        scope.launch {
            // the voice's model card, as its makers wrote it, once it is here
            val card = withContext(Dispatchers.IO) {
                runCatching { File(models.dir(p), v.card).takeIf { models.installed(p) }?.readText() }.getOrNull()
            }
            reading = "${p.name}: ${v.licences.map(PiperLicences::short).distinct().joinToString(" and ")}" to
                (models.piper.credit(v) + (card?.let { "\n\nIts model card:\n\n$it" } ?: ""))
        }
    }

    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        val r = reading
        if (r != null) {
            LicenceScreen(r.first, r.second) { reading = null }
        } else {
            VoicesScreen(
                pack, state, wifiOnly, onClose,
                // starting afresh asks for the licence to be agreed to; going on with a stopped download doesn't
                onDownload = { if ((state as? VoiceModels.State.Absent)?.present?.let { it > 0 } == true) download(pack) else agreeing = true },
                onStop = { models.stop(pack) },
                onDelete = { deleting = pack },
                onTime = { graph.scope.launch { graph.time(pack) } },
                onWifiOnly = { on -> scope.launch { graph.settings.setModelsWifiOnly(on); models.rule(on) } },
                onLicence = { reading = "${pack.name}: ${pack.licence}" to licence },
                piper = {
                    PiperSection(
                        models.piper, installed, open, { open = it },
                        state = { v -> remember(v.key) { models.state(graph.piper.pack(v)) }.collectAsStateWithLifecycle(null).value },
                        onDownload = { download(graph.piper.pack(it)) },
                        onStop = { models.stop(graph.piper.pack(it)) },
                        onDelete = { deleting = graph.piper.pack(it) },
                        onTime = { v -> graph.scope.launch { graph.time(graph.piper.pack(v)) } },
                        onCredit = ::credit,
                    )
                },
                ocr = {
                    OcrSection(
                        state = { p -> remember(p.id) { models.state(p) }.collectAsStateWithLifecycle(null).value },
                        onDownload = ::download,
                        onStop = models::stop,
                        onDelete = { deleting = it },
                        onLicence = {
                            scope.launch {
                                reading = "Text recognition: Apache-2.0" to withContext(Dispatchers.IO) { asset(APACHE_LICENCE) }
                            }
                        },
                    )
                },
                translation = {
                    TranslationSection(
                        models.translations, installed, open, { open = it },
                        state = { p -> remember(p.id) { models.state(p) }.collectAsStateWithLifecycle(null).value },
                        onDownload = ::download,
                        onStop = models::stop,
                        onDelete = { deleting = it },
                        onLicence = {
                            scope.launch {
                                reading = "Translation: Mozilla Public License 2.0" to withContext(Dispatchers.IO) { asset(MPL_LICENCE) }
                            }
                        },
                    )
                    val gemini by graph.gemini.state.collectAsStateWithLifecycle()
                    var checking by remember { mutableStateOf(false) }
                    var geminiProblem by remember { mutableStateOf<String?>(null) }
                    GeminiCard(
                        GeminiCardState(gemini.hasKey, gemini.on, gemini.model, gemini.models, checking, geminiProblem),
                        onSave = { key ->
                            checking = true
                            geminiProblem = null
                            scope.launch {
                                try {
                                    graph.gemini.save(key)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    geminiProblem = e.message ?: "The key couldn't be checked"
                                } finally {
                                    checking = false
                                }
                            }
                        },
                        onModel = { graph.gemini.setModel(it) },
                        onOn = { graph.gemini.setOn(it) },
                        onForget = { geminiProblem = null; graph.gemini.forget() },
                    )
                },
            )
        }
        if (agreeing) LicenceAgreement(pack, licence, onRead = { agreeing = false; reading = "${pack.name}: ${pack.licence}" to licence },
            onAgree = { agreeing = false; download(pack) }, onCancel = { agreeing = false })
        deleting?.let { p ->
            AlertDialog(
                onDismissRequest = { deleting = null },
                confirmButton = { TextButton({ deleting = null; scope.launch { models.delete(p) } }) { Text("Delete") } },
                dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } },
                title = { Text("Delete ${p.name}?") },
                text = {
                    val what = when {
                        p == pack -> "Its voices go"
                        p.id.startsWith(TranslationCatalog.PACK_PREFIX) -> "Books it translated stay as they are, but no more can be"
                        !models.speaks(p) -> "Pages that are pictures can't be read aloud without it"
                        else -> "The voice goes"
                    }
                    Text("$what, and ${size(p.size)} are freed. It can be downloaded again.")
                },
            )
        }
    }
}

/** The voice models: each with what it is, its download or how it runs here, and its licence. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoicesScreen(
    pack: ModelPack,
    state: VoiceModels.State?,
    wifiOnly: Boolean,
    onClose: () -> Unit,
    onDownload: () -> Unit = {},
    onStop: () -> Unit = {},
    onDelete: () -> Unit = {},
    onTime: () -> Unit = {},
    onWifiOnly: (Boolean) -> Unit = {},
    onLicence: () -> Unit = {},
    piper: @Composable () -> Unit = {},
    ocr: @Composable () -> Unit = {},
    translation: @Composable () -> Unit = {},
) {
    Scaffold(
        topBar = { TopAppBar(title = { Text("Voices and models") }, navigationIcon = { IconButton(onClose) { Icon(Icons.Default.Close, "Close") } }) },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "Voices that speak on this phone, with no connection, once downloaded. Booklark reads with them rather than " +
                    "the phone's own voices, in the languages they speak.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Download over Wi-Fi only", style = MaterialTheme.typography.bodyLarge)
                    Text("Voices are tens or hundreds of megabytes: mobile data can cost", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(wifiOnly, onWifiOnly)
            }
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(pack.name, style = MaterialTheme.typography.titleLarge)
                    Text("By Supertone · ${size(pack.size)} · ${pack.licence} licence", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Natural voices, five women's and five men's, each speaking ${SupertonicText.LANGUAGES.size} languages:",
                        style = MaterialTheme.typography.bodyMedium)
                    Text(languageNames(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ModelState(pack, state, onDownload, onStop, onDelete, onTime)
                    TextButton(onLicence) { Text("Licence and use restrictions") }
                }
            }
            piper()
            ocr()
            translation()
            Text(
                "A download goes on with Booklark closed, and picks up where it stopped. Once downloaded, a voice is tried " +
                    "on this phone: it is used only if it speaks faster than you listen.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun ModelState(pack: ModelPack, state: VoiceModels.State?, onDownload: () -> Unit, onStop: () -> Unit, onDelete: () -> Unit, onTime: () -> Unit) {
    val total = pack.download
    @Composable fun progress(done: Long) = LinearProgressIndicator({ (done.toFloat() / total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(top = 4.dp))
    @Composable fun note(text: String, error: Boolean = false) = Text(text, style = MaterialTheme.typography.bodyMedium,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
    @Composable fun buttons(content: @Composable () -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { content() }
    when (state) {
        null -> LinearProgressIndicator(Modifier.fillMaxWidth())
        is VoiceModels.State.Absent -> if (state.present > 0) {
            progress(state.present)
            note("Stopped at ${size(state.present)} of ${size(total)}")
            buttons { Button(onDownload) { Text("Go on") }; TextButton(onDelete) { Text("Delete") } }
        } else {
            buttons { Button(onDownload) { Text("Download (${size(total)})") } }
        }
        is VoiceModels.State.Waiting -> {
            progress(state.present)
            note(when {
                state.again -> "The connection was lost: trying again soon"
                state.wifi -> "Waiting for Wi-Fi"
                else -> "Waiting for a connection"
            })
            buttons { OutlinedButton(onStop) { Text("Stop") } }
        }
        is VoiceModels.State.Fetching -> {
            progress(state.done)
            note("Downloading: ${size(state.done)} of ${size(state.total)}")
            buttons { OutlinedButton(onStop) { Text("Stop") } }
        }
        VoiceModels.State.Timing -> {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
            note("Trying it on this phone…")
        }
        is VoiceModels.State.Ready -> {
            val s = state.speed
            when {
                s == null -> note("Downloaded. It hasn't been tried on this phone yet.")
                s.withFour <= 0.0 -> note("It can't run on this phone: there isn't enough memory. The phone's own voices are used.", error = true)
                !s.usable -> note("Too slow on this phone: it speaks %.1f times as fast as you listen, at best. The phone's own voices are used.".format(s.withFour), error = true)
                s.steps(1f) == 8 -> note("Ready. On this phone it speaks %.1f times as fast as you listen.".format(s.withEight))
                else -> note("Ready, with a quicker, slightly rougher method: on this phone it speaks %.1f times as fast as you listen.".format(s.withFour))
            }
            buttons {
                OutlinedButton(onTime) { Text(if (s == null) "Test its speed" else "Test its speed again") }
                TextButton(onDelete) { Text("Delete") }
            }
        }
        is VoiceModels.State.Failed -> {
            if (state.present > 0) progress(state.present)
            note(state.message, error = true)
            buttons {
                Button(onDownload) { Text("Try again") }
                if (state.present > 0) TextButton(onDelete) { Text("Delete") }
            }
        }
    }
}

/** The languages Supertonic speaks, by name, in alphabetical order. */
private fun languageNames(): String = SupertonicText.LANGUAGES
    .map { Locale.forLanguageTag(it).getDisplayLanguage(Locale.getDefault()).replaceFirstChar { c -> c.titlecase() } }
    .sorted().joinToString(", ")

/** What the licence says the model may not be used for: its Attachment A, one item each. */
internal fun useRestrictions(licence: String): List<String> {
    val from = licence.indexOf("You agree not to use")
    if (from < 0) return emptyList()
    val items = ArrayList<StringBuilder>()
    for (line in licence.substring(from).lines().drop(1)) {
        val t = line.trim()
        if (t.isEmpty()) continue
        if (Regex("^\\([a-z]\\)").containsMatchIn(t)) items += StringBuilder(t) else items.lastOrNull()?.append(' ')?.append(t)
    }
    return items.map { it.toString() }
}

/** Shown before a model is downloaded: its licence, and what it may not be used for. */
@Composable
fun LicenceAgreement(pack: ModelPack, licence: String?, onRead: () -> Unit, onAgree: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        confirmButton = { TextButton(onAgree, enabled = licence != null) { Text("Agree and download") } },
        dismissButton = { TextButton(onCancel) { Text("Cancel") } },
        title = { Text("${pack.name}'s licence") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Supertone shares ${pack.name} under the ${pack.licence} licence. It may be used freely, for anything but " +
                        "what the licence forbids. By downloading it you agree not to use it, or speech made with it:",
                    style = MaterialTheme.typography.bodyMedium,
                )
                for (item in useRestrictions(licence.orEmpty())) Text(item, style = MaterialTheme.typography.bodySmall)
                Text(
                    "Speech you share, such as a recording, should say that it was made by a computer voice. " +
                        "The model comes with no warranty. Downloading it fetches ${size(pack.size)} from huggingface.co.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onRead) { Text("Read the whole licence") }
            }
        },
    )
}

/** A licence's text over the whole screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicenceScreen(title: String, text: String?, onBack: () -> Unit) {
    Scaffold(
        topBar = { TopAppBar(title = { Text(title) }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } }) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Text(text?.let(::reflow) ?: "", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Sizes as people read them: "401 MB". */
internal fun size(bytes: Long): String = when {
    bytes >= 1_000_000 -> "%d MB".format(bytes / 1_000_000)
    bytes >= 1_000 -> "%d kB".format(bytes / 1_000)
    else -> "$bytes bytes"
}
