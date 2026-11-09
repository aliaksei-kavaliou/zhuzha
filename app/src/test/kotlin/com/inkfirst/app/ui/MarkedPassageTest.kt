package com.inkfirst.app.ui

import com.inkfirst.core.Block
import com.inkfirst.core.Inline
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A passage marked across several paragraphs is ONE annotation whose quote is
 * the fragments joined with spaces. No single block holds that string, so the
 * old whole-quote match underlined nothing anywhere — while a one-paragraph
 * selection underlined fine. These are the cases that asymmetry turned on.
 */
class MarkedPassageTest {

    private val first = "He stopped at the door. The hall was dark and the lamp was out."
    private val middle = "Nobody had been there for a week."
    private val last = "She found the key under the mat and let herself in."

    /** What the reader marked: the tail of one block, one whole, the head of a third. */
    private val quote =
        "The hall was dark and the lamp was out. " +
            "Nobody had been there for a week. " +
            "She found the key under the mat"

    @Test
    fun `the first block underlines its tail, not its whole text`() {
        val (range, words) = longestQuoteRun(first, quote)!!
        assertEquals("The hall was dark and the lamp was out.", first.substring(range.first, range.last + 1))
        assertEquals(9, words)
        assertTrue(touchesEdge(first, range), "a first block's share runs to its end")
    }

    @Test
    fun `a block swallowed whole underlines all of itself`() {
        val (range, _) = longestQuoteRun(middle, quote)!!
        assertEquals(middle, middle.substring(range.first, range.last + 1))
        assertTrue(touchesEdge(middle, range))
    }

    @Test
    fun `the last block underlines its head`() {
        val (range, words) = longestQuoteRun(last, quote)!!
        assertEquals("She found the key under the mat", last.substring(range.first, range.last + 1))
        assertTrue(words >= MIN_SPAN_WORDS)
        assertTrue(touchesEdge(last, range), "a last block's share starts at its first word")
    }

    @Test
    fun `a coincidental repeat in the middle of another block is not claimed`() {
        // Same words, but buried — neither flush with the start nor the end.
        val elsewhere = "Years later he wrote that the hall was dark and the lamp was out, and thought no more of it."
        val (range, words) = longestQuoteRun(elsewhere, quote)!!
        assertTrue(words >= MIN_SPAN_WORDS, "the run is long enough on its own")
        assertFalse(
            touchesEdge(elsewhere, range),
            "but it meets neither edge, so a non-anchor block must not claim it",
        )
    }

    @Test
    fun `one word in common is not a run`() {
        val (_, words) = longestQuoteRun("The kitchen was cold.", quote)!!
        assertTrue(words < MIN_SPAN_WORDS, "'The' alone must not earn an underline")
    }

    @Test
    fun `nothing in common returns nothing`() {
        assertNull(longestQuoteRun("Entirely unrelated prose here.", "zzz qqq"))
    }

    @Test
    fun `empty input is handled rather than thrown at`() {
        assertNull(longestQuoteRun("", quote))
        assertNull(longestQuoteRun(first, "   "))
    }

    // ---- the anchor ------------------------------------------------------
    //
    // ONE PASSAGE, ONE MARK: all three blocks underline, and the block the
    // annotation is ANCHORED to prints the single margin glyph. So the
    // anchor has to be a block that claims the passage. It was not — no
    // block holds the joined quote, the anchor fell back to the page's first
    // block, and a three-paragraph note printed no glyph anywhere.

    private fun para(text: String): Block = Block.Paragraph(listOf(Inline.Text(text)))

    /** Buried mid-paragraph: the same words, flush with neither edge. */
    private val elsewhere =
        "Years later he wrote that the hall was dark and the lamp was out, and thought no more of it."

    @Test
    fun `a passage crossing three blocks anchors to the first of them`() {
        val blocks = listOf(para(elsewhere), para(first), para(middle), para(last))
        assertEquals(1, findBlockContainingQuote(blocks, quote))
    }

    @Test
    fun `the anchor is a block that claims the passage, so it prints the glyph`() {
        val blocks = listOf(para(elsewhere), para(first), para(middle), para(last))
        val anchor = findBlockContainingQuote(blocks, quote)!!
        val plain = listOf(elsewhere, first, middle, last)[anchor]
        assertTrue(
            claimsPassage(plain, quote),
            "an anchor the underline rule rejects is an annotation with no margin glyph",
        )
    }

    @Test
    fun `a quote inside one block still anchors to that block exactly`() {
        val blocks = listOf(para(first), para(middle), para(last))
        assertEquals(1, findBlockContainingQuote(blocks, "Nobody had been there"))
    }

    @Test
    fun `a buried repeat is passed over for the block that really starts it`() {
        val blocks = listOf(para(elsewhere), para(first))
        assertEquals(1, findBlockContainingQuote(blocks, quote))
    }

    @Test
    fun `a passage no block carries anchors nowhere`() {
        assertNull(findBlockContainingQuote(listOf(para(first)), "zzz qqq wwww vvvv uuuu"))
    }

    // ---- one range, three users ------------------------------------------
    //
    // The underline, the tap that opens the note, and the line the glyph sits
    // on all ask where the quote lies in THIS block. Only the underline knew.

    @Test
    fun `a block's share is the range the underline covers`() {
        val range = quoteRangeIn(first, quote)!!
        assertEquals("The hall was dark and the lamp was out.", first.substring(range.first, range.last + 1))
    }

    @Test
    fun `the glyph sits beside the sentence, not at the top of the paragraph`() {
        val range = quoteRangeIn(first, quote)!!
        assertTrue(
            range.first > 0,
            "the first block's share starts mid-paragraph, and the glyph is placed off that offset",
        )
    }

    @Test
    fun `a quote findable whole wins over any run`() {
        val range = quoteRangeIn(middle, "Nobody had been")!!
        assertEquals(0 until "Nobody had been".length, range)
    }

    @Test
    fun `a block with nothing of the passage has no range`() {
        assertNull(quoteRangeIn("Entirely unrelated prose here.", "zzz qqq"))
    }
    // ---- a stored anchor that holds nothing -------------------------------
    //
    // Every cross-paragraph mark made before this was fixed anchored to the
    // page's first block, and on the page that found it that was an H2. A
    // heading is not askable, so it holds no part of the passage and prints
    // no glyph. The reader re-resolves such an anchor for display.

    private fun heading(text: String): Block = Block.Heading(2, listOf(Inline.Text(text)))

    @Test
    fun `an anchor on a heading re-resolves to the paragraph that holds the passage`() {
        val blocks = listOf(heading("The Continuous Journey"), para(first), para(middle))
        assertEquals(1, findBlockContainingQuote(blocks, quote))
    }

    @Test
    fun `the anchor keeps a one-word note that no run would earn`() {
        assertTrue(holdsPassage(first, "lamp"), "the anchor's test is the looser one")
        assertFalse(claimsPassage(first, "lamp"), "and a block that is not the anchor gets nothing for it")
    }

    @Test
    fun `a block with nothing of the passage holds nothing`() {
        assertFalse(holdsPassage("Entirely unrelated prose here.", quote))
    }
}
