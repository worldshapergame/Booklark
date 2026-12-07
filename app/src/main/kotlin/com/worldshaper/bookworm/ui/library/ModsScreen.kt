package com.worldshaper.bookworm.ui.library

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.worldshaper.bookworm.AppGraph
import com.worldshaper.bookworm.mods.Manifest
import com.worldshaper.bookworm.mods.ModException
import com.worldshaper.bookworm.mods.ModPackage
import com.worldshaper.bookworm.mods.ModSetting
import com.worldshaper.bookworm.mods.Mods
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import java.util.Locale

/**
 * Mods, over the whole screen: the ones added, adding one from a file (or the one given as [incoming], from "Open
 * with"), and each one's page. Nothing is added before the person has seen what it is and where it may connect.
 */
@Composable
fun ModsDialog(graph: AppGraph, incoming: Uri? = null, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mods = graph.mods
    val entries by mods.entries.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf<ModPackage?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var page by rememberSaveable { mutableStateOf<String?>(null) }

    fun read(uri: Uri) = scope.launch {
        try {
            val stream = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri) } ?: throw ModException("The file can't be opened")
            adding = stream.use { mods.open(it) }
        } catch (e: ModException) {
            problem = e.message
        } catch (e: Exception) {
            problem = "The file can't be read: ${e.message}"
        }
    }
    LaunchedEffect(incoming) { incoming?.let(::read) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(::read) }

    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        val open = entries.firstOrNull { it.id == page }
        if (open == null) {
            ModsScreen(entries, onClose = onClose, onAdd = { pick.launch(arrayOf("*/*")) }, onOpen = { page = it },
                onEnabled = { id, on -> scope.launch { mods.setEnabled(id, on) } })
        } else {
            val log by produceState("", open.id, entries) { value = withContext(Dispatchers.IO) { mods.log(open.id) } }
            ModPage(
                open, log, onBack = { page = null },
                onEnabled = { on -> scope.launch { mods.setEnabled(open.id, on) } },
                onSetting = { key, value -> scope.launch { mods.set(open.id, key, value) } },
                onClearLog = { scope.launch { withContext(Dispatchers.IO) { mods.clearLog(open.id) }; page = null; page = open.id } },
                onRemove = { scope.launch { mods.remove(open.id); page = null } },
            )
        }
        adding?.let { pkg ->
            AddModDialog(pkg.manifest, mods.installed(pkg), onAdd = {
                adding = null
                scope.launch {
                    try { mods.install(pkg); page = pkg.manifest.id } catch (e: ModException) { problem = e.message }
                }
            }, onCancel = { adding = null })
        }
        problem?.let { p ->
            AlertDialog(
                onDismissRequest = { problem = null },
                confirmButton = { TextButton({ problem = null }) { Text("OK") } },
                title = { Text("That mod can't be added") },
                text = { Text(p) },
            )
        }
    }
}

/** The mods added: each with its switch, and a button to add another. */
@Composable
fun ModsScreen(
    entries: List<Mods.Entry>,
    onClose: () -> Unit,
    onAdd: () -> Unit,
    onOpen: (String) -> Unit,
    onEnabled: (String, Boolean) -> Unit,
) {
    Scaffold(
        topBar = { TopAppBar(title = { Text("Mods") }, navigationIcon = { IconButton(onClose) { Icon(Icons.Default.Close, "Close") } }) },
        floatingActionButton = { ExtendedFloatingActionButton(text = { Text("Add a mod") }, icon = { Icon(Icons.Default.Add, null) }, onClick = onAdd) },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
            item {
                Text(
                    "Mods add to Bookworm what it doesn't have of its own: voices for now, more kinds of things later. " +
                        "A mod is a .bwmod file: add it from your files, or open it with Bookworm.",
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (entries.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.Extension, null, Modifier.padding(bottom = 8.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("No mods yet", style = MaterialTheme.typography.titleMedium)
                }
            }
            items(entries, key = { it.id }) { e ->
                ListItem(
                    headlineContent = { Text(e.manifest.name) },
                    supportingContent = {
                        Column {
                            Text(summary(e), style = MaterialTheme.typography.bodySmall)
                            e.problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, maxLines = 2) }
                        }
                    },
                    leadingContent = { Icon(if (e.voices) Icons.Outlined.RecordVoiceOver else Icons.Outlined.Extension, null) },
                    trailingContent = { Switch(e.enabled, { onEnabled(e.id, it) }) },
                    modifier = Modifier.clickable { onOpen(e.id) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
        }
    }
}

private fun summary(e: Mods.Entry): String = listOfNotNull(
    "version ${e.manifest.version}",
    if (e.voices) "voices" else null,
    if (e.manifest.hosts.isEmpty()) "no internet" else "connects to ${e.manifest.hosts.joinToString(", ")}",
).joinToString(" · ")

/** A mod's page: what it is, its switch, where it connects, its settings, what it logged, and taking it away. */
@Composable
fun ModPage(
    e: Mods.Entry,
    log: String,
    onBack: () -> Unit,
    onEnabled: (Boolean) -> Unit,
    onSetting: (String, JsonPrimitive) -> Unit,
    onClearLog: () -> Unit,
    onRemove: () -> Unit,
) {
    var removing by remember { mutableStateOf(false) }
    Scaffold(
        topBar = { TopAppBar(title = { Text(e.manifest.name) }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } }) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                listOfNotNull("Version ${e.manifest.version}", e.manifest.author.ifBlank { null }?.let { "by $it" }).joinToString(" "),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (e.manifest.description.isNotBlank()) Text(e.manifest.description, style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth().clickable { onEnabled(!e.enabled) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("On", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Switch(e.enabled, onEnabled)
            }
            e.problem?.let { p ->
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
                    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.WarningAmber, null, tint = MaterialTheme.colorScheme.onErrorContainer)
                        Text(p, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Heading("Internet")
            Hosts(e.manifest.hosts)
            if (e.manifest.settings.isNotEmpty()) {
                Heading("Settings")
                for (s in e.manifest.settings) SettingRow(s, e.setting(s.key) ?: s.fallback) { onSetting(s.key, it) }
            }
            Heading("Log")
            if (log.isBlank()) Text("Nothing yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
                    Text(log.takeLast(4000), Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
                TextButton(onClearLog) { Text("Clear the log") }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            OutlinedButton({ removing = true }) { Text("Remove this mod") }
        }
    }
    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text("Remove ${e.manifest.name}?") },
        text = { Text("Its settings and what it kept go too.") },
        confirmButton = { TextButton({ removing = false; onRemove() }) { Text("Remove") } },
        dismissButton = { TextButton({ removing = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Heading(text: String) {
    Text(text, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

/** Where a mod may connect, or that it can't. */
@Composable
private fun Hosts(hosts: List<String>, new: Set<String> = emptySet()) {
    if (hosts.isEmpty()) {
        Text("It doesn't use the internet.", style = MaterialTheme.typography.bodyMedium)
        return
    }
    for (h in hosts) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Outlined.Public, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(if (h.startsWith("*.")) "${h.removePrefix("*.")} and any address under it" else h, style = MaterialTheme.typography.bodyMedium)
        if (h in new) Text("new", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
    }
}

/** One of a mod's settings: a switch, or a row that opens an editor (text, a number, a choice). */
@Composable
private fun SettingRow(s: ModSetting, value: JsonPrimitive, onChange: (JsonPrimitive) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    if (s.type == ModSetting.SWITCH) {
        val on = value.booleanOrNull ?: false
        Row(Modifier.fillMaxWidth().clickable { onChange(JsonPrimitive(!on)) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.label, style = MaterialTheme.typography.bodyLarge)
                s.help?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Switch(on, { onChange(JsonPrimitive(it)) })
        }
        return
    }
    val shown = if (s.type == ModSetting.NUMBER) number(value) else value.content
    Box {
        Column(Modifier.fillMaxWidth().clickable { if (s.type == ModSetting.CHOICE) choosing = true else editing = true }.padding(vertical = 4.dp)) {
            Text(s.label, style = MaterialTheme.typography.bodyLarge)
            Text(shown.ifEmpty { "(empty)" } + if (value == s.fallback) " (as the mod comes)" else "",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(choosing, { choosing = false }) {
            for (o in s.options) DropdownMenuItem({ Text(o) }, { choosing = false; onChange(JsonPrimitive(o)) })
        }
    }
    if (editing) {
        var text by remember { mutableStateOf(shown) }
        val candidate: JsonPrimitive? = if (s.type == ModSetting.NUMBER) text.trim().toDoubleOrNull()?.let(::JsonPrimitive) else JsonPrimitive(text.trim())
        val ok = candidate != null && s.accepts(candidate)
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(s.label) },
            text = {
                Column {
                    s.help?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    OutlinedTextField(
                        text, { text = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, isError = !ok,
                        keyboardOptions = KeyboardOptions(keyboardType = if (s.type == ModSetting.NUMBER) KeyboardType.Decimal else KeyboardType.Text),
                        supportingText = { if (!ok) Text(if (s.type == ModSetting.NUMBER) range(s) else "That isn't a value this setting takes") },
                    )
                }
            },
            confirmButton = { TextButton({ candidate?.let(onChange); editing = false }, enabled = ok) { Text("Save") } },
            dismissButton = {
                Row {
                    TextButton({ onChange(s.fallback); editing = false }) { Text("As it comes") }
                    TextButton({ editing = false }) { Text("Cancel") }
                }
            },
        )
    }
}

private fun number(v: JsonPrimitive): String {
    val d = v.doubleOrNull ?: return v.content
    return if (d == Math.floor(d) && Math.abs(d) < 1e15) d.toLong().toString() else d.toString()
}

private fun range(s: ModSetting): String = when {
    s.min != null && s.max != null -> String.format(Locale.ROOT, "A number from %s to %s", number(JsonPrimitive(s.min)), number(JsonPrimitive(s.max)))
    s.min != null -> "A number of at least ${number(JsonPrimitive(s.min))}"
    s.max != null -> "A number of at most ${number(JsonPrimitive(s.max))}"
    else -> "A number"
}

/**
 * Before a mod is added: what it is, who made it, and where it may connect, for the person to decide. [replacing] is
 * the version already added, which this one would replace.
 */
@Composable
fun AddModDialog(m: Manifest, replacing: Mods.Entry?, onAdd: () -> Unit, onCancel: () -> Unit) {
    val newHosts = if (replacing == null) emptySet() else m.hosts.toSet() - replacing.manifest.hosts.toSet()
    AlertDialog(
        onDismissRequest = onCancel,
        icon = { Icon(Icons.Outlined.Extension, null) },
        title = { Text(if (replacing == null) "Add ${m.name}?" else "Update ${m.name}?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(listOfNotNull("Version ${m.version}", m.author.ifBlank { null }?.let { "by $it" }).joinToString(" "),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (m.description.isNotBlank()) Text(m.description, style = MaterialTheme.typography.bodyMedium)
                Text(if (m.hosts.isEmpty()) "Internet" else "It will be able to connect to", style = MaterialTheme.typography.titleSmall)
                Hosts(m.hosts, newHosts)
                if (m.hosts.isNotEmpty()) Text(
                    "Only to these. What it works on goes there: for voices, the text being read aloud.",
                    style = MaterialTheme.typography.bodySmall,
                )
                replacing?.let { Text("It replaces version ${it.manifest.version}; its settings and what it kept stay.", style = MaterialTheme.typography.bodySmall) }
                Text(
                    "Mods are made by other people, not by Bookworm. Add only mods from someone you trust.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onAdd) { Text(if (replacing == null) "Add" else "Update") } },
        dismissButton = { TextButton(onCancel) { Text("Cancel") } },
    )
}
