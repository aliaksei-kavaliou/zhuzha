package com.inkfirst.app.data

import com.inkfirst.core.GeminiHttpException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A reader asked a book a question and got a page of JSON back, because a
 * model name in Settings had a typo in it (2026-11-11). These are the cases
 * that turn on.
 */
class ErrorLabelsTest {

    /** What Gemini actually sends when the model in the URL does not exist. */
    private val notFoundBody = """
        {"error":{"code":404,"message":"models/gemini-2.5-flashh is not found for API version
        v1beta, or is not supported for generateContent. Call ListModels to see the list of
        available models and their supported methods.","status":"NOT_FOUND"}}
    """.trimIndent()

    @Test
    fun `a 404 names the model name and the screen that holds it`() {
        val label = geminiErrorLabel(
            GeminiHttpException("Gemini request failed: HTTP 404", status = 404, body = notFoundBody),
        )
        assertTrue(label.contains("model name"), label)
        assertTrue(label.contains("Settings"), label)
    }

    @Test
    fun `no part of the response body reaches the label`() {
        val label = geminiErrorLabel(
            GeminiHttpException("Gemini request failed: HTTP 404", status = 404, body = notFoundBody),
        )
        assertFalse(label.contains("{"), "a reader must never be shown JSON: $label")
        assertFalse(label.contains("ListModels"), label)
        assertFalse(label.contains("v1beta"), label)
    }

    @Test
    fun `the status code survives for a bug report`() {
        val label = geminiErrorLabel(GeminiHttpException("boom", status = 429))
        assertTrue(label.contains("429"), label)
    }

    @Test
    fun `a wrapped failure is still found down the cause chain`() {
        val wrapped = IllegalStateException(
            "compiling chapter 3",
            GeminiHttpException("Gemini request failed: HTTP 403", status = 403),
        )
        assertTrue(geminiErrorLabel(wrapped).contains("API key"), geminiErrorLabel(wrapped))
    }

    @Test
    fun `an unrecognised status still says something a person can read`() {
        val label = geminiErrorLabel(GeminiHttpException("boom", status = 418))
        assertEquals("Gemini could not answer that. (HTTP 418)", label)
    }

    @Test
    fun `a failure with no HTTP status keeps its own message`() {
        // The non-HTTP GeminiHttpExceptions — "no text candidate", a
        // finishReason — are already sentences, and they carry the only
        // detail there is. They must not be flattened into a status line.
        val label = geminiErrorLabel(GeminiHttpException("Gemini returned empty text (finishReason=SAFETY)"))
        assertTrue(label.contains("SAFETY"), label)
    }
}
