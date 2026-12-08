package com.brainiac.booklark.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Translations are kept across runs of the app, and a file cut short loses only what was being written. */
class TranslationCacheTest {
    @get:Rule val tmp = TemporaryFolder()
    private val catalog = testCatalog()
    private val enIt = catalog.route("en", "it")!!
    private val deIt = catalog.route("de", "it")!!

    @Test fun whatIsPutIsThereNextTime() {
        val file = tmp.root.resolve("book/it.cache")
        val key = TranslationCache.Key.of(enIt, true, "Hello <b x=\"0\">world</b>")
        TranslationCache(file).use { it.put(key, "Ciao <b x=\"0\">mondo</b>") }
        TranslationCache(file).use { cache ->
            assertEquals("Ciao <b x=\"0\">mondo</b>", cache[key])
            assertEquals(1, cache.size)
        }
    }

    @Test fun theKeyDependsOnTextRouteAndKind() {
        val a = TranslationCache.Key.of(enIt, true, "Hello")
        assertEquals(a, TranslationCache.Key.of(enIt, true, "Hello"))
        assertNotEquals(a, TranslationCache.Key.of(enIt, false, "Hello"))
        assertNotEquals(a, TranslationCache.Key.of(enIt, true, "Hello!"))
        assertNotEquals(a, TranslationCache.Key.of(deIt, true, "Hello"))
        val newer = enIt.copy(models = listOf(enIt.models.single().let { m ->
            m.copy(files = m.files.map { if (it.kind == TranslationFile.MODEL) it.copy(sha256 = "d".repeat(64)) else it })
        }))
        assertNotEquals("a new model translates afresh", a, TranslationCache.Key.of(newer, true, "Hello"))
    }

    @Test fun aRecordCutShortIsDroppedAndTheFileGoesOn() {
        val file = tmp.root.resolve("it.cache")
        val one = TranslationCache.Key.of(enIt, false, "one")
        val two = TranslationCache.Key.of(enIt, false, "two")
        TranslationCache(file).use { it.put(one, "uno"); it.put(two, "due") }
        file.writeBytes(file.readBytes().copyOf(file.length().toInt() - 2))
        TranslationCache(file).use { cache ->
            assertEquals("uno", cache[one])
            assertNull(cache[two])
            cache.put(two, "due")
        }
        TranslationCache(file).use { cache -> assertEquals("due", cache[two]); assertEquals(2, cache.size) }
    }

    @Test fun aFileThatIsntACacheIsStartedAgain() {
        val file = tmp.root.resolve("it.cache").apply { writeText("not a cache at all") }
        val key = TranslationCache.Key.of(enIt, false, "one")
        TranslationCache(file).use { assertEquals(0, it.size); it.put(key, "uno") }
        TranslationCache(file).use { assertEquals("uno", it[key]) }
    }
}
