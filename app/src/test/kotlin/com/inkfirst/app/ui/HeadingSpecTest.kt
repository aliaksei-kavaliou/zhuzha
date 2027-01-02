package com.inkfirst.app.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HeadingSpecTest {
    private val base = mapOf(1 to 30f, 2 to 24f, 3 to 20f, 4 to 18f)

    @Test
    fun sizesUpTo1_5AreUnchanged() {
        for (scale in listOf(0.85f, 1.0f, 1.15f, 1.3f, 1.5f)) {
            for ((level, sp) in base) {
                assertEquals(sp * scale, headingSpec(level, scale).style.fontSize.value, 0.01f)
            }
        }
    }

    @Test
    fun aTitleStillGrowsAtEveryStep() {
        val sizes = listOf(1.3f, 1.5f, 1.75f, 2.0f).map { headingSpec(1, it).style.fontSize.value }
        assertTrue(sizes.zipWithNext().all { (a, b) -> b > a }, sizes.toString())
    }

    @Test
    fun past1_5OnlyTheBodyGrowsButHeadingsStayLarger() {
        val h1 = headingSpec(1, 2.0f).style.fontSize.value
        assertEquals(36f + 12f, h1, 0.01f) // 48sp, not 60
        for (level in 1..3) {
            assertTrue(headingSpec(level, 2.0f).style.fontSize.value > 18f * 2.0f)
            assertTrue(
                headingSpec(level, 2.0f).style.fontSize.value >
                    headingSpec(level + 1, 2.0f).style.fontSize.value,
            )
        }
    }
}
