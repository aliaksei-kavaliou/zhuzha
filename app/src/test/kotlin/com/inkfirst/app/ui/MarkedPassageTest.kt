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

    // ---- A selection butted across a paragraph break ----
    //
    // A margin bar's fragments are joined with SPACES; Compose's finger
    // selection concatenates them with nothing, so the tail word of one
    // paragraph and the head word of the next arrive glued into one token.
    // Reported 2026-11-23: "selected passage was not underlined and no ? on
    // margin after ask AI action" — and, decisively, "when I asked about 1
    // word it marked", because one word inside one paragraph never reaches
    // this path at all.

    /** What the finger hands back: no separator at the seam. */
    private val butted = "and the lamp was out.Nobody had been there"

    @Test
    fun `the glued seam word still reaches the first block's own end`() {
        val (range, words) = longestQuoteRun(first, butted)!!
        assertEquals("and the lamp was out.", first.substring(range.first, range.last + 1))
        assertEquals(5, words)
        assertTrue(touchesEdge(first, range), "the run has to reach the block's last word")
        assertTrue(claimsPassage(first, butted))
    }

    @Test
    fun `the glued seam word still starts the next block at its first`() {
        val (range, words) = longestQuoteRun(middle, butted)!!
        assertEquals("Nobody had been there", middle.substring(range.first, range.last + 1))
        assertEquals(4, words)
        assertTrue(touchesEdge(middle, range), "the run has to start at the block's first word")
    }

    @Test
    fun `a passage butted across a break anchors instead of vanishing`() {
        // The bug itself: both blocks stopped one word short of their own
        // edge, neither claimed, findBlockContainingQuote answered null, and
        // askAbout dropped the mark silently.
        val blocks = listOf(
            Block.Paragraph(listOf(Inline.Text(first))),
            Block.Paragraph(listOf(Inline.Text(middle))),
            Block.Paragraph(listOf(Inline.Text(last))),
        )
        assertEquals(0, findBlockContainingQuote(blocks, butted))
    }

    @Test
    fun `a word that merely contains another is not a seam`() {
        // The repair is allowed only where a block actually ENDS or BEGINS,
        // because that is the only place a token can be glued. Without that
        // bound, any quote whose word starts with the block's edge word
        // would extend the run — "the" inside "theatre".
        val plain = "He went to the theatre and then he walked home again"
        val quote = "went to the theatrical"
        val (range, _) = longestQuoteRun(plain, quote)!!
        assertEquals("went to the", plain.substring(range.first, range.last + 1))
    }

    // ---- A margin bar's quote has to be findable again ----
    //
    // The bar marks whole lines and the app stores what it marked as TEXT,
    // then finds it again by searching the block for that text. So the quote
    // and the thing it is searched for in have to be the same characters —
    // which a per-line rejoin only is while every line break falls on a
    // space. Reported from the Boox, 2026-11-23: a ruled passage that was
    // asked about, answered, and then rendered by nobody.

    /** A paragraph Compose can break after the dash, with no space there. */
    private val dashed =
        "The hall was dark—the lamp had been out for a week and nobody had come"

    @Test
    fun `a quote rejoined across a break is not findable in its own block`() {
        // What the old extractor produced when the line broke after the dash:
        // each line trimmed, the pieces joined with a single space.
        val rejoined = "The hall was dark— the lamp had been out"
        assertFalse(
            dashed.contains(rejoined),
            "the rejoin invents a space the paragraph does not have",
        )
        assertFalse(
            holdsPassage(dashed, rejoined),
            "and a bar beside the middle of a paragraph touches neither edge, " +
                "so nothing rescues it — the mark renders nowhere",
        )
    }

    @Test
    fun `a quote taken as one substring is held by the block it came from`() {
        // What the extractor produces now: one unbroken run of the block's
        // own text, so the search that locates it cannot fail.
        val from = dashed.indexOf("The hall")
        val to = dashed.indexOf(" and nobody")
        val quote = dashed.substring(from, to).trim()
        assertEquals("The hall was dark—the lamp had been out for a week", quote)
        assertTrue(holdsPassage(dashed, quote))
        assertEquals(from until to, quoteRangeIn(dashed, quote), "and the underline finds it too")
    }
}
