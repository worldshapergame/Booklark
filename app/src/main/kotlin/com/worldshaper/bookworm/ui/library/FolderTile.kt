package com.worldshaper.bookworm.ui.library

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

private val Kraft = Color(0xFFC49A62)
private val KraftDark = Color(0xFF9C7442)
private val KraftLight = Color(0xFFD9B582)

/**
 * A folder standing on the shelf: a kraft-paper folder with its tab, up to four of its books
 * peeking out of the top, and its name and size on the front flap. [hover] lifts it when
 * something dragged is over it.
 */
@Composable
fun FolderTile(item: ShelfItem.Folder, coversDir: File, modifier: Modifier = Modifier, hover: Boolean = false) {
    val lift by animateFloatAsState(if (hover) 1.08f else 1f, label = "lift")
    BoxWithConstraints(modifier.aspectRatio(COVER_RATIO).scale(lift)) {
        val w = maxWidth
        // small tiles (list rows) skip the label: the name is printed beside them
        val labelled = w >= 72.dp
        // the back of the folder and its tab
        Canvas(Modifier.fillMaxSize()) {
            val tabW = size.width * 0.42f; val tabH = size.height * 0.07f
            val back = Path().apply {
                moveTo(0f, tabH); lineTo(size.width * 0.04f, 0f); lineTo(tabW - size.width * 0.04f, 0f); lineTo(tabW, tabH)
                lineTo(size.width, tabH); lineTo(size.width, size.height); lineTo(0f, size.height); close()
            }
            drawPath(back, Brush.verticalGradient(listOf(KraftDark, Kraft)))
            drawPath(back, Color.Black.copy(alpha = 0.25f), style = Stroke(1.5f))
        }
        // books peeking out, fanned a little
        item.peek.take(4).forEachIndexed { i, b ->
            val count = item.peek.size.coerceAtMost(4)
            val bw = w * 0.42f
            val step = if (count <= 1) 0.dp else (w * 0.86f - bw) / (count - 1)
            BookCover(
                b, coversDir,
                Modifier.width(bw).offset(x = w * 0.07f + step * i, y = w * 0.16f + (if (i % 2 == 0) 0.dp else w * 0.05f))
                    .graphicsLayer { rotationZ = (i - (count - 1) / 2f) * 4f },
                elevation = 2f, badges = false,
            )
        }
        // the front flap
        Canvas(Modifier.fillMaxSize()) {
            val top = size.height * 0.5f
            val flap = Path().apply {
                moveTo(0f, top + size.height * 0.03f); lineTo(size.width * 0.03f, top); lineTo(size.width, top)
                lineTo(size.width, size.height); lineTo(0f, size.height); close()
            }
            drawPath(flap, Brush.verticalGradient(listOf(KraftLight, Kraft), startY = top, endY = size.height))
            drawLine(Color.White.copy(alpha = 0.35f), Offset(size.width * 0.03f, top + 1f), Offset(size.width, top + 1f), 1.5f)
            // a brass label holder
            if (labelled) {
            val lw = size.width * 0.8f; val lh = size.height * 0.2f
            val lx = (size.width - lw) / 2; val ly = top + size.height * 0.1f
            drawRoundRect(Color(0xFFF3E7CF), Offset(lx, ly), Size(lw, lh), CornerRadius(3f))
            drawRoundRect(Color(0xFF8A6A2A), Offset(lx, ly), Size(lw, lh), CornerRadius(3f), style = Stroke(2.5f))
            drawCircle(Color(0xFF8A6A2A), 2.5f, Offset(lx + 5f, ly + lh / 2)); drawCircle(Color(0xFF8A6A2A), 2.5f, Offset(lx + lw - 5f, ly + lh / 2))
            }
            drawPath(flap, Color.Black.copy(alpha = 0.25f), style = Stroke(1.5f))
        }
        if (labelled) Box(Modifier.fillMaxSize().padding(horizontal = w * 0.12f), contentAlignment = Alignment.BottomCenter) {
            Text(
                item.folder.name,
                modifier = Modifier.fillMaxWidth().offset(y = -(w * 1.5f * 0.25f)),
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold,
                    fontSize = (w.value * 0.11f).coerceIn(9f, 15f).sp),
                color = Color(0xFF2A2119), textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            val sub = if (item.subfolders > 0) " · ${item.subfolders} ⧉" else ""
            Text(
                "${item.count} ${if (item.count == 1) "book" else "books"}$sub",
                modifier = Modifier.padding(bottom = w * 0.06f),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = (w.value * 0.085f).coerceIn(8f, 12f).sp),
                color = Color(0xFF4A3618),
            )
        }
    }
}
