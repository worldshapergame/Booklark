package com.brainiac.booklark.translate

import org.junit.Assert.assertEquals
import org.junit.Test

/** What is translated in a book's XHTML, and that putting translations back leaves the rest as it was. */
class BlocksTest {
    private fun runs(xhtml: String) = Blocks.split(xhtml).map { xhtml.substring(it.start, it.end) }

    private val chapter = """
        <?xml version="1.0" encoding="utf-8"?>
        <!DOCTYPE html>
        <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
        <head><title>Chapter One</title><style>p { text-indent: 1em; }</style></head>
        <body>
          <h1 id="c1">Chapter <i>One</i></h1>
          <p class="first">It was a <b>bright</b> cold day in April<a href="#n1" epub:type="noteref"><sup>1</sup></a>.</p>
          <p>   The clocks were striking thirteen.   </p>
          <p class="center">* * *</p>
          <p><img src="pic.jpg" alt="A clock"/></p>
          <aside epub:type="footnote" id="n1"><p>1. A cold month.</p></aside>
        </body>
        </html>
    """.trimIndent()

    @Test fun headingsAndParagraphsAreRunsWithTheirInlineMarkup() {
        assertEquals(
            listOf(
                "Chapter <i>One</i>",
                "It was a <b>bright</b> cold day in April<a href=\"#n1\" epub:type=\"noteref\"><sup>1</sup></a>.",
                "The clocks were striking thirteen.",
                "1. A cold month.",
            ),
            runs(chapter),
        )
    }

    @Test fun puttingBackChangesOnlyTheRuns() {
        val blocks = Blocks.split(chapter)
        assertEquals("nothing replaced is the document byte for byte", chapter, Blocks.join(chapter, blocks) { null })
        val joined = Blocks.join(chapter, blocks) { "[$it]" }
        assertEquals(
            chapter.replace("Chapter <i>One</i></h1>", "[0]</h1>")
                .replace("It was a <b>bright</b> cold day in April<a href=\"#n1\" epub:type=\"noteref\"><sup>1</sup></a>.", "[1]")
                .replace("The clocks were striking thirteen.", "[2]")
                .replace("1. A cold month.", "[3]"),
            joined,
        )
        assertEquals("the spaces around a run stay", true, joined.contains("<p>   [2]   </p>"))
    }

    @Test fun anInlineElementAroundABlockIsNotCut() {
        assertEquals(listOf("One", "Two"), runs("""<body><a href="x.html"><p>One</p> Two</a></body>"""))
        assertEquals(listOf("Lead", "Inside", "after"), runs("""<div><span class="x">Lead<div>Inside</div>after</span></div>"""))
    }

    @Test fun textAroundNestedBlocksIsTranslatedApart() {
        assertEquals(
            listOf("Fruit", "Apple", "and more"),
            runs("<ul><li>Fruit<ul><li>Apple</li></ul>and more</li></ul>"),
        )
        assertEquals(listOf("Name", "Age", "Anna"), runs("<table><tr><th>Name</th><th>Age</th></tr><tr><td>Anna</td><td>42</td></tr></table>"))
    }

    @Test fun whatIsntProseIsLeftAlone() {
        val doc = """
            <body>
            <script>var hello = "world";</script>
            <p>Seen <code>x = 1</code> here.</p>
            <pre>  keep   this  </pre>
            <svg xmlns="http://www.w3.org/2000/svg"><text>Label</text></svg>
            <math><mi>x</mi></math>
            <p translate="no">Proper Name Ltd</p>
            <p class="lead notranslate">Also kept</p>
            <p>漢字<ruby>東京<rt>とうきょう</rt></ruby>です</p>
            <p>12</p>
            </body>
        """.trimIndent()
        // ruby is cut where its reading starts, before its own start tag, so each part is whole
        assertEquals(listOf("Seen <code>x = 1</code> here.", "漢字", "東京", "です"), runs(doc))
    }

    @Test fun selfClosedAndVoidTagsStayInTheirRun() {
        assertEquals(
            listOf("Text<a id=\"p5\"/> goes on<br/>to the next line"),
            runs("<p>Text<a id=\"p5\"/> goes on<br/>to the next line</p>"),
        )
    }

    @Test fun aGreaterThanInsideAnAttributeIsPartOfTheTag() {
        assertEquals(listOf("<span title=\"a > b\">Hi</span> there"), runs("<p><span title=\"a > b\">Hi</span> there</p>"))
    }

    @Test fun commentsAndCdataEndARun() {
        assertEquals(listOf("One", "two"), runs("<p>One <!-- a note --> two</p>"))
    }

    @Test fun aFictionBookIsReadByItsSectionsTitlesAndVerses() {
        val fb2 = """
            <?xml version="1.0" encoding="UTF-8"?>
            <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
            <description><title-info><book-title>The Book</book-title><annotation><p>About it.</p></annotation><lang>en</lang></title-info></description>
            <body>
            <title><p>Chapter One</p></title>
            <section>
            <epigraph><p>Be brave.</p><text-author>Somebody Wise</text-author></epigraph>
            <p>It was <emphasis>cold</emphasis><a l:href="#n1" type="note">[1]</a>.</p>
            <empty-line/>
            <poem><stanza><v>Roses are red,</v><v>violets are blue</v></stanza></poem>
            <image l:href="#pic"/>
            </section>
            </body>
            <binary id="pic" content-type="image/png">iVBORw0KGgo</binary>
            </FictionBook>
        """.trimIndent()
        assertEquals(
            listOf(
                "Chapter One", "Be brave.", "Somebody Wise", "It was <emphasis>cold</emphasis><a l:href=\"#n1\" type=\"note\">[1]</a>.",
                "Roses are red,", "violets are blue",
            ),
            runs(fb2),
        )
    }

    @Test fun aFragmentWithoutBodyStillHasRuns() {
        assertEquals(listOf("Plain words", "More"), runs("Plain words<p>More</p>"))
    }
}
