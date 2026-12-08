package com.brainiac.booklark.ui.library

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.brainiac.booklark.core.cover.CoverDesign
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.BookStatus
import com.brainiac.booklark.data.CoverMode
import com.brainiac.booklark.ui.common.Art
import com.brainiac.booklark.ui.common.rememberArt
import java.io.File

const val COVER_RATIO = 2f / 3f

/** What books show as their cover when they have no choice of their own (a library setting). */
val LocalDefaultCover = compositionLocalOf { CoverMode.FIRST_PAGE }

/** Books of the library whose file isn't on this phone ([LibraryModel.missing]): their covers say so. */
val LocalMissingBooks = compositionLocalOf<Set<Long>> { emptySet() }

/** The image file a book shows for cover mode [mode], or null when it shows a generated title cover. */
fun coverImage(book: BookEntity, mode: CoverMode): String? = when (mode) {
    CoverMode.TITLE -> null
    CoverMode.CHOSEN_PAGE -> book.pageCoverFile ?: book.coverFile
    CoverMode.FIRST_PAGE -> book.coverFile
}
private val CoverShape = RoundedCornerShape(topStart = 1.dp, bottomStart = 1.dp, topEnd = 3.dp, bottomEnd = 3.dp)

/**
 * A book as a physical object: its cover (or a generated binding), a spine shadow and hinge on the left,
 * a soft sheen, and a shadow under it. Progress shows as a thin band at the bottom.
 */
@Composable
fun BookCover(
    book: BookEntity, coversDir: File, modifier: Modifier = Modifier, elevation: Float = 6f, badges: Boolean = true,
    /** Show the cover this way instead of the book's own choice (used to preview the choices). */
    mode: CoverMode? = null,
) {
    val image = coverImage(book, mode ?: book.coverMode ?: LocalDefaultCover.current)
    val missing = badges && book.id in LocalMissingBooks.current
    // a cover picture that isn't there (Google's backup leaves covers out) shows the generated cover instead
    var failed by remember(image, missing) { mutableStateOf(false) }
    Box(
        modifier
            .aspectRatio(COVER_RATIO)
            .shadow(elevation.dp, CoverShape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(CoverShape)
            .background(Color(0xFF3A2F25)),
    ) {
        if (image != null && !failed) {
            AsyncImage(
                model = File(coversDir, image),
                contentDescription = book.title,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.Medium,
                onError = { failed = true },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            GeneratedCover(book.title, book.author, Modifier.fillMaxSize())
        }
        BindingOverlay(Modifier.fillMaxSize())
        if (badges) {
            if (book.status == BookStatus.READING && book.progress > 0f) {
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color.Black.copy(alpha = 0.45f))) {
                    Box(Modifier.fillMaxWidth(book.progress.coerceIn(0.02f, 1f)).height(4.dp).background(MaterialTheme.colorScheme.secondary))
                }
            }
            if (book.status == BookStatus.FINISHED) Badge(Icons.Default.Check, Color(0xFF2F6B4F), Modifier.align(Alignment.TopEnd))
            else if (book.favorite) Badge(Icons.Default.Favorite, Color(0xFF9B2C2C), Modifier.align(Alignment.TopEnd))
            if (missing) MissingFileMark(Modifier.fillMaxSize())
        }
    }
}

/**
 * A book whose file isn't on this phone: its cover dimmed, and a band along its foot with a cloud struck out and,
 * where there's room, the words (the title stays readable above it).
 */
@Composable
private fun MissingFileMark(modifier: Modifier) {
    BoxWithConstraints(modifier.background(Color.Black.copy(alpha = 0.3f)), contentAlignment = Alignment.BottomCenter) {
        val roomy = maxWidth >= 70.dp
        Row(
            Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.72f)).padding(horizontal = 4.dp, vertical = if (roomy) 6.dp else 3.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.CloudOff, if (roomy) null else "Not on this phone", tint = Color.White, modifier = Modifier.size(if (roomy) 18.dp else 14.dp))
            if (roomy) Text(
                "Not on this phone", Modifier.padding(start = 5.dp), color = Color.White,
                style = MaterialTheme.typography.labelSmall, maxLines = 2, textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun Badge(icon: androidx.compose.ui.graphics.vector.ImageVector, color: Color, modifier: Modifier) {
    Box(modifier.padding(4.dp).size(18.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(12.dp))
    }
}

/** The hinge and spine shading that make a flat image look like a bound book. */
@Composable
private fun BindingOverlay(modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width
        // spine: dark at the very edge, a pale ridge where the board meets the hinge, then a soft groove
        drawRect(Brush.horizontalGradient(
            0f to Color.Black.copy(alpha = 0.55f), 0.025f to Color.Black.copy(alpha = 0.15f),
            0.045f to Color.White.copy(alpha = 0.22f), 0.06f to Color.Black.copy(alpha = 0.28f),
            0.10f to Color.Black.copy(alpha = 0.05f), 0.16f to Color.Transparent,
            startX = 0f, endX = w,
        ))
        // light falling from the top left
        drawRect(Brush.linearGradient(
            listOf(Color.White.copy(alpha = 0.10f), Color.Transparent, Color.Black.copy(alpha = 0.12f)),
            start = Offset.Zero, end = Offset(w, size.height),
        ))
        // page block peeking at the fore-edge
        drawRect(Color.White.copy(alpha = 0.10f), topLeft = Offset(w - 1.5f, 0f), size = Size(1.5f, size.height))
    }
}

/** A cover for a book without one: a binding material, a foil ornament, and the title set in it. */
@Composable
fun GeneratedCover(title: String, author: String?, modifier: Modifier = Modifier) {
    val design = remember(title, author) { CoverDesign.forBook(title, author) }
    val measurer = rememberTextMeasurer(cacheSize = 32)
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val px = with(density) { IntSize(maxWidth.roundToPx().coerceAtLeast(16), maxHeight.roundToPx().coerceAtLeast(24)) }
        val material by rememberArt(design to px) { Art.coverMaterial(design, px.width, px.height) }
        Canvas(Modifier.fillMaxSize()) {
            val m = material
            if (m != null) drawImage(m, dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.Low)
            else drawRect(Color(design.base))
            val foil = Color(design.foil)
            // marbled paper is quarter-bound: leather spine and corners, and the title on a paper label
            val label = design.material == CoverDesign.Material.MARBLED_PAPER
            if (label) drawQuarterBinding(foil) else drawOrnament(design.ornament, foil)
            drawTitle(measurer, title, author, foil, design.serif, label)
        }
    }
}

private fun DrawScope.drawOrnament(o: CoverDesign.Ornament, foil: Color) {
    val w = size.width; val h = size.height
    val line = (w * 0.012f).coerceAtLeast(1f)
    when (o) {
        CoverDesign.Ornament.DOUBLE_FRAME -> {
            drawRect(foil, Offset(w * 0.07f, h * 0.05f), Size(w * 0.86f, h * 0.90f), style = Stroke(line))
            drawRect(foil.copy(alpha = 0.7f), Offset(w * 0.1f, h * 0.07f), Size(w * 0.80f, h * 0.86f), style = Stroke(line * 0.6f))
        }
        CoverDesign.Ornament.BANDS -> {
            for (y in listOf(0.08f, 0.11f, 0.89f, 0.92f)) drawRect(foil, Offset(w * 0.06f, h * y), Size(w * 0.88f, line * 1.4f))
        }
        CoverDesign.Ornament.CORNERS -> {
            val l = w * 0.16f; val i = w * 0.08f
            for ((cx, cy, sx, sy) in listOf(floatArrayOf(i, i, 1f, 1f), floatArrayOf(w - i, i, -1f, 1f), floatArrayOf(i, h - i, 1f, -1f), floatArrayOf(w - i, h - i, -1f, -1f))) {
                drawLine(foil, Offset(cx, cy), Offset(cx + l * sx, cy), line * 1.3f)
                drawLine(foil, Offset(cx, cy), Offset(cx, cy + l * sy), line * 1.3f)
                drawCircle(foil, line * 1.6f, Offset(cx + l * 0.35f * sx, cy + l * 0.35f * sy))
            }
        }
        CoverDesign.Ornament.CENTRE_RULE -> {
            drawLine(foil, Offset(w * 0.3f, h * 0.52f), Offset(w * 0.7f, h * 0.52f), line)
            drawCircle(foil, line * 2f, Offset(w * 0.5f, h * 0.52f))
        }
        CoverDesign.Ornament.PLAIN -> {}
    }
}

private operator fun FloatArray.component4() = this[3]

private val LabelPaper = Color(0xFFF1E6CC)
private val LabelInk = Color(0xFF2A2119)
private const val SPINE = 0.15f

private fun DrawScope.drawQuarterBinding(foil: Color) {
    val w = size.width; val h = size.height
    val leather = Color(0xFF3A2216)
    val gilt = foil.copy(alpha = 0.75f)
    val line = (w * 0.008f).coerceAtLeast(1f)
    drawRect(leather, size = Size(w * SPINE, h))
    drawRect(Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.08f), Color.Transparent), startX = 0f, endX = w * SPINE), size = Size(w * SPINE, h))
    drawLine(gilt, Offset(w * SPINE, 0f), Offset(w * SPINE, h), line)
    val c = w * 0.24f
    for (top in listOf(true, false)) {
        val y0 = if (top) 0f else h
        val y1 = if (top) c else h - c
        val corner = androidx.compose.ui.graphics.Path().apply { moveTo(w - c, y0); lineTo(w, y0); lineTo(w, y1); close() }
        drawPath(corner, leather)
        drawLine(gilt, Offset(w - c, y0), Offset(w, y1), line)
    }
}

private fun DrawScope.drawTitle(measurer: TextMeasurer, title: String, author: String?, foil: Color, serif: Boolean, label: Boolean) {
    val w = size.width; val h = size.height
    val family = if (serif) FontFamily.Serif else FontFamily.SansSerif
    val cx = if (label) w * (SPINE + (1 - SPINE) / 2) else w / 2
    val boxW = if (label) w * 0.56f else w * 0.74f
    val ink = if (label) LabelInk else foil
    var fitted: Pair<List<String>, Float>? = null
    for (f in listOf(0.15f, 0.13f, 0.115f, 0.10f, 0.088f, 0.077f, 0.067f).map { if (label) it * 0.8f else it }) {
        val sizePx = w * f
        val style = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold, fontSize = (sizePx / density).sp)
        val lines = CoverDesign.wrap(title, boxW, 5) { s -> measurer.measure(s, style, maxLines = 1, softWrap = false).size.width.toFloat() }
        if (lines != null) { fitted = lines to sizePx; break }
    }
    val (lines, sizePx) = fitted ?: (listOf(title) to w * 0.055f)
    val style = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold, fontSize = (sizePx / density).sp, color = ink,
        textAlign = TextAlign.Center, lineHeight = (sizePx * 1.15f / density).sp)
    val layout = measurer.measure(lines.joinToString("\n"), style, constraints = Constraints(maxWidth = boxW.toInt().coerceAtLeast(1)))
    val aStyle = TextStyle(fontFamily = family, fontStyle = FontStyle.Italic, fontSize = (w * (if (label) 0.055f else 0.068f) / density).sp,
        color = ink.copy(alpha = 0.9f), textAlign = TextAlign.Center)
    val a = author?.takeIf { it.isNotBlank() }?.let { measurer.measure(it, aStyle, maxLines = 2, constraints = Constraints(maxWidth = boxW.toInt().coerceAtLeast(1))) }
    if (label) {
        val pad = w * 0.05f
        val gap = if (a != null) w * 0.04f else 0f
        val lh = layout.size.height + gap + (a?.size?.height ?: 0) + 2 * pad
        val lw = boxW + 2 * pad
        val top = (h * 0.4f - lh / 2).coerceAtLeast(h * 0.08f)
        val left = cx - lw / 2
        drawRect(Color.Black.copy(alpha = 0.25f), Offset(left + 1.5f, top + 2f), Size(lw, lh))
        drawRect(LabelPaper, Offset(left, top), Size(lw, lh))
        val inset = pad * 0.35f
        drawRect(LabelInk.copy(alpha = 0.55f), Offset(left + inset, top + inset), Size(lw - 2 * inset, lh - 2 * inset), style = Stroke((w * 0.006f).coerceAtLeast(1f)))
        drawText(layout, topLeft = Offset(cx - layout.size.width / 2f, top + pad))
        if (a != null) drawText(a, topLeft = Offset(cx - a.size.width / 2f, top + pad + layout.size.height + gap))
        return
    }
    val top = h * 0.2f
    // a faint dark offset under the foil makes it read as stamped
    drawText(layout, color = Color.Black.copy(alpha = 0.35f), topLeft = Offset(cx - layout.size.width / 2f + 1f, top + 1f))
    drawText(layout, topLeft = Offset(cx - layout.size.width / 2f, top))
    if (a != null) drawText(a, topLeft = Offset(cx - a.size.width / 2f, h * 0.82f - a.size.height))
}
