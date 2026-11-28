package com.inkfirst.app.ui

import com.inkfirst.core.Block
import com.inkfirst.core.Inline
import com.inkfirst.core.InkPoint
import com.inkfirst.core.Stroke
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * WHICH PAGE A STROKE WAS DRAWN ON, when its block spans two of them.
 *
 * A split paragraph appears on both pages and its ink carries one block
 * index, so both pieces are asked about every stroke the block owns. The two
 * answers have to partition: exactly one piece may say yes.
 *
 * They did not. The continuation's test is slop-generous on purpose — a ring
 * round the first word of a page is started from the blank margin above it,
 * so its middle sits above the line it marks — while the head's test was
 * exact. A stroke whose middle landed in the overlap satisfied both and was
 * drawn twice. Reported from the Boox, 2026-11-23: "stroke from the first
 * word seems duplicated to the prev page last line."
 *
 * The geometry below is one page's worth of a block split at y = 400:
 * the HEAD's box runs to 400 on its page, and the CONTINUATION opens the next
 * page at y = 0 with a virtual top of −400, so that a stored offset means the
 * same place in the block on either side of the turn.
 */
class PageOwnershipTest {

    private fun para(text: String) = Block.Paragraph(listOf(Inline.Text(text)))

    /** A mark whose vertical middle sits at [midY] in BLOCK coordinates. */
    private fun markAt(midY: Float, height: Float = 40f) = Stroke(
        blockIndex = 1,
        points = listOf(
            InkPoint(10f, midY - height / 2f),
            InkPoint(90f, midY + height / 2f),
        ),
        created = "2026-11-23",
    )

    /** The head's page: the block starts at y = 0 and its box stops at 400. */
    private fun onHead(s: Stroke) = belongsToThisPage(
        s = s,
        virtualTop = 0f,
        blockVisibleTop = { 0f },
        pieceBottom = 400f,
        continuesOverleaf = true,
    )

    /** The continuation's page: virtual top is −400, the real text starts at 0. */
    private fun onTail(s: Stroke) = belongsToThisPage(
        s = s,
        virtualTop = -400f,
        blockVisibleTop = { 0f },
        pieceBottom = 1200f,
        continuesOverleaf = false,
    )

    @Test
    fun `a mark made well inside the head is the head's alone`() {
        val s = markAt(200f)
        assertTrue(onHead(s))
        assertFalse(onTail(s))
    }

    @Test
    fun `a mark made well inside the continuation is the continuation's alone`() {
        val s = markAt(500f)
        assertFalse(onHead(s))
        assertTrue(onTail(s))
    }

    @Test
    fun `a mark drawn high on the continuation's first line belongs to one page`() {
        // THE BUG. A ring round the first word, started from the margin above
        // it, has its middle a little ABOVE the break — inside the slop the
        // continuation is given so it can claim the mark at all. The head
        // claimed it too, and the reader got a copy on the previous page's
        // last line.
        val s = markAt(390f)
        assertTrue(onTail(s), "the page it was drawn on must keep it")
        assertFalse(onHead(s), "and the page before it must not also draw it")
    }

    @Test
    fun `every position across the break is claimed exactly once`() {
        // The real invariant, swept rather than sampled: no y may be drawn
        // twice, and none may be dropped.
        for (y in 0..800 step 2) {
            val s = markAt(y.toFloat())
            val claims = listOf(onHead(s), onTail(s)).count { it }
            assertEquals(1, claims, "y=$y was claimed $claims times")
        }
    }

    @Test
    fun `a block that does not continue keeps the ink under its last line`() {
        // The slop is given up only at a SPLIT. Where pieceBottom is the
        // block's own end, nothing overleaf will claim what it gives up, and
        // an underline under the last line would simply stop being drawn.
        val underLastLine = markAt(395f)
        assertTrue(
            belongsToThisPage(
                s = underLastLine,
                virtualTop = 0f,
                blockVisibleTop = { 0f },
                pieceBottom = 400f,
                continuesOverleaf = false,
            ),
        )
    }

    // ---- An underline sits BELOW its line ----
    //
    // The same split at y = 400, on 60px lines. The head's last line is
    // 340..400 and an underline of it is drawn at or just past 400 — below
    // the head's box. Measured on the Go 7, 2026-11-26: five of them, middles
    // from 11px above the break to 7px below, drawn by neither page.

    private val line = 60f

    private fun onHeadWithLines(s: Stroke) = belongsToThisPage(
        s = s,
        virtualTop = 0f,
        blockVisibleTop = { 0f },
        pieceBottom = 400f,
        continuesOverleaf = true,
        lineHeightPx = line,
    )

    private fun onTailWithLines(s: Stroke) = belongsToThisPage(
        s = s,
        virtualTop = -400f,
        blockVisibleTop = { 0f },
        pieceBottom = 1200f,
        continuesOverleaf = false,
        lineHeightPx = line,
    )

    @Test
    fun `an underline under the head's last line stays on the head's page`() {
        for (mid in listOf(389f, 393f, 400f, 407f)) {
            val s = markAt(mid, height = 20f)
            assertTrue(onHeadWithLines(s), "underline at $mid left the page it was drawn on")
            assertFalse(onTailWithLines(s), "underline at $mid was also drawn overleaf")
        }
    }

    @Test
    fun `an underline under the continuation's first line stays on the continuation`() {
        // A whole line further on: the first line is 400..460, its underline ~460.
        val s = markAt(462f, height = 20f)
        assertFalse(onHeadWithLines(s))
        assertTrue(onTailWithLines(s))
    }

    @Test
    fun `a ring is still judged by the line its middle is in`() {
        // Tall marks keep the old boundary: a ring round the first word of
        // the continuation, started from the margin above it.
        val ring = markAt(390f, height = 70f)
        assertTrue(onTailWithLines(ring))
        assertFalse(onHeadWithLines(ring))
    }

    @Test
    fun `flat or tall, every position across the break is claimed exactly once`() {
        for (height in listOf(8f, 20f, 35f, 37f, 70f, 200f)) {
            for (y in 0..800 step 2) {
                val s = markAt(y.toFloat(), height)
                val claims = listOf(onHeadWithLines(s), onTailWithLines(s)).count { it }
                assertEquals(1, claims, "height=$height y=$y was claimed $claims times")
            }
        }
    }

    // ---- The page's own half of the question ----

    @Test
    fun `the block that continues overleaf is named`() {
        val pages = listOf(
            listOf(PageItem(para("a"), 0), PageItem(para("head"), 1)),
            listOf(PageItem(para("tail"), 1), PageItem(para("c"), 2)),
        )
        assertEquals(1, continuedBlockOf(pages, 0))
        assertNull(continuedBlockOf(pages, 1), "nothing follows the last page")
    }

    @Test
    fun `a page whose last block ends on it names nothing`() {
        val pages = listOf(
            listOf(PageItem(para("a"), 0), PageItem(para("b"), 1)),
            listOf(PageItem(para("c"), 2)),
        )
        assertNull(continuedBlockOf(pages, 0))
    }
}
