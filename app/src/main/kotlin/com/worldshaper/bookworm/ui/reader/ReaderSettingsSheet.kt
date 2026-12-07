package com.worldshaper.bookworm.ui.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.TextDecrease
import androidx.compose.material.icons.filled.TextIncrease
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.worldshaper.bookworm.core.reading.PageTurn
import com.worldshaper.bookworm.core.reading.CustomFont
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AssistChip
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.size
import com.worldshaper.bookworm.core.reading.ReaderFont
import com.worldshaper.bookworm.core.reading.ReaderTheme
import com.worldshaper.bookworm.core.reading.TapAction
import com.worldshaper.bookworm.core.reading.TapLayout
import com.worldshaper.bookworm.core.reading.TypeSettings
import com.worldshaper.bookworm.data.ReaderPrefs
import kotlin.math.roundToInt

/** An imported font's regular face, to preview it with (the phone's own font if the file can't be read). */
@Composable
internal fun CustomFont.preview(): FontFamily = remember(this) {
    val face = faces.firstOrNull { !it.bold && !it.italic } ?: faces.firstOrNull()
    face?.let { runCatching { FontFamily(androidx.compose.ui.text.font.Typeface(android.graphics.Typeface.createFromFile(it.path))) }.getOrNull() }
        ?: FontFamily.Default
}

/** "regular, bold and italic": which faces of a family there are. */
internal fun CustomFont.facesText(): String {
    val have = faces.map { (if (it.bold) 1 else 0) + (if (it.italic) 2 else 0) }.toSet()
    val names = listOf("regular", "bold", "italic", "bold italic").filterIndexed { i, _ -> i in have }
    return if (names.size <= 1) names.joinToString() else names.dropLast(1).joinToString(", ") + " and " + names.last()
}

/** The family a reader font is previewed in. */
internal fun ReaderFont.preview(): FontFamily = when (this) {
    ReaderFont.BOOK, ReaderFont.SERIF -> FontFamily.Serif
    ReaderFont.SANS -> FontFamily.SansSerif
    ReaderFont.MONO -> FontFamily.Monospace
}

/**
 * The reader's look and controls, in a sheet that leaves the page visible above it so changes can be seen as they
 * are made. Sliders apply when let go: each change lays the whole book out again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderSettingsSheet(
    prefs: ReaderPrefs, reflowable: Boolean, onChange: (ReaderPrefs) -> Unit, onDismiss: () -> Unit,
    rightToLeft: Boolean = false, onRightToLeft: (Boolean) -> Unit = {},
    fonts: FontChoices = FontChoices(),
    /** For a PDF: whether its text is shown reflowed (null for books that can't be). */
    reflowText: Boolean? = null, onReflowText: (Boolean) -> Unit = {},
    /** Reading aloud's settings, for the Voice tab. */
    voice: VoiceChoices? = null, startTab: Int = 0,
) {
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), scrimColor = Color.Black.copy(alpha = 0.12f)) {
        ReaderSettingsContent(prefs, reflowable, onChange, startTab = startTab, rightToLeft = rightToLeft, onRightToLeft = onRightToLeft, fonts = fonts,
            reflowText = reflowText, onReflowText = onReflowText, voice = voice)
    }
}

/** Imported fonts for the typeface row, and what adding or removing one does. [note] tells of files that weren't fonts. */
class FontChoices(
    val fonts: List<CustomFont> = emptyList(),
    val note: String? = null,
    val onAdd: () -> Unit = {},
    val onRemove: (CustomFont) -> Unit = {},
)

@Composable
internal fun ReaderSettingsContent(
    prefs: ReaderPrefs, reflowable: Boolean, onChange: (ReaderPrefs) -> Unit, startTab: Int = 0,
    rightToLeft: Boolean = false, onRightToLeft: (Boolean) -> Unit = {}, fonts: FontChoices = FontChoices(),
    reflowText: Boolean? = null, onReflowText: (Boolean) -> Unit = {},
    voice: VoiceChoices? = null,
) {
    var tab by rememberSaveable { mutableIntStateOf(startTab) }
    Column(Modifier.navigationBarsPadding()) {
        PrimaryTabRow(tab) {
            Tab(tab == 0, { tab = 0 }, text = { Text("Look") })
            Tab(tab == 1, { tab = 1 }, text = { Text("Controls") })
            if (voice != null) Tab(tab == 2, { tab = 2 }, text = { Text("Voice") })
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp)) {
            when {
                tab == 2 && voice != null -> VoiceTab(voice)
                tab == 1 -> ControlsTab(prefs, onChange)
                else -> LookTab(prefs, reflowable, onChange, rightToLeft, onRightToLeft, fonts, reflowText, onReflowText)
            }
        }
    }
}

@Composable
private fun LookTab(
    prefs: ReaderPrefs, reflowable: Boolean, onChange: (ReaderPrefs) -> Unit, rightToLeft: Boolean, onRightToLeft: (Boolean) -> Unit,
    fonts: FontChoices, reflowText: Boolean?, onReflowText: (Boolean) -> Unit,
) {
    val type = prefs.type
    fun setType(t: TypeSettings) = onChange(prefs.copy(type = t))

    Heading("Theme")
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (t in ReaderTheme.entries) ThemeSwatch(t, t == prefs.theme) { onChange(prefs.copy(theme = t)) }
    }

    if (!reflowable) {
        Spacer(Modifier.height(8.dp))
        SwitchRow("Recolour pages with the theme", "Type and drawings take the theme's colours; photos stay as they are",
            prefs.toneFixedPages) { onChange(prefs.copy(toneFixedPages = it)) }
        SwitchRow("Trim white margins", "Bigger print on PDFs and scans (comics are left whole)", prefs.trimMargins) {
            onChange(prefs.copy(trimMargins = it))
        }
        SwitchRow("Fill the width", "Taps and volume keys move down the page before turning it", prefs.fitWidth) {
            onChange(prefs.copy(fitWidth = it))
        }
        SwitchRow("Two pages side by side", "When the phone is turned sideways", prefs.spreads) { onChange(prefs.copy(spreads = it)) }
        Heading("This book")
        if (reflowText != null) ReflowRow(reflowText, onReflowText)
        SwitchRow("Read right to left", "For manga, and books in Arabic or Hebrew", rightToLeft, onRightToLeft)
        return
    }
    if (reflowText != null) {
        Heading("This book")
        ReflowRow(reflowText, onReflowText)
    }

    Heading("Typeface")
    val chosen = fonts.fonts.firstOrNull { it.id == type.customFont }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (f in ReaderFont.entries) FilterChip(
            chosen == null && f == type.font, { setType(type.copy(font = f, customFont = null)) },
            label = {
                Text("Aa", fontFamily = f.preview(), fontStyle = if (f == ReaderFont.BOOK) FontStyle.Italic else FontStyle.Normal, fontSize = 17.sp)
                Spacer(Modifier.width(6.dp)); Text(f.label)
            },
        )
        for (c in fonts.fonts) FilterChip(
            c == chosen, { setType(type.copy(customFont = c.id)) },
            label = { Text("Aa", fontFamily = c.preview(), fontSize = 17.sp); Spacer(Modifier.width(6.dp)); Text(c.name, maxLines = 1) },
        )
        AssistChip(fonts.onAdd, label = { Text("Add a font") }, leadingIcon = { Icon(Icons.Default.Add, null, Modifier.size(18.dp)) })
    }
    if (chosen != null) Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${chosen.name}: ${chosen.facesText()}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton({ fonts.onRemove(chosen) }) { Text("Remove") }
    }
    fonts.note?.let { Text(it, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }

    Heading("Size")
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton({ setType(type.copy(size = (type.size - 1).coerceAtLeast(TypeSettings.MIN_SIZE))) }) { Icon(Icons.Default.TextDecrease, "Smaller") }
        SettledSlider(type.size.toFloat(), TypeSettings.MIN_SIZE.toFloat()..TypeSettings.MAX_SIZE.toFloat(), Modifier.weight(1f)) {
            setType(type.copy(size = it.roundToInt()))
        }
        IconButton({ setType(type.copy(size = (type.size + 1).coerceAtMost(TypeSettings.MAX_SIZE))) }) { Icon(Icons.Default.TextIncrease, "Larger") }
        Text("${type.size}", Modifier.width(28.dp), style = MaterialTheme.typography.labelLarge)
    }

    LabelledSlider("Line spacing", "%.1f×".format(type.lineSpacing / 100f), type.lineSpacing.toFloat(),
        TypeSettings.LINE_SPACINGS.first.toFloat()..TypeSettings.LINE_SPACINGS.last.toFloat(), steps = 11) {
        setType(type.copy(lineSpacing = (it / 10).roundToInt() * 10))
    }
    LabelledSlider("Space between paragraphs", if (type.paragraphSpacing == 0) "none" else "%.1f lines".format(type.paragraphSpacing / 100f),
        type.paragraphSpacing.toFloat(), 0f..150f, steps = 5) { setType(type.copy(paragraphSpacing = (it / 25).roundToInt() * 25)) }
    LabelledSlider("Margins", "${prefs.margin} dp", prefs.margin.toFloat(),
        ReaderPrefs.MARGINS.first.toFloat()..ReaderPrefs.MARGINS.last.toFloat(), steps = 13) { onChange(prefs.copy(margin = (it / 4).roundToInt() * 4)) }

    SwitchRow("Justify", "Even right edges", type.justify) { setType(type.copy(justify = it)) }
    SwitchRow("Hyphenate", "Break long words at line ends", type.hyphenate) { setType(type.copy(hyphenate = it)) }
    SwitchRow("Indent paragraphs", null, type.indent) { setType(type.copy(indent = it)) }
    SwitchRow("Keep the book's own styles", "Its fonts, sizes and spacing, where these settings leave them", type.bookStyles) {
        setType(type.copy(bookStyles = it))
    }
    SwitchRow("Two pages side by side", "When the phone is turned sideways", prefs.spreads) { onChange(prefs.copy(spreads = it)) }
}

@Composable
private fun ControlsTab(prefs: ReaderPrefs, onChange: (ReaderPrefs) -> Unit) {
    Heading("Turning pages")
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (t in PageTurn.entries) FilterChip(t == prefs.turn, { onChange(prefs.copy(turn = t)) }, label = { Text(t.label) })
    }

    Heading("Tapping the page")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (l in TapLayout.entries) TapChoice(l, l == prefs.tapLayout, Modifier.weight(1f)) { onChange(prefs.copy(tapLayout = l)) }
    }
    Spacer(Modifier.height(8.dp))
    SwitchRow("Volume keys turn pages", "Down goes on, up goes back", prefs.volumeKeys) { onChange(prefs.copy(volumeKeys = it)) }
    SwitchRow("Keep the screen on", null, prefs.keepScreenOn) { onChange(prefs.copy(keepScreenOn = it)) }
    SwitchRow("Full screen", "Hide the phone's bars while reading", prefs.fullScreen) { onChange(prefs.copy(fullScreen = it)) }
    SwitchRow("Status line", "Time, chapter, battery and page under the text", prefs.statusBar) { onChange(prefs.copy(statusBar = it)) }

    Heading("Brightness")
    SwitchRow("Same as the phone", null, prefs.brightness < 0f) { system ->
        onChange(prefs.copy(brightness = if (system) -1f else 0.5f))
    }
    if (prefs.brightness >= 0f) {
        SettledSlider(prefs.brightness, 0.01f..1f, Modifier.fillMaxWidth()) { onChange(prefs.copy(brightness = it)) }
        Text("Tip: slide up and down along the left edge of the page to change it while reading.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun Heading(text: String) {
    Text(text, Modifier.padding(top = 14.dp, bottom = 8.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
internal fun SwitchRow(title: String, detail: String?, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChecked(!checked) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked, onChecked)
    }
}

/** A slider that moves freely under the finger and reports only where it is let go. */
@Composable
internal fun SettledSlider(value: Float, range: ClosedFloatingPointRange<Float>, modifier: Modifier, steps: Int = 0, onSettled: (Float) -> Unit) {
    var moving by remember(value) { mutableFloatStateOf(value) }
    Slider(moving, { moving = it }, modifier, valueRange = range, steps = steps, onValueChangeFinished = { onSettled(moving) })
}

@Composable
internal fun LabelledSlider(title: String, shown: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int, onSettled: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(shown, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SettledSlider(value, range, Modifier.fillMaxWidth(), steps, onSettled)
}

/** A small page in a theme's colours with "Aa" set on it. */
@Composable
private fun ThemeSwatch(theme: ReaderTheme, selected: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable(onClick = onClick)) {
        Box(
            Modifier.size(54.dp, 72.dp).clip(RoundedCornerShape(8.dp)).background(Color(theme.paper))
                .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.15f), RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (theme.textured) Canvas(Modifier.size(54.dp, 72.dp)) {
                // a hint of fibres, so the textured paper reads differently from plain sepia
                for (i in 0 until 7) drawLine(Color(theme.ink).copy(alpha = 0.06f), Offset(size.width * 0.1f, size.height * (0.12f + i * 0.13f)),
                    Offset(size.width * 0.9f, size.height * (0.15f + i * 0.12f)), 1.5f)
            }
            Text("Aa", color = Color(theme.ink), fontFamily = FontFamily.Serif, fontSize = 22.sp)
            if (selected) Icon(Icons.Default.Check, null, Modifier.align(Alignment.TopEnd).padding(3.dp).size(14.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Text(theme.label, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium)
    }
}

/** A tap layout drawn as a little phone with its zones coloured. */
@Composable
private fun TapChoice(layout: TapLayout, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val back = Color(0xFFE0A458); val forward = Color(0xFF6DB38C); val menu = Color(0xFF9E9E9E)
    val outline = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Column(modifier.clip(RoundedCornerShape(10.dp)).border(if (selected) 2.dp else 1.dp, outline, RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(44.dp, 72.dp)) {
            val n = 12
            val cw = size.width / n; val ch = size.height / n
            for (i in 0 until n) for (j in 0 until n) {
                val a = layout.action((i + 0.5f) * cw, (j + 0.5f) * ch, size.width, size.height)
                val c = when (a) { TapAction.BACK -> back; TapAction.FORWARD -> forward; TapAction.MENU -> menu }
                drawRect(c.copy(alpha = 0.55f), Offset(i * cw, j * ch), Size(cw + 0.5f, ch + 0.5f))
            }
            drawRoundRect(Color.Black.copy(alpha = 0.6f), cornerRadius = CornerRadius(6f, 6f), style = Stroke(2f))
        }
        Text(layout.label, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, maxLines = 3)
    }
}

/** The switch between a PDF's pages and its text reflowed. */
@Composable
private fun ReflowRow(on: Boolean, onChange: (Boolean) -> Unit) =
    SwitchRow("Reflow the text", "Laid out like an ebook at your type size, without running heads and page numbers", on, onChange)
