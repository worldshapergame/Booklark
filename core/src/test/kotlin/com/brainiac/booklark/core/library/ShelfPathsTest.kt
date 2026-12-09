package com.brainiac.booklark.core.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfPathsTest {
    private val tree = FolderTree(
        listOf(
            FolderNode(1, null, "Novels"),
            FolderNode(2, 1, "Tolkien"),
            FolderNode(3, null, "novels"), // the same name but for case, made later
            FolderNode(4, null, "What: now? <yes>"),
        ),
    )

    @Test fun booksGoInTheirFoldersUnderTheirNames() {
        val paths = ShelfPaths.of(
            listOf(
                ShelvedBook(10, 2, "The Hobbit", "J. R. R. Tolkien", "EPUB"),
                ShelvedBook(11, null, "Notes", null, "pdf"),
                ShelvedBook(12, 3, "Emma", "Jane Austen", "epub"),
                ShelvedBook(13, 4, "A/B", "C\\D", "cbz"),
            ),
            tree,
        )
        assertEquals("Novels/Tolkien/The Hobbit - J. R. R. Tolkien.epub", paths[10])
        assertEquals("Notes.pdf", paths[11])
        assertEquals("novels (2)/Emma - Jane Austen.epub", paths[12])
        assertEquals("What- now yes/A-B - C-D.cbz", paths[13])
    }

    @Test fun namesNeverClashAndStayPut() {
        val books = listOf(
            ShelvedBook(5, 1, "Emma", null, "epub"),
            ShelvedBook(3, 1, "emma", null, "epub"),
            ShelvedBook(4, 1, "Emma", null, "pdf"),
        )
        val paths = ShelfPaths.of(books, tree)
        // the oldest (lowest id) keeps the plain name
        assertEquals("Novels/emma.epub", paths[3])
        assertEquals("Novels/Emma.pdf", paths[4])
        assertEquals("Novels/Emma (2).epub", paths[5])
        assertEquals("the same library, the same paths", paths, ShelfPaths.of(books.reversed(), tree))
    }

    @Test fun aBookInAFolderThatIsGoneIsAtTheTop() {
        assertEquals("X.txt", ShelfPaths.of(listOf(ShelvedBook(1, 99, "X", " ", "txt")), tree)[1])
    }

    @Test fun safeNames() {
        assertEquals("Untitled", ShelfPaths.of(listOf(ShelvedBook(1, null, "  ", null, "epub")), tree)[1]!!.removeSuffix(".epub"))
        assertEquals("_CON.txt", ShelfPaths.safe("CON.txt", 80))
        assertEquals("a b", ShelfPaths.safe("a\u0000\nb...", 80))
        val long = ShelfPaths.safe("x".repeat(300), 120)
        assertEquals(120, long.length)
        assertTrue(ShelfPaths.safe(". .hidden. ", 80).first() != '.')
    }
}
