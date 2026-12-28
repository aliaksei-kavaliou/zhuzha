package com.inkfirst.app.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** How a grid table shares its width — [shareColumnWidths]. */
class ColumnWidthsTest {

    @Test
    fun `everything on one line when it all fits`() {
        assertEquals(listOf(50, 80), shareColumnWidths(intArrayOf(30, 40), intArrayOf(50, 80), 200))
    }

    /** The mandarin table: "Fruit A" beside a long label column (Boox, 2026-12-28). */
    @Test
    fun `a short column is set whole beside a long one`() {
        // Fruit A | Weight (grams) | Diameter (millimetres) | Label (0 = Mandarin, 1 = Grapefruit)
        val min = intArrayOf(60, 90, 160, 140)
        val max = intArrayOf(85, 170, 260, 420)
        val w = shareColumnWidths(min, max, 700)
        assertEquals(85, w[0], "Fruit A must not break")
        assertEquals(170, w[1])
        assertTrue(w.sum() <= 700)
        for (c in w.indices) assertTrue(w[c] >= min[c])
    }

    @Test
    fun `floors are kept whatever is granted`() {
        // Column 0 fits its fair share, but granting it would starve column 1's floor.
        val w = shareColumnWidths(intArrayOf(10, 180), intArrayOf(95, 400), 200)
        assertTrue(w[1] >= 180)
        assertTrue(w.sum() <= 200)
    }

    @Test
    fun `random tables never exceed the room nor drop below a floor`() {
        val rnd = java.util.Random(7)
        repeat(2000) {
            val n = 1 + rnd.nextInt(6)
            val min = IntArray(n) { 5 + rnd.nextInt(100) }
            val max = IntArray(n) { min[it] + rnd.nextInt(300) }
            val room = min.sum() + rnd.nextInt(600)
            val w = shareColumnWidths(min, max, room)
            assertTrue(w.sum() <= room)
            for (c in 0 until n) {
                assertTrue(w[c] >= min[c])
                assertTrue(w[c] <= maxOf(max[c], min[c]))
            }
        }
    }

    /** The mandarin table again, as it really is: long headers over short data. */
    @Test
    fun `the data sizes the columns and the spare is spread evenly`() {
        // Fruit A | 85 | 60 | 0, under headers whose longest words are
        // "(grams)", "(millimetres)", "Grapefruit)".
        val min = intArrayOf(60, 90, 160, 140)
        val body = intArrayOf(85, 40, 40, 15)
        val full = intArrayOf(85, 170, 260, 420)
        val w = columnWidths(min, body, full, 700)
        assertEquals(85, w[0], "Fruit A is set whole and needs no more")
        assertEquals(700, w.sum(), "the spare is used")
        // Fruit is capped at its one-line width; the other three share alike.
        val extra = listOf(w[1] - 90, w[2] - 160, w[3] - 140)
        assertTrue(extra.max() - extra.min() <= 1, "even spread, got $w")
    }

    @Test
    fun `a table whose every cell fits on one line is untouched`() {
        assertEquals(listOf(50, 80), columnWidths(intArrayOf(30, 40), intArrayOf(50, 20), intArrayOf(50, 80), 200))
    }

    @Test
    fun `when the body itself must wrap the floors still hold`() {
        val w = columnWidths(intArrayOf(40, 60), intArrayOf(300, 500), intArrayOf(300, 500), 400)
        assertTrue(w.sum() <= 400)
        assertTrue(w[0] >= 40 && w[1] >= 60)
    }

    @Test
    fun `random tables never exceed the room nor a one-line width`() {
        val rnd = java.util.Random(11)
        repeat(2000) {
            val n = 1 + rnd.nextInt(6)
            val min = IntArray(n) { 5 + rnd.nextInt(100) }
            val full = IntArray(n) { min[it] + rnd.nextInt(300) }
            val body = IntArray(n) { rnd.nextInt(full[it] + 1) }
            val room = min.sum() + rnd.nextInt(900)
            val w = columnWidths(min, body, full, room)
            assertTrue(w.sum() <= room)
            for (c in 0 until n) assertTrue(w[c] >= min[c] && w[c] <= full[c], "$c in $w")
        }
    }

    @Test
    fun `a column of numbers is numeric and words are not`() {
        assertTrue(isNumericColumn(listOf("85", "105", "3.5", "-2", "1,200", "12%", "")))
        assertFalse(isNumericColumn(listOf("85", "about 90")))
        assertFalse(isNumericColumn(listOf("Fruit A", "Fruit B")))
        assertFalse(isNumericColumn(listOf("", " ")))
    }

    private fun txt(s: String) = listOf(com.inkfirst.core.Inline.Text(s))

    @Test
    fun `a lone equals or dash is bound to its neighbours`() {
        assertEquals("Label (0\u00A0=\u00A0Mandarin, 1\u00A0=\u00A0Grapefruit)",
            cellText(txt("Label (0 = Mandarin, 1 = Grapefruit)")).text)
        assertEquals("a\u00A0-\u00A0b", cellText(txt("a - b")).text)
        assertEquals("well-known x=1", cellText(txt("well-known x=1")).text, "only a LONE sign")
    }

    @Test
    fun `a wrapping header breaks before its parenthesis`() {
        assertEquals("Label\n(0\u00A0=\u00A0Mandarin, 1\u00A0=\u00A0Grapefruit)",
            cellText(txt("Label (0 = Mandarin, 1 = Grapefruit)"), breakBeforeParen = true).text)
        assertEquals("(grams)", cellText(txt("(grams)"), breakBeforeParen = true).text, "nothing before it")
        assertEquals("Weight (grams)", cellText(txt("Weight (grams)")).text, "only when asked")
    }

    @Test
    fun `the cell keeps its length so spans still index it`() {
        val src = "Label (0 = Mandarin, 1 = Grapefruit)"
        assertEquals(src.length, cellText(txt(src), breakBeforeParen = true).text.length)
    }
}
