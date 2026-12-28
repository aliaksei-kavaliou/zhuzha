package com.inkfirst.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.inkfirst.core.Course

/**
 * THE CONTENTS' THUMB INDEX — one line of words in the top bar, beside
 * "≡ Library", each one a way to the part of the Contents a long book
 * buries: "Notes 3 · Bookmarks 2 · Search · Export".
 *
 * Why it exists: the back matter moved behind the chapters on purpose (see
 * the BACK MATTER comment in [buildTocBlocks] — full rows above the
 * chapters filled page 1 on a short screen), and in a 98-chapter book that
 * put a bookmark sixteen page turns away.
 *
 * Why in the TOP BAR and not under the title: the Contents opens on the
 * page holding the current chapter, not on page 1, so an index on page 1
 * would itself be pages away. The bar is on every page, and it is outside
 * the Contents' paginator, so it costs the chapters no room at all and
 * none of the paginator's rules have anything to measure.
 *
 * ONE LINE, ALWAYS. When the words do not fit beside the Library button
 * (a phone at system font scale 1.3), whole words are dropped in
 * [JumpTarget.dropOrder] — never wrapped, never ellipsised. A second line
 * here would push the page down, which is the defect this replaces.
 */
internal enum class JumpTarget {
    NOTES, QUESTIONS, BOOKMARKS, SEARCH, EXPORT;

    companion object {
        /**
         * What goes first when the line is too long. Export and Search are
         * the ones with another way in (Search is also in the reader's menu,
         * Export is used once per book); Bookmarks are what a reader
         * actually comes back to the Contents for, so they go last.
         */
        val dropOrder = listOf(EXPORT, SEARCH, QUESTIONS, NOTES, BOOKMARKS)
    }
}

internal data class JumpItem(val target: JumpTarget, val label: String)

/**
 * The words the index offers for [course], in the order the Contents lists
 * those sections. A section with nothing in it is left out, the same rule
 * that gives it no header in [buildTocBlocks]. Search and Export are always
 * there: they are actions, not sections.
 *
 * The count is written after the word ("Notes 3") rather than inflected
 * into it — see the counted-string rule.
 */
internal fun jumpItems(course: Course, words: TocWords = TocWords()): List<JumpItem> {
    val notes = course.annotations.count { it.kind != "ask" }
    val questions = course.annotations.count { it.kind == "ask" }
    val bookmarks = course.bookmarks.size
    return buildList {
        if (notes > 0) add(JumpItem(JumpTarget.NOTES, "${words.notes} $notes"))
        if (questions > 0) add(JumpItem(JumpTarget.QUESTIONS, "${words.questions} $questions"))
        if (bookmarks > 0) add(JumpItem(JumpTarget.BOOKMARKS, "${words.bookmarks} $bookmarks"))
        add(JumpItem(JumpTarget.SEARCH, words.search))
        add(JumpItem(JumpTarget.EXPORT, words.export))
    }
}

/**
 * The items that fit in [availablePx], keeping their order and dropping in
 * [JumpTarget.dropOrder]. [itemPx] is an item's full drawn width (text plus
 * its tap padding) and [separatorPx] the "·" between two items — passed in
 * so this stays pure and the test does not need a font.
 */
internal fun fitJumpItems(
    items: List<JumpItem>,
    availablePx: Int,
    itemPx: (JumpItem) -> Int,
    separatorPx: Int,
): List<JumpItem> {
    var kept = items
    fun width(list: List<JumpItem>) =
        list.sumOf(itemPx) + separatorPx * (list.size - 1).coerceAtLeast(0)
    while (kept.isNotEmpty() && width(kept) > availablePx) {
        val victim = JumpTarget.dropOrder.first { t -> kept.any { it.target == t } }
        kept = kept.filter { it.target != victim }
    }
    return kept
}

/**
 * Which page of the Contents a section starts on: the page holding its
 * first ENTRY, not its header. The Contents' paginator does not keep a
 * header with what follows it, so a header can sit alone at a page foot;
 * landing there would show the word "Notes" and nothing under it.
 */
internal fun pageOf(target: JumpTarget, pages: List<List<TocBlock>>): Int = pages.indexOfFirst { page ->
    page.any { block ->
        when (target) {
            JumpTarget.NOTES -> block is TocBlock.NoteEntry
            JumpTarget.QUESTIONS -> block is TocBlock.QuestionEntry
            JumpTarget.BOOKMARKS -> block is TocBlock.BookmarkEntry
            JumpTarget.SEARCH -> block is TocBlock.SearchEntry
            JumpTarget.EXPORT -> block is TocBlock.ExportEntry
        }
    }
}

private val JumpItemPadH = 6.dp
private const val JUMP_SEPARATOR = "·"

@Composable
internal fun JumpIndexBar(
    items: List<JumpItem>,
    onJump: (JumpTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val accent = LocalAccent.current
    // The Library button's own type — a TextButton sets its label in
    // labelLarge — so the bar reads as one row of controls, not a button
    // beside a line of book text. The WHOLE style, used for both the
    // measure that decides what fits and the Text that draws it.
    val style = MaterialTheme.typography.labelLarge.merge(TextStyle(color = accent))
    val sepStyle = style.merge(TextStyle(color = Muted))
    BoxWithConstraints(modifier = modifier) {
        val available = constraints.maxWidth
        val shown = remember(items, available, style) {
            val pad = with(density) { (JumpItemPadH * 2).roundToPx() }
            fitJumpItems(
                items = items,
                availablePx = available,
                itemPx = { measurer.measure(AnnotatedString(it.label), style).size.width + pad },
                separatorPx = measurer.measure(AnnotatedString(JUMP_SEPARATOR), sepStyle).size.width,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            shown.forEachIndexed { i, item ->
                if (i > 0) Text(JUMP_SEPARATOR, style = sepStyle, maxLines = 1, softWrap = false)
                // 48dp, the height the Library button already gives this row
                // (Material's minimum touch target) — a MINIMUM with the text
                // centred, not padding added to the text. Padding made the
                // row taller than the button, and every extra dp up here is
                // a dp taken off every page of the Contents.
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clickable { onJump(item.target) }
                        .padding(horizontal = JumpItemPadH),
                ) {
                    Text(text = item.label, style = style, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}
