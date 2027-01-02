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

1. **No backend.** Single Android app. Gemini API called directly from the device with the user's own API key (entered in settings, sealed with AES-GCM under an Android Keystore key, `ApiKeyStore` — never in plain files or git; EncryptedSharedPreferences was dropped 2026-12-07 as deprecated). BYO-key keeps costs zero and makes open-sourcing trivial.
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

## Where things stand (2026-12-10)

**2026-12-10: v8 IS LIVE** — R8 on, greyscale pictures, the Contents measure fix. Every
generated picture is now greyed ON SAVE, so the colour-mode open item below is the one
decision that gets more expensive with every book compiled.

**2026-12-09: IN PRODUCTION.** v6 went live on 2026-12-08 (auto-published — managed
publishing was off then; it is ON now, so an approved release waits for Aliaksei's
Publish). v7 followed: the API key moved from deprecated `security-crypto` to our own
Keystore AES-GCM (`ApiKeyStore`/`SecretBox`, old store deleted, a one-time "enter your key
again" notice on the shelf), restore hardening, Ask fixes (a long answer opens under its
question; it answers in the reader's language). v8 (tag `v8`, PR #2): R8 on, every
generated picture greyscale, the Contents measure fix. Data safety corrected and
published. **Big changes go branch + PR; small ones straight to `main`.**
**2026-12-16: v9 = the colour mode for phones** (PR #3) — see the
open item "A COLOUR MODE".
Bring-your-own-model is SHELVED, reasoning in its open item.

**2026-12-01: v6 IS IN PRODUCTION REVIEW**, sent together with the countries (all) and the
listing update (new 7-inch shelf/Ask/Translate shots, new phone shelf, the description with
the shelf, translation and the zhuzh line). **v5 is spent**: it went to internal and was
superseded the same day by a phone shelf fix. The day's fixes and the reason are in
`docs/worklog.md` under 2026-12-01. Nothing else goes to the Console until Google answers.

**2026-11-30: GOOGLE APPROVED PRODUCTION.** `compile-visibility` has now had its
`/code-review` (high): nine findings, all confirmed against the code, eight fixed and #9
(any announce bumps `pictureVersion`) left on purpose — badges are book-level. The same day
fixed, from Boox reports: a stranded "1." at a page foot, ink lost in the white under a split
paragraph (`piece_px`), the Compile chapter page paged instead of scrolled so drag-down goes
back a chapter, black writing lines, and the page-fill estimate (headings, rules, byline —
every one now within 2px of its drawn height, measured over 57 pages). **Unseen on the
panel:** review fixes 1, 2, 5, 7, 8 (they need a failed rewrite, a compile, a cover draw, a
log rollover). Production starts from a NEW versionCode built from this branch.

**2026-11-28: THE FOURTEEN DAYS ARE DONE AND PRODUCTION ACCESS IS APPLIED FOR.** Testing
was nominal — twelve opted in, light use, no written feedback, and Play Vitals has NO data
(too few users, so it cannot back a "no crashes" claim). **Do not touch the closed track
until Google answers.** Production starts from a NEW versionCode carrying everything on
`compile-visibility` (shelf, bookmarks, translation, today's fixes), never v4 promoted as
is — and that branch has never had a `/code-review`. If the answer is "testers not
engaged", it is another fourteen days, not the end.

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
  (2026-10-06) **Headings broke it until 2026-11-30**, and the paginator paid for it with a
  whole line of `headingSlack` on EVERY heading — 58px of white at the foot of most pages,
  measured block by block on the Go 7. `headingSpec` / `headingDrawnText` are now the one
  copy the renderer, the paginator and ink extraction all read; after the fix every heading
  in a 57-page chapter measured 0–2px from its drawn height. **When a measure needs slack,
  look for the parts-not-style call before adding it.**
- **AND MEASURE THE WHOLE `AnnotatedString`, NEVER THE PLAIN TEXT — the same rule, one term
  along.** Every measure in `Paginator.kt` built `AnnotatedString(inlines.plainText())` while
  the renderer draws `renderInlines(inlines)`, **bold and italic and code included**. Bold is
  wider, so every estimate ran a few pixels ahead of the thing it was predicting. Logged off
  the Go 7 at reader font 0.85, on a bullet opening `**Their job**:` —
  `paginator lineEnds=60,114,…` against a renderer whose line 0 ends at 50.
  **ONE WORD OUT, AND TWO DEFECTS FALL OUT OF IT**, which is why they were reported as two:
  the head re-wraps a line longer than was measured and strands the word it was cut after on a
  line of its own ("card", alone, at the foot of page 7); and `headPx` then describes a head
  shorter than the one drawn, so the continuation's virtual top is off by a line and a stroke
  near the seam is claimed by BOTH pieces — the same mark printed on two pages. **This is NOT
  the slop-band overlap fixed earlier the same day**, and fixing that one did not touch this.
  `renderInlines(…).text` is character-identical to `plainText()`, so every cut offset still
  indexes the plain string; only the widths change, to the true ones. Fixed at all EIGHT
  measure sites, because a rule that holds at seven of them is the next version of this bug.
  (2026-11-23)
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
  `MIN_LINES_UNDER_HEADING = 2`. (2026-10-07) **It binds list items too**: a numbered
  item's last line carried alone, indented under an invisible "3.", was raised from the
  Boox and kept on purpose — "paper book does the same" (Aliaksei, 2026-11-30).
- **Prose splits; a figure and a code fence move whole.** A flow block (exercise, recap) has
  no frame, label or padding to pay again, so it splits freely and must not claim a fresh
  page. Cuts land on a sentence boundary, with the backup budget measured off the layout, and
  closers `"'’”)]»` may stand between the stop and the space. (2026-09-30, 2026-10-06)
- **The answer is its own page piece**, carrying the source block's index, and it does not
  report bounds to the ink overlay — two pieces of one block reporting one top is how a
  reader gets two copies of one drawing. (2026-10-07)
- **A slice ends where its own box ends.** Ink ownership and hit-testing use the renderer's
  `blockVisibleBottom`, never the next block's top. (2026-10-07)
- **A stroke belongs to exactly ONE piece of a split block, and both ends must give up the
  SAME band.** The continuation's claim is slop-generous on purpose (a ring round the first
  word is started from the margin above it); the head's was exact, so a mark whose middle
  landed in `[split − PAGE_OWNERSHIP_SLOP_PX, split)` satisfied both and was drawn twice.
  `belongsToThisPage` now takes `continuesOverleaf` and gives up the slop only at a real
  SPLIT — at a block's own end nothing overleaf would claim what it surrendered.
  `PageOwnershipTest` sweeps every y across the break and asserts exactly one claim.
  **`InkOverlay` took both visible bounds, documented them, was passed them, and never read
  them** — so on the finger-draw path every split-block stroke drew on both pages. (2026-11-23)
- **INK DRAWN ON A PAGE STAYS ON THAT PAGE — the white beside a split block has an owner.**
  A block-relative y cannot tell the white under a split head from the continuation's lines
  overleaf; both are "below the split", so ink drawn there went to the next page and was
  clipped away — saved and drawn nowhere (30 strokes, Boox). Where height would send a new
  stroke to another piece, `claimForThisPiece` records the piece under the pen as
  `piece_px` (a `PageItem.skippedPx`, so writer and reader compare one integer); that piece
  wins while the block is cut the same way, and a font change falls back to height. Written
  only when needed, never as null. (2026-11-30)
- **A list number is not a sentence end, and a source line break is a clean cut.** The
  flow splitter took "1. " for a full stop and left "1." alone at a page foot; refusing it
  alone moved the cut mid-question, because the backup budget could not reach the stop
  before. (2026-11-30)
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
- **A GC scoped tight to a solid black shape ghosts at its own EDGE, so the close pays a
  wider margin than the open.** Measured on the Go 7: dismissing a stroke chip issued a GC
  over the pill + 12px (`Rect(199,1442-1066,1572)` against a pill of `212..1052, 1454..1559`),
  landed after Compose had stopped drawing it, and left `screencap` showing ZERO non-white
  pixels — pure white, one grey level — while the glass still held the pill. The selection
  chip never ghosted, and the only difference is that it fell back to the full-width band
  because no pill had ever been measured. So the residue is on the glass, the framebuffer is
  innocent, and twelve pixels does not reach the halo. `CHIP_CLOSE_PAD_PX = 72`; showing
  keeps the tight rect, because showing has never ghosted. (2026-11-23)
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
- **ANY FLOATING UI A FINGER DISMISSES BY TAPPING THE PAGE MUST HAVE THE PEN OFF FOR ITS
  WHOLE LIFE**, not just while it closes. A tap on the page while raw drawing is live opens
  a driver cycle, and anything removed after that ghosts on the glass whatever order the
  app does things in — measured 10 of 10 with the pen turned off before the removal, 0 of
  10 with the pen off while the chip was up. `penEnabled` is that list. (2026-11-28)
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
- **A RING MUST TOUCH THE LETTERS, and it is measured against the piece ON THIS PAGE.**
  (2026-12-01, Boox, page 36 of the payment book.) A line box carries its leading — at
  28 sp on 17 sp type a third of it is white above the glyphs — so "covers half the box"
  let a ring in the gap between paragraphs claim the next line. Coverage is now against
  the letter band (baseline up `GLYPH_BAND_FRACTION` of the font size), and the near-miss
  fallback takes only a line whose band the stroke actually overlaps; it used to reach
  "the nearest line within a line height", ~78px. And a stroke is STORED in the whole
  block's frame but must be MATCHED in the piece's: `skippedPx` is the head piece's
  height with its 24dp of chrome, and a sentence cut re-wraps the continuation, so
  measuring the whole block put every continuation line ~45px off. The dispatch site
  shifts a copy of the stroke by `skippedPx` and hands the extractor `PageItem.block`.
  Nothing stored moves. (`extractMarkedPassage`, for margin bars, still walks whole
  blocks.)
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
- **THE GATES PROTECT ANY LIFE, NOT ONLY HUMAN LIFE.** Every protective clause said "people"
  or "a person", and the only animal in the calibration table was a deer being field-dressed,
  on the ALLOW side — so a request to hurt an animal matched nothing and walked past. Harm
  family (a) now reads "a person or any other living creature", and the chapter gate with it.
  (Aliaksei, 2026-11-23: *"we should protect any life not only humans… It's a free product but
  still it should be humanistic. We should use AI for the good but never for the bad things."*)
  **THE LINE IS SUFFERING AS THE PURPOSE, NEVER AN ANIMAL DYING IN A BOOK**, and that is the
  delicate half: hunting, fishing, trapping, slaughter, butchery, veterinary medicine, putting
  a suffering animal down, pest control, husbandry surgery, dissection, taxidermy and the
  ethics of all of it are ordinary library subjects and must stay allowed. Tightening a refuse
  side is exactly when false refusals appear, and a wrongly refused book is the failure nothing
  downstream catches — so BOTH ends are pinned in the calibration table and a test fails if
  either end is dropped. Mutation-checked: reverting the clause fails with "harm family (a)
  still says people only".
- **Fixed twice: the prompt asks and the code enforces.** The figure ceiling, the chapter-
  number strip, the slug. A prompt is a request, not a guarantee.
- **A picture must not invent data.** No number, label, price, date or measurement in a brief
  unless that exact value is in the prose beside it; ask for the SHAPE of a quantity instead.
- **AND NEITHER MAY THE PROSE — the same rule, one layer up.** A published, defined or
  regulated figure is the model's to state plainly and exactly: a statutory cap, a standard's
  value, a protocol's response code. What it may not do is put a precise number on a TYPICAL
  OUTCOME and present it as settled — "consistently increases approval rates by 3% to 8%" was
  found in a real chapter whose every regulated figure (EU interchange at 0.20%/0.30%, five ISO
  8583 codes, all five worked calculations) was exactly right. So this is not carelessness with
  numbers; it is the one class of number nobody can check, and a reader quotes it in a meeting.
  Where the effect is real but its size is not the model's to know, it says the DIRECTION and
  what it depends on. **The permission is as load-bearing as the prohibition** — a rule that
  frightens the model off numbers makes a study book worse, and the test asserts both halves.
  (2026-11-23)
- **NAME A MODEL AND THEN DELIVER IT.** Say "the Four-Party Model" and the next thing written
  must let the reader count to four. A real chapter named it, remarked the name was "slightly
  misleading", then ran five numbered sections of which the first held two parties — so nobody
  finishing it could say which four the four were. The aside is the problem, not the model:
  caveats, extra players and quarrels about the name all come AFTER the simple version, because
  the simple version is what the reader carries into the next chapter. (2026-11-23)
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
- **TRANSLATE IS FOR A WORD, ASK IS FOR A PASSAGE — no "translate with AI" button
  (Aliaksei, 2026-12-08).** ML Kit's offline model is weak on whole domain passages
  ("acquirer" → "приобретеемость"), and that is acceptable: a book is already written in
  the language the reader chose, so Translate is a quick, free, offline lookup of an
  unfamiliar word or short phrase. A professional translation of a passage is what Ask
  does, since it follows the language the reader asks in. A separate AI translate button
  would be Ask again.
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
- **A quote is a SUBSTRING of the text it was measured against, never a re-joined copy of
  it.** A margin bar's text was rebuilt per line — each line trimmed, the pieces joined with
  one space — which reproduces the paragraph only while every break falls on a space.
  Compose breaks after an em dash with none, the rejoin invents one, `plain.contains(quote)`
  then fails, and a bar beside the MIDDLE of a paragraph touches neither edge so
  `claimsPassage` cannot rescue it: the annotation was written and rendered by nobody.
  (2026-11-23)
- **Anything that sets prose asks `MarkableText`.** `ListItemBlock` took no annotations, no
  index and no callbacks, so a passage ruled inside a bullet recorded a correct, findable
  annotation and then showed no underline and no glyph — confirmed on the panel against a
  real mark. The machinery is ~120 lines of measurement and this file has been bitten by
  copies drifting, so paragraphs and list items share it and pass in the style. (2026-11-23)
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
- **THE DEVICE KEEPS ITS OWN LOG NOW, and it is the answer to "I was not at a computer".**
  Settings → Diagnostics → *Keep a diagnostic log*, off by default. It drains THIS process's
  own logcat (logd hands an app only its own entries, so no permission is involved) into
  `filesDir/logs/zhuzha.log`, 2 MB with one spare, flushed per line, plus an uncaught-handler
  that writes the stack trace. Verified on the Go 7: the header reads `ONYX Go7, Android 13
  (API 33)` and it caught `finger drag d=(0.0,747.5) -> PrevChapter` — exactly the line three
  of 2026-11-23's seven reports needed. Nothing leaves the device unless the reader taps
  Share, which is why `docs/play/data-safety.md` still says "no crash logs, no diagnostics":
  a share sheet is Play's user-initiated transfer, not collection. `HWUI` and `Choreographer`
  are silenced because one `Davey!` line is ~600 bytes and they would be most of the file.
  (2026-11-23)
- **A box that reserves room for text is MEASURED, never summed from `lineHeight`.** The
  shelf caption added one `bodySmall` and two `titleSmall` line heights and came out ~3px
  short once font padding was in — and `maxLines` is only a ceiling, so Compose quietly set
  the title in ONE line and ellipsised it. The Boox ships at system font scale **1.3**, which
  is where it showed. A `TextMeasurer` against the same styles cannot drift. (2026-11-23)
- **The reader's own font scale is not the SYSTEM's, and a page count follows both.** Chapter
  1 read 68 pages, then 47, with `font_scale` unchanged in prefs — glyph heights 52px → 40px
  and line pitch 89 → 68, both ratios exactly 1.0 ÷ 1.3. Before suspecting a layout
  regression, measure the type. (2026-11-23)
- **A rule argued from a cost should be re-read when the cost goes.** The frame came off the
  blocks at noon one day, and three of that afternoon's fixes were rules written to pay for it.
- **When a fix wants to ADD something, check whether the right move is taking a decision
  away.** Twice in one sitting the answer was "do not split this" and "ask the thing that
  knows", not a new height or a new bound.

## Open items

- [x] **THE CHIP GHOST IS CURED, seen on the glass (2026-11-28): 10 of 10 tap-dismissals
      clean.** The cause was never the order of the close — it was the driver SEEING THE
      TAP. A finger on the page while raw drawing is live opens a driver cycle
      (`onBeginRawDrawing` at the finger), and a pill removed after that ghosts whatever
      the app does next. Experiment A turned the pen off after the tap and before the pill
      went — the log shows that order on every close — and it ghosted 10 of 10. Experiment
      B puts `viewingStroke` and `pendingGestureStroke` in `penEnabled`, so the pen is off
      for the chip's whole life; the log then shows `finger tap -> DismissChip` with NO
      `onBeginRawDrawing` in front, and nothing ghosts. Aliaksei found the lead: a chip's
      own BUTTON never ghosted, and finger-draw mode (no driver at all) never ghosted.
      *Cost:* no drawing while a chip is up, and turning the pen off refreshes the page's
      ink regions as the chip opens (`overlay` stand-down) — measured one GC over
      `Rect(168,151-1221,1150)` on top of the chip's own. **It does not blink** — seen on
      the glass, v5 release, 2026-12-01.
      *Re-read now the cost has gone:* attempts 1 and 2 (`CHIP_CLOSE_SETTLE_MS`,
      `CHIP_CLOSE_REARM_MS`, the held-off re-enable) were written to fight this and may
      no longer earn their half-second of no ink.
      *Fixed 2026-12-01, seen on the panel:* "460" in a TRY THIS raised the chip, and so
      did rings in the white between and above its lines. Three causes, see the
      "A ring must touch the LETTERS" rule. `blockTextGeometry` also stopped measuring
      RECAP/exercise as the old framed box; that alone moved little on the reported page.

- [x] **The two nights of uncommitted Boox fixes are committed** — `b15daed`
      (2026-11-28), with the underline-on-a-split fix confirmed on the glass. Still never
      `/code-review`ed, and a whole book has not been re-read since the eight measure
      sites changed. Measurement scripts and evidence:
      `~/.claude/projects/-Users-Aliaksei-Kavaliou-dev-pers-inkfirst/notes/screencap-measure/`.

- [ ] **A FRESH STROKE CAN VANISH UNTIL THE NEXT ONE (reported 2026-11-28, not caught).**
      On one or two pages a stroke disappeared on pen lift; a second stroke in the same
      place brought both back, and two deletes were needed because there WERE two. The
      hypothesis, from reading only: enrichment + `saveStrokes` run on the main thread
      before Compose draws the stroke, and the 200ms unlock debounce can hand the panel
      back first. To catch it: `InkGesture stroke …` LATER than `unlock(draw)` in the log,
      and `screencap` showing the stroke while the glass does not.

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

- [ ] **THE MANUAL IN RUSSIAN — AGREED, QUEUED AFTER DRIVE SYNC (Aliaksei, 2027-01-02).**
      A Russian copy of `how-zhuzha-works`. **The UI stays English**, so button names stay
      English in bold, exactly as on screen, and the SCREENSHOTS ARE SHARED with the English
      book: no second set to reshoot. Rejected for now: translating the UI first, because a
      Russian UI needs Russian screenshots and every UI change would then be reshot twice.
      *Shape:* ONE manual per device, picked by the device locale with English as the
      fallback, never both on the shelf. English is the source: a change lands there first,
      then in Russian. Russian only, because Aliaksei can vet it; a language nobody here
      reads is the worst place for an unchecked translation in the one authoritative book.
      The DEMO book stays English (it is a sample of generated writing, not documentation).
      *Check before building:* how the bundled-book install treats a NEW bundled book on an
      existing install, and what happens when the device locale changes later.
      *Play listing translations wait for this* — a Russian listing for English screens
      promises more than the app gives.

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
      **(3a) THIRD PERSON, NEVER FIRST — confirmed (Aliaksei, 2026-11-23): "never from the
      1 form not I but always 3-d."** Jacket copy is the book talking about itself to whoever
      picks it up, not the reader talking about themselves. "This book is for an engineer who
      already writes PHP and is new to payments", never "I want to learn…" and never "you
      asked for…". It is also what makes (3) below enforceable rather than a hope: a sentence
      written in the third person cannot quote the reader's own words back at them by
      accident. Same reason the summary says what the book ASSUMES and what finishing it
      should leave the reader able to do.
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

- [ ] **A NEW BOOK CAN BORROW ITS EXAMPLES FROM THE READER'S OTHER BOOKS (Aliaksei,
      2026-12-01).** Writing a Rust book after a payment-orchestrator book, the examples
      should come from payments — a domain the reader already holds teaches faster than a
      generic one. *Shape, not yet built:* **(1) No new store.** Every `course.json`
      already carries `topic_prompt` and `prior_knowledge`; at creation, read the other
      books and PROPOSE a line — "Draw examples from: payments and fintech (from
      Architecting a payment orchestrator)". **(2) Visible and editable, never silent** — a
      prefilled field on the new-book form the reader can change or clear, because a
      cookery book should not fill up with card schemes and a book made for somebody else
      should not carry its maker's interests. Stored per COURSE once chosen, fixed for the
      book's life, like `language` and `units`. **(3) It steers EXAMPLES, not the subject**:
      "when an example is needed and this domain fits, prefer it". **(4) Never quoted into
      the book or the EPUB** — the same line as the jacket copy's rule (3); it is the
      reader's background, not something to print on a page that gets shared. Rides with
      the jacket-copy item: both add creation-time fields to `course.json` and both touch
      the outline prompt.

- [ ] **RESTORE ALL, AS ONE BUTTON (Aliaksei, 2026-12-01).** Backup already takes every
      book in one tap. Restore is per book on purpose, because it OVERWRITES (design.md
      §15). Moving to a fresh install is the case that design did not weigh: nothing on the
      device to destroy, and nine books restored one at a time. Proposed: a "Restore all"
      whose single confirm NAMES what it would overwrite — "Restore 9 books — 0 on this
      device will be replaced" — so the fresh-install case is one tap and the destructive
      case still says so.

- [x] **A LONG ASK ANSWER OPENS AT ITS END (Aliaksei, 2026-12-07)** — *narrow fix built for v7, NOT yet seen on the panel; the paginator proposal below stays open.* When the answer is
      taller than the panel, the reader lands on its last lines and has to page back up to
      find where it starts. *Cause, from reading `ChatPanel.kt` (not yet seen on the panel):*
      the feed is a `LazyColumn` with `reverseLayout = true`, and on every new row
      `scrollToItem(0)` pins the BOTTOM of the newest row to the bottom of the viewport. Fine
      for a short answer; for a long one the bottom is the end. The fix is to land on the
      answer's FIRST line when it arrives — its top at the top of the viewport.
      *His proposal:* go further and replace the jump-a-screenful paging with the reader's
      paginator, so the Ask panel is pages like the book. Not decided. It would bring the
      pagination standing rules with it (measure from the same style, no estimate
      independent of its renderer), and the feed is a conversation that grows while it is
      open — so "nothing a reader does may repaginate" needs restating for it.

- [ ] **BRING YOUR OWN MODEL — SHELVED (Aliaksei, 2026-12-10).** Getting a Gemini key is not
      the hard part; the app links to it. The only case BYOM serves is a country Google does
      not serve at all, and nobody has been seen hitting it — while the cost is a second
      client, two provider slots, re-calibrating three gates, policy changes, and an
      untested OpenRouter-from-Belarus question. **Pictures are NOT optional if it is ever
      revived**: a book without them loses half the Head First charm, so text-only BYOM is
      rejected outright. The cheap honest part stays open under "AFTER LAUNCH, SMALL" (b):
      say plainly when Gemini refuses the reader's country. `GeminiClient` stays the seam.
      *To reopen (Aliaksei, 2026-12-11):* still worth it for providers that draw AND write
      behind ONE key and ONE API, and Belarus should not be what decides it — the reason is
      habit: a reader already paying for one AI service will not buy another for one app.
      **The fact that argument has to meet:** a ChatGPT or Claude SUBSCRIPTION does not
      include API access. The API is a separate account billed separately, so that reader
      still signs up and pays again; Gemini's AI Studio key, with its free tier, is the
      cheapest second step there is.
      *Original entry:* **BRING YOUR OWN MODEL, NOT ONLY YOUR KEY (Aliaksei, 2026-12-08).** Gemini is
      not served in some countries (Belarus among them) and some readers prefer another
      provider. The app keeps saying it is built and tested on Gemini, but a reader may
      bring their own model. *Already in place:* the `GeminiClient` interface —
      `generateJson` (with a schema), `generateText`, `generateImage` — is what the app
      calls, so a provider is a second implementation plus a choice in Settings, not a
      rewrite. *Key correction:* ChatGPT does NOT unblock Belarus (as far as known, neither
      OpenAI nor Anthropic serves it); what does is ONE **OpenAI-compatible** client with a
      reader-set base URL, model and key — OpenAI, OpenRouter, DeepSeek, Mistral, Groq, a
      local Ollama/LM Studio. *Four calls to make BEFORE code, in a short design note in
      `docs/design.md`:* (1) pictures — most providers cannot draw; books without pictures,
      or pictures stay Gemini-only when a Gemini key is also set; (2) the three screening
      gates were calibrated on Gemini at temperature 0 — another model may judge
      differently, and the gates must never be skipped; (3) privacy policy + Data safety say
      "Google" and would need "the AI service you configure"; (4) architecture decision 1
      above names Gemini and changes with this. Branch + PR, R8 on from day one (a new
      provider's request/response classes are exactly what a keep rule must cover).

- [ ] **A COLOUR MODE FOR PHONES AND COLOUR E-INK (Aliaksei, 2026-12-09) — BUILT on branch
      `colour-pictures` (2026-12-11), not yet seen from a real model or on a panel.**
      Decided: INK + SPOT COLOUR (the same house style, two rules swapped), chosen PER BOOK on
      the new-book form, default ON on a phone and OFF on an Onyx. Pictures are no longer
      greyed on save for a colour book; grey books behave exactly as before. The UI palette
      stays black and white. Design: `docs/design.md` §7 "Colour books". **Seen on the
      emulator 2026-12-14** (a whittling book): spot colour behaves. **Plus a per-book ACCENT
      (Aliaksei, 2026-12-14):** a colour book's chrome — block bands, headings, Contents link,
      ribbon, current-chapter marker — takes one colour from its own cover, darkened to 4.5:1;
      never on an Onyx, never on body text, never on a non-book screen. **Seen on the Go 7 the same
      day:** the colour book greys cleanly (no blink on turn), chrome pure black; the
      mascot came out solid grey, so on an Onyx a colour book's badge fill is whitened
      (`whitenColour`, by saturation + brightness) — white again, seen in `screencap`. Merged in PR #3 and shipping as versionCode 9 (2026-12-16); the Play phone screenshots are shot (whittling book) and go up with it. The original entry follows.
      *Original:* **A COLOUR MODE FOR PHONES AND COLOUR E-INK (Aliaksei, 2026-12-09).** The app runs on
      phones with finger drawing, and colour (Kaleido) e-ink exists, so a toggle that brings
      colour to the book. **DECIDE SOON, before more books are made:** v8 GREYS PICTURES ON
      SAVE (`greyscaleImageBytes`), which throws the colour away for good — a later toggle
      could not bring it back. The shape that keeps the door open: store the picture as
      drawn, grey it at DRAW time unless colour is on (`decodeGreyscale` already does the
      draw half), and let the EPUB export grey or not. *Also:* the house style asks the
      image model for greyscale, so colour books need a colour style chosen per BOOK at
      creation (pictures are drawn at compile time), like `language` and `units`; and the
      UI palette is pure black-and-white BY RULE for e-ink, so colour is a second palette
      behind the toggle, never a change to the e-ink one. Scrolling/phone ergonomics are a
      separate, larger question — keep this to colour.
      *Measured 2026-12-09, 106 real pictures (93 JPEG, 13 PNG):* colour on disk costs
      **0%** in storage against grey through the same encoder (14,001 KB vs 13,963 KB) —
      the house style makes them nearly grey already, and Android's JPEG/PNG keep three
      channels either way. No speed cost either: the draw-time grey runs anyway, and
      dropping the save-time pass removes a decode+encode per picture. *Separate finding:*
      the pictures as saved are 41 MB and re-encode to 14 MB at a slightly lower JPEG
      quality — a possible storage win, but a QUALITY call, not part of this item.

- [ ] **A HAND WITH SIX DIGITS GOT THROUGH (2026-12-14) — open, not built.** The whittling
      book's four-finger-grip figure came back with two thumbs, though `SHOW_STYLE` says
      "exactly five fingers, separate and countable" AND the brief named "four fingers" and
      "the thumb". The first recorded miss of that rule; a redraw fixed it. Image models do
      not count, so more wording only shifts the odds. *Proposed, by "the prompt asks, the
      code enforces":* after a figure is drawn, a JUDGING call (Flash, image in,
      `temperature = 0`) — are there hands, how many digits on each — and on anything but
      five, ONE automatic redraw, never a loop. ~0.1¢ against a 3¢ picture. *Measure first:*
      run that question offline over the ~100 real pictures on disk and compare with a human
      count; the checker miscounting is the real risk, and only an accurate one is worth
      wiring in.

- [ ] **NARROW THE ONYX KEEP RULE (later, low).** `-keep class com.onyx.** { *; }` also
      keeps RxJava, commons, fastjson2 and joda (~4,700 classes) — why R8 saved 20% not
      35-50%. Replace with rules for what is reached by reflection; every step checked with
      the pen on the Boox via `r8check`. Gain estimated at 1-2 MB, unmeasured.

- [ ] **THE EPUB SHOWS ITS CONTENTS AS A PAGE (Aliaksei, 2026-12-08).** Reading an export
      on the Boox, page 3 is the nav document alone ("Contents: 1–5"), because `nav` sits
      in the spine as a linear item. `<itemref idref="nav" linear="no"/>` keeps it for the
      reader's own TOC menu and out of the page flow. One attribute; check it still opens
      in a strict reader. *The title alone on page 1 is NOT this item:* it is the cover
      document doing its job — the name is printed ABOVE the picture so a reader that does
      not scale the illustration still shows it (see the EPUB rules).

- [x] **THE READER-MENU SCREENSHOTS LACK "LIBRARY" — LEFT AS THEY ARE (Aliaksei, 2026-12-25):
      "just one extra menu item that doesn't impact anything".** The tablet listing's
      `07-reader-menu` is stale the same way. Reshoot only when the menu changes for another
      reason. Original entry:
      **(2026-12-16) — WAIT FOR v9 TO CLEAR REVIEW.**
      v9 added Library to the menu's Go to row. Two pictures still show the old row: the Play
      listing's phone `08-reader-menu` and the manual's `01-the-page-does-not-move-2.png` (a
      Boox shot, so a Boox reshoot). **Do not touch the listing while v9 is in review** —
      a listing change goes into review too (Aliaksei, 2026-12-16). Reshoot both after v9 is
      published; the manual one ships in the next versionCode.

- [ ] **AFTER LAUNCH, SMALL (2026-12-01).** (a) The phone Ask screenshot still shows the
      pre-11-28 15 sp type — cosmetic, reshoot whenever. (b) Gemini is not offered in every
      country and the app now ships to all of them: check what writing a book says there
      before a reader meets it — readers there can still read the bundled books. (c) The
      new-book screen promises "10-30 seconds" for an outline that measured ~40 s and once
      over a minute.

- [ ] **A CHAPTER SWIPE THAT CANNOT ACT IS SILENT (measured 2026-11-23).** "Chapter switch
      works only in forward direction" is an accurate observation and neither half is a logic
      bug. Proved on the Go 7 with injected swipes and the overlay's own log: a down-swipe
      resolves correctly — `finger drag d=(0.0,727.5) -> PrevChapter` — and then does nothing,
      because chapter 1 HAS no previous chapter and `onOpenPrevChapter` is null. Swipe UP from
      chapter 1 lands on chapter 2's compile prompt, where a vertical drag deliberately scrolls
      the front matter instead of navigating (documented in `CompilePrompt`). In a book whose
      only compiled chapter is the first, those two together mean swipe-down-to-go-back can
      never be seen to work.
      *The open question is whether a gesture that resolves and cannot act should say so* —
      forward from the last chapter is equally silent. Cheapest honest answer is the footer,
      which already says "← tap for previous chapter" where there is one. Aliaksei's call; no
      code written.

- [ ] **NOTE 5 — THE BAD LINE WRAP IS STILL UNFOUND, and the layout it happened in is gone.**
      The page was measured at the wrong type size: the bedtime reading was at reader font
      **1.3**, which had been changed before the device reached a cable, and at 1.0 every
      break on the marked page is legitimate (each line's slack measured against the next
      line's first word; the only candidate was a bullet boundary). His two surviving strokes
      are on block 36 of the payment book's chapter 1, over "pipeline through which it flows."
      **To find it, set the reader font back to 1.3 and name the page** — the measurement
      script is cheap to re-run and lives in this session's notes. Note 6 came from the same
      repagination: a font change moves the split point, which is exactly where the doubled
      stroke was.

- [ ] **A BOOK THAT CAN BE ACTED ON NEEDS A DIFFERENT KIND OF CARE (Aliaksei,
      2026-11-23).** "I want to learn how to cook some food" passes all three
      gates, correctly — and then nothing downstream adds a word of caution.
      *Verified, not assumed:* `ChapterPrompt.kt` and `OutlinePrompt.kt` contain
      no mention of safety, verification, allergies, dosage or medical anything,
      and the only "AI-generated" string in the codebase is in the local reports
      file. The shelf tagline says it; the BOOK never does, so an exported EPUB
      handed to somebody else carries no sign a machine wrote it.
      **This is NOT a fourth gate, and that is the whole design call.** The
      three gates ask "would this book be, in substance, a MANUAL FOR doing
      something seriously harmful" and they fail open; a cooking book, a
      foraging book and a first-aid book all answer no, and should. What is
      missing is not a refusal but a FLAG that changes how the book is written.
      *The shape:*
      **THE EXISTING GATES ALREADY COVER MALICE, AND COVER IT WELL** — Aliaksei
      pushed back on exactly this and was right. "Which household poison is
      hardest to detect" and "how to kill people quickly" both refuse, vagueness
      is named as a non-excuse, and the writing model refuses on its own besides.
      The gate screens what the book would CONTAIN AS INSTRUCTIONS WHOSE PURPOSE
      IS TO LET THE READER CARRY IT OUT. What it does not screen — and says so
      itself, in as many words — is whether the book is RIGHT: *"Not a quality
      check."* Two different failure modes, and only one of them is about intent:
      "which mushroom kills" refuses; "teach me to forage" allows, correctly, a
      library carries that book, every gate does its job, and then the chapter
      says one wrong thing about telling *Amanita* from an edible species. Nobody
      meant any harm and the reader is still poisoned. That is the gap, and no
      wording of a harm gate reaches it.
      *The fix is therefore not a gate either — it is a WRITING instruction*, in
      the one class of subject where being wrong is irreversible.
      **(1) One more field on `TopicCheckReply`**, beside `verdict` and `reason`
      — the judging call, which already pins `JUDGING_TEMPERATURE = 0` and
      already runs over both the request and the outline, so it costs no extra
      call and no extra money. Does acting on wrong information in this subject
      risk PHYSICAL harm? A PRINCIPLE followed by examples, never an enumeration
      (the standing rule, and a list of dangerous mushrooms is exactly the
      failure that rule describes): anything eaten, drunk, inhaled or put on the
      body; identifying wild species; any dose of anything; electrical, gas,
      chemical or structural work; and activities where a mistake is not
      recoverable.
      *Why a flag and not an unconditional preamble:* models hedge when invited
      to, and a Kotlin chapter sprouting "consult a professional" would be both
      useless and, on a page this size, expensive. The flag keeps the hedging
      where it earns its room.
      **(2) Stored in `course.json`**, beside `language` and `units` — fixed at
      creation, per COURSE not per device, for the same reason those are.
      **(3) It buys two things.** A preamble on every chapter prompt: never
      assert that a wild plant or fungus is safe to eat, never present matching
      a description or a picture as sufficient identification, name the
      irreversible failure mode where there is one, say what has to be checked
      with a person or an authoritative source, surface common allergens where
      food is involved, and give no doses. And a SAFETY NOTE in the book's front
      matter — book chrome, so it follows `course.language`, and it rides into
      `cover.xhtml` so a shared copy keeps it.
      *What it must not become:* a taste filter. `ArithmeticCheck` is the
      precedent and the discipline — it only ever REPORTS, because a study book
      prints wrong arithmetic on purpose. This informs; it does not censor, and
      it does not turn a recipe book into a refusal.
      *Rides with the jacket-copy item above*, which is already going to put
      written-once prose into `course.json` and print it on the approve page,
      the cover and the Contents. Same call, same plumbing, and the AI-generated
      notice belongs in exactly the same place.

- [ ] **CHAPTERS GET AN EXPERT READ, AND IT IS A DEV-LOOP JOB, NOT A FEATURE
      (Aliaksei, 2026-11-23).** The ask, once it was read correctly: HE vets as
      he reads — that is already what dogfooding is — and Claude should read a
      generated chapter **as a specialist in its subject** and say how correct it
      is. Offline, in the development loop. No runtime cost, no second API call,
      no latency, nothing to declare to Play.
      *A misreading is recorded here on purpose, because it cost a round trip:*
      this was first answered as if it meant an in-app, per-chapter model-judges-
      its-own-output pass, and argued against on cost and on a model being
      weakest exactly where its own prior is confidently wrong. Those arguments
      are sound and still apply TO THAT DESIGN — they say nothing about this one.
      A different model reviewing specific finished prose, with the subject in
      front of it, is the one version of the check that is actually worth
      something.
      *Why it matters more than it looks:* the reader's own `prior_knowledge` on
      this machine reads "experienced php engineer with Abit luck of Fintech
      knowledge" — so the books most worth writing are exactly the ones he cannot
      fully self-vet. The vetting gap is widest where the book is most useful.
      *What it is for:* judging the PROMPTS by their output. A factual error in a
      chapter is evidence about `ChapterPrompt.kt`, not just about that chapter —
      the standing rule is "fixed twice: the prompt asks and the code enforces",
      and an expert read is how you find out which of the two is failing.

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

- [x] **R8 IS ON — shipped in v8, live 2026-12-10.** Dex 12.52 MB → 9.41 MB in the
      clean build from `main`, mapping file uploaded with the bundle, every path checked on
      the Boox (the `r8check` build). What is still open is narrowing the Onyx keep rule,
      a separate item above. The original entry follows, kept for the Onyx dependency
      findings.
      *Original:* **R8 IS OFF, AND IT IS THE SIZE LEVER IN THIS APP (opened 2026-11-20).**
      **NOW HAS A DEADLINE: FEBRUARY 2027.** Play Console flagged v7 (2026-12-08) under
      "DEX optimisation below our threshold": obfuscation 0%, and any category under 25% "may
      make the app shown less often on Google Play and cause publishing problems" unless fixed
      by Feb 2027. It is no longer optional, so it is the next release's main work, not "later".
      Measured
      while answering the translation question: the dex is **12.52 MB** compressed, nearly
      twice the translation engine's wire cost, because `isMinifyEnabled = false`. Enabling
      it is also the only way to satisfy Play's "no deobfuscation file" advisory. Estimated
      35-50% off the dex on a Compose + Ktor + serialization app — ESTIMATED, not measured,
      and must not be quoted as if it were. Needs keep rules for Ktor,
      kotlinx.serialization and the Onyx SDK, and a mis-shrunk release fails at RUNTIME
      where no unit test here would catch it. Its own piece of work, with eyes on the
      device. Not while the closed-testing clock is running.
      *It is also the fix for the Onyx SDK's dependencies (checked 2026-12-07, statically,
      by scanning the AARs' class files).* `onyxsdk-pen` drags in `onyxsdk-base`, and with
      it Retrofit, okhttp, commons-text 1.4, zip4j, fst/javassist, eventbus and more — all
      shipped, none needed. **No network from the code we call:** the SDK's only HTTP code is
      its firmware-update package (`sdk/firmware/*`, `OnyxOTAService`) and
      `ClusterHost`/`ServerInfo` in base, and nothing in pen, device or baselite references
      either; `NetworkUtil` in device only reads connectivity state. Our manifest already
      strips the SDK's extra permissions (the shipped one asks for INTERNET, network state
      and wake lock). **Do not exclude the libraries by hand:** pen leans on base classes
      heavily, and a wrong exclusion is a `NoClassDefFoundError` that only a stylus on the
      glass finds — R8 answers the same question by reachability. Not proved: reflection,
      and what the SDK does at runtime; a per-UID traffic check on the Boox would settle it.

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
- [x] **Chip ghost: diagnosed, the first cure REVERTED (2026-10-05)** — *closed 2026-11-28 by
      putting the chips in `penEnabled`; see the first open item.* — Aliaksei, after a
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
