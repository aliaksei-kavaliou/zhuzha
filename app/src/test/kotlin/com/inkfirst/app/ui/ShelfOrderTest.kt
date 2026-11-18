package com.inkfirst.app.ui

import com.inkfirst.core.CourseSummary
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The order books stand in on the shelf.
 *
 * A shelf is asked one question — where was I? — and the store's own order
 * answers a different one, which is when each book was made.
 */
class ShelfOrderTest {

    private fun book(slug: String, reading: Int? = null) =
        CourseSummary(
            slug = slug,
            title = slug,
            chapterCount = 5,
            created = "2026-01-01",
            currentChapterN = reading,
        )

    @Test
    fun `the book last open comes first`() {
        val shelf = listOf(book("a"), book("b", reading = 2), book("c"))

        val order = shelfOrder(shelf, lastReadSlug = "c").map { it.slug }

        assertEquals(listOf("c", "b", "a"), order)
    }

    @Test
    fun `started books outrank ones never opened`() {
        val shelf = listOf(book("a"), book("b", reading = 1), book("c"), book("d", reading = 3))

        val order = shelfOrder(shelf, lastReadSlug = null).map { it.slug }

        assertEquals(listOf("b", "d", "a", "c"), order)
    }

    @Test
    fun `the store's own order is kept inside each rank`() {
        // sortedBy is stable, which is what lets the three ranks sit on top
        // of newest-first without re-sorting anything.
        val shelf = listOf(book("a"), book("b"), book("c"))

        val order = shelfOrder(shelf, lastReadSlug = null).map { it.slug }

        assertEquals(listOf("a", "b", "c"), order)
    }

    @Test
    fun `a pointer at a book that is gone changes nothing`() {
        // last_read.json outlives the course it names — the shelf must not
        // care, since deleting a book does not rewrite that pointer.
        val shelf = listOf(book("a"), book("b"))

        val order = shelfOrder(shelf, lastReadSlug = "deleted").map { it.slug }

        assertEquals(listOf("a", "b"), order)
    }

    @Test
    fun `an empty shelf is not a special case`() {
        assertEquals(emptyList<String>(), shelfOrder(emptyList(), "a").map { it.slug })
    }
}
