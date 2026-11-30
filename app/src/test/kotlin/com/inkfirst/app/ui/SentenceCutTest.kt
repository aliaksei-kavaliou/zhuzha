package com.inkfirst.app.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Where a split exercise may be cut.
 *
 * Found on the Boox, 2026-11-30: a TRY THIS box whose task ends in a numbered
 * list was cut straight after "1.", which left the number alone at the foot of
 * page 27 and its question on page 28.
 */
class SentenceCutTest {

    private val task = "A customer withdraws €500.00 from an ATM.\n\n" +
        "1. What is the customer's available balance at the ATM?\n" +
        "2. Will the withdrawal succeed?"

    @Test
    fun `a list number at the start of a line is not a sentence end`() {
        // Limit lands inside item 1's question: the cut goes BEFORE "1.",
        // at the line break, never after it.
        val limit = task.indexOf("available")
        val cut = sentenceCutAtOrBefore(task, limit, budgetChars = limit)
        assertEquals(task.indexOf("\n1."), cut)
    }

    @Test
    fun `a short backup budget still breaks before the item, not inside it`() {
        // The device case: the budget reaches back only to the blank line, so
        // the stop after "ATM." is out of range. The line break is not.
        val limit = task.indexOf("at the ATM?")
        val budget = limit - task.indexOf("\n\n")
        val cut = sentenceCutAtOrBefore(task, limit, budgetChars = budget)
        assertEquals(task.indexOf("\n1."), cut)
    }

    @Test
    fun `an indented list number is not a sentence end either`() {
        val text = "Answer these:   12. Who is the Issuer? It is the bank."
            .replace(":   ", ":\n   ")
        val limit = text.indexOf("Issuer")
        // No stop before it but the ordinal's; the line break is the cut.
        assertEquals(text.indexOf('\n'), sentenceCutAtOrBefore(text, limit, limit))
    }

    @Test
    fun `without a line break the ordinal is still refused`() {
        val text = "12. Who is the Issuer"
        val limit = text.length
        // Nothing clean to cut at: falls through to the limit, not after "12.".
        assertEquals(limit, sentenceCutAtOrBefore(text, limit, limit))
    }

    @Test
    fun `a number ending a sentence mid-line still ends it`() {
        val text = "Read chapter 1. Then try the exercise again."
        val limit = text.indexOf("exercise")
        assertEquals(text.indexOf("1.") + 2, sentenceCutAtOrBefore(text, limit, limit))
    }

    @Test
    fun `an ordinary full stop is unchanged`() {
        val text = "The hold is placed. The money does not move."
        val limit = text.indexOf("money")
        assertEquals("The hold is placed.".length, sentenceCutAtOrBefore(text, limit, limit))
    }
}
