package com.inkfirst.app.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The accent is the cover's SPOT colour, never its ink, paper or grey fills,
 * and whatever it is, it must read as text on white.
 */
class BookAccentTest {

    private fun argb(rgb: Int) = (0xFF shl 24) or rgb
    private fun r(c: Int) = (c shr 16) and 0xFF
    private fun g(c: Int) = (c shr 8) and 0xFF
    private fun b(c: Int) = c and 0xFF

    /** A cover as the house style draws it: mostly paper, ink lines, a grey fill, and [spot]. */
    private fun cover(vararg spot: Pair<Int, Int>): IntArray {
        val px = ArrayList<Int>()
        repeat(600) { px += argb(0xFFFFFF) } // paper
        repeat(150) { px += argb(0x111111) } // ink
        repeat(150) { px += argb(0x888888) } // a grey fill — the gloves on the whittling cover
        for ((rgb, n) in spot) repeat(n) { px += argb(rgb) }
        return px.toIntArray()
    }

    @Test
    fun `the spot colour wins over ink, paper and grey`() {
        val accent = accentFromPixels(cover(0xE8904A to 80))!! // a wood/fox orange
        assertEquals(0xE8, r(accent)); assertEquals(0x90, g(accent)); assertEquals(0x4A, b(accent))
    }

    @Test
    fun `the heavier colour wins when there are two`() {
        val accent = accentFromPixels(cover(0x3A6FB0 to 30, 0xE8904A to 90))!!
        assertTrue(r(accent) > b(accent), "orange should win, got ${Integer.toHexString(accent)}")
    }

    @Test
    fun `a black-and-white cover has no accent`() {
        assertNull(accentFromPixels(cover()))
        assertNull(accentFromPixels(IntArray(0)))
    }

    @Test
    fun `a speck of colour is not an accent`() {
        // Under one percent of the picture: a stray tinted pixel from JPEG, not a spot colour.
        assertNull(accentFromPixels(cover(0xE8904A to 5)))
    }

    @Test
    fun `a pale accent is darkened until it reads on white, keeping its hue`() {
        val pale = argb(0xF5B98A) // the badge orange: ~1.8:1 on white
        assertTrue(contrastOnWhite(r(pale), g(pale), b(pale)) < ACCENT_MIN_CONTRAST)
        val dark = readableOnPaper(pale)
        assertTrue(contrastOnWhite(r(dark), g(dark), b(dark)) >= ACCENT_MIN_CONTRAST)
        // Still orange: red the strongest channel, blue the weakest.
        assertTrue(r(dark) > g(dark) && g(dark) > b(dark))
    }

    @Test
    fun `an accent that already reads is left alone`() {
        val navy = argb(0x1F3A68)
        assertEquals(navy, readableOnPaper(navy))
    }
}

/** On an Onyx a colour book's mascot goes back to white: fill lifted, ink kept. */
class WhitenColourTest {
    private fun argb(rgb: Int) = (0xFF shl 24) or rgb

    @Test
    fun `the accent fill turns white and the ink stays black`() {
        val px = intArrayOf(argb(0xF5B98A), argb(0x111111), argb(0xFFFFFF), argb(0x777777))
        whitenColour(px)
        assertEquals(argb(0xFFFFFF), px[0]) // pale orange fill -> white
        assertEquals(argb(0x111111), px[1]) // ink untouched
        assertEquals(argb(0xFFFFFF), px[2]) // paper untouched
        assertEquals(argb(0x777777), px[3]) // a grey line untouched: no brightness push
    }

    @Test
    fun `a warm near-black stroke stays ink`() {
        // JPEG ink often carries a tint; its saturation is high but it is a stroke.
        val px = intArrayOf(argb(0x3A2A20))
        whitenColour(px)
        assertTrue((px[0] and 0xFF) < 0x40, "stroke lifted to ${Integer.toHexString(px[0])}")
    }

    @Test
    fun `a half-tone edge between ink and fill is lifted part of the way`() {
        val px = intArrayOf(argb(0x8C6A4E)) // ~55% bright, orange-tinted
        whitenColour(px)
        val v = px[0] and 0xFF
        assertTrue(v in 0x80..0xF8, "got ${Integer.toHexString(px[0])}")
    }
}
