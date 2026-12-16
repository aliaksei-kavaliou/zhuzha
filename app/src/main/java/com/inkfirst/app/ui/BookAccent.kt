package com.inkfirst.app.ui

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.inkfirst.core.CourseStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * A colour book's ONE chrome colour, taken from its own cover.
 *
 * A colour book on a phone set in black-and-white chrome reads as unfinished,
 * so its book chrome — the TRY THIS / RECAP bands, headings, the "≡ Contents"
 * link, the bookmark ribbon, the Contents' current-chapter marker — takes the
 * dominant spot colour of its cover, darkened until it reads as text on white.
 * Every book on the shelf then looks like itself: wood-orange for a whittling
 * book, a blue for one about the sea.
 *
 * [Ink] everywhere else, and that is most of the point: a grey book, any book
 * on an Onyx, any screen that is not a book (Settings, New course), and a
 * colour book whose cover has not arrived yet. The e-ink palette in
 * [InkTheme.kt] is never changed — colour is a second palette that exists only
 * where colour is on, which is what the colour-mode decision said
 * (CLAUDE.md, "A COLOUR MODE").
 *
 * Body text stays [Ink] in every book. Colour is for chrome, not for reading.
 *
 * Colour never changes a measurement, so none of the pagination rules are
 * touched by this: nothing here can repaginate.
 */
// `staticCompositionLocalOf`, not `compositionLocalOf`: the accent is set once
// per screen and practically never changes, and the static flavour skips the
// per-reader tracking that a frequently-changing value would pay for.
internal val LocalAccent = staticCompositionLocalOf { Ink }

/**
 * The accent for [slug], read off the disk.
 *
 * `produceState` runs its block in a coroutine and recomposes when it sets
 * `value`, so the cover decode never blocks the main thread. Its FIRST frame
 * is drawn in `initialValue` — and that used to be [Ink], so every book
 * opened black and turned colour a moment later, which on a phone reads as
 * a flicker. Now the first frame takes the colour this process last worked
 * out for the book ([lastKnownAccent]): the shelf works out every book's
 * accent as it loads, so a book opened from the shelf, or a screen opened
 * from another screen of the same book, is in colour from its first frame.
 * Only a cold start straight into a book still begins in [Ink].
 *
 * [refresh] is [BackgroundWork.written]: a book's cover is drawn AFTER its
 * outline is approved, so the reader of a brand-new book picks the colour up
 * the moment the cover lands, without reopening the book.
 */
@Composable
internal fun rememberBookAccent(store: CourseStore, slug: String, refresh: Int = BackgroundWork.written): Color =
    produceState(initialValue = lastKnownAccent[slug] ?: Ink, store, slug, refresh) {
        value = withContext(Dispatchers.IO) {
            val colour = store.load(slug)?.colourPictures == true
            bookAccent(slug, store.bookCoverFile(slug), colour)
        }
    }.value

/**
 * The accent for a book whose cover is [cover]: [Ink] unless the book is a
 * colour book, on a device that shows colour, with a cover that has colour in
 * it.
 *
 * NOT ON AN ONYX, even for a colour book. The Go 7 is a black-and-white panel,
 * and an accent there is a dithered grey on every heading — the "no greys"
 * rule at its worst, on text. A colour (Kaleido) Onyx would want it; telling
 * the two apart needs a panel check that does not exist yet.
 */
internal fun bookAccent(slug: String, cover: File?, colourBook: Boolean): Color {
    val accent = accentFor(cover, colourBook)
    // By SLUG, not by the cover's folder: a book with no cover of its own
    // falls back to chapter 1's opening picture, which lives in figures/.
    lastKnownAccent[slug] = accent
    return accent
}

private fun accentFor(cover: File?, colourBook: Boolean): Color {
    if (!colourBook || PenSupport.isOnyxDevice || cover == null || !cover.exists()) return Ink
    val key = cover.absolutePath + "@" + cover.lastModified()
    accentCache[key]?.let { return it }
    val accent = decodeSmall(cover)?.let { accentFromPixels(it) }?.let { Color(readableOnPaper(it)) } ?: Ink
    accentCache[key] = accent
    return accent
}

// Keyed on path AND modification time, so a redrawn cover is read again.
// Small: one entry per book opened in this process.
private val accentCache = java.util.concurrent.ConcurrentHashMap<String, Color>()

// The last accent worked out per book SLUG, read synchronously as a screen's
// first frame (see [rememberBookAccent]). Only ever a hint: the decode still
// runs and corrects it, so a stale entry lasts one frame at most.
private val lastKnownAccent = java.util.concurrent.ConcurrentHashMap<String, Color>()

/** The cover at roughly 64px across — plenty to find a dominant colour in. */
private fun decodeSmall(file: File): IntArray? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= 64) sample *= 2
    val bmp = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: return null
    val pixels = IntArray(bmp.width * bmp.height)
    bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
    bmp.recycle()
    return pixels
}

/** Hue buckets of 30°: fine enough to split orange from red, coarse enough to pool a wash. */
private const val HUE_BUCKETS = 12

/** Below this HSV saturation a pixel is ink, paper or a grey fill — not the spot colour. */
private const val MIN_SATURATION = 0.25f

/** Below this share of coloured pixels the cover has no spot colour to speak of. */
private const val MIN_COLOURED_SHARE = 0.01f

/**
 * The dominant spot colour among [pixels] (ARGB), or null if there is none.
 *
 * The house style draws a colour book as black ink, white paper and two or
 * three flat colours, so the useful pixels are the SATURATED ones: ink, paper
 * and grey fills all fail the saturation test and drop out. What remains is
 * pooled by hue, weighted by saturation so a strong orange outvotes a pale
 * one, and the heaviest pool's average is the answer. Plain integer maths
 * rather than `android.graphics.Color`, so a JVM unit test can call it.
 */
internal fun accentFromPixels(pixels: IntArray): Int? {
    val weight = FloatArray(HUE_BUCKETS)
    val rSum = FloatArray(HUE_BUCKETS)
    val gSum = FloatArray(HUE_BUCKETS)
    val bSum = FloatArray(HUE_BUCKETS)
    var coloured = 0
    for (p in pixels) {
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        val hi = max(r, max(g, b))
        val lo = min(r, min(g, b))
        if (hi < 64) continue // near black: ink
        val sat = (hi - lo).toFloat() / hi
        if (sat < MIN_SATURATION) continue
        coloured++
        val bucket = (hue(r, g, b, hi, lo) / (360f / HUE_BUCKETS)).toInt().coerceIn(0, HUE_BUCKETS - 1)
        weight[bucket] += sat
        rSum[bucket] += r * sat
        gSum[bucket] += g * sat
        bSum[bucket] += b * sat
    }
    if (pixels.isEmpty() || coloured < pixels.size * MIN_COLOURED_SHARE) return null
    val best = weight.indices.maxByOrNull { weight[it] } ?: return null
    val w = weight[best]
    return rgb((rSum[best] / w).roundToInt(), (gSum[best] / w).roundToInt(), (bSum[best] / w).roundToInt())
}

/** HSV hue in degrees, 0 until 360. */
private fun hue(r: Int, g: Int, b: Int, hi: Int, lo: Int): Float {
    val d = (hi - lo).toFloat()
    if (d == 0f) return 0f
    val h = when (hi) {
        r -> 60f * (((g - b) / d) % 6f)
        g -> 60f * ((b - r) / d + 2f)
        else -> 60f * ((r - g) / d + 4f)
    }
    return if (h < 0f) h + 360f else h
}

/**
 * The minimum WCAG contrast against [Paper] for anything set in the accent.
 * 4.5:1 is the body-text level; the accent also lands on small bold labels.
 */
internal const val ACCENT_MIN_CONTRAST = 4.5

/**
 * [argb] darkened, hue kept, until it reads on white at [ACCENT_MIN_CONTRAST].
 *
 * A cover's spot colour is usually a light wash — the badges' orange measures
 * about 2:1 against white, which as a label would be barely there. Scaling all
 * three channels together keeps the hue and walks the colour toward black.
 */
internal fun readableOnPaper(argb: Int): Int {
    var r = (argb shr 16) and 0xFF
    var g = (argb shr 8) and 0xFF
    var b = argb and 0xFF
    // 0.92 a step reaches black from white in ~60 steps; the guard is only
    // for the impossible case, so the loop cannot run away.
    repeat(80) {
        if (contrastOnWhite(r, g, b) >= ACCENT_MIN_CONTRAST) return rgb(r, g, b)
        r = (r * 0.92f).toInt(); g = (g * 0.92f).toInt(); b = (b * 0.92f).toInt()
    }
    return rgb(r, g, b)
}

/** WCAG 2 contrast ratio of an sRGB colour against pure white. */
internal fun contrastOnWhite(r: Int, g: Int, b: Int): Double {
    fun lin(c: Int): Double = (c / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
    val l = 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)
    return 1.05 / (l + 0.05)
}

private fun rgb(r: Int, g: Int, b: Int): Int =
    (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

/**
 * Coloured pixels to white, ink left alone — in place, ARGB.
 *
 * Keyed on SATURATION, not brightness, and done at FULL size before any
 * downscale. A brightness push was tried on badges once and wrecked them:
 * shrinking line art averages each stroke with the white beside it, so a hard
 * threshold erases the strokes too (see [badgeColorFilter]). Ink is
 * unsaturated at any brightness, so this leaves every stroke exactly as drawn
 * and lifts only the fill. Each pixel goes to grey, then toward white by its
 * saturation AND its brightness: a pale fill is fully white, a dark tinted
 * stroke does not move, and a half-tone edge is lifted part of the way.
 */
internal fun whitenColour(px: IntArray) {
    for (i in px.indices) {
        val p = px[i]
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        val hi = maxOf(r, g, b)
        val lo = minOf(r, g, b)
        if (hi == 0 || hi == lo) continue
        val sat = (hi - lo).toFloat() / hi
        // Dark pixels are ink whatever their tint: a JPEG stroke is often a
        // warm near-black whose saturation alone would read as "fill", and
        // lifting it would punch holes in the outline. So the lift also
        // scales with brightness — nothing below ~30% moves at all.
        val bright = ((hi / 255f - 0.3f) / 0.4f).coerceIn(0f, 1f)
        val w = (sat * WHITEN_GAIN).coerceAtMost(1f) * bright
        val grey = (0.299f * r + 0.587f * g + 0.114f * b)
        val v = (grey + (255f - grey) * w).toInt().coerceIn(0, 255)
        px[i] = (p and 0xFF000000.toInt()) or (v shl 16) or (v shl 8) or v
    }
}

/** How fast saturation turns into white: ~0.33 saturation and above is all the way. */
private const val WHITEN_GAIN = 3f
