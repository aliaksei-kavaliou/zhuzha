package com.inkfirst.app.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkfirst.core.Block
import com.inkfirst.core.plainText
import com.inkfirst.core.isCodeFence
import com.inkfirst.core.FIGURE_ASPECT
import com.inkfirst.core.badgeKindFor
import com.inkfirst.core.splitExerciseBody
import com.inkfirst.core.parseInlines
import com.inkfirst.core.splitInlineMarkdownAt
import com.inkfirst.core.Inline

/**
 * Packs a chapter's Blocks into pages of at most [contentHeightPx] tall.
 * V2.0 discipline: every block is atomic — a block that doesn't fit on the
 * current page moves whole to the next. Consequence: some pages will end
 * with visible whitespace. Paragraph splitting is a follow-up (v2.1).
 *
 * [fontScale] multiplies every text style (fontSize + lineHeight) uniformly.
 * The renderer must use the same scale for the layout to match this pack.
 *
 * [hasBadge] answers "does this course have a mascot badge for this block
 * kind?" — a badge makes an exercise/recap label row taller than the label
 * text alone, and the renderer must agree or the page overflows.
 *
 * [hasFigureImage] answers "did this figure's `src` actually get generated?".
 * An illustrated figure is measured as a fixed-ratio picture; one still
 * waiting for its picture is measured as the alt-text box the reader draws
 * instead. The renderer must answer the same question the same way or pages
 * will overflow.
 */
/**
 * One block, or part of one, placed on a page.
 *
 * [index] is the block's position in the chapter's block list, carried
 * explicitly because a paragraph may now appear on two consecutive pages —
 * the old "sum the sizes of earlier pages" arithmetic would double-count it.
 * Annotations, bookmarks and ink all anchor to this index, and splitting a
 * paragraph must not change it.
 *
 * [skippedPx] is the height of this block's lines shown on earlier pages, so
 * a continuation can report a *virtual* block top — the y the block would
 * have started at had it not been split. Every stored stroke offset is
 * relative to that, so ink keeps working across a split with no change to the
 * on-disk format: a stroke on a line that is now on the previous page simply
 * clips off the top.
 */
data class PageItem(
    val block: Block,
    val index: Int,
    val skippedPx: Int = 0,
)

/**
 * Which block, if any, owns the blank tail of page [pageIndex].
 *
 * Ink is anchored to a block and a block owns down to its own box, so a
 * stroke drawn in the white below the last box on a page belonged to nobody:
 * the renderer skipped it and the hit-test — which deliberately uses the same
 * bounds — could not erase it either. Pulled off the Boox to be sure of it:
 * `block_index=25, y 749..1245`, on disk and drawn nowhere, accumulating.
 *
 * The last block on a page owns the white under it, because on THIS page
 * nothing follows it to claim it. Two cases must not be extended, and they
 * are why this is a rule and not just "the last item":
 *
 *  - **A block that continues overleaf.** Ink below the head's box belongs to
 *    the piece after it. Extending the head would draw the same stroke on
 *    both pages — "now I have 2 mugs on p5 and 6".
 *  - **An answer piece**, which carries its exercise's index and reports no
 *    bounds of its own. Extending that index would let the exercise above
 *    claim ink lying over the answer.
 */
internal fun tailOwnerOf(pages: List<List<PageItem>>, pageIndex: Int): Int? {
    val last = pages.getOrNull(pageIndex)?.lastOrNull() ?: return null
    if (isAnswerPiece(last.block)) return null
    return if (continuedBlockOf(pages, pageIndex) != null) null else last.index
}

/**
 * The block whose text carries on past the foot of page [pageIndex], if any.
 *
 * Only the last item on a page can continue, so there is at most one. ONE
 * RULE, ONE PLACE: [tailOwnerOf] asks this to decide who owns the blank tail,
 * and the ink overlays ask it to decide where a piece's claim on ink STOPS.
 * Those used to be the same fact derived twice, and they disagreed by the
 * ownership slop — which is how a mark made on the first line of a
 * continuation was also drawn on the last line of the page before it.
 */
internal fun continuedBlockOf(pages: List<List<PageItem>>, pageIndex: Int): Int? {
    val last = pages.getOrNull(pageIndex)?.lastOrNull() ?: return null
    if (isAnswerPiece(last.block)) return null
    return last.index.takeIf { pages.getOrNull(pageIndex + 1)?.firstOrNull()?.index == it }
}

/**
 * Which piece of a split block page [pageIndex] shows — [start] is its offset
 * into the block — and where every piece of that block starts. Null when the
 * block is not split, or not on this page.
 *
 * The piece offsets are [PageItem.skippedPx], integers straight out of the
 * pagination, so the page that RECORDS a piece on a stroke and the page that
 * later ASKS about it compare the same number, not two measurements of it.
 */
internal data class PieceInfo(val start: Int, val starts: List<Int>)

internal fun pieceOf(pages: List<List<PageItem>>, pageIndex: Int, blockIndex: Int): PieceInfo? {
    val here = pages.getOrNull(pageIndex)
        ?.firstOrNull { it.index == blockIndex && !isAnswerPiece(it.block) }
        ?: return null
    val starts = pages.asSequence()
        .flatten()
        .filter { it.index == blockIndex && !isAnswerPiece(it.block) }
        .map { it.skippedPx }
        .distinct()
        .toList()
    if (starts.size < 2) return null
    return PieceInfo(here.skippedPx, starts)
}

fun paginate(
    blocks: List<Block>,
    contentWidthPx: Int,
    contentHeightPx: Int,
    density: Density,
    measurer: TextMeasurer,
    fontScale: Float = 1.0f,
    lineSpacing: Float = 1.0f,
    hasFigureImage: (String) -> Boolean = { false },
    hasBadge: (String) -> Boolean = { false },
    inkTopMarginPx: Int = 0,
    /** The book's own word for "Answer:", measured as the renderer draws it. */
    answerPrefix: String = "Answer:",
    /**
     * Whether the answer of the exercise at this block index is open.
     *
     * NOTHING IS RESERVED FOR A CLOSED ANSWER ANY MORE. A two-state block
     * used to be measured in its TALLER state always, so the page carried
     * the whole revealed answer as white space from the moment it was laid
     * out — on a small screen that is a page holding one "Show answer"
     * button and nothing else. Reserving space for a closed answer was
     * never necessary: on reveal the text simply flows lower, and pagination
     * is allowed to change with it.
     *
     * It can, and this is it: the closed block measures to its button, the
     * open one to its answer, and opening one repaginates from there. The
     * reader's own handwriting is safe because the working room sits ABOVE
     * the answer and does not move; what moves is the text after it, which
     * is exactly what "flows lower" means.
     */
    isRevealed: (Int) -> Boolean = { false },
): List<List<PageItem>> {
    if (blocks.isEmpty() || contentWidthPx <= 0 || contentHeightPx <= 0) {
        return listOf(blocks.mapIndexed { i, b -> PageItem(b, i) })
    }

    // THE BOTTOM OF THE PAGE SHOULD BE THE BOTTOM OF THE PAGE. This was 10%,
    // and the comment justifying it — "TextMeasurer under-counts by roughly a
    // half-line per block" — was stale. Measured block by block against the
    // drawn height on 2026-10-06: paragraphs, figures and fences match their
    // estimate EXACTLY (0-3px across a whole chapter). Only headings and the
    // byline were short, by a line each, and those are allowed for where they
    // are measured rather than here.
    //
    // 10% is a line and a half held back from every page, which is what made
    // the foot of the text block wander: a page of prose ended wherever the
    // haircut happened to land. A reader expects a STABLE page view — prose
    // starting and ending in the same place page after page — and a bottom
    // gap that wanders is the one thing that breaks it. That is what a
    // printed text block does.
    //
    // 2% is left because the failure mode is asymmetric: a page that
    // over-fills clips its last line, and a page that under-fills by a few
    // pixels is invisible.
    val budget = ((contentHeightPx - inkTopMarginPx) * 0.98f).toInt()

    val lineHeightPx = with(density) { (30.sp * fontScale * lineSpacing).toPx().toInt() }

    // THE MODEL SIZES THE ROOM; THIS TURNS IT INTO ROWS. `room="60%"` means
    // sixty percent of a page, which is the only unit that means the same
    // thing on the Boox, on a phone and at every font size — see
    // [roomRowsFor]. Converted once here so the renderer, the splitter and
    // the ladder all keep working in [FENCE_SPACE_ROWS] and none of them has
    // to learn a second unit.
    val roomRowPx = with(density) { (ANSWER_RULE_SPACING * fontScale).toPx() }
    val sized = blocks.map { b ->
        val pct = (b as? Block.CustomFence)
            ?.takeIf { it.kind == "exercise" && it.params[FENCE_SPACE_ROWS] == null }
            ?.params?.get(FENCE_ROOM)?.trim()?.removeSuffix("%")?.trim()?.toIntOrNull()
        // A WRITTEN ANSWER IS SIZED BY THE ANSWER, whatever the model asks
        // for. It knows what a DRAWING needs — that is the whole reason the
        // percentage exists, and nothing in the code can tell a mug from a
        // yes. But for ruled lines the code holds the better evidence: it
        // has the answer itself, and a reader writing "6.0" needs one line
        // however generous the brief felt. Seen on a freshly generated
        // chapter, where a one-digit answer was asked 20% of a page.
        //
        // So: a request may SHRINK the room for a written answer, never
        // inflate it. For a grid it stands as written.
        val natural = (b as? Block.CustomFence)?.let {
            if (it.params["space"] == "lines") {
                answerSpaceLineCount(splitExerciseBody(it.body).second, ruled = true)
            } else {
                null
            }
        }
        if (pct == null) {
            b
        } else {
            val asked = roomRowsFor(pct, budget, roomRowPx)
            val rows = if (natural != null) minOf(asked, natural) else asked
            (b as Block.CustomFence).copy(
                params = b.params + (FENCE_SPACE_ROWS to rows.toString()),
            )
        }
    }

    // A REVEALED ANSWER IS A PIECE OF ITS OWN, AND FLOWS LIKE ONE.
    //
    // "Show answer" took a chapter from 11 pages to 12 and left the page
    // being read holding four lines of task and nothing else. The fix is to
    // treat the answer as a separate element: it may take the next page
    // alone, and it may split down to a single line.
    //
    // The cause is structural. The answer was part of the
    // exercise BLOCK, so revealing it changed the block's height, which
    // changed how the block was divided, which moved the task and the
    // working room — and the reader's handwriting with them. Every rule
    // written to contain that (reserve the revealed height; measure an inked
    // block revealed; never divide an inked block) was paying for the same
    // mistake, and each one cost a page of white somewhere else.
    //
    // Split here, before a single placement decision is made, so the rest of
    // the paginator never sees a two-state block:
    //
    //   head — band, task, working room. Measured and placed exactly as the
    //          closed block was, so revealing cannot move it.
    //   tail — the answer, and the rule that closes the block. An ordinary
    //          piece: it fills the space left on the page, moves to the next
    //          one when it does not fit, and splits like prose when it is
    //          longer than a page.
    //
    // Both carry the SOURCE block's index, so bookmarks, search and the
    // reveal's own page-follow keep working. The tail does not report its
    // bounds to the ink overlay (see FENCE_ANSWER_PIECE), so a stroke stays
    // anchored to the head where it was drawn.
    val pieces = mutableListOf<Block>()
    val srcOf = mutableListOf<Int>()
    sized.forEachIndexed { i, b ->
        val answer = (b as? Block.CustomFence)
            ?.takeIf { it.kind == "exercise" && isRevealed(i) }
            ?.let { splitExerciseBody(it.body).second.trim() }
            ?.takeIf { it.isNotBlank() }
        if (answer == null) {
            pieces += b
            srcOf += i
            return@forEachIndexed
        }
        val fence = b as Block.CustomFence
        // The head needs an EXPLICIT row count. `showsReveal` is false on a
        // head, and without a count of its own a head draws no working room
        // at all — which is right for a head the task runs past, and wrong
        // here, where the head is the whole task.
        val rows = fence.params[FENCE_SPACE_ROWS]
            ?: if (fence.params["space"] == "none") {
                "0"
            } else {
                answerSpaceLineCount(answer, fence.params["space"] == "lines").toString()
            }
        pieces += fence.copy(
            params = fence.params + (FENCE_CONT_TO to "1") + (FENCE_SPACE_ROWS to rows),
        )
        srcOf += i
        pieces += fence.copy(
            body = "answer: $answer",
            // FENCE_ROOM comes off: the tail has no working room, and left on
            // it the rung that lets a requested room share a nearly empty
            // page would treat the answer as a drawing area.
            params = fence.params - FENCE_ROOM +
                (FENCE_CONT_FROM to "1") +
                (FENCE_SPACE_ROWS to "0") +
                (FENCE_ANSWER_PIECE to "1"),
        )
        srcOf += i
    }

    val pages = mutableListOf<MutableList<PageItem>>()
    pages.add(mutableListOf())
    var height = 0

    fun newPage() {
        pages.add(mutableListOf())
        height = 0
    }

    var i = 0
    // Set when a paragraph was split: the text still to place, and how much of
    // the original block's height has already been shown.
    // What a split left over, waiting for the next page. Widened from
    // Block.Paragraph when fences learned to split: a bordered block can be
    // carried too, and the loop treats a carried block exactly like any other.
    var carry: Block? = null
    var carriedPx = 0
    // Set when an opener was placed on an empty page and its content would
    // not fit beside it: the next block joins it regardless. See below.
    var forceNext = false

    while (i < pieces.size) {
        val block = carry ?: pieces[i]
        val atTop = pages.last().isEmpty()
        val h = estimateHeight(
            block, contentWidthPx, density, measurer, fontScale, lineSpacing,
            hasFigureImage, hasBadge, atPageTop = atTop, answerPrefix = answerPrefix,
            revealed = isRevealed(srcOf[i]),
        )
        // Keep-with-next: don't orphan a heading at the bottom of a page. If a
        // heading is about to land and the block after it wouldn't fit on the
        // same page, push the heading too — provided the pair fits together on
        // an empty page, or we would loop.
        val opensSomething = block is Block.Heading ||
            (block is Block.CustomFence && block.kind == "meta")
        val requiredHeight = if (opensSomething && i + 1 < pieces.size) {
            val next = pieces[i + 1]
            // A heading must not be orphaned at the foot of a page — but it
            // only needs ENOUGH of what follows to look attached, not all of
            // it. Requiring the whole next block was what left half-empty
            // pages once paragraphs could split: a heading plus a nine-line
            // paragraph wouldn't fit, so both moved and the rest of the page
            // was lost even though six lines would have gone under it.
            val nextH = if (next is Block.Table) {
                // A table under a heading needs its head and two rows beside
                // it, not the whole table — it splits between rows like prose
                // splits between lines.
                val layout = tableLayout(next, contentWidthPx, density, measurer, fontScale, lineSpacing)
                minOf(layout.piecePx(next), tableKeepWithHeadingPx(next, layout))
            } else if (next is Block.Paragraph) {
                minOf(
                    estimateHeight(
                        next, contentWidthPx, density, measurer, fontScale, lineSpacing,
                        hasFigureImage, hasBadge, answerPrefix = answerPrefix,
                        revealed = isRevealed(srcOf[i + 1]),
                    ),
                    lineHeightPx * MIN_LINES_UNDER_HEADING,
                )
            } else {
                estimateHeight(
                    next, contentWidthPx, density, measurer, fontScale, lineSpacing,
                    hasFigureImage, hasBadge, answerPrefix = answerPrefix,
                    revealed = isRevealed(srcOf[i + 1]),
                )
            }
            if (h + nextH <= budget) h + nextH else h
        } else {
            h
        }

        // Forced, and it does not fit: take the lines that do and carry the
        // rest. The force exists so an opener is not left alone on a page,
        // and a few lines under the title satisfy that exactly as well as the
        // whole paragraph — which is the rule `requiredHeight` above already
        // applies when it caps the next block at MIN_SPLIT_LINES. Only the
        // PLACEMENT had not been taught it, so the whole paragraph went down
        // on a page with room for two lines of it and the third came back
        // sliced in half by the footer. Reported from chapter 2 of a real
        // book, 2026-09-29: meta byline + title + a 4:3 cover leaves very
        // little of the first page, which is exactly when this bites.
        if (forceNext && height + h > budget && block is Block.Paragraph) {
            val forcedSplit = splitParagraph(
                block, budget - height, contentWidthPx, measurer, fontScale, lineSpacing, density,
            )
            if (forcedSplit != null) {
                pages.last().add(PageItem(forcedSplit.head, srcOf[i], carriedPx))
                carry = forcedSplit.tail
                carriedPx += forcedSplit.headPx
                forceNext = false
                newPage()
                continue
            }
            // Nothing splittable — too little room even for MIN_SPLIT_LINES.
            // Fall through and place it whole: an opener alone on a page is
            // the worse of the two, and this is the case the 10% budget
            // margin exists to absorb.
        }

        // Same, for a table under a lone heading: placed whole "regardless", a
        // twelve-row table ran off the foot of the page. A plain `if` with
        // `continue` — not `?.let`, whose return only leaves the lambda.
        if (forceNext && height + h > budget && block is Block.Table) {
            val forced = splitTable(
                block, budget - height,
                tableLayout(block, contentWidthPx, density, measurer, fontScale, lineSpacing),
            )
            if (forced != null) {
                pages.last().add(PageItem(forced.first, srcOf[i], carriedPx))
                carry = forced.second
                carriedPx += forced.third
                forceNext = false
                newPage()
                continue
            }
        }

        if (forceNext || height + requiredHeight <= budget) {
            pages.last().add(PageItem(block, srcOf[i], carriedPx))
            height += h
            carry = null
            carriedPx = 0
            // Placed on a PROMISE, so keep it. The keep-with-next check above
            // asked whether the next block fits beside this opener and placed
            // it because the answer was yes — but the next block runs its own
            // check when its turn comes, and a heading demands room for the
            // paragraph after IT. So the byline went down alone, the title
            // started a new page, and mergeLonelyOpeners glued the two back
            // together afterwards, where there is no budget left to check
            // against. Worse, the title then costs MORE than was measured:
            // 306px at the top of a page, 346px once something sits above it,
            // because it regains its 40dp top spacer. That 40px plus the
            // paragraph is what ran off the bottom of the page and came back
            // as a line sliced in half by the footer (2026-09-29).
            //
            // So: while this page holds nothing but openers, whatever comes
            // next joins it. The force is safe because the branch above now
            // splits a forced paragraph rather than placing it whole.
            forceNext = pages.last().all { it.opensSomething }
            i++
            continue
        }

        // An opener alone on a page is not a page. The chapter's byline and
        // its title were landing on a sheet of their own whenever the title
        // and its cover picture would not fit beside them — a long title in
        // Russian plus a 4:3 cover does it — so the reader opened the chapter
        // on one grey line and blank paper, with the title overleaf.
        //
        // Done HERE rather than by gluing the two pages together afterwards,
        // which was the first attempt: a page laid out to fill the budget
        // does not have room for a byline added on top, and the last line of
        // its paragraph came back clipped. Forcing the pair during layout
        // lets everything after it re-flow against what is actually left.
        if (atTop && opensSomething) {
            pages.last().add(PageItem(block, srcOf[i], carriedPx))
            height += h
            carry = null
            carriedPx = 0
            forceNext = true
            i++
            continue
        }

        // A BLOCK WOULD RATHER MOVE THAN BE CUT — and since 2026-10-06 this
        // matters far less than it did. Exercise and recap have no frame to
        // leave open and no name to reintroduce, so a cut costs only what a
        // cut paragraph costs. What still cannot be cut well is the working
        // room, which has to stay with the task, and a figure, which is a
        // picture. So the preference stands, weaker: if the thing fits on a
        // page of its own, give it one.
        //
        // This is the other half of removing the `!atTop` guard below. That
        // guard was wrong as written — it refused to split at the TOP of a
        // page, which sent a box taller than a whole page to the oversize
        // branch that clips it — but it was also, incidentally, what kept
        // boxes off the split path in the ordinary case, and removing it took
        // that with it. So the distinction is restored where it actually
        // belongs: on whether the box fits a fresh page, not on where the
        // layout happens to be standing when it meets one.
        //
        // It cannot loop. A fence's estimate does not depend on `atPageTop`
        // (only a heading's does, for its top spacer), so a box measuring
        // within budget here measures the same on the empty page and is placed
        // there by the fit branch above. `!atTop` is what makes that true:
        // newPage() appends unconditionally, so moving a box off a page that
        // is already empty would spin.

        // A REQUESTED ROOM MAY SHARE A NEARLY EMPTY PAGE.
        //
        // `room="100%"` means "this needs a lot of room", not "put it on a
        // page by itself whatever that costs". Taken literally it cannot ever
        // fit beside its own task — the task uses some of the page — so the
        // room always went over the leaf and left the task alone on a sheet
        // that was mostly white — a page left blank because the room asked
        // for 100%. When the task takes less than a third of the page, the
        // room can share it.
        //
        // The reader is better off twice over: two thirds of
        // a page is a generous place to draw, and the TASK IS STILL VISIBLE
        // while they draw it, which it is not from the page before.
        //
        // The threshold is on what sits ABOVE the room — the page so far plus
        // this block without its room. Under a third of the page, the room
        // takes what is left and nothing moves. Over it, the room is worth a
        // page of its own and the split below gives it one.
        if (block is Block.CustomFence && block.params[FENCE_ROOM] != null &&
            h > budget - height
        ) {
            val bare = block.copy(params = block.params + (FENCE_SPACE_ROWS to "0"))
            val bareH = estimateHeight(
                bare, contentWidthPx, density, measurer, fontScale, lineSpacing,
                hasFigureImage, hasBadge, atPageTop = atTop,
                answerPrefix = answerPrefix, revealed = isRevealed(srcOf[i]),
            )
            val spare = budget - height - bareH
            val kept = if (roomRowPx > 0f) (spare / roomRowPx).toInt() else 0
            if (height + bareH <= budget / 3 && kept >= MIN_WORKING_ROWS) {
                pages.last().add(
                    PageItem(
                        block.copy(params = block.params + (FENCE_SPACE_ROWS to kept.toString())),
                        srcOf[i],
                        carriedPx,
                    ),
                )
                height += bareH + (kept * roomRowPx).toInt()
                carry = null
                carriedPx = 0
                forceNext = false
                i++
                continue
            }
        }

        // FIT THE PAGE YOU ARE ON BEFORE CUTTING ANYTHING.
        //
        // The rung below asks "can this box be made to fit a WHOLE page", and
        // when the answer is no it cuts the task. But a short task cannot
        // fill a page by being cut: the splitter must leave two lines for the
        // tail, so a five-line task yields a three-line head, and the rest of
        // the page is white. Seen on the Boox, chapter 4 page 14 — three
        // lines of task above a hand's depth of nothing.
        //
        // The room is the slack, and the space LEFT ON THIS PAGE is the
        // target. Shrinking it to fit here keeps the task whole, keeps the
        // room with it, and fills the page — all three of the things cutting
        // the text fails to do. A room the model ASKED for is exempt, as
        // everywhere else: [withShrunkWritingSpace] refuses those.
        if (block is Block.CustomFence && !atTop && h > budget - height) {
            val gap = h - (budget - height)
            // A plain `if` rather than `?.let { … return@let }`: `return@let`
            // leaves only the lambda, not the loop. It used to, and the loop
            // then carried on with the OLD block and the NEW index — off the
            // end of `srcOf` when the box was the chapter's last piece
            // (IndexOutOfBounds on every open, Boox, 2026-12-24, after a
            // font change), and a skipped piece when it was not.
            val tighter = withShrunkWritingSpace(block, gap, density, fontScale)
            if (tighter != null) {
                val tighterH = estimateHeight(
                    tighter, contentWidthPx, density, measurer, fontScale, lineSpacing,
                    hasFigureImage, hasBadge, answerPrefix = answerPrefix,
                    revealed = isRevealed(srcOf[i]),
                )
                if (tighterH <= budget - height) {
                    pages.last().add(PageItem(tighter, srcOf[i], carriedPx))
                    height += tighterH
                    carry = null
                    carriedPx = 0
                    forceNext = false
                    i++
                    continue
                }
            }
        }

        // SHRINK THE FURNITURE BEFORE REACHING FOR THE SCISSORS.
        //
        // This rung existed from 2026-10-01 and sat BELOW the split, where
        // the split's own `continue` made it unreachable: by the time it ran,
        // the box was already in pieces and it could only tidy the last one.
        // So a box that overflowed by one row of dots was cut across two
        // pages rather than giving up the row — and at a larger font, cut
        // again and again.
        //
        // The room to write in is a courtesy and the words are content, so
        // the courtesy yields first. It yields only down to MIN_WORKING_ROWS
        // here: a box that can fit a page ONLY by losing every row of room is
        // better served by the part split below, which keeps the room whole
        // on a page of its own rather than deleting it to win a tidy page.
        var relaxedFence: Block.CustomFence? = null
        var relaxedFenceH = 0
        if (block is Block.CustomFence && h > budget) {
            var best: Block.CustomFence = block
            var bestH = h
            withShrunkWritingSpace(best, bestH - budget, density, fontScale)?.let { room ->
                best = room
                bestH = estimateHeight(
                    room, contentWidthPx, density, measurer, fontScale, lineSpacing,
                    hasFigureImage, hasBadge, atPageTop = true, answerPrefix = answerPrefix,
                    revealed = isRevealed(srcOf[i]),
                )
            }
            if (bestH > budget && best.params[FENCE_PLAIN_ANSWER] == null) {
                val plain = best.copy(params = best.params + (FENCE_PLAIN_ANSWER to "1"))
                val plainH = estimateHeight(
                    plain, contentWidthPx, density, measurer, fontScale, lineSpacing,
                    hasFigureImage, hasBadge, atPageTop = true, answerPrefix = answerPrefix,
                    revealed = isRevealed(srcOf[i]),
                )
                if (plainH < bestH) {
                    best = plain
                    bestH = plainH
                }
            }
            if (best !== block) {
                relaxedFence = best
                relaxedFenceH = bestH
            }
            // It fits a page now. Place it whole if this page is empty.
            //
            // IT NO LONGER EARNS A FRESH PAGE JUST BY FITTING ONE. "A box
            // would rather move than be cut" was written when a cut cost a
            // frame, a label, a mascot and two lots of padding on every
            // piece. A flow block has none of those: a cut costs what a cut
            // paragraph costs, which is nothing. So the rule that was worth
            // a short page before a box is not worth it any more — and left
            // alone it produced the worst page of the day, a single line of
            // prose above nine tenths of a blank sheet, because the exercise
            // after it preferred a page of its own.
            //
            // Figures and code fences still move: a picture cannot be cut,
            // and a boxed listing pays the old price.
            val wouldRatherMove = block.kind != "exercise" && block.kind != "recap"
            if (bestH <= budget) {
                if (!atTop && wouldRatherMove) {
                    newPage()
                    continue
                }
                if (!atTop) {
                    // Fall through to the split: filling this page beats
                    // leaving it empty, and splitFence refuses anyway when
                    // the head would be too small to be worth the break.
                    relaxedFence = best
                    relaxedFenceH = bestH
                } else {
                    pages.last().add(PageItem(best, srcOf[i], carriedPx))
                    height += bestH
                    carry = null
                    carriedPx = 0
                    i++
                    continue
                }
            }
        }

        // Same rule for a block that fits a page untouched: only the kinds
        // that cannot be cut cheaply get a page of their own.
        if (block is Block.CustomFence && !atTop && h <= budget &&
            block.kind != "exercise" && block.kind != "recap"
        ) {
            newPage()
            continue
        }

        // Doesn't fit. A paragraph can give up the lines that do rather than
        // surrendering the rest of the page — which is what made a page with
        // six lines free lose all six.
        val remaining = budget - height
        // head, tail, and what the head costs. A Triple rather than a shared
        // supertype because the two splitters return different block types and
        // the loop only needs these three things from either.
        val split: Triple<Block, Block, Int>? = when (block) {
            is Block.Paragraph ->
                splitParagraph(block, remaining, contentWidthPx, measurer, fontScale, lineSpacing, density)
                    ?.let { Triple(it.head, it.tail, it.headPx) }
            // A bordered block can be cut too, since 2026-09-29. Before that a
            // fence taller than a whole page fell through to the oversize
            // branch below, which places it and lets the page clip it — and on
            // a small screen that lost the end of an exercise and its "Show
            // answer" button entirely, with no way to reach either.
            // INK NO LONGER MAKES A BLOCK ATOMIC. That rule was added on
            // 2026-10-07 to stop a reveal re-dividing a block the reader had
            // drawn on, and since the revealed answer became a piece of its
            // own a reveal cannot divide anything. What the rule DID do was
            // send an inked block to the last-resort rung, which strips its
            // working room — so a stray pen contact on a block shrank an
            // 80%-of-a-page grid to five rows, and a real drawing would have
            // had the answer printed over it. Measured on the Boox: with the
            // contact removed the same page drew fifteen rows.
            is Block.CustomFence ->
                // The RELAXED form if the rung above made one: having already
                // decided those rows are not affordable, splitting the
                // original would hand them to a piece and then drop them.
                splitFence(
                    relaxedFence ?: block, remaining, contentWidthPx, measurer,
                    fontScale, lineSpacing, density, hasBadge, answerPrefix,
                )
                    ?.let { Triple(it.head, it.tail, it.headPx) }
            // Prose with a marker on it, and it splits like prose. The
            // pieces are BulletItems carrying a blank marker, so only the
            // first shows a bullet or a number — see [splitListItem].
            is Block.BulletItem ->
                splitListItem(
                    block.inlines, "• ", remaining, contentWidthPx, measurer,
                    fontScale, lineSpacing, density,
                ) { parts, cont -> Block.BulletItem(parts, cont) }
            is Block.OrderedItem ->
                splitListItem(
                    block.inlines, "${block.n}. ", remaining, contentWidthPx, measurer,
                    fontScale, lineSpacing, density,
                ) { parts, cont -> Block.OrderedItem(block.n, parts, cont) }
            // Between rows only, the header repeated on the continuation,
            // and never fewer than two rows on either side — see [splitTable].
            is Block.Table -> splitTable(
                block, remaining,
                tableLayout(block, contentWidthPx, density, measurer, fontScale, lineSpacing),
            )
            else -> null
        }

        // No longer refuses to split at the top of a page. That guard sent a
        // block too tall for a whole page to the oversize branch, which is the
        // one that clips; splitting is strictly better, and it terminates
        // because every tail is shorter than what it came from.
        if (split != null) {
            if (block is Block.CustomFence) {
            }
            pages.last().add(PageItem(split.first, srcOf[i], carriedPx))
            carry = split.second
            carriedPx += split.third
            newPage()
            continue
        }

        // NOTHING LEFT TO CUT AND IT STILL OVERFLOWS A WHOLE PAGE. The page
        // is about to clip it, so now the room goes all the way — a box with
        // no room to write still asks its question and still shows its
        // answer, where a clipped one does neither. This is the rung the
        // polite one above deliberately refuses to take.
        var relaxed: Block.CustomFence? = relaxedFence
        var relaxedH = relaxedFenceH
        if (atTop && block is Block.CustomFence && h > budget) {
            val from = relaxed ?: block
            val fromH = if (relaxed != null) relaxedH else h
            withShrunkWritingSpace(from, fromH - budget, density, fontScale, floor = 0)?.let { bare ->
                relaxed = bare
                relaxedH = estimateHeight(
                    bare, contentWidthPx, density, measurer, fontScale, lineSpacing,
                    hasFigureImage, hasBadge, atPageTop = true, answerPrefix = answerPrefix,
                    revealed = isRevealed(srcOf[i]),
                )
            }
            if (relaxed != null && relaxedH <= budget) {
                pages.last().add(PageItem(relaxed!!, srcOf[i], carriedPx))
                height += relaxedH
                carry = null
                carriedPx = 0
                i++
                continue
            }
        }

        if (atTop) {
            // Taller than a whole page and nothing to split: place it anyway,
            // or we would loop forever. The relaxed form if the ladder made
            // one — it is smaller, so less of it is lost.
            pages.last().add(PageItem(relaxed ?: block, srcOf[i], carriedPx))
            height += if (relaxed != null) relaxedH else h
            carry = null
            carriedPx = 0
            i++
            continue
        }
        newPage()
    }
    return mergeLonelyOpeners(pages.map { it.toList() })
}

/**
 * A page that is only a byline is not a page — the backstop.
 *
 * The rule that actually prevents this lives in [paginate]'s loop, where an
 * opener left alone on an empty page pulls the next block onto it and
 * everything after re-flows. This pass catches whatever that cannot: it glues
 * pages that are already laid out, so the page it produces can run slightly
 * over the height budget, which is why it is the second line of defence and
 * not the first.
 *
 * The reader always prepends one synthetic `meta` block — it cannot be
 * dropped, because every annotation, bookmark and ink stroke is indexed
 * against a block list that includes it. When the model wrote the chapter's
 * own title, that meta carries nothing but the byline ("Chapter 1 · ~60 min ·
 * Day 1–2"), and the title and cover picture ride on the heading after it.
 *
 * The keep-with-next rule tries to hold the two together and gives up when
 * the pair will not fit, which is exactly what a long title plus a 4:3 cover
 * does. The reader then opens on a page holding one grey line and an
 * otherwise blank sheet — observed on the Boox with a Russian chapter whose
 * title runs to three lines, 2026-09-23.
 *
 * So: any page that carries nothing but blocks which OPEN something, and
 * which is not the last page, gives them to the page that follows. The cost
 * is that the following page runs slightly over the height budget — but that
 * budget is a 10% safety margin for measurement slop, and spending a line of
 * it to avoid a blank page is the better trade. Blocks keep their order and
 * their indices, so anchors, bookmarks and ink are untouched.
 */
internal fun mergeLonelyOpeners(pages: List<List<PageItem>>): List<List<PageItem>> {
    if (pages.size < 2) return pages
    val out = mutableListOf<List<PageItem>>()
    var carried = emptyList<PageItem>()
    pages.forEachIndexed { index, page ->
        val merged = carried + page
        val isLast = index == pages.lastIndex
        if (!isLast && merged.isNotEmpty() && merged.all { it.opensSomething }) {
            // Nothing here but a byline and headings: hold them for the page
            // that has the content they introduce.
            carried = merged
        } else {
            carried = emptyList()
            if (merged.isNotEmpty()) out += merged
        }
    }
    // A trailing run of openers with nothing after it stays where it is —
    // there is no page to give it to, and dropping it would lose the block.
    if (carried.isNotEmpty()) out += carried
    return out
}

/**
 * Blocks that introduce what follows and read as broken without it.
 *
 * A heading carrying the chapter's COVER is not one of them. It is a title
 * page — byline, title, picture — which design.md §10 calls the right shape
 * for a chapter opening, and the picture is content by any measure. Treating
 * it as lonely made the merge pull the first paragraph onto a page with no
 * room for it, and since this pass runs on pages that are already laid out it
 * has no budget to check against: the page ran over and the footer sliced the
 * last line in half. Reported from chapter 2 of a real book, 2026-09-29.
 *
 * A bare title with no picture is still lonely and still travels, which is
 * the case this pass was built for.
 */
private val PageItem.opensSomething: Boolean
    get() = when (val b = block) {
        is Block.Heading -> b.coverSrc == null
        is Block.CustomFence -> b.kind == "meta"
        else -> false
    }

/** [head] fits the space offered; [tail] is what is left to place. */
private data class SplitParagraph(
    val head: Block.Paragraph,
    val tail: Block.Paragraph,
    val headPx: Int,
)

/**
 * Splits a paragraph so its first lines fill [availablePx].
 *
 * Returns null when fewer than [MIN_SPLIT_LINES] lines would fit, or when the
 * remainder would be a single orphaned line — a two-word continuation at the
 * top of the next page looks like a mistake, and moving the whole paragraph
 * costs less than that looks.
 */
private fun splitParagraph(
    block: Block.Paragraph,
    availablePx: Int,
    widthPx: Int,
    measurer: TextMeasurer,
    fontScale: Float,
    lineSpacing: Float,
    density: Density,
): SplitParagraph? = with(density) {
    val text = block.inlines.plainText()
    if (text.isBlank()) return null
    val style = TextStyle(
        fontSize = 18.sp * fontScale,
        lineHeight = 30.sp * fontScale * lineSpacing,
        fontFamily = FontFamily.Serif,
        hyphens = Hyphens.Auto,
    )
    val layout = measurer.measure(
        // THE MARKUP IS PART OF THE MEASURE. See [measuredAs].
        text = measuredAs(block.inlines),
        style = style,
        constraints = Constraints(maxWidth = widthPx),
    )
    // Two lines to divide at all — one to leave, one to carry. See
    // [MIN_SPLIT_LINES] for why that is now one rather than two.
    if (layout.lineCount < MIN_SPLIT_LINES * 2) return null

    var fitting = 0
    while (fitting < layout.lineCount && layout.getLineBottom(fitting) <= availablePx) fitting++
    if (fitting < MIN_SPLIT_LINES) return null
    // If the tail would be a lone orphan line, give a line back rather than
    // abandoning the split. Refusing outright is what left a 589px gap for an
    // eight-line paragraph of which seven fitted: the orphan guard cost more
    // than the orphan it was avoiding.
    if (layout.lineCount - fitting < MIN_SPLIT_LINES) {
        fitting = layout.lineCount - MIN_SPLIT_LINES
    }
    if (fitting < MIN_SPLIT_LINES) return null

    val cut = layout.getLineEnd(fitting - 1, visibleEnd = true)
    if (cut <= 0 || cut >= text.length) return null

    return SplitParagraph(
        head = Block.Paragraph(sliceInlines(block.inlines, 0, cut)),
        tail = Block.Paragraph(sliceInlines(block.inlines, cut, text.length)),
        headPx = layout.getLineBottom(fitting - 1).toInt(),
    )
}

/**
 * The end of the last complete sentence at or before [limit], or [limit]
 * itself when backing up that far would cost more than [budgetChars].
 *
 * Deliberately crude: a full stop, question mark or exclamation followed by a
 * space. It does not need to be right about abbreviations — the worst case is
 * a cut one sentence earlier than ideal, which still reads as a whole thought.
 *
 * A LINE BREAK IN THE SOURCE IS A CLEAN CUT TOO. A fence keeps its newlines,
 * so a task ending in a numbered list breaks before "1." as naturally as
 * after a full stop. Without it, refusing the "1." as a sentence end (see
 * [isListOrdinalAt]) left the backup with no stop inside its two-line budget
 * and the cut fell through to the line end — mid-question, "…balance at the"
 * at the foot and "ATM?" overleaf. Measured on the Boox, 2026-11-30.
 */
internal fun sentenceCutAtOrBefore(text: String, limit: Int, budgetChars: Int): Int {
    val floor = (limit - budgetChars).coerceAtLeast(0)
    var i = limit - 1
    while (i > floor) {
        if (text[i] == '\n') return i
        if (text.endsSentenceAt(i)) return sentenceEndAfter(text, i)
        i--
    }
    return limit
}

/** Closers that may stand between a full stop and the space after it. */
private const val SENTENCE_CLOSERS = "\"'\u201d\u2019)]\u00bb"

/**
 * Whether [i] is the terminator of a sentence — allowing for what may follow
 * it before the space.
 *
 * It used to require whitespace IMMEDIATELY after the stop, which misses
 * every sentence that ends inside quotation marks. Found on the Boox in a
 * chapter about drawing a mug, 2026-10-06: `connects to the cylinder." Now,
 * trace…` offered a clean break and the splitter could not see it, so the
 * page was cut four words into the next sentence instead.
 */
private fun String.endsSentenceAt(i: Int): Boolean {
    if (this[i] != '.' && this[i] != '!' && this[i] != '?') return false
    if (this[i] == '.' && isListOrdinalAt(i)) return false
    var j = i + 1
    while (j < length && this[j] in SENTENCE_CLOSERS) j++
    return j < length && this[j].isWhitespace()
}

/**
 * Whether the full stop at [i] closes a list NUMBER at the start of a line —
 * the "1." of "1. Who is the Issuer?" — rather than a sentence.
 *
 * A stop followed by a space is all [endsSentenceAt] asks for, and a numbered
 * item's marker is exactly that. So an exercise whose task ended in a
 * numbered list could be cut straight after the number: "1." alone at the
 * foot of the page and its question overleaf. Seen on the Boox, 2026-11-30,
 * page 27 of the payments book at reader font 1.3. Only a line's FIRST word
 * counts, so "chapter 1. Next" mid-line is still a sentence end.
 */
private fun String.isListOrdinalAt(i: Int): Boolean {
    var k = i - 1
    while (k >= 0 && this[k].isDigit()) k--
    if (k == i - 1) return false            // no digits before the stop
    while (k >= 0 && (this[k] == ' ' || this[k] == '\t')) k--
    return k < 0 || this[k] == '\n'
}

private fun sentenceEndAfter(text: String, i: Int): Int {
    var j = i + 1
    while (j < text.length && text[j] in SENTENCE_CLOSERS) j++
    return j
}

/** A bordered block cut across a page boundary. */
private data class SplitFence(
    val head: Block.CustomFence,
    val tail: Block.CustomFence,
    val headPx: Int,
)

/**
 * Marks the two halves of a fence that was cut across a page boundary, so the
 * renderer can open the box at the break and name the continuation.
 *
 * A param rather than a field on [Block.CustomFence]: params already carry
 * everything else the renderer needs to know about a fence, and adding a field
 * would touch the parser, the serialiser and every construction site for a
 * property only pagination can produce.
 */
/** This piece began on an earlier page: open its top, name it a continuation. */
internal const val FENCE_CONT_FROM = "contFrom"

/** This piece carries on over the leaf: open its foot, withhold the answer. */
internal const val FENCE_CONT_TO = "contTo"

/**
 * This piece IS the revealed answer — no band, no task, no working room.
 *
 * Set by [paginate]'s pre-pass when an exercise's answer is open, so the
 * answer flows as its own piece instead of swelling the block it belongs to.
 * `"1"` opens the answer and prints its label; `"cont"` is the rest of an
 * answer longer than a page, and prints neither label nor mascot.
 *
 * The piece carries the SOURCE block's index — bookmarks, search and the
 * page-follow after a reveal all need it — but it must NOT report its bounds
 * to the ink overlay: two pieces of one block reporting one top is how a
 * reader ends up with two copies of the same drawing.
 */
internal const val FENCE_ANSWER_PIECE = "answerPiece"

/**
 * How many rows of working room this box gets, decided by PAGINATION.
 *
 * Written only when a box would not otherwise fit a page, and read by the
 * renderer in place of the natural count. Like [FENCE_CONT_FROM] it is a
 * param the model never writes and the file on disk never holds — it exists
 * for the length of one layout.
 */
internal const val FENCE_SPACE_ROWS = "spaceRows"

/**
 * Rows of working room worth drawing at all. Below this it reads as a stray
 * band of dots rather than as somewhere to work, so the room goes to nothing
 * instead.
 */
private const val MIN_WORKING_ROWS = 2

/**
 * Print the answer without its mascot, because the page needs the width.
 *
 * The second rung of the same ladder as [FENCE_SPACE_ROWS]. The answer badge
 * sits BESIDE the answer text, so on a narrow page a 72dp mascot takes close
 * to a quarter of the line away from it: on a 320dp screen it turned a
 * seven-line answer into a twelve-line one, which was most of what pushed the
 * box off the page. Decided by pagination, never written by the model.
 */
internal const val FENCE_PLAIN_ANSWER = "plainAnswer"

/**
 * Give back working room until the box fits, or give it up entirely.
 *
 * THE WRITING SPACE IS THE SLACK. A box holds two things the reader cannot do
 * without — the task and, once revealed, the answer — plus one courtesy, the
 * room to work in. When the three together exceed a page, the courtesy is what
 * yields, because clipping either of the other two loses content with no way
 * to reach it. Seen on a 320x640 screen: the last line of an answer sliced in
 * half by the page edge and ", you did it right." unreachable.
 *
 * It yields all the way to nothing rather than stopping at [MIN_WORKING_ROWS].
 * A phone has no stylus anyway, and a box with no room to write still asks its
 * question and still shows its answer, where a clipped one does neither.
 *
 * Returns null when there is nothing to give — no room to start with, a
 * `space="none"` box, or a count pagination already wrote.
 */
private fun withShrunkWritingSpace(
    block: Block.CustomFence,
    overflowPx: Int,
    density: Density,
    fontScale: Float,
    floor: Int = MIN_WORKING_ROWS,
): Block.CustomFence? = with(density) {
    if (block.kind != "exercise") return null
    val spaceKind = block.params["space"]
    if (spaceKind == "none") return null
    // A room the MODEL asked for is not a courtesy this rung may spend. It
    // sized the room to what the task produces — a mug wants most of a page —
    // so shrinking it to make the box fit defeats the request. The split
    // below gives it a page of its own instead. The last-resort rung
    // (floor = 0) may still take it, because the alternative there is a
    // clipped page.
    if (floor > 0 && block.params[FENCE_ROOM] != null) return null
    // An explicit count is the starting point rather than a refusal: a piece
    // of a split box already carries one, and may still need to give more.
    // Termination is safe because the result must be strictly smaller.
    val natural = block.params[FENCE_SPACE_ROWS]?.toIntOrNull()
        ?: answerSpaceLineCount(splitExerciseBody(block.body).second, spaceKind == "lines")
    if (natural <= 0) return null
    val rowPx = (ANSWER_RULE_SPACING * fontScale).toPx()
    if (rowPx <= 0f) return null
    val drop = kotlin.math.ceil(overflowPx / rowPx).toInt().coerceAtLeast(1)
    val kept = (natural - drop).let { if (it < floor) (if (floor == 0) 0 else 0) else it }
    if (kept >= natural) return null
    // With a floor, taking the room to nothing is NOT this rung's business —
    // a box that can only fit by losing all of it is better served by the
    // part split, which keeps the room whole on a page of its own.
    if (floor > 0 && kept == 0) return null
    return block.copy(params = block.params + (FENCE_SPACE_ROWS to kept.toString()))
}

/**
 * Splits a bordered block so its first lines fill [availablePx].
 *
 * Until this existed a fence could not be split at all, so one taller than a
 * whole page hit the oversize branch in [paginate] — placed anyway and
 * clipped, with everything past the fold unreachable. On a small screen that
 * lost the end of an exercise AND its "Show answer" button, which is the most
 * load-bearing block in a study book (2026-09-29).
 *
 * It is now the LAST resort rather than the first. [paginate] moves a box that
 * would fit on a fresh page to one, so what reaches here is a box that does
 * not fit on any page — which is the only case where cutting beats moving.
 *
 * Only exercise and recap. A figure is a picture and cannot be cut; a fence of
 * an unknown kind might be anything, and guessing wrong here corrupts a page
 * rather than merely filling it badly.
 *
 * THE ANSWER TRAVELS WITH THE TAIL, whole. It is reserved space even while
 * hidden — the estimate measures it so that revealing it cannot reflow the
 * page under the reader's thumb — so splitting the question while leaving the
 * answer behind would strand the reveal button on a page with no room to
 * expand into.
 */
private fun splitFence(
    block: Block.CustomFence,
    availablePx: Int,
    widthPx: Int,
    measurer: TextMeasurer,
    fontScale: Float,
    lineSpacing: Float,
    density: Density,
    hasBadge: (String) -> Boolean,
    answerPrefix: String = "Answer:",
): SplitFence? = with(density) {
    // A LISTING SPLITS AT A LINE END. Code is the one body that must never
    // be re-wrapped to fit — a line broken in the middle is a different
    // program to read — so it gets its own path rather than the sentence
    // machinery below, which exists for prose.
    if (isCodeFence(block.kind)) {
        return splitCode(block, availablePx, widthPx, measurer, fontScale, lineSpacing, density, hasBadge)
    }
    // AN ANSWER IS PROSE AND SPLITS LIKE PROSE — down to a single line if
    // that is what fits. It cannot reach the oversize branch
    // and be clipped the way a listing used to — an answer longer than a
    // whole page is rare on the Boox and ordinary on a phone at a large
    // font, and losing the end of one is losing the thing the reader pressed
    // the button for.
    if (block.params[FENCE_ANSWER_PIECE] != null) {
        return splitAnswer(
            block, availablePx, widthPx, measurer, fontScale, lineSpacing,
            density, hasBadge, answerPrefix,
        )
    }
    if (block.kind != "exercise" && block.kind != "recap") return null
    val (question, answer) = splitExerciseBody(block.body)
    val text = question.trim()
    if (text.isBlank()) return null
    // THE TEXT THE LAYOUT INDEXES. [text] is Markdown and still carries its
    // `**` and backticks; the layout below is of what the reader SEES. Every
    // offset this function takes from the layout is an offset into [plain],
    // and the cut is carried back into Markdown in exactly one place,
    // [splitInlineMarkdownAt]. They were used interchangeably, which charged
    // the head the wrong lines whenever the task had markup before the cut.
    val plain = parseInlines(text).plainText()

    // The full measure, exactly as the renderer sets it.
    val innerWidth = widthPx.coerceAtLeast(1)
    val style = TextStyle(
        fontSize = 17.sp * fontScale,
        lineHeight = 28.sp * fontScale * lineSpacing,
        fontFamily = FontFamily.Serif,
        // Italic, like the renderer. This function chooses the cut POINT, so
        // measuring a different wrap puts the break in the wrong place.
        fontStyle = FontStyle.Italic,
    )
    val layout = measurer.measure(
        text = measuredAs(parseInlines(text)),
        style = style,
        constraints = Constraints(maxWidth = innerWidth),
    )
    // What the head spends before a word of body is drawn. The answer button
    // is NOT in it — the head never shows one — but the label row is, because
    // the head keeps the block's name and its mascot.
    val labelTextHeight = (FLOW_LABEL_SP.sp.toPx() * fontScale).toInt()
    val badgeKind = badgeKindFor(block.kind)
    val badgeHeight =
        if (badgeKind != null && hasBadge(badgeKind)) (BADGE_SIZE * fontScale).toPx().toInt() else 0
    // What this piece spends before a word is drawn. A piece that is itself
    // a continuation opens with nothing, so it spends nothing.
    val opensBlock = block.params[FENCE_CONT_FROM] == null
    val headerPad = (FRAME_HEADER_PAD_DP + FRAME_HEADER_GAP_DP).dp.toPx().toInt()
    val chrome = (if (opensBlock) maxOf(labelTextHeight, badgeHeight) + headerPad else 0) +
        8.dp.toPx().toInt() + 16.dp.toPx().toInt()

    val room = availablePx - chrome
    if (room <= 0) return null

    // CUT BETWEEN THE PARTS BEFORE CUTTING THE WORDS.
    //
    // A box is not a paragraph. It is a task, then room to work in, then an
    // answer — and when it will not fit, the overflow is very often none of
    // the words. Reported from the Boox at a larger font, 2026-10-06: a
    // six-line task whose eight-row grid and reserved answer came to half a
    // page again. Every one of those six lines FIT. The splitter cut them
    // anyway, because text was the only thing it knew how to cut, and the
    // rule that it must leave two lines for the tail turned a full page into
    // a four-line one. Three times over, which is what the reader saw: "3
    // ugly 5 lines each pages".
    //
    // So: if the task fits where it stands, the task is not what moves. The
    // head keeps every word of it plus as many rows of working room as the
    // page will take; the tail carries the rest of the room and the answer.
    // No sentence is broken, and both pages are full.
    val questionH = layout.size.height
    val rowPx = (ANSWER_RULE_SPACING * fontScale).toPx()
    val spaceKind = block.params["space"]
    val naturalRows = if (block.kind != "exercise" || spaceKind == "none") {
        0
    } else {
        block.params[FENCE_SPACE_ROWS]?.toIntOrNull()
            ?: answerSpaceLineCount(answer, spaceKind == "lines")
    }
    val hasAnswer = block.kind == "exercise" && answer.isNotBlank()
    if (questionH <= room && (naturalRows > 0 || hasAnswer) && rowPx > 0f) {
        val spacePad = 14.dp.toPx().toInt()
        val spare = room - questionH - spacePad
        // THE ROOM IS NEVER DIVIDED. Half of it here and half overleaf is no
        // use to anyone: you cannot draw across a page break, and a reader
        // who HAS drawn finds their work cut in two — reported from the Boox
        // as a mug on page 5 and another on page 6, which was this split plus
        // a missing ownership test in the overlay.
        //
        // So it is all or nothing. Either the whole room fits beside the task
        // or it goes over the leaf whole; what makes that affordable is that
        // the room can always be SHRUNK instead, which the rungs in
        // [paginate] do before they ever get here.
        val fits = ((spare / rowPx).toInt()).coerceIn(0, naturalRows)
        val headRows = if (fits >= naturalRows) naturalRows else 0
        val tailRows = naturalRows - headRows
        // THE ROOM TO WRITE BELONGS WITH THE TASK, and what moves over the
        // leaf is the ANSWER. Seen on a 320px page: the task ran to two
        // pages, so this path put every word on the second and left the
        // eight-row grid alone on a third — a page that opens with nothing
        // but dots, and a reader writing their answer two pages away from
        // the question they are answering.
        //
        // So the part split earns its place only when it keeps room WITH the
        // task and has an answer to send on. Anything else falls through to
        // the text cut below, which leaves the last words of the task on the
        // same page as the room, where they belong.
        // Worth splitting here when the tail carries something the reader
        // needs: an answer, or the whole room going over the leaf.
        if ((hasAnswer && naturalRows > 0 && headRows >= MIN_WORKING_ROWS) ||
            tailRows >= MIN_WORKING_ROWS
        ) {
            return SplitFence(
                head = block.copy(
                    body = text,
                    params = block.params +
                        (FENCE_CONT_TO to "1") +
                        (FENCE_SPACE_ROWS to headRows.toString()),
                ),
                tail = block.copy(
                    // No words left to carry — the tail is the room and the
                    // answer. An empty body is why the renderer skips its
                    // text when there is none.
                    body = if (hasAnswer) "answer: ${answer.trim()}" else "",
                    params = block.params +
                        (FENCE_CONT_FROM to "1") +
                        (FENCE_SPACE_ROWS to tailRows.toString()),
                ),
                headPx = chrome + questionH +
                    (if (headRows > 0) headRows * rowPx.toInt() + spacePad else 0),
            )
        }
    }

    // The task itself does not fit. Now the words are what has to give.
    if (layout.lineCount < MIN_SPLIT_LINES * 2) return null

    var fitting = 0
    while (fitting < layout.lineCount && layout.getLineBottom(fitting) <= room) fitting++
    if (fitting < MIN_SPLIT_LINES) return null

    if (layout.lineCount - fitting < MIN_SPLIT_LINES) {
        fitting = layout.lineCount - MIN_SPLIT_LINES
    }
    if (fitting < MIN_SPLIT_LINES) return null

    val lineCut = layout.getLineEnd(fitting - 1, visibleEnd = true)
    if (lineCut <= 0 || lineCut >= plain.length) return null

    // CUT AT A SENTENCE, not at a line. The piece that carries the writing
    // space is necessarily short — it is sharing its page with the grid, the
    // reveal button and the room reserved for the answer — so it will hold
    // only a line or two of task whatever the earlier cuts do. What made it
    // read as broken was not its length but that it began mid-sentence:
    // "about mistakes; just keep the ink flowing." The same two lines
    // starting at "Do not worry about mistakes…" read as a whole thought.
    //
    // Backing up is capped at three lines' worth. Two was too mean: the mug
    // exercise's closing sentence runs to about 110 characters, so the cut
    // fell through to a line boundary and the tail opened with "the top. Just
    // keep the pen moving." Three lines is the cost of a clean break on the
    // page that matters most — the tail is the one carrying the writing space,
    // so it is the one being read WHILE the reader works, and a whole
    // instruction there is worth more than three lines of head.
    // HOW FAR BACK, MEASURED RATHER THAN GUESSED. This was `3 * 42` — three
    // lines' worth, at an assumed 42 characters a line. On a 320px page at
    // font 1.3 a line holds about 22, so "three lines" was really six, and
    // the head gave up a third of its page to find a full stop. Ask the
    // layout instead: back up no further than the start of the second line
    // from the cut, and never past MIN_SPLIT_LINES lines, which is what
    // stranded a one-line piece under a mascot at the foot of page 9.
    val backstopLine = (fitting - 2).coerceAtLeast(0)
    val backstop = layout.getLineStart(backstopLine.coerceAtMost(fitting - 1))
    val cut = sentenceCutAtOrBefore(plain, lineCut, budgetChars = (lineCut - backstop).coerceAtLeast(0))
    // THE HEAD IS AS TALL AS THE LINES IT KEEPS, NOT THE LINES THAT FITTED.
    //
    // `headPx` used to be the bottom of line `fitting - 1`, which is right
    // only while the cut stays on that line. Backing up to a sentence end
    // hands whole lines to the tail, and the head was still charged for
    // them — so the continuation reported a virtual top one line (or two)
    // above the truth. Measured on the Go 7, 2026-11-26, on a recap whose
    // fifth line fitted but whose sentence ended on the fourth: five
    // underlines drawn under the page's last line were on disk at block
    // y 393..432, and drawn on NEITHER page — the head had given them up
    // as below its box, and the tail placed them 60px above its own top
    // and refused them as belonging to the page before. The same error put
    // ink extraction one line out on the tail: an underline under its
    // first line read back the words of its second.
    val headEnd = plain.substring(0, cut).trimEnd().length
    val (headText, tailText) = splitInlineMarkdownAt(text, cut)
    val headLastLine = layout.getLineForOffset((headEnd - 1).coerceAtLeast(0))
    val tailBody = buildString {
        append(tailText)
        if (answer.isNotBlank()) {
            append("\n")
            append("answer: ")
            append(answer.trim())
        }
    }
    // Two independent bits rather than one head/tail flag. A block long enough
    // splits more than once, and the MIDDLE piece is both a continuation and
    // continues — with a single flag the second split overwrote "tail" with
    // "head" and the middle piece introduced itself as a fresh exercise,
    // mascot and all. Adding to the existing params rather than replacing them
    // is what lets the bits accumulate across repeated splits.
    return SplitFence(
        head = block.copy(
            body = headText,
            // NO WORKING ROOM ON A HEAD THE TASK RUNS PAST. `block.params`
            // may already carry a row count — the ladder writes one, and the
            // split now works on the relaxed form — and the renderer draws
            // room whenever a head has one. That put three rows of dots in
            // the MIDDLE of a sentence: "…with your eyes, very" and then the
            // grid, with the rest of the task overleaf. Reported from
            // chapter 2, pages 6-7. Room belongs after the whole task, so a
            // text-cut head gets an explicit nil rather than an inherited
            // count. The part split above is the one case that gives a head
            // room, and it only does so when the task fits whole.
            params = block.params + (FENCE_CONT_TO to "1") + (FENCE_SPACE_ROWS to "0"),
        ),
        tail = block.copy(
            body = tailBody,
            params = block.params + (FENCE_CONT_FROM to "1"),
        ),
        headPx = layout.getLineBottom(headLastLine).toInt() + chrome,
    )
}

/**
 * Splits a list item so its first lines fill [availablePx].
 *
 * A LIST ITEM IS PROSE WITH A MARKER. It could not be split until now, so one
 * that would not fit jumped whole to the next page and left whatever room it
 * had behind — reported as "p11 half empty, a list item can start on one page
 * and go to another, no need to jump to another page", which is exactly
 * right: nothing about a bullet makes it indivisible.
 *
 * The marker belongs to the FIRST piece only. A continuation that repeated
 * "3." would read as a second item three, and one that repeated "•" would
 * read as a new bullet; the tail keeps the hanging indent and drops the mark,
 * which is what print does.
 *
 * Measured at the body's own width — the marker's column is gone from it —
 * the same hanging indent [measureListItem] accounts for.
 */
private fun splitListItem(
    inlines: List<Inline>,
    prefix: String,
    availablePx: Int,
    widthPx: Int,
    measurer: TextMeasurer,
    fontScale: Float,
    lineSpacing: Float,
    density: Density,
    rebuild: (List<Inline>, Boolean) -> Block,
): Triple<Block, Block, Int>? = with(density) {
    val text = inlines.plainText()
    if (text.isBlank()) return null
    val style = TextStyle(
        fontSize = 18.sp * fontScale,
        lineHeight = 30.sp * fontScale * lineSpacing,
        fontFamily = FontFamily.Serif,
    )
    val markerPx = measurer.measure(AnnotatedString(prefix), style).size.width
    val bodyWidth = (widthPx - 18.dp.toPx().toInt() - markerPx).coerceAtLeast(1)
    val layout = measurer.measure(
        // THE MARKUP IS PART OF THE MEASURE, and this is the site that proved
        // it — see [measuredAs].
        text = measuredAs(inlines),
        style = style,
        constraints = Constraints(maxWidth = bodyWidth),
    )
    if (layout.lineCount < MIN_SPLIT_LINES * 2) return null

    var fitting = 0
    while (fitting < layout.lineCount && layout.getLineBottom(fitting) <= availablePx) fitting++
    if (fitting < MIN_SPLIT_LINES) return null
    if (layout.lineCount - fitting < MIN_SPLIT_LINES) fitting = layout.lineCount - MIN_SPLIT_LINES
    if (fitting < MIN_SPLIT_LINES) return null

    val cut = layout.getLineEnd(fitting - 1, visibleEnd = true)
    if (cut <= 0 || cut >= text.length) return null
    return Triple(
        rebuild(sliceInlines(inlines, 0, cut), false),
        rebuild(sliceInlines(inlines, cut, text.length), true),
        layout.getLineBottom(fitting - 1).toInt(),
    )
}

/**
 * Splits a revealed answer across a page break.
 *
 * The answer became a piece of its own on 2026-10-07 (see [paginate]'s
 * pre-pass), which is what finally let it flow — but a piece that cannot be
 * cut still reaches the oversize branch and is clipped by the page, and the
 * end of an answer is the one thing the reader pressed the button for.
 *
 * It is ordinary prose, so it cuts at a wrapped line like a paragraph does,
 * down to a single line a side. The piece that OPENS the answer keeps the
 * "Answer:" label and the mascot; the continuation prints neither, which is
 * also why the two are measured at different widths — the badge narrows the
 * column it sits beside.
 */
private fun splitAnswer(
    block: Block.CustomFence,
    availablePx: Int,
    widthPx: Int,
    measurer: TextMeasurer,
    fontScale: Float,
    lineSpacing: Float,
    density: Density,
    hasBadge: (String) -> Boolean,
    answerPrefix: String,
): SplitFence? = with(density) {
    val answer = splitExerciseBody(block.body).second.trim()
    if (answer.isBlank()) return null
    val opensAnswer = block.params[FENCE_ANSWER_PIECE] != "cont"
    val badge = if (opensAnswer && block.params[FENCE_PLAIN_ANSWER] == null && hasBadge("answer")) {
        (BADGE_SIZE * fontScale).toPx().toInt() + 10.dp.toPx().toInt()
    } else {
        0
    }
    // What the piece spends before a word is drawn, and what it spends after
    // the last one. Mirrors the branch in [estimateHeight]: the two outer
    // spacers, the wrapper's padding, the gaps around the (absent) working
    // room, and — only on the piece that ends the block — the closing rule.
    val chrome = 8.dp.toPx().toInt() + 16.dp.toPx().toInt() + 16.dp.toPx().toInt()
    val room = availablePx - chrome
    if (room <= 0) return null

    val prefix = if (opensAnswer) "$answerPrefix " else ""
    val text = prefix + parseInlines(answer).plainText()
    val layout = measurer.measure(
        text = measuredAs(parseInlines(answer), prefix),
        style = TextStyle(
            fontSize = 16.sp * fontScale,
            lineHeight = 26.sp * fontScale * lineSpacing,
            fontFamily = FontFamily.Serif,
            fontStyle = FontStyle.Italic,
        ),
        constraints = Constraints(maxWidth = (widthPx - badge).coerceAtLeast(1)),
    )
    if (layout.lineCount < MIN_SPLIT_LINES * 2) return null

    var fitting = 0
    while (fitting < layout.lineCount && layout.getLineBottom(fitting) <= room) fitting++
    if (fitting < MIN_SPLIT_LINES) return null
    if (layout.lineCount - fitting < MIN_SPLIT_LINES) fitting = layout.lineCount - MIN_SPLIT_LINES
    if (fitting < MIN_SPLIT_LINES) return null

    val cut = layout.getLineEnd(fitting - 1, visibleEnd = true) - prefix.length
    if (cut <= 0 || cut >= answer.length) return null
    return SplitFence(
        head = block.copy(
            body = "answer: ${answer.substring(0, cut).trimEnd()}",
            params = block.params + (FENCE_CONT_TO to "1"),
        ),
        tail = block.copy(
            body = "answer: ${answer.substring(cut).trimStart()}",
            params = block.params - FENCE_CONT_TO + (FENCE_ANSWER_PIECE to "cont"),
        ),
        headPx = layout.getLineBottom(fitting - 1).toInt() + chrome,
    )
}

/**
 * Splits a code listing between two of its lines.
 *
 * Everything else in this file cuts text by WRAPPED line, because prose has
 * no other structure. A listing does: its newlines are meaningful, and a cut
 * inside one makes two lines that are each wrong. So this measures the body
 * line by line and takes whole source lines until the page is full.
 *
 * A listing shorter than four lines is left alone — a two-line fragment of a
 * program is not worth a page break, and below that the pieces say nothing.
 */
private fun splitCode(
    block: Block.CustomFence,
    availablePx: Int,
    widthPx: Int,
    measurer: TextMeasurer,
    fontScale: Float,
    lineSpacing: Float,
    density: Density,
    hasBadge: (String) -> Boolean,
): SplitFence? = with(density) {
    val lines = block.body.trimEnd().lines()
    if (lines.size < 4) return null

    val style = TextStyle(
        fontSize = 14.sp * fontScale,
        lineHeight = 20.sp * fontScale * lineSpacing,
        fontFamily = FontFamily.Monospace,
    )
    val opensBlock = block.params[FENCE_CONT_FROM] == null
    val labelTextHeight = (FLOW_LABEL_SP.sp.toPx() * fontScale).toInt()
    val badgeKind = badgeKindFor(block.kind)
    val badgeHeight =
        if (badgeKind != null && hasBadge(badgeKind)) (BADGE_SIZE * fontScale).toPx().toInt() else 0
    val headerPad = (FRAME_HEADER_PAD_DP + FRAME_HEADER_GAP_DP).dp.toPx().toInt()
    val chrome = (if (opensBlock) maxOf(labelTextHeight, badgeHeight) + headerPad else 0) +
        8.dp.toPx().toInt() + 16.dp.toPx().toInt()
    val room = availablePx - chrome
    if (room <= 0) return null

    // How tall the first n source lines are, WRAPPED as the renderer wraps
    // them: a long line occupies two rows and has to be counted as two.
    fun heightOf(count: Int): Int = measurer.measure(
        text = AnnotatedString(lines.take(count).joinToString("\n")),
        style = style,
        constraints = Constraints(maxWidth = widthPx.coerceAtLeast(1)),
    ).size.height

    var fitting = 0
    while (fitting < lines.size - 1 && heightOf(fitting + 1) <= room) fitting++
    // One line of a program on either side of a break is not worth having.
    if (fitting < 2 || lines.size - fitting < 2) return null

    return SplitFence(
        head = block.copy(
            body = lines.take(fitting).joinToString("\n"),
            params = block.params + (FENCE_CONT_TO to "1"),
        ),
        tail = block.copy(
            body = lines.drop(fitting).joinToString("\n"),
            params = block.params + (FENCE_CONT_FROM to "1"),
        ),
        headPx = heightOf(fitting) + chrome,
    )
}

/**
 * Cuts an inline run to a character range of its plain text, preserving the
 * styling of whatever survives — a split must not lose a bold word that
 * happens to straddle the boundary.
 */
private fun sliceInlines(inlines: List<Inline>, from: Int, to: Int): List<Inline> {
    val out = mutableListOf<Inline>()
    var pos = 0
    for (inline in inlines) {
        val t = when (inline) {
            is Inline.Text -> inline.text
            is Inline.Bold -> inline.text
            is Inline.Italic -> inline.text
            is Inline.Code -> inline.text
        }
        val start = pos
        val end = pos + t.length
        pos = end
        if (end <= from || start >= to) continue
        val sliced = t.substring(maxOf(from, start) - start, minOf(to, end) - start)
        if (sliced.isEmpty()) continue
        out += when (inline) {
            is Inline.Text -> Inline.Text(sliced)
            is Inline.Bold -> Inline.Bold(sliced)
            is Inline.Italic -> Inline.Italic(sliced)
            is Inline.Code -> Inline.Code(sliced)
        }
    }
    // A continuation shouldn't open with the space that ended the previous
    // line.
    val first = out.firstOrNull()
    if (first is Inline.Text && first.text.startsWith(" ")) {
        out[0] = Inline.Text(first.text.trimStart())
    }
    return out
}

/**
 * Fewest lines worth leaving on a page, or carrying to the next one. ONE.
 *
 * It was two, to prevent an orphan at the foot of a page and a widow at the
 * head of the next. That is the typesetter's ideal and it is not what books
 * do — one line carries to the next page, because paper books do this
 * constantly. A press fixes the ones it minds by adjusting spacing over a
 * whole spread, which is not available here and never will be.
 *
 * What IS available here, and what a printed page does not have, is the hole:
 * a single column with no facing page, where every short page is met on its
 * own. Measured on a real chapter, the floors were costing one to two lines a
 * page and producing exactly the ragged bottom edge he kept asking about.
 * A line carried over is the cheaper of the two, every time.
 *
 * A heading keeps its own floor — see [MIN_LINES_UNDER_HEADING].
 */
private const val MIN_SPLIT_LINES = 1

/**
 * How much of the following block a heading must keep beside it.
 *
 * This one stays at two. A heading alone above a single line is not a short
 * page, it is a heading that looks detached from what it introduces — a
 * different defect from a ragged foot, and the reason the keep-with-next rule
 * exists at all.
 */
private const val MIN_LINES_UNDER_HEADING = 2

/**
 * Rows of working room the model asked for, expressed as a PERCENTAGE OF A
 * PAGE and converted here.
 *
 * The unit is the point. Drawing a mug can want the whole page; a yes/no
 * answer wants one line. A row is a font size instead — it means a different
 * amount of page at every
 * scale and on every device — where a percentage of the page is what the
 * reader actually sees, and it survives the Boox, the phone and every font
 * setting unchanged.
 *
 * The model writes it because the model wrote the task: sizing the room by the
 * ANSWER's length, which is what the fallback does, cannot tell a mug from a
 * yes. Pagination owns the conversion so the renderer keeps its one unit,
 * [FENCE_SPACE_ROWS], and needs no new path.
 */
internal fun roomRowsFor(pct: Int, budgetPx: Int, rowPx: Float): Int {
    if (pct <= 0 || rowPx <= 0f) return 0
    // A page is the ceiling: more than that is given its own page by the
    // splitter rather than silently shrunk here.
    val wanted = budgetPx * pct.coerceAtMost(100) / 100f
    return (wanted / rowPx).toInt().coerceAtLeast(1)
}

/** Percentage of a page the task needs to work in. Written by the model. */
internal const val FENCE_ROOM = "room"

/**
 * A block label's type size, in sp. Mirrors `FLOW_LABEL_SP`.
 *
 * Was 11 while the label sat inside a box that did the signalling. It is half
 * the signal now, so it is bigger — judged against the ruled version.
 */
internal const val FLOW_LABEL_SP = 13

/** Border and padding a boxed header adds around the label row. */
internal const val FRAME_HEADER_PAD_DP = 10

/** Air under a boxed header. */
internal const val FRAME_HEADER_GAP_DP = 10

/** Air above the rule that closes a framed block, and the rule itself. */
internal const val FRAME_FOOT_GAP_DP = 12

/** Air BELOW that rule, so the next paragraph is not hard against it. */
internal const val FRAME_FOOT_AIR_DP = 16

/**
 * Returns the page index that contains the block at [blockIndex]. Purely
 * arithmetic: sum block counts across pages until we find the range that
 * contains the index. Works whether pages was rebuilt with fresh block
 * instances or cached from an equal-but-different-reference blocks list —
 * something the earlier identity-based (===) implementation didn't handle.
 *
 * [blocks] is kept as a parameter for API symmetry with the old signature;
 * only its size matters for the range check.
 */
fun findPageContainingBlock(pages: List<List<PageItem>>, blocks: List<Block>, blockIndex: Int): Int {
    if (blockIndex < 0 || pages.isEmpty()) return 0
    // Explicit indices now, not arithmetic: a split paragraph appears on two
    // pages, so counting sizes would drift. The first page carrying the block
    // wins, which is where an anchor should land.
    pages.forEachIndexed { pageIdx, page ->
        if (page.any { it.index == blockIndex }) return pageIdx
    }
    return pages.lastIndex.coerceAtLeast(0)
}

/**
 * [findPageContainingBlock], but keeping [hint] — the page already shown —
 * whenever it still holds [blockIndex]. A block split across two pages is
 * held by both, and only the caller knows which one the reader was on.
 */
fun pageForAnchor(pages: List<List<PageItem>>, blocks: List<Block>, pos: PagePosition, hint: Int): Int =
    if (hint in pages.indices && pages[hint].any { it.index == pos.block }) {
        hint
    } else {
        pageForPosition(pages, blocks, pos)
    }

/**
 * The block index that identifies a page — what a bookmark stores, and what a
 * resume is resolved against.
 *
 * Not simply the first block on the page. A split paragraph appears on TWO
 * consecutive pages under one index, so "the page holding block 12" has two
 * answers, and a bookmark set on the second of them resolved back to the
 * first: you saved your place and the book handed you the page before it. The
 * first block that actually BEGINS on this page is unambiguous — no earlier
 * page carries it — so [findPageContainingBlock] can only resolve it one way.
 *
 * A page made entirely of one long paragraph's continuation has no such
 * block. There the split index is all there is, and it is used as before.
 */
fun anchorForPage(page: List<PageItem>?): Int =
    page?.firstOrNull { it.skippedPx == 0 }?.index
        ?: page?.firstOrNull()?.index
        ?: 0

/**
 * How many synthetic blocks the reader puts in FRONT of a chapter's parsed
 * Markdown before paginating it.
 *
 * Exactly one: the italic byline block ("Chapter 3 · ~30 min · Day 4"),
 * which also carries the chapter title when the model forgot to write one.
 * Everything else the reader synthesises is appended at the END — the
 * closing picture — precisely so it shifts no index.
 *
 * It matters because a block index is the app's unit of position, and this
 * offset is the difference between two index spaces that otherwise look
 * identical: [com.inkfirst.core.parseMarkdown] numbers the chapter as
 * written, while bookmarks, annotations, ink and the reader's own pager all
 * number it as displayed. Anything crossing that line — a search hit, say —
 * has to be converted or it lands a block early, which near a page boundary
 * means the page before the one you asked for.
 */
const val READER_LEADING_BLOCKS: Int = 1

/**
 * Converts an index into [com.inkfirst.core.parseMarkdown]'s list into the
 * reader's own index space. See [READER_LEADING_BLOCKS].
 */
fun readerBlockIndex(parsedIndex: Int): Int = parsedIndex + READER_LEADING_BLOCKS

/**
 * A place in a chapter that survives a change of type: a block, and how far
 * into that block's text the page starts.
 *
 * A block index alone is not enough. One paragraph can run across several
 * pages (an imported novel does it constantly), and every one of those pages
 * carries the same index — so a bookmark set on the fourth of them resolved
 * to the first, and a resume opened pages early (Boox, 2026-12-29, an
 * imported Karamazov). The offset is in CHARACTERS of
 * [com.inkfirst.core.plainText], never pixels: pixels change with the font,
 * characters do not.
 *
 * [offset] is 0 for a page on which some block BEGINS — [anchorForPage]'s rule,
 * unchanged — so every position stored before this existed reads as before.
 */
data class PagePosition(val block: Int, val offset: Int = 0) : Comparable<PagePosition> {
    override fun compareTo(other: PagePosition): Int =
        compareValuesBy(this, other, PagePosition::block, PagePosition::offset)

    companion object {
        /** The chapter's last page, whatever its last block is. */
        fun endOf(blocks: List<Block>) = PagePosition(blocks.lastIndex.coerceAtLeast(0), Int.MAX_VALUE)
    }
}

/**
 * How far into block [block]'s text page [pageIndex]'s piece of it starts:
 * the characters of that block already set on earlier pages. 0 when the
 * block begins on this page.
 *
 * Counted from the pieces, not from the source block: a piece holds only
 * what is set on ITS page, so "whole minus this piece" is wrong for every
 * page but the last (measured on a five-page paragraph, 2026-12-29).
 */
internal fun charStartOn(pages: List<List<PageItem>>, pageIndex: Int, block: Int): Int {
    var start = 0
    for (p in 0 until pageIndex.coerceAtMost(pages.size)) {
        for (item in pages[p]) if (item.index == block) start += item.block.plainText().length
    }
    return start
}

/**
 * What a bookmark or a resume stores for page [pageIndex]. The block is
 * [anchorForPage]'s; the offset is non-zero only when nothing begins on the
 * page, which is the one case the block index cannot tell apart.
 */
fun positionForPage(pages: List<List<PageItem>>, pageIndex: Int): PagePosition {
    val page = pages.getOrNull(pageIndex)
    val block = anchorForPage(page)
    val item = page?.firstOrNull { it.index == block } ?: return PagePosition(block)
    if (item.skippedPx == 0) return PagePosition(block)
    return PagePosition(block, charStartOn(pages, pageIndex, block).coerceAtLeast(1))
}

/**
 * The page a [PagePosition] lands on: of the pages carrying its block, the
 * last one whose piece starts at or before the offset. Offset 0 is therefore
 * the first page carrying the block, exactly as [findPageContainingBlock].
 *
 * ONE RESOLVER. The bookmark ribbon, the bookmark jump and the resume all ask
 * this, so a bookmark shows its ribbon on the page it opens.
 */
fun pageForPosition(pages: List<List<PageItem>>, blocks: List<Block>, pos: PagePosition): Int {
    if (pos.block < 0 || pages.isEmpty()) return 0
    var found = -1
    var start = 0
    pages.forEachIndexed { p, page ->
        val pieces = page.filter { it.index == pos.block }
        if (pieces.isEmpty()) return@forEachIndexed
        if (found < 0 || start <= pos.offset) found = p
        start += pieces.sumOf { it.block.plainText().length }
    }
    return if (found >= 0) found else findPageContainingBlock(pages, blocks, pos.block)
}

/**
 * Which of this chapter's bookmarks lands on [pageIndex] — or null if none
 * does. Resolved with [pageForPosition], the same question the jump asks, so
 * the ribbon and the jump cannot drift apart when the type changes. A
 * bookmark resolves to exactly one page, so at most one page shows a ribbon.
 */
fun bookmarkOnPage(
    pages: List<List<PageItem>>,
    blocks: List<Block>,
    pageIndex: Int,
    bookmarks: List<PagePosition>,
): PagePosition? = bookmarks.firstOrNull {
    pageForPosition(pages, blocks, it) == pageIndex
}

/**
 * Heights match the ReaderScreen renderer as closely as feasible without
 * doing a full off-screen SubcomposeLayout pass. Close enough for spike v2.0;
 * we can tighten if pages regularly under- or over-fill by more than ~10%.
 */
private fun estimateHeight(
    block: Block,
    widthPx: Int,
    density: Density,
    measurer: TextMeasurer,
    fontScale: Float,
    lineSpacing: Float,
    hasFigureImage: (String) -> Boolean,
    hasBadge: (String) -> Boolean = { false },
    atPageTop: Boolean = false,
    answerPrefix: String = "Answer:",
    /** Whether this exercise's answer is open. See [paginate]'s `isRevealed`. */
    revealed: Boolean = false,
): Int = with(density) {
    when (block) {
        is Block.Heading -> {
            // The renderer's own style and spacers, and the renderer's own
            // string — see [headingSpec].
            val spec = headingSpec(block.level, fontScale)
            val result = measurer.measure(
                text = headingDrawnText(block),
                style = spec.style,
                constraints = Constraints(maxWidth = widthPx),
            )
            // A chapter cover attached to the title heading (see
            // Block.Heading.coverSrc) is a fixed-ratio picture below it.
            val cover = block.coverSrc
                ?.takeIf { hasFigureImage(it) }
                ?.let {
                    (widthPx * PLATE_WIDTH_FRACTION / FIGURE_ASPECT).toInt() + 16.dp.toPx().toInt()
                }
                ?: 0
            // NO LINE OF SLACK. There was one — `headingSlack`, a whole
            // heading line added to every heading — because a title once
            // measured 3 lines and drew 4, and the cause was put down to
            // Compose. It was the renderer setting the heading with
            // Material's 0.5sp letter spacing, which this measure did not
            // have. With one style for both, the slack only ever cost a line:
            // on the Go 7 at font 1.3, every heading below a page's top was
            // charged 58px more than it drew, and pages 30-32 of the payments
            // book each ended in a line's worth of white (2026-11-30).
            (if (atPageTop) 0 else spec.topPad.toPx().toInt()) + result.size.height +
                spec.bottomPad.toPx().toInt() + cover
        }
        is Block.Paragraph -> {
            val result = measurer.measure(
                text = measuredAs(block.inlines),
                style = TextStyle(
                    fontSize = 18.sp * fontScale,
                    lineHeight = 30.sp * fontScale * lineSpacing,
                    fontFamily = FontFamily.Serif,
                    hyphens = Hyphens.Auto,  // match renderer or line count drifts
                ),
                constraints = Constraints(maxWidth = widthPx),
            )
            // Matches ParagraphBlock's bottom padding.
            result.size.height + 20.dp.toPx().toInt()
        }
        // Whitespace only — see [RULE_SPACE], which the renderer reads too.
        is Block.Rule -> RULE_SPACE.toPx().toInt()
        // Measured once, by the same function the renderer draws from.
        is Block.Table -> tableLayout(block, widthPx, density, measurer, fontScale, lineSpacing).piecePx(block)
        is Block.BulletItem -> measureListItem(block.inlines, "• ", widthPx, density, measurer, fontScale, lineSpacing)
        is Block.OrderedItem -> measureListItem(block.inlines, "${block.n}. ", widthPx, density, measurer, fontScale, lineSpacing)
        is Block.CustomFence -> {
            // Meta byline: single line, no border, no label.
            if (block.kind == "meta") {
                // An empty byline (an imported book) is drawn as nothing at
                // all, gap included — [MetaBlock] makes the same test.
                val byline = if (block.body.isEmpty()) 0 else measurer.measure(
                    text = AnnotatedString(block.body),
                    style = bylineStyle(fontScale),
                    constraints = Constraints(maxWidth = widthPx),
                ).size.height + BYLINE_GAP.toPx().toInt()
                // A chapter whose Markdown had no heading carries its title
                // here instead — in the h1's own style, as MetaBlock sets it.
                val standInTitle = block.params["title"]?.let { title ->
                    measurer.measure(
                        text = AnnotatedString(title),
                        style = headingSpec(1, fontScale).style,
                        constraints = Constraints(maxWidth = widthPx),
                    ).size.height + 16.dp.toPx().toInt()
                } ?: 0
                // A cover turns the opener into a full title page; it is a
                // fixed-ratio picture like any figure.
                val cover = if (block.params["cover"] != null) {
                    (widthPx * PLATE_WIDTH_FRACTION / FIGURE_ASPECT).toInt() + 16.dp.toPx().toInt()
                } else {
                    0
                }
                // NO SLACK. There was a line of it — "estimate 21px against
                // 32px drawn" — for the same reason as the heading's: the
                // renderer set the byline in parts and inherited a line
                // height and a letter spacing this never measured. One style
                // now, read from [bylineStyle].
                return@with byline + standInTitle + cover
            }
            // The closing picture: a fixed-ratio image with air above it.
            if (block.kind == "tail") {
                val src = block.params["src"]
                return@with if (src != null && hasFigureImage(src)) {
                    (widthPx * PLATE_WIDTH_FRACTION / FIGURE_ASPECT).toInt() + 24.dp.toPx().toInt()
                } else {
                    0
                }
            }
            // An illustrated figure is a picture, not a bordered text box:
            // full content width at the fixed figure ratio, plus the vertical
            // breathing room FigureBlock puts around it. No text to measure.
            val figureSrc = block.params["src"]
            if (block.kind == "figure" && figureSrc != null && hasFigureImage(figureSrc)) {
                val imageHeight = (widthPx / FIGURE_ASPECT).toInt()
                return@with imageHeight + 32.dp.toPx().toInt()
            }

            // A FLOW BLOCK HAS NO FRAME, so it has no inset either: the task
            // runs the full width of the page like the prose around it. Code
            // and undrawn-figure fallbacks keep their box and their inset.
            val flows = block.kind == "exercise" || block.kind == "recap" ||
                isCodeFence(block.kind)
            // A flow block has no frame, but it IS stepped in from its
            // marginal rule, and the step narrows the measure. Must match
            // FLOW_RULE_INDENT in the renderer or the line count drifts.
            // A flow block runs the full measure: its header is a band
            // across the page and its foot a rule at the same width, so
            // there is nothing to step the body in from.
            val innerWidth = if (flows) widthPx else widthPx - 24.dp.toPx().toInt()
            val bodyText = when (block.kind) {
                "figure" -> block.params["alt"] ?: block.body.trim().ifBlank { "(figure)" }
                // THE ANSWER IS NOT PART OF THE BODY. The renderer splits the
                // fence and draws the question only, handing the answer to
                // the reveal below — but this measured the WHOLE body, the
                // `answer:` line included, and then added the answer's height
                // AGAIN as the reveal's reservation. So every exercise has
                // been carrying a phantom second copy of its own answer,
                // which is six or eight lines of a page that nothing draws.
                //
                // Found by turning the font DOWN and asking why a page broke
                // early with a hand's width of white under it: at
                // 0.85 the answer is long in lines and the phantom is at its
                // biggest. It explains the stubborn gap at the foot of every
                // page an exercise shares, and a good deal of the splitting
                // this file has been tuning around all day.
                "exercise" -> splitExerciseBody(block.body).first.trim()
                else -> block.body.trim()
            }
            val bodyStyle = when {
                block.kind == "figure" -> TextStyle(
                    fontSize = 16.sp * fontScale,
                    lineHeight = 26.sp * fontScale * lineSpacing,
                    fontFamily = FontFamily.Serif,
                )
                // A LISTING IS MONOSPACE AND SMALLER, and was being measured
                // as 17sp serif prose while being drawn as 14sp mono — a
                // mismatch in both directions at once, which is why code
                // blocks paginated oddly long before they could be split.
                isCodeFence(block.kind) -> TextStyle(
                    fontSize = 14.sp * fontScale,
                    lineHeight = 20.sp * fontScale * lineSpacing,
                    fontFamily = FontFamily.Monospace,
                )
                else -> TextStyle(
                    fontSize = 17.sp * fontScale,
                    lineHeight = 28.sp * fontScale * lineSpacing,
                    fontFamily = FontFamily.Serif,
                    // MEASURE WHAT IS DRAWN. Exercise and recap are set in
                    // italic since the frame came off, and italic breaks
                    // lines differently — different glyph widths, different
                    // wrap points. The estimate went on measuring them
                    // upright, so the renderer could draw a line the
                    // paginator never counted, and a recap came off the foot
                    // of page 14 with its last line sliced in half.
                    fontStyle = if (flows) FontStyle.Italic else FontStyle.Normal,
                )
            }
            // A piece with no words of its own measures none. The answer
            // piece and the tail of a part split both have empty bodies, and
            // an empty AnnotatedString still measures one line high — a line
            // the renderer does not draw, because it skips the Text when the
            // body is blank.
            val bodyHeight = if (bodyText.isBlank()) {
                0
            } else {
                measurer.measure(
                    // Measure what will actually be drawn: the renderer parses
                    // these bodies now, so the backtick and asterisk markers
                    // are gone by the time they reach the page.
                    text = measuredAs(parseInlines(bodyText)),
                    style = bodyStyle,
                    constraints = Constraints(maxWidth = innerWidth),
                ).size.height
            }
            // The label row is as tall as the taller of its two children —
            // the label text, or the mascot badge sitting beside it.
            val labelTextHeight = (FLOW_LABEL_SP.sp.toPx() * fontScale).toInt()
            val badgeKind = badgeKindFor(block.kind)
            val badgeHeight =
                if (badgeKind != null && hasBadge(badgeKind)) (BADGE_SIZE * fontScale).toPx().toInt() else 0
            // The mascot and the name are drawn ONCE, by the piece that opens
            // the block. A continuation of a flow block draws nothing of its
            // own — which is most of what made a cut expensive before.
            val opensBlock = !flows || block.params[FENCE_CONT_FROM] == null
            val label = when {
                !opensBlock -> 0
                // The band's border and padding, then the air under it.
                flows -> maxOf(labelTextHeight, badgeHeight) +
                    (FRAME_HEADER_PAD_DP + FRAME_HEADER_GAP_DP).dp.toPx().toInt()
                else -> maxOf(labelTextHeight, badgeHeight) + 6.dp.toPx().toInt()
            }
            // The rule that closes the block, drawn on its last piece, and
            // the air under it.
            val footRule = if (flows && block.params[FENCE_CONT_TO] == null) {
                (FRAME_FOOT_GAP_DP + 1 + FRAME_FOOT_AIR_DP).dp.toPx().toInt()
            } else {
                0
            }
            // The reveal button, plus room for the answer badge that appears
            // beside the answer text once it is shown. Reserved whether or
            // not the reader has revealed it — revealing must not reflow the
            // page under their thumb.
            //
            // A piece that IS the answer always shows it, whatever the
            // reveal map says and whatever CONT_TO says: the pre-pass only
            // makes one when the answer is open, and a split answer's head
            // carries CONT_TO while still drawing the first half. A
            // continuation prints neither the label nor the mascot.
            val answerPiece = block.params[FENCE_ANSWER_PIECE]
            val answerBadge =
                if (answerPiece != "cont" && block.params[FENCE_PLAIN_ANSWER] == null &&
                    hasBadge("answer")
                ) {
                    (BADGE_SIZE * fontScale).toPx().toInt()
                } else {
                    0
                }
            // Only the piece that actually SHOWS the reveal button reserves
            // room for it. A middle piece of a split exercise has neither the
            // button nor the answer, and reserving both left half a page of
            // white under a box that had more to say.
            val showsReveal = answerPiece != null || block.params[FENCE_CONT_TO] == null
            val showsAnswer = answerPiece != null || revealed
            // The reveal button is only drawn when there is something to
            // reveal. An exercise that is pure instruction shows none, and
            // was reserving 48dp plus a badge for a control that never
            // appears.
            val answerText = splitExerciseBody(block.body).second.trim()
            val hasAnswer = block.kind == "exercise" && answerText.isNotBlank()
            // THE REVEALED STATE IS THE TALL ONE, AND IT WAS NEVER MEASURED.
            // This reserved the button (48dp) plus the answer badge, on the
            // assumption that the 72dp mascot dominates whatever text sits
            // beside it. It does not: a diagnostic answer — the kind the
            // chapter prompt now asks for, saying what to CHECK rather than
            // describing the artefact — runs to several lines, in a column
            // the badge itself narrows. Reported from page 16 of the demo
            // chapter: the last line was sliced in half by the page edge and
            // ", you did it right." was unreachable.
            //
            // A block with TWO STATES has to fit the taller one, because
            // revealing must not reflow the page — ink is anchored to a block
            // index, so a reflow would move the reader's own handwriting out
            // from under the answer they wrote it to compare against. Measure
            // the answer exactly as the renderer draws it: same "Answer: "
            // prefix, same 16sp, and in the column the badge leaves behind.
            val revealedHeight = if (hasAnswer && showsReveal && showsAnswer) {
                val gap = if (answerBadge > 0) answerBadge + 10.dp.toPx().toInt() else 0
                val prefix = if (answerPiece == "cont") "" else "$answerPrefix "
                val measured = measurer.measure(
                    text = measuredAs(parseInlines(answerText), prefix),
                    style = TextStyle(
                        fontSize = 16.sp * fontScale,
                        lineHeight = 26.sp * fontScale * lineSpacing,
                        fontFamily = FontFamily.Serif,
                        fontStyle = FontStyle.Italic,
                    ),
                    constraints = Constraints(maxWidth = (innerWidth - gap).coerceAtLeast(1)),
                )
                // The revealed row is as tall as the taller of badge and text.
                maxOf(answerBadge, measured.size.height)
            } else {
                0
            }
            // The button, OR the answer that replaced it — never both, and
            // never the taller of the two on a page showing the shorter. The
            // renderer swaps one for the other on a tap, and the tap
            // repaginates, so each state is measured as what it draws.
            val exerciseExtra = when {
                !hasAnswer || !showsReveal -> 0
                showsAnswer -> revealedHeight
                else -> 48.dp.toPx().toInt()
            }
            // The ruled lines the reader writes their own answer on. Measured
            // with the SAME function the renderer draws from, deliberately:
            // an estimate that computes independently of its renderer is the
            // bug this file has produced twice in one day.
            val answerSpace = if (block.kind == "exercise") {
                val spaceKind = block.params["space"]
                // A count written by pagination outranks the natural one —
                // the same precedence the renderer uses, which is the point:
                // an estimate that computes independently of its renderer is
                // the bug this file has produced more than once.
                //
                // It outranks `showsReveal` too, since the part split: a HEAD
                // carries working room when pagination gave it some, even
                // though it never carries the answer. Only a head with no
                // count of its own has no room — the natural count belongs to
                // the piece that holds the answer.
                val explicit = block.params[FENCE_SPACE_ROWS]?.toIntOrNull()
                val lines = when {
                    spaceKind == "none" -> 0
                    explicit != null -> explicit
                    showsReveal -> answerSpaceLineCount(
                        splitExerciseBody(block.body).second,
                        spaceKind == "lines",
                    )
                    else -> 0
                }
                if (lines == 0) {
                    0
                } else {
                    (ANSWER_RULE_SPACING * fontScale).toPx().toInt() * lines +
                        14.dp.toPx().toInt()
                }
            } else {
                0
            }
            val figureExtra = if (block.kind == "figure") 24.dp.toPx().toInt() else 0
            val outerSpacers = 8.dp.toPx().toInt()
            val wrapperVPad = 16.dp.toPx().toInt()
            val borderInner = if (flows) 0 else 24.dp.toPx().toInt()
            // The two 8dp gaps an exercise puts around its working room. They
            // used to hide inside the border's padding; with the frame gone
            // they have to be counted, and counting them errs tall, which is
            // the safe direction for a budget whose failure is clipping.
            val contentSpacers = if (block.kind == "exercise") 16.dp.toPx().toInt() else 0
            label + bodyHeight + exerciseExtra + answerSpace + figureExtra +
                outerSpacers + wrapperVPad + borderInner + contentSpacers + footRule
        }
    }
}

private fun measureListItem(
    inlines: List<Inline>,
    prefix: String,
    widthPx: Int,
    density: Density,
    measurer: TextMeasurer,
    fontScale: Float,
    lineSpacing: Float,
): Int = with(density) {
    val style = TextStyle(
        fontSize = 18.sp * fontScale,
        lineHeight = 30.sp * fontScale * lineSpacing,
        fontFamily = FontFamily.Serif,
    )
    // A LIST ITEM IS A HANGING INDENT, not a paragraph that starts with a
    // bullet. The renderer puts the marker in its own column of a Row and
    // gives the body what is left, so EVERY line of the body is narrower by
    // the marker's width — not just the first. Measuring "• " + text as one
    // run let every line after the first use the full measure, so a
    // three-item list measured a line short per item: page 9 of the demo
    // chapter drew 528px into 520px of page, which is a clipped last line.
    // Invisible until the 10% budget haircut came off.
    val markerPx = measurer.measure(AnnotatedString(prefix), style).size.width
    val bodyWidth = (widthPx - 18.dp.toPx().toInt() - markerPx).coerceAtLeast(1)
    val result = measurer.measure(
        text = measuredAs(inlines),
        style = style,
        constraints = Constraints(maxWidth = bodyWidth),
    )
    // No allowance any more. The line this used to add was covering a
    // MERGED-STYLE mismatch — the renderer inherited Material's letterSpacing
    // and the measurer did not — and that is fixed where it belongs, in
    // ListItemBlock, which now passes a whole TextStyle. See [flowBodyStyle].
    maxOf(result.size.height, measurer.measure(AnnotatedString(prefix), style).size.height) +
        10.dp.toPx().toInt()
}

/**
 * The text AS THE RENDERER WILL SET IT — bold, italic and code included.
 *
 * THIS FILE MEASURED THE PLAIN STRING WHILE THE RENDERER DREW THE MARKED-UP
 * ONE. Bold is wider than regular, so every measure here ran a few pixels
 * ahead of the thing it was predicting, and a line the paginator believes
 * holds one more word than it does is a cut landing PAST the renderer's real
 * line end.
 *
 * Measured on the Go 7, 2026-11-23, on a bullet opening "**Their job**:" at
 * reader font 0.85 — the split logged its own numbers:
 *
 *   paginator  lineEnds=60,114,…   line 0 = "…accept card payments."
 *   renderer                       line 0 = "…accept card"
 *
 * One word out, and TWO reported defects fall out of it. The head re-wraps a
 * line longer than was measured, which strands the word it was cut after on a
 * line of its own — "card", alone, at the foot of page 7. And `headPx` then
 * describes a head shorter than the one drawn, so the continuation's virtual
 * top is off by a line and a stroke near the seam is claimed by BOTH pieces:
 * the same mark printed on two pages. Reported as two bugs; it is one.
 *
 * `renderInlines(…).text` is character-identical to [plainText] — both append
 * every inline's own text in order and add nothing — so every cut offset
 * computed against this layout still indexes the plain string exactly as
 * before. Only the WIDTHS change, to the true ones.
 *
 * Same rule as "pass the whole TextStyle, never the parts": measure the whole
 * AnnotatedString, never the plain text.
 */
private fun measuredAs(inlines: List<Inline>, prefix: String = ""): AnnotatedString =
    if (prefix.isEmpty()) {
        renderInlines(inlines)
    } else {
        buildAnnotatedString {
            append(prefix)
            append(renderInlines(inlines))
        }
    }

private fun List<Inline>.plainText(): String = joinToString("") { i ->
    when (i) {
        is Inline.Text -> i.text
        is Inline.Bold -> i.text
        is Inline.Italic -> i.text
        is Inline.Code -> i.text
    }
}

