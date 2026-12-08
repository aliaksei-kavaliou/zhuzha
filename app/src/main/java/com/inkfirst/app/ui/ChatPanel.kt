package com.inkfirst.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.inkfirst.app.R
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkfirst.app.data.ApiKeyStore
import com.inkfirst.app.data.geminiErrorLabel
import com.inkfirst.app.data.rememberCourseStore
import com.inkfirst.core.Course
import com.inkfirst.core.KtorGeminiClient
import com.inkfirst.core.PersistedChapter
import com.inkfirst.core.QaGenerator
import com.inkfirst.core.QaTranscript
import com.inkfirst.core.ReportedContent
import com.inkfirst.core.parseInlines
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime

@Composable
fun ChatPanel(
    course: Course,
    chapter: PersistedChapter,
    chapterMarkdown: String,
    initialSelection: String?,
    onClose: () -> Unit,
    /**
     * A question about [initialSelection] was asked AND answered, and the
     * exchange is now in the chapter's Q&A.
     *
     * The page's mark is written from here rather than when this panel opens.
     * Opening it is not asking anything: a reader who selects a passage,
     * reads it again in the panel and closes it has changed their mind, and
     * used to be left with an underline and a margin glyph pointing at a
     * question that was never asked.
     */
    onAsked: () -> Unit = {},
    /**
     * The reader's type size, so the transcript is set at the size the book
     * beside it is set at.
     *
     * The panel is where a chapter is explained, and it was the one place in
     * the app that ignored the setting the whole reading UI turns on: a
     * reader who grew the type because the page was hard to read got the
     * answer about that page at 15 sp regardless.
     *
     * It reaches the TRANSCRIPT only — the passage, the question, the answer
     * and the feed's own asides. The header, the input box and the buttons
     * are controls, and controls are chrome: the same line the book-chrome
     * rule draws between what gets typeset and what is a control.
     */
    fontScale: Float = 1f,
    /**
     * The reader's line spacing, for the same reason. Reported 2026-11-28:
     * the panel followed the type SIZE from a smaller base (15 sp against
     * the page's 18) and ignored spacing entirely, so a reader who had grown
     * the book to read it still met a smaller, tighter answer.
     */
    lineSpacing: Float = 1f,
) {
    val context = LocalContext.current
    val store = rememberCourseStore()
    val apiKeyStore = remember { ApiKeyStore(context) }
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()

    var historyRaw by remember(chapter.slug) { mutableStateOf(store.readQa(course.slug, chapter.slug)) }
    var input by remember(chapter.slug) { mutableStateOf("") }
    var pending by remember(chapter.slug) { mutableStateOf(false) }
    var error by remember(chapter.slug) { mutableStateOf<String?>(null) }
    /** The answer being reported, if any — see [ReportDialog]. */
    var reportingAnswer by remember(chapter.slug) { mutableStateOf<String?>(null) }
    val selection = initialSelection?.trim()?.takeIf { it.isNotEmpty() }

    LaunchedEffect(chapter.slug) {
        historyRaw = store.readQa(course.slug, chapter.slug)
    }

    val feed = remember(historyRaw, course.annotations, chapter.slug, selection) {
        QaTranscript.feed(
            qaMarkdown = historyRaw,
            annotations = course.annotations,
            chapterSlug = chapter.slug,
            pendingSelection = selection,
            // A timestamp, not a date: the passage just marked has to sort
            // AFTER everything recorded earlier today, and a bare date ties
            // with all of them.
            today = LocalDateTime.now().withNano(0).toString(),
        )
    }

    /**
     * The feed is laid out bottom-up, so the newest turn is where the list
     * already rests and opening the panel scrolls by exactly nothing.
     *
     * The first version scrolled to the bottom after layout instead. It landed
     * in the right place, but the move itself was visible — text crawling up
     * out of the dither, as if rising out of sand. On e-ink a scroll is not
     * a cheap way to reach a position; not
     * needing to move is.
     */
    val listState = rememberLazyListState()

    /**
     * The feed moves a screenful at a time, and never under a dragging finger.
     *
     * Dragging is the thing e-ink cannot do: every intermediate frame is a
     * partial panel update and the result crawls. Boox's own settings app does
     * the same, so it is the display, not us. The reading view answered this by
     * paginating; this is that answer in a smaller place. One viewport per
     * press, with a tenth of a screen of overlap so the eye has a line to land
     * on.
     */
    var viewportPx by remember { mutableStateOf(0) }
    /**
     * Move one screenful toward older or newer turns.
     *
     * The list is reversed, so scrolling FORWARD (a positive delta) walks
     * toward higher indices, which are the older turns rendered above. Naming
     * the axis rather than passing a bare sign is deliberate: the first
     * version took a direction int, and the arrows that called it were wired
     * backwards precisely because "+1" said nothing about which way that was.
     */
    val showOlder: () -> Unit = {
        scope.launch { listState.scrollBy((viewportPx * 0.9f).coerceAtLeast(1f)) }
    }
    val showNewer: () -> Unit = {
        scope.launch { listState.scrollBy(-(viewportPx * 0.9f).coerceAtLeast(1f)) }
    }

    val apiKey = apiKeyStore.getApiKey().orEmpty()
    val model = apiKeyStore.getModelName()

    // The Boox side buttons, mapped as they are in the reader: up goes back
    // through the transcript, down goes forward. Consumed here (returning
    // true) so they neither reach the reader underneath and turn book pages
    // behind the panel, nor raise Android's volume popup.
    val keyFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { keyFocus.requestFocus() }
    // And claimed at the Activity's door as well, which is what actually
    // stops the volume slider: a Compose key handler only fires while its
    // subtree holds focus, and this panel loses focus to its own text field
    // the moment the reader starts typing. Registered last, so it outranks
    // the reader underneath — see [PageKeys].
    val movePanel = rememberUpdatedState<(Boolean) -> Unit> { forward ->
        if (forward) showNewer() else showOlder()
    }
    DisposableEffect(Unit) {
        val release = PageKeys.register { forward -> movePanel.value(forward) }
        onDispose(release)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            // THE KEYBOARD COVERS THE INPUT WITHOUT THIS, and the manifest's
            // `windowSoftInputMode="adjustResize"` does NOT help.
            //
            // Going edge-to-edge on 2026-10-02 set decorFitsSystemWindows to
            // false, which is what lets the status bar overlay the page
            // instead of repaginating it. The same flag also stops the window
            // resizing for the IME, so adjustResize became inert and every
            // screen with a text field has to pad for the keyboard itself.
            // Settings happened to survive because it was given imePadding on
            // 2026-09-21 for an unrelated reason; nothing else was.
            //
            // Reported here first because this is the panel you type into
            // most: "I do not see what I'm typing."
            .imePadding()
            .background(Paper)
            .focusRequester(keyFocus)
            .focusable()
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.VolumeUp, Key.PageUp, Key.DirectionUp -> { showOlder(); true }
                    Key.VolumeDown, Key.PageDown, Key.DirectionDown -> { showNewer(); true }
                    else -> false
                }
            }
            .pointerInput(Unit) {
                // Tap outside inputs dismisses the IME so the Ask button stays
                // reachable — but clearFocus() unfocuses EVERYTHING, this Box
                // included, and a Compose key handler only hears keys while
                // something in its subtree has focus. Without the re-request
                // the side buttons stopped being consumed after the first tap
                // and Android's volume popup came up instead.
                detectTapGestures {
                    focusManager.clearFocus()
                    keyFocus.requestFocus()
                }
            },
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
            ) {
                TextButton(onClick = onClose) { Text("← " + stringResource(R.string.close), color = Ink) }
                Spacer(Modifier.weight(1f))
                // Says the gesture exists, and only while there is somewhere
                // to go. Not a control — the feed is moved by swiping it,
                // which is the app's own idiom (the reader turns pages on a
                // horizontal drag and changes chapter on a vertical one).
                if (listState.canScrollForward || listState.canScrollBackward) {
                    // Words, not arrows. An arrow has to be guessed at — does
                    // it move the viewport or the content — and that guess is
                    // exactly what went wrong with the first pair. "Older" and
                    // "newer" name the axis and cannot be read backwards.
                    TextButton(onClick = showOlder) {
                        Text(stringResource(R.string.older), color = Ink)
                    }
                    TextButton(onClick = showNewer) {
                        Text(stringResource(R.string.newer), color = Ink)
                    }
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = "Ch ${chapter.n} · Q&A",
                    style = MaterialTheme.typography.bodySmall.copy(color = Muted),
                )
            }
            HorizontalDivider(color = Hairline)

            // The feed, flattened to rows so it can be laid out bottom-up.
            // Built oldest-first here and handed to the list reversed, which
            // is what puts the newest turn at the resting position.
            val rows = buildList {
                if (feed.isEmpty()) {
                    add(ChatRow.Note("Type a question about this chapter and tap Ask."))
                }
                feed.forEachIndexed { i, turn ->
                    if (i > 0) add(ChatRow.Rule)
                    when (turn) {
                        is QaTranscript.Entry.Marked -> add(ChatRow.Passage(turn.passage))
                        is QaTranscript.Entry.Asked -> {
                            turn.passage?.let { add(ChatRow.Passage(it)) }
                            add(ChatRow.Question(turn.question))
                            if (turn.answer.isNotBlank()) add(ChatRow.Answer(turn.answer))
                        }
                    }
                }
                // Only under a passage with nothing after it — the one just
                // selected. Says what to do next without labelling every older
                // unasked passage as unfinished business.
                //
                // It used to go on: "or leave it, and the book will note you
                // stopped here." True when a mark was written the moment this
                // panel opened; a promise the app no longer keeps. Closing
                // without asking now leaves the page clean. The sentence also
                // has to fit a passage marked long ago and reopened, where
                // something IS kept — so it says neither, and just points at
                // the box.
                if (feed.lastOrNull() is QaTranscript.Entry.Marked && !pending) {
                    add(ChatRow.Note("Ask about this passage below."))
                }
                if (pending) add(ChatRow.Thinking)
                error?.let { add(ChatRow.Problem(it)) }
            }

            // The newest row is index 0 of the reversed list, rows.last().
            val newestAnswer = (rows.lastOrNull() as? ChatRow.Answer)?.text

            // A new turn arrives at index 0 of the reversed list, which is
            // exactly where the list is already sitting — so the first scroll
            // is a no-op in the common case and only does work if the reader
            // had paged up to read something older.
            //
            // But "sitting at index 0" means the BOTTOM of the newest row is
            // at the bottom of the panel, and an answer taller than the panel
            // then opened on its last lines (Aliaksei, 2026-12-07). Putting
            // the ANSWER's first line at the top fixed that and cut it off
            // from what it answers (seen on the Boox, 2026-12-08). So when the
            // turn does not fit, its START goes to the top: the question, and
            // the passage above it too while those two take no more than half
            // the panel — a long passage would push the answer off the page,
            // and the answer is what the reader is waiting for. Paging down
            // (showNewer) reads on from there.
            //
            // Keyed on the answer text as well as the count: the answer
            // REPLACES the "Thinking…" row, so the count does not change when
            // it lands and a count-only key never saw it arrive.
            LaunchedEffect(rows.size, newestAnswer) {
                listState.scrollToItem(0)
                if (newestAnswer == null) return@LaunchedEffect

                // A row's height exists only once it has been measured, so
                // wait for a layout holding the row rather than guess. The
                // reversed list lays out upward from the index it rests on,
                // so resting on 0 measures the answer and resting on 1
                // measures the question and the passage above it.
                suspend fun sizesFrom(index: Int): Map<Int, Int> =
                    snapshotFlow { listState.layoutInfo }
                        .first { layout -> layout.visibleItemsInfo.any { it.index == index } }
                        .visibleItemsInfo.associate { it.index to it.size }

                val layout = listState.layoutInfo
                val room = layout.viewportSize.height -
                    layout.beforeContentPadding - layout.afterContentPadding
                val gap = layout.mainAxisItemSpacing
                val sizes = sizesFrom(0).toMutableMap()
                val answer = sizes.getValue(0)
                // Short enough to sit under its question as things stand.
                if (answer + gap + (sizes[1] ?: Int.MAX_VALUE / 2) <= room) return@LaunchedEffect

                if (1 !in sizes || 2 !in sizes) {
                    listState.scrollToItem(1)
                    sizes += sizesFrom(1)
                }
                // rows.last() is index 0, so index i is rows[size - 1 - i].
                val passageAbove = rows.getOrNull(rows.size - 3) is ChatRow.Passage
                val question = sizes[1] ?: 0
                val passage = sizes[2] ?: 0
                val top = if (passageAbove && question + gap + passage <= room / 2) 2 else 1

                // How much of the turn to push below the bottom edge so that
                // row `top` begins at the top of the panel. A scroll offset is
                // measured within ONE row, so walk the rows from the newest
                // until the remainder falls inside one of them.
                var hide = (0..top).sumOf { sizes[it] ?: 0 } + gap * top - room
                var index = 0
                while (index < top && hide >= (sizes[index] ?: 0) + gap) {
                    hide -= (sizes[index] ?: 0) + gap
                    index++
                }
                listState.scrollToItem(index, hide.coerceAtLeast(0))
            }

            LazyColumn(
                state = listState,
                // Bottom-up. Index 0 is the newest row and renders last.
                reverseLayout = true,
                // The finger does not drag this; the header arrows move it.
                userScrollEnabled = false,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onSizeChanged { viewportPx = it.height }
                    .pointerInput(Unit) {
                        // Swipe as a TRIGGER, not a drag. Nothing follows the
                        // finger — the feed jumps one screenful when the
                        // contact ends — so the panel repaints once instead of
                        // smearing through every intermediate position, which
                        // is the whole reason this app refuses scrolling.
                        //
                        // Direction is direct manipulation, the way paper
                        // works: push the content DOWN and what was above it
                        // (older) comes into view; push UP and you travel
                        // toward the newest. Same threshold as the reader's
                        // vertical drag, since accidental vertical movement is
                        // commoner than horizontal.
                        val thresholdPx = 80.dp.toPx()
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            var totalDy = 0f
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: break
                                if (!change.pressed) {
                                    // A long-press that became a text
                                    // selection is consumed by the
                                    // SelectionContainer and is not a swipe.
                                    if (!change.isConsumed) {
                                        if (totalDy >= thresholdPx) showOlder()
                                        else if (totalDy <= -thresholdPx) showNewer()
                                    }
                                    break
                                }
                                totalDy += change.positionChange().y
                            }
                        }
                    },
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(rows.size) { i ->
                    when (val row = rows[rows.size - 1 - i]) {
                        is ChatRow.Passage -> PassageTurn(row.text, fontScale, lineSpacing)
                        is ChatRow.Question -> QuestionTurn(row.text, fontScale, lineSpacing)
                        is ChatRow.Answer ->
                            AnswerTurn(row.text, fontScale, lineSpacing) { reportingAnswer = row.text }
                        is ChatRow.Note -> Text(
                            text = row.text,
                            fontFamily = FontFamily.Serif,
                            fontStyle = FontStyle.Italic,
                            fontSize = 16.sp * fontScale,
                            color = Muted,
                        )
                        is ChatRow.Problem -> Text(
                            text = row.text,
                            fontFamily = FontFamily.Serif,
                            fontSize = 16.sp * fontScale,
                            color = MaterialTheme.colorScheme.error,
                        )
                        ChatRow.Thinking -> Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.width(18.dp).height(18.dp).padding(end = 8.dp),
                                color = Ink,
                                strokeWidth = 2.dp,
                            )
                            Text(
                                text = "Thinking…",
                                fontFamily = FontFamily.Serif,
                                fontStyle = FontStyle.Italic,
                                fontSize = 16.sp * fontScale,
                                color = Muted,
                            )
                        }
                        ChatRow.Rule -> HorizontalDivider(color = Hairline)
                    }
                }
            }

            HorizontalDivider(color = Hairline)
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                    placeholder = { Text(stringResource(R.string.ask_a_question)) },
                    enabled = !pending,
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    enabled = !pending && input.isNotBlank() && apiKey.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = Ink),
                    onClick = {
                        val question = input.trim()
                        focusManager.clearFocus()
                        pending = true
                        error = null
                        scope.launch {
                            try {
                                KtorGeminiClient().use { client ->
                                    val answer = QaGenerator(client, model).answer(
                                        course = course,
                                        n = chapter.n,
                                        chapterMarkdown = chapterMarkdown,
                                        selection = selection,
                                        question = question,
                                        apiKey = apiKey,
                                    )
                                    store.appendQa(
                                        courseSlug = course.slug,
                                        chapterSlug = chapter.slug,
                                        selection = selection,
                                        question = question,
                                        answer = answer,
                                        // The `## ` heading of the entry, and
                                        // the key the feed is ordered by — so
                                        // it carries the time of day. Still
                                        // plain ISO text in a file meant to
                                        // be read by a human in ten years.
                                        created = LocalDateTime.now().withNano(0).toString(),
                                    )
                                    // Only now: the mark on the page points at
                                    // an entry that exists. A failed call
                                    // writes no Q&A and so leaves no mark.
                                    onAsked()
                                    historyRaw = store.readQa(course.slug, chapter.slug)
                                    input = ""
                                    pending = false
                                }
                            } catch (e: Exception) {
                                error = geminiErrorLabel(e)
                                pending = false
                            }
                        }
                    },
                ) { Text(if (apiKey.isBlank()) "Set API key" else "Ask", color = Paper) }
            }
        }
    }

    // The report dialog, shared with the reader's menu. Reporting an ANSWER
    // rather than a page: same four reasons, same local file, and the record
    // says which of the three AI outputs it was about, because an offensive
    // answer is a QaGenerator problem where an offensive page is a chapter
    // prompt problem.
    reportingAnswer?.let { answer ->
        ReportDialog(
            what = ReportedContent.ANSWER,
            passage = answer,
            courseSlug = course.slug,
            courseTitle = course.title,
            chapterN = chapter.n,
            chapterTitle = chapter.title,
            blockIndex = chapter.lastBlockIndex.coerceAtLeast(0),
            today = LocalDate.now().toString(),
            onDismiss = { reportingAnswer = null },
        )
    }
}

/**
 * A passage the reader marked. The left rule is the whole signal — it reads as
 * a quotation at a glance on the panel, where an indent alone does not survive
 * the low contrast.
 */
@Composable
private fun PassageTurn(passage: String, fontScale: Float, lineSpacing: Float) {
    Row(modifier = Modifier.height(IntrinsicSize.Min)) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(Ink),
        )
        Spacer(Modifier.width(10.dp))
        SelectionContainer {
            Text(
                text = passage,
                fontFamily = FontFamily.Serif,
                fontStyle = FontStyle.Italic,
                fontSize = BOOK_BODY_SP.sp * fontScale,
                lineHeight = BOOK_LEADING_SP.sp * fontScale * lineSpacing,
                color = Ink,
            )
        }
    }
}

/** The question, in the sans face so it reads as the reader's own voice. */
@Composable
private fun QuestionTurn(question: String, fontScale: Float, lineSpacing: Float) {
    SelectionContainer {
        Text(
            text = question,
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp * fontScale,
            lineHeight = 26.sp * fontScale * lineSpacing,
            color = Ink,
        )
    }
}

/**
 * The answer, in the book's own serif.
 *
 * Inline Markdown is rendered rather than shown raw: the model returns
 * `**bold**` and backticked code routinely, and the panel used to print the
 * asterisks. Block structure (fences, lists) is deliberately left alone —
 * paragraphs are what answers are made of, and the reader's full block
 * renderer would drag chapter typography into a side panel.
 */
@Composable
private fun AnswerTurn(
    answer: String,
    fontScale: Float,
    lineSpacing: Float,
    onReport: () -> Unit,
) {
    if (answer.isBlank()) return
    Column {
        SelectionContainer {
            Text(
                text = renderInlines(parseInlines(answer)),
                fontFamily = FontFamily.Serif,
                fontSize = BOOK_BODY_SP.sp * fontScale,
                lineHeight = BOOK_LEADING_SP.sp * fontScale * lineSpacing,
                color = Ink,
            )
        }
        // Report sits on the ANSWER, which is where a bad one is freshest
        // and where a reader is most likely to want to flag it. It is the
        // second entry point rather than the only one: the chapters are the
        // bulk of what the model writes, so the reader's menu carries the
        // same dialog for a page. Play requires at least one of them to
        // exist — docs/play/ai-content-policy.md.
        //
        // Quiet, because an answer the reader is pleased with should not be
        // shouting about complaints: muted, small, and under the text.
        Text(
            text = stringResource(R.string.report),
            fontFamily = FontFamily.Serif,
            fontSize = 14.sp * fontScale,
            color = Muted,
            modifier = Modifier
                .padding(top = 6.dp)
                .clickable { onReport() },
        )
    }
}

/** One line of the feed. Flat, so the list can be laid out bottom-up. */
private sealed interface ChatRow {
    data class Passage(val text: String) : ChatRow
    data class Question(val text: String) : ChatRow
    data class Answer(val text: String) : ChatRow
    data class Note(val text: String) : ChatRow
    data class Problem(val text: String) : ChatRow
    data object Thinking : ChatRow
    data object Rule : ChatRow
}

/**
 * The page's body type, which the panel's passage and answer are set in —
 * the same numbers as the reader's `ParagraphBlock` (18 sp on 30 sp leading,
 * both times the reader's scale, the leading times their spacing). The panel
 * is a place to READ an explanation of the page, so it is set like the page.
 */
private const val BOOK_BODY_SP = 18f
private const val BOOK_LEADING_SP = 30f
