package com.inkfirst.core

/**
 * User-turn prompt for a selection-anchored Q&A. Feeds the model the whole
 * chapter Markdown (so it can quote or reference other passages), the
 * highlighted passage (if any), and the learner's question.
 */
internal fun buildQaUserPrompt(
    course: Course,
    chapter: PersistedChapter,
    chapterMarkdown: String,
    selection: String?,
    question: String,
): String = buildString {
    appendLine("Course topic: ${course.topicPrompt}")
    if (course.expectations.isNotBlank()) {
        appendLine("Learner goal: ${course.expectations}")
    }
    if (course.priorKnowledge.isNotBlank()) {
        appendLine("Learner prior knowledge: ${course.priorKnowledge}")
    }
    appendLine()
    appendLine("Chapter ${chapter.n}: ${chapter.title}")
    appendLine("Objectives: ${chapter.objectives.joinToString("; ")}")
    appendLine()
    appendLine("CHAPTER MARKDOWN")
    appendLine(chapterMarkdown)
    appendLine()
    if (!selection.isNullOrBlank()) {
        appendLine("PASSAGE THE LEARNER HIGHLIGHTED")
        appendLine(selection.trim())
        appendLine()
    }
    appendLine("QUESTION")
    appendLine(question.trim())
    appendLine()
    appendLine(measurementRule(course.units))
    appendLine(qaLanguageRule(course.language))
    appendLine("Keep it grounded in this chapter (use the highlighted passage as focal point if given). Be concise — a few short paragraphs at most, no preamble.")
}

/**
 * Which language an answer is written in. The book's language is only the
 * DEFAULT: the reader's own request wins.
 *
 * It used to read "Answer the question in <book language>", and as the last
 * line of the prompt it beat the question above it — "explain in Russian",
 * asked of an English book, came back in English (Boox, 2026-12-08). The
 * order is the reader's: a language they NAME, then the language they WROTE
 * in, then the book's. Unlike book chrome, an answer is not typeset into the
 * book; it is a reply to one person, so it follows them.
 */
internal fun qaLanguageRule(bookLanguage: String): String =
    "Language: if the learner's question asks for an answer in a particular language, " +
        "answer in that language. Otherwise answer in the language the question is written in. " +
        "If that is unclear, answer in $bookLanguage, the language of this book. " +
        "Quote the chapter's own terms as they appear in it where that helps the learner find them."

/**
 * System instruction for Q&A. Layered on top of the course's style preset so
 * the voice stays consistent with the chapter itself.
 */
internal fun buildQaSystemInstruction(course: Course): String = buildString {
    val style = StylePresets.forCourse(course)
    appendLine(style.systemPrompt)
    appendLine()
    appendLine("You are answering questions from a learner reading this course. Match the chapter's voice. Prefer concrete examples over abstract restatement. If the learner's question can't be answered from the chapter, say so briefly and suggest what to reread.")
}
