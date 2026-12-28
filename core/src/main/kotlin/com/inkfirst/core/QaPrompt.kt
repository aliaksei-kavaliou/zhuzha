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
): String = if (course.imported) {
    buildImportedQaUserPrompt(course, chapter, chapterMarkdown, selection, question)
} else buildString {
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
internal fun buildQaSystemInstruction(course: Course): String =
    if (course.imported) IMPORTED_QA_SYSTEM_INSTRUCTION else buildString {
    val style = StylePresets.forCourse(course)
    appendLine(style.systemPrompt)
    appendLine()
    appendLine("You are answering questions from a learner reading this course. Match the chapter's voice. Prefer concrete examples over abstract restatement. If the learner's question can't be answered from the chapter, say so briefly and suggest what to reread.")
}

/**
 * ASK, FOR A BOOK THE READER BROUGHT IN — a novel, a classic, anything
 * [Course.imported]. Everything the course prompt sends is about a course
 * this app wrote: a topic, objectives, the learner's goal, all blank here,
 * while the one thing that identifies the book, its title, was never sent
 * at all. So this says which book it is and where in it the reader stands.
 *
 * It may lean on what the model knows of the work, its author and its
 * period — the chapter alone cannot answer "who is this character?" — and
 * that is exactly what makes the SPOILER rule necessary: the model knows
 * how the book ends, and the reader in chapter 3 does not. Hence the
 * position "chapter N of M", and the rule below.
 */
internal fun buildImportedQaUserPrompt(
    course: Course,
    chapter: PersistedChapter,
    chapterMarkdown: String,
    selection: String?,
    question: String,
): String = buildString {
    append("Book: ${course.title}")
    if (course.author.isNotBlank()) append(" by ${course.author}")
    appendLine()
    appendLine("The reader is in section ${chapter.n} of ${course.chapters.size}: ${chapter.title}")
    appendLine()
    appendLine("TEXT OF THIS SECTION")
    appendLine(chapterMarkdown)
    appendLine()
    if (!selection.isNullOrBlank()) {
        appendLine("PASSAGE THE READER HIGHLIGHTED")
        appendLine(selection.trim())
        appendLine()
    }
    appendLine("QUESTION")
    appendLine(question.trim())
    appendLine()
    appendLine(qaLanguageRule(course.language))
    appendLine(
        "Ground the answer in this section first (the highlighted passage is the focal point if given). " +
            "You may draw on what you know of this book, its author and its time. " +
            "Do not reveal anything that happens later in the book than this section, " +
            "unless the reader explicitly asks for it. " +
            "Be concise — a few short paragraphs at most, no preamble.",
    )
}

/**
 * Not the course's style preset: those are voices for WRITING a study book,
 * and "match the chapter's voice" over Dostoevsky is a pastiche nobody
 * asked for. A plain, well-read companion instead.
 */
internal const val IMPORTED_QA_SYSTEM_INSTRUCTION =
    "You are a well-read companion to someone reading a book. You answer their questions about it: " +
        "words, references, history, characters, what a passage means. " +
        "Speak plainly in your own voice; do not imitate the author's style. " +
        "Never spoil: say nothing about events after the part of the book the reader has reached, " +
        "unless they explicitly ask."
