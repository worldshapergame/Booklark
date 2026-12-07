package com.worldshaper.bookworm

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.worldshaper.bookworm.core.reading.ReaderTheme
import com.worldshaper.bookworm.core.text.PageText
import com.worldshaper.bookworm.data.AnnotationEntity
import com.worldshaper.bookworm.data.MarkKind
import com.worldshaper.bookworm.doc.TocEntry
import com.worldshaper.bookworm.ui.reader.ContentsBody
import com.worldshaper.bookworm.ui.reader.MarkColors
import com.worldshaper.bookworm.ui.reader.MarkSheetContent
import com.worldshaper.bookworm.ui.reader.PageMap
import com.worldshaper.bookworm.ui.reader.Placed
import com.worldshaper.bookworm.ui.reader.SELECTION_KIND
import com.worldshaper.bookworm.ui.reader.SelectionBar
import com.worldshaper.bookworm.ui.reader.SelectionColor
import com.worldshaper.bookworm.ui.reader.SelectionHandle
import com.worldshaper.bookworm.ui.reader.drawMarks
import com.worldshaper.bookworm.ui.theme.BookwormTheme
import com.worldshaper.bookworm.speech.Listening
import com.worldshaper.bookworm.speech.Sleep
import com.worldshaper.bookworm.ui.reader.ListenBar
import com.worldshaper.bookworm.ui.reader.SAID_KIND
import com.worldshaper.bookworm.ui.reader.SAYING_KIND
import com.worldshaper.bookworm.ui.reader.SaidColor
import androidx.compose.foundation.layout.navigationBarsPadding
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

/** Marked passages, the selection and its bar, the mark sheet and the notes list, on a page set with Compose's own text. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = RobolectricDeviceQualifiers.Pixel7)
@OptIn(ExperimentalRoborazziApi::class)
class MarkingShots {
    @get:Rule val compose = createComposeRule()

    private val passage = "The orchard kept its silence the way an old house keeps the warmth of a fire long after the last log has " +
        "burned down. Maren walked between the rows with her hands in her coat, counting the trees she had planted with her father, " +
        "and the names he had given each of them."

    /** Where each letter of a laid-out paragraph is, like the page text MuPDF gives for a real page. */
    private fun textOf(l: TextLayoutResult): PageText {
        val s = l.layoutInput.text.text
        val boxes = FloatArray(s.length * 4)
        for (i in s.indices) {
            val b = l.getBoundingBox(i)
            boxes[i * 4] = b.left; boxes[i * 4 + 1] = b.top; boxes[i * 4 + 2] = b.right; boxes[i * 4 + 3] = b.bottom
        }
        return PageText(s, boxes)
    }

    private fun PageText.range(words: String) = text.indexOf(words).let { it until it + words.length }

    @Composable
    private fun MarkedPage(theme: ReaderTheme, picture: Boolean, select: String?, speaking: Pair<String, String>? = null, listening: Listening? = null) {
        var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
        var at by remember { mutableStateOf(Offset.Zero) }
        var barSize by remember { mutableStateOf(IntSize.Zero) }
        val page = layout?.let(::textOf)
        val ink = Color(theme.ink)
        val marks = page?.let { p ->
            if (speaking != null) listOf(
                Placed(null, SAID_KIND, SaidColor, p.rects(p.range(speaking.first))),
                Placed(null, SAYING_KIND, SaidColor, p.rects(p.range(speaking.second))),
                Placed(3, MarkKind.HIGHLIGHT, MarkColors[3], p.rects(p.range("the names he had given"))),
            )
            else listOfNotNull(
                Placed(1, MarkKind.HIGHLIGHT, MarkColors[0], p.rects(p.range("the warmth of a fire long after the last log has burned down.")), note = true),
                Placed(2, MarkKind.UNDERLINE, MarkColors[2], p.rects(p.range("counting the trees"))),
                Placed(3, MarkKind.HIGHLIGHT, MarkColors[3], p.rects(p.range("the names he had given"))),
                select?.let { Placed(null, SELECTION_KIND, SelectionColor, p.rects(p.range(it))) },
            )
        }.orEmpty()
        BookwormTheme {
            Box(Modifier.fillMaxSize().background(Color(if (picture) 0xFF2A2420.toInt() else theme.paper))) {
                Column(
                    Modifier.fillMaxSize().padding(if (picture) 10.dp else 0.dp).background(if (picture) Color.White else Color(theme.paper))
                        .padding(horizontal = 28.dp, vertical = 64.dp),
                ) {
                    Text("VII", Modifier.align(Alignment.CenterHorizontally), fontFamily = FontFamily.Serif, fontSize = 20.sp, color = ink)
                    Text("The Long Field", Modifier.padding(bottom = 22.dp).align(Alignment.CenterHorizontally), fontFamily = FontFamily.Serif, fontSize = 24.sp, color = ink)
                    Text(
                        "Spring came late to the valley that year, and the frost lay in the hollows until the first week of May.",
                        Modifier.padding(bottom = 12.dp), fontFamily = FontFamily.Serif, fontSize = 17.sp, lineHeight = 26.sp, color = ink, textAlign = TextAlign.Justify,
                    )
                    Text(
                        passage,
                        Modifier.padding(bottom = 12.dp).onGloballyPositioned { at = it.positionInRoot() }.drawWithContent {
                            // as in the reader: under reflowable type, multiplied over a picture of a page
                            val map = PageMap(0f, 0f, 1f, 0f, 0f)
                            if (!picture) drawMarks(marks, map, overPicture = false, dark = theme.dark)
                            drawContent()
                            if (picture) drawMarks(marks, map, overPicture = true, dark = false)
                        },
                        onTextLayout = { layout = it },
                        // set ragged: the test's letter boxes don't follow justified spacing (a real page's do)
                        fontFamily = FontFamily.Serif, fontSize = 17.sp, lineHeight = 26.sp, color = ink, textAlign = TextAlign.Start,
                    )
                    Text(
                        "Below the orchard the river ran high with snowmelt, loud enough to hear from the house at night.",
                        fontFamily = FontFamily.Serif, fontSize = 17.sp, lineHeight = 26.sp, color = ink, textAlign = TextAlign.Justify,
                    )
                }
                if (listening != null) Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 34.dp)) {
                    ListenBar(listening, 1.25f, {}, {}, {}, {}, {}, {}, {})
                }
                if (page != null && select != null) {
                    val rects = page.rects(page.range(select))
                    val first = rects.first()
                    val last = rects.last()
                    SelectionHandle(at + Offset(first[0], first[3]), start = true, onDrag = {}, onDone = {})
                    SelectionHandle(at + Offset(last[2], last[3]), start = false, onDrag = {}, onDone = {})
                    val gap = 14f * 2.625f
                    SelectionBar(
                        {}, {},
                        Modifier.align(Alignment.TopCenter)
                            .offset { IntOffset(0, (at.y + first[1] - gap - barSize.height).roundToInt()) }
                            .onSizeChanged { barSize = it },
                    )
                }
            }
        }
    }

    @Test fun selectingOverMarks() {
        compose.setContent { MarkedPage(ReaderTheme.SEPIA, picture = false, select = "Maren walked between the rows") }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/shots/reader_selection.png")
    }

    private val said = "Maren walked between the rows with her hands in her coat, counting the trees she had planted with her father, " +
        "and the names he had given each of them."

    @Test fun readingAloud() {
        val l = Listening(1, "The Silent Orchard", "Ada Brennan", playing = true, waiting = false, utterance = null,
            sleep = Sleep.After(30, android.os.SystemClock.elapsedRealtime() + 12 * 60_000L))
        compose.setContent { MarkedPage(ReaderTheme.PAPER, picture = false, select = null, speaking = said to "counting", listening = l) }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/shots/reader_listening.png")
    }

    @Test fun readingAloudAtNight() {
        val l = Listening(1, "The Silent Orchard", "Ada Brennan", playing = false, waiting = false, utterance = null,
            problem = "No voice for Japanese: read with the English one")
        compose.setContent { MarkedPage(ReaderTheme.NIGHT, picture = false, select = null, speaking = said to "counting", listening = l) }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/shots/reader_listening_night.png")
    }

    @Test fun readingAloudAPdfPage() {
        val l = Listening(1, "The Silent Orchard", "Ada Brennan", playing = true, waiting = true, utterance = null)
        compose.setContent { MarkedPage(ReaderTheme.DAY, picture = true, select = null, speaking = said to "counting", listening = l) }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/shots/reader_listening_pdf.png")
    }

    @Test fun marksAtNight() {
        compose.setContent { MarkedPage(ReaderTheme.NIGHT, picture = false, select = null) }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/shots/reader_marks_night.png")
    }

    @Test fun marksOnAPdfPage() {
        compose.setContent { MarkedPage(ReaderTheme.DAY, picture = true, select = null) }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/shots/reader_marks_pdf.png")
    }

    private val notes = listOf(
        AnnotationEntity(1, 1, "page:20", 0.06f, "the warmth of a fire long after the last log has burned down.", "", "",
            MarkKind.HIGHLIGHT, MarkColors[0], "Like grief — it stays in the walls."),
        AnnotationEntity(2, 1, "page:20", 0.06f, "counting the trees she had planted with her father", "", "", MarkKind.UNDERLINE, MarkColors[2]),
        AnnotationEntity(3, 1, "page:77", 0.24f, "Nobody plants an orchard for themselves.", "", "", MarkKind.HIGHLIGHT, MarkColors[1],
            "Compare with the letter in chapter IX."),
        AnnotationEntity(4, 1, "page:210", 0.66f, "the storm took the oldest pear", "", "", MarkKind.STRIKE, MarkColors[3]),
    )

    @Test fun markSheet() {
        compose.setContent {
            BookwormTheme {
                Box(Modifier.fillMaxSize().background(Color(0xFF2A2420))) {
                    Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
                        Column(Modifier.padding(top = 24.dp)) { MarkSheetContent(notes[0], {}, {}, {}, {}, {}) }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/shots/reader_mark_sheet.png")
    }

    @Test fun notesTab() {
        val toc = listOf(TocEntry("I · The Letter", 0, 0), TocEntry("VII · The Long Field", 60, 0), TocEntry("XII · The Storm", 200, 0))
        compose.setContent {
            BookwormTheme {
                Box(Modifier.fillMaxSize().background(Color(0xFF2A2420))) {
                    Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
                        Column(Modifier.padding(top = 16.dp)) {
                            ContentsBody(
                                toc, emptyList(), emptyMap(), 133, 133, {}, {},
                                notes, mapOf(1L to 20, 2L to 20, 3L to 77, 4L to 210), {}, {}, startTab = 2,
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/shots/reader_notes.png")
    }
}
