package com.inkfirst.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The line a failed Gemini call leaves in logcat — and therefore in the
 * device's diagnostic log, which the reader can Share. Only Google's status
 * and one-line reason may get there; the rest of the body may not.
 */
class GeminiErrorSummaryTest {

    @Test
    fun `keeps the status and the message, not the details`() {
        val body = """
            {"error": {"code": 400, "message": "API key not valid. Please pass a valid API key.",
              "status": "INVALID_ARGUMENT",
              "details": [{"@type": "type.googleapis.com/google.rpc.ErrorInfo",
                "reason": "API_KEY_INVALID", "metadata": {"secret-ish": "do-not-log-me"}}]}}
        """.trimIndent()

        val line = geminiErrorSummary(body)

        assertEquals(
            "status=INVALID_ARGUMENT message=\"API key not valid. Please pass a valid API key.\"",
            line,
        )
        assertFalse(line.contains("do-not-log-me"))
    }

    @Test
    fun `a long message is capped and kept to one line`() {
        val long = "word\n".repeat(200)
        val line = geminiErrorSummary("""{"error":{"status":"X","message":${quoted(long)}}}""")

        assertFalse(line.contains('\n'))
        val message = line.substringAfter("message=\"").removeSuffix("\"")
        assertEquals(ERROR_MESSAGE_LOG_CAP, message.length)
    }

    @Test
    fun `a body that is not a Gemini error logs only its length`() {
        val line = geminiErrorSummary("<html>proxy said no, here is your prompt</html>")

        assertTrue(line.startsWith("body=<"), line)
        assertFalse(line.contains("prompt"))
    }

    private fun quoted(s: String) = "\"" + s.replace("\n", "\\n") + "\""
}
