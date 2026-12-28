package com.inkfirst.app.ui

import org.junit.jupiter.api.Assertions.assertEquals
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
}
