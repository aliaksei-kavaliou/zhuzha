package com.inkfirst.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The bookmark pennant: a tab with a notch bitten out of its foot.
 *
 * ONE SHAPE, ONE DEFINITION, AND ONE MARK - not one symbol doing two jobs.
 * That distinction was argued and it is the reason this is shared at all.
 *
 * On paper there are not two marks. A dog-ear or a ribbon is a single
 * physical thing, and the whole of its usefulness is that it is visible from
 * BOTH SIDES: from within, it is the page you stopped on; from without, on a
 * closed book on a shelf, it is how you know that book is the one you are
 * part-way through. The app draws exactly that - the reader's header shows it
 * on the page, the Library shows it on the closed book - so this is one mark
 * seen from two places and not two meanings sharing a glyph.
 *
 * THE ANALOGY HAS ONE SEAM, and it is worth knowing before someone treats
 * them as interchangeable. On paper the two views are the same object, so a
 * book with nothing tucked in it shows nothing. Here they are separate state:
 * the header's pennant means "you bookmarked THIS page", deliberate, while
 * the shelf's means "this is the book you were last in", which the app
 * notices by itself. So a book carrying no bookmark at all still wears one on
 * the shelf. Left alone on purpose - the shelf's job is to answer *where was
 * I*, and last-read answers it where a bookmark the reader never set would
 * not.
 *
 * It replaced a filled triangle on the shelf. The triangle was legible and
 * meant nothing; the reader had to learn it. This one the reader has already
 * met.
 *
 * Flat ink, optionally on a paper outline, so there is no grey here for
 * e-ink to dither.
 *
 * NOT DEAD CODE, though a reading of the shipped covers says it is. Every cover in
 * the APK is white at its top-right corner — the house style ORDERS a pure white
 * background — so on every book that exists today the outline is white-on-white and
 * draws nothing you can see. Measured on the panel 2026-11-21 against a deliberately
 * darkened cover: the pennant is flat black, and WITHOUT the outline it disappears
 * into a dark ground completely. Delete it the day the house style stops promising
 * white, and not before.
 *
 * @param outline a paper border drawn OUTSIDE the ink, for when the pennant
 *   stands on artwork rather than on a blank page. Room for it is reserved on
 *   every edge but the TOP, which the pennant hangs from. Zero, the default,
 *   is the bare shape the reader's header uses.
 */
@Composable
fun BookmarkPennant(
    width: Dp,
    height: Dp,
    modifier: Modifier = Modifier,
    outline: Dp = 0.dp,
    /** [Ink], or a colour book's accent ([LocalAccent]). */
    color: Color = Ink,
) {
    Canvas(
        modifier = modifier
            .size(width + outline * 2, height + outline)
            // The stroke straddles the path, so its outer half would spill
            // past the top and right edges, where there is deliberately no
            // room. Clip rather than inset: an inset would move the pennant
            // off the corner it is supposed to be tucked into.
            .clipToBounds(),
    ) {
        val o = outline.toPx()
        // Room for the outline on the left, the right and the FOOT — every
        // edge that meets a picture. Not the TOP: the pennant hangs from the
        // head of the cover the way a ribbon comes out of the head of a book,
        // so its upper half is meant to run off and is clipped away.
        val path = pennantPath(left = o, right = size.width - o, h = size.height - o)
        if (o > 0f) drawPath(path, color = Paper, style = Stroke(width = o * 2f))
        drawPath(path, color = color)
    }
}

/**
 * The pennant, spanning [left]..[right] and hanging [h] from the top.
 *
 * The notch is a fixed share of the height so the shape keeps its proportions
 * at any size — the shelf draws it half again as big as the reader does.
 */
private fun pennantPath(left: Float, right: Float, h: Float): Path {
    val notch = h * PENNANT_NOTCH
    return Path().apply {
        moveTo(left, 0f)
        lineTo(right, 0f)
        lineTo(right, h)
        lineTo((left + right) / 2f, h - notch)
        lineTo(left, h)
        close()
    }
}

/** How far the bite rises into the foot, as a share of the height. */
private const val PENNANT_NOTCH = 0.28f
