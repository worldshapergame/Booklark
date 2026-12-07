package com.brainiac.booklark.voices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only voices whose model card allows selling them are offered; anything unclear keeps a voice out. */
class PiperLicencesTest {
    private fun card(licence: String, training: String = "Trained from scratch.") = """
        # Model card for test (medium)

        * Language: it_IT (Italian, Italy)
        * Speakers: 1

        ## Dataset

        * URL: https://example.org/data
        * License: $licence

        ## Training

        $training
    """.trimIndent()

    @Test fun openLicencesAreAllowed() {
        for (l in listOf("CC0", "CC0 1.0 Universal", "public domain", "CC BY 4.0", "CC-BY-4.0", "CC-BY-SA 4.0 International",
                "https://creativecommons.org/licenses/by/4.0/", "Attribution-ShareAlike 4.0 International", "Apache 2.0",
                "apache-2.0", "MIT", "http://unlicense.org", "AGPLv3", "GPL 2.0", "Creative Commons Attribution 4.0")) {
            assertTrue(l, PiperLicences.read(card(l)).allowed)
        }
    }

    @Test fun anythingNotForSellingOrUnclearIsRefused() {
        for (l in listOf("CC BY-NC 4.0", "CC BY-NC-SA 4.0", "https://creativecommons.org/licenses/by-nc-sa/4.0/deed.en",
                "cc-by-nc-4.0", "Non-commercial use (see https://www.data-baker.com/)", "See URL", "See dataset URL",
                "Unknown", "**None.** The dataset has no license", "All rights reserved", "NewGenLTU Open RAIL-D License 1.0",
                "https://www.cstr.ed.ac.uk/projects/blizzard/2013/lessac_blizzard2013/license.html",
                "https://www.iitm.ac.in/donlab/indictts/downloads/license.pdf", "See CMU License below", "Some other licence")) {
            assertFalse(l, PiperLicences.read(card(l)).allowed)
        }
    }

    @Test fun everyLicenceNamedMustAllowIt() {
        val c = PiperLicences.read(card("CC0") + "\n\n* License: CC BY-NC-SA 4.0\n")
        assertEquals(listOf("CC0", "CC BY-NC-SA 4.0"), c.licences)
        assertFalse(c.allowed)
        assertFalse(PiperLicences.read("# Model card\n\nNo licence here.").allowed)
    }

    @Test fun aLicenceUnderItsOwnHeadingIsRead() {
        val c = PiperLicences.read("---\nlicense: mit\n---\n# Voice\n\n## License\n\nMIT\n")
        assertEquals(listOf("mit", "MIT"), c.licences)
        assertTrue(c.allowed)
    }

    @Test fun theBaseItWasFinetunedFromIsFound() {
        assertEquals("the rdh base model (medium quality; nl_BE, one Flemish speaker, CC0), with MRD and SDP.",
            PiperLicences.read(card("CC0", "Finetuned from the rdh base model (medium quality; nl_BE, one Flemish speaker, CC0), with MRD and SDP.")).base)
        assertEquals("the hifi_tts_92 base model (medium quality), which was",
            PiperLicences.read(card("CC0", "Finetuned for 150 epochs from the hifi_tts_92 base model (medium quality), which was")).base)
        assertEquals("an unreleased voice which had 2500 epochs. This is my voice.",
            PiperLicences.read(card("CC0", "US English male voice. Finetuned for an additional 1000 epochs from an unreleased voice which had 2500 epochs. This is my voice.")).base)
        assertEquals("v1 of this voice (`epoch=3206.ckpt`), full-model fine-tune",
            PiperLicences.read(card("MIT", "* **Base model:** v1 of this voice (`epoch=3206.ckpt`), full-model fine-tune")).base)
        // what other voices were made from this one is not its base
        assertNull(PiperLicences.read(card("CC BY 4.0", "Trained from scratch. An en_US voice finetuned from it on 0.9 hours matched.")).base)
        assertNull(PiperLicences.read(card("CC0")).base)
    }

    @Test fun licencesAreNamedInShort() {
        assertEquals("CC BY-SA 4.0", PiperLicences.short("Attribution-ShareAlike 4.0 International"))
        assertEquals("CC BY 4.0", PiperLicences.short("https://creativecommons.org/licenses/by/4.0/"))
        assertEquals("CC BY 4.0", PiperLicences.short("CC BY 4.0 (Hi-Fi Multi-Speaker English TTS Dataset, NVIDIA Corporation)"))
        assertEquals("CC BY 4.0", PiperLicences.short("The model weights are released under CC BY 4.0, following the license of the NST training data."))
        assertEquals("CC BY-SA 3.0", PiperLicences.short("CC BY-SA 3.0 ES"))
        assertEquals("CC BY-SA 4.0", PiperLicences.short("http://creativecommons.org/licenses/by-sa/4.0/"))
        assertEquals("CC BY 3.0", PiperLicences.short("http://creativecommons.org/licenses/by/3.0/"))
        assertEquals("CC BY", PiperLicences.short("CC-BY (META-SHARE \"Available - Unrestricted Use\")"))
        assertEquals("CC0", PiperLicences.short("CC0 1.0 Universal"))
        assertEquals("Public domain", PiperLicences.short("public domain"))
        assertEquals("Apache 2.0", PiperLicences.short("https://www.apache.org/licenses/LICENSE-2.0.txt"))
        assertEquals("MIT", PiperLicences.short("mit"))
        assertEquals("Unlicense", PiperLicences.short("http://unlicense.org"))
        assertEquals("AGPL 3.0", PiperLicences.short("AGPLv3"))
        // every licence of every voice offered has a short name
        val known = setOf("CC0", "Public domain", "Unlicense", "AGPL 3.0", "GPL", "Apache 2.0", "MIT")
        for (l in PiperCatalog.BUILT_IN.voices.flatMap { it.licences }) {
            val s = PiperLicences.short(l)
            assertTrue("$l: $s", s in known || s.matches(Regex("CC BY(-SA)?( \\d\\.\\d)?")))
        }
    }
}
