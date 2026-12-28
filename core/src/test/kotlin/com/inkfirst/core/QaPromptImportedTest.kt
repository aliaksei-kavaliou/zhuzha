package com.inkfirst.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Ask on an imported book: the course prompt sent a blank topic and never
 * the title, so the model did not know which book it was answering about.
 */
class QaPromptImportedTest {

    private fun course(imported: Boolean, author: String = "") = Course(
        slug = "k", title = "Братья Карамазовы", topicPrompt = "", priorKnowledge = "",
        dailyMinutes = 30, style = "textbook", model = "gemini", language = "Russian",
        created = "2026-12-28", imported = imported, author = author,
        chapters = (1..98).map {
            PersistedChapter(n = it, slug = "c$it", title = "Глава $it", objectives = emptyList(), estMinutes = 5)
        },
    )

    private fun prompt(c: Course, selection: String? = null) =
        buildQaUserPrompt(c, c.chapters[2], "текст главы", selection, "Кто такой Смердяков?")

    @Test
    fun `an imported book names itself, its author and where the reader is`() {
        val p = prompt(course(imported = true, author = "Фёдор Достоевский"))
        assertTrue(p.contains("Book: Братья Карамазовы by Фёдор Достоевский"), p)
        assertTrue(p.contains("section 3 of 98: Глава 3"), p)
        assertTrue(p.contains("текст главы"), p)
    }

    @Test
    fun `no author, no dangling by`() {
        val p = prompt(course(imported = true))
        assertTrue(p.lines().contains("Book: Братья Карамазовы"), p)
    }

    @Test
    fun `it may use what the model knows, and must not spoil`() {
        val p = prompt(course(imported = true))
        assertTrue(p.contains("what you know of this book"), p)
        assertTrue(p.contains("Do not reveal anything that happens later"), p)
        assertTrue(buildQaSystemInstruction(course(imported = true)).contains("Never spoil"))
    }

    @Test
    fun `none of the course furniture, and not the course's style voice`() {
        val c = course(imported = true)
        val p = prompt(c)
        assertFalse(p.contains("Course topic"), p)
        assertFalse(p.contains("Objectives"), p)
        assertEquals(IMPORTED_QA_SYSTEM_INSTRUCTION, buildQaSystemInstruction(c))
    }

    @Test
    fun `the highlighted passage and the language rule still ride along`() {
        val p = prompt(course(imported = true), selection = "лакей")
        assertTrue(p.contains("PASSAGE THE READER HIGHLIGHTED\nлакей"), p)
        assertTrue(p.contains(qaLanguageRule("Russian")), p)
    }

    @Test
    fun `a written book's prompt is unchanged`() {
        val p = prompt(course(imported = false))
        assertTrue(p.startsWith("Course topic:"), p)
        assertFalse(p.contains("Book: "), p)
    }
}
