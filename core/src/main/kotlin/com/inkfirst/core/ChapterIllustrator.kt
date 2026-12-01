package com.inkfirst.core

import kotlinx.coroutines.CancellationException

/**
 * Fills a chapter's ```figure slots with generated sketches. The companion
 * to [ChapterGenerator]: that one compiles the words, this one draws the
 * pictures. See docs/design.md §6 (phase 3).
 *
 * Two properties worth relying on:
 *
 * - **Idempotent.** Slots that already carry a `src=` are skipped, so
 *   re-running only fills what is missing. That makes it safe to retry after
 *   a flaky network, and it is how an already-written course gets pictures
 *   without regenerating a single word of its prose.
 * - **Best-effort.** One figure failing never fails the chapter. A slot with
 *   no picture keeps rendering its alt text, exactly as before this existed.
 */
class ChapterIllustrator(
    private val client: GeminiClient,
    private val model: String = DEFAULT_GEMINI_IMAGE_MODEL,
) {

    /**
     * Draws the chapter's opening picture — the one on its title page,
     * standing for the *problem* the chapter is about to solve.
     *
     * Two calls, not one: [textModel] writes the scene brief first, because
     * handing an image model a title and a list of objectives produces a
     * literal illustration of the words rather than a scene. Best-effort like
     * everything else here — no cover just means no cover.
     *
     * [chapterMarkdown] is the chapter's finished text, and passing it is what
     * keeps the picture and the first page telling the same story — see
     * [buildCoverBriefPrompt]. Optional only because a cover can be drawn
     * without the text to hand; pass it wherever it exists.
     *
     * Returns the file name written, or null if nothing was drawn.
     */
    /**
     * Draws the book's own cover — its face on the shelf and on the EPUB's
     * cover page. Saved at the book's ROOT, not in figures/, because it
     * belongs to the book rather than to any chapter.
     *
     * Returns the file name written, or null if it failed. Failing is
     * survivable by design: [CourseStore.bookCoverFile] falls back to the
     * first chapter's opening picture, which is what every book had before
     * covers existed.
     */
    suspend fun drawBookCover(
        course: Course,
        apiKey: String,
        textModel: String,
        saveImage: (fileName: String, bytes: ByteArray) -> Unit,
    ): String? {
        require(apiKey.isNotBlank()) { "apiKey must not be blank" }
        return try {
            val brief = client.generateText(
                model = textModel,
                systemInstruction =
                    "You write briefs for illustrators. You reply with the brief and nothing else.",
                userPrompt = buildBookCoverBriefPrompt(course),
                apiKey = apiKey,
            ).trim().ifBlank { course.topicPrompt }

            val image = client.generateImage(
                model = model,
                prompt = buildBookCoverPrompt(course, brief),
                // Portrait, unlike every figure — see BOOK_COVER_ASPECT_RATIO.
                aspectRatio = BOOK_COVER_ASPECT_RATIO,
                apiKey = apiKey,
            )
            val fileName = bookCoverName(image.extension)
            saveImage(fileName, image.bytes)
            fileName
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            System.err.println(
                "book cover for ${course.slug} failed: ${e::class.simpleName}: ${e.message}",
            )
            null
        }
    }

    suspend fun drawCover(
        course: Course,
        chapter: PersistedChapter,
        apiKey: String,
        textModel: String,
        saveImage: (fileName: String, bytes: ByteArray) -> Unit,
        saveBrief: (String) -> Unit = {},
        chapterMarkdown: String = "",
        /** See [drawTail]'s parameter of the same name. */
        throwOnFailure: Boolean = false,
    ): String? {
        require(apiKey.isNotBlank()) { "apiKey must not be blank" }
        return try {
            val brief = client.generateText(
                model = textModel,
                systemInstruction = "You write briefs for illustrators. You reply with the brief and nothing else.",
                userPrompt = buildCoverBriefPrompt(course, chapter, chapterMarkdown),
                apiKey = apiKey,
            ).trim().ifBlank { chapter.title }

            val image = client.generateImage(
                model = model,
                prompt = buildCoverPrompt(course, chapter, brief),
                aspectRatio = FIGURE_ASPECT_RATIO,
                apiKey = apiKey,
            )
            val fileName = chapterCoverName(chapter.slug, image.extension)
            saveImage(fileName, image.bytes)
            // Keep the brief: the closing picture is a rewrite of this exact
            // scene, and only the PNG used to survive.
            saveBrief(brief)
            fileName
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            System.err.println(
                "cover for ${chapter.slug} failed: ${e::class.simpleName}: ${e.message}",
            )
            if (throwOnFailure) throw e
            null
        }
    }

    /**
     * Draws the chapter's closing picture — the payoff to the cover.
     *
     * Deliberately NOT an independent generation. Two separate calls about
     * the same chapter produce two unrelated drawings, and the whole point is
     * that the pair rhymes: same character, same setting, same objects, only
     * the situation changed. So the cover's own brief is rewritten into an
     * "after" scene, and the cover PNG rides along as the reference image —
     * the same mechanism that keeps a course's badges one mascot.
     *
     * Needs [coverBrief]; without the original wording the model drifts to a
     * different metaphor even with the picture attached.
     *
     * Returns the file name written, or null if nothing was drawn.
     */
    suspend fun drawTail(
        course: Course,
        chapter: PersistedChapter,
        apiKey: String,
        textModel: String,
        coverBrief: String,
        coverImage: GeneratedImage?,
        saveImage: (fileName: String, bytes: ByteArray) -> Unit,
        /**
         * Rethrow a failure instead of logging it and returning null.
         *
         * A compile draws pictures on the side, and a picture that fails must
         * not fail the chapter — so by default this swallows. A reader who
         * asked for THIS picture is owed the reason: swallowed, a redraw with
         * the network down ended as if it had worked (Boox, 2026-12-01).
         */
        throwOnFailure: Boolean = false,
    ): String? {
        require(apiKey.isNotBlank()) { "apiKey must not be blank" }
        if (coverBrief.isBlank() && coverImage == null) {
            System.err.println("tail for ${chapter.slug}: no cover to pay off — skipped")
            return null
        }
        return try {
            val brief = client.generateText(
                model = textModel,
                systemInstruction = "You write briefs for illustrators. You reply with the brief and nothing else.",
                userPrompt = buildClosingBriefPrompt(course, chapter, coverBrief),
                apiKey = apiKey,
            ).trim().ifBlank { coverBrief }

            val image = client.generateImage(
                model = model,
                prompt = buildCoverPrompt(course, chapter, brief),
                aspectRatio = FIGURE_ASPECT_RATIO,
                apiKey = apiKey,
                referenceImage = coverImage,
            )
            val fileName = chapterTailName(chapter.slug, image.extension)
            saveImage(fileName, image.bytes)
            fileName
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            System.err.println(
                "tail for ${chapter.slug} failed: ${e::class.simpleName}: ${e.message}",
            )
            if (throwOnFailure) throw e
            null
        }
    }

    /**
     * Generates a picture for every pending figure slot in [markdown].
     *
     * [saveImage] receives each finished picture (file name + bytes) as it
     * arrives, so a long chapter writes pictures to disk progressively rather
     * than holding them all in memory. :core stays Android-free by never
     * touching the filesystem itself — the caller supplies the sink.
     *
     * Returns the rewritten Markdown, which the caller must persist for the
     * pictures to be found again on the next read.
     */
    suspend fun illustrate(
        course: Course,
        chapter: PersistedChapter,
        markdown: String,
        apiKey: String,
        maxFigures: Int = course.figurePolicy.maxPerChapter,
        only: Set<Int>? = null,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        saveImage: (fileName: String, bytes: ByteArray) -> Unit,
    ): IllustrateResult {
        require(apiKey.isNotBlank()) { "apiKey must not be blank" }

        val all = findFigureSlots(markdown)
        // [only] is a REDRAW: the reader named these pictures and the row
        // named the price, so neither "it already has one" nor the
        // per-chapter ceiling applies. Both of those govern what the app
        // spends on its own initiative, which this is not. A slot with no
        // brief is still skipped — there is nothing to draw from.
        val pending: List<FigureSlot>
        val skipped: Int
        if (only != null) {
            pending = all.filter { it.ordinal in only && it.brief.isNotBlank() }
            skipped = 0
        } else {
            val waiting = all.filter { it.isPending }
            // The ceiling is enforced here rather than asked for in the
            // prompt, because a prompt is a suggestion and this is money.
            // Nothing is lost by stopping: a slot with no picture keeps
            // rendering its alt text, and the reader's menu still offers to
            // draw it — so the pictures past the ceiling become a decision
            // instead of a charge.
            pending = waiting.take(maxFigures.coerceAtLeast(0))
            skipped = waiting.size - pending.size
        }
        if (pending.isEmpty()) {
            return IllustrateResult(markdown, generated = 0, failed = 0, skipped = skipped)
        }

        val srcByOrdinal = mutableMapOf<Int, String>()
        var failed = 0
        onProgress(0, pending.size)

        for ((index, slot) in pending.withIndex()) {
            try {
                val image = client.generateImage(
                    model = model,
                    prompt = buildFigurePrompt(
                        course = course,
                        chapterTitle = chapter.title,
                        brief = slot.brief,
                        context = contextAround(markdown, slot),
                        kind = slot.kind,
                    ),
                    aspectRatio = FIGURE_ASPECT_RATIO,
                    apiKey = apiKey,
                )
                val fileName = "${chapter.slug}-${slot.ordinal}.${image.extension}"
                saveImage(fileName, image.bytes)
                srcByOrdinal[slot.ordinal] = fileName
            } catch (e: CancellationException) {
                // Navigating away mid-generation. Keep whatever finished.
                throw e
            } catch (e: Exception) {
                failed++
                System.err.println(
                    "figure ${slot.ordinal} of ${chapter.slug} failed: " +
                        "${e::class.simpleName}: ${e.message}",
                )
            }
            onProgress(index + 1, pending.size)
        }

        return IllustrateResult(
            markdown = withFigureSrc(markdown, srcByOrdinal),
            generated = srcByOrdinal.size,
            failed = failed,
            skipped = skipped,
        )
    }
}

/**
 * [markdown] is the chapter text with `src=` params filled in — unchanged
 * from the input if nothing was generated.
 */
data class IllustrateResult(
    val markdown: String,
    val generated: Int,
    val failed: Int,
    /** Slots left undrawn because the chapter reached its ceiling. */
    val skipped: Int = 0,
)
