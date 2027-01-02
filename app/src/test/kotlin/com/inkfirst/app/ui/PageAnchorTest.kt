package com.inkfirst.app.ui

import com.inkfirst.core.Block
import com.inkfirst.core.Inline
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * Which block index a page is remembered by.
 *
 * The rule looks like an off-by-one until you see a split paragraph: two
 * consecutive pages carry the same index, so choosing the first block on the
 * page makes "which page is this" ambiguous, and the ambiguity resolved the
 * wrong way — a bookmark gave back the page before the one it was set on.
 */
class PageAnchorTest {

    private fun para(text: String) = Block.Paragraph(listOf(Inline.Text(text)))

    private fun page(vararg items: PageItem) = items.toList()

    @Test
    fun `an ordinary page is remembered by its first block`() {
        val p = page(PageItem(para("a"), 10), PageItem(para("b"), 11))
        assertEquals(10, anchorForPage(p))
    }

    @Test
    fun `a page opening on a continuation skips it`() {
        // Block 12 started on the previous page. Naming it here would resolve
        // back to that page — the bookmark bug.
        val p = page(
            PageItem(para("…rest of 12"), 12, skippedPx = 300),
            PageItem(para("13"), 13),
        )
        assertEquals(13, anchorForPage(p))
    }

    @Test
    fun `a page that is nothing but a continuation has only that index`() {
        // One paragraph long enough to fill a page on its own. Ambiguous, and
        // there is nothing better to say — but it must not return 0 and send
        // the reader to the front of the chapter.
        val p = page(PageItem(para("middle of a very long one"), 12, skippedPx = 600))
        assertEquals(12, anchorForPage(p))
    }

    // --- which page wears the ribbon -------------------------------------

    @Test
    fun `a bookmark shows on the page it opens, and on no other`() {
        val blocks = (0..14).map { para("block $it") }
        val pages = listOf(
            page(PageItem(blocks[10], 10), PageItem(blocks[11], 11)),
            page(PageItem(blocks[12], 12), PageItem(blocks[13], 13)),
            page(PageItem(blocks[14], 14)),
        )
        assertEquals(PagePosition(12), bookmarkOnPage(pages, blocks, 1, listOf(PagePosition(12))))
        assertNull(bookmarkOnPage(pages, blocks, 0, listOf(PagePosition(12))))
        assertNull(bookmarkOnPage(pages, blocks, 2, listOf(PagePosition(12))))
    }

    @Test
    fun `a bookmark survives the reflow that orphaned it`() {
        // The reported bug. The bookmark was set when block 12 began a page;
        // widening the margins pushed it into the middle of one. It still
        // OPENED that page — the jump asks "which page contains 12" — while
        // the ribbon asked "is 12 this page's anchor" and got 11. No dog-ear,
        // and the menu offered to bookmark a page that already was.
        val blocks = (0..14).map { para("block $it") }
        val reflowed = listOf(
            page(PageItem(blocks[10], 10)),
            page(PageItem(blocks[11], 11), PageItem(blocks[12], 12), PageItem(blocks[13], 13)),
        )
        assertEquals(11, anchorForPage(reflowed[1]))
        // The page the bookmark opens…
        assertEquals(1, findPageContainingBlock(reflowed, blocks, 12))
        // …is the page that shows it.
        assertEquals(PagePosition(12), bookmarkOnPage(reflowed, blocks, 1, listOf(PagePosition(12))))
    }

    @Test
    fun `a bookmark on a split paragraph claims only the page it opens`() {
        // Block 12 appears on two pages. The jump resolves to the first, so
        // the ribbon must appear there and nowhere else — otherwise one
        // bookmark wears two dog-ears.
        val blocks = (0..14).map { para("block $it") }
        val pages = listOf(
            page(PageItem(blocks[11], 11), PageItem(blocks[12], 12)),
            page(PageItem(blocks[12], 12, skippedPx = 300), PageItem(blocks[13], 13)),
        )
        assertEquals(PagePosition(12), bookmarkOnPage(pages, blocks, 0, listOf(PagePosition(12))))
        assertNull(bookmarkOnPage(pages, blocks, 1, listOf(PagePosition(12))))
    }

    /**
     * The imported-novel case (Boox, 2026-12-29): one paragraph fills pages
     * 1 to 4. Every one of them carries block 5, so by index alone a bookmark
     * on page 3 resolved to page 1 and showed no ribbon on page 3.
     */
    private val longText = "word ".repeat(400) // 2000 chars
    private val longBlocks = listOf(para("a"), para("b"), para("c"), para("d"), para("e"), para(longText), para("after"))
    // A piece holds only what is set on ITS page, as the paginator makes it.
    private fun slice(from: Int, to: Int) = para(longText.substring(from, to))
    private val longPages = listOf(
        page(PageItem(longBlocks[4], 4), PageItem(slice(0, 400), 5)),
        page(PageItem(slice(400, 900), 5, skippedPx = 100)),
        page(PageItem(slice(900, 1400), 5, skippedPx = 200)),
        page(PageItem(slice(1400, 1900), 5, skippedPx = 300)),
        page(PageItem(slice(1900, 2000), 5, skippedPx = 400), PageItem(longBlocks[6], 6)),
    )

    @Test
    fun `a page inside one long paragraph is remembered by how far into it it starts`() {
        assertEquals(PagePosition(4), positionForPage(longPages, 0))
        assertEquals(PagePosition(5, 400), positionForPage(longPages, 1))
        assertEquals(PagePosition(5, 900), positionForPage(longPages, 2))
        assertEquals(PagePosition(5, 1400), positionForPage(longPages, 3))
        // Something begins on the last page, so it is remembered as before.
        assertEquals(PagePosition(6), positionForPage(longPages, 4))
    }

    @Test
    fun `every page of a long paragraph resolves back to itself`() {
        for (k in longPages.indices) {
            val pos = positionForPage(longPages, k)
            assertEquals(k, pageForPosition(longPages, longBlocks, pos), "page $k")
            assertEquals(pos, bookmarkOnPage(longPages, longBlocks, k, listOf(pos)), "ribbon on page $k")
            for (other in longPages.indices.filter { it != k }) {
                assertNull(bookmarkOnPage(longPages, longBlocks, other, listOf(pos)), "ribbon of $k on $other")
            }
        }
    }

    @Test
    fun `after a change of type an offset lands on the page that holds it`() {
        // Bigger type: the paragraph now breaks every 300 characters.
        val bigger = (0 until 2000 step 300).map {
            page(PageItem(slice(it, minOf(it + 300, 2000)), 5, skippedPx = it))
        }
        // Saved at 900 (old page 3): characters 900..1199 are on the page starting at 900.
        assertEquals(3, pageForPosition(bigger, longBlocks, PagePosition(5, 900)))
        // Saved at 1400: on the page starting at 1200.
        assertEquals(4, pageForPosition(bigger, longBlocks, PagePosition(5, 1400)))
        // Offset 0 is the paragraph's first page, as it always was.
        assertEquals(0, pageForPosition(bigger, longBlocks, PagePosition(5, 0)))
    }

    @Test
    fun `the end of a chapter is its last page`() {
        val pages = listOf(page(PageItem(slice(0, 400), 0)), page(PageItem(slice(400, 2000), 0, skippedPx = 10)))
        assertEquals(1, pageForPosition(pages, listOf(para(longText)), PagePosition.endOf(listOf(para(longText)))))
    }

    @Test
    fun `no bookmarks means no ribbon anywhere`() {
        val blocks = listOf(para("only"))
        val pages = listOf(page(PageItem(blocks[0], 0)))
        assertNull(bookmarkOnPage(pages, blocks, 0, emptyList()))
    }

    @Test
    fun `an empty or missing page is the start of the chapter`() {
        assertEquals(0, anchorForPage(null))
        assertEquals(0, anchorForPage(emptyList()))
    }

    @Test
    fun `the anchor resolves back to the page it came from`() {
        // The property that matters, stated directly: round-tripping an
        // anchor through findPageContainingBlock has to be the identity.
        val blocks = (0..14).map { para("block $it") }
        val pages = listOf(
            page(PageItem(blocks[10], 10), PageItem(blocks[11], 11), PageItem(blocks[12], 12)),
            page(PageItem(blocks[12], 12, skippedPx = 300), PageItem(blocks[13], 13)),
            page(PageItem(blocks[14], 14)),
        )
        pages.indices.forEach { i ->
            assertEquals(i, findPageContainingBlock(pages, blocks, anchorForPage(pages[i])))
        }
    }
}
