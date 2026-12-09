package com.brainiac.booklark.ui.reader

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.zIndex
import com.brainiac.booklark.core.reading.Curl
import com.brainiac.booklark.core.reading.PageTurn
import com.brainiac.booklark.core.reading.Spreads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2

/** A turn under way: [top] is the page that moves (going over, or coming back), [under] the one it uncovers. */
internal class Turn(
    val top: Int, val under: Int, val forward: Boolean,
    val width: Float, val height: Float,
    /** Where the lifted corner is on the right edge: a real corner, or level with the finger for a straight turn. */
    val cornerY: Float,
    val straight: Boolean,
) {
    var touch by mutableStateOf(Offset(width, cornerY))
    var start = Offset(width, cornerY)
    /** Whether the turn, left to itself, ends on the new page. */
    var completes = false
    val amount: Float get() = ((width - touch.x) / (2 * width)).coerceIn(0f, 1f)
    val flat get() = Offset(width, cornerY)
    val gone get() = Offset(-width, cornerY)
    fun curl(maxRadius: Float) = Curl(width, height, width, cornerY, touch.x, touch.y, maxRadius)
}

/**
 * Which page is showing, and the turn in progress. Turns go a sheet at a time: one page, or two side by side when the
 * [spreads] say so. Single-sheet turns animate in the chosen style.
 */
@Stable
class Turner internal constructor(start: Int, val pages: Int, private val scope: CoroutineScope, spreads: Spreads = Spreads(pages)) {
    /** How the pages are put on screen; changed with [use]. */
    var spreads by mutableStateOf(spreads)
        private set
    /** The sheet on show. */
    internal var sheet by mutableIntStateOf(spreads.sheetOf(start))
    /** The first page on show: where the reader is. */
    var page: Int
        get() = spreads.firstPage(sheet)
        internal set(value) { sheet = spreads.sheetOf(value) }
    val sheets: Int get() = spreads.sheets
    /** The pages on show. */
    val shown: List<Int> get() = spreads.pagesOf(sheet)
    /** On the last sheet. */
    val atEnd: Boolean get() = sheet >= sheets - 1
    internal var style by mutableStateOf(PageTurn.CURL)
    internal var turn by mutableStateOf<Turn?>(null)
        private set
    internal var size = IntSize.Zero
    /** Set while the pages scroll down instead of turning. */
    internal var list: LazyListState? = null
    private var job: Job? = null

    /** Shows pages one at a time or side by side, staying on the same page. */
    fun use(s: Spreads) {
        if (s == spreads) return
        val p = page
        settle()
        spreads = s
        sheet = s.sheetOf(p)
    }

    /** Goes [by] pages on (back when negative): one page turns in the chosen style, a scrolled book moves a screenful. */
    fun go(by: Int) {
        settle()
        list?.let { l ->
            val step = l.layoutInfo.viewportSize.height * 0.9f
            job = scope.launch { l.animateScrollBy(by * step) }
            return
        }
        val target = (sheet + by).coerceIn(0, sheets - 1)
        if (target == sheet) return
        if (style == PageTurn.NONE || abs(target - sheet) > 1 || size == IntSize.Zero) { sheet = target; return }
        val forward = target > sheet
        val w = size.width.toFloat()
        val h = size.height.toFloat()
        val t = Turn(if (forward) sheet else target, if (forward) target else sheet, forward, w, h, h, straight = false)
        t.touch = if (forward) t.flat else t.gone
        t.completes = true
        turn = t
        job = scope.launch {
            animate(0f, 1f, animationSpec = tween(duration(1f), easing = FastOutSlowInEasing)) { v, _ ->
                val (x, y) = Curl.path(w, h, h, if (forward) v else 1f - v)
                t.touch = Offset(x, y)
            }
            finish(t)
        }
    }

    /** Shows page [to] at once. */
    fun jump(to: Int) {
        settle()
        val target = to.coerceIn(0, (pages - 1).coerceAtLeast(0))
        sheet = spreads.sheetOf(target)
        list?.let { l -> job = scope.launch { l.scrollToItem(target) } }
    }

    private fun duration(part: Float): Int {
        val full = when (style) { PageTurn.CURL -> 440; PageTurn.SLIDE -> 280; else -> 240 }
        return (full * part).toInt().coerceAtLeast(90)
    }

    /** A finger starts turning: on when [forward], else back. False when there is no page that way. */
    internal fun dragStart(forward: Boolean, y: Float): Boolean {
        settle()
        val target = sheet + if (forward) 1 else -1
        if (target !in 0 until sheets) return false
        if (style == PageTurn.NONE || size == IntSize.Zero) return true
        val w = size.width.toFloat()
        val h = size.height.toFloat()
        // near the top or bottom the corner lifts; in the middle the page turns straight
        val cornerY = when { y < h / 3 -> 0f; y > h * 2 / 3 -> h; else -> y }
        val t = Turn(if (forward) sheet else target, if (forward) target else sheet, forward, w, h, cornerY, straight = cornerY == y)
        t.touch = if (forward) t.flat else t.gone
        t.start = t.touch
        turn = t
        return true
    }

    /** The finger has moved [total] since it went down. The corner travels twice as far, so the fold stays under it. */
    internal fun dragBy(total: Offset) {
        val t = turn ?: return
        val x = (t.start.x + 2 * total.x).coerceIn(-t.width, t.width)
        val y = if (t.straight) t.cornerY else t.start.y + total.y
        val (cx, cy) = Curl.reach(t.width, t.cornerY, x, y)
        t.touch = Offset(cx, cy)
    }

    /** The finger lifts after moving [total], going [velocityX] px/s sideways: finish the turn or let it fall back. */
    internal fun dragEnd(total: Offset, velocityX: Float) {
        val t = turn
        if (t == null) {
            // no animation to finish: an instant turn when the swipe was long enough
            if (style == PageTurn.NONE && abs(total.x) > size.width * 0.08f) sheet = (sheet + if (total.x < 0) 1 else -1).coerceIn(0, sheets - 1)
            return
        }
        val fast = 700f
        val a = t.amount
        t.completes = if (t.forward) velocityX < -fast || (a > 0.3f && velocityX < fast) else velocityX > fast || (a < 0.7f && velocityX > -fast)
        // on to the next page means the top page goes; back means the earlier page comes down flat
        val target = if (t.forward == t.completes) t.gone else t.flat
        val from = t.touch
        val part = (abs(target.x - from.x) / (2 * t.width)).coerceIn(0.2f, 1f)
        job = scope.launch {
            animate(0f, 1f, animationSpec = tween(duration(part), easing = FastOutSlowInEasing)) { v, _ ->
                t.touch = from + (target - from) * v
            }
            finish(t)
        }
    }

    private fun finish(t: Turn) {
        if (turn !== t) return
        if (t.completes) sheet = if (t.forward) t.under else t.top
        turn = null
    }

    /** Ends any turn at once, where it was heading. */
    private fun settle() {
        job?.cancel()
        job = null
        turn?.let { finish(it) }
    }

    /** For pictures of a turn half done. */
    internal fun pose(forward: Boolean, touch: Offset, cornerY: Float = size.height.toFloat()) {
        val w = size.width.toFloat()
        val h = size.height.toFloat()
        val target = sheet + if (forward) 1 else -1
        turn = Turn(if (forward) sheet else target, if (forward) target else sheet, forward, w, h, cornerY, straight = false).also { it.touch = touch }
    }
}

@Composable
fun rememberTurner(start: Int, pages: Int, spreads: Spreads = Spreads(pages)): Turner {
    val scope = rememberCoroutineScope()
    return remember { Turner(start, pages, scope, spreads) }
}

private enum class Role(val z: Float) { HIDDEN(0f), UNDER(1f), SHOWN(2f), TOP(2f) }

/**
 * The sheet on show (one page, or two side by side), with its neighbours drawn ready (but hidden) so a turn never waits
 * for them. While a sheet turns, it is drawn over the one it uncovers in the chosen [style]; [back] is the colour of the
 * paper's back. [page] draws a sheet.
 */
@Composable
internal fun PageTurner(
    turner: Turner, style: PageTurn, back: Color, modifier: Modifier = Modifier,
    curlShader: Boolean = Build.VERSION.SDK_INT >= 33,
    page: @Composable (Int) -> Unit,
) {
    turner.style = style
    Box(modifier.onSizeChanged { turner.size = it }) {
        val t = turner.turn
        val shown = turner.sheet
        // each sheet keyed by its number, with nothing but the key in the loop's body: a `continue` (or any branch)
        // there gives every pass its own group, and a sheet moving to another pass (every turn) would be drawn anew,
        // blank until its page is rendered again
        val near = (shown - 1..shown + 1).filter { it in 0 until turner.sheets }
        for (i in near) {
            key(i) {
                val role = when {
                    t == null -> if (i == shown) Role.SHOWN else Role.HIDDEN
                    i == t.top -> Role.TOP
                    i == t.under -> Role.UNDER
                    else -> Role.HIDDEN
                }
                val look = when {
                    role == Role.HIDDEN -> Modifier.graphicsLayer { alpha = 0f }
                    t == null || role == Role.SHOWN -> Modifier
                    else -> when (style) {
                        PageTurn.SLIDE -> Modifier.graphicsLayer {
                            translationX = if (role == Role.TOP) -t.amount * size.width else (1f - t.amount) * size.width
                        }
                        PageTurn.FADE -> if (role == Role.TOP) Modifier.graphicsLayer { alpha = 1f - t.amount } else Modifier
                        PageTurn.CURL -> if (role != Role.TOP) Modifier
                            else if (curlShader && Build.VERSION.SDK_INT >= 33) Modifier.curlShader(t, back)
                            else Modifier.fold(t, back)
                        else -> Modifier
                    }
                }
                Box(Modifier.fillMaxSize().zIndex(role.z).then(look)) { page(i) }
            }
        }
    }
}

/**
 * Taps, turning drags and (when [onEdge] is given) brightness drags along the left edge, on one surface.
 * A tap reports where it landed; a sideways drag turns the page with the finger. With a [zoom] (fixed pages), two
 * fingers zoom, a zoomed page pans, and a double tap in the middle zooms in or back out. [mirrored] when the surface is
 * flipped for a book read right to left, so zooming follows the page rather than the flipped surface.
 */
internal fun Modifier.turnGestures(
    turner: Turner,
    onTap: (Offset, IntSize) -> Unit,
    onEdge: ((Float) -> Unit)?,
    onEdgeDone: () -> Unit,
    zoom: Zoom? = null,
    mirrored: Boolean = false,
    press: Press? = null,
): Modifier = pointerInput(turner, onEdge != null, zoom, mirrored, press) {
    fun page(p: Offset) = if (mirrored) Offset(size.width - p.x, p.y) else p
    fun pageDelta(d: Offset) = if (mirrored) Offset(-d.x, d.y) else d
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val slop = viewConfiguration.touchSlop
        val edge = onEdge != null && down.position.x < size.width * 0.12f
        val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
        var mode = Drag.UNDECIDED
        var last = down.position
        var lifted = false
        var spread = 0f
        var centre = Offset.Zero
        var now = down.uptimeMillis
        while (true) {
            // held still long enough: select the word under the finger, and the words it is dragged over after
            val wait = viewConfiguration.longPressTimeoutMillis - (now - down.uptimeMillis)
            val event = if (press == null || mode != Drag.UNDECIDED) awaitPointerEvent()
            else withTimeoutOrNull(wait.coerceAtLeast(1L)) { awaitPointerEvent() } ?: run {
                mode = Drag.SELECT
                press.start(down.position)
                null
            } ?: continue
            event.changes.firstOrNull()?.let { now = it.uptimeMillis }
            val pressed = event.changes.filter { it.pressed }
            // a second finger: pinch to zoom, from wherever the gesture had got to
            if (zoom != null && pressed.size >= 2 && mode != Drag.SELECT) {
                if (mode == Drag.TURN) turner.dragEnd(Offset.Zero, 0f)
                val c = pressed.fold(Offset.Zero) { a, ch -> a + ch.position } / pressed.size.toFloat()
                val d = pressed.map { (it.position - c).getDistance() }.average().toFloat()
                if (mode == Drag.PINCH && spread > 0f) zoom.pinch(page(c), d / spread, pageDelta(c - centre))
                mode = Drag.PINCH
                spread = d
                centre = c
                pressed.forEach { it.consume() }
                continue
            }
            val ch = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull { it.pressed } ?: break
            if (!ch.pressed) { lifted = true; break }
            if (mode == Drag.PINCH) { last = ch.position; spread = 0f; continue } // one finger left after a pinch: hold still
            if (mode == Drag.SELECT) { press?.drag(ch.position); ch.consume(); last = ch.position; continue }
            tracker.addPosition(ch.uptimeMillis, ch.position)
            val total = ch.position - down.position
            if (mode == Drag.UNDECIDED) {
                val moved = abs(total.x) > slop || abs(total.y) > slop
                mode = when {
                    !moved -> Drag.UNDECIDED
                    zoom != null && zoom.canPan(pageDelta(total)) -> Drag.PAN
                    edge && abs(total.y) > abs(total.x) -> Drag.EDGE
                    abs(total.x) >= abs(total.y) -> if (turner.dragStart(total.x < 0, down.position.y)) Drag.TURN else Drag.IGNORED
                    else -> Drag.IGNORED
                }
            }
            when (mode) {
                Drag.TURN -> { turner.dragBy(total); ch.consume() }
                Drag.EDGE -> { onEdge?.invoke(-(ch.position.y - last.y) / size.height * 1.4f); ch.consume() }
                Drag.PAN -> { zoom?.pan(pageDelta(ch.position - last)); ch.consume() }
                else -> {}
            }
            last = ch.position
        }
        when (mode) {
            Drag.UNDECIDED -> if (lifted) {
                // in the middle of a fixed page, wait a moment for a second tap: a double tap zooms
                val middle = zoom != null && down.position.x in size.width / 3f..size.width * 2f / 3f
                if (!middle) onTap(down.position, size)
                else {
                    val second = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) { awaitFirstDown(requireUnconsumed = false) }
                    if (second == null) onTap(down.position, size)
                    else { zoom?.toggle(page(second.position)); waitForUpOrCancellation() }
                }
            }
            Drag.TURN -> turner.dragEnd(last - down.position, if (lifted) tracker.calculateVelocity().x else 0f)
            Drag.EDGE -> onEdgeDone()
            Drag.PAN -> if (lifted) zoom?.fling(pageDelta(tracker.calculateVelocity().let { Offset(it.x, it.y) }))
            Drag.SELECT -> press?.end()
            Drag.PINCH, Drag.IGNORED -> {}
        }
    }
}

/** What a long press does: [start] where it was held, [drag] as the finger moves on, [end] when it is lifted. */
internal class Press(val start: (Offset) -> Unit, val drag: (Offset) -> Unit, val end: () -> Unit)

private enum class Drag { UNDECIDED, TURN, EDGE, PAN, PINCH, IGNORED, SELECT }

/** The curl, drawn by a shader that wraps the page around a cylinder (Android 13 and later). */
@RequiresApi(33)
private fun Modifier.curlShader(t: Turn, back: Color): Modifier = this.then(
    Modifier.graphicsLayer {
        val c = t.curl(size.width * CURL_RADIUS)
        renderEffect = if (!c.lifted) null else CurlShader.effect(c, back)
    },
)

/** The width of the curl, as a share of the page's width. */
private const val CURL_RADIUS = 0.09f

@RequiresApi(33)
internal object CurlShader {
    /** The same sums as [Curl.at], per pixel. */
    const val SKSL = """
uniform shader content;
uniform float2 size;
uniform float2 origin;
uniform float2 dir;
uniform float radius;
uniform half3 back;

const float PI = 3.14159265;

bool inside(float2 p) {
    return p.x >= -0.5 && p.y >= -0.5 && p.x <= size.x + 0.5 && p.y <= size.y + 0.5;
}

half4 main(float2 p) {
    float d = dot(p - origin, dir);
    // the back is on top: over the crown of the curl, or lying flat after it
    if (d < radius) {
        float s = d >= 0.0 ? radius * (PI - asin(clamp(d / radius, -1.0, 1.0))) : PI * radius - d;
        float2 q = p + dir * (s - d);
        if (inside(q)) {
            half4 c = content.eval(q);
            float shade = d >= 0.0 ? 0.82 + 0.18 * (1.0 - d / radius) : 1.0;
            return half4(mix(back, c.rgb, 0.14) * half(shade), 1.0);
        }
    }
    // the printed side, rising into the curl
    if (d >= 0.0 && d < radius) {
        float s = radius * asin(d / radius);
        float2 q = p + dir * (s - d);
        if (inside(q)) {
            float k = d / radius;
            half4 c = content.eval(q);
            return half4(c.rgb * half(1.0 - 0.35 * k * k * k), c.a);
        }
    }
    // the page still lying flat, a little shaded where the curl hangs over it
    if (d < 0.0) {
        half4 c = content.eval(p);
        float t = clamp(-d / (radius + 1.0), 0.0, 1.0);
        return half4(c.rgb * half(0.9 + 0.1 * t), c.a);
    }
    // past the curl the page beneath shows, in its shadow
    float t = (d - radius) / (radius * 1.6 + 8.0);
    float a = t < 1.0 ? 0.32 * (1.0 - t) * (1.0 - t) : 0.0;
    return half4(0.0, 0.0, 0.0, half(a));
}
"""

    private val shader by lazy { RuntimeShader(SKSL) }

    fun effect(c: Curl, back: Color): androidx.compose.ui.graphics.RenderEffect {
        val s = shader
        s.setFloatUniform("size", c.width, c.height)
        s.setFloatUniform("origin", c.originX, c.originY)
        s.setFloatUniform("dir", c.dirX, c.dirY)
        s.setFloatUniform("radius", c.radius)
        s.setFloatUniform("back", back.red, back.green, back.blue)
        return RenderEffect.createRuntimeShaderEffect(s, "content").asComposeRenderEffect()
    }
}

/** The curl drawn as a plain fold: the lifted part flipped over, back side up, with soft shadows. */
private fun Modifier.fold(t: Turn, back: Color): Modifier = drawWithContent {
    val c = t.curl(0f)
    if (!c.lifted) { drawContent(); return@drawWithContent }
    val o = Offset(c.originX, c.originY)
    val dir = Offset(c.dirX, c.dirY)
    val band = size.width * 0.07f
    val flat = c.side(flat = true).toPath()
    val lifted = c.side(flat = false).toPath()
    clipPath(flat) { this@drawWithContent.drawContent() }
    // the page beneath, in the shadow of the fold
    clipPath(lifted) { drawRect(Brush.linearGradient(listOf(Color.Black.copy(alpha = 0.3f), Color.Transparent), o, o + dir * band)) }
    // the lifted part, mirrored across the fold
    val deg = Math.toDegrees(atan2(c.dirY, c.dirX).toDouble()).toFloat()
    withTransform({
        translate(o.x, o.y); rotate(deg, Offset.Zero); scale(-1f, 1f, Offset.Zero); rotate(-deg, Offset.Zero); translate(-o.x, -o.y)
    }) {
        clipPath(lifted) {
            this@drawWithContent.drawContent()
            drawRect(back.copy(alpha = 0.86f))
            drawRect(Brush.linearGradient(listOf(Color.Black.copy(alpha = 0.16f), Color.Transparent), o, o + dir * band))
        }
    }
}

private fun FloatArray.toPath() = Path().apply {
    if (size < 6) return@apply
    moveTo(this@toPath[0], this@toPath[1])
    for (i in 2 until size step 2) lineTo(this@toPath[i], this@toPath[i + 1])
    close()
}
