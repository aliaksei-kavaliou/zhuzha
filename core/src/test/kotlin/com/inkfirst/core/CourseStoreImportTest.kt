package com.inkfirst.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class CourseStoreImportTest {

    private fun book(title: String = "Братья Карамазовы") = ImportedBook(
        title = title,
        author = "Достоевский Федор",
        language = "Russian",
        chapters = listOf(
            ImportedChapter("От автора", "## От автора\n\nТекст.\n"),
            ImportedChapter("I. Федор Павлович", "# Часть первая\n\n## I. Федор Павлович\n\nТекст.\n"),
        ),
        cover = ImportedImage("cover.jpg", byteArrayOf(1, 2, 3)),
        images = listOf(ImportedImage("img-1.png", byteArrayOf(4))),
    )

    @Test
    fun `an imported book lands on the shelf, read-ready`(@TempDir tmp: File) {
        val store = CourseStore(tmp)
        val c = store.createImported(book(), created = "2026-12-28")
        assertEquals("братья-карамазовы", c.slug)
        assertTrue(c.imported)
        assertEquals("Достоевский Федор", c.author)
        assertEquals("", c.model, "no model wrote it; Ask falls back to Settings")
        assertEquals(listOf("01-от-автора", "02-i-федор-павлович"), c.chapters.map { it.slug })
        assertTrue(c.chapters.all { it.status == ChapterStatus.GENERATED })

        val loaded = store.load(c.slug)
        assertNotNull(loaded)
        assertEquals("## От автора\n\nТекст.\n", store.readChapter(c.slug, "01-от-автора"))
        assertNotNull(store.figureFile(c.slug, "img-1.png"))
        assertTrue(store.bookOwnCoverExists(c.slug))
        assertEquals(listOf(c.slug), store.list().map { it.slug })
    }

    @Test
    fun `the colour choice is stored, and the pictures are kept as carried`(@TempDir tmp: File) {
        val store = CourseStore(tmp)
        val colour = store.createImported(book(), "2026-12-29", colourPictures = true)
        assertTrue(store.load(colour.slug)!!.colourPictures)
        assertEquals(listOf<Byte>(4), store.figureFile(colour.slug, "img-1.png")!!.readBytes().toList())
        val grey = store.createImported(book(), "2026-12-29")
        assertEquals(false, store.load(grey.slug)!!.colourPictures)
    }

    @Test
    fun `a second import of the same title gets its own folder`(@TempDir tmp: File) {
        val store = CourseStore(tmp)
        store.createImported(book(), "2026-12-28")
        assertEquals("братья-карамазовы-2", store.createImported(book(), "2026-12-28").slug)
    }

    @Test
    fun `a crashed import is never on the shelf and is swept next time`(@TempDir tmp: File) {
        val stale = File(tmp, CourseStoreImportTestHelper.PREFIX + "123").apply { mkdirs() }
        File(stale, "chapters").mkdirs()
        val store = CourseStore(tmp)
        assertTrue(store.list().isEmpty())
        store.createImported(book(), "2026-12-28")
        assertFalse(stale.exists())
        assertEquals(1, store.list().size)
    }
}

private object CourseStoreImportTestHelper { const val PREFIX = "_import-" }
