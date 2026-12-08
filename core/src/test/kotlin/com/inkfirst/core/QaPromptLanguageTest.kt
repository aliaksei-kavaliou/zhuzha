package com.inkfirst.core

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * "explain in Russian", asked of an English book, came back in English: the
 * prompt's last line ordered the book's language and beat the question. The
 * book's language is the default, never an order over the reader's request.
 */
class QaPromptLanguageTest {

    private val rule = qaLanguageRule("English")

    @Test
    fun `a language the learner names wins`() {
        assertTrue(rule.contains("asks for an answer in a particular language, answer in that language"), rule)
    }

    @Test
    fun `the language the question is written in comes next`() {
        assertTrue(rule.contains("the language the question is written in"), rule)
    }

    @Test
    fun `the book's language is the fallback, not an order`() {
        assertTrue(rule.contains("If that is unclear, answer in English"), rule)
        assertFalse(rule.startsWith("Answer the question in English"), rule)
    }
}
