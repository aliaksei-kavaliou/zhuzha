package com.inkfirst.app.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The shelf's short name for a book.
 *
 * A spine carries the title; the subtitle lives on the cover. A generated
 * book arrives with both in one string, and at a cover's width that either
 * wraps or ellipsises to something that names four different books.
 */
class ShelfTitleTest {

    @Test
    fun `drops the subtitle after a colon`() {
        assertEquals(
            "Pen and Paper Confidence",
            shelfTitle("Pen and Paper Confidence: Drawing Real Life Without Looking for an Eraser"),
        )
    }

    @Test
    fun `drops the subtitle after an em dash`() {
        assertEquals("Spaced Repetition", shelfTitle("Spaced Repetition — How Memory Works"))
    }

    @Test
    fun `leaves a title that has no subtitle alone`() {
        assertEquals("How Zhuzha Works", shelfTitle("How Zhuzha Works"))
    }

    @Test
    fun `a long title with no subtitle is NOT cut`() {
        // Nothing here to cut at, so the whole string goes through and the
        // renderer's two reserved lines carry it.
        val title = "Understanding Distributed Consensus Algorithms"
        assertEquals(title, shelfTitle(title))
    }

    @Test
    fun `keeps the whole title when the head is too short to be one`() {
        // The guard that stops the rule eating a title which merely contains
        // a colon early. "C" is not a book's name; the whole string is.
        assertEquals("C: A Modern Approach", shelfTitle("C: A Modern Approach"))
    }

    @Test
    fun `trims the whitespace the split leaves behind`() {
        assertEquals("Kotlin Coroutines", shelfTitle("Kotlin Coroutines : in Depth"))
    }
}
