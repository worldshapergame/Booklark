package com.brainiac.booklark.ui.update

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.brainiac.booklark.BuildConfig
import com.brainiac.booklark.update.UpdateState
import com.brainiac.booklark.update.Updates

/** Updates from GitHub, over the whole screen: where it has got, the token, and how it goes about it. */
@Composable
fun UpdatesDialog(updates: Updates, onClose: () -> Unit) {
    val context = LocalContext.current
    val state by updates.state.collectAsStateWithLifecycle()
    val hasToken by updates.hasToken.collectAsStateWithLifecycle()
    val auto by updates.auto.collectAsStateWithLifecycle()
    val wifiOnly by updates.wifiOnly.collectAsStateWithLifecycle()
    fun allowed() = context.packageManager.canRequestPackageInstalls()
    var canInstall by remember { mutableStateOf(allowed()) }
    // back from Android's settings, where the leave to install may have been given
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { canInstall = allowed() }
    LaunchedEffect(hasToken) {
        if (hasToken && (state is UpdateState.Idle || state is UpdateState.UpToDate)) updates.checkSoon()
    }
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        UpdatesScreen(
            state, updates.version, hasToken, auto, wifiOnly, canInstall,
            onToken = { t -> updates.setToken(t); if (t != null) updates.checkSoon() },
            onCheck = { updates.checkSoon() },
            onDownload = { updates.checkSoon(Updates.Download.NOW) },
            onInstall = updates::install,
            onAllow = {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                }
            },
            onAuto = updates::setAuto, onWifiOnly = updates::setWifiOnly,
            onNewToken = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updates.NEW_TOKEN))) } },
            onClose = onClose,
        )
    }
}

/** The screen's face. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdatesScreen(
    state: UpdateState, version: String, hasToken: Boolean, auto: Boolean, wifiOnly: Boolean, canInstall: Boolean,
    onToken: (String?) -> Unit, onCheck: () -> Unit, onDownload: () -> Unit, onInstall: () -> Unit, onAllow: () -> Unit,
    onAuto: (Boolean) -> Unit, onWifiOnly: (Boolean) -> Unit, onNewToken: () -> Unit, onClose: () -> Unit,
) {
    Scaffold(
        topBar = { TopAppBar(title = { Text("Updates") }, navigationIcon = { IconButton(onClose) { Icon(Icons.Default.Close, "Close") } }) },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp, 8.dp, 16.dp, 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                "This copy is version $version, built on GitHub. It updates itself from the newest build there, made each " +
                    "time the code changes.",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (hasToken) {
                Status(state, onCheck, onDownload, onInstall, auto)
                if (!canInstall) Note(
                    "Booklark needs your leave to install its updates. Android asks once.",
                    "Allow", onAllow,
                )
                Toggle("Update by itself", "Looks every few hours, downloads the new version, and installs it when you aren't using Booklark", auto, onAuto)
                Toggle("Download over Wi-Fi only", "Each version is about 140 MB", wifiOnly, onWifiOnly)
            }
            Token(hasToken, onToken, onNewToken)
        }
    }
}

@Composable
private fun Status(state: UpdateState, onCheck: () -> Unit, onDownload: () -> Unit, onInstall: () -> Unit, auto: Boolean) {
    val context = LocalContext.current
    fun mb(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    fun ago(t: Long) = DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString().lowercase()
    val failed = state is UpdateState.Failed
    Surface(
        color = if (failed) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (state) {
                is UpdateState.Idle -> {
                    Line(Icons.Outlined.SystemUpdate, state.checked?.let { "Last looked ${ago(it)}" } ?: "Not looked yet")
                    Button(onCheck) { Text("Look now") }
                }
                UpdateState.Checking -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("Looking on GitHub…", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleSmall)
                }
                is UpdateState.UpToDate -> {
                    Line(Icons.Outlined.CheckCircle, "Booklark is up to date")
                    Text("Looked ${ago(state.checked)}", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onCheck) { Text("Look again") }
                }
                is UpdateState.Available -> {
                    Line(Icons.Outlined.SystemUpdate, "Version ${state.build.versionName} is out")
                    Text("${mb(state.build.apk.size)}. It downloads by itself over Wi-Fi.", style = MaterialTheme.typography.bodySmall)
                    Button(onDownload) { Text("Download now") }
                }
                is UpdateState.Downloading -> {
                    Line(Icons.Outlined.SystemUpdate, "Downloading version ${state.build.versionName}")
                    LinearProgressIndicator({ (state.done.toFloat() / state.build.apk.size.coerceAtLeast(1)).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                    Text("${mb(state.done)} of ${mb(state.build.apk.size)}", style = MaterialTheme.typography.bodySmall)
                }
                is UpdateState.Ready -> {
                    Line(Icons.Outlined.SystemUpdate, "Version ${state.build.versionName} is ready")
                    Text(
                        if (auto) "It goes in when you leave Booklark, or now:" else "Install it when it suits you:",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Button(onInstall) { Text("Install now") }
                    Text("Booklark closes while it is installed; your books, places and notes stay.", style = MaterialTheme.typography.bodySmall)
                }
                is UpdateState.Installing -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("Installing version ${state.build.versionName}…", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleSmall)
                }
                is UpdateState.Failed -> {
                    Line(Icons.Outlined.WarningAmber, state.message, MaterialTheme.colorScheme.onErrorContainer)
                    if (!state.badToken) OutlinedButton(onCheck) { Text("Look again") }
                }
            }
        }
    }
}

@Composable
private fun Line(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, tint: Color = MaterialTheme.colorScheme.onSecondaryContainer) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(icon, null, Modifier.padding(end = 10.dp), tint = tint)
        Text(text, style = MaterialTheme.typography.titleSmall, color = tint)
    }
}

@Composable
private fun Note(text: String, action: String, onAction: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onTertiaryContainer)
            TextButton(onAction) { Text(action) }
        }
    }
}

@Composable
private fun Toggle(name: String, detail: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(on, onChange)
    }
}

@Composable
private fun Token(hasToken: Boolean, onToken: (String?) -> Unit, onNewToken: () -> Unit) {
    var replacing by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("GitHub token", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        if (hasToken && !replacing) {
            Text(
                "A token is kept on this phone, sealed with a key that never leaves it, and left out of backups. " +
                    "It is sent only to GitHub.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ replacing = true }) { Text("Replace it") }
                TextButton({ onToken(null) }) { Text("Remove it") }
            }
            return@Column
        }
        Text(
            "Booklark's builds are in a private GitHub repository, so looking for them needs a token of yours that can read it. " +
                "On GitHub:",
            style = MaterialTheme.typography.bodyMedium,
        )
        Steps(
            "Settings › Developer settings › Personal access tokens › Fine-grained tokens › Generate new token.",
            "Repository access: Only select repositories, and ${BuildConfig.UPDATE_REPOSITORY}.",
            "Permissions › Repository permissions › Contents: Read-only. Nothing else.",
            "Generate it, copy it, and paste it here.",
        )
        OutlinedButton(onNewToken) { Text("Open GitHub") }
        OutlinedTextField(
            typed, { typed = it.trim() }, Modifier.fillMaxWidth(),
            label = { Text("Token") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            supportingText = { Text("A token runs out on the day GitHub shows; Booklark says when, and a new one goes here.") },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ onToken(typed); typed = ""; replacing = false }, enabled = typed.length >= 20) { Text("Save") }
            if (replacing) TextButton({ replacing = false; typed = "" }) { Text("Cancel") }
        }
    }
}

@Composable
private fun Steps(vararg steps: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        steps.forEachIndexed { i, s ->
            Row {
                Text("${i + 1}.", Modifier.padding(end = 8.dp), style = MaterialTheme.typography.bodyMedium)
                Text(s, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** Above the library: a new version ready to install, or the token no longer taken. Nothing otherwise. */
@Composable
fun UpdateBanner(state: UpdateState, container: Color, content: Color, onInstall: () -> Unit, onOpen: () -> Unit) {
    val (text, action, onAction) = when {
        state is UpdateState.Ready -> Triple("Version ${state.build.versionName} of Booklark is ready", "Install", onInstall)
        state is UpdateState.Failed && state.badToken -> Triple("Booklark can't look for updates: GitHub no longer takes its token", "Fix", onOpen)
        else -> return
    }
    Surface(color = container, contentColor = content) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.SystemUpdate, null, Modifier.padding(end = 10.dp))
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            TextButton(onAction) { Text(action) }
        }
    }
}
