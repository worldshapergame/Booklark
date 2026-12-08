package com.brainiac.booklark.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs go to Bergamot with stand-ins for their tags, and come back with the tags as they were written. */
class MarkupTest {
    private val run = """He said &ldquo;<i class="x">hi</i>&rdquo; &amp; left<a href="#n1" id="r1"><sup>1</sup></a><br/>next &#x2014; &#233;t&eacute;"""

    @Test fun tagsGoAsNumberedStandInsAndReferencesAsCharacters() {
        val e = Markup.encode(run)
        assertEquals("""He said “<i x="0">hi</i>” &amp; left<img x="1"><br x="2">next — été""", e.html)
        assertEquals("a note's number isn't in the words", "He said “hi” & left next — été", e.plain)
        assertEquals(listOf("""<i class="x">""", """<a href="#n1" id="r1"><sup>1</sup></a>""", "<br/>"), e.tags)
    }

    @Test fun tagsComeBackAsWrittenWhereverTheTranslationPutsThem() {
        val e = Markup.encode(run)
        val back = e.decode("""<img x="1"> Lui disse “<i x="0">ciao</i> <i x="0">bello</i>” &amp; uscì<br x="2">dopo""")
        assertEquals(
            """<a href="#n1" id="r1"><sup>1</sup></a> Lui disse “<i class="x">ciao</i> <i class="x">bello</i>” &amp; uscì<br/>dopo""",
            back,
        )
    }

    @Test fun aNoteNumberCodeAndWhatIsntToBeTranslatedGoWhole() {
        val e = Markup.encode("""Run <code>ls -l</code>, see<a href="#n2"><sup>2</sup></a> and <span translate="no">Booklark</span> or <b>this</b>.""")
        assertEquals("""Run <img x="0">, see<img x="1"> and <img x="2"> or <b x="3">this</b>.""", e.html)
        assertEquals(listOf("<code>ls -l</code>", """<a href="#n2"><sup>2</sup></a>""", """<span translate="no">Booklark</span>""", "<b>"), e.tags)
        assertEquals(
            """Esegui <code>ls -l</code>, vedi<a href="#n2"><sup>2</sup></a> e <span translate="no">Booklark</span> o <b>questo</b>.""",
            e.decode("""Esegui <img x="0">, vedi<img x="1"> e <img x="2"> o <b x="3">questo</b>."""),
        )
    }

    @Test fun aSelfClosedElementGoesAsAPictureStandIn() {
        val e = Markup.encode("""Text<a id="p5"/> more""")
        assertEquals("""Text<img x="0"> more""", e.html)
        assertEquals("""Testo<a id="p5"/> altro""", e.decode("""Testo<img x="0"> altro"""))
    }

    @Test fun whatSomethingPointsToComesBackWhenTheTranslationLostIt() {
        val e = Markup.encode("""<span id="p5">First</span> words<a href="#n1"><sup>1</sup></a> <code>x</code><img src="a.png" alt=""/> <b>end</b>""")
        // the page's start as an empty element where the run starts, the note's number and the picture at its end
        assertEquals(
            """<span id="p5"></span>PRIME PAROLE x FINE<a href="#n1"><sup>1</sup></a><img src="a.png" alt=""/>""",
            e.kept("PRIME PAROLE x FINE", words = true),
        )
        // translated as markup, code that went missing comes back too; what is there stays where it is
        assertEquals(
            """<span id="p5">Prime</span> parole<a href="#n1"><sup>1</sup></a> fine<code>x</code><img src="a.png" alt=""/>""",
            e.decode("""<span x="0">Prime</span> parole<img x="1"> fine"""),
        )
    }

    @Test fun aStopWrittenTwiceBesideANotesNumberIsWrittenOnce() {
        val e = Markup.encode("""<a href="#r1">1</a>. His father had been a fisherman too.""")
        assertEquals("""<a href="#r1">1</a>. Anche suo padre era un pescatore.""", e.decode("""<img x="0">. . Anche suo padre era un pescatore."""))
        // a spaced ellipsis in the book stays
        val dots = Markup.encode("""Wait. . . and see<a href="#n1"><sup>1</sup></a>.""")
        assertEquals("""Aspetta. . . e vedi<a href="#n1"><sup>1</sup></a>.""", dots.decode("""Aspetta. . . e vedi<img x="0">."""))
    }

    @Test fun aCopyOfMarkupLosesItsIds() {
        assertEquals(
            """<span>Uno</span> <a href="#n1"><sup>1</sup></a> <i class="x">due</i><a/>""",
            Markup.withoutIds("""<span id="p5">Uno</span> <a href="#n1" id='r1'><sup>1</sup></a> <i class="x" xml:id="q">due</i><a id="z"/>"""),
        )
    }

    @Test fun whatCantBePutBackIsRefused() {
        val e = Markup.encode("""<b class="k">bold</b> text""")
        assertNull("a stand-in that isn't one of ours", e.decode("""<b x="7">grassetto</b> testo"""))
        assertNull("a tag without its number", e.decode("""<b>grassetto</b> testo"""))
        assertNull("tags that don't nest", e.decode("""<b x="0">grassetto testo"""))
        assertNull("a comment", e.decode("""<b x="0">grassetto</b><!-- x --> testo"""))
    }

    @Test fun wellFormedMeansNestedTagsAndRealReferences() {
        assertTrue(Markup.wellFormed("""a <b>b <i>c</i></b> &amp; &#160; &eacute;<br/>"""))
        assertFalse(Markup.wellFormed("a <b>b <i>c</b></i>"))
        assertFalse(Markup.wellFormed("a & b"))
        assertFalse(Markup.wellFormed("a < b"))
        assertFalse(Markup.wellFormed("<b>open"))
    }

    @Test fun referencesAreSpelledOutAndTextEscaped() {
        assertEquals("“é” &unknown; © ", Markup.decode("&ldquo;&#233;&#x201D; &unknown; &copy;&nbsp;"))
        assertEquals("a &amp; b &lt;c&gt;", Markup.escape("a & b <c>"))
    }
}
