package com.brainiac.booklark.ui.sources

import android.os.LocaleList
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.BusinessCenter
import androidx.compose.material.icons.outlined.Castle
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ChildCare
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Coffee
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FiberNew
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.Forest
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.HistoryEdu
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.LocalFlorist
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.RocketLaunch
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.SelfImprovement
import androidx.compose.material.icons.outlined.SentimentVerySatisfied
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.SortByAlpha
import androidx.compose.material.icons.outlined.SportsSoccer
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.TheaterComedy
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.UnfoldLess
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material.icons.outlined.Whatshot
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.core.sources.Access
import com.brainiac.booklark.core.sources.BookFilter
import com.brainiac.booklark.core.sources.Facet
import com.brainiac.booklark.core.sources.FormatKind
import com.brainiac.booklark.core.sources.Genre
import com.brainiac.booklark.core.sources.Order
import java.util.Locale
import kotlin.math.roundToInt

/** A part of a filter as a chip says it, and the filter without it. */
data class FilterChipPart(val label: String, val without: BookFilter)

/** Each part of [f] as a chip: one a kind, a language or a format, so each can be taken away alone. */
fun chipsOf(f: BookFilter): List<FilterChipPart> = buildList {
    if (f.author.isNotBlank()) add(FilterChipPart("By ${f.author.trim()}", f.without(Facet.AUTHOR)))
    f.genres.forEach { add(FilterChipPart(it.label, f.copy(genres = f.genres - it))) }
    f.languages.forEach { add(FilterChipPart(languageLabel(it), f.copy(languages = f.languages - it))) }
    span(f.yearFrom?.toLong(), f.yearTo?.toLong(), "")?.let { add(FilterChipPart(it, f.without(Facet.YEAR))) }
    span(f.pagesFrom?.toLong(), f.pagesTo?.toLong(), " pages")?.let { add(FilterChipPart(it, f.without(Facet.PAGES))) }
    if (f.sizeFrom != null || f.sizeTo != null) add(FilterChipPart(sizeSpan(f.sizeFrom, f.sizeTo), f.without(Facet.SIZE)))
    f.formats.forEach { add(FilterChipPart(it.label, f.copy(formats = f.formats - it))) }
    when (f.access) {
        Access.DOWNLOAD -> add(FilterChipPart("To download", f.without(Facet.ACCESS)))
        Access.BORROW -> add(FilterChipPart("To borrow", f.without(Facet.ACCESS)))
        Access.ANY -> {}
    }
    f.stars?.let { add(FilterChipPart("★ $it and up", f.without(Facet.RATING))) }
}

private fun span(from: Long?, to: Long?, unit: String): String? = when {
    from == null && to == null -> null
    from == null -> "Up to $to$unit"
    to == null -> "From $from$unit"
    else -> "$from–$to$unit"
}

private const val MB = 1_000_000L

private fun mb(bytes: Long) = (bytes / MB).toString() + " MB"

private fun sizeSpan(from: Long?, to: Long?): String = when {
    from == null -> "Under ${mb(to!!)}"
    to == null -> "Over ${mb(from)}"
    else -> "${from / MB}–${mb(to)}"
}

/** A language's name in the phone's language ("Spanish", "Español" on a Spanish phone). */
fun languageLabel(code: String): String {
    val here = Locale.getDefault()
    return Locale.forLanguageTag(code).getDisplayLanguage(here).takeIf { it.isNotBlank() && it != code }
        ?.replaceFirstChar { it.titlecase(here) } ?: code
}

/** What the order chip says: the orders chosen, in turn, or just "Order". */
fun orderLabel(order: List<Order>): String = when (order.size) {
    0 -> "Order"
    1, 2 -> order.joinToString(", ") { it.label }
    else -> order.take(2).joinToString(", ") { it.label } + " +${order.size - 2}"
}

/**
 * The row under the search field: Filters (with how many are on), the order, and each part of the filter as a chip
 * to take away with a tap.
 */
@Composable
fun FilterBar(filter: BookFilter, onEdit: () -> Unit, onChange: (BookFilter) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "filters") {
            val n = filter.facets.size
            FilterChip(
                selected = n > 0, onClick = onEdit, label = { Text(if (n > 0) "Filters · $n" else "Filters") },
                leadingIcon = { Icon(Icons.Outlined.Tune, null, Modifier.size(18.dp)) },
            )
        }
        item(key = "order") {
            FilterChip(
                selected = filter.order.isNotEmpty(), onClick = onEdit, label = { Text(orderLabel(filter.order), maxLines = 1) },
                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Sort, null, Modifier.size(18.dp)) },
            )
        }
        items(chipsOf(filter), key = { "chip:" + it.label }) { chip ->
            InputChip(
                selected = true, onClick = { onChange(chip.without) }, label = { Text(chip.label, maxLines = 1) },
                trailingIcon = { Icon(Icons.Default.Close, "Take away ${chip.label}", Modifier.size(16.dp)) },
            )
        }
    }
}

/** Filters and orders in a sheet over the list: changes are kept when it is closed or Show books is tapped. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilterSheet(start: BookFilter, onApply: (BookFilter) -> Unit) {
    var draft by remember { mutableStateOf(start) }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet({ onApply(draft) }, sheetState = state) {
        FilterSheetContent(draft, { draft = it }, { onApply(draft) }, Modifier.fillMaxHeight(0.92f))
    }
}

/** The sheet's inside: every filter and order, scrolling, over Clear all and Show books. */
@Composable
fun FilterSheetContent(draft: BookFilter, onDraft: (BookFilter) -> Unit, onApply: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier) {
        FilterPanel(draft, onDraft, Modifier.weight(1f).verticalScroll(rememberScrollState()))
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ onDraft(BookFilter()) }, enabled = !draft.isDefault) { Text("Clear all") }
            Spacer(Modifier.weight(1f))
            Button(onApply) { Text("Show books") }
        }
    }
}

/**
 * Every filter and order, as pictures and chips to tap: the order first (tapped in turn, each numbered), then kinds
 * of book as tiles, languages, when published, how long, how large, which files, borrowing, rating and the author.
 */
@Composable
fun FilterPanel(f: BookFilter, onChange: (BookFilter) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.padding(horizontal = 16.dp)) {
        Text("Filters and order", style = MaterialTheme.typography.titleLarge)

        Section("Order", "Tap in the order that matters most: the first decides, the next ones break its ties.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Order.entries.forEach { o ->
                val place = f.order.indexOf(o)
                FilterChip(
                    selected = place >= 0, onClick = { onChange(f.toggle(o)) }, label = { Text(o.label) },
                    leadingIcon = {
                        if (place >= 0) Numbered(place + 1) else Icon(orderIcon(o), null, Modifier.size(18.dp))
                    },
                )
            }
        }

        Section("Kind of book", "Any of those chosen.")
        GenreTiles(f.genres) { g -> onChange(f.copy(genres = if (g in f.genres) f.genres - g else f.genres + g)) }

        Section("Language", null)
        Languages(f.languages) { code -> onChange(f.copy(languages = if (code in f.languages) f.languages - code else f.languages + code)) }

        Section("Published", null)
        Buckets(ERAS, f.yearFrom?.toLong(), f.yearTo?.toLong()) { from, to -> onChange(f.copy(yearFrom = from?.toInt(), yearTo = to?.toInt())) }
        RangeOf(
            f.yearFrom, f.yearTo, YEARS, step = 1, label = { from, to -> span(from?.toLong(), to?.toLong(), "") ?: "Any year" },
        ) { from, to -> onChange(f.copy(yearFrom = from, yearTo = to)) }

        Section("Length", "Pages, as the catalogue counts them.")
        LengthTiles(f.pagesFrom?.toLong(), f.pagesTo?.toLong()) { from, to -> onChange(f.copy(pagesFrom = from?.toInt(), pagesTo = to?.toInt())) }
        RangeOf(
            f.pagesFrom, f.pagesTo, PAGES, step = 25, label = { from, to -> span(from?.toLong(), to?.toLong(), " pages") ?: "Any length" },
        ) { from, to -> onChange(f.copy(pagesFrom = from, pagesTo = to)) }

        Section("Download size", "Looked up on each book's page when a list doesn't say: a little slower.")
        Buckets(SIZES, f.sizeFrom, f.sizeTo) { from, to -> onChange(f.copy(sizeFrom = from, sizeTo = to)) }

        Section("File", "Any of those chosen.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FormatKind.entries.forEach { k ->
                FilterChip(k in f.formats, { onChange(f.copy(formats = if (k in f.formats) f.formats - k else f.formats + k)) }, { Text(k.label) })
            }
        }

        Section("Get it", null)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            val choices = listOf(Access.ANY to "Either way", Access.DOWNLOAD to "To download", Access.BORROW to "To borrow")
            choices.forEachIndexed { i, (a, label) ->
                SegmentedButton(f.access == a, { onChange(f.copy(access = a)) }, SegmentedButtonDefaults.itemShape(i, choices.size)) { Text(label, maxLines = 1) }
            }
        }

        Section("Readers' rating", "From Open Library's and the Internet Archive's readers.")
        Stars(f.stars) { onChange(f.copy(stars = it)) }

        Section("Author", null)
        OutlinedTextField(
            f.author, { onChange(f.copy(author = it)) }, Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text("Any part of their name") }, leadingIcon = { Icon(Icons.Outlined.Person, null) },
            trailingIcon = if (f.author.isNotEmpty()) { { IconButton({ onChange(f.copy(author = "")) }) { Icon(Icons.Default.Close, "Clear") } } } else null,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Section(title: String, note: String?) {
    Text(title, Modifier.padding(top = 20.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    if (note != null) Text(note, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(8.dp))
}

/** A chosen order's place, in a small circle where its icon was. */
@Composable
private fun Numbered(n: Int) {
    Box(
        Modifier.size(20.dp).semantics { contentDescription = "Order $n" },
        contentAlignment = Alignment.Center,
    ) {
        Surface(Modifier.size(20.dp), shape = CircleShape, color = MaterialTheme.colorScheme.primary) {}
        Text("$n", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold)
    }
}

/**
 * Kinds of book as tiles, three to a row on a phone, each with its picture; a chosen one is filled and ticked. Four
 * rows at first (and any chosen further on), the rest behind "Every kind".
 */
@Composable
private fun GenreTiles(chosen: Set<Genre>, onTap: (Genre) -> Unit) {
    var all by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 8.dp
        val perRow = if (maxWidth > 560.dp) 5 else if (maxWidth > 420.dp) 4 else 3
        val w = (maxWidth - gap * (perRow - 1)) / perRow
        val first = Genre.entries.take(perRow * 4)
        val shown = if (all) Genre.entries else first + Genre.entries.filter { it in chosen && it !in first }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
            shown.forEach { g ->
                val i = g.ordinal
                val on = g in chosen
                Surface(
                    onClick = { onTap(g) }, modifier = Modifier.width(w).height(76.dp), shape = RoundedCornerShape(14.dp),
                    color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = if (on) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                ) {
                    Box {
                        Column(Modifier.fillMaxWidth().padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Icon(genreIcon(g), null, Modifier.size(26.dp), tint = if (on) MaterialTheme.colorScheme.onPrimaryContainer else ACCENTS[i % ACCENTS.size])
                            Text(
                                g.label, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                                color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        if (on) Icon(Icons.Default.CheckCircle, null, Modifier.align(Alignment.TopEnd).padding(4.dp).size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
    TextButton({ all = !all }) { Text(if (all) "Fewer kinds" else "Every kind (${Genre.entries.size})") }
}

/** Hues for the kinds' pictures: mid tones that read on light and dark tiles alike (the words carry the meaning). */
private val ACCENTS = listOf(
    Color(0xFF7E57C2), Color(0xFF1E88E5), Color(0xFF43A047), Color(0xFFF4511E), Color(0xFFD81B60), Color(0xFF00897B),
    Color(0xFFFB8C00), Color(0xFF6D4C41),
)

/** The phone's own languages first, then those catalogues have most books in; the rest behind "More languages". */
@Composable
private fun Languages(chosen: Set<String>, onTap: (String) -> Unit) {
    var all by remember { mutableStateOf(false) }
    val phone = remember {
        val list = LocaleList.getDefault()
        (0 until list.size()).map { list[it].language }.filter { it.length == 2 }
    }
    val first = (phone + COMMON).distinct()
    val shown = (if (all) first + MORE_LANGUAGES else first).distinct().let { l -> l + chosen.filter { it !in l } }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        shown.forEach { code -> FilterChip(code in chosen, { onTap(code) }, { Text(languageLabel(code)) }) }
        TextButton({ all = !all }) { Text(if (all) "Fewer" else "More languages") }
    }
}

private val COMMON = listOf("en", "es", "fr", "de", "it", "pt", "ru", "zh", "ja", "nl", "la", "el")
private val MORE_LANGUAGES = listOf(
    "pl", "sv", "fi", "da", "no", "is", "hu", "cs", "sk", "sl", "hr", "sr", "bg", "ro", "uk", "lt", "lv", "et", "ga", "cy",
    "ca", "eu", "gl", "eo", "tr", "ar", "he", "fa", "ur", "hi", "bn", "ta", "te", "sa", "ko", "vi", "th", "id", "ms", "tl",
)

/** A stretch of values a chip stands for; null ends are open. */
private class Bucket(val label: String, val from: Long?, val to: Long?)

private val ERAS = listOf(
    Bucket("Before 1800", null, 1799), Bucket("1800s", 1800, 1899), Bucket("1900–1949", 1900, 1949),
    Bucket("1950–1999", 1950, 1999), Bucket("2000 on", 2000, null),
)
private val LENGTHS = listOf(
    Bucket("Short", null, 99), Bucket("Medium", 100, 299), Bucket("Long", 300, 599), Bucket("Very long", 600, null),
)
private val SIZES = listOf(
    Bucket("Under 1 MB", null, MB - 1), Bucket("1–10 MB", MB, 10 * MB - 1), Bucket("10–50 MB", 10 * MB, 50 * MB - 1), Bucket("Over 50 MB", 50 * MB, null),
)

private fun covers(b: Bucket, from: Long?, to: Long?): Boolean =
    (from != null || to != null) && (from == null || (b.from != null && b.from >= from)) && (to == null || (b.to != null && b.to <= to))

/**
 * Tapping a stretch: alone, it is chosen; next to those chosen, they grow to take it in; at an end of those chosen,
 * it is let go; the only one chosen, nothing is left.
 */
private fun tapped(buckets: List<Bucket>, i: Int, from: Long?, to: Long?): Pair<Long?, Long?> {
    val on = buckets.indices.filter { covers(buckets[it], from, to) }
    fun span(a: Int, b: Int) = buckets[a].from to buckets[b].to
    if (on.isEmpty()) return buckets[i].from to buckets[i].to
    val lo = on.min()
    val hi = on.max()
    return when {
        i in on && on.size == 1 -> null to null
        i == lo -> span(lo + 1, hi)
        i == hi -> span(lo, hi - 1)
        i in on -> buckets[i].from to buckets[i].to
        else -> span(minOf(lo, i), maxOf(hi, i))
    }
}

@Composable
private fun Buckets(buckets: List<Bucket>, from: Long?, to: Long?, onChange: (Long?, Long?) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        buckets.forEachIndexed { i, b ->
            FilterChip(covers(b, from, to), { tapped(buckets, i, from, to).let { (a, z) -> onChange(a, z) } }, { Text(b.label) })
        }
    }
}

/** Lengths as books of their thickness, so short and long are seen as well as read. */
@Composable
private fun LengthTiles(from: Long?, to: Long?, onChange: (Long?, Long?) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LENGTHS.forEachIndexed { i, b ->
            val on = covers(b, from, to)
            Surface(
                onClick = { tapped(LENGTHS, i, from, to).let { (a, z) -> onChange(a, z) } },
                modifier = Modifier.weight(1f).height(92.dp), shape = RoundedCornerShape(14.dp),
                color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                border = if (on) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
            ) {
                Column(Modifier.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    val ink = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                    val cover = if (on) MaterialTheme.colorScheme.primary else ACCENTS[(i * 3) % ACCENTS.size]
                    BookThickness(4 + i * 6, cover, ink)
                    Text(b.label, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium, color = ink)
                    Text(
                        span(b.from, b.to, "")?.replace("Up to", "≤")?.replace("From", "≥").orEmpty(),
                        style = MaterialTheme.typography.labelSmall, color = ink,
                    )
                }
            }
        }
    }
}

/** A closed book seen from its spine end: covers and the pages between them, as thick as [pages] dp. */
@Composable
private fun BookThickness(pages: Int, cover: Color, ink: Color) {
    Canvas(Modifier.width(44.dp).height(28.dp)) {
        val h = (pages + 4).dp.toPx().coerceAtMost(size.height)
        val top = (size.height - h) / 2
        val board = 2.dp.toPx()
        drawRoundRect(cover, Offset(0f, top), Size(size.width, h), CornerRadius(3.dp.toPx()))
        drawRect(Color.White.copy(alpha = 0.92f), Offset(board * 2, top + board), Size(size.width - board * 3, h - board * 2))
        var y = top + board + 2.dp.toPx()
        while (y < top + h - board - 1f) {
            drawLine(ink.copy(alpha = 0.35f), Offset(board * 2, y), Offset(size.width - board, y), 1f)
            y += 2.dp.toPx()
        }
    }
}

/** Fine-tuning a stretch with two handles; the ends of the track are open ("any"). */
private class Track(val min: Int, val max: Int)

private val YEARS = Track(1400, 2030)
private val PAGES = Track(0, 1500)

@Composable
private fun RangeOf(from: Int?, to: Int?, track: Track, step: Int, label: (Int?, Int?) -> String, onChange: (Int?, Int?) -> Unit) {
    var dragging by remember { mutableStateOf<ClosedFloatingPointRange<Float>?>(null) }
    val shown = dragging ?: ((from ?: track.min).toFloat()..(to ?: track.max).toFloat())
    fun ends(r: ClosedFloatingPointRange<Float>): Pair<Int?, Int?> {
        val a = ((r.start / step).roundToInt() * step).coerceIn(track.min, track.max)
        val b = ((r.endInclusive / step).roundToInt() * step).coerceIn(track.min, track.max)
        return (if (a <= track.min) null else a) to (if (b >= track.max) null else b)
    }
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        // while dragging, where the handles are; otherwise the filter's own ends (a chip's 599 isn't rounded to 600)
        val (a, b) = if (dragging != null) ends(shown) else from to to
        Text(label(a, b), style = MaterialTheme.typography.bodyMedium)
        RangeSlider(
            value = shown, valueRange = track.min.toFloat()..track.max.toFloat(),
            onValueChange = { dragging = it },
            onValueChangeFinished = { dragging?.let { r -> ends(r).let { (x, y) -> onChange(x, y) } }; dragging = null },
        )
    }
}

/** Five stars: tapping one asks for that many and up; tapping it again lets go. */
@Composable
private fun Stars(stars: Int?, onChange: (Int?) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        for (n in 1..5) {
            IconButton({ onChange(if (stars == n) null else n) }, Modifier.size(40.dp)) {
                Icon(
                    if (stars != null && n <= stars) Icons.Default.Star else Icons.Outlined.StarOutline,
                    "$n stars and up", tint = if (stars != null && n <= stars) Color(0xFFF9A825) else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(stars?.let { "$it and up" } ?: "Any rating", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

fun orderIcon(o: Order): ImageVector = when (o) {
    Order.POPULAR -> Icons.Outlined.Whatshot
    Order.RATED -> Icons.Outlined.StarOutline
    Order.NEWEST -> Icons.Outlined.Event
    Order.OLDEST -> Icons.Outlined.History
    Order.TITLE -> Icons.Outlined.SortByAlpha
    Order.AUTHOR -> Icons.Outlined.Person
    Order.MOST_PAGES -> Icons.Outlined.UnfoldMore
    Order.FEWEST_PAGES -> Icons.Outlined.UnfoldLess
    Order.LARGEST -> Icons.Outlined.Storage
    Order.SMALLEST -> Icons.Outlined.Compress
    Order.ADDED -> Icons.Outlined.FiberNew
}

fun genreIcon(g: Genre): ImageVector = when (g) {
    Genre.FANTASY -> Icons.Outlined.AutoAwesome
    Genre.SCIENCE_FICTION -> Icons.Outlined.RocketLaunch
    Genre.MYSTERY -> Icons.Outlined.Fingerprint
    Genre.THRILLER -> Icons.Outlined.Bolt
    Genre.ROMANCE -> Icons.Outlined.FavoriteBorder
    Genre.HORROR -> Icons.Outlined.DarkMode
    Genre.ADVENTURE -> Icons.Outlined.Explore
    Genre.HUMOUR -> Icons.Outlined.SentimentVerySatisfied
    Genre.HISTORICAL -> Icons.Outlined.HistoryEdu
    Genre.SHORT_STORIES -> Icons.Outlined.Coffee
    Genre.POETRY -> Icons.Outlined.LocalFlorist
    Genre.PLAYS -> Icons.Outlined.TheaterComedy
    Genre.CHILDREN -> Icons.Outlined.ChildCare
    Genre.COMICS -> Icons.Outlined.ChatBubbleOutline
    Genre.MYTHS -> Icons.Outlined.Castle
    Genre.WAR -> Icons.Outlined.Shield
    Genre.BIOGRAPHY -> Icons.Outlined.Face
    Genre.HISTORY -> Icons.Outlined.AccountBalance
    Genre.PHILOSOPHY -> Icons.Outlined.Lightbulb
    Genre.RELIGION -> Icons.Outlined.SelfImprovement
    Genre.PSYCHOLOGY -> Icons.Outlined.Psychology
    Genre.SOCIETY -> Icons.Outlined.Groups
    Genre.SCIENCE -> Icons.Outlined.Science
    Genre.NATURE -> Icons.Outlined.Forest
    Genre.TRAVEL -> Icons.Outlined.Flight
    Genre.ART -> Icons.Outlined.Palette
    Genre.MUSIC -> Icons.Outlined.MusicNote
    Genre.COOKING -> Icons.Outlined.Restaurant
    Genre.HEALTH -> Icons.Outlined.HealthAndSafety
    Genre.BUSINESS -> Icons.Outlined.BusinessCenter
    Genre.LANGUAGES -> Icons.Outlined.Translate
    Genre.COMPUTERS -> Icons.Outlined.Computer
    Genre.SPORTS -> Icons.Outlined.SportsSoccer
    Genre.ESSAYS -> Icons.Outlined.Email
}

/** What a book's entry may not say, in words: "how long they are or their download size". */
fun unknownWords(facets: Set<Facet>): String = facets.sortedBy { it.ordinal }.map {
    when (it) {
        Facet.AUTHOR -> "who wrote them"
        Facet.GENRE -> "what they're about"
        Facet.LANGUAGE -> "their language"
        Facet.YEAR -> "when they were published"
        Facet.PAGES -> "how long they are"
        Facet.SIZE -> "their download size"
        Facet.FORMAT -> "which files they have"
        Facet.ACCESS -> "how they're had"
        Facet.RATING -> "how readers rate them"
    }
}.let { w -> if (w.size <= 1) w.joinToString() else w.dropLast(1).joinToString(", ") + " or " + w.last() }
