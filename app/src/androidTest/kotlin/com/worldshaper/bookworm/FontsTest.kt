package com.worldshaper.bookworm

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.worldshaper.bookworm.core.reading.ReaderCss
import com.worldshaper.bookworm.core.reading.ReaderFont
import com.worldshaper.bookworm.core.reading.ReaderTheme
import com.worldshaper.bookworm.core.reading.TypeSettings
import com.worldshaper.bookworm.doc.MuBook
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** On a real Android: a font brought in from a file is the one MuPDF sets the book in. */
@RunWith(AndroidJUnit4::class)
class FontsTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BookwormApp
    private val graph get() = app.graph

    @Test fun aFontBroughtInSetsTheBook() = runBlocking<Unit> {
        val mono = listOf("DroidSansMono.ttf", "CutiveMono.ttf", "NotoSansMono-Regular.ttf").map { File("/system/fonts", it) }.firstOrNull { it.isFile }
        assumeTrue("no monospaced font on this phone", mono != null)
        val font = graph.fonts.add(mono!!.name) { mono.inputStream() }
        assertTrue(graph.fonts.families.value.any { it.id == font.id })
        try {
            val dir = File(app.cacheDir, "fixtures-fonts").apply { deleteRecursively(); mkdirs() }
            MuBook.open(Fixtures.all(dir).getValue("epub"), "application/epub+zip").use { mu ->
                // how wide an "i" is next to an "m": about 1 in a monospaced font, much less in a serif
                suspend fun iToM(css: String): Float {
                    mu.layout(360f, 560f, 11f, css)
                    val t = mu.text(0)
                    val at = t.text.indexOf("quiet morning")
                    assertTrue(t.text, at >= 0)
                    fun width(i: Int) = t.rects(i..i).single().let { it[2] - it[0] }
                    return width(at + 2) / width(at + 6)
                }
                val serif = iToM(ReaderCss.build(TypeSettings(font = ReaderFont.SERIF), ReaderTheme.DAY))
                val custom = iToM(ReaderCss.build(TypeSettings(customFont = font.id), ReaderTheme.DAY, font))
                assertTrue("serif i/m = $serif", serif < 0.6f)
                assertEquals("the imported font's i/m", 1f, custom, 0.06f)
            }
        } finally {
            graph.fonts.remove(font.id)
        }
        assertTrue(graph.fonts.families.value.none { it.id == font.id })
    }
}
