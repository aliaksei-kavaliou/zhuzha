package com.inkfirst.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * The language table, read from both sides.
 *
 * The EPUB writer wants a code whatever happens; the translator wants the
 * truth. One table, two answers — see [langCodeOrNull].
 */
class LanguagesTest {

    @Test
    fun `names map to codes`() {
        assertEquals("ru", langCodeOrNull("Russian"))
        assertEquals("be", langCodeOrNull("Belarusian"))
        assertEquals("zh", langCodeOrNull("Chinese (Simplified)"))
    }

    @Test
    fun `case and surrounding space do not matter`() {
        assertEquals("en", langCodeOrNull("  ENGLISH "))
    }

    @Test
    fun `a name written in its own language works`() {
        // `language` is free text and a reader writing a Russian book is
        // quite likely to type the Russian word for it.
        assertEquals("be", langCodeOrNull("Беларуская"))
        assertEquals("de", langCodeOrNull("Deutsch"))
    }

    @Test
    fun `a code typed as the name is taken as itself`() {
        assertEquals("ru", langCodeOrNull("ru"))
        assertEquals("pt", langCodeOrNull("PT"))
    }

    @Test
    fun `a language outside the picker's suggestions still resolves`() {
        // The sixteen in LanguageSuggestions seed the field; they do not
        // bound it. A reader who types their own language and gets no
        // Translate button cannot tell that from the feature not existing.
        assertEquals("th", langCodeOrNull("Thai"))
        assertEquals("vi", langCodeOrNull("Vietnamese"))
        assertEquals("tl", langCodeOrNull("Filipino"))
    }

    @Test
    fun `an unknown language is null, not English`() {
        // THE WHOLE POINT. Translating a book the table cannot identify as
        // if it were English hands the reader confident nonsense.
        assertNull(langCodeOrNull("Klingon"))
        assertNull(langCodeOrNull(""))
    }

    @Test
    fun `the EPUB still gets a code for a language nobody knows`() {
        assertEquals("en", langCode("Klingon"))
        assertEquals("en", langCode(""))
    }
}
