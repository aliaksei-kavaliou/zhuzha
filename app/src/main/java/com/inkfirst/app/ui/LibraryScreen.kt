package com.inkfirst.app.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.scale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.inkfirst.app.R
import com.inkfirst.app.data.ApiKeyStore
import com.inkfirst.app.data.DemoBook
import com.inkfirst.app.data.coursesRootFor
import com.inkfirst.app.data.rememberCourseStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import com.inkfirst.core.ChapterStatus
import com.inkfirst.core.CourseStore
import com.inkfirst.core.CourseSummary
import com.inkfirst.core.ImportRefusal

@Composable
fun LibraryScreen(
    onNewCourse: () -> Unit,
    onSettings: () -> Unit,
    onOpenCourse: (String) -> Unit,
) {
    val context = LocalContext.current
    val store = rememberCourseStore()
    var summaries by remember { mutableStateOf<List<CourseSummary>>(emptyList()) }
    // The book the reader has asked to remove, held until they confirm. Null
    // means no dialog is up.
    var pendingDelete by remember { mutableStateOf<CourseSummary?>(null) }

    // Said once, to a reader whose update replaced the key's storage
    // (2026-12-07) — see ApiKeyStore. The shelf is the one screen every
    // reader passes through; nothing else in the app asks for a missing key
    // until they try to use it.
    val keys = remember { ApiKeyStore(context) }
    var keyResetNotice by remember { mutableStateOf(keys.owesKeyResetNotice) }

    // "+" offers two ways to add a book: write one, or import one (§20).
    var choosingAdd by remember { mutableStateOf(false) }
    // Boox file providers often label an .epub as octet-stream or nothing at
    // all, so the picker is not narrowed to the EPUB type alone; a file that
    // is not one is refused with a sentence, not a crash.
    val pickEpub = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) EpubImports.start(context, uri)
    }

    // Faces for the shelf, resolved once off the main thread. A miss is a
    // real answer — a book with no illustrated chapter yet has no face — so
    // the map holds nulls rather than being retried on every recomposition.
    var covers by remember { mutableStateOf<Map<String, ImageBitmap?>>(emptyMap()) }
    // Each book's accent (see [LocalAccent]) — only the pennant on the shelf
    // wears it, since the shelf itself is not any one book.
    var accents by remember { mutableStateOf<Map<String, Color>>(emptyMap()) }

    // The demo is installed before the first listing rather than after, so a
    // new reader never sees an empty shelf blink into a full one. Off the main
    // thread: it is ~1 MB of asset copy, once in the app's life.
    // The slug of the book the reader was last inside, if any. There is no
    // per-book timestamp to sort on — `last_read.json` is a single pointer —
    // but one is enough for the question the shelf is actually asked, which
    // is "where was I?".
    var lastReadSlug by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { DemoBook.installIfAbsent(context, coursesRootFor(context)) }
        summaries = store.list()
        lastReadSlug = store.readLastRead()?.courseSlug
    }

    // A finished import (or any background write) re-reads the shelf.
    val written = BackgroundWork.written
    LaunchedEffect(written) {
        if (written > 0) summaries = withContext(Dispatchers.IO) { store.list() }
    }

    LaunchedEffect(summaries) {
        if (summaries.isEmpty()) return@LaunchedEffect
        covers = withContext(Dispatchers.IO) {
            summaries.associate { it.slug to thumbnail(store.bookCoverFile(it.slug), it.colourPictures) }
        }
        accents = withContext(Dispatchers.IO) {
            summaries.associate { it.slug to bookAccent(it.slug, store.bookCoverFile(it.slug), it.colourPictures) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // ONE LINE of chrome where there is room for one: the app signs its
        // name on the left, says what it is in the middle, and keeps
        // Settings on the right.
        //
        // A Box centres the tagline on the PAGE rather than between its
        // neighbours, which is right because the two ends are not the same
        // width — the mark and wordmark are twice "Settings". But a Box does
        // not reserve space, so on a narrow screen the tagline printed
        // straight THROUGH the wordmark: "Zhuzha" over "...ed study books."
        // on a phone, which is where the testers are.
        //
        // So the row only holds all three when it can. Below that the
        // tagline takes a line of its own, as it did before, which costs a
        // line on the one device that has lines to spare.
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val roomForOneLine = maxWidth >= HEADER_ONE_LINE_MIN
            Column {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.align(Alignment.CenterStart),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ZhuzhaMark(size = 40.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineLarge,
                            fontFamily = FontFamily.Serif,
                            letterSpacing = 0.02.em,
                        )
                    }
                    if (roomForOneLine) {
                        Text(
                            text = stringResource(R.string.shelf_tagline),
                            style = MaterialTheme.typography.bodySmall,
                            color = Muted,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                    TextButton(
                        onClick = onSettings,
                        modifier = Modifier.align(Alignment.CenterEnd),
                    ) { Text("Settings") }
                }
                if (!roomForOneLine) {
                    Text(
                        text = stringResource(R.string.shelf_tagline),
                        style = MaterialTheme.typography.bodySmall,
                        color = Muted,
                    )
                }
            }
        }

        Shelf(
            summaries = shelfOrder(summaries, lastReadSlug),
            covers = covers,
            accents = accents,
            lastReadSlug = lastReadSlug,
            onOpenCourse = onOpenCourse,
            onNewCourse = { choosingAdd = true },
            onRemove = { pendingDelete = it },
        )
    }

    pendingDelete?.let { doomed ->
        // A confirm step rather than an undo, because there is nothing to
        // undo from: the files ARE the book. Naming what is about to go —
        // the chapters that cost API calls, the notes nobody can regenerate —
        // is the part that makes the decision an informed one.
        val loss = remember(doomed.slug) { describeLoss(store, doomed.slug) }
        InkDialog(
            title = doomed.title,
            onDismiss = { pendingDelete = null },
            confirmLabel = "Remove",
            onConfirm = {
                store.deleteCourse(doomed.slug)
                summaries = store.list()
                pendingDelete = null
            },
            dismissLabel = "Keep",
        ) {
            Text(
                text = "Remove this book and everything in it" +
                    (if (loss.isEmpty()) "" else " — $loss") +
                    ". This cannot be undone.",
                fontFamily = FontFamily.Serif,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
        }
    }

    if (choosingAdd) {
        InkChoiceDialog(
            title = stringResource(R.string.add_a_book),
            onDismiss = { choosingAdd = false },
            dismissLabel = stringResource(R.string.cancel),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AddChoice(stringResource(R.string.write_with_ai), stringResource(R.string.write_with_ai_hint)) {
                    choosingAdd = false
                    onNewCourse()
                }
                AddChoice(stringResource(R.string.import_epub), stringResource(R.string.import_epub_hint)) {
                    choosingAdd = false
                    pickEpub.launch(arrayOf("application/epub+zip", "application/octet-stream", "*/*"))
                }
            }
        }
    }

    ImportOutcome(onOpenCourse)

    if (keyResetNotice) {
        val close = {
            keys.keyResetNoticeShown()
            keyResetNotice = false
        }
        InkDialog(
            title = "Enter your API key again",
            onDismiss = close,
            confirmLabel = "Settings",
            onConfirm = {
                close()
                onSettings()
            },
            dismissLabel = "Later",
        ) {
            Text(
                text = "This update changed how your Gemini API key is kept on this device, " +
                    "and the old copy could not come across. Your books are untouched. " +
                    "Enter the key once more in Settings to write new books and ask questions.",
                fontFamily = FontFamily.Serif,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
        }
    }
}

/**
 * The shelf.
 *
 * Books stand side by side on a drawn board, the way they do on a shelf —
 * not stacked in rows with a thumbnail beside a label, which is what a
 * settings list looks like. The board is what the eye reads as "shelf", and
 * it is drawn in LINE rather than as a filled plank: a grey fill would
 * escalate every page turn to a full greyscale refresh. Two rules, the way a
 * letterpress page draws one.
 *
 * COVER WIDTH IS DERIVED FROM THE PANEL, never chosen. Picking a size by eye
 * and left-aligning it is how the first draft left a third of every row
 * empty. [SHELF_MAX_COLUMNS] caps how dense it may get.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Shelf(
    summaries: List<CourseSummary>,
    covers: Map<String, ImageBitmap?>,
    accents: Map<String, Color>,
    /** The book the reader was last inside — it gets the pennant. */
    lastReadSlug: String?,
    onOpenCourse: (String) -> Unit,
    onNewCourse: () -> Unit,
    onRemove: (CourseSummary) -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        // THE CAPTION BOX IS MEASURED, NOT GUESSED.
        //
        // It is still FIXED — the paginator has to know a board block's
        // height without measuring text, and a fixed box is what keeps every
        // progress line in a row on one baseline. What changed is where the
        // number comes from. It was a hardcoded 58 dp holding three lines
        // that are specified in SP: one of bodySmall and two of titleSmall,
        // 56 sp at the device's default. Two dp of headroom, which the
        // system font-size setting eats at about 1.03x — and then the second
        // title line has nowhere to go and the fixed-height Column clips it.
        // So a reader who had grown the system type saw exactly one line of
        // every book's name, which is where "bring back 2 lines for the
        // title, for readability" came from (2026-11-23).
        //
        // Same rule as the reader's own: anything that reserves space for
        // text is derived from the STYLE that draws it, never from a
        // constant measured once at one font scale.
        val captionMeasurer = rememberTextMeasurer()
        val captionHeight = with(LocalDensity.current) {
            // MEASURED, not computed from lineHeight. Adding the three line
            // heights up gets within a few pixels and a few pixels is the
            // whole bug: a Text is a little taller than its lineHeight once
            // font padding is in, so the sum came out ~3 px short of two
            // title lines and Compose quietly dropped the title to ONE —
            // `maxLines` is a ceiling, and the height constraint is another
            // one. Measured on the Go 7 at system font scale 1.3, which is
            // what the device actually ships at.
            //
            // The same rule the paginator lives by: ask the thing that will
            // draw it, with the style it will draw in.
            val progress = captionMeasurer.measure(
                AnnotatedString("Ag"),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
            ).size.height
            val title = captionMeasurer.measure(
                // A hard break rather than a long string: this asks for the
                // height of N lines of this type, not for where some sample
                // sentence happens to wrap.
                AnnotatedString(List(SHELF_TITLE_LINES) { "Ag" }.joinToString("\n")),
                style = MaterialTheme.typography.titleSmall,
                maxLines = SHELF_TITLE_LINES,
            ).size.height
            (progress + title).toDp() + CAPTION_SLACK
        }

        // The chrome under a cover: the board, and the caption box.
        val chrome = BOARD_TOP_PAD + BOARD_EDGE + CAPTION_TOP_PAD + captionHeight

        // The page indicator is RESERVED whether or not it is drawn. Sizing
        // the page against the full height and then adding a footer is how
        // the "1 / 2" ended up sliced off the bottom on the first run — and
        // making the reservation conditional on there BEING a second page is
        // circular, since the page count is what is being computed.
        val usable = maxHeight - PAGEFOOT_HEIGHT

        // A cover is sized by BOTH axes, which is the whole fix.
        //
        // Sizing it from the width alone and then asking how many boards
        // happened to fit left the page 12 dp short of a second board and
        // 347 dp of white under the first. So: the width gives a ceiling,
        // and then the tallest row count whose cover still reads as a
        // picture wins — the shelf fills the page exactly, instead of
        // filling it by luck.
        // COLUMNS DERIVE FROM THE WIDTH. They were a constant 3, which is
        // right on a 674 dp panel and wrong on a phone: at 363 dp three
        // covers come to 104 each, under MIN_FACE_WIDTH, so no row count
        // qualified and the whole shelf fell to a single row of stamps with
        // the titles cut to "How Zhuzha W...". Twelve testers are on phones.
        //
        // So: as many columns as the width can give a real cover, capped —
        // past three the covers stop being pictures long before the width
        // runs out, which is the measurement behind the rejected cover-size
        // setting.
        val columns = ((maxWidth + SHELF_GAP) / (MIN_FACE_WIDTH + SHELF_GAP))
            .toInt().coerceIn(1, SHELF_MAX_COLUMNS)
        val widthFace = (maxWidth - SHELF_GAP * (columns - 1)) / columns
        // The most rows whose cover is still a picture.
        //
        // The test is on the cover the reader would ACTUALLY get — the
        // smaller of what the width allows and what the height allows —
        // because that is the one drawn. Testing the height-derived figure
        // alone and demanding it also fit the width rejected every row count
        // whenever the WIDTH was the binding constraint, which is exactly a
        // phone: the shelf fell to one row of stamps with the titles cut to
        // "How Zhuzha W...".
        //
        // A ROW IS WORTH A LITTLE COVER. The floor here is MIN_FACE_WIDTH
        // less ROW_FLOOR_SLACK, not the floor itself. On a 1080x1920 phone
        // two rows give 141 dp covers against a 150 dp floor, so the strict
        // test fell to ONE row of two and left half the page white below it
        // (emulator, 2026-12-01, the first look at v5 on a phone) — 6% of
        // cover traded for half a screen. The slack is on ROWS only: the
        // column count keeps the strict floor, or the Boox would take four
        // small covers across instead of three.
        val rows = (SHELF_MAX_ROWS downTo 2).firstOrNull { r ->
            val fh = (usable - SHELF_SPACING * (r - 1)) / r - chrome
            minOf(widthFace, fh / FACE_RATIO) >= MIN_FACE_WIDTH * (1f - ROW_FLOOR_SLACK)
        } ?: 1
        val faceWidth = minOf(
            widthFace,
            ((usable - SHELF_SPACING * (rows - 1)) / rows - chrome) / FACE_RATIO,
        )
        val faceHeight = faceWidth * FACE_RATIO
        // The width a narrower cover leaves over is SPREAD between the
        // columns, the same rule as the boards below. When the height binds
        // (a phone, since the row slack) the covers come out narrower than
        // their columns, and spacedBy(SHELF_GAP) piled the spare width at the
        // right-hand end of every board. Where the width binds — the Boox —
        // this comes out at exactly SHELF_GAP and nothing moves.
        val columnGap = if (columns > 1) {
            ((maxWidth - faceWidth * columns) / (columns - 1)).coerceAtLeast(SHELF_GAP)
        } else {
            SHELF_GAP
        }

        // ONE height, honoured by the paginator AND the renderer.
        //
        // The recurring bug in this project is an estimate that computes
        // independently of what draws it. So a board block is measured here
        // out of named constants, and the renderer is given the same numbers
        // to lay out in — the caption box is FIXED at [captionHeight]
        // rather than sized by its text, which is also what keeps every
        // progress line in a row on one baseline.
        val boardBlock = faceHeight + BOARD_TOP_PAD + BOARD_EDGE +
            CAPTION_TOP_PAD + captionHeight

        // A zero step is an infinite grid. boardBlock is a sum of positive
        // constants so it cannot be zero, but maxHeight can be on the first
        // pass, and a page holding no boards would never draw one.
        val perPage = ((usable + SHELF_SPACING) / (boardBlock + SHELF_SPACING))
            .toInt().coerceAtLeast(1)

        // The new-book slot is the FIRST cell, not the last. Last would mean
        // hunting for it three pages in once the shelf fills; first means it
        // is always the same cell on the first page, however many books pile
        // up behind it. It can afford the best position because it is drawn
        // as an outline rather than a filled button — the eye goes to the
        // covers, which carry ink, and reads the slot as the gap on the
        // shelf that it is.
        val cells: List<CourseSummary?> = listOf<CourseSummary?>(null) + summaries
        val pages = cells.chunked(columns).chunked(perPage)

        var page by remember { mutableStateOf(0) }
        val lastPage = (pages.size - 1).coerceAtLeast(0)
        val current = page.coerceIn(0, lastPage)
        val turn: (Boolean) -> Unit = { forward ->
            page = (current + if (forward) 1 else -1).coerceIn(0, lastPage)
        }

        // The side buttons. Every other paged screen claims them; the shelf
        // was the one place they did nothing.
        DisposableEffect(lastPage, current) {
            val release = PageKeys.register { forward -> turn(forward) }
            onDispose { release() }
        }

        val widthPx = with(LocalDensity.current) { maxWidth.toPx() }
        val heightPx = with(LocalDensity.current) { maxHeight.toPx() }
        val swipePx = with(LocalDensity.current) { SHELF_SWIPE.toPx() }

        // The slack a page cannot turn into another board is SPREAD between
        // the boards, not left in a heap at the foot.
        //
        // At four across the cover is constrained by the WIDTH — 137 dp — so
        // a board block comes to 263 and two of them leave 116 dp over. A
        // third needs 285, and buying one would mean covers around 96 dp,
        // which MIN_FACE_WIDTH refuses because that is decoration again. So
        // the leftover is real and unavoidable; all that is in question is
        // where it sits, and piled at the bottom it reads as a page that ran
        // short rather than a shelf with air in it.
        val slack = (usable - (boardBlock * perPage + SHELF_SPACING * (perPage - 1)))
            .coerceAtLeast(0.dp)
        val boardGap = SHELF_SPACING + (if (perPage > 1) slack / (perPage - 1) else 0.dp)

        Column(
            modifier = Modifier
                .fillMaxSize()
                // The same band geometry the reader uses, from the same
                // function: the outer quarter each side turns, the middle is
                // inert. There is no menu band here, so it is passed as zero.
                .pointerInput(lastPage, current) {
                    detectTapGestures { offset ->
                        when (tapZoneFor(offset.x, offset.y, widthPx, heightPx, 0f)) {
                            TapZone.PREV -> turn(false)
                            TapZone.NEXT -> turn(true)
                            else -> Unit
                        }
                    }
                }
                .pointerInput(lastPage, current) {
                    var travelled = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { travelled = 0f },
                        onDragEnd = {
                            // Drag left to go forward, following the page you
                            // are pulling across, as a paper book does.
                            if (travelled <= -swipePx) turn(true)
                            if (travelled >= swipePx) turn(false)
                        },
                    ) { _, amount -> travelled += amount }
                },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(boardGap)) {
                pages.getOrNull(current)?.forEach { board ->
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(columnGap),
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            board.forEach { summary ->
                                if (summary == null) {
                                    NewBookSlot(faceWidth, faceHeight, onNewCourse)
                                } else {
                                    BookFace(
                                        cover = covers[summary.slug],
                                        title = summary.title,
                                        width = faceWidth,
                                        height = faceHeight,
                                        lastRead = summary.slug == lastReadSlug,
                                        pennantColor = accents[summary.slug] ?: Ink,
                                        // Long-press to remove. A bin beside
                                        // every cover is a destructive target
                                        // permanently on screen, on a device
                                        // held with a stylus — and it was the
                                        // ONLY way out of a book, so it moves
                                        // rather than going.
                                        modifier = Modifier.combinedClickable(
                                            onClick = { onOpenCourse(summary.slug) },
                                            onLongClick = { onRemove(summary) },
                                        ),
                                    )
                                }
                            }
                        }
                        Board()
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(columnGap),
                            modifier = Modifier.padding(top = CAPTION_TOP_PAD),
                        ) {
                            board.forEach { summary ->
                                Column(
                                    modifier = Modifier
                                        .width(faceWidth)
                                        .height(captionHeight),
                                ) {
                                    // PROGRESS ABOVE THE TITLE, which is the
                                    // app's own block treatment turned on a
                                    // book: a small label sitting on a rule
                                    // with the body beneath it. It also puts
                                    // the title last, so the eye finishes on
                                    // the book's name rather than on its
                                    // bookkeeping.
                                    // The slot reserves this line too, or its
                                    // words sit a line above every title
                                    // beside it. A SPACE rather than a Spacer
                                    // of some guessed height: the same style
                                    // reserves exactly the same line, and
                                    // stays right if the style changes.
                                    val started = summary?.currentChapterN != null
                                    Text(
                                        text = summary?.let { shelfLine(it) } ?: " ",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (started) Ink else Muted,
                                    )
                                    Text(
                                        text = summary?.let { shelfTitle(it.title) }
                                            ?: stringResource(R.string.add_a_book),
                                        style = MaterialTheme.typography.titleSmall,
                                        // Two lines ALLOWED, not reserved.
                                        //
                                        // Reserving them aligned every
                                        // progress line across a row, and
                                        // bought that with a visible hole
                                        // between a one-line title and its
                                        // own progress line — a gap INSIDE
                                        // one book's caption, to tidy up a
                                        // row nobody reads as a row. The
                                        // slack belongs at the bottom of the
                                        // fixed box instead, where it shows
                                        // as space between books rather than
                                        // as a break in one.
                                        //
                                        // Two of them still matter: a title
                                        // the subtitle-cut could not shorten
                                        // arrives whole rather than
                                        // ellipsising to "Understanding
                                        // Distributed C...", which names
                                        // four different books.
                                        maxLines = SHELF_TITLE_LINES,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            // Hidden at one page, like the bookmark: a page count on a shelf
            // with one page answers a question nobody asked.
            Box(modifier = Modifier.fillMaxWidth().height(PAGEFOOT_HEIGHT)) {
                if (pages.size > 1) {
                    Text(
                        text = "${current + 1} / ${pages.size}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Muted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().align(Alignment.Center),
                    )
                }
            }
        }
    }
}
/**
 * The board the books stand on: one rule, directly under the covers.
 *
 * Tried the other way round — a hairline here and the heavy rule below the
 * caption, so the rule closed the whole unit instead of dividing a cover
 * from its own title. Reverted on 2026-11-18 after seeing both on the panel:
 * the heavy rule under the covers is what reads as a SHELF, and moving it
 * under the caption turned it into a divider between rows.
 */
@Composable
private fun Board() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(top = BOARD_TOP_PAD)
            .height(BOARD_EDGE)
            .background(Ink),
    )
}

/**
 * The gap on the shelf where another book would go.
 *
 * THE SAME CARD [BookFace] draws for a book with no picture yet, carrying a
 * "+" where that one carries an initial. It was a DASHED box, which is a
 * form-field idiom — "drop a file here" — and at a cover's size it was a few
 * hundred little marks in the most prominent cell on the screen. A plain
 * hairline is quieter, and it is already this app's way of drawing a book
 * without a cover, which is exactly what a new book is.
 *
 * The glyph is sized like that card's letter for the same reason: at 48 sp
 * the cell read as an empty frame rather than as an object.
 */
@Composable
private fun NewBookSlot(width: Dp, height: Dp, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .border(width = 1.dp, color = Hairline)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text("+", fontFamily = FontFamily.Serif, fontSize = 64.sp, color = Muted)
    }
}

/**
 * The most books a board may hold, however wide the screen.
 *
 * A ceiling on DENSITY, not on width. [MIN_FACE_WIDTH] already stops covers
 * shrinking; this stops a very wide screen turning into a contact sheet.
 *
 * Four rather than three because the 7" panel never reaches it — 626 dp of
 * usable width gives three — while a 10" one would otherwise sit at three
 * enormous covers and waste the screen. COMPUTED, not measured: there is no
 * 10" device here. See the shelf notes before trusting the number.
 */
private const val SHELF_MAX_COLUMNS = 4
private val SHELF_GAP = 26.dp
private val BOARD_EDGE = 2.dp
private val BOARD_TOP_PAD = 7.dp
private val CAPTION_TOP_PAD = 9.dp


/**
 * How many lines of a book's name the shelf will print.
 *
 * ONE NUMBER, read by the renderer's `maxLines` AND by the box that reserves
 * room for them. They were two — `maxLines = 2` against a height measured for
 * two lines at one font scale — and the box is the one that lost.
 */
private const val SHELF_TITLE_LINES = 2

/**
 * Headroom in the caption box, over and above the lines it holds.
 *
 * Not padding: the line heights already carry their leading. It is slack for
 * the rounding between three sp-defined lines and a dp-defined box, so a
 * descender on the last line is never shaved.
 */
private val CAPTION_SLACK = 2.dp

/** Below this the header cannot hold mark, tagline and Settings on one line. */
private val HEADER_ONE_LINE_MIN = 520.dp

/** Space between one board and the next. */
private val SHELF_SPACING = 22.dp

/** How far a finger must travel before it means "turn", not "wobble". */
private val SHELF_SWIPE = 48.dp

/**
 * Reserved for the page count, drawn or not. See the paginator.
 *
 * Taller than the text it holds, because the number is centred in it and the
 * slack becomes the air between the last board's edge and the page foot —
 * at 20 dp the heavy rule sat almost touching "1 / 2".
 */
private val PAGEFOOT_HEIGHT = 40.dp

/** Most boards worth stacking on one page before covers stop being pictures. */
private const val SHELF_MAX_ROWS = 3

/**
 * Below this a cover is decoration, not a picture — take fewer rows, or
 * fewer columns, instead.
 *
 * This and [ROW_FLOOR_SLACK] are the only numbers that decide how a shelf
 * lays out, which is what lets it travel: a phone takes two columns of
 * 168 dp, the 7" Boox three of 187, and a 10" panel four of about 202.
 * Nothing is tuned per device, because a constant tuned on one screen is a
 * bug on every other one.
 */
private val MIN_FACE_WIDTH = 150.dp

/**
 * How far under [MIN_FACE_WIDTH] a cover may go to buy another ROW, as a
 * share of it. 10% admits the phone's 141 dp two-row shelf and still refuses
 * the ~96 dp covers the floor was written against.
 */
private const val ROW_FLOOR_SLACK = 0.1f

/**
 * The name a book goes by on the shelf.
 *
 * A spine carries the TITLE; the subtitle lives on the cover and the title
 * page. A generated book is usually given both in one string — "Pen and
 * Paper Confidence: Drawing Real Life Without Looking for an Eraser" — and
 * at a cover's width that wraps to two lines or ellipsises to "Pen and Paper
 * Confi…", which identifies nothing.
 *
 * So the cut is made at the SUBTITLE, not at the column edge. Everything
 * else on the screen — the Contents, the reader, the export — keeps the full
 * title; this is the shelf's short name for it.
 *
 * The length guard is what stops the rule eating a title that simply
 * contains a colon early ("C: A Modern Approach"): a head too short to stand
 * on its own is not a title, so the whole string is kept and allowed to
 * ellipsise.
 */
internal fun shelfTitle(title: String): String {
    val head = title.split(':', '\u2014', '\u2013').first().trim()
    return if (head.length >= SHELF_TITLE_MIN) head else title.trim()
}

/** Shorter than this, the part before the colon is not a title on its own. */
private const val SHELF_TITLE_MIN = 10

/**
 * The order books stand in.
 *
 * NOT the order they were made in, which is what [CourseStore.list] hands
 * back and what the shelf used to show. A shelf is asked one question — where
 * was I? — and sorting by creation date answers a different one.
 *
 * Three ranks: the book last open, then anything started, then the rest; each
 * group keeps the store's own newest-first order underneath. Only the first
 * rank needs a pointer on disk, and that pointer already exists for cold
 * starts.
 */
internal fun shelfOrder(
    summaries: List<CourseSummary>,
    lastReadSlug: String?,
): List<CourseSummary> = summaries.sortedBy { summary ->
    when {
        summary.slug == lastReadSlug -> 0
        summary.currentChapterN != null -> 1
        else -> 2
    }
}

/**
 * The line under a book's title: how long it is, and how far in you are.
 *
 * The date it was created is gone from it. It answered a question nobody asks
 * of their own shelf, and the answer people do want — "where was I?" — was
 * not on this screen at all. Both numbers come from the book's own
 * course.json, so every book on the shelf can say where it is up to; the
 * marker used to come from one root-level pointer and could therefore only
 * ever be right about the last book opened.
 */
private fun shelfLine(summary: CourseSummary): String {
    val chapters = "${summary.chapterCount} chapters"
    val current = summary.currentChapterN
    return when {
        current != null -> "$chapters · reading ${current}"
        // A book that was never opened is NOT STARTED, however much of it has
        // been generated. There used to be a "finished" rung here, keyed on
        // every chapter being DONE — but DONE means WRITTEN, not read, and
        // currentChapterN is non-null for any book that has been opened at
        // all, a finished one included. So that rung could only ever fire for
        // a fully-generated book nobody had opened, and said "finished" about
        // it. The bundled manual ships in exactly that state, which is how it
        // was found. Telling a reader they have finished the one book meant
        // to teach them the app is the worst case of a wrong label.
        else -> "$chapters · not started"
    }
}

/**
 * A book's face on the shelf: its first drawn chapter picture, or its initial
 * lettered on a plain card while it has none.
 *
 * Portrait, cropped from the 4:3 the pictures are drawn at, because a book is
 * portrait and a shelf of landscape rectangles does not read as books. The
 * crop takes the middle, which is where the house style puts the subject —
 * "ZOOM IN CLOSE, the subject fills the frame" — so the sides it loses are
 * the empty ones.
 *
 * The lettered fallback is not a placeholder to be replaced later. A book
 * with no chapter written yet HAS no picture, and an initial on a bordered
 * card is what an unjacketed book looks like anyway.
 */
@Composable
private fun BookFace(
    cover: ImageBitmap?,
    title: String,
    width: Dp,
    height: Dp,
    /** The book last open: it wears the bookmark pennant. */
    lastRead: Boolean = false,
    /** The book's accent, [Ink] for a grey book. */
    pennantColor: Color = Ink,
    modifier: Modifier = Modifier,
) {
    // Every face wears the same hairline. A heavier frame on the active book
    // was tried and taken off: at a cover's size a 2 dp box reads as a
    // SELECTION, which is a state the reader did not put it in, and it
    // out-shouted the drawing inside it. What marks the book being read is
    // quieter and already enough — it stands first, and its progress line is
    // set in ink while the others stay muted.
    val face = modifier
        .width(width)
        .height(height)
        .border(width = 1.dp, color = Hairline)

    Box(modifier = face, contentAlignment = Alignment.Center) {
        if (cover != null) {
            Image(
                bitmap = cover,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        } else {
            Text(
                text = title.trim().take(1).uppercase(),
                fontFamily = FontFamily.Serif,
                fontSize = 72.sp,
                color = Muted,
                textAlign = TextAlign.Center,
            )
        }
        if (lastRead) {
            BookmarkPennant(
                width = width * PENNANT_WIDTH_FRACTION,
                height = width * PENNANT_WIDTH_FRACTION * PENNANT_RATIO,
                outline = PENNANT_OUTLINE,
                color = pennantColor,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = width * PENNANT_RIGHT_MARGIN_FRACTION),
            )
        }
    }
}

/**
 * How wide the shelf's pennant is, as a fraction of a cover.
 *
 * It replaced a filled triangle — a dog-ear, turned down the way a person
 * folds paper to say "I am here". That was the right IDEA and the wrong
 * SYMBOL, and the difference only shows once you ask what a reader has to
 * learn. The fold meant nothing until this shelf taught it; the pennant is
 * the one the reader has already met in the header of every bookmarked page,
 * and a ribbon standing out of one book on a shelf is what a room full of
 * paper books has always used to answer *where was I*.
 *
 * MEASURED like the fold before it, by counting the cover's own ink the mark
 * paints over, in the top 22% of the face where the manual's hand-lettered
 * title sits (`how-zhuzha-works/cover.jpg`, at 7" panel scale). Placement
 * mattered more than size, because a pennant hangs DOWN into the picture
 * where a fold only bites a corner:
 *
 *     flush right     147 px of 5993   2.45%     <- this
 *     inset 6 dp      228 px           3.80%
 *     inset 14 dp     323 px           5.39%
 *     inset 22 dp     296 px           4.94%
 *     (the old fold   105 px           1.75%)
 *
 * So flush into the corner is both the cheapest and the only placement that
 * does not hang through the middle of a title, and the pennant costs about
 * seven tenths of a point more than the shape it replaces. That is the price
 * of a mark that means something, and it is worth it.
 */
private const val PENNANT_WIDTH_FRACTION = 21f / 187f

/** Its proportions are the reader's own: 14 wide by 20 tall. */
private const val PENNANT_RATIO = 20f / 14f

/**
 * How far in from the right edge it stands.
 *
 * Flush into the corner is the cheapest placement and it looked jammed, which
 * no measurement was going to say. A fraction rather than a fixed dp, so the
 * mark scales as one piece with the cover the way its width already does —
 * covers run from 137 dp to about 202 dp across the devices this has to fit.
 *
 * The number is NOT read off the damage count, and that is deliberate. On the
 * manual's cover the cost runs 2.45% flush, 3.09% at 3 dp, 4.07% at 5 dp and
 * 3.80% at 8 dp — it goes back DOWN, because the pennant is sliding across
 * letterforms and happens to land in a gap. A figure that moves with one
 * cover's typography cannot choose a constant for every cover.
 */
private const val PENNANT_RIGHT_MARGIN_FRACTION = 6f / 187f

/**
 * The paper border that lifts it off the artwork.
 *
 * The shelf needs one and the reader does not: the header pennant stands on
 * a blank page, this one stands on a drawing. An OUTLINE works here where a
 * white halo round a complex shape did not — that was tried with Zhuzha's own
 * head reversed out of the fold, and the halo that made her legible also ate
 * the picture round her, punching holes through "WORKS" that read as a
 * rendering fault. A simple shape gives a clean band instead of a ragged hole.
 */
private val PENNANT_OUTLINE = 1.5.dp

/** Portrait, in the proportions of a paperback. Height follows width. */
private const val FACE_RATIO = 60f / 44f

/**
 * Decodes a picture down to shelf size.
 *
 * Downsampled while reading rather than after: the source is a 1K square from
 * the image model, and decoding a dozen of those at full size to draw them at
 * 44dp would cost tens of megabytes for pictures nobody can see the detail of.
 * `inSampleSize` halves per step, so this asks the decoder for the smallest
 * power-of-two reduction that still covers the face.
 */
private fun thumbnail(file: File?, colour: Boolean): ImageBitmap? {
    if (file == null || !file.isFile) return null
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= FACE_DECODE_PX) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        decodePicture(file.absolutePath, colour, options)
    }.getOrNull()
}

/** Roughly the widest a face is drawn on the densest screen we target.
 *  A 191 dp cover on the Boox (300 dpi) is ~358 px, so 160 was a blur. */
private const val FACE_DECODE_PX = 420

/**
 * A plain-English inventory of what deleting a course destroys, for the
 * confirm dialog. Only counts what actually exists — a course with nothing in
 * it yet reads as an empty string rather than a row of zeroes.
 */
private fun describeLoss(store: CourseStore, slug: String): String {
    val course = store.load(slug) ?: return ""
    val written = course.chapters.count { it.status != ChapterStatus.PENDING }
    val questions = course.annotations.count { it.kind == "ask" }
    val notes = course.annotations.size - questions
    val inked = store.chaptersWithInk(slug).size
    val parts = buildList {
        if (written > 0) add(if (written == 1) "1 written chapter" else "$written written chapters")
        if (notes > 0) add(if (notes == 1) "1 note" else "$notes notes")
        if (questions > 0) add(if (questions == 1) "1 question" else "$questions questions")
        if (course.bookmarks.isNotEmpty()) {
            val n = course.bookmarks.size
            add(if (n == 1) "1 bookmark" else "$n bookmarks")
        }
        if (inked > 0) add(if (inked == 1) "ink on 1 chapter" else "ink on $inked chapters")
    }
    return when (parts.size) {
        0 -> ""
        1 -> parts.first()
        else -> parts.dropLast(1).joinToString(", ") + " and " + parts.last()
    }
}

/**
 * How much of the launcher foreground's 108 viewport the head actually
 * occupies.
 *
 * The drawable is sized for a LAUNCHER: every point of ink is kept within
 * radius 35 of the centre so no mask can cut her ear tips, which leaves about
 * a quarter of the box empty on each side. That padding is right under a
 * launcher's mask and wrong beside a word — drawn at face value she sits in a
 * pool of whitespace with the wordmark pushed away from her.
 *
 * The number is the drawable's own, written in its header: the head measures
 * 52.8 across that 108 viewport. Scaling by its reciprocal fills the box with
 * the head and leaves the one copy of the path the one copy of the path.
 */
private const val LAUNCHER_HEAD_FILL = 52.8f / 108f

/**
 * Her head, beside the wordmark, on the one screen that is the APP rather
 * than a book.
 *
 * "Zhuzha" is a coined word and remembers nothing on its own, which is why
 * the name and the icon were chosen together — the face is what carries the
 * recognition. The shelf is where the app signs its own name; a book's own
 * pages stay the book's.
 *
 * No description: the app's name is the Text sitting right beside it, and a
 * screen reader saying "Zhuzha Zhuzha" is worse than it saying it once.
 *
 * Flat black on white, so there is nothing here for e-ink to dither.
 */
@Composable
private fun ZhuzhaMark(size: Dp, modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(R.drawable.ic_launcher_foreground),
        contentDescription = null,
        modifier = modifier
            .size(size)
            // Scale rather than crop: the viewport around her is transparent,
            // so enlarging it past the box draws nothing extra — the head
            // alone grows to fill the space the box reserved.
            .scale(1f / LAUNCHER_HEAD_FILL),
    )
}


/** One way to add a book: its name, and a line saying what it is. */
@Composable
private fun AddChoice(label: String, hint: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            Text(label, fontFamily = FontFamily.Serif, fontSize = 16.sp, color = Ink)
            Text(hint, fontFamily = FontFamily.Serif, fontSize = 13.sp, lineHeight = 18.sp, color = Muted)
        }
    }
}

/**
 * What became of an EPUB import, asked of [EpubImports] rather than told —
 * the reader may have left the shelf and come back while it ran.
 */
@Composable
private fun ImportOutcome(onOpenCourse: (String) -> Unit) {
    val body: @Composable (String) -> Unit = { text ->
        Text(text, fontFamily = FontFamily.Serif, fontSize = 14.sp, lineHeight = 20.sp)
    }
    when (val s = EpubImports.state) {
        ImportState.Idle -> Unit
        ImportState.Working -> if (!EpubImports.progressHidden) InkChoiceDialog(
            title = stringResource(R.string.importing),
            // Nothing to cancel: Later only hides this, the work finishes and
            // the shelf hears of it.
            onDismiss = { EpubImports.hideProgress() },
            dismissLabel = stringResource(R.string.later),
        ) { body(stringResource(R.string.importing_body)) }
        is ImportState.Done -> InkDialog(
            title = stringResource(R.string.imported_title),
            onDismiss = { EpubImports.acknowledge() },
            confirmLabel = stringResource(R.string.open),
            onConfirm = {
                EpubImports.acknowledge()
                onOpenCourse(s.slug)
            },
            dismissLabel = stringResource(R.string.later),
        ) { body(stringResource(R.string.imported_body, s.title)) }
        is ImportState.Refused, ImportState.Failed -> InkChoiceDialog(
            title = stringResource(R.string.import_failed_title),
            onDismiss = { EpubImports.acknowledge() },
            dismissLabel = stringResource(R.string.ok),
        ) {
            body(
                stringResource(
                    when ((s as? ImportState.Refused)?.reason) {
                        ImportRefusal.DRM -> R.string.import_refused_drm
                        ImportRefusal.NOT_AN_EPUB -> R.string.import_refused_not_epub
                        ImportRefusal.TOO_LARGE -> R.string.import_refused_too_large
                        ImportRefusal.NO_TEXT -> R.string.import_refused_no_text
                        null -> R.string.import_failed_storage
                    },
                ),
            )
        }
    }
}
