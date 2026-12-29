package com.inkfirst.core

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A persisted course — matches course.json in docs/design.md §1.
 * Field names are snake_case on-disk so the file reads well in 10 years'
 * time, regardless of what our Kotlin class names look like by then.
 */
@Serializable
data class Course(
    val version: Int = 1,
    val title: String,
    val slug: String,
    @SerialName("topic_prompt") val topicPrompt: String,
    @SerialName("prior_knowledge") val priorKnowledge: String,
    val expectations: String = "",
    @SerialName("daily_minutes") val dailyMinutes: Int,
    val style: String,
    /**
     * What the reader typed when they chose [StylePresets.CUSTOM_KEY] —
     * "written as a fairy tale", "a friendly no-jargon beginner's guide".
     * Verbatim, and never sent to the model.
     *
     * It is kept because [stylePrompt] is an expansion of it, and an
     * expansion you cannot compare against the wish that produced it is
     * unreviewable: the only way to see that the model heard "fairy tale" as
     * "whimsical" is to have both on the page. Blank for the built-in styles,
     * which were chosen rather than described.
     */
    @SerialName("style_request") val styleRequest: String = "",
    /**
     * The system instruction a custom style actually sends — [styleRequest]
     * expanded once, at creation, and stored.
     *
     * Written once rather than per call for two reasons. It is inspectable
     * and hand-editable, which is the whole local-first bet; and a one-line
     * wish re-interpreted freshly by every chapter call drifts, so chapter 12
     * would not be in the same voice as chapter 1. Blank for the built-in
     * styles, whose prompt lives in [StylePresets].
     */
    @SerialName("style_prompt") val stylePrompt: String = "",
    /**
     * One sentence describing the character or mark a custom style wants on
     * its blocks, written in the same pass as [stylePrompt].
     *
     * Badges branch on the style key (see BadgePrompt), so without this a
     * custom style falls to the friendly-cartoon arm — which is right for a
     * fairy tale and wrong for anything sober. Blank means "use the arm the
     * key picks", which is exactly what every pre-existing course wants.
     */
    @SerialName("style_mascot") val styleMascot: String = "",
    val model: String,
    // Human-readable language name — "English", "Belarusian", "Español", etc.
    // Threaded into every generation prompt (outline, chapters, Q&A) as a
    // "write in this language" instruction. Free-text so exotic choices work;
    // memory.md stays in English regardless (internal-only artifact).
    val language: String = "English",
    // Which measurement system examples are written in — see
    // [MeasurementSystem]. Defaults to metric, which also means every course
    // written before this field existed reads as metric from here on.
    val units: String = DEFAULT_MEASUREMENT_SYSTEM,
    /**
     * How many pictures this book may draw — see [FigurePolicy]. Defaulted
     * rather than required, so every course.json written before this existed
     * still loads, and loads as the behaviour it already had.
     */
    val figures: String = DEFAULT_FIGURE_POLICY,
    /**
     * Whether this book's pictures are drawn in colour: the same ink sketches,
     * with a few flat spot colours laid in. Chosen once at creation and fixed,
     * like [language] and [units], because a picture is drawn when its chapter
     * is compiled — a book grey in chapter 1 and coloured in chapter 6 is worse
     * than either. False for every course written before this existed, which
     * is what those books are.
     */
    @SerialName("colour_pictures") val colourPictures: Boolean = false,
    /**
     * A book that was brought in rather than written here: a DRM-free EPUB
     * the reader already owns. It is read with everything the reader does
     * (Ask, Translate, marks, ink, bookmarks) and none of what WRITING a
     * book involves: no daily pacing, no "still to draw", no rewrite, no
     * picture rows, no reading record fed to the next chapter — because
     * there is no next chapter to write. Rewrite above all: on a device
     * with a key it would replace the author's text with a model's.
     *
     * Defaulted, so every book already on disk is a written one.
     */
    val imported: Boolean = false,
    /**
     * Who wrote an [imported] book, as its EPUB names them. Blank for a book
     * written here — the app is not its author, and no line claims to be.
     * Sent with Ask, because a title alone does not say WHICH book.
     */
    val author: String = "",
    val created: String,
    val chapters: List<PersistedChapter>,
    val bookmarks: List<Bookmark> = emptyList(),
    val annotations: List<Annotation> = emptyList(),
)

/**
 * A passage-anchored note. The reader selects text ("quote"), taps "Add note"
 * on the selection chip, types a "note", and the pair is saved. [blockIndex]
 * anchors to the first block on the page where the annotation was made so
 * jumping back from the TOC lands on the right page.
 */
@Serializable
data class Annotation(
    @SerialName("chapter_slug") val chapterSlug: String,
    @SerialName("block_index") val blockIndex: Int,
    val quote: String,
    val note: String,
    val created: String,
    /**
     * When this was made, to the second — "2026-09-20T21:14:07".
     *
     * [created] is a DATE, which is the right granularity for showing a note
     * in the Contents and is what identifies one for deletion. It is the
     * wrong granularity for ORDER: everything made in one evening carries the
     * same string, so the Q&A feed could only fall back to the order its two
     * sources happened to be concatenated in — every answered question, then
     * every unasked mark — and a session of reading came out sorted by where
     * on the page things happened rather than by when.
     *
     * Empty for anything written before this field existed; [created] is the
     * fallback, which sorts such entries before the same day's timestamped
     * ones. That is the truth: they are older.
     */
    val at: String = "",
    // "text" for hand-selected annotations; "ask" for a passage the reader
    // asked the AI about; "curve" for stylus lasso-selected annotations
    // (render the stored path). Both text and ask underline their quote and
    // put a glyph in the margin — \u270e for something you wrote, ? for
    // something you wanted explained. An "ask" was originally a margin mark
    // with no underline, to keep the page clean; on the device that left a ?
    // beside a paragraph with nothing saying which sentence it was about.
    // Kept as free-text string not enum so JSON migration is a non-event
    // when we add more kinds.
    val kind: String = "text",
)

/**
 * A single freehand ink stroke — one continuous pen contact. Anchored to a
 * chapter block so the stroke survives font/spacing changes: [InkPoint.x]
 * and [InkPoint.y] are relative to that block's top-left corner at the
 * moment of drawing. Coordinates are in device pixels; the reader converts
 * when rendering.
 */
@Serializable
data class Stroke(
    @SerialName("block_index") val blockIndex: Int,
    val points: List<InkPoint>,
    /** Free-text brush hint for future styling ("pen", "pencil", "marker"). Default "pen". */
    val brush: String = "pen",
    val created: String,
    // Text under the stroke, extracted at draw time by walking the block's
    // character layout and collecting chars whose bbox overlaps the stroke
    // bbox. Nullable because (a) old strokes on disk predate this field, and
    // (b) a stroke that lives entirely in the margin has no underlying text.
    // Locked at draw time so a later font-scale change doesn't drift the
    // meaning of "what I drew over".
    @SerialName("annotated_text") val annotatedText: String? = null,
    /**
     * Which PIECE of a split block this was drawn on, when its height alone
     * would hand it to another — the piece's offset into the block, in
     * pixels (0 for the first piece). Null for nearly every stroke.
     *
     * A block-relative y cannot tell the white under the first piece of a
     * split paragraph from the second piece's lines overleaf: both are
     * "below the split". So ink drawn in that white went to the next page,
     * where the continuation clipped it away — drawn, saved, and visible
     * nowhere (Boox, 2026-11-30, 30 strokes at the foot of page 30). The
     * piece that was under the pen is recorded and wins while the book is
     * paginated the same way; when it is not (a font change), the stroke
     * falls back to its height like any other.
     *
     * Not written at all when null, so existing ink files are unchanged.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    @SerialName("piece_px") val piecePx: Int? = null,
)

@Serializable
data class InkPoint(
    val x: Float,
    val y: Float,
    /** 0f..1f pressure if the device reports it; 0.5f for no-pressure sources. */
    val pressure: Float = 0.5f,
    /** Optional monotonic timestamp (ms since epoch). Handy for future replay. */
    val t: Long = 0,
)

/**
 * A saved reading location. Anchored to a [blockIndex] within the chapter's
 * parsed Block list — not to a page number, so it survives font-scale changes
 * (which repaginate the same block stream into different page counts).
 */
@Serializable
data class Bookmark(
    @SerialName("chapter_slug") val chapterSlug: String,
    @SerialName("block_index") val blockIndex: Int,
    val created: String,
    /**
     * How far into [blockIndex]'s text the bookmarked page starts, in
     * characters; 0 when a block begins on that page. Needed because one
     * paragraph can span several pages (2026-12-29). Absent in older files.
     */
    @SerialName("char_offset") val charOffset: Int = 0,
)

@Serializable
data class PersistedChapter(
    val n: Int,
    val slug: String,
    val title: String,
    val objectives: List<String>,
    @SerialName("est_minutes") val estMinutes: Int,
    val status: ChapterStatus = ChapterStatus.PENDING,
    // Index into the chapter's parsed Block list — NOT a page number. Pages
    // recompute with font/spacing/screen changes; block index stays valid.
    // -1 means FINISHED, no place: see [placeToRemember]. 0 is page one.
    @SerialName("last_block_index") val lastBlockIndex: Int = 0,
    /** Characters into [lastBlockIndex] where the remembered page starts; see [Bookmark.charOffset]. */
    @SerialName("last_char_offset") val lastCharOffset: Int = 0,
)

@Serializable
enum class ChapterStatus {
    @SerialName("pending") PENDING,
    @SerialName("generated") GENERATED,
    @SerialName("reading") READING,
    @SerialName("done") DONE,
}

/**
 * Where the reader is in THIS book, from the book's own record.
 *
 * It used to be answered by `last_read.json`, which is a single pointer at
 * the root of the library — so it could only ever be right about ONE book.
 * Open a second and the first lost its marker, though its own `course.json`
 * had known all along. A book's position belongs to the book.
 *
 * Read as "how far this book got": the furthest chapter still being read,
 * or failing that the furthest one that has been opened at all. Several
 * chapters can carry READING at once — jumping back to re-read chapter 2
 * leaves it READING — and with no timestamps per chapter the furthest is the
 * better guess at where the book is up to.
 *
 * The fallback counts a FINISHED chapter as well as one with a position in
 * it, which it did not have to before [placeToRemember]: a chapter read to
 * the end now records 0, so "has a position" stopped meaning "has been
 * opened" for exactly the chapters most likely to be the furthest.
 *
 * Null for a book never opened. Nothing is marked in that case rather than
 * chapter 1 being marked hopefully: the same rule as the bookmark ribbon,
 * which is hidden when unset instead of shown as an empty outline.
 */
val Course.currentChapter: PersistedChapter?
    get() = chapters.filter { it.status == ChapterStatus.READING }.maxByOrNull { it.n }
        ?: chapters.filter { it.lastBlockIndex > 0 || it.status == ChapterStatus.DONE }
            .maxByOrNull { it.n }

/**
 * WHERE TO REMEMBER THE READER, given the block their page starts at and
 * the last block in the chapter.
 *
 * A FINISHED PAGE IS NOT A BOOKMARK. In a paper book the slip comes out
 * when you reach the end of the chapter; it does not stay wedged against
 * the last page waiting to send you back there. So the last page records
 * -1, and the Contents opens a chapter you have finished at its beginning.
 *
 * -1, NOT 0. It was 0, and 0 is also page one — so a finished chapter
 * re-read and left on its first page was indistinguishable from one
 * finished, and resuming the book sent the reader to the END of a chapter
 * they had just turned back to the start of (code review, 2026-11-30). -1
 * is already the reader's own "open at the end" sentinel, so it needs no
 * translating on the way back in. Chapters finished before this hold 0 and
 * now read as page one; a stored place is not rewritten to heal it.
 *
 * This replaces a rule that rewound the PREVIOUS chapter when you opened
 * the next one (2026-11-22, same day). That one needed a next chapter to
 * exist and to be opened, so it did nothing for the last chapter of a book
 * and nothing for a reader who finished a chapter and stopped — which is
 * most evenings. Asking the question where the position is written needs
 * neither.
 *
 * Status is deliberately NOT part of this. A chapter stays DONE once it has
 * been read to the end, so re-reading it is still progress made; but the
 * place it remembers is wherever you stopped this time, and only the end
 * counts as no place at all.
 *
 * [lastPageStartsAt] is the anchor of the chapter's LAST PAGE, as the pager
 * reports it — the same number the DONE transition compares against, so the
 * two can never disagree about which page is the last one. Not the last
 * block: a page's anchor is the first block that begins on it, and a last
 * page holding several blocks never reports the final one.
 */
fun placeToRemember(pageStartsAt: Int, lastPageStartsAt: Int): Int =
    if (pageStartsAt >= lastPageStartsAt) -1 else pageStartsAt

/**
 * Where to open this chapter when the BOOK is resumed — a cold start, or a
 * tap on the shelf.
 *
 * Not the same question the Contents asks. The Contents is a list you chose
 * a chapter from, and a finished one opens at its beginning. Resuming means
 * "put me back", and for a chapter finished and not yet left behind, back
 * is the last page — the one carrying "next chapter →". So the 0 that
 * [placeToRemember] wrote is read here as the END, through the reader's
 * existing -1 sentinel, which is what [placeToRemember] stores.
 *
 * A finished chapter being RE-read has a real position in it and is opened
 * there, like any other.
 */
val PersistedChapter.resumeBlock: Int
    get() =
        if (lastBlockIndex < 0) -1 else lastBlockIndex

/** The offset that goes with [resumeBlock]: none when resuming at the end. */
val PersistedChapter.resumeOffset: Int
    get() =
        if (lastBlockIndex < 0) 0 else lastCharOffset

/** A lightweight projection for the Library screen — avoids re-reading full chapter lists. */
data class CourseSummary(
    val slug: String,
    val title: String,
    val chapterCount: Int,
    val created: String,
    /** Chapters the reader has finished. */
    val chaptersDone: Int = 0,
    /** The chapter number this book is up to, or null if it was never opened. */
    val currentChapterN: Int? = null,
    /** [Course.colourPictures], so the shelf draws the cover the way the book does. */
    val colourPictures: Boolean = false,
)

/**
 * Pointer to "where the reader was last." Lives at <courses-root>/last_read.json
 * so cold-starts can resume straight into the Reader. Just a pointer — the
 * actual block index is looked up in course.json (source of truth for
 * per-chapter progress).
 */
@Serializable
data class LastRead(
    @SerialName("course_slug") val courseSlug: String,
    @SerialName("chapter_slug") val chapterSlug: String,
)


/**
 * Kebab-cases a course title. Unlike [chapterSlug] this has no numeric prefix
 * because there's no natural ordinal — the *store* handles collisions by
 * appending "-2", "-3", etc.
 *
 * WHAT SURVIVES IS "A LETTER OR A DIGIT IN ANY SCRIPT", not "a-z0-9". Written
 * the narrow way, a title with no Latin in it lost every character, reduced to
 * the empty string, and came out as the fallback — so every Russian book on
 * the shelf was called `course`, then `course-2`, and the slug is the folder
 * name, the backup's filename and the name inside an exported EPUB. A reader
 * whose language is not written in Latin got that on their very first book.
 *
 * Marks are kept along with letters because in Devanagari, Thai and others a
 * vowel sign is part of the word rather than punctuation; dropping them would
 * mangle the title instead of transliterating it.
 *
 * ASCII titles are unaffected — the two classes agree on every character an
 * English title contains — so no existing course moves.
 *
 * `lowercase()` with no argument is deliberate: Kotlin's no-arg form is
 * locale-independent, where Java's `toLowerCase()` would turn "AI" into "aı"
 * on a Turkish device.
 */
fun courseSlug(title: String): String = kebabOf(title).ifEmpty { "course" }

/**
 * The slug rule itself, shared with [chapterSlug] so the two cannot drift
 * apart — they already did once, and the fix had to be made twice.
 *
 * Returns "" for a title with no letters or digits in it at all; each caller
 * supplies its own fallback, because "course" and "chapter" are different
 * words.
 *
 * A slug can still never begin with "_": underscore is connector punctuation
 * rather than a letter, so it is replaced like any other separator and then
 * trimmed. [CourseArchive.SHELF] depends on that.
 */
internal fun kebabOf(title: String): String = title
    .lowercase()
    .replace(Regex("[^\\p{L}\\p{N}\\p{M}]+"), "-")
    .trim('-')
    .take(60)
    .trim('-')

/** Turns a fresh outline into the persisted structure. Metadata is captured at creation time. */
fun CourseOutline.toCourse(
    slug: String,
    topicPrompt: String,
    priorKnowledge: String,
    expectations: String,
    dailyMinutes: Int,
    style: String,
    styleRequest: String = "",
    stylePrompt: String = "",
    styleMascot: String = "",
    model: String,
    language: String,
    units: String = DEFAULT_MEASUREMENT_SYSTEM,
    figures: String = DEFAULT_FIGURE_POLICY,
    colourPictures: Boolean = false,
    created: String,
): Course = Course(
    title = title,
    slug = slug,
    topicPrompt = topicPrompt,
    priorKnowledge = priorKnowledge,
    expectations = expectations,
    dailyMinutes = dailyMinutes,
    style = style,
    styleRequest = styleRequest,
    stylePrompt = stylePrompt,
    styleMascot = styleMascot,
    model = model,
    language = language,
    units = units,
    figures = figures,
    colourPictures = colourPictures,
    created = created,
    chapters = chapters.map {
        PersistedChapter(
            n = it.n,
            slug = it.slug,
            title = it.title,
            objectives = it.objectives,
            estMinutes = it.estMinutes,
        )
    },
)
