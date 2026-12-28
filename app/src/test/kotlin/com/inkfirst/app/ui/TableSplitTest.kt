package com.inkfirst.app.ui

import com.inkfirst.core.Block
import com.inkfirst.core.Inline
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Where a table may be cut. [splitTable] takes a measured layout rather than
 * measuring, so the row rules can be checked here without a device.
 */
class TableSplitTest {

    private fun cell(s: String) = listOf(Inline.Text(s))

    private fun table(rows: Int) = Block.Table(
        header = listOf(cell("Fruit"), cell("Weight")),
        rows = List(rows) { listOf(cell("row$it"), cell("$it")) },
    )

    /** head 30 (10 air + 2 rule + 16 header + 2 rule), foot 22, every row 50. */
    private fun layout(rows: Int, stacked: Boolean = false) = TableLayout(
        stacked = stacked, typeScale = 1f,
        colWidthsPx = if (stacked) emptyList() else listOf(100, 100),
        gutterPx = 10, headerPx = if (stacked) 0 else 16,
        rowPx = List(rows) { 50 }, ruleStrokePx = 2, spaceAbovePx = 10, spaceBelowPx = 20,
        cellPadPx = 4, stackGapPx = 0,
    )

    @Test
    fun `cuts between rows and repeats the header on the continuation`() {
        val t = table(10)
        val l = layout(10)
        // head 30 + foot 22 + 4 rows of 50 = 252
        val (head, tail, shown) = splitTable(t, 260, l)!!
        assertEquals(4, head.rows.size)
        assertEquals(6, tail.rows.size)
        assertEquals(t.header, tail.header)
        assertFalse(head.cont)
        assertTrue(tail.cont)
        // The ink shift is the rows shown, never the header the tail repeats.
        assertEquals(200, shown)
    }

    @Test
    fun `refuses a head of fewer than two grid rows`() {
        // Room for exactly one row.
        assertNull(splitTable(table(10), 30 + 22 + 50, layout(10)))
    }

    @Test
    fun `leaves at least two grid rows for the continuation`() {
        // Room for everything but the last row: the cut moves up a row.
        val (head, tail, _) = splitTable(table(6), 30 + 22 + 5 * 50, layout(6))!!
        assertEquals(4, head.rows.size)
        assertEquals(2, tail.rows.size)
    }

    @Test
    fun `a grid of three rows moves whole`() {
        assertNull(splitTable(table(3), 30 + 22 + 2 * 50, layout(3)))
    }

    @Test
    fun `a stacked table may carry one entry each side`() {
        val l = layout(3, stacked = true)
        // stacked head = 10 air + 2 rule = 12; foot = 0 gap + 2 rule + 20 = 22
        val (head, tail, _) = splitTable(table(3), 12 + 22 + 50, l)!!
        assertEquals(1, head.rows.size)
        assertEquals(2, tail.rows.size)
    }

    @Test
    fun `the layout total is exactly its parts`() {
        val l = layout(5)
        assertEquals(30 + 5 * 50 + 22, l.totalPx)
    }
}
