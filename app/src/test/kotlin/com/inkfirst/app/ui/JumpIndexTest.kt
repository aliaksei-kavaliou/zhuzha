package com.inkfirst.app.ui

import com.inkfirst.core.Annotation
import com.inkfirst.core.Bookmark
import com.inkfirst.core.Course
import com.inkfirst.core.PersistedChapter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The Contents' one-line thumb index — see ContentsJumpIndex.kt. */
class JumpIndexTest {

    private fun course(
        annotations: List<Annotation> = emptyList(),
        bookmarks: List<Bookmark> = emptyList(),
    ) = Course(
        slug = "c", title = "A Book", topicPrompt = "t", priorKnowledge = "",
        dailyMinutes = 20, style = "textbook", model = "gemini", created = "2026-12-28",
        chapters = listOf(
            PersistedChapter(n = 1, slug = "ch1", title = "One", objectives = emptyList(), estMinutes = 20),
        ),
        annotations = annotations,
        bookmarks = bookmarks,
    )

    private fun ann(kind: String) = Annotation(
        chapterSlug = "ch1", blockIndex = 0, quote = "q", note = "n", created = "2026-12-28", kind = kind,
    )

    private fun labels(items: List<JumpItem>) = items.map { it.label }

    @Test
    fun `an empty section is not offered, the actions always are`() {
        assertEquals(listOf("Search", "Export"), labels(jumpItems(course())))
    }

    @Test
    fun `sections carry their count, in the order the Contents lists them`() {
        val c = course(
            annotations = listOf(ann("ask"), ann("text"), ann("text")),
            bookmarks = listOf(Bookmark(chapterSlug = "ch1", blockIndex = 3, created = "2026-12-28")),
        )
        assertEquals(
            listOf("Notes 2", "Questions 1", "Bookmarks 1", "Search", "Export"),
            labels(jumpItems(c)),
        )
    }

    private val all = listOf(
        JumpItem(JumpTarget.NOTES, "N"),
        JumpItem(JumpTarget.QUESTIONS, "Q"),
        JumpItem(JumpTarget.BOOKMARKS, "B"),
        JumpItem(JumpTarget.SEARCH, "S"),
        JumpItem(JumpTarget.EXPORT, "E"),
    )

    // Every item 10px, every separator 2px: n items take 12n - 2.
    private fun fit(width: Int) = labels(fitJumpItems(all, width, { 10 }, 2))

    @Test
    fun `everything is kept when it fits, exactly at the edge included`() {
        assertEquals(listOf("N", "Q", "B", "S", "E"), fit(58))
    }

    @Test
    fun `words drop whole, Export first and Bookmarks last, keeping their order`() {
        assertEquals(listOf("N", "Q", "B", "S"), fit(57))
        assertEquals(listOf("N", "Q", "B"), fit(45))
        assertEquals(listOf("N", "B"), fit(33))
        assertEquals(listOf("B"), fit(21))
        assertEquals(emptyList<String>(), fit(9))
    }

    @Test
    fun `a jump lands on the page of the section's first entry, not its header`() {
        val note = TocBlock.NoteEntry(ann("text"), "Ch 1")
        val pages = listOf(
            listOf(TocBlock.SectionHeader("Contents")),
            // The header alone at the foot of a page.
            listOf(TocBlock.SectionHeader("Notes")),
            listOf(note, TocBlock.SearchEntry),
        )
        assertEquals(2, pageOf(JumpTarget.NOTES, pages))
        assertEquals(2, pageOf(JumpTarget.SEARCH, pages))
        assertEquals(-1, pageOf(JumpTarget.BOOKMARKS, pages))
    }
}
