package com.inkfirst.core

/**
 * A BCP-47 code for the handful of languages a book is likely to be in.
 *
 * `language` in course.json is a human-readable NAME, free text, so exotic
 * choices work — which means there is no code to look up for most of them.
 *
 * NULL IS A REAL ANSWER HERE, and it is why this is not simply [langCode].
 * The EPUB writer wants a code whatever happens: a `xml:lang` of
 * "Belarusian" is invalid and some readers reject the file outright, where a
 * wrong-but-valid code only costs hyphenation. A TRANSLATOR wants the
 * opposite — handed "en" for a book it could not identify, it would read
 * Belarusian as English and hand back confident nonsense. So the table
 * answers honestly and each caller decides what to do about "I don't know".
 *
 * Names are matched lowercased and trimmed, and a code the reader typed
 * themselves ("ru") is accepted as itself, because the field is free text
 * and some people will type the code.
 */
fun langCodeOrNull(language: String): String? {
    val key = language.trim().lowercase()
    return NAMES[key] ?: key.takeIf { it in NAMES.values }
}

private val NAMES: Map<String, String> = mapOf(
    "english" to "en",
    "russian" to "ru", "русский" to "ru",
    "belarusian" to "be", "беларуская" to "be",
    "ukrainian" to "uk",
    "polish" to "pl", "polski" to "pl",
    "german" to "de", "deutsch" to "de",
    "french" to "fr", "français" to "fr",
    "spanish" to "es", "español" to "es",
    "italian" to "it", "italiano" to "it",
    "portuguese" to "pt", "português" to "pt",
    "dutch" to "nl", "nederlands" to "nl",
    "czech" to "cs",
    "lithuanian" to "lt",
    "latvian" to "lv",
    "estonian" to "et",
    "swedish" to "sv",
    "norwegian" to "no",
    "finnish" to "fi",
    "danish" to "da",
    "turkish" to "tr",
    "japanese" to "ja",
    "korean" to "ko",
    "chinese" to "zh", "chinese (simplified)" to "zh",
    "arabic" to "ar",
    "hebrew" to "he",
    "hindi" to "hi",
    // The rest of what ML Kit can translate, so that a reader whose own
    // language is not one of the sixteen the picker SUGGESTS can still type
    // it and be offered a translation. The suggestions seed the field, they
    // do not bound it — and a name missing from here is indistinguishable,
    // from the reader's side, from the feature not existing.
    "afrikaans" to "af",
    "albanian" to "sq",
    "bengali" to "bn",
    "bulgarian" to "bg",
    "catalan" to "ca",
    "croatian" to "hr",
    "esperanto" to "eo",
    "galician" to "gl",
    "georgian" to "ka",
    "greek" to "el",
    "gujarati" to "gu",
    "haitian creole" to "ht",
    "hungarian" to "hu",
    "icelandic" to "is",
    "indonesian" to "id",
    "irish" to "ga",
    "kannada" to "kn",
    "macedonian" to "mk",
    "malay" to "ms",
    "maltese" to "mt",
    "marathi" to "mr",
    "persian" to "fa",
    "romanian" to "ro",
    "slovak" to "sk",
    "slovenian" to "sl",
    "swahili" to "sw",
    "tagalog" to "tl", "filipino" to "tl",
    "tamil" to "ta",
    "telugu" to "te",
    "thai" to "th",
    "urdu" to "ur",
    "vietnamese" to "vi",
    "welsh" to "cy",
)
