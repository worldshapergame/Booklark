package com.brainiac.booklark.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The catalog the app is built with: Mozilla's released models only, every file pinned, pairs through English. */
class TranslationCatalogTest {
    private val catalog = TranslationCatalog.BUILT_IN

    @Test fun onlyReleasedModelsOnePerPairEachWithEnglish() {
        assertTrue("a catalog of ${catalog.models.size} models", catalog.models.size >= 100)
        assertTrue(catalog.models.all { it.status == "Release" || it.status == "Release Android" })
        assertEquals(catalog.models.size, catalog.models.map { it.pair }.toSet().size)
        assertTrue(catalog.models.all { (it.from == "en") != (it.to == "en") })
        assertTrue(catalog.base.startsWith("https://") && catalog.base.endsWith("/"))
    }

    @Test fun everyFileIsPinnedAndEveryModelComplete() {
        for (m in catalog.models) {
            val kinds = m.files.map { it.kind }.toSet()
            assertTrue("${m.pair}: $kinds", kinds == setOf("model", "shortlist", "vocab") || kinds == setOf("model", "shortlist", "srcvocab", "trgvocab"))
            for (f in m.files) {
                assertTrue("${m.pair} ${f.kind}", f.size > 0 && f.download > 0 && f.download < f.size * 2)
                assertTrue("${m.pair} ${f.kind}", Regex("[0-9a-f]{64}").matches(f.sha256))
                assertTrue("${m.pair} ${f.kind}", f.path.startsWith("models/${m.pair}/") && f.path.endsWith(".gz"))
            }
            assertEquals("${m.pair}: one name per file", m.files.size, m.files.map { it.name }.toSet().size)
        }
    }

    @Test fun aPackFetchesEachPackedFileFromMozillasStorage() {
        val model = catalog.model("en", "it")!!
        val pack = catalog.pack(model)
        assertEquals("tr-en-it", pack.id)
        assertEquals("English to Italian", pack.name)
        assertEquals("MPL-2.0", pack.licence)
        val file = pack.files.first { it.path.startsWith("model.") }
        assertEquals("model.enit.intgemm.alphas.bin", file.path)
        assertEquals(catalog.base + model.file("model")!!.path, file.from)
        assertTrue(file.gzip in 1 until file.size)
        assertTrue(pack.download < pack.size)
    }

    @Test fun languagesGoDirectlyOrThroughEnglish() {
        assertEquals(listOf("en-it"), catalog.route("en", "it")!!.models.map { it.pair })
        assertEquals(listOf("it-en", "en-de"), catalog.route("it", "de")!!.models.map { it.pair })
        assertEquals(listOf("ja-en", "en-ko"), catalog.route("ja", "ko")!!.models.map { it.pair })
        assertEquals(listOf("hbs-en"), catalog.route("hr", "en")!!.models.map { it.pair })
        assertEquals(listOf("zh_hant-en"), catalog.route("zh-TW", "en")!!.models.map { it.pair })
        assertEquals(listOf("zh-en"), catalog.route("zh-Hans", "en")!!.models.map { it.pair })
        assertEquals(listOf("he-en"), catalog.route("iw", "en")!!.models.map { it.pair })
        assertTrue(catalog.route("it", "it-CH")!!.models.isEmpty())
        assertNull("no Klingon", catalog.route("tlh", "en"))
    }

    @Test fun theLanguagesOfferedAreNamed() {
        assertTrue("it" in catalog.targets && "en" in catalog.targets && "zh-Hant" in catalog.targets)
        assertTrue("sh" in catalog.sources && "ko" in catalog.sources)
        assertEquals("Italian", TranslationCatalog.name("it"))
        assertEquals("Serbo-Croatian", TranslationCatalog.name("hbs"))
        assertNotNull(catalog.model("tr-en-it"))
    }
}
