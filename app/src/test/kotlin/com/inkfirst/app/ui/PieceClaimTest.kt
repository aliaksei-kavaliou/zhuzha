package com.inkfirst.app.ui

import com.inkfirst.core.Block
import com.inkfirst.core.InkPoint
import com.inkfirst.core.Inline
import com.inkfirst.core.Stroke
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * INK DRAWN ON A PAGE STAYS ON THAT PAGE, even beside a split block.
 *
 * Found on the Boox, 2026-11-30: thirty strokes drawn in the white at the
 * foot of page 30 vanished one by one as they were made, and were gone after
 * a turn. The paragraph above them continued on page 31, and a block-relative
 * y cannot tell "the white under the head" from "the continuation's lines" —
 * both are below the split — so every stroke was handed to page 31, which
 * clipped it to its one carried line. All thirty were on disk.
 *
 * Geometry as in [PageOwnershipTest]: the block is split at 400. The head's
 * page shows it from 0 with its box ending at 400 and white below; the
 * continuation opens the next page at 0 with a virtual top of −400.
 */
class PieceClaimTest {

    private val head = PieceInfo(start = 0, starts = listOf(0, 400))
    private val tail = PieceInfo(start = 400, starts = listOf(0, 400))

    private fun markAt(midY: Float, height: Float = 40f) = Stroke(
        blockIndex = 1,
        points = listOf(
            InkPoint(10f, midY - height / 2f),
            InkPoint(90f, midY + height / 2f),
        ),
        created = "2026-11-30",
    )

    private fun onHead(s: Stroke, piece: PieceInfo? = head) = belongsToThisPage(
        s, virtualTop = 0f, blockVisibleTop = { 0f }, pieceBottom = 400f,
        continuesOverleaf = true, piece = piece,
    )

    private fun onTail(s: Stroke, piece: PieceInfo? = tail) = belongsToThisPage(
        s, virtualTop = -400f, blockVisibleTop = { 0f }, pieceBottom = 1200f,
        continuesOverleaf = false, piece = piece,
    )

    private fun drawnOnHead(s: Stroke, piece: PieceInfo? = head) = claimForThisPiece(
        s, piece, virtualTop = 0f, blockVisibleTop = { 0f }, pieceBottom = 400f,
        continuesOverleaf = true, lineHeightPx = 0f,
    )

    private fun drawnOnTail(s: Stroke) = claimForThisPiece(
        s, tail, virtualTop = -400f, blockVisibleTop = { 0f }, pieceBottom = 1200f,
        continuesOverleaf = false, lineHeightPx = 0f,
    )

    @Test
    fun `a mark in the white under the head stays on the head's page`() {
        val drawn = markAt(550f)
        // The defect, as it was: height alone sends it overleaf.
        assertFalse(onHead(drawn))
        val saved = drawnOnHead(drawn)
        assertEquals(0, saved.piecePx)
        assertTrue(onHead(saved), "drawn on the head's page, so drawn there")
        assertFalse(onTail(saved), "and only there — never twice")
    }

    @Test
    fun `a mark in the margin above a continuation stays on the continuation's page`() {
        // Well above the first line, out past the ownership slop: height
        // alone hands it back to the page before.
        val drawn = markAt(320f, height = 20f)
        assertFalse(onTail(drawn))
        val saved = drawnOnTail(drawn)
        assertEquals(400, saved.piecePx)
        assertTrue(onTail(saved))
        assertFalse(onHead(saved))
    }

    @Test
    fun `a mark height already places is saved untouched`() {
        assertNull(drawnOnHead(markAt(200f)).piecePx)
        assertNull(drawnOnTail(markAt(500f)).piecePx)
    }

    @Test
    fun `a block that is not split never records a piece`() {
        assertNull(drawnOnHead(markAt(550f), piece = null).piecePx)
    }

    @Test
    fun `once the block is cut differently, a recorded piece falls back to height`() {
        // A font change moved the split to 300; there is no piece at 0..400
        // any more to honour, so the stroke is placed like any other.
        val saved = markAt(550f).copy(piecePx = 400)
        val newHead = PieceInfo(0, listOf(0, 300))
        val newTail = PieceInfo(300, listOf(0, 300))
        assertFalse(onHead(saved, newHead))
        assertTrue(
            belongsToThisPage(
                saved, virtualTop = -300f, blockVisibleTop = { 0f }, pieceBottom = 1200f,
                piece = newTail,
            ),
        )
    }

    @Test
    fun `pieceOf reads the pieces straight off the pagination`() {
        val p = Block.Paragraph(listOf(Inline.Text("x")))
        val other = Block.Paragraph(listOf(Inline.Text("y")))
        val pages = listOf(
            listOf(PageItem(other, 0), PageItem(p, 1)),
            listOf(PageItem(p, 1, skippedPx = 412), PageItem(other, 2)),
        )
        assertEquals(PieceInfo(0, listOf(0, 412)), pieceOf(pages, 0, 1))
        assertEquals(PieceInfo(412, listOf(0, 412)), pieceOf(pages, 1, 1))
        assertNull(pieceOf(pages, 0, 0), "a whole block has no pieces")
        assertNull(pieceOf(pages, 1, 0), "nor does a block not on this page")
    }
}
