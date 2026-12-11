package com.inkfirst.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.inkfirst.app.data.ApiKeyStore
import com.inkfirst.core.ChapterIllustrator
import com.inkfirst.core.Course
import com.inkfirst.core.CourseStore
import com.inkfirst.core.KtorGeminiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * What a compile is doing, said in the one vocabulary every screen that can
 * show one shares.
 *
 * Lives here rather than in `ReaderScreen` because it is no longer the
 * reader's private business: the Contents shows it, the registry below
 * stores it, and a compile started from the commission page has no reader
 * screen at all.
 */
internal sealed interface CompileState {
    data object Idle : CompileState

    /**
     * The words are being written. [isRewrite] because the footer says this
     * out loud on a page the reader is already looking at, and "Rewriting
     * this chapter…" over a chapter being written for the FIRST time reads
     * as the app about to throw their book away. Reachable since a compile
     * can now be started from the Contents and met half-written.
     */
    data class Running(val isRewrite: Boolean = false) : CompileState

    /**
     * A picture pass in progress. [what] names which one — figures, the
     * chapter picture, the badges — because "Drawing figures… 2/4" while the
     * badges are being drawn is a lie the reader has no way to check.
     */
    data class Illustrating(
        val done: Int,
        val total: Int,
        val what: String = PictureWork.ANY,
    ) : CompileState

    /**
     * [what] names the pass that failed, for the same reason [Illustrating]
     * does: the reader's picture menu is four rows that each spend money on
     * a different thing, and a message with no owner has to be shown on all
     * of them or on none. It was shown on all of them, so pressing "Draw 3"
     * put "Drawing… 1/3" on the chapter picture and the book cover too.
     */
    data class Failed(val message: String, val what: String = PictureWork.ANY) : CompileState

    /**
     * No API key. Distinct from [Failed] because the answer is a different
     * size — [Failed] is one line in a footer, which is the right size for
     * "Gemini returned 503" and the wrong size for "here is what a key is,
     * where to get one and what it costs". This one opens the key dialog.
     */
    data object NeedsKey : CompileState
}

/**
 * The names of the picture passes, so the row that asked for one is the row
 * that hears about it.
 *
 * Matched strings rather than an enum because they are also the words the
 * reader sees — "Drawing the closing picture…" — and one list beats a
 * mapping between two. [ANY] belongs to work no single row owns: compiling
 * a chapter, which has the whole prompt to report into.
 */
internal object PictureWork {
    const val ANY = "pictures"
    const val FIGURES = "figures"
    const val CHAPTER_PICTURE = "the chapter picture"
    const val CLOSING_PICTURE = "the closing picture"
    const val BADGES = "badges"
    const val BOOK_COVER = "the book cover"
}

/**
 * The signal that something running in the background has WRITTEN to disk.
 *
 * Every screen in this app reads the course from disk once, in a
 * `LaunchedEffect` keyed on the slug, and then believes what it read. That
 * was fine while the only writer was the screen itself. It stopped being
 * fine when compiling a chapter moved to the process-wide scope: the work
 * outlives the screen that started it, so the screen that is showing when it
 * lands is frequently not the screen that asked.
 *
 * Observed as a Compose state read, so keying a `LaunchedEffect` on it is
 * enough to re-read the disk. Deliberately coarse — one counter for the
 * whole app rather than a per-file signal. The cost of a redundant
 * `course.json` parse is a millisecond; the cost of a missed one is a reader
 * staring at a page that finished minutes ago (2026-11-22).
 */
internal object BackgroundWork {
    var written by mutableStateOf(0)
        private set

    fun announce() {
        written++
    }
}

/**
 * Chapter compiles in flight, keyed by the chapter they are writing.
 *
 * WHY THIS EXISTS. `compileChapter` reported through two callbacks captured
 * from the composition that called it. The work itself already survived
 * navigation — it runs in `InkFirstApplication.longRunning` — but the
 * REPORTING did not: leave the chapter and the `onDone` that follows writes
 * `course`, `markdown` and `pictureVersion` into state objects belonging to
 * a composition that no longer exists. On 2026-11-22 that looked exactly
 * like a hang: a chapter whose text had been on disk for a minute, under a
 * prompt still saying it was being compiled, which came good the moment the
 * screen was rebuilt by a trip to the Contents and back.
 *
 * So the state moves out of the composition and into the process, where the
 * work already was. A screen asks what a chapter is doing instead of being
 * told, which means it gets the right answer whenever it asks — including
 * the first time, on a chapter whose compile it never saw start.
 */
internal object ChapterCompiles {

    private val states = mutableStateMapOf<String, CompileState>()

    private fun key(courseSlug: String, chapterN: Int) = "$courseSlug/$chapterN"

    /** What chapter [chapterN] is doing right now, or [CompileState.Idle]. */
    fun stateOf(courseSlug: String, chapterN: Int): CompileState =
        states[key(courseSlug, chapterN)] ?: CompileState.Idle

    /** Whether a compile is actually in flight — not merely remembered as failed. */
    fun isBusy(courseSlug: String, chapterN: Int): Boolean =
        when (stateOf(courseSlug, chapterN)) {
            is CompileState.Running, is CompileState.Illustrating -> true
            else -> false
        }

    /**
     * Forgets a finished state — a failure the reader has read, or a key
     * dialog they have dismissed. A state left in the map is shown again by
     * the next screen to ask, which is right for a failure nobody has seen
     * and wrong for one they have already answered.
     */
    fun clear(courseSlug: String, chapterN: Int) {
        states.remove(key(courseSlug, chapterN))
    }

    /**
     * Starts a compile, or does nothing if one is already running for this
     * chapter. The guard is the point of the registry being process-wide:
     * two screens showing the same chapter can no longer both pay for it.
     */
    fun start(
        course: Course,
        chapterN: Int,
        scope: CoroutineScope,
        store: CourseStore,
        apiKeyStore: ApiKeyStore,
        isRewrite: Boolean = false,
        rewriteFeedback: String = "",
    ) {
        if (isBusy(course.slug, chapterN)) return
        val k = key(course.slug, chapterN)
        compileChapter(
            course = course,
            chapterN = chapterN,
            scope = scope,
            store = store,
            apiKeyStore = apiKeyStore,
            onState = { states[k] = it },
            onDone = { _, _ ->
                // The state goes before the announcement: a screen woken by
                // the announcement asks what this chapter is doing, and the
                // honest answer by then is "nothing".
                states.remove(k)
                BackgroundWork.announce()
            },
            isRewrite = isRewrite,
            rewriteFeedback = rewriteFeedback,
        )
    }
}

/**
 * Draws the book's own face — its picture on the shelf and the page the
 * EPUB opens with.
 *
 * SHARED, and that is the point. It used to live inside `CourseDetailScreen`
 * on a `rememberCoroutineScope`, which is a scope that dies with the screen.
 * The Contents is also the screen you leave immediately — it is the door
 * into a chapter — so the common path was: open a new book, the cover
 * starts, tap chapter 1, the draw is cancelled mid-call. And because the
 * attempt is recorded BEFORE it is made, deliberately, so a failure cannot
 * re-spend an image call on every open, the cancelled attempt counted. The
 * book was then left with no cover and no way to ask for one: the Contents
 * row is a status line, not a control. Measured on 2026-11-22 — a book
 * whose chapter, figures, tail and badges were all on disk, and an empty
 * book root.
 *
 * So it takes the caller's scope, and the callers pass the process-wide one.
 * It speaks [CompileState] like every other picture pass, because the
 * reader's menu shows one and the Contents shows the other, and two
 * vocabularies for the same four outcomes is how a failure ends up reported
 * in one place and not the other.
 *
 * [failedLabel] is passed in because this file has no resources and the
 * sentence is the app's, not the book's.
 */
/**
 * Which books have a cover being drawn RIGHT NOW, for the whole process.
 *
 * The draw already ran in the process scope, but whether one was running
 * lived in the screen that started it — so the Contents could start the
 * automatic draw, the reader open chapter 1, and the menu there offer
 * "Draw book cover" with nothing to say one was already on its way. A tap
 * paid for a second image call, and the last to land won (code review,
 * 2026-11-30). Same shape as [ChapterCompiles]: screens ASK, and the guard
 * is in the one function that spends.
 */
internal object BookCovers {
    private val drawing = mutableStateMapOf<String, Boolean>()

    fun isDrawing(courseSlug: String): Boolean = drawing[courseSlug] == true

    internal fun begin(courseSlug: String): Boolean {
        if (isDrawing(courseSlug)) return false
        drawing[courseSlug] = true
        return true
    }

    internal fun end(courseSlug: String) {
        drawing.remove(courseSlug)
    }
}

internal fun drawBookCover(
    course: Course,
    scope: CoroutineScope,
    store: CourseStore,
    apiKeyStore: ApiKeyStore,
    failedLabel: String,
    onState: (CompileState) -> Unit = {},
) {
    val apiKey = apiKeyStore.getApiKey().orEmpty()
    if (apiKey.isBlank()) {
        onState(CompileState.NeedsKey)
        return
    }
    // Already on its way: spend nothing, and report nothing to THIS caller —
    // it would never hear the end of a draw it did not start, and a
    // "drawing" left in its state would hold every picture row disabled.
    // Screens ask [BookCovers] instead.
    if (!BookCovers.begin(course.slug)) return
    onState(CompileState.Illustrating(0, 1, PictureWork.BOOK_COVER))
    scope.launch {
        val written = try {
            KtorGeminiClient().use { client ->
                ChapterIllustrator(client, apiKeyStore.getImageModelName()).drawBookCover(
                    course = course,
                    apiKey = apiKey,
                    textModel = course.model.ifBlank { apiKeyStore.getModelName() },
                    saveImage = { name, bytes -> store.saveBookCover(course.slug, name, pictureBytesToSave(bytes, course.colourPictures)) },
                )
            }
        } catch (e: CancellationException) {
            BookCovers.end(course.slug)
            throw e
        } catch (e: Exception) {
            // ChapterIllustrator.drawBookCover already swallows its own
            // failures and answers null; this is for everything around it.
            System.err.println("book cover failed: ${e::class.simpleName}: ${e.message}")
            null
        }
        BookCovers.end(course.slug)
        onState(if (written == null) CompileState.Failed(failedLabel, PictureWork.BOOK_COVER) else CompileState.Idle)
        BackgroundWork.announce()
    }
}
