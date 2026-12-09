package com.brainiac.booklark.ui.reader

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.FloatExponentialDecaySpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.core.reading.ReaderTheme
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.doc.PageBox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * How the current fixed page (PDF, scan, comic) is zoomed: [scale] times its fitted size, moved [offset] pixels from
 * centred in the frame. Other pages sit at their resting view: fitted, or filling the width from the top (the bottom
 * for pages behind).
 */
@Stable
internal class Zoom(private val scope: CoroutineScope) {
    var page by mutableIntStateOf(-1)
        private set
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    /** The frame the page is fitted into, in pixels, and where its corner is in the reader. */
    var frame = IntSize.Zero
    var origin = Offset.Zero
    var fitWidth = false
    private val images = HashMap<Int, IntSize>()
    private var touched = false
    private var atEnd = false
    private var job: Job? = null

    /** The resting zoom of [index]: 1, or enough to fill the frame's width. */
    fun base(index: Int): Float {
        val img = images[index] ?: return 1f
        return if (fitWidth && img.width > 0) max(1f, frame.width.toFloat() / img.width) else 1f
    }

    private fun limit(index: Int, s: Float): Offset {
        val img = images[index] ?: return Offset.Zero
        return Offset(max(0f, (img.width * s - frame.width) / 2), max(0f, (img.height * s - frame.height) / 2))
    }

    private fun rest(index: Int, end: Boolean): Offset {
        val l = limit(index, base(index))
        return Offset(0f, if (end) -l.y else l.y)
    }

    fun scaleOf(index: Int) = if (index == page) scale else base(index)
    fun offsetOf(index: Int) = if (index == page) offset else rest(index, index < page)

    /** Page [index] is now the one on show; [fromBehind] when it was reached going back, so it starts at its end. */
    fun show(index: Int, fromBehind: Boolean) {
        job?.cancel()
        page = index
        atEnd = fromBehind
        touched = false
        settle()
    }

    private fun settle() {
        scale = base(page)
        offset = rest(page, atEnd)
    }

    /** Page [index] has been drawn [image] pixels big. */
    fun measured(index: Int, image: IntSize) {
        if (images[index] == image) return
        images[index] = image
        if (index == page && !touched) settle()
    }

    val zoomed: Boolean get() = scale > base(page) + 0.02f

    /** Whether a drag by [delta] would move the page (rather than turn it). */
    fun canPan(delta: Offset): Boolean {
        val l = limit(page, scale)
        return if (abs(delta.x) >= abs(delta.y)) l.x > 0.5f && (if (delta.x < 0) offset.x > -l.x + 0.5f else offset.x < l.x - 0.5f)
        else l.y > 0.5f
    }

    private fun clamp(o: Offset, s: Float = scale): Offset {
        val l = limit(page, s)
        return Offset(o.x.coerceIn(-l.x, l.x), o.y.coerceIn(-l.y, l.y))
    }

    fun pan(delta: Offset) {
        job?.cancel()
        touched = true
        offset = clamp(offset + delta)
    }

    fun fling(velocity: Offset) {
        job?.cancel()
        job = scope.launch {
            val start = offset
            var dx = 0f
            var dy = 0f
            launch { animateDecay(0f, velocity.x, FloatExponentialDecaySpec(frictionMultiplier = 1.6f)) { v, _ -> dx = v; offset = clamp(Offset(start.x + dx, start.y + dy)) } }
            animateDecay(0f, velocity.y, FloatExponentialDecaySpec(frictionMultiplier = 1.6f)) { v, _ -> dy = v; offset = clamp(Offset(start.x + dx, start.y + dy)) }
        }
    }

    /** Two fingers: zoom by [factor] around [centroid] (in the reader's pixels) and move by [pan]. */
    fun pinch(centroid: Offset, factor: Float, pan: Offset) {
        job?.cancel()
        touched = true
        val s = (scale * factor).coerceIn(1f, MAX_ZOOM)
        val c = Offset(frame.width / 2f, frame.height / 2f)
        val f = centroid - origin
        // keep what is under the fingers under them
        val o = f - c - (f - c - offset) * (s / scale) + pan
        scale = s
        offset = clamp(o, s)
    }

    /** A double tap: close up on [at] (in the reader's pixels), or back to the resting view. */
    fun toggle(at: Offset) {
        val from = scale to offset
        val to = if (zoomed) base(page) to rest(page, false) else {
            val s = max(base(page) * 2.2f, 2.2f).coerceAtMost(MAX_ZOOM)
            val c = Offset(frame.width / 2f, frame.height / 2f)
            val f = at - origin
            s to clamp(f - c - (f - c - offset) * (s / scale), s)
        }
        touched = true
        animateTo(from, to)
    }

    private fun animateTo(from: Pair<Float, Offset>, to: Pair<Float, Offset>) {
        job?.cancel()
        job = scope.launch {
            animate(0f, 1f, animationSpec = tween(260, easing = FastOutSlowInEasing)) { v, _ ->
                scale = from.first + (to.first - from.first) * v
                offset = from.second + (to.second - from.second) * v
            }
        }
    }

    /** Whether there is more of this page to read going [by] (down when positive), before turning. */
    fun canStep(by: Int): Boolean {
        val l = limit(page, scale)
        if (l.y < 0.5f) return false
        return if (by > 0) offset.y > -l.y + 0.5f else offset.y < l.y - 0.5f
    }

    /** Moves a screenful down the page (up when [by] is negative), keeping a little of what was read in view. */
    fun step(by: Int) {
        touched = true
        val target = clamp(Offset(offset.x, offset.y - by * frame.height * 0.88f))
        animateTo(scale to offset, scale to target)
    }

    companion object {
        const val MAX_ZOOM = 6f
    }
}

/** A sharp drawing of what is on screen of a zoomed page, made for one zoom and offset. */
private class CloseUp(val image: ImageBitmap, val at: Offset, val scale: Float, val offset: Offset)

/**
 * One fixed page, fitted into the [frame] (dp) and zoomed as [zoom] says. While zoomed in, what is on screen is drawn
 * again at full sharpness once the fingers rest.
 */
@Composable
internal fun FixedPage(
    mu: MuBook, index: Int, frameLeft: Float, frameTop: Float, frameWidth: Float, frameHeight: Float,
    theme: ReaderTheme, tone: Boolean, trim: Boolean, zoom: Zoom?,
    marks: List<Placed> = emptyList(), spots: PageSpots? = null,
    /** Where a page narrower than its frame sits across it: -1 against the left, 0 centred, 1 against the right. */
    align: Float = 0f,
    /** The page's translation, drawn over it. */
    over: OverPage? = null,
) {
    val density = LocalDensity.current
    val wPx = with(density) { frameWidth.dp.roundToPx() }
    val hPx = with(density) { frameHeight.dp.roundToPx() }
    // a page drawn lately (on screen before, or drawn ahead into a newer copy of the book) shows at once
    val box by produceState(drawnPages.box(mu, index, trim), index, trim) {
        drawnPages.box(mu, index, trim)?.let { value = it; return@produceState }
        value = runCatching { if (trim) mu.trimmedBox(index) else mu.bounds(index) }.getOrNull()
            ?.also { drawnPages.keepBox(mu, index, trim, it) }
    }
    // drawn again when the page looks different (its pictures enhanced)
    val looks by mu.looks.collectAsState()
    val look = looks.of(index)
    val image by produceState(drawnPages.image(mu, index, wPx, hPx, theme, tone, true, trim, look), index, wPx, hPx, theme, tone, box, look) {
        drawnPages.image(mu, index, wPx, hPx, theme, tone, true, trim, look)?.let { value = it; return@produceState }
        val b = box ?: return@produceState
        val since = drawnPages.generation(mu)
        value = runCatching { renderPage(mu, index, wPx, hPx, theme, tone, b) }.getOrNull()
            ?.also { drawnPages.keep(mu, index, wPx, hPx, theme, tone, true, trim, look, since, it) }
    }
    val img = image
    LaunchedEffect(zoom, img) {
        if (zoom != null && img != null) zoom.measured(index, IntSize(img.width, img.height))
    }

    // the close-up, redrawn when the zoom has rested for a moment
    var closeUp by remember(index, theme, tone, box, wPx, hPx) { mutableStateOf<CloseUp?>(null) }
    LaunchedEffect(zoom, img, box) {
        val b = box ?: return@LaunchedEffect
        if (img == null) return@LaunchedEffect
        snapshotFlow { (zoom?.scaleOf(index) ?: 1f) to (zoom?.offsetOf(index) ?: Offset.Zero) }.collectLatest { (s, o) ->
            if (s <= 1.05f) { closeUp = null; return@collectLatest }
            delay(150)
            // where the frame's corner falls on the page drawn at this zoom (the fitted page sits centred in the frame)
            val fx = (wPx - img.width) / 2f
            val fy = (hPx - img.height) / 2f
            val cx = wPx / 2f
            val cy = hPx / 2f
            val qx = (cx - fx) * s - cx - o.x
            val qy = (cy - fy) * s - cy - o.y
            val x0 = max(qx, 0f).roundToInt()
            val y0 = max(qy, 0f).roundToInt()
            val x1 = minOf(qx + wPx, img.width * s).roundToInt()
            val y1 = minOf(qy + hPx, img.height * s).roundToInt()
            if (x1 - x0 < 2 || y1 - y0 < 2) return@collectLatest
            val total = img.width / b.width * s
            val drawn = runCatching { mu.renderArea(index, b, total, x0, y0, x1 - x0, y1 - y0, clean = true) }.getOrNull() ?: return@collectLatest
            val bitmap = if (tone) PageTones.apply(drawn, theme) else drawn.bitmap
            closeUp = CloseUp(bitmap.asImageBitmap(), Offset(x0 - qx, y0 - qy), s, o)
        }
    }

    // from the page's points to the frame's pixels: the fitted picture sits centred, then the zoom scales it about
    // the frame's centre and moves it
    fun map(): PageMap? {
        val b = box ?: return null
        val i = img ?: return null
        val fit = minOf(wPx / i.width.toFloat(), hPx / i.height.toFloat())
        return PageMap(
            (wPx - i.width * fit) * (1f + align) / 2f, (hPx - i.height * fit) / 2f, i.width * fit / b.width, b.x0, b.y0,
            zoom?.scaleOf(index) ?: 1f, Offset(wPx / 2f, hPx / 2f), zoom?.offsetOf(index) ?: Offset.Zero,
        )
    }
    val spot = spots?.spot(index, ::map) ?: Modifier
    Box(Modifier.offset(frameLeft.dp, frameTop.dp).size(frameWidth.dp, frameHeight.dp).then(spot)) {
        if (img == null) {
            CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color(theme.ink).copy(alpha = 0.3f))
            return@Box
        }
        Image(
            img, "Page ${index + 1}",
            Modifier.fillMaxSize().graphicsLayer {
                val zs = zoom?.scaleOf(index) ?: 1f
                val zo = zoom?.offsetOf(index) ?: Offset.Zero
                scaleX = zs; scaleY = zs
                translationX = zo.x; translationY = zo.y
            },
            contentScale = ContentScale.Fit, alignment = BiasAlignment(align, 0f),
        )
        Canvas(Modifier.fillMaxSize()) {
            val c = closeUp ?: return@Canvas
            val zs = zoom?.scaleOf(index) ?: 1f
            if (zs <= 1.05f) return@Canvas
            val zo = zoom?.offsetOf(index) ?: Offset.Zero
            // drawn for one zoom; follow the fingers until it is drawn again
            val k = zs / c.scale
            withTransform({
                translate(zo.x - c.offset.x * k, zo.y - c.offset.y * k)
                scale(k, k, pivot = Offset(size.width / 2, size.height / 2))
            }) { drawImage(c.image, topLeft = c.at) }
        }
        TranslatedOver(over, img, box, ::map)
        if (marks.isNotEmpty()) Canvas(Modifier.fillMaxSize()) {
            val m = map() ?: return@Canvas
            drawMarks(marks, m, overPicture = true, dark = tone && theme.dark)
        }
    }
}
