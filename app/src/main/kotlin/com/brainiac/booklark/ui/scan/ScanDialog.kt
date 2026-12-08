package com.brainiac.booklark.ui.scan

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaActionSound
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.camera.view.transform.CoordinateTransform
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.brainiac.booklark.AppGraph
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.Library
import com.brainiac.booklark.scan.PageCamera
import com.brainiac.booklark.scan.Scanner
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.ui.library.MoveDialog
import com.brainiac.booklark.ui.reader.firstLanguage
import com.brainiac.booklark.vision.AutoShutter
import com.brainiac.booklark.vision.OcrPacks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

/** How scanning starts: with the camera, or with photos chosen from the phone's. */
enum class ScanStart { CAMERA, PHOTOS }

private enum class Pane { CAMERA, REVIEW }

/**
 * Scanning a book, over the whole screen: taking its pages with the camera (or choosing photos of them), looking them
 * over and changing any, and making the book, which a job then does in the background. With [bookId], pages are added
 * to the book made from an earlier scan. A new book goes in [folder] unless another is chosen.
 */
@Composable
fun ScanDialog(graph: AppGraph, library: Library, bookId: Long?, start: ScanStart, folder: Long?, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scans = graph.scans
    val book by produceState<BookEntity?>(null, bookId) { value = bookId?.let { graph.library.book(it) } }
    // a scan left from before is gone on with, or started again
    var fresh by rememberSaveable { mutableStateOf<Boolean?>(if (bookId != null) false else null) }
    var leftover by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<ScanState?>(null) }
    LaunchedEffect(Unit) {
        if (fresh == null) {
            val n = ScanState.leftFromBefore(scans)
            if (n == 0) fresh = false else leftover = n
        }
    }
    LaunchedEffect(fresh) {
        val f = fresh ?: return@LaunchedEffect
        if (state == null) {
            state = ScanState.open(scans, bookId, f, scope)
            fresh = false
        }
    }

    var pane by rememberSaveable { mutableStateOf(if (start == ScanStart.CAMERA) Pane.CAMERA else Pane.REVIEW) }
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    var cornersOf by rememberSaveable { mutableStateOf<Int?>(null) }
    var making by rememberSaveable { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Int?>(null) }
    var picked by rememberSaveable { mutableStateOf(false) }
    val wifiOnly by graph.settings.modelsWifiOnly.collectAsStateWithLifecycle(true)

    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun leave(throwAway: Boolean) {
        val s = state
        scope.launch {
            s?.leave(throwAway)
            onClose()
        }
    }

    fun close() {
        val s = state
        if (s == null || !s.changed) leave(throwAway = true) else leaving = true
    }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PHOTOS)) { uris ->
        val s = state ?: return@rememberLauncherForActivityResult
        if (uris.isEmpty()) {
            // nothing chosen, when that was all there was to do
            if (start == ScanStart.PHOTOS && s.session.photos.isEmpty() && s.book == null) leave(throwAway = true)
            return@rememberLauncherForActivityResult
        }
        pane = Pane.REVIEW
        scope.launch { s.picked(context, uris) }
    }
    fun choosePhotos() = pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

    LaunchedEffect(state) {
        if (state != null && start == ScanStart.PHOTOS && !picked) {
            picked = true
            choosePhotos()
        }
    }

    fun back() {
        when {
            cornersOf != null -> cornersOf = null
            editing != null -> editing = null
            pane == Pane.CAMERA && state?.session?.photos?.isNotEmpty() == true -> pane = Pane.REVIEW
            else -> close()
        }
    }

    Dialog(::back, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val s = state
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            if (s == null) {
                if (fresh == null && leftover > 0) ResumeDialog(leftover, onGoOn = { fresh = false }, onAgain = { fresh = true }, onDismiss = onClose)
                else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                return@Box
            }
            val session = s.session
            val tiles = tiles(session, s.dir)
            val corners = cornersOf?.let { session[it] }
            val edited = editing?.let { session[it] }
            when {
                corners != null -> {
                    val picture by produceState<Pair<ImageBitmap, Float>?>(null, corners.file) {
                        value = withContext(Dispatchers.IO) {
                            runCatching { Scanner.bitmap(File(s.dir, corners.file), EDIT_SIDE).let { (b, k) -> b.asImageBitmap() to k } }.getOrNull()
                        }
                    }
                    CornersEditor(
                        picture?.first, picture?.second ?: 1f, corners.quad,
                        onDone = { q -> s.corners(corners.id, q); cornersOf = null },
                        onCancel = { cornersOf = null },
                    )
                }
                edited != null -> {
                    val place = session.photos.indexOfFirst { it.id == edited.id }
                    val number = 1 + session.photos.take(place).sumOf { max(it.pages, 1) }
                    PageEditor(
                        edited, (0 until edited.pages).map { File(s.dir, edited.pageFile(it)) }, number, place, session.photos.size,
                        onCorners = { cornersOf = edited.id },
                        onTurn = { s.turn(edited.id, it) },
                        onClean = { s.clean(edited.id, it) },
                        onSplit = { s.split(edited.id, it) },
                        onMove = { by -> s.move(edited.id, place + by) },
                        onDelete = { deleting = edited.id },
                        onBack = { editing = null },
                    )
                }
                pane == Pane.CAMERA -> CameraPane(
                    s, last = tiles.lastOrNull()?.file, count = tiles.size,
                    onPages = { pane = Pane.REVIEW },
                    onPhotos = ::choosePhotos,
                    onClose = ::back,
                )
                else -> {
                    val flatState by remember { scans.models.state(OcrPacks.FLATTEN) }.collectAsStateWithLifecycle(null)
                    val curved = session.curved.size
                    LaunchedEffect(flatState, curved) {
                        if (curved > 0 && flatState is VoiceModels.State.Ready) s.flattenCurved()
                    }
                    ReviewScreen(
                        tiles, s.before, book?.title,
                        curved = curved,
                        flattener = flatState.takeIf { curved > 0 },
                        flattenerSize = OcrPacks.FLATTEN.size,
                        onFlatten = { askNotifications(); scans.models.download(OcrPacks.FLATTEN, wifiOnly) },
                        onPage = { editing = it },
                        onCamera = { pane = Pane.CAMERA },
                        onPhotos = ::choosePhotos,
                        onThrowAway = { leaving = true },
                        onMake = { making = true },
                        onClose = ::close,
                    )
                }
            }

            if (making) MakeSheet(graph, s, book, library, folder, tiles.size, wifiOnly, onDismiss = { making = false }) { title, target, language ->
                askNotifications()
                scope.launch {
                    s.make(title, target, language, wifiOnly)
                    onClose()
                }
            }
            if (leaving) LeaveDialog(
                pages = if (s.book != null) max(0, tiles.size - s.before) else tiles.size, adding = s.book != null,
                onKeep = { leaving = false; leave(throwAway = false) },
                onThrowAway = { leaving = false; leave(throwAway = true) },
                onStay = { leaving = false },
            )
            deleting?.let { id ->
                AlertDialog(
                    onDismissRequest = { deleting = null },
                    title = { Text("Take this page out?") },
                    text = { Text("Its photo is thrown away.") },
                    confirmButton = {
                        TextButton({ deleting = null; editing = null; s.remove(id) }) { Text("Take it out", color = MaterialTheme.colorScheme.error) }
                    },
                    dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } },
                )
            }
            s.message?.let { m ->
                AlertDialog(
                    onDismissRequest = { s.message = null },
                    text = { Text(m) },
                    confirmButton = { TextButton({ s.message = null }) { Text("OK") } },
                )
            }
        }
    }
}

/** Asked when a scan was left unfinished before: go on with it, or start again. */
@Composable
private fun ResumeDialog(pages: Int, onGoOn: () -> Unit, onAgain: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Go on with the scan from before?") },
        text = { Text("It has $pages ${if (pages == 1) "page" else "pages"}, not made into a book yet. Starting again throws ${if (pages == 1) "it" else "them"} away.") },
        confirmButton = { TextButton(onGoOn) { Text("Go on") } },
        dismissButton = { TextButton(onAgain) { Text("Start again") } },
    )
}

/** The make-the-book dialog, with its title suggested from the first page while it is open. */
@Composable
private fun MakeSheet(
    graph: AppGraph, s: ScanState, book: BookEntity?, library: Library, folder: Long?, pages: Int, wifiOnly: Boolean,
    onDismiss: () -> Unit, onMake: (title: String, folder: Long?, language: String) -> Unit,
) {
    var title by rememberSaveable { mutableStateOf(book?.title ?: s.session.title) }
    var typed by rememberSaveable { mutableStateOf(book != null || s.session.title.isNotBlank()) }
    var language by rememberSaveable { mutableStateOf(firstLanguage(s.session.language, book?.language)) }
    var target by rememberSaveable { mutableStateOf(s.session.folder ?: folder) }
    var choosingFolder by remember { mutableStateOf(false) }
    var suggesting by remember { mutableStateOf(false) }
    LaunchedEffect(language) {
        if (!typed) {
            suggesting = true
            try {
                s.suggestTitle(language)?.let { if (!typed) title = it }
            } finally {
                suggesting = false
            }
        }
    }
    val missing = remember(language) { graph.scans.missing(language).sumOf { it.size } }
    val folderName = (target?.let { library.tree.pathTo(it).joinToString(" › ") { f -> f.name } }).orEmpty().ifEmpty { "Library" }
    MakeBookDialog(
        adding = book?.title, pages = pages,
        title = title, onTitle = { title = it; typed = true }, suggesting = suggesting,
        folder = folderName, onFolder = { choosingFolder = true },
        language = language, onLanguage = { language = it },
        missingBytes = missing, wifiOnly = wifiOnly,
        onMake = { onMake(title, target, language) }, onDismiss = onDismiss,
    )
    if (choosingFolder) MoveDialog(library, emptySet(), { choosingFolder = false }, title = "Put it in") { target = it; choosingFolder = false }
}

/** The camera, while it may be used: the page looked for in what it sees, taken by itself or by hand. */
@Composable
private fun CameraPane(s: ScanState, last: File?, count: Int, onPages: () -> Unit, onPhotos: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    fun allowed() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(allowed()) }
    var refusals by rememberSaveable { mutableIntStateOf(0) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        if (!ok) refusals++
    }
    LaunchedEffect(Unit) { if (!granted && refusals == 0) ask.launch(Manifest.permission.CAMERA) }
    if (!granted) {
        NoCamera(
            refused = refusals >= 2,
            onAsk = { ask.launch(Manifest.permission.CAMERA) },
            onSettings = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            },
            onPhotos = onPhotos,
            onClose = onClose,
        )
        // coming back from the settings, the camera may be allowed now
        val lifecycle = LocalLifecycleOwner.current
        DisposableEffect(lifecycle) {
            val watch = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) granted = allowed() }
            lifecycle.lifecycle.addObserver(watch)
            onDispose { lifecycle.lifecycle.removeObserver(watch) }
        }
        return
    }

    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current
    val camera = remember { PageCamera(context) }
    DisposableEffect(camera) { onDispose { camera.close() } }
    DisposableEffect(camera, lifecycle) {
        camera.controller.bindToLifecycle(lifecycle)
        onDispose { camera.controller.unbind() }
    }
    val preview = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    LaunchedEffect(preview) { preview.controller = camera.controller }
    val sound = remember { MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) } }
    DisposableEffect(sound) { onDispose { sound.release() } }

    var auto by rememberSaveable { mutableStateOf(true) }
    var torch by rememberSaveable { mutableStateOf(false) }
    var taking by remember { mutableStateOf(false) }
    var flash by remember { mutableIntStateOf(0) }
    val seen by camera.seen.collectAsStateWithLifecycle()

    fun take(byHand: Boolean) {
        if (taking) return
        taking = true
        if (byHand) camera.tookByHand()
        val file = s.photoFile()
        file.parentFile?.mkdirs()
        sound.play(MediaActionSound.SHUTTER_CLICK)
        preview.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        flash++
        camera.take(
            file,
            done = { f ->
                scope.launch {
                    val size = withContext(Dispatchers.IO) { Scanner.size(f) }
                    s.took(f, size?.let { (w, h) -> camera.focal(w, h) })
                    taking = false
                }
            },
            failed = { m ->
                taking = false
                file.delete()
                s.message = m
            },
        )
    }
    SideEffect {
        camera.auto = auto
        camera.onTake = { take(byHand = false) }
    }
    LaunchedEffect(torch) { camera.torch(torch) }

    CameraScreen(
        preview = { AndroidView({ preview }, Modifier.fillMaxSize()) },
        view = cameraView(seen, preview),
        auto = auto, torch = torch, last = last, count = count, taking = taking, flash = flash,
        onAuto = { auto = it; camera.again() },
        onTorch = { torch = it },
        onShutter = { take(byHand = true) },
        onPages = onPages,
        onClose = onClose,
    )
}

/** What the camera saw, placed on the preview. */
private fun cameraView(seen: PageCamera.Seen?, preview: PreviewView): CameraView {
    if (seen == null) return CameraView(null, AutoShutter.Stage.LOOKING)
    val corners = seen.corners
    val source = seen.transform
    val target = preview.outputTransform
    val outline = if (corners != null && source != null && target != null) runCatching {
        val points = corners.copyOf()
        CoordinateTransform(source, target).mapPoints(points)
        (0 until points.size / 2).map { Offset(points[it * 2], points[it * 2 + 1]) }
    }.getOrNull() else null
    return CameraView(outline, seen.state.stage, seen.state.steady)
}

/** The most photos chosen at once. */
private const val MAX_PHOTOS = 200

/** How large a photo is shown to set its corners, on its longer side. */
private const val EDIT_SIDE = 1600
