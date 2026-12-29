package com.inkfirst.app.ui

import com.inkfirst.core.Block
import com.inkfirst.core.Inline
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FootnotesTest {
    private fun para(t: String) = Block.Paragraph(listOf(Inline.Text(t)))

    @Test
    fun `each cited note becomes one tappable mark on the block that cites it`() {
        val blocks = listOf(
            para("Chapter"),
            para("An die Freude![10] and again[10], then [11]."),
            para("A [3] with no note."),
            Block.Rule,
            para("[10] К радости! (нем.)"),
            para("[11] Second note."),
        )
        val marks = footnoteMarks(blocks, "18-ch")
        assertEquals(listOf("[10]", "[11]"), marks.map { it.quote })
        assertEquals(listOf(1, 1), marks.map { it.blockIndex })
        assertEquals("К радости! (нем.)", marks[0].note)
        assertTrue(marks.all { it.kind == FOOTNOTE_KIND && it.chapterSlug == "18-ch" })
    }

    @Test
    fun `no notes section, no marks`() {
        assertEquals(emptyList<Any>(), footnoteMarks(listOf(para("A [1] mark."), para("[1] not after a rule")), "c"))
        assertEquals(emptyList<Any>(), footnoteMarks(listOf(para("A [1] mark."), Block.Rule, para("prose")), "c"))
    }
}
