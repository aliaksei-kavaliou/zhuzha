package com.inkfirst.core

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A colour book's pictures are the SAME house style with two rules swapped —
 * so both halves are pinned: a colour book must ask for spot colour and must
 * not also ask for "no colour anywhere", and a grey book must not change.
 */
class ColourPicturesTest {

    private val grey = Course(
        title = "T", slug = "t", topicPrompt = "x", priorKnowledge = "",
        dailyMinutes = 20, style = "headfirst-inspired", model = "m",
        created = "2026-12-11", chapters = emptyList(),
    )
    private val colour = grey.copy(colourPictures = true)

    @Test
    fun `a grey book's figures are pure greyscale, as before`() {
        val prompt = buildFigurePrompt(grey, "Ch", "a cat", "")
        assertTrue(prompt.contains("pure greyscale"))
        assertFalse(prompt.contains("SPOT COLOUR"))
        assertTrue(prompt.contains("DRAW THE FORM, NOT THE FINISH"))
    }

    @Test
    fun `a colour book's figures ask for spot colour and never for no colour`() {
        for (kind in FigureKind.values()) {
            val prompt = buildFigurePrompt(colour, "Ch", "a cat", "", kind)
            assertTrue(prompt.contains("SPOT COLOUR"), "$kind")
            assertTrue(prompt.contains("COLOUR DECORATES"), "$kind")
            assertFalse(prompt.contains("No colour anywhere"), "$kind")
            assertFalse(prompt.contains("DRAW THE FORM, NOT THE FINISH"), "$kind")
            // The rest of the house style is untouched.
            assertTrue(prompt.contains("SPELLING IS PART OF THE DRAWING"), "$kind")
        }
    }

    @Test
    fun `covers follow the book`() {
        val chapter = PersistedChapter(n = 1, slug = "01-one", title = "One", objectives = emptyList(), estMinutes = 10)
        assertTrue(buildCoverPrompt(colour, chapter, "x").contains("SPOT COLOUR"))
        assertTrue(buildBookCoverPrompt(colour, "x").contains("SPOT COLOUR"))
        assertFalse(buildBookCoverPrompt(grey, "x").contains("SPOT COLOUR"))
    }

    @Test
    fun `badges get one accent colour in a colour book and none in a grey one`() {
        val c = buildBadgePrompt(colour, "recap")
        assertTrue(c.contains("ONE flat accent colour"))
        assertFalse(c.contains("black-and-white doodle"))
        val g = buildBadgePrompt(grey, "recap")
        assertTrue(g.contains("No colour, no grey, anywhere"))
        assertFalse(g.contains("accent colour"))
        // A redraw from the reference keeps the colour, or the mascot changes coat.
        assertTrue(buildBadgePrompt(colour, "recap", mascot = "a robot").contains("same accent colour"))
    }

    @Test
    fun `a course written before the field existed reads as grey`() {
        val json = Json { ignoreUnknownKeys = true }
        val old = """{"title":"T","slug":"t","topic_prompt":"x","prior_knowledge":"",
            "daily_minutes":20,"style":"headfirst-inspired","model":"m",
            "created":"2026-09-14","chapters":[]}"""
        assertFalse(json.decodeFromString(Course.serializer(), old).colourPictures)
    }
}
