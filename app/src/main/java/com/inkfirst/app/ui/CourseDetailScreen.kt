package com.inkfirst.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.inkfirst.app.R
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkfirst.app.InkFirstApplication
import com.inkfirst.app.data.ApiKeyStore
import com.inkfirst.app.data.rememberCourseStore
import com.inkfirst.core.Annotation
import com.inkfirst.core.Bookmark
import com.inkfirst.core.ChapterStatus
import com.inkfirst.core.figurePolicy
import com.inkfirst.core.Course
import com.inkfirst.core.UiLabels
import com.inkfirst.core.currentChapter
import com.inkfirst.core.PersistedChapter
import com.inkfirst.core.QaTranscript
import com.inkfirst.core.ReaderNotes
import com.inkfirst.core.courseDaySchedule
import com.inkfirst.core.totalCourseDays

// internal, not private: buildTocBlocks below is a pure function over a
// Course and is unit-tested. Everything that draws these stays private.
internal sealed interface TocBlock {
    data class BookTitle(val title: String, val subtitle: String) : TocBlock
    data class SectionHeader(val text: String) : TocBlock
    data class ChapterEntry(
        val chapter: PersistedChapter,
        val isCurrent: Boolean,
        val hasNotes: Boolean,
        // "Day 3" / "Day 5–6" — derived from courseDaySchedule.
        val dayLabel: String,
        /**
         * A compile is in flight for this chapter right now.
         *
         * It outranks [chapter] status, because the status on disk is still
         * PENDING for the two minutes it takes to write the words — and a
         * row saying "not written yet" about a chapter being written at that
         * moment is how a reader comes to tap it a second time.
         */
        val isCompiling: Boolean = false,
    ) : TocBlock
    data class BookmarkEntry(val bookmark: Bookmark, val chapterTitle: String) : TocBlock
    data class NoteEntry(val annotation: Annotation, val chapterLabel: String) : TocBlock

    /**
     * A passage the reader asked the AI about.
     *
     * Its own block rather than a [NoteEntry] with a different glyph, because
     * the two are different acts and they arrive at very different rates: a
     * question is one gesture, a note is typed on an e-ink keyboard. Merged
     * into one list the notes drown, and the notes are the scarcer thing.
     *
     * [question] is the text of what was asked, which does NOT live on the
     * annotation — the annotation is only the mark that puts a ? in the
     * margin. It comes from the chapter's Q&A transcript, matched by passage,
     * and is null when the passage was marked and no question ever typed.
     */
    data class QuestionEntry(
        val annotation: Annotation,
        val chapterLabel: String,
        val question: String?,
    ) : TocBlock

    /**
     * The way into `reader.md` — what the book has noticed about this reader.
     *
     * Shown whether or not anything has been recorded yet, unlike the
     * bookmark ribbon's appear-only-when-set rule. That rule is for an
     * INDICATOR of state; this is a door, and a door that is invisible until
     * the book has already formed opinions and fed them forward once is the
     * wrong way round.
     */
    data class ReaderNotesEntry(val count: Int) : TocBlock

    /** The way into whole-book search. */
    data object SearchEntry : TocBlock

    /**
     * The way out — this book as an EPUB anyone can open.
     *
     * Here rather than in Settings because export is per BOOK, where backup
     * is per device, and this screen is the book's front matter. It sits with
     * Search and "How the reading has gone": the three things you do TO a
     * book rather than inside a chapter of it.
     */
    data object ExportEntry : TocBlock

    /**
     * The book's own face — the picture the Library shows and the EPUB opens
     * with. Book-level, so it belongs here with Search, Export and the rest
     * rather than in a chapter's menu, which is where every other picture is
     * drawn from.
     *
     * [status] carries progress and failure, the way figureStatus does in the
     * reader: a draw that says nothing is a draw that looks broken.
     */
    data class CoverEntry(val hasOwnCover: Boolean, val status: String? = null) : TocBlock
}

@Composable
fun CourseDetailScreen(
    slug: String,
    currentChapterSlug: String? = null,
    onBack: () -> Unit,
    onOpenReaderNotes: () -> Unit,
    onSearch: () -> Unit,
    onExport: () -> Unit,
    onReadChapter: (chapterSlug: String, blockIndex: Int, charOffset: Int) -> Unit,
) {
    // The Contents is book chrome, so it wears the book's accent like the
    // reader does — see [LocalAccent].
    val accent = rememberBookAccent(rememberCourseStore(), slug)
    CompositionLocalProvider(LocalAccent provides accent) {
        CourseDetailContent(
            slug, currentChapterSlug, onBack, onOpenReaderNotes, onSearch, onExport, onReadChapter,
        )
    }
}

@Composable
private fun CourseDetailContent(
    slug: String,
    currentChapterSlug: String?,
    onBack: () -> Unit,
    onOpenReaderNotes: () -> Unit,
    onSearch: () -> Unit,
    onExport: () -> Unit,
    onReadChapter: (chapterSlug: String, blockIndex: Int, charOffset: Int) -> Unit,
) {
    val context = LocalContext.current
    val courseStore = rememberCourseStore()
    var course by remember { mutableStateOf<Course?>(null) }
    // Re-read when background work writes: a chapter compiled from here, or
    // from the reader, or started on the commission page before this screen
    // existed, changes a chapter's status and its figures on disk. Nothing
    // used to notice until the screen was rebuilt by hand.
    LaunchedEffect(slug, BackgroundWork.written) { course = courseStore.load(slug) }

    // Which chapters are being written RIGHT NOW. Asked of the process
    // rather than remembered here, so a compile this screen never saw start
    // still shows up on its row.
    val compilingChapters = course?.chapters.orEmpty()
        .filter { ChapterCompiles.isBusy(slug, it.n) }
        .map { it.n }
        .toSet()

    // This screen is the book's front matter, so it speaks the book's
    // language. [buildTocBlocks] is handed the same words rather than
    // reaching for them itself: it is a pure function over a course and
    // stays one.
    // Bumped when a translation lands, so the labels below are re-read.
    var labelsVersion by remember { mutableStateOf(0) }
    val labels = remember(course?.language, labelsVersion) {
        course?.language?.let { courseStore.readLabels(it) } ?: UiLabels.ENGLISH
    }

    // A book whose language has never been translated gets its chrome
    // translated when it is opened. That covers every book made before this
    // existed, which is the only way the Russian book already on the device
    // would ever get Russian furniture.
    val apiKeyStore = remember { ApiKeyStore(context) }
    LaunchedEffect(course?.language) {
        if (ensureLabels(courseStore, apiKeyStore, course?.language)) labelsVersion++
    }

    // THE BOOK'S OWN COVER. The status line is what the row shows while it
    // is working or after it failed, because a draw that says nothing is a
    // draw that looks broken — the same lesson the reader's picture rows
    // learned. Re-reading the disk once one lands is [BackgroundWork]'s job
    // now, along with every other write that happens off-screen.
    // THE PROCESS'S SCOPE, NOT THIS SCREEN'S. It was `rememberCoroutineScope`
    // until 2026-11-22, and the Contents is the screen you leave immediately
    // — it is the door into a chapter — so the usual thing that happened to
    // a new book's cover was: it started here, the reader tapped chapter 1,
    // and the call died with the composition. The attempt had already been
    // recorded. See [drawBookCover].
    val coverScope = (context.applicationContext as InkFirstApplication).longRunning
    var coverStatus by remember { mutableStateOf<String?>(null) }
    val drawingCoverLabel = stringResource(R.string.drawing_the_cover)
    val drawCover: () -> Unit = {
        val c = course
        // Silent when there is no key. This is not something the reader
        // pressed, so it has nothing to report to them — a book made without
        // a key simply keeps the fallback face.
        if (c != null) {
            drawBookCover(
                course = c,
                scope = coverScope,
                store = courseStore,
                apiKeyStore = apiKeyStore,
                failedLabel = context.getString(R.string.could_not_draw_the_cover),
                onState = { state ->
                    coverStatus = when (state) {
                        is CompileState.Illustrating ->
                            context.getString(R.string.drawing_the_cover)
                        is CompileState.Failed -> state.message
                        // NeedsKey says nothing HERE. Nobody pressed this —
                        // a book made without a key simply keeps the
                        // fallback face, and a row complaining about it
                        // would be the app nagging about a decision already
                        // taken. The reader's menu, where the same draw IS
                        // something you pressed, opens the key dialog.
                        else -> null
                    }
                },
            )
        }
    }

    // THE COVER DRAWS ITSELF, once, the first time a book without one is
    // opened — it used to be a row on this screen that the reader had to find
    // and press, which meant the common state of a new book was the FALLBACK
    // face: its first chapter's opening picture, shouting that chapter's joke
    // across the shelf under a different book's name. Invisible at a 44 dp
    // thumbnail; the loudest thing on the screen now the shelf draws covers
    // properly.
    //
    // It obeys the FIGURE POLICY, which is the whole point of those labels:
    // "On request" promises nothing is drawn until you ask, and "None"
    // promises nothing is drawn at all. Automatic policies pay for the cover
    // in the estimate on the commission page — see [bookPictureEstimate].
    //
    // Once per book per session, tracked in [coverAttempts]: a failure that
    // retried on every open would spend an image call each time, and the
    // whole point of a price in this app is that it is asked for.
    LaunchedEffect(course?.slug, BackgroundWork.written) {
        val c = course ?: return@LaunchedEffect
        if (!c.figurePolicy.automatic) return@LaunchedEffect
        if (courseStore.bookOwnCoverExists(c.slug)) return@LaunchedEffect
        if (!coverAttempts.add(c.slug)) return@LaunchedEffect
        drawCover()
    }

    // In-place remove that also updates local state so the TOC re-renders
    // without a full course reload. The store still owns the disk write.
    val onDeleteAnnotation: (Annotation) -> Unit = { a ->
        val c = course
        if (c != null) {
            val updated = courseStore.removeAnnotation(c.slug, a.chapterSlug, a.quote, a.created)
            if (updated != null) course = updated
        }
    }

    // Resolved up here, not beside the Contents below, because the thumb
    // index in the top bar reads them too. stringResource is @Composable,
    // and buildTocBlocks is pure, so the words are handed in.
    val tocWords = TocWords(
        contents = stringResource(R.string.contents_heading),
        notes = stringResource(R.string.notes),
        questions = stringResource(R.string.questions),
        bookmarks = stringResource(R.string.bookmarks),
        search = stringResource(R.string.search),
        export = stringResource(R.string.export),
        beingWritten = stringResource(R.string.being_written),
        summary = { ch, mins, days ->
            context.getString(R.string.course_summary, ch, mins, days)
        },
        chapterCount = { ch -> context.getString(R.string.n_chapters, ch) },
    )
    // A thumb-index tap that has to turn the Contents' page. Search and
    // Export open directly; Notes, Questions and Bookmarks are pages of the
    // Contents, and the page index lives in [PagedContents], so the request
    // is handed down and cleared once it has been honoured.
    var jumpRequest by remember { mutableStateOf<JumpTarget?>(null) }

    CompositionLocalProvider(LocalLabels provides labels) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Paper),
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
            ) {
                // Same idea as the Reader's "≡ Contents" — label the destination
                // instead of the direction. Popping back from Contents lands on
                // the Library shelf.
                TextButton(onClick = onBack) { Text("≡ " + stringResource(R.string.library), color = LocalAccent.current) }
                course?.let { book ->
                    JumpIndexBar(
                        items = remember(book, tocWords) { jumpItems(book, tocWords) },
                        onJump = { target ->
                            when (target) {
                                JumpTarget.SEARCH -> onSearch()
                                JumpTarget.EXPORT -> onExport()
                                else -> jumpRequest = target
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            val c = course
            if (c == null) {
                Text(
                    "Course not found: $slug",
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 12.dp),
                )
                return@Column
            }

            // Arriving from the Reader, the chapter we came from wins — it is
            // the most precise answer there is. Arriving from the Library,
            // the BOOK says where it is up to.
            //
            // That fallback used to read `last_read.json`, which is one
            // pointer for the whole library: it could only be right about the
            // most recently opened book, so every other book's Contents showed
            // no marker at all even though its own course.json knew.
            val effectiveCurrentSlug = currentChapterSlug ?: c.currentChapter?.slug
            val readerNoteCount = remember(c) {
                ReaderNotes.parse(courseStore.readReaderNotes(c.slug)).sumOf {
                    it.observations.size
                }
            }
            // What a question ASKED is lives in the chapter's own Q&A file,
            // keyed by the passage — the annotation carries only the mark.
            // Read it for the chapters that actually hold one, so a book with
            // no questions in it opens no files.
            val questionsByChapter = remember(c) {
                c.annotations.asSequence()
                    .filter { it.kind == "ask" }
                    .map { it.chapterSlug }
                    .distinct()
                    .associateWith { chapterSlug ->
                        QaTranscript.parse(courseStore.readQa(c.slug, chapterSlug))
                            .mapNotNull { asked ->
                                val passage = asked.passage?.trim()
                                if (passage.isNullOrEmpty()) null else passage to asked.question
                            }
                            // Asked twice about one passage: the later
                            // question wins, which is the one they are
                            // likelier to be looking for.
                            .toMap()
                    }
            }
            val tocBlocks = remember(
                c, effectiveCurrentSlug, readerNoteCount, questionsByChapter, labels, tocWords,
                coverStatus, compilingChapters, BackgroundWork.written, BookCovers.isDrawing(slug),
            ) {
                buildTocBlocks(
                    c, effectiveCurrentSlug, readerNoteCount, questionsByChapter, labels, tocWords,
                    hasOwnCover = courseStore.bookOwnCoverExists(slug),
                    // A draw in flight is reported whoever started it.
                    coverStatus = if (BookCovers.isDrawing(slug)) drawingCoverLabel else coverStatus,
                    compiling = compilingChapters,
                )
            }

            PagedContents(
                blocks = tocBlocks,
                onChapterTap = { chapter ->
                    // Every chapter resumes where it was left, finished ones
                    // included. Sending a DONE chapter to the top threw away
                    // a position the reader might still want — reaching the
                    // last page is what marks a chapter DONE, so the rule
                    // punished exactly the chapters that had been read — and
                    // opening it then overwrote the saved anchor with 0.
                    val startIndex = chapter.lastBlockIndex.coerceAtLeast(0)
                    val startOffset = if (chapter.lastBlockIndex < 0) 0 else chapter.lastCharOffset
                    onReadChapter(chapter.slug, startIndex, startOffset)
                },
                onBookmarkTap = { bookmark -> onReadChapter(bookmark.chapterSlug, bookmark.blockIndex, bookmark.charOffset) },
                onNoteTap = { note -> onReadChapter(note.chapterSlug, note.blockIndex, 0) },
                onNoteDelete = onDeleteAnnotation,
                onReaderNotesTap = onOpenReaderNotes,
                onSearchTap = onSearch,
                onExportTap = onExport,
                jumpRequest = jumpRequest,
                onJumpDone = { jumpRequest = null },
            )
        }
    }
    }
}

/**
 * The app's words for the contents screen's own headings.
 *
 * [buildTocBlocks] is pure and unit-tested, so it cannot read resources
 * itself. The screen fills this in from `R.string`; the defaults are the
 * English the tests assert against.
 */
internal data class TocWords(
    val contents: String = "Contents",
    val notes: String = "Notes",
    val questions: String = "Questions",
    val bookmarks: String = "Bookmarks",
    /** The thumb index's last two words — see [jumpItems]. */
    val search: String = "Search",
    val export: String = "Export",
    /** Sits where the day label sits, on a chapter being compiled. */
    val beingWritten: String = "writing…",
    val summary: (chapters: Int, minutes: Int, days: Int) -> String =
        { c, m, d -> "$c chapters · $m min/day · ~$d days" },
    /** An imported book's subtitle: it has no pace to state. */
    val chapterCount: (chapters: Int) -> String = { c -> "$c chapters" },
)

internal fun buildTocBlocks(
    course: Course,
    currentChapterSlug: String?,
    readerNoteCount: Int,
    questionsByChapter: Map<String, Map<String, String>> = emptyMap(),
    /**
     * The BOOK's words — only the schedule label, which is part of the chapter
     * byline and travels into the EPUB. See [LocalLabels].
     */
    labels: UiLabels = UiLabels.ENGLISH,
    /**
     * The APP's words for the screen's own headings.
     *
     * Passed in rather than read from resources because this function is pure
     * and unit-tested; `stringResource` is @Composable and would make it
     * neither. English defaults keep the tests reading as prose.
     */
    words: TocWords = TocWords(),
    /** Whether the book has a cover of its own — see [TocBlock.CoverEntry]. */
    hasOwnCover: Boolean = false,
    /** Progress or failure from a cover draw in flight, or null. */
    coverStatus: String? = null,
    /**
     * Chapter numbers being compiled right now — see
     * [TocBlock.ChapterEntry.isCompiling].
     *
     * Threaded through this pure function rather than overridden at render
     * time, because the Contents has its own paginator and it measures the
     * blocks this function returns. A subtitle swapped in the renderer and
     * not here is a row the paginator sized for different words, which is
     * the defect that sliced the Cover row on 2026-11-11.
     */
    compiling: Set<Int> = emptySet(),
): List<TocBlock> {
    val blocks = mutableListOf<TocBlock>()
    val totalDays = totalCourseDays(course)
    blocks += TocBlock.BookTitle(
        title = course.title,
        // An imported book was never paced: "30 min/day · ~51 days" would
        // be a schedule nobody set. Decided HERE, not in the renderer —
        // the Contents' paginator measures this string.
        subtitle = if (course.imported) words.chapterCount(course.chapters.size)
        else words.summary(course.chapters.size, course.dailyMinutes, totalDays),
    )
    blocks += TocBlock.SectionHeader(words.contents)
    val chaptersWithNotes = course.annotations.map { it.chapterSlug }.toSet()
    val schedule = courseDaySchedule(course).associateBy { it.chapterN }
    course.chapters.forEach { chapter ->
        // "You are here" — a single chapter, the one we came from in the
        // Reader (currentChapterSlug) or the last-opened one (fallback
        // computed by the caller). READING status is no longer enough on
        // its own; multiple chapters can be READING at once and we'd bold
        // all of them.
        val isCurrent = currentChapterSlug != null && chapter.slug == currentChapterSlug
        blocks += TocBlock.ChapterEntry(
            chapter = chapter,
            isCurrent = isCurrent,
            hasNotes = chapter.slug in chaptersWithNotes,
            // THE STATUS TAKES THE DAY SLOT rather than adding one of its
            // own. The estimate measures this label's width to work out how
            // much is left for the title, so a second label — or a longer
            // one appended — narrows the title column and the row grows. One
            // short word in the slot that already exists keeps the width
            // within a few pixels of "Day 5–6", and whatever it is, the
            // paginator measures the same string the page draws.
            dayLabel = when {
                chapter.n in compiling -> words.beingWritten
                // No pace, so no "Day 5": see the subtitle above.
                course.imported -> ""
                else -> schedule[chapter.n]?.labelIn(labels).orEmpty()
            },
            isCompiling = chapter.n in compiling,
        )
    }
    // Group by chapter order; within a chapter, by when it was made. `at` is
    // to the second and `created` only to the day, so pre-timestamp entries
    // fall back to the date and keep their persisted order (sortedWith is
    // stable) — which is the order they were added in anyway.
    val chapterOrder = course.chapters.mapIndexed { i, ch -> ch.slug to i }.toMap()
    fun inReadingOrder(list: List<Annotation>) = list.sortedWith(
        compareBy(
            { chapterOrder[it.chapterSlug] ?: Int.MAX_VALUE },
            { it.at.ifBlank { it.created } },
        ),
    )
    fun chapterLabel(a: Annotation): String =
        course.chapters.firstOrNull { it.slug == a.chapterSlug }
            ?.let { "Ch ${it.n}" } ?: a.chapterSlug

    // Notes first: they are the scarce ones, and they are the reader's own
    // words rather than a passage they pointed at.
    val notes = inReadingOrder(course.annotations.filter { it.kind != "ask" })
    if (notes.isNotEmpty()) {
        blocks += TocBlock.SectionHeader(words.notes)
        notes.forEach { blocks += TocBlock.NoteEntry(it, chapterLabel(it)) }
    }
    val questions = inReadingOrder(course.annotations.filter { it.kind == "ask" })
    if (questions.isNotEmpty()) {
        blocks += TocBlock.SectionHeader(words.questions)
        questions.forEach { a ->
            blocks += TocBlock.QuestionEntry(
                annotation = a,
                chapterLabel = chapterLabel(a),
                question = questionsByChapter[a.chapterSlug]?.get(a.quote.trim()),
            )
        }
    }
    if (course.bookmarks.isNotEmpty()) {
        blocks += TocBlock.SectionHeader(words.bookmarks)
        course.bookmarks.forEach { bm ->
            val title = course.chapters.firstOrNull { it.slug == bm.chapterSlug }?.let {
                "Ch ${it.n}: ${it.title}"
            } ?: bm.chapterSlug
            blocks += TocBlock.BookmarkEntry(bm, title)
        }
    }
    // BACK MATTER. These three used to sit directly under the title, above
    // the contents — which meant that opening a book on a short screen showed
    // no chapters at all: the whole first page was the title, Search, the
    // reading record and Export, and the word "Contents" arrived at the very
    // bottom with nothing under it. You had to turn a page to read the book.
    //
    // The grouping was right and the placement inverted it. This screen calls
    // itself the book's front matter, and in a book the front matter is the
    // title page and then the CONTENTS; the apparatus — index, colophon —
    // goes at the back. So the rule is: everything that points INTO the book
    // first (chapters, then the reader's own notes, questions and bookmarks),
    // and everything you do TO the book last.
    //
    // Nothing becomes unreachable and Search loses least of all: it is also
    // in the reader's own menu, under "Go to", which is where you actually
    // want it — mid-paragraph, thinking "where did it say that".
    blocks += TocBlock.SearchEntry
    // The reading record exists to feed the NEXT chapter's writing; an
    // imported book has none to write.
    if (!course.imported) blocks += TocBlock.ReaderNotesEntry(readerNoteCount)
    // Only while it has something to SAY. The cover draws itself now, so a
    // permanent row offering to do it is a control for a thing that already
    // happened; what is left worth printing is "drawing it" and "it failed".
    if (coverStatus != null) blocks += TocBlock.CoverEntry(hasOwnCover, coverStatus)
    blocks += TocBlock.ExportEntry
    return blocks
}

/**
 * Books whose cover has already been attempted this session.
 *
 * Process-scoped on purpose: a failure should not re-spend an image call on
 * every open, but relaunching the app is a fair second try.
 */
private val coverAttempts = mutableSetOf<String>()

private val TocEdgeTapWidth = 44.dp

@Composable
private fun PagedContents(
    blocks: List<TocBlock>,
    onChapterTap: (PersistedChapter) -> Unit,
    onBookmarkTap: (Bookmark) -> Unit,
    onNoteTap: (Annotation) -> Unit,
    onNoteDelete: (Annotation) -> Unit,
    onReaderNotesTap: () -> Unit,
    onSearchTap: () -> Unit,
    onExportTap: () -> Unit,
    jumpRequest: JumpTarget? = null,
    onJumpDone: () -> Unit = {},
) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    // Every row on this screen draws with Text(fontSize = …), which MERGES
    // onto this ambient style — Material's, with a 24sp line height and
    // 0.5sp letter spacing. The estimate measures against the same base, or
    // it predicts rows shorter than the ones drawn (see estimateTocBlockHeight).
    val baseStyle = LocalTextStyle.current

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val availableHeightPx = with(density) { (maxHeight - 32.dp).toPx().toInt() }
        val contentWidthPx = with(density) {
            (maxWidth - TocEdgeTapWidth * 2).toPx().toInt().coerceAtLeast(1)
        }

        val pages = remember(blocks, availableHeightPx, contentWidthPx, baseStyle) {
            paginateToc(blocks, contentWidthPx, availableHeightPx, density, measurer, baseStyle)
        }
        // Preserve pageIndex across content changes (e.g. deleting a note),
        // AND across leaving the screen. Only clamp if the current page no
        // longer exists — otherwise stay put.
        //
        // rememberSaveable, not remember: opening Export or the reading
        // record takes this composable out of composition, and a plain
        // remember dies with it. Reported as "back from export goes to the
        // first TOC page, not the page where export opened". The navigation
        // entry survives the trip; only saveable state rides along with it.
        var pageIndex by rememberSaveable { mutableStateOf(0) }
        LaunchedEffect(pages.size) {
            if (pageIndex >= pages.size) pageIndex = (pages.size - 1).coerceAtLeast(0)
        }
        // Open where the reader actually is. Every route into a book lands
        // here — the Library row has no "continue reading" of its own — so
        // starting at page 1 meant resuming a book you were four chapters
        // into cost three actions: turn a page, find the chapter, tap it.
        //
        // ONCE, and only once: `pages` is rebuilt whenever the content or the
        // measurements change, and re-jumping then would drag the reader back
        // here every time they deleted a note or the font changed. That is the
        // same rule the clamp above follows — stay put unless you cannot.
        //
        // A book with nothing read has no current chapter, so this finds
        // nothing and leaves it on the title page, which is the right opening
        // for a book you have not started.
        //
        // Saveable for the same reason as pageIndex, and it is the half that
        // actually bit: restoring the page is useless if this flag resets,
        // because the jump then re-runs on the way back and overrides it.
        // Going back from Export landed on the current chapter's page rather
        // than the page you left, which looks like the page was not restored
        // at all.
        var openedAtCurrent by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(pages) {
            if (openedAtCurrent || availableHeightPx <= 0) return@LaunchedEffect
            openedAtCurrent = true
            val target = pages.indexOfFirst { page ->
                page.any { it is TocBlock.ChapterEntry && it.isCurrent }
            }
            if (target > 0) pageIndex = target
        }
        // The thumb index asked for a section. Read off the pages as they
        // are laid out NOW, so the jump can never disagree with what is drawn.
        LaunchedEffect(jumpRequest, pages) {
            val target = jumpRequest ?: return@LaunchedEffect
            val page = pageOf(target, pages)
            if (page >= 0) pageIndex = page
            onJumpDone()
        }
        val hasPrev = pageIndex > 0
        val hasNext = pageIndex < pages.size - 1
        val interaction = remember { MutableInteractionSource() }
        // Boox side buttons fire VolumeUp/VolumeDown; page TOC same as Reader.
        val focusRequester = remember { FocusRequester() }
        LaunchedEffect(Unit) { focusRequester.requestFocus() }
        // Claimed at the Activity's door too, for the same reason the reader
        // does it: a Compose key handler needs focus, and the rows on this
        // page are all clickable and can take it. See [PageKeys].
        val turnToc = rememberUpdatedState<(Boolean) -> Unit> { forward ->
            if (forward) { if (hasNext) pageIndex++ } else { if (hasPrev) pageIndex-- }
        }
        DisposableEffect(Unit) {
            val release = PageKeys.register { forward -> turnToc.value(forward) }
            onDispose(release)
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(focusRequester)
                .focusable()
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (event.key) {
                        Key.VolumeUp, Key.PageUp, Key.DirectionUp -> {
                            if (hasPrev) { pageIndex--; true } else false
                        }
                        Key.VolumeDown, Key.PageDown, Key.DirectionDown -> {
                            if (hasNext) { pageIndex++; true } else false
                        }
                        else -> false
                    }
                },
        ) {
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .width(TocEdgeTapWidth)
                        .fillMaxHeight()
                        .clickable(
                            enabled = hasPrev,
                            interactionSource = interaction,
                            indication = null,
                        ) { pageIndex-- },
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        // Swipe support in the middle content area — matches the
                        // reader's horizontal-drag-to-turn. Consumed-check keeps
                        // row taps (chapter/bookmark) working unimpeded.
                        .pointerInput(pageIndex, pages.size) {
                            val threshold = 60.dp.toPx()
                            val startPx = 10.dp.toPx()
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                var dx = 0f
                                var isDrag = false
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull() ?: break
                                    if (!ch.pressed) {
                                        if (isDrag && !ch.isConsumed) {
                                            if (dx <= -threshold && hasNext) pageIndex++
                                            else if (dx >= threshold && hasPrev) pageIndex--
                                        }
                                        break
                                    }
                                    dx += ch.positionChange().x
                                    if (!isDrag && kotlin.math.abs(dx) > startPx) isDrag = true
                                }
                            }
                        },
                ) {
                    pages.getOrNull(pageIndex)?.forEach { block ->
                        RenderTocBlock(
                            block = block,
                            onChapterTap = onChapterTap,
                            onBookmarkTap = onBookmarkTap,
                            onNoteTap = onNoteTap,
                            onNoteDelete = onNoteDelete,
                            onReaderNotesTap = onReaderNotesTap,
                            onSearchTap = onSearchTap,
                            onExportTap = onExportTap,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .width(TocEdgeTapWidth)
                        .fillMaxHeight()
                        .clickable(
                            enabled = hasNext,
                            interactionSource = interaction,
                            indication = null,
                        ) { pageIndex++ },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (pages.size <= 1) ""
                    else stringResource(R.string.page_n_of_total, pageIndex + 1, pages.size),
                    style = MaterialTheme.typography.bodySmall.copy(color = Muted),
                    // The way back to the title page from anywhere: the
                    // Contents opens at the current chapter, often many
                    // pages in. Away from page 1 only — on it there is
                    // nowhere to go.
                    modifier = Modifier
                        .weight(1f)
                        .then(
                            if (pageIndex > 0) Modifier.clickable { pageIndex = 0 } else Modifier,
                        ),
                )
                Text(
                    text = if (pages.size > 1) stringResource(R.string.tap_edges_to_turn) else "",
                    style = MaterialTheme.typography.bodySmall.copy(color = Muted),
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

@Composable
private fun RenderTocBlock(
    block: TocBlock,
    onChapterTap: (PersistedChapter) -> Unit,
    onBookmarkTap: (Bookmark) -> Unit,
    onNoteTap: (Annotation) -> Unit,
    onNoteDelete: (Annotation) -> Unit,
    onReaderNotesTap: () -> Unit,
    onSearchTap: () -> Unit,
    onExportTap: () -> Unit,
) {
    when (block) {
        is TocBlock.BookTitle -> BookTitleBlock(block)
        is TocBlock.SectionHeader -> SectionHeaderBlock(block)
        is TocBlock.ChapterEntry -> ChapterEntryBlock(block, onChapterTap)
        is TocBlock.BookmarkEntry -> BookmarkEntryBlock(block, onBookmarkTap)
        is TocBlock.NoteEntry -> NoteEntryBlock(block, onNoteTap, onNoteDelete)
        is TocBlock.QuestionEntry -> QuestionEntryBlock(block, onNoteTap, onNoteDelete)
        is TocBlock.ReaderNotesEntry -> ReaderNotesEntryBlock(block, onReaderNotesTap)
        is TocBlock.SearchEntry -> SearchEntryBlock(onSearchTap)
        is TocBlock.ExportEntry -> ExportEntryBlock(onExportTap)
        is TocBlock.CoverEntry -> CoverEntryBlock(block)
    }
}

/**
 * Not a control any more — a status line. The row exists only while a cover
 * is being drawn or has just failed, so [TocBlock.CoverEntry.status] is
 * always the thing worth printing.
 */
@Composable
private fun CoverEntryBlock(block: TocBlock.CoverEntry) {
    EntryRow(
        title = stringResource(R.string.cover),
        subtitle = block.status.orEmpty(),
        onTap = null,
    )
}

@Composable
private fun ExportEntryBlock(onTap: () -> Unit) {
    EntryRow(
        title = stringResource(R.string.export_this_book),
        subtitle = stringResource(R.string.an_epub_for_any_e_reader),
        onTap = onTap,
    )
}

/**
 * The shared shape of the three doors at the top of the Contents. They were
 * three copies of the same Row until Export would have made a fourth.
 */
@Composable
private fun EntryRow(title: String, subtitle: String, onTap: (() -> Unit)? = null) {
    // A null [onTap] makes this a STATUS line rather than a control, and the
    // chevron goes with it: "\u203a" promises somewhere to go, and a row
    // reporting "Drawing the cover..." has nowhere.
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onTap != null) Modifier.clickable { onTap() } else Modifier)
            .padding(vertical = 10.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, fontFamily = FontFamily.Serif, fontSize = 16.sp, color = Ink)
            Text(
                text = subtitle,
                fontFamily = FontFamily.Serif,
                fontStyle = FontStyle.Italic,
                fontSize = 12.sp,
                color = Muted,
            )
        }
        if (onTap != null) {
            Text(text = "\u203a", fontFamily = FontFamily.Serif, fontSize = 18.sp, color = Muted)
        }
    }
}

@Composable
private fun SearchEntryBlock(onTap: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onTap() }
            .padding(vertical = 10.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.search_this_book),
                fontFamily = FontFamily.Serif,
                fontSize = 16.sp,
                color = Ink,
            )
            Text(
                text = stringResource(R.string.chapters_notes_and_questions),
                fontFamily = FontFamily.Serif,
                fontStyle = FontStyle.Italic,
                fontSize = 12.sp,
                color = Muted,
            )
        }
        Text(text = "›", fontFamily = FontFamily.Serif, fontSize = 18.sp, color = Muted)
    }
}

@Composable
private fun ReaderNotesEntryBlock(entry: TocBlock.ReaderNotesEntry, onTap: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onTap() }
            .padding(vertical = 10.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.how_the_reading_has_gone),
                fontFamily = FontFamily.Serif,
                fontSize = 16.sp,
                color = Ink,
            )
            Text(
                text = when (entry.count) {
                    0 -> stringResource(R.string.nothing_recorded_yet)
                    1 -> "1 observation · feeds the next chapter"
                    else -> "${entry.count} observations · feed the next chapter"
                },
                fontFamily = FontFamily.Serif,
                fontStyle = FontStyle.Italic,
                fontSize = 12.sp,
                color = Muted,
            )
        }
        Text(text = "›", fontFamily = FontFamily.Serif, fontSize = 18.sp, color = Muted)
    }
}

@Composable
private fun BookTitleBlock(b: TocBlock.BookTitle) {
    Spacer(Modifier.height(16.dp))
    Text(
        text = b.title,
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        color = LocalAccent.current,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        text = b.subtitle,
        fontFamily = FontFamily.Serif,
        fontStyle = FontStyle.Italic,
        fontSize = 13.sp,
        color = Muted,
    )
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun SectionHeaderBlock(b: TocBlock.SectionHeader) {
    Spacer(Modifier.height(12.dp))
    Text(
        text = b.text.uppercase(),
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 12.sp,
        color = Muted,
    )
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun ChapterEntryBlock(entry: TocBlock.ChapterEntry, onTap: (PersistedChapter) -> Unit) {
    val chapter = entry.chapter
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onTap(chapter) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = if (entry.isCurrent) "▸" else " ",
            fontFamily = FontFamily.Serif,
            fontSize = 16.sp,
            color = LocalAccent.current,
            modifier = Modifier.padding(end = 8.dp, top = 2.dp),
        )
        Text(
            text = "${chapter.n}. ${chapter.title}",
            fontFamily = FontFamily.Serif,
            fontWeight = if (entry.isCurrent) FontWeight.Bold else FontWeight.Normal,
            fontSize = 16.sp,
            lineHeight = 22.sp,
            color = Ink,
            modifier = Modifier.weight(1f),
        )
        if (entry.dayLabel.isNotEmpty()) {
            Text(
                text = entry.dayLabel,
                fontFamily = FontFamily.Serif,
                fontStyle = FontStyle.Italic,
                fontSize = 12.sp,
                color = Muted,
                modifier = Modifier.padding(start = 8.dp, top = 4.dp),
            )
        }
        // At-a-glance marker for chapters that carry annotations. Renders
        // dim when absent so the row width stays constant (no reflow when a
        // note is added/removed elsewhere).
        Text(
            text = if (entry.hasNotes) "✎" else " ",
            fontFamily = FontFamily.Serif,
            fontSize = 14.sp,
            color = if (entry.hasNotes) Ink else Color.Transparent,
            modifier = Modifier.padding(start = 8.dp, top = 2.dp),
        )
    }
}

/**
 * What a mark row PRINTS — glyph, capped quote, capped body, chapter.
 *
 * One place, read by the renderer and by the height estimate, because the two
 * disagreeing is how the Cover row came to be sliced in half by the page foot:
 * the estimate budgeted two lines for this row while the renderer wrapped an
 * 80-character quote across four of them. The caps are characters and the
 * column is pixels, so no constant can relate them — the only honest answer is
 * to measure the same string the renderer is handed. (2026-11-11)
 */
internal data class MarkRowText(
    val glyph: String,
    val quote: String,
    val body: String,
    val bodyIsPlaceholder: Boolean,
    val chapterLabel: String,
)

/** Caps a preview, keeping the ellipsis inside the budget. */
private fun capped(text: String, max: Int): String =
    if (text.length > max) text.take(max - 3) + "…" else text

private const val MARK_QUOTE_CHARS = 80
private const val MARK_BODY_CHARS = 100

internal fun markRowText(block: TocBlock): MarkRowText? = when (block) {
    is TocBlock.NoteEntry -> MarkRowText(
        // The same glyph the margin draws for a note, so the index and the
        // page agree about what a mark is.
        glyph = "✎",
        quote = capped(block.annotation.quote, MARK_QUOTE_CHARS),
        body = capped(block.annotation.note.trim().replace('\n', ' '), MARK_BODY_CHARS),
        bodyIsPlaceholder = false,
        chapterLabel = block.chapterLabel,
    )
    is TocBlock.QuestionEntry -> {
        val asked = block.question?.trim()?.replace('\n', ' ').orEmpty()
        MarkRowText(
            glyph = "?",
            // A passage marked with no question typed is a real state, not an
            // empty one — ReaderSignals reads it as "stopped here but could
            // not put the difficulty into words". Say so plainly, and say it
            // in a way that leaves the door open: they can still ask.
            //
            // These are historical since 2026-10-27: a mark is written when a
            // question is answered, so no new one arrives unasked. The row
            // stays because the marks already in people's books do.
            body = capped(asked.ifEmpty { "no question yet" }, MARK_BODY_CHARS),
            quote = capped(block.annotation.quote, MARK_QUOTE_CHARS),
            bodyIsPlaceholder = asked.isEmpty(),
            chapterLabel = block.chapterLabel,
        )
    }
    else -> null
}

@Composable
private fun NoteEntryBlock(
    entry: TocBlock.NoteEntry,
    onTap: (Annotation) -> Unit,
    onDelete: (Annotation) -> Unit,
) {
    val a = entry.annotation
    MarkEntryRow(
        text = markRowText(entry)!!,
        onTap = { onTap(a) },
        onDelete = { onDelete(a) },
    )
}

@Composable
private fun QuestionEntryBlock(
    entry: TocBlock.QuestionEntry,
    onTap: (Annotation) -> Unit,
    onDelete: (Annotation) -> Unit,
) {
    val a = entry.annotation
    MarkEntryRow(
        text = markRowText(entry)!!,
        onTap = { onTap(a) },
        onDelete = { onDelete(a) },
    )
}

/**
 * One marked passage in the Contents: a margin glyph, the passage, what the
 * reader made of it, the chapter it is in, and a way to remove it.
 *
 * Shared by notes and questions so the two stay visually siblings — they are
 * listed apart because they arrive at different rates, not because they are
 * different furniture.
 */
@Composable
private fun MarkEntryRow(
    text: MarkRowText,
    onTap: () -> Unit,
    onDelete: () -> Unit,
) {
    // Capped in [markRowText], where the estimate reads the same strings.
    val quotePreview = text.quote
    val bodyPreview = text.body
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onTap() }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = "${text.glyph} ",
            fontFamily = FontFamily.Serif,
            fontSize = 14.sp,
            color = Ink,
            modifier = Modifier.padding(end = 4.dp, top = 2.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "\"$quotePreview\"",
                fontFamily = FontFamily.Serif,
                fontStyle = FontStyle.Italic,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = Ink,
            )
            if (bodyPreview.isNotEmpty()) {
                Text(
                    text = bodyPreview,
                    fontFamily = FontFamily.Serif,
                    fontStyle = if (text.bodyIsPlaceholder) {
                        FontStyle.Italic
                    } else {
                        FontStyle.Normal
                    },
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = Muted,
                    modifier = Modifier.padding(top = 2.dp, start = 8.dp),
                )
            }
        }
        Text(
            text = text.chapterLabel,
            fontFamily = FontFamily.Serif,
            fontStyle = FontStyle.Italic,
            fontSize = 12.sp,
            color = Muted,
            modifier = Modifier.padding(start = 8.dp, end = 6.dp, top = 2.dp),
        )
        // Small delete affordance — its own clickable so the outer row's
        // navigation tap doesn't fire when the user aims for the bin. A bin
        // rather than an ×, for the reason given in [LibraryScreen]: × means
        // dismiss everywhere else, which on a row reads as "close this".
        Icon(
            imageVector = Icons.Outlined.Delete,
            contentDescription = "Delete this note",
            tint = Muted,
            modifier = Modifier
                .clickable { onDelete() }
                .padding(horizontal = 8.dp)
                .size(18.dp),
        )
    }
}

@Composable
private fun BookmarkEntryBlock(entry: TocBlock.BookmarkEntry, onTap: (Bookmark) -> Unit) {
    val chapterLabel = entry.chapterTitle.substringBefore(":").trim()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onTap(entry.bookmark) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "▪",
            fontFamily = FontFamily.Serif,
            fontSize = 14.sp,
            color = Ink,
            modifier = Modifier.padding(end = 8.dp),
        )
        Text(
            text = "$chapterLabel · block ${entry.bookmark.blockIndex}",
            fontFamily = FontFamily.Serif,
            fontSize = 14.sp,
            color = Ink,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = entry.bookmark.created,
            fontFamily = FontFamily.Serif,
            fontStyle = FontStyle.Italic,
            fontSize = 12.sp,
            color = Muted,
        )
    }
}

internal fun statusLabel(
    status: ChapterStatus,
    labels: UiLabels = UiLabels.ENGLISH,
): String = labels.t(englishStatusLabel(status))

private fun englishStatusLabel(status: ChapterStatus): String = when (status) {
    ChapterStatus.PENDING -> "not compiled"
    ChapterStatus.GENERATED -> "unread"
    ChapterStatus.READING -> "reading"
    ChapterStatus.DONE -> "read"
}

/**
 * TOC pagination. Uses TextMeasurer for anything with wrapping text (BookTitle,
 * ChapterEntry title, BookmarkEntry) — fixed heights only for known-single-line
 * elements. 15% shave off the height budget — 10% was still allowing occasional
 * bottom-row clipping at 320px on multi-line titles.
 */
private fun paginateToc(
    blocks: List<TocBlock>,
    contentWidthPx: Int,
    availableHeightPx: Int,
    density: Density,
    measurer: TextMeasurer,
    base: TextStyle,
): List<List<TocBlock>> {
    if (blocks.isEmpty()) return listOf(emptyList())
    val budget = (availableHeightPx * 0.85f).toInt()
    val pages = mutableListOf<MutableList<TocBlock>>()
    pages.add(mutableListOf())
    var height = 0
    for (block in blocks) {
        val h = estimateTocBlockHeight(block, contentWidthPx, density, measurer, base)
        val pageEmpty = pages.last().isEmpty()
        if (height + h > budget && !pageEmpty) {
            pages.add(mutableListOf())
            height = 0
        }
        pages.last().add(block)
        height += h
    }
    return pages.map { it.toList() }
}

private fun estimateTocBlockHeight(
    block: TocBlock,
    contentWidthPx: Int,
    density: Density,
    measurer: TextMeasurer,
    base: TextStyle,
): Int = with(density) {
    // Measure what Compose DRAWS: the ambient [base] merged with the row's
    // own settings, which is exactly what Text(fontSize = …) does. Measuring
    // the parts alone dropped Material's 24sp line height and letter
    // spacing, and five rows here were not measured at all but SUMMED as
    // "fontSize × 1.3" — 15.6sp for a 12sp line drawn at 24sp. Three section
    // headers, two bookmarks and the Search row on one page came to ~115px
    // under at system font scale 1.3, past the 15% shave, and the Search
    // row's second line was sliced at the foot (Boox, 2026-12-08). The
    // standing rule: a box that reserves room for text is MEASURED.
    fun measure(
        text: AnnotatedString,
        style: TextStyle,
        constraints: Constraints = Constraints(),
    ): TextLayoutResult = measurer.measure(text = text, style = base.merge(style), constraints = constraints)

    fun lineOf(text: String, style: TextStyle, maxWidth: Int? = null): Int = measure(
        text = AnnotatedString(text),
        style = style,
        constraints = if (maxWidth == null) Constraints() else Constraints(maxWidth = maxWidth.coerceAtLeast(1)),
    ).size.height

    val serif = FontFamily.Serif

    /** One of the doors at the top or foot of the Contents: title, subtitle, chevron. */
    fun entryRow(subtitle: String): Int {
        val chevron = measure(AnnotatedString("\u203a"), TextStyle(fontFamily = serif, fontSize = 18.sp)).size
        val column = contentWidthPx - chevron.width
        val text = lineOf("Ag", TextStyle(fontFamily = serif, fontSize = 16.sp), column) +
            lineOf(
                subtitle.ifEmpty { "Ag" },
                TextStyle(fontFamily = serif, fontStyle = FontStyle.Italic, fontSize = 12.sp),
                column,
            )
        return maxOf(text, chevron.height) + 10.dp.toPx().toInt() * 2
    }

    when (block) {
        is TocBlock.BookTitle -> {
            val titleResult = measure(
                text = AnnotatedString(block.title),
                style = TextStyle(
                    fontSize = 26.sp, lineHeight = 32.sp,
                    fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold,
                ),
                constraints = Constraints(maxWidth = contentWidthPx),
            )
            val subtitleH = lineOf(
                block.subtitle,
                TextStyle(fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic, fontSize = 13.sp),
                contentWidthPx,
            )
            16.dp.toPx().toInt() + titleResult.size.height + 6.dp.toPx().toInt() +
                subtitleH + 16.dp.toPx().toInt()
        }
        is TocBlock.SectionHeader -> {
            12.dp.toPx().toInt() + lineOf(
                block.text.uppercase(),
                TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 12.sp),
                contentWidthPx,
            ) + 6.dp.toPx().toInt()
        }
        is TocBlock.ChapterEntry -> {
            // The title is the Row's weight(1f) child, so the width it gets is
            // whatever the other three leave it: the "▸" marker, the day label
            // and the ✎ glyph, each with its own 8dp gap. This used to subtract
            // the three GAPS (24dp) and none of the TEXT, so a title was
            // measured against getting on for twice the width it really has —
            // the estimate said two lines where the page drew five, the entry
            // overflowed the budget, and the last one on a page was clipped to
            // its number. Reported from a real book as "6. and no title"
            // (2026-09-29); the longest title shows it first.
            //
            // The marker and the glyph are measured at their WIDE forms ("▸",
            // "✎") even when this row draws the blank one. Both are the same
            // width in this face, and erring wide makes the title narrower,
            // hence taller, hence more conservative — the safe direction for a
            // budget whose only failure mode is clipping.
            val markerWidth = measure(
                text = AnnotatedString("▸"),
                style = TextStyle(fontSize = 16.sp, fontFamily = serif),
            ).size.width
            val glyphWidth = measure(
                text = AnnotatedString("✎"),
                style = TextStyle(fontSize = 14.sp, fontFamily = serif),
            ).size.width
            val dayWidth = if (block.dayLabel.isEmpty()) 0 else measure(
                text = AnnotatedString(block.dayLabel),
                style = TextStyle(
                    fontSize = 12.sp,
                    fontFamily = serif,
                    fontStyle = FontStyle.Italic,
                ),
            ).size.width
            val gaps = 8.dp.toPx().toInt() * 3
            val titleWidth =
                (contentWidthPx - markerWidth - glyphWidth - dayWidth - gaps).coerceAtLeast(1)
            val titleResult = measure(
                text = AnnotatedString("${block.chapter.n}. ${block.chapter.title}"),
                style = TextStyle(
                    fontSize = 16.sp, lineHeight = 22.sp,
                    fontFamily = FontFamily.Serif,
                    fontWeight = if (block.isCurrent) FontWeight.Bold else FontWeight.Normal,
                ),
                constraints = Constraints(maxWidth = titleWidth),
            )
            val padding = 8.dp.toPx().toInt() * 2
            titleResult.size.height + padding
        }
        // The subtitles that are fixed strings are one short line, so "Ag"
        // measures them; the Cover's status is the one that can wrap, and it
        // is measured as written.
        is TocBlock.CoverEntry -> entryRow(block.status.orEmpty())
        is TocBlock.ReaderNotesEntry, is TocBlock.SearchEntry, is TocBlock.ExportEntry,
        -> entryRow("")
        is TocBlock.BookmarkEntry -> {
            val row = TextStyle(fontFamily = serif, fontSize = 14.sp)
            val date = TextStyle(fontFamily = serif, fontStyle = FontStyle.Italic, fontSize = 12.sp)
            val label = "${block.chapterTitle.substringBefore(":").trim()} · block ${block.bookmark.blockIndex}"
            val dateSize = measure(AnnotatedString(block.bookmark.created), date).size
            val bulletSize = measure(AnnotatedString("▪"), row).size
            val labelWidth = contentWidthPx - dateSize.width - bulletSize.width - 8.dp.toPx().toInt()
            maxOf(bulletSize.height, lineOf(label, row, labelWidth), dateSize.height) +
                4.dp.toPx().toInt() * 2
        }
        is TocBlock.NoteEntry, is TocBlock.QuestionEntry -> {
            // MEASURED, like a chapter title, and for the same reason it had
            // to be. This said "two lines, the caps and the 15% shave absorb
            // the rest" — but a cap is in CHARACTERS and a column is in
            // pixels, and 80 characters of quote wrapped to FOUR lines in the
            // column this row actually gets. Two lines under, every mark row,
            // and the page it overfilled sliced the Cover entry's subtitle in
            // half at the foot. Reported from the emulator 2026-11-11.
            //
            // The column is what the Row's other three children leave it: the
            // glyph and its 4dp gap, the chapter label with 8dp before and
            // 6dp after, and the bin at 18dp between two 8dp paddings.
            val text = markRowText(block)!!
            val glyphSize = measure(
                text = AnnotatedString("${text.glyph} "),
                style = TextStyle(fontSize = 14.sp, fontFamily = serif),
            ).size
            val labelSize = measure(
                text = AnnotatedString(text.chapterLabel),
                style = TextStyle(
                    fontSize = 12.sp,
                    fontFamily = serif,
                    fontStyle = FontStyle.Italic,
                ),
            ).size
            val glyphWidth = glyphSize.width
            val labelWidth = labelSize.width
            val glyphHeight = glyphSize.height
            val labelHeight = labelSize.height
            val taken = glyphWidth + labelWidth +
                (4.dp.toPx() + 8.dp.toPx() + 6.dp.toPx() + 18.dp.toPx() + 16.dp.toPx())
            val columnWidth = (contentWidthPx - taken).toInt().coerceAtLeast(1)
            val quoteHeight = measure(
                // The quotation marks are added by the renderer, so they are
                // added here too — two glyphs are a whole line when the last
                // one lands at the column's edge.
                text = AnnotatedString("\"${text.quote}\""),
                style = TextStyle(
                    fontSize = 14.sp, lineHeight = 20.sp,
                    fontFamily = serif, fontStyle = FontStyle.Italic,
                ),
                constraints = Constraints(maxWidth = columnWidth),
            ).size.height
            val bodyHeight = if (text.body.isEmpty()) 0 else {
                val bodyWidth = (columnWidth - 8.dp.toPx()).toInt().coerceAtLeast(1)
                2.dp.toPx().toInt() + measure(
                    text = AnnotatedString(text.body),
                    style = TextStyle(
                        fontSize = 13.sp, lineHeight = 18.sp, fontFamily = serif,
                        fontStyle = if (text.bodyIsPlaceholder) {
                            FontStyle.Italic
                        } else {
                            FontStyle.Normal
                        },
                    ),
                    constraints = Constraints(maxWidth = bodyWidth),
                ).size.height
            }
            // The Row is as tall as its tallest child. The column wins in
            // every real case, but a one-word quote with no body does not,
            // and the bin is 18dp whatever the text does.
            val tallest = maxOf(
                quoteHeight + bodyHeight,
                2.dp.toPx().toInt() + glyphHeight,
                2.dp.toPx().toInt() + labelHeight,
                18.dp.toPx().toInt(),
            )
            tallest + 6.dp.toPx().toInt() * 2
        }
    }
}
