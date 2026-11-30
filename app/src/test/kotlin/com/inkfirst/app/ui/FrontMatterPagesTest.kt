package com.inkfirst.app.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The page breaks of a not-yet-compiled chapter's front matter.
 *
 * It scrolled, and the scroll ate every vertical drag — so "drag down for the
 * previous chapter", which the manual promises, did nothing on this page even
 * when nothing overflowed (Boox, 2026-11-30). Now it pages like the book.
 */
class FrontMatterPagesTest {

    private fun pages(h: List<Int>, keep: List<Boolean> = h.map { false }, avail: Int) =
        frontMatterPages(h, keep, avail)

    @Test
    fun `everything that fits is one page`() {
        assertEquals(listOf(0..3), pages(listOf(100, 50, 40, 40), avail = 400))
    }

    @Test
    fun `what does not fit turns to the next page`() {
        assertEquals(listOf(0..1, 2..3), pages(listOf(200, 150, 100, 100), avail = 400))
    }

    @Test
    fun `a heading is never the last thing on a page`() {
        // Title 300, "What you'll learn" 60, first objective 80: the heading
        // fits after the title but its objective does not, so both move.
        val keep = listOf(false, true, false, false)
        assertEquals(listOf(0..0, 1..3), pages(listOf(300, 60, 80, 80), keep, avail = 400))
    }

    @Test
    fun `an item taller than a page gets a page, not an empty one before it`() {
        assertEquals(listOf(0..0, 1..1), pages(listOf(900, 50), avail = 400))
    }

    @Test
    fun `unbounded height or no items is one page`() {
        assertEquals(listOf(0..2), pages(listOf(1, 2, 3), avail = Int.MAX_VALUE))
        assertEquals(1, pages(emptyList(), avail = 400).size)
    }
}
