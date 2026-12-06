package com.worldshaper.bookworm.core

import com.worldshaper.bookworm.core.cover.CoverDesign
import com.worldshaper.bookworm.core.format.BookFormat
import com.worldshaper.bookworm.core.library.FolderImportPlan
import com.worldshaper.bookworm.core.library.FolderNode
import com.worldshaper.bookworm.core.library.FolderTree
import com.worldshaper.bookworm.core.library.MoveProblem
import com.worldshaper.bookworm.core.library.NaturalOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LibraryTest {
    // Fiction ─┬─ Fantasy ── Tolkien
    //          └─ Crime
    // Science
    private val tree = FolderTree(listOf(
        FolderNode(1, null, "Fiction"), FolderNode(2, 1, "Fantasy"), FolderNode(3, 2, "Tolkien"),
        FolderNode(4, 1, "Crime"), FolderNode(5, null, "Science"),
    ))

    @Test fun breadcrumbs() {
        assertEquals(listOf("Fiction", "Fantasy", "Tolkien"), tree.pathTo(3).map { it.name })
        assertEquals(emptyList(), tree.pathTo(null))
        assertEquals(listOf("Crime", "Fantasy"), tree.childrenOf(1).map { it.name })
        assertEquals(listOf("Fiction", "Science"), tree.childrenOf(null).map { it.name })
    }

    @Test fun moves() {
        assertNull(tree.checkMove(3, 5))           // Tolkien into Science
        assertNull(tree.checkMove(2, null))        // Fantasy to the top level
        assertEquals(MoveProblem.INTO_ITSELF, tree.checkMove(2, 2))
        assertEquals(MoveProblem.INTO_ITS_OWN_SUBFOLDER, tree.checkMove(1, 3))
        assertEquals(MoveProblem.MISSING, tree.checkMove(9, null))
        assertTrue(tree.isWithin(3, 1))
    }

    @Test fun subtreeParentsFirst() {
        assertEquals(listOf(1L, 2L, 4L, 3L), tree.subtree(1))
    }

    @Test fun cycleInDataDoesNotHang() {
        val bad = FolderTree(listOf(FolderNode(1, 2, "a"), FolderNode(2, 1, "b")))
        assertEquals(2, bad.pathTo(1).size)
        assertEquals(listOf(1L), bad.subtree(1).take(1))
    }

    @Test fun names() {
        assertEquals("fantasy (2)", tree.freeName(1, "fantasy"))
        assertEquals("Fantasy", tree.freeName(1, "Fantasy", except = 2))
        assertEquals("Poetry", tree.freeName(1, "  Poetry  "))
        assertEquals("a b", FolderTree.cleanName("a/\tb"))
        assertEquals("New folder", FolderTree.cleanName("   "))
        assertEquals("X (3)", FolderTree.uniqueName("X (2)", listOf("X", "x (2)")))
    }

    @Test fun folderImportKeepsStructure() {
        val plan = FolderImportPlan("Downloads", listOf("a.pdf", "Novels/b.epub", "Novels/Old/c.mobi", "./Novels/d.epub"))
        assertEquals(listOf(listOf("Downloads"), listOf("Downloads", "Novels"), listOf("Downloads", "Novels", "Old")), plan.folders)
        assertEquals(listOf("Downloads", "Novels", "Old"), plan.targets[2])
        assertEquals(listOf("Downloads", "Novels"), plan.targets[3])
    }

    @Test fun naturalOrder() {
        val sorted = listOf("Book 10", "book 2", "Émile", "Book 1", "emile b", "Zed").sortedWith(NaturalOrder)
        assertEquals(listOf("Book 1", "book 2", "Book 10", "Émile", "emile b", "Zed"), sorted)
        assertEquals("Hobbit", NaturalOrder.titleKey("The Hobbit"))
        assertEquals("amica geniale", NaturalOrder.titleKey("L'amica geniale"))
        assertEquals("The", NaturalOrder.titleKey("The"))
    }

    @Test fun formats() {
        fun bytes(s: String, pad: Int = 0) = ByteArray(pad) + s.toByteArray(Charsets.ISO_8859_1)
        assertEquals(BookFormat.PDF, BookFormat.detect("x.epub", bytes("%PDF-1.7\n")))
        assertEquals(BookFormat.EPUB, BookFormat.detect("x.zip", bytes("PK\u0003\u0004") + ByteArray(26) + bytes("mimetypeapplication/epub+zip")))
        assertEquals(BookFormat.CBZ, BookFormat.detect("comic.zip", bytes("PK\u0003\u0004") + ByteArray(40)))
        assertEquals(BookFormat.DOCX, BookFormat.detect("a.docx", bytes("PK\u0003\u0004") + ByteArray(40)))
        assertEquals(BookFormat.DJVU, BookFormat.detect("a", bytes("AT&TFORM")))
        assertEquals(BookFormat.CBR, BookFormat.detect("a.cbr", byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0)))
        assertEquals(BookFormat.FB2, BookFormat.detect("a.xml", bytes("<?xml version=\"1.0\"?>\n<FictionBook xmlns=")))
        assertEquals(BookFormat.RTF, BookFormat.detect("a", bytes("{\\rtf1\\ansi")))
        assertEquals(BookFormat.TXT, BookFormat.detect("notes.txt", bytes("Hello")))
        assertEquals(BookFormat.MOBI, BookFormat.detect("a.azw3", mobi(6)))
        assertEquals(BookFormat.AZW3, BookFormat.detect("a.mobi", mobi(8)))
    }

    /** A minimal Palm database header with one record holding a MOBI header of the given version. */
    private fun mobi(version: Int): ByteArray {
        val b = ByteArray(400)
        "BOOKMOBI".forEachIndexed { i, c -> b[60 + i] = c.code.toByte() }
        b[77] = 1                     // one record
        b[81] = 100.toByte()          // record 0 at offset 100
        "MOBI".forEachIndexed { i, c -> b[116 + i] = c.code.toByte() }
        b[136 + 3] = version.toByte() // file version, 20 bytes into the MOBI header
        return b
    }

    @Test fun coversAreStableAndWrap() {
        assertEquals(CoverDesign.forBook("Dune", "Frank Herbert"), CoverDesign.forBook(" dune ", "FRANK HERBERT"))
        val measure = { s: String -> s.length * 10f }
        assertEquals(listOf("The Name of", "the Wind"), CoverDesign.wrap("The Name of the Wind", 110f, 3, measure))
        assertNull(CoverDesign.wrap("Supercalifragilistic", 100f, 3, measure))
        assertNull(CoverDesign.wrap("a b c d", 10f, 3, measure))
    }
}
