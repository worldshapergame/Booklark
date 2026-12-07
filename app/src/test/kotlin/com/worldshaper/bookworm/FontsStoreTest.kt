package com.worldshaper.bookworm

import com.worldshaper.bookworm.core.reading.CustomFont
import com.worldshaper.bookworm.core.reading.ReaderCss
import com.worldshaper.bookworm.core.reading.ReaderTheme
import com.worldshaper.bookworm.core.reading.TypeSettings
import com.worldshaper.bookworm.data.Fonts
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Fonts brought in from files, grouped into families (uses fonts installed on the machine running the tests). */
class FontsStoreTest {
    private val liberation = File("/usr/share/fonts/truetype/liberation")
    private fun lib(name: String) = File(liberation, "$name.ttf")

    @Test fun facesGatherIntoFamiliesAndGoAgain() = runBlocking<Unit> {
        val serif = listOf("LiberationSerif-Regular", "LiberationSerif-Bold", "LiberationSerif-Italic", "LiberationSerif-BoldItalic").map(::lib)
        assumeTrue("Liberation fonts aren't installed here", (serif + lib("LiberationMono-Regular")).all { it.isFile })
        val dir = Files.createTempDirectory("fonts").toFile()
        val fonts = Fonts(dir)

        for (f in serif) fonts.add(f.name) { f.inputStream() }
        fonts.add("again.ttf") { serif[0].inputStream() }
        val mono = fonts.add("mono.ttf") { lib("LiberationMono-Regular").inputStream() }
        assertEquals("Liberation Mono", mono.name)

        val families = fonts.families.value
        assertEquals(listOf("Liberation Mono", "Liberation Serif"), families.map { it.name })
        val s = families[1]
        assertEquals(CustomFont.idOf("Liberation Serif"), s.id)
        assertEquals(listOf(false to false, true to false, false to true, true to true), s.faces.map { it.bold to it.italic })
        assertEquals("the same file twice is kept once", 5, dir.listFiles()!!.size)
        assertTrue(s.faces.all { CustomFont.safePath(it.path) })

        // the style sheet gets all four faces
        val css = ReaderCss.build(TypeSettings(customFont = s.id), ReaderTheme.DAY, s)
        assertEquals(4, Regex("@font-face").findAll(css).count())

        // a scanned family again from the folder is the same
        assertEquals(families, Fonts(dir).also { it.refresh() }.families.value)

        val problem = runCatching { fonts.add("notes.txt") { "hello".byteInputStream() } }.exceptionOrNull()
        assertEquals("notes.txt isn't a TrueType or OpenType font", problem?.message)
        assertEquals(5, dir.listFiles()!!.size)

        fonts.remove(s.id)
        assertEquals(listOf("Liberation Mono"), fonts.families.value.map { it.name })
        assertEquals(1, dir.listFiles()!!.size)
        dir.deleteRecursively()
    }
}
