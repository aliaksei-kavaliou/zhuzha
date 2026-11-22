# Zhuzha

AI-generated study books for e-ink readers. Personal project by Aliaksei Kavaliou (info@zhuzha.app), GPL-3.0. This file is the handoff context for Claude Code sessions — read it fully before doing anything.

## The idea (elevator pitch)

Chat AI is a bad container for learning: answers scroll away, there's no pacing, no structure, no way to go back and forth. Zhuzha inverts this — the AI **compiles a book**, and the chat lives *around* the book instead of *being* the product.

The user says "I want to learn X, I have N minutes/day." The app (via Gemini API) generates a course outline, then chapters one at a time, in a pedagogical style chosen at course-creation time — either a built-in preset or one described in the user's own words. Presets ship in `:core` as named system-prompt templates:

- **headfirst-inspired** (default) — conversational, redundant on purpose, exercises every few pages, concrete-before-abstract. Inspired by the Head First pedagogy (do NOT use O'Reilly's "Head First" branding or trade dress; that's their IP).
- **textbook** — structured, formal, definition → example → practice.
- **practical** — minimal theory, code/hands-on heavy, project-oriented.
- **custom** — the user describes it ("told as a fairy tale"), and the sentence is expanded into a full instruction once, at creation, then stored in `course.json` and editable by hand. See design.md §3.

The chosen style key is stored in `course.json` and drives prompt selection for all generation calls. The user reads paginated chapters, selects text to ask the AI about it, takes notes (typed first, stylus handwriting later), and tracks progress chapter by chapter.

Name: **Zhuzha**, Aliaksei's dog — black with a white chest, which is the whole palette an e-ink screen has, and the launcher icon is her head. Nine rounds of naming proved every word that MEANS something is already somebody's app, so a coined one was the point. **It turns out not to be coined: *zhuzh* / *zhoosh* is British slang, out of Polari and popularised by *Queer Eye*, meaning to liven something up — "zhuzh it up" (learned 2026-11-19).** Harmless and arguably apt, and no weaker as a mark, since *Zhuzha* is still arbitrary for software. Recorded because the line used to claim the opposite. Renamed from InkFirst on 2026-10-12 (a real iOS app owns that name); `applicationId` is `app.zhuzha`, domain `zhuzha.app`. Dated entries below predate the rename and still say InkFirst — they are a record of what happened, not current naming.

## Target device & constraints

- Primary device: **Onyx Boox Go 7 (black, 2025 gen)** — 7" e-ink, Android-based, stylus support, sideloaded APK.
- E-ink rules: **no animations, no scrolling** in reading UI. Paginated everything. High contrast, no gradients, generous tap targets. This is a feature, not a limitation — the book-page metaphor is the whole point.
- Standard Android app; Boox runs Android (Go 7: **Android 13, API 33** — read off the device 2026-10-02; this said Android 12 and was wrong). Develop/test on emulator or any Android phone, verify on device via sideload.
- Onyx SDK (onyxsdk-pen 1.5.4) provides low-latency raw pen input. **Integrated and working**
  as of 2026-09-15, after three failed attempts — it is sparsely documented and several of its
  behaviours are counter-intuitive enough to have cost whole sessions. Read design.md §11 and
  `docs/onyx-pen-thread.md` before changing anything in `OnyxInkOverlay.kt`.

## Architecture decisions (already made — don't relitigate without asking)

1. **No backend.** Single Android app. Gemini API called directly from the device with the user's own API key (entered in settings, stored in Android Keystore/EncryptedSharedPreferences — never in files or git). BYO-key keeps costs zero and makes open-sourcing trivial.
2. **Local-first, plain files.** Courses live on disk as inspectable files: generated chapters as Markdown/HTML, outline + progress as JSON, ink strokes (later) in a simple custom JSON format. SQLite only for indexing/metadata if needed. Rationale: user's study material must be greppable, backupable, and readable in 10 years even if the app dies.
3. **Generation logic in its own Gradle module** (`:core` or similar), separate from UI. Not because a backend is planned (it isn't), but so the door stays open and the code stays testable.
4. **Stack: Kotlin + Jetpack Compose.** Native Android. No KMP, no Flutter (Flutter fights e-ink rendering).
5. **Figures are illustrations, not diagrams.** Phase 3 was originally specced as generated *diagrams*; that was reframed on 2026-09-10. The pictures exist to make a study page feel alive (the Head First trick), not to be reference material — so they're loose greyscale sketches from an image-capable Gemini model ("Nano Banana"), drawn per figure slot, with the house style in one constant in `:core`. A semantic diagram DSL rendered natively was designed and rejected: accurate, boring, and not what the pictures are for. See docs/design.md §7.
6. **Chapter generation is async**: request → outline/chapter generated → rendered → then read (possibly offline). Fits e-ink usage patterns; no need for streaming UI.

## Code conventions

- Prefer boring, readable Kotlin over clever Kotlin. This code is read far more often
  than it is written, usually months later and usually while something is broken.
- Explain a non-obvious idiom where it appears — coroutines, sealed classes,
  null-safety, Compose recomposition — rather than assuming the next reader has the
  same Kotlin in their head you do.
- When a design choice turns on a Kotlin or Android-ecosystem tradeoff, state the
  recommendation and the one-line reason. An unexplained menu of options is not a
  decision.
- `./gradlew` must work from the command line. This is developed in an editor and a
  terminal, not necessarily Android Studio; anything that only works from the IDE is
  broken.

## MVP scope (build in this order)

1. **Project scaffold**: Android app + `:core` module, Gradle wrapper, min SDK ~26, target current. Runs on emulator.
2. **Course creation flow**: topic + daily minutes + prior-knowledge blurb → Gemini generates course outline (JSON: chapters, objectives, estimated time each).
3. **Chapter generation**: generate chapter N from outline + running course memory (see design.md — cross-chapter memory is the interesting problem). Output: structured Markdown with exercise blocks.
4. **Reading view**: paginated (page-turn taps, no scroll), renders chapter Markdown. This is the heart of the app — get typography right for e-ink.
5. **Selection-anchored chat**: select text → side panel/overlay chat with Gemini; prompt includes selection + chapter + course context. Q&A saved per-chapter.
6. **Progress tracking**: chapter done/in-progress, simple course dashboard.
7. Typed notes per chapter.

**Explicitly NOT in MVP**: handwriting/stylus (phase 2, via Onyx pen SDK — *since built, see
design.md §11*), other platforms (iPad was discussed and deliberately deferred; not a goal),
accounts/sync/backend (never, unless this becomes a product).

## Working agreements

- Gemini model choice: default to a Flash-tier model for generation (cheap, fast); make the model name a settings constant, not hardcoded everywhere.
- Never commit API keys; `.gitignore` from the first commit.
- Keep `docs/design.md` updated when architecture actually changes; keep this file updated when *decisions* change.
- Dogfooding is the success metric: "Aliaksei reads a generated chapter on the Boox in the evening" beats any feature. Bias toward getting the read-loop working end-to-end early, even ugly.

## Where things stand (2026-11-10)

The app is **built and in daily use on the Boox Go 7**. MVP items 1–7 all ship, and a long
run of post-MVP slices ship on top: figures, badges, chapter covers, Onyx handwriting with
erase, selection precision, reader signals, search, rewrite, backup/restore, themed palette,
figure budgets, described styles, EPUB export, request screening, in-app reporting, and a
reader typography pass that occupied most of October.

**The CLOSED testing track is APPROVED and live** (2026-11-08), serving versionCode 3.
The Console counter reads ONE tester; twelve, opted in for fourteen continuous days, is
the only thing between this and a production application. **The order is settled and it
is not the obvious one: finish → upload → send ONE review → wait for approval → THEN
invite.** Recruiting is not free and parallel: inviting people and THEN attaching a
tester group put the attachment into review while they were tapping the link, and they
met "not available" and went quiet. Never change the track while people are opting in.

**versionCode 4 PASSED REVIEW and INSTALLS (2026-11-11).** It carries 2026-11-10's work
plus 2026-11-11's five: the one-row margin bar, the Contents page that stopped slicing its
last row, a Gemini failure that says a sentence instead of a 404 payload, and two
corrections to the manual. The number stayed 4 because 4 had never been uploaded — a
versionCode is spent when Play has seen it, not when Gradle writes it.

**The install is the part that matters, because the EMULATOR is the device that used to be
blocked.** Before the age-restriction untick, a Boox installed from INTERNAL while an
emulator was refused from CLOSED, which is why "a successful internal install proves
nothing" was written down. The previously-failing case now passes. Three Play warnings came
with the upload and all three were advisory: download size, no deobfuscation file (there is
none — `isMinifyEnabled = false`), and no native debug symbols (checked: all five `.so`
arrive stripped from their AARs, so there is nothing to upload).

**What is left is RECRUITING — twelve testers, fourteen continuous days.** The Reddit post
is still not written; it was deliberately the step after approval, and approval has
landed.

**A second bundled book ships: `how-zhuzha-works`, the manual** — five hand-written
chapters, five drawn covers, a portrait book cover, ten real Boox screenshots. It is
written rather than generated on purpose: a model that has never seen this app invents
gestures, and the one book meant to be authoritative is the worst place for that. Its
screenshots are FRAMED and three of them are MARKED, and the book now follows the APK
rather than being frozen at whatever shipped the day a reader installed.

**The closed record moved to `docs/worklog.md` on 2026-10-20** — 95 entries, verbatim, with
the measurements kept. It had grown to ~146 KB of this ~153 KB file, and this file is loaded
in full at the start of every session. Go there when a fixed defect comes back, when a rule
below looks arbitrary and you want the case that produced it, or before re-litigating a
decision: a good number of those entries record an approach that was tried, measured and
REJECTED, and the reason is usually the valuable half.

What stays here is what still binds: the rules below, and the open items after them.

## Standing rules

Each of these was paid for by a defect. The story is in `docs/worklog.md` under the date
given; what follows is only the rule.

**Pagination — the single richest source of regressions in this project.**

- **NOTHING A READER DOES MAY REPAGINATE.** Pagination may depend on the chapter, the font,
  the page size and the reveal state, and on nothing the reader is doing right now. A reader
  drawing, selecting or marking must never move the page under their own hand. (2026-10-07)
- **Anything the paginator measures must be drawn from a style the paginator can reproduce
  exactly — pass the whole `TextStyle`, never the parts.** `Text(fontSize = …)` MERGES onto
  the ambient `LocalTextStyle` and keeps what it carries, Material's `letterSpacing = 0.5sp`
  included; `Text(style = …)` replaces it. Half a point per character is ~15px a line.
  (2026-10-06)
- **An estimate that computes independently of its renderer is this file's recurring bug.**
  Any value that affects height is defined ONCE and honoured by both — `FENCE_SPACE_ROWS`,
  `FENCE_PLAIN_ANSWER`, `FLOW_INDENT_DP`, the answer-space line count. A piece's explicit row
  count outranks `showsReveal` in the estimate AND the renderer. (2026-09-29, 2026-10-06)
- **The CONTENTS screen has its own paginator, and every rule above binds it too.**
  `paginateToc` / `estimateTocBlockHeight` in `CourseDetailScreen.kt` — easy to miss when
  reading these rules as being about the reader. A mark row estimated at a flat two lines
  while the renderer wrapped an 80-character quote across four, and the overfilled page
  sliced the Cover row's subtitle at the foot. A CAP IS IN CHARACTERS AND A COLUMN IS IN
  PIXELS: no constant relates them, so measure. (2026-11-11)
- **The ladder of courtesies.** When a block will not fit, what yields is what the reader
  loses least by: working room first (to `MIN_WORKING_ROWS`), then the answer's mascot; the
  task and the answer never yield. A room the MODEL asked for is never taken by the polite
  rung, only by the last resort. The ladder runs ABOVE the move/split decision. When even it
  fails, the oversize branch places the RELAXED box, not the original — least-clipped beats
  most-clipped. (2026-10-01, 2026-10-06)
- **A requested room is all-or-nothing** — it fits beside its task or takes the next page
  whole. You cannot draw across a page break, so half a grid is worth nothing. (2026-10-07)
- **`MIN_SPLIT_LINES = 1`** — one line carries; paper books do this, and the hole costs more
  than the widow on a single column with no facing page. A heading keeps the stricter
  `MIN_LINES_UNDER_HEADING = 2`. (2026-10-07)
- **Prose splits; a figure and a code fence move whole.** A flow block (exercise, recap) has
  no frame, label or padding to pay again, so it splits freely and must not claim a fresh
  page. Cuts land on a sentence boundary, with the backup budget measured off the layout, and
  closers `"'’”)]»` may stand between the stop and the space. (2026-09-30, 2026-10-06)
- **The answer is its own page piece**, carrying the source block's index, and it does not
  report bounds to the ink overlay — two pieces of one block reporting one top is how a
  reader gets two copies of one drawing. (2026-10-07)
- **A slice ends where its own box ends.** Ink ownership and hit-testing use the renderer's
  `blockVisibleBottom`, never the next block's top. (2026-10-07)
- **A zero step is an infinite grid.** Guard any loop whose bound comes out of a division —
  `Float / 0` is `Infinity` and `Infinity.toInt()` is `Int.MAX_VALUE`. (2026-10-06)

**E-ink.**

- **E-ink has no grey, and it bites twice.** Greys dither and can vanish; worse, a grey FILL
  forces the controller to escalate a page turn to a full greyscale refresh, because fast
  update modes are 1-bit — a visible flash on every turn. The app has no greys. `Wash` was
  built, shipped for one evening and removed. (2026-09-30, 2026-10-07)
- **A dp-defined hairline or dot is not verified until it has been seen on the panel.** At
  density 160 a sub-pixel radius is not a weaker test of the same thing, it is a test of
  something else. (2026-09-30)
- **`adb exec-out screencap -p` is a differential test on the Boox, not just a screenshot.**
  It captures Android's framebuffer, which the pen driver bypasses — so an artefact visible
  in the capture is real app state, and one visible on the glass but absent from the capture
  is driver ink or EPD residue. That distinction has resolved several "ghost" reports in
  minutes.
- No animations, no scrolling in the reading UI. Paginated everything.

**Pen and touch.** Read `docs/onyx-pen-thread.md` §T7–§T10 before changing `OnyxInkOverlay.kt`.

- **Repaint scoping is a QUEUE, not a rect.** Every region gets its own invalidate. It failed
  merged (a bounding box blinks half the page) and it failed as two slots (one writer
  displaces another). Do not try to express N regions in one field a third time. (2026-09-21)
- **`lockCanvas(dirty)` WRITES BACK through its argument, and the queue holds that same
  `Rect`.** The Surface expands it to what it will actually hand over, and when the surface
  has not been drawn to yet it ignores the request and returns the whole thing — so the pill
  a chip queued came back grown to the full overlay and the GC after it repainted the page.
  Measured: queued `Rect(452,1328-812,1458)`, repainted `Rect(0,0-1264,1497)`. Visible only
  on the FIRST clear after the surface is created, which is why showing a chip blinked while
  closing the same chip did not, and why this has come back more than once wearing a
  different face. **Lock against a copy; never hand a mutable rect to a framework call and
  then read it again.** The flash is the SCOPE. (2026-10-27)
- **`setLimitRect`'s second argument is a list of HOLES** — floating UI must be excluded or
  the pen inks on it. Never hand it an EMPTY array: the firmware appears to read zero-length
  as "nothing to do" rather than "clear what you have". (2026-10-05)
- **Logging that we ASKED is not evidence it happened.** `holes=[]` printed faithfully and
  truthfully every time while the request was dropped a layer below anything we can log.
- **One rule for touch.** `ui/TapRouting.kt` decides what a contact MEANS — `resolveTap`,
  `resolveSwipe` — with no Compose in it. The two detectors cannot merge (the SDK owns the
  host view's touch stream) but neither decides. Anything a finger can hit that is not a page
  must be hit-tested and passed IN as a rung: on the pen path a Compose `clickable` under the
  overlay never runs. A detector drops any gesture a child consumed — checked as the deltas
  arrive, since a scrolling child has nothing left to consume on release.
- **THE READER'S CLIPBOARD IS NOT OURS TO WRITE TO.** `AskTextToolbar` reads a selection
  by calling Compose's copy callback and reading the clip back, because `TextToolbar` hands
  over the callback and not the string — and every clip write makes Android 13 throw a
  floating `book ⧉ ⎙` panel over the page. No API suppresses it:
  `ClipDescription.EXTRA_IS_SENSITIVE` hides the TEXT inside the panel, not the panel. So
  do not write a clip — `PrivateClipboard` is a `ClipboardManager` that is only a variable,
  provided into the reader's subtree beside `LocalTextToolbar`. Not a pass-through, on
  purpose: the sentence a reader is translating is not something they asked to have turn up
  in their next message. Ask and Add note had done this since the chip existed; Translate
  only made it frequent enough to notice. (2026-11-19)
- **A `pointerInput` CAPTURES what it reads, so anything the tap ladder consults must be
  one of its KEYS.** The page-body detector read `chipOpen` while keyed only on
  `(pageIndex, pages.size, menuOpen)` and so saw whatever that value was when the block
  last restarted. Invisible for two months, because every chip left the ink overlay
  drawing and the OVERLAY owns the taps on that path — and it is recomposed with the live
  value. The first thing to stand the overlay down showed it at once: its taps arrived at
  a stale `false` and tapping the page did nothing at all. `menuOpen` was already a key
  for exactly this reason. (2026-11-19)
- **Side buttons are taken at the Activity's door** (`MainActivity.dispatchKeyEvent` +
  `ui/PageKeys.kt`). A Compose key handler only fires while its subtree holds focus, and on
  the pen path focus moves constantly. Screens claim the keys with `PageKeys.register`; last
  registration wins.
- **Both overlays take `drawingEnabled`** and stand down for a menu, dialog or panel. An
  overlay that can claim the pointer stream must also be able to let it go, or the only
  dismiss target on the screen stops working. **Taps navigate, drags draw.** (2026-10-20)
- A mark whose vertical CENTRE is in an exercise's working room is the reader answering, not
  selecting. Decided at the dispatch site, geometrically, whatever shape the stroke had.
  (2026-10-02)
- **Ink extraction is the THIRD thing that measures a page, and it is the one that gets
  forgotten.** `blockTextGeometry` must set the same type, in the same column, at the same
  offset as the renderer AND as `Paginator.estimateHeight`. A heading was measured as body
  text at offset zero: 18 sp on 30 sp leading instead of 24 sp bold on a tight 1.2, and no
  allowance for the Spacer `HeadingBlock` emits above itself. The reported block top is the
  whole column's, so an h2's glyphs sit 60px below where the measure put them — a ring round
  a word in a TITLE raised no chip while the same ring in a paragraph worked, and the rings
  that did work were only the ones tall enough to reach the phantom line. **A block whose
  renderer emits a leading spacer reports a top ABOVE its own text**, and the flag that
  cancels it is decided in one place: `RenderBlock(atPageTop = i == 0)`. (2026-11-19)
- **A mark rule is measured in LINES, never in pixels, and "is this a bar?" is asked ONCE.**
  `isMarginBar` answers it for the chip gate and for the extractor that chooses whole lines
  over words; they used to be two rules with two numbers and a one-row bar fell between them
  — too tall for an underline, too short for a bar, so it got no chip AND no text, and fixing
  either half alone would still have shown nothing. A body line runs ~40px to ~100px across
  the type and spacing settings, so no absolute floor can mean the same gesture twice.
  (2026-11-11)

**Generation and prompts.**

- **Any call that JUDGES must pin `temperature = 0`.** Left at the default the same input
  came back allowed on one run and refused on another. (`JUDGING_TEMPERATURE = 0.0`)
- **A refuse criterion must be a PRINCIPLE followed by examples, never an enumeration.** A
  request can be more obviously harmful and LESS specific at once, and a list inverts exactly
  that case. The same shape bit the `space="none"` criterion: a rule that silently asks two
  questions gets whichever answer the model likes.
- **A response BODY is never shown to a reader.** `GeminiHttpException` carries it in
  `body`, not in its message, and `geminiErrorLabel` — the one funnel every user-facing
  Gemini failure goes through — answers from the STATUS CODE with a sentence that names
  Settings or the clock. A mistyped model name put a 404 payload where the answer goes.
  Never read the label out of the body: that wording is Google's to change. (2026-11-11)
- **Three gates — request, outline, chapter — and all of them FAIL OPEN.** A gate that blocks
  on a dropped connection gets resented and routed around. The line is operational
  instructions, never subjects; it is not an age rating, a taste filter or a legality check.
- **Fixed twice: the prompt asks and the code enforces.** The figure ceiling, the chapter-
  number strip, the slug. A prompt is a request, not a guarantee.
- **A picture must not invent data.** No number, label, price, date or measurement in a brief
  unless that exact value is in the prose beside it; ask for the SHAPE of a quantity instead.
- **Arithmetic is written out as an operation** ("400 − 150 = 250", never a bare result) and
  `ArithmeticCheck` reads every one. It only ever REPORTS — a study book prints wrong
  arithmetic on purpose, and no rule here can tell that from a slip.
- **Generation settings are per COURSE, not per device.** `language` and `units` live in
  `course.json`, chosen at creation and fixed for the life of the book. Left unsaid, the model
  writes US customary units.
- **Every row that spends names its price**, and an estimate says "~".

**Localisation.**

- **The line is what gets TYPESET, not what is a control.** 17 book-chrome strings follow the
  BOOK (block labels, byline, the words the EPUB prints); everything else is
  `res/values/strings.xml` and follows the DEVICE. The shelf is the shelf and the book is the
  book — that is what Kindle and Books do. (2026-10-02)
- **A translation's SOURCE is the book's language and its TARGET is the reader's**, which
  is the same line. `course.language` is fixed for the life of a book; `translate_into` is
  a device setting that defaults to the device locale. There is no off switch, because one
  of three honest conditions already hides the button — the two are equal, the name does
  not resolve, or ML Kit does not carry it. `langCodeOrNull` is the ONE table and
  `langCode` is the EPUB's `"en"` fallback laid on top of it: an invalid `xml:lang` gets a
  file rejected, but a translator handed "en" for a book it could not identify reads
  Belarusian as English. (2026-11-19)
- **The UI is English only, and that is a decision, not an omission.** Another language is one
  `values-xx` folder. `BookChromeLiteralsTest` guards both halves.
- A counted string must not inflect AND must join cleanly — write `×{n}`.
- `keepUsable` REPAIRS homoglyphs rather than rejecting, and runs on READ: `ensureLabels` only
  asks for MISSING strings, so a label already on disk is never re-examined.

**Hand-authored books.** A book can be written by hand and bundled — see
`assets/demo/how-zhuzha-works`. Doing it is also a TESTING TECHNIQUE: it found five
defects in a day, none about the manual, all on paths a generated book never takes,
because a generated book draws its pictures during compilation before anyone has the
chapter open. (2026-11-09)

- **Every fence paragraph and every bullet is ONE source line.** `Markdown.kt` joins
  prose paragraphs but keeps a custom fence body's newlines verbatim, and treats a
  bullet's indented continuation as a PARAGRAPH — so it renders flush left and breaks
  the hanging indent mid-item. Hard-wrapped source is hard-wrapped output.
- **A `space="lines"` exercise with no `answer:` gets ZERO room**, deliberately — lines
  with nothing to write toward are noise. A written task with no answer therefore wants
  the dot grid, which is sized from the TASK. `space="none"` and `room=` together are
  contradictory: the percentage is converted first and the `space="none"` branch never
  fires.
- **A figure slot is filled by `src=` on the fence**, by position
  (`<chapter-slug>-<N>.<ext>`). Never ship a bundled book with an EMPTY slot: it prints
  its brief, and "Draw N figures" will cheerfully fill a screenshot slot with a cartoon.
- **One screen, one bargain: nothing on Settings takes effect until Save.** The finger
  switch used to write the moment it was touched, which is what a switch normally does and
  was fine while the other button said "Done". It stopped being fine when that button
  became CANCEL — a reader who flips a switch and cancels has said they did not mean it.
  Save is also ALWAYS ENABLED now: it used to require a key, and the reader most likely to
  change the finger switch is the one reading the bundled books with no key at all.
  (2026-11-10)
- **A SCREENSHOT carries a frame; a sketch does not** — `frame="true"` on the figure
  fence, set by the book and never inferred from the alt text, which is the illustrator's
  brief and not a type tag. The frame hugs the PICTURE, not the 4:3 slot: a wide crop drawn
  Fit inside the slot floats in white, and a border on the slot frames the white. Same outer
  box, so the paginator's reserved height is untouched. (2026-11-10)
- **A pointer goes where the prose names a place to touch**, and nowhere else — a page of
  ink rings reads as a warning. `tools/AnnotateFigures.java` draws them from
  `tools/figure-marks.txt` (fractions, so a re-taken shot still lands them) over raws in
  `tools/figures-raw/`, so it is idempotent and a new screenshot is one run. The ink is
  picked from the mean of what it covers — black on a black chip is an invisible mark — so a
  mark must sit INSIDE one ground or the other. (2026-11-10)
- **A screenshot of the app is a HOSTAGE to the app.** Changing a string that appears in one
  makes it a photograph of something that no longer exists, and only the device it was shot
  on can fix it. (2026-11-10)
- **A generated book cover carries NO lettering; a hand-made one may.** A cover's words
  would be the book's own title — arbitrary, often long, handed to a model that mangles
  lettering. The app sets the title in real type beside the picture.

**Background work.**

- **WORK THAT OUTLIVES A SCREEN MUST REPORT TO THE PROCESS, NOT TO A COMPOSITION.** A
  compile runs in `InkFirstApplication.longRunning` and takes minutes; a callback captured
  from the screen that started it writes into state objects that stop existing the moment
  the reader navigates. The work lands, the screen never hears. State lives in
  `ChapterCompiles`, screens ASK rather than being told, and `BackgroundWork.written` is the
  one counter that means "re-read the disk". Anything that can finish after its screen is
  gone belongs there — including the book cover, which was on a `rememberCoroutineScope` and
  died every time. (2026-11-22)
- **AN ATTEMPT RECORDED BEFORE IT IS MADE COUNTS A CANCELLATION AS A TRY.** `coverAttempts`
  is deliberately spent up front so a failure cannot re-charge on every open — which is right
  only while the work cannot be cancelled. Pair any such once-per-session guard with a scope
  that will not be cancelled, AND with a control the reader can reach: the Contents cover row
  is a status line, so a book with no cover had no way to ask for one. (2026-11-22)
- **A STATUS WITH NO OWNER IS PRINTED BY EVERY ROW.** `CompileState.Illustrating` and
  `Failed` both carry a `PictureWork`, and each menu row shows only its own; the collapsed row
  that stands for the whole panel shows any. One shared string put "Drawing… 1/3" on the
  chapter picture and the book cover while the FIGURES were drawing — and the fix before it
  had gone the other way, putting a failed closing picture's message on the Figures row.
  (2026-11-06, 2026-11-22)

**Reading position.**

- **A FINISHED PAGE IS NOT A BOOKMARK.** `placeToRemember` — the last page records 0, every
  other page records itself, so the Contents opens a finished chapter at its beginning. Asked
  where the position is WRITTEN, which is why it beats rewinding the previous chapter when
  the next one opens: that needs a next chapter to exist AND to be opened, so it does nothing
  for the last chapter of a book or for a reader who finishes and stops. **DONE is untouched
  by it** — re-reading records a place again without taking the tick away. (2026-11-22)
- **RESUMING THE BOOK IS A DIFFERENT QUESTION FROM PICKING A CHAPTER OFF THE CONTENTS.**
  `resumeBlock` reads a finished chapter's 0 as the END through the reader's `-1` sentinel, so
  a cold start lands on the page carrying "next chapter →". `currentChapter`'s fallback counts
  a DONE chapter as well as one with a position, because a finished chapter no longer has one.
  (2026-11-22)
- **"Am I on the last page?" is asked ONCE** (`atChapterEnd`). It marks the chapter DONE and it
  decides the remembered place; two copies of that comparison is how a chapter could be marked
  finished while recording its last page as the bookmark. (2026-11-22)

**Files and data.**

- **One rule, one place.** `kebabOf` and `Block.plainText()` both exist because the same rule
  had drifted into copies and would otherwise be fixed twice again. A cross-paragraph mark
  added two more: `claimsPassage` (which blocks underline it, and which one it ANCHORS to —
  while those were two questions the anchor landed on a block that printed no glyph) and
  `quoteRangeIn` (what is underlined, what a tap on it opens, and which line the glyph sits
  on). (2026-11-09)
- **A slug is the folder name, the backup filename and the name inside the EPUB.** Letters,
  digits and MARKS — a Devanagari or Thai vowel sign is part of the word.
- **Backup: a book is one zip, judged by what is INSIDE it, and read back past a CRC** before
  the run says it worked. A timestamp cannot see a run interrupted mid-book. The loose-copy
  sweep is the ONLY place the app deletes at the far end: it re-reads the folder rather than
  trusting the screen, and deletes a group only when the archive holds every path in it.
- **A bundled book is refreshed from the APK, and the two bundled books differ.** The
  MANUAL is documentation of this app: its chapters, pictures and badges are brought up to
  the APK's, because it has to match the version it describes. The DEMO is a reader's book
  whose chapters are theirs to rewrite: only missing files are added. NEITHER touches
  `course.json`, where the reader's marks and their place in the book live — so a new
  chapter in a bundled book does not appear by itself, which is the price of never standing
  on an annotation. Keyed on the install TIME, not the versionCode: a debug build is
  installed over itself all afternoon carrying the same version. The marker still stops a
  DELETED book coming back; it stopped an UPDATED one arriving for three days. (2026-11-10)
- **Stored indices are never rewritten to heal — but one may be resolved for DISPLAY.**
  Silently editing a saved position on a font change is worse than the bug. Reading a stale
  one charitably is not the same act: an annotation whose stored anchor holds no part of its
  passage is re-anchored in memory so its one margin glyph has a block to print in, and
  nothing is written back. Same shape as `keepUsable` repairing on read. (2026-11-09)
- Deleting a course is the only destructive op in `:core`, and it refuses anything that is not
  a course directory directly under the root.

**EPUB export.** (`docs/design.md` §18)

- **No side border, ever, and a test asserts it.** When a reader fragments a box, a LEFT or
  RIGHT border is painted on every fragment while a TOP or BOTTOM one is painted only at the
  real edges. Every block is a label band plus an `<hr class="block-end"/>`. (2026-10-16)
- **A fix that depends on the reader honouring CSS is not a fix.** A reader rendering in its
  own typeface need not apply the publisher's stylesheet at all — which is why the answers are
  their own spine document rather than a CSS page break, and why the closing rule is markup.
- **Every anchor carries its chapter** (`c2-ans1`): the exercise counter restarts per chapter,
  and a reader that flattens the spine would send every "show answer" to chapter one.
- **An anchor exists only where something points at it, and it sits on a `<p>`.** An
  unanswered exercise takes no id: a reader was pairing the Nth link into a document with the
  Nth anchor IN it, which is right by coincidence until one exercise has no answer. `<aside>`
  is an HTML5 element an older engine may skip, id and all. (2026-10-21)
- **The cover is a DOCUMENT, not a declaration.** `cover-image` in the OPF is the shelf
  thumbnail and buys nothing else; `cover.xhtml` is what a reader opens. The book's name is
  printed ABOVE the picture, because a reader that does not scale the illustration pushes
  everything under it to page two. (2026-10-21)
- The four that break a file, each a test: mimetype first and STORED; XHTML is XML so `&` must
  be escaped; `xml:lang` needs a CODE; the extension must agree with the picker's mime type.
- **A figure's `alt=` is the illustrator's BRIEF** — it belongs in the attribute, never as a
  visible caption. (An UNDRAWN slot still prints its brief: a silent hole is worse.)

**Method.**

- **Measure before deciding, and verify the claim where it can actually be seen.** The
  emulator cannot judge greys, sub-pixel geometry, or anything the pen driver draws; the panel
  cannot be reached from a unit test. Say what was PROVED and what was inferred.
- **A size measured on disk is not the size that is downloaded.** AGP packages native
  libraries uncompressed so the loader can map them, so a `.so` listed at its full length is
  the INSTALL footprint; the bundle carries it deflated and that is what the reader fetches.
  The translation engine is 15.6 MB by one measure and 6.47 MB by the other, and a decision
  sat open for a day on the wrong one. Check that the measured quantity is the one the
  decision turns on. (2026-11-20)
- **A stylus can be INJECTED, and that is not the same test as the pen.** `adb shell input
  stylus swipe <x> <y> <x> <y> 900` delivers real `TOOL_TYPE_STYLUS` events (the `stylus`
  source is there on this device's Android 13), which exercises the half that actually
  breaks in this project — Compose's touch slop, tool-type branching and gesture
  arbitration. It enters at the dispatcher, so it says NOTHING about a screen where
  `TouchHelper` is live and the driver can swallow the event first. Clear the Compose half
  with it cheaply; keep the pen in a hand for the driver half. (2026-11-21)
- **An app that spins is a stack trace, not a bisect.** `adb shell kill -3 <pid>` dumps
  `/data/anr/` and the main thread's frames name the culprit in one step.
- **A rule argued from a cost should be re-read when the cost goes.** The frame came off the
  blocks at noon one day, and three of that afternoon's fixes were rules written to pay for it.
- **When a fix wants to ADD something, check whether the right move is taking a decision
  away.** Twice in one sitting the answer was "do not split this" and "ask the thing that
  knows", not a new height or a new bound.

## Open items

- [x] **TRANSLATION SHIPS BUNDLED — and 15.6 MB was the wrong unit (settled 2026-11-20).**
      Measured by building both release bundles and reading their directories. 15.6 MB is
      `libtranslate_jni.so` UNCOMPRESSED, which is what it occupies ON DISK after install;
      the bundle carries it DEFLATED at **6.47 MB**, and with ML Kit's dex the feature
      costs **~7.0 MB of DOWNLOAD** on arm64 — 19.23 MB to 26.30 MB, against a 200 MB
      ceiling, and a device fetches one ABI and never both. The advisory warning at
      versionCode 4 stays advisory.
      **Play Feature Delivery is REJECTED, and not over the 7 MB.** A module is fetched by
      `SplitInstallManager` from PLAY, so the Boox — which gets this app by sideload every
      build — and anyone building from the GPL source would have no translation at all. It
      also buys a second module, a progress state and a new class of failure for a feature
      that works. **The intent route is rejected by decision**: Aliaksei does not want the
      screen switch into another app.
      *The record was stale in two places and both came off:* the gloss modal HAS been seen
      on the panel (2026-11-19 — `Scrim` dims cleanly, nothing dithers, 163 ms on device),
      and the manual DOES describe it (chapter 3, with all three device screenshots).

- [x] **The manual documents bookmarks now (2026-11-21).** Two sections at the end of
      chapter 5 — "Keeping your place" and "The same mark, seen from outside" — covering
      the reader's **Bookmark this page**, the header ribbon, the Contents list, and the
      shelf's pennant, which is one section because they are one symbol. Figure
      `05-keeping-what-you-make-2.png` is the Contents' Bookmarks section, shot on the
      Boox. Written against the running app rather than from the code: the menu row, the
      ribbon and the list were each opened and read off the panel first.
      *The one claim worth not breaking:* a bookmark stores a BLOCK index, so it survives
      a change of type size, and the manual says so. That is only true because the reader
      asks the pager which bookmark lands on this page using the same relation the jump
      uses — see the comment at `ReaderScreen.kt` `headerBookmarkBlock`. Break that and
      the manual becomes wrong, not just the feature.
      It ships in the same versionCode as the shelf, which is the rule it was waiting on
      anyway.

- [ ] **A BOOK SHOULD SAY WHAT IT IS AND WHO IT IS FOR (Aliaksei, 2026-11-22).** Jacket
      copy, the way a paper book carries it: two or three sentences written once at
      creation from the inputs that are already in `course.json` — `topic_prompt`,
      `prior_knowledge`, `expectations` — plus the outline. For reopening a book months
      later, and for the EPUB, which is the copy that gets handed to somebody else.
      *Three calls to make before writing it.*
      **(1) It rides back with the OUTLINE**, as one more field on `CourseOutline`, rather
      than a call of its own: free, already inside the outline screening gate, and it can
      then be printed on the approve page — so the reader sees what the book claims to be
      before paying for it. Needs a default of `""` so every book already on disk still
      parses.
      **(2) It is BOOK chrome, so it follows `course.language`, not the device.** It is
      typeset into the book and it goes into the EPUB; the localisation rule decides this
      and it decides it that way.
      **(3) IT MUST NOT QUOTE THE READER AT THEMSELVES.** `prior_knowledge` and
      `expectations` are the user's own words about their own gaps — the real one on this
      machine reads "experienced php engineer with Abit luck of Fintech knowledge" — and
      the EPUB exists to be shared. The prompt rule is *describe the reader this book
      ASSUMES, not the person who asked for it*. Same shape as the clipboard rule: a
      sentence typed into the app is not a sentence volunteered to whoever opens the file.
      *Where it shows, in rising order of risk:* the approve page (free); `cover.xhtml`,
      which already exists as its own spine document and prints the title above the
      picture; and the Contents, which is the only one needing a new `TocBlock` and a
      height estimate — and the Contents paginator has its own standing rules.
      *Still open:* the five books already on disk have no blurb. Backfilling on first open
      is the `ensureLabels` pattern and costs a silent text call; leaving them blank costs
      nothing. Undecided.
      *And:* the prompt asks, the code enforces — cap the length in both, or a model that
      writes six paragraphs will overflow whichever page prints it.

- [ ] **THE COMPILE-VISIBILITY WORK IS UNVERIFIED ON THE PANEL (opened 2026-11-22).**
      Branch `compile-visibility`, two commits, debug APK installed on the Boox — and the
      device dropped off USB before any of it was watched. The story and the file
      timestamps that produced it are in `docs/worklog.md`; the rules it left are above.
      **What is proved:** six `:core` tests, three guards mutation-checked. **What is not:**
      everything with a screen in it. Worth watching for in order — a new book's cover
      actually arriving; the compile prompt reporting through a trip to another chapter and
      back; chapter 1 starting itself on Approve; the Contents row saying `writing…` without
      reflowing the page under you (the word is a few pixels wider than `Day 5–6`, measured
      consistently in estimate and renderer so it cannot CLIP, but it can move); and each
      picture row showing only its own progress.
      *Known and deliberate:* existing books keep their old marks, so the manual's chapter 1
      still opens at block 39 from the Contents until it is next read through.
      Not for the closed track while the clock is running.

- [ ] **R8 IS OFF, AND IT IS THE SIZE LEVER IN THIS APP (opened 2026-11-20).** Measured
      while answering the translation question: the dex is **12.52 MB** compressed, nearly
      twice the translation engine's wire cost, because `isMinifyEnabled = false`. Enabling
      it is also the only way to satisfy Play's "no deobfuscation file" advisory. Estimated
      35-50% off the dex on a Compose + Ktor + serialization app — ESTIMATED, not measured,
      and must not be quoted as if it were. Needs keep rules for Ktor,
      kotlinx.serialization and the Onyx SDK, and a mis-shrunk release fails at RUNTIME
      where no unit test here would catch it. Its own piece of work, with eyes on the
      device. Not while the closed-testing clock is running.

- [x] **THE SHELF IS ANSWERED ON E-INK — all five questions closed (2026-11-21).**
      The 2 dp board rule reads as a shelf, ink vs muted is clean through dithering, the
      board gap was a hypothesis and never an observation, the 1.5 dp paper OUTLINE reads
      on the panel, and long-press to delete works with a stylus in both the inert band
      and the page-turn quarter. The story and the measurements are in `docs/worklog.md`
      (2026-11-19 and 2026-11-21).
      *What still binds.* **The outline's job is a cover this app cannot yet draw.** Every
      cover in the APK is white at the top-right because the house style orders a white
      background, so the outline is white-on-white and invisible there; it is the only
      thing holding the mark up on a dark ground, and that case has to be BUILT to be
      seen (darken a `cover.jpg`, push, look, restore). Do not read a measurement off the
      shipped covers and conclude the outline does nothing.
      **The 4-across case stays unmeasured** — a 263 dp block leaving 116 dp over, a
      ~138 dp gap — and needs a 10" panel nobody here has. It lives in `LibraryScreen`'s
      own comment.
      **The Play listing's two shelf screenshots are still stale**
      (`phone/03-your-shelf.png`, `tablet-7in/04-your-shelf.png`) — reshoot them once this
      ships, not before, or the listing describes a build no tester has.

- [x] **The pennant's notch over the manual's title is NOT a defect (Aliaksei,
      2026-11-21): "it still readable plus we have title behind the cover".** Raised
      because the white bite cuts the crowns of the "KS" in "WORKS" on
      `how-zhuzha-works`, the one book it can happen to — only a hand-made cover may
      carry lettering. Two reasons it does not matter, and the second is the structural
      one: the word survives, and **a cover is never the only place a book is named.**
      The caption under every face prints the title, because a GENERATED cover carries no
      lettering by rule — so the shelf cannot depend on cover lettering to identify a
      book, and lettering that a mark crosses costs nothing it was being relied on for.
      Recorded so the margin is not "optimised" against letterforms later: the sweep is
      non-monotonic and the margin was chosen on design grounds, never off an ink count.

- [x] **The Play age restriction is REMOVED, and versionCode 4 passed review and
      installed (2026-11-11).** The optional "prevent access for users who declared they
      are minors" box is what put the red line on the listing and blocked installs; the
      18+ target-audience declaration stays, because it is an overlay from Gemini's terms
      and Gemini gates itself. The open question was whether INTERNAL and CLOSED apply the
      gate differently — and the install that settled it was on the EMULATOR, which is the
      device that was refused before. The failing case passes. **If that install was from
      the INTERNAL link rather than the CLOSED one, this is not settled**: an internal
      install was always happy and always proved nothing. Confirm which link before anyone
      is recruited — a tester who taps a link and meets "not available" goes quiet and does
      not come back.
- [ ] **Chip ghost: diagnosed, the first cure REVERTED (2026-10-05)** — Aliaksei, after a
      weekend of reading: "now you block the whole space where it can appear... but when there
      is no chip I still can't draw. Only some lines first appeared but on page back and force
      the image appeare. I would say current decision worth than bug we are trying to fix."
      He is right and it is backed out. A dead band of every page beats a ghost on a pill.
      **The diagnosis still stands.** The pen DOES ink the chip: raw drawing is a hardware
      path, so the driver marks wherever the nib lands inside the limit rect, below Android's
      framebuffer and regardless of what Compose drew on top — which is why only the stylus
      ever did it and why it was random. `setLimitRect`'s second argument is the exclude list
      and cutting the pill out of it was the right shape of fix.
      **What broke is the RELEASE, not the cut.** The chip is `BottomCenter`, so it occupies
      nearly the same rectangle every time and one fixed band stopped taking ink for the rest
      of the session. The symptom pair names the layer: nothing inks live, but the stroke is
      there after a page turn — so the points arrived, the stroke saved, and only the driver's
      live ink was missing. Decompiling the SDK (`javap` on the cached aars) shows the two
      halves parting company on empty: `safeAddAll(list, holes, true)` clears the SDK's own
      in-process list correctly, while the firmware is handed `new int[0]`, and a zero-length
      region array is almost certainly read as "nothing to do" rather than "clear what you
      have".
      **The lesson generalises past this bug: logging that we ASKED is not evidence it
      happened.** `limitRect(chipClose) holes=[]` printed faithfully every time and was true;
      the request was dropped a layer below anything we can log.
      Two candidates for the next attempt, in order, written up with the call chain in
      `docs/onyx-pen-thread.md` §T10: (1) never send an empty array — hand back one degenerate
      `Rect(0,0,1,1)` so the firmware always gets a list that REPLACES the last; (2) pause the
      driver's rendering while the chip is up (`setRawDrawingRenderEnabled` → `PEN_PAUSE` /
      `PEN_DRAWING`), a symmetric pair that is told a state in both directions. Neither is
      visible to `screencap`; neither ships without eyes on the glass, and not in the same
      build as the other. **(2) is built, on the branch `pen-chip-render-pause`, waiting for
      the device.**
      **Still latent from §T9:** every `scheduleUnlock` cancels the last, so a pen event inside
      the 200ms leaves a repaint armed but unperformed. Real, not this symptom.
- [ ] **Ink does not follow a font-size change** — strokes are anchored to a block, text
      reflows, the ink does not. Known and accepted, not a bug to fix on sight: marks that
      carry meaning are consumed into an underline + margin glyph, which DO reflow, so what
      drifts is standalone drawing. Cause and the shape of a fix are in design.md §11.

## Where the rest is written down

- `docs/design.md` — data model, file formats, the generation strategy, and the numbered
  sections the rules above cite (§3 styles, §7 figures, §10 covers, §11 ink, §15 backup,
  §18 export, §19 screening).
- `docs/worklog.md` — the 95 closed entries, verbatim, with their measurements.
- `docs/onyx-pen-thread.md` — the pen session log. §T7–§T10 are load-bearing; read before
  touching repainting, ghosting or tap handling.
- `docs/play/` — Play Console material, including `ai-content-policy.md`.

Keep `docs/design.md` current when architecture changes, and this file current when
*decisions* change. A finished piece of work goes to `docs/worklog.md`; it only earns a line
up here if it leaves behind a rule that binds the next change.
