package com.worldshaper.bookworm.ui.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.worldshaper.bookworm.core.reading.ReadingPace
import com.worldshaper.bookworm.data.ReadingDay
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as DayStyle
import java.util.Locale
import kotlin.math.min

/** How much of this book has been read, how fast, and how long the rest will take at that pace. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StatsSheet(days: List<ReadingDay>, today: Long, chapterLeft: Int?, bookLeft: Int, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismiss) { StatsContent(days, today, chapterLeft, bookLeft) }
}

@Composable
internal fun StatsContent(days: List<ReadingDay>, today: Long, chapterLeft: Int?, bookLeft: Int) {
    val millis = days.sumOf { it.millis }
    val pages = days.sumOf { it.pages }
    val pace = ReadingPace.perPage(millis, pages)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
        Text("Reading", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Tile("Time read", if (millis > 0) ReadingPace.words(millis) else "—", Modifier.weight(1f))
            Tile("Pages read", "$pages", Modifier.weight(1f))
            Tile("Pages an hour", pace?.let { "${3_600_000L / it.coerceAtLeast(1)}" } ?: "—", Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
        Text(
            if (pace == null) "Read a few more pages and the time the rest will take shows here."
            else buildString {
                append("At this pace ")
                if (chapterLeft != null) append("the chapter ends in ${ReadingPace.words(ReadingPace.left(chapterLeft, pace))}, and ")
                append("the book in ${ReadingPace.words(ReadingPace.left(bookLeft, pace))}.")
            },
            style = MaterialTheme.typography.bodyMedium, color = muted,
        )
        Spacer(Modifier.height(20.dp))
        Text("Minutes a day, last two weeks", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(6.dp))
        DaysChart(days, today)
        val read = days.filter { it.millis > 0 }
        if (read.isNotEmpty()) Text(
            "Reading since ${dateWords(read.first().day)}, on ${read.size} ${if (read.size == 1) "day" else "days"}",
            Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall, color = muted,
        )
    }
}

/** One headline number and what it is. */
@Composable
private fun Tile(label: String, value: String, modifier: Modifier) {
    Surface(modifier, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleMedium, maxLines = 1)
        }
    }
}

private fun dateWords(day: Long): String = LocalDate.ofEpochDay(day).format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()))

/**
 * A column a day for the last 14 days, its height the minutes read. Today is in the accent, the other days a lighter
 * step of it; only today and the busiest day carry their number. A tap on a column tells its day in full above.
 */
@Composable
private fun DaysChart(days: List<ReadingDay>, today: Long) {
    val byDay = remember(days) { days.associateBy { it.day } }
    val span = (today - 13)..today
    val minutes = span.map { ((byDay[it]?.millis ?: 0L) / 60_000f) }
    val top = minutes.maxOrNull()?.coerceAtLeast(1f) ?: 1f
    val busiest = span.first + minutes.indexOf(minutes.max())
    var picked by remember { mutableStateOf<Long?>(null) }
    val shown = picked ?: today
    val accent = MaterialTheme.colorScheme.primary
    val rest = accent.copy(alpha = 0.42f)
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val line = MaterialTheme.colorScheme.outlineVariant
    val measurer = rememberTextMeasurer()
    val small = TextStyle(fontSize = 11.sp, color = muted)

    val d = byDay[shown]
    Text(
        "${if (shown == today) "Today" else dateWords(shown)}: ${ReadingPace.words(d?.millis ?: 0).let { if (d == null || d.millis == 0L) "nothing read" else it }}" +
            (d?.pages?.takeIf { it > 0 }?.let { ", $it ${if (it == 1) "page" else "pages"}" } ?: ""),
        style = MaterialTheme.typography.bodySmall, color = ink,
    )
    val summary = "Minutes read each day for the last two weeks. Most on ${dateWords(busiest)}: ${minutes.max().toInt()} minutes. " +
        "Today: ${minutes.last().toInt()} minutes."
    Canvas(
        Modifier.fillMaxWidth().height(150.dp).padding(top = 8.dp)
            .semantics { contentDescription = summary }
            .pointerInput(today) {
                detectTapGestures { o -> picked = span.first + (o.x / (size.width / 14f)).toInt().coerceIn(0, 13) }
            },
    ) {
        val labelRoom = 18.dp.toPx()
        val valueRoom = 16.dp.toPx()
        val base = size.height - labelRoom
        val slot = size.width / 14f
        val w = min(24.dp.toPx(), slot * 0.62f)
        val r = 4.dp.toPx()
        drawLine(line, Offset(0f, base), Offset(size.width, base), strokeWidth = 1.dp.toPx())
        span.forEachIndexed { i, day ->
            val cx = slot * i + slot / 2
            val m = minutes[i]
            val h = if (m <= 0f) 0f else ((base - valueRoom) * m / top).coerceAtLeast(2.dp.toPx())
            if (h > 0f) {
                // rounded at the data end, square on the baseline
                val bar = RoundRect(cx - w / 2, base - h, cx + w / 2, base, topLeftCornerRadius = CornerRadius(r), topRightCornerRadius = CornerRadius(r))
                drawPath(Path().apply { addRoundRect(bar) }, if (day == today || day == picked) accent else rest)
            }
            if (m > 0f && (day == today || day == busiest)) {
                val t = measurer.measure(m.toInt().toString(), small.copy(color = ink))
                drawText(t, topLeft = Offset(cx - t.size.width / 2f, base - h - t.size.height - 2.dp.toPx()))
            }
            val name = LocalDate.ofEpochDay(day).dayOfWeek.getDisplayName(DayStyle.NARROW, Locale.getDefault())
            val l = measurer.measure(name, if (day == today) small.copy(color = ink, fontWeight = FontWeight.Bold) else small)
            drawText(l, topLeft = Offset(cx - l.size.width / 2f, base + 4.dp.toPx()))
        }
    }
}
