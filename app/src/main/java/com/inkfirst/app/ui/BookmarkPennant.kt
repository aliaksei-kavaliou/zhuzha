package com.inkfirst.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The bookmark pennant: a tab with a notch bitten out of its foot.
 *
 * ONE SHAPE, ONE DEFINITION, because it now means the same thing in two
 * places. In the reader's header it says "this page is bookmarked"; on the
 * Library shelf it says "this is the book you were last in". Those are not
 * the same event - one the reader sets on purpose and the other the app
 * notices - but they answer the same question, *where was I*, and a shelf of
 * paper books answers it with exactly this: a ribbon sticking out of one of
 * them.
 *
 * It replaced a filled triangle on the shelf. The triangle was legible and
 * meant nothing; the reader had to learn it. This one the reader has already
 * met.
 *
 * Flat ink, optionally on a paper outline, so there is no grey here for
 * e-ink to dither.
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
        drawPath(path, color = Ink)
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
