package com.brainiac.booklark.vision

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OcrPacksTest {
    @Test
    fun everyFileIsPinnedAndChecked() {
        val revision = Regex("""https://huggingface\.co/PaddlePaddle/[\w.-]+/resolve/[0-9a-f]{40}/[\w.]+""")
        for (pack in OcrPacks.ALL) {
            assertEquals("Apache-2.0", pack.licence)
            assertTrue(pack.files.any { it.path == pack.licenceFile }, pack.id)
            for (f in pack.files) {
                assertTrue(f.from != null && revision.matches(f.from!!), "${pack.id}/${f.path} from ${f.from}")
                assertTrue(Regex("[0-9a-f]{64}").matches(f.sha256) && f.size > 0, "${pack.id}/${f.path}")
            }
            assertEquals(pack.files.size, pack.files.map { it.path }.toSet().size)
        }
        assertEquals(OcrPacks.ALL.size, OcrPacks.ALL.map { it.id }.toSet().size)
        assertTrue(OcrPacks.SCRIPTS.all { s -> s.pack.files.map { it.path }.containsAll(listOf(OcrPacks.RECOGNIZER, OcrPacks.RECOGNIZER_CONFIG)) })
    }

    @Test
    fun aLanguageGetsTheRecogniserForItsScript() {
        assertNull(OcrPacks.scriptFor("en"))
        assertNull(OcrPacks.scriptFor("ja"))
        assertNull(OcrPacks.scriptFor(null))
        assertEquals("ocr-eslav", OcrPacks.scriptFor("ru")?.id)
        assertEquals("ocr-eslav", OcrPacks.scriptFor("uk-UA")?.id)
        assertEquals("ocr-cyrillic", OcrPacks.scriptFor("sr")?.id)
        assertEquals("ocr-korean", OcrPacks.scriptFor("ko_KR")?.id)
        assertEquals("ocr-el", OcrPacks.scriptFor("el")?.id)
        assertEquals("ocr-arabic", OcrPacks.scriptFor("fa")?.id)
        assertEquals("ocr-devanagari", OcrPacks.scriptFor("hi")?.id)
        // no language is claimed twice
        val all = OcrPacks.SCRIPTS.flatMap { it.languages }
        assertEquals(all.size, all.toSet().size)
    }
}
