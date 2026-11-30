package com.inkfirst.app.ui

import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Rect as AndroidRect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.viewinterop.AndroidView
import com.inkfirst.core.InkPoint
import com.inkfirst.core.Stroke
import android.graphics.PorterDuff
import com.onyx.android.sdk.api.device.epd.EpdController
import com.onyx.android.sdk.api.device.epd.UpdateMode
import com.onyx.android.sdk.data.note.TouchPoint
import com.onyx.android.sdk.pen.RawInputCallback
import com.onyx.android.sdk.pen.TouchHelper
import com.onyx.android.sdk.pen.data.TouchPointList
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Onyx-SDK-backed ink overlay for Boox devices. Wraps a native SurfaceView
 * with [TouchHelper], which renders stylus strokes DIRECTLY to the EPD
 * framebuffer at native latency (no Compose recomposition round-trip).
 *
 * Layer stack (bottom → top in Compose sibling order):
 *   1. SurfaceView + TouchHelper. `setZOrderOnTop(true)` puts it on top
 *      of every Compose sibling VISUALLY regardless of declaration order,
 *      so Onyx-EPD strokes are always visible above the Compose Canvas
 *      below. Onyx reads stylus input via a low-level EPD driver hook that
 *      is INDEPENDENT of Android view touch dispatch — so we can safely
 *      claim/consume stylus events at the Compose level without breaking
 *      the draw path.
 *   2. Compose Canvas rendering persisted strokes for the current page.
 *      Drawn UNDER the SurfaceView by z-order.
 *
 * A single [pointerInput] on the outer Box handles:
 *   - Stylus events → CONSUME them so the reader's page-turn gesture on
 *     the parent Box doesn't fire on stroke end (regression seen in the
 *     first Onyx attempt). Onyx SDK still receives the stylus via its
 *     EPD hook — Compose consumption doesn't reach that path.
 *   - Finger TAP on an existing stroke → fire onStrokeTapped and consume
 *     the stream (opens the tap-chip; parent page-turn skipped). A press
 *     HELD past TAP_MAX_MS is left alone even over a stroke, because that
 *     is a text selection starting.
 *   - Finger DOWN that misses → do NOT consume, letting the parent's
 *     page-turn gesture handle it normally.
 *
 * Erase does not come from the SDK: Onyx's onRawErasing callbacks have
 * never fired on the Boox Go 7 pen we tested. Instead the interop filter
 * below OWNS any contact whose MotionEvent says eraser tip or barrel
 * button, collects its path, erases whatever it crossed on release, and
 * asks for a panel unlock so the change (and the driver's own ink of the
 * sweep) becomes visible. The tap-chip's "Delete" button still works too.
 *
 * Phantom strokes (EPD-drawn stroke staying visible while the Compose
 * Canvas below also draws the newly-persisted stroke) are a known issue.
 * The proper fix is the bitmap+blit pattern from [onyx-pen-sdk] memory;
 * not yet implemented.
 *
 * On non-Boox devices [TouchHelper] init throws — caught and logged.
 * The overlay is then non-functional but the app doesn't crash.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun OnyxInkOverlay(
    pageStrokes: List<Stroke>,
    blockTopY: (globalIdx: Int) -> Float?,
    /**
     * The block's top as actually drawn on this page. Equals [blockTopY]
     * except for the continuation of a split paragraph, where [blockTopY]
     * reports a virtual top above the page so stored ink keeps one coordinate
     * space. A stroke rendering above this edge was drawn on a line that now
     * lives on the previous page, and belongs to that page alone.
     */
    blockVisibleTop: (globalIdx: Int) -> Float? = { null },
    /** Where this block's slice on THIS page stops — see [belongsToThisPage]. */
    blockVisibleBottom: (globalIdx: Int) -> Float? = { null },
    /**
     * The block, if any, that carries on past the foot of THIS page.
     *
     * Its slice stops where its box stops, and everything from there on is
     * the next page's piece — including the slop band a mark drawn high on
     * its first line sits in. See [belongsToThisPage].
     */
    continuedBlockIndex: Int? = null,
    /**
     * One line of a SPLIT block's text, in px, or 0 for a block that is whole
     * on this page. Lets [belongsToThisPage] tell an underline of the last
     * line from a ring round the first — see [splitBoundaryShift].
     */
    splitLineHeight: (globalIdx: Int) -> Float = { 0f },
    /**
     * This page's piece of a SPLIT block — see [belongsToThisPage] and
     * [Stroke.piecePx]. Null for a block that is whole.
     */
    pieceOf: (globalIdx: Int) -> PieceInfo? = { null },
    pageBlockRange: IntRange,
    /**
     * Distance from this overlay's left edge to the left edge of the TEXT.
     *
     * The overlay spans the whole page so the margins can be written in; the
     * text column is inset from it by the reader's margin setting. Stroke
     * coordinates stay relative to the TEXT, not to the overlay — which keeps
     * the on-disk format unchanged (ink drawn before the overlay grew still
     * lands where it was drawn) and lets [extractStrokeText] keep comparing
     * stroke x against a text layout directly. Ink in the left margin simply
     * has a negative x, which is the honest description of where it is.
     */
    textInsetPx: Float = 0f,
    onStrokeAdded: (Stroke) -> Unit,
    onStrokeErased: (Stroke?) -> Unit,
    /**
     * Resolve what a finger contact means. Pure query, no side effects — it is
     * called BEFORE anything is acted on, because this overlay has to know the
     * meaning in advance to give the panel the right treatment (see the
     * ordering note in the finger branch).
     *
     * The overlay reports and resolves its own taps rather than letting them
     * fall through: in this mode the SDK is attached to the host view's touch
     * stream and the parent's detector never sees the release, so tap-to-turn
     * silently stopped working. But it does not DECIDE — the caller owns the
     * one ladder, which is what stops the two detectors drifting apart.
     *
     * Coordinates are overlay-local pixels plus the overlay's own width and
     * height, because the zone rule measures against them. [strokeHit] is the
     * stroke under the contact, hit-tested here since only this side holds the
     * page's ink.
     */
    resolveTap: (x: Float, y: Float, width: Float, height: Float, strokeHit: Stroke?) -> TapAction,
    /**
     * Resolve what a finger DRAG means, from its total displacement.
     *
     * Same argument as [resolveTap], for the contact shape the tap ladder
     * cannot describe. The caller owns the thresholds as well as the rules —
     * they are measured in dp and this overlay has no density to convert with.
     */
    resolveSwipe: (dx: Float, dy: Float) -> TapAction,
    /** Carry out what [resolveTap] or [resolveSwipe] decided. */
    onTapAction: (TapAction) -> Unit,
    /**
     * Whether a stroke chip is currently showing. Not used to decide anything
     * — that is [resolveTap]'s job — but a chip appearing or leaving needs the
     * panel unlocked, and only this side can ask for that.
     */
    chipOpen: Boolean = false,
    /**
     * Whether the pen may draw at all.
     *
     * False whenever a menu, panel or modal is open over the page. The SDK
     * inks at driver level — onto the glass, below Android's framebuffer but
     * visibly on top of whatever is rendered after it — so without this the
     * pen happily draws on the chapter underneath an open dialog. The
     * Add-note overlay is the worst of it: a box that invites you to write,
     * with the writing landing on the page behind it.
     */
    drawingEnabled: Boolean = true,
    /**
     * The chip's own bounds in overlay-local pixels, used to scope the repaint
     * that shows and hides it.
     *
     * Without this the chip was announced by GC-ing a full-width band a
     * quarter of the screen tall — a lot of panel to flash for one small pill,
     * and the last visible blink after the overlay repaint was scoped. Falls
     * back to the band when no chip has been laid out yet.
     */
    chipRect: AndroidRect? = null,
    modifier: Modifier = Modifier,
) {
    val addedRef = rememberUpdatedState(onStrokeAdded)
    val erasedRef = rememberUpdatedState(onStrokeErased)
    val resolveTapRef = rememberUpdatedState(resolveTap)
    val resolveSwipeRef = rememberUpdatedState(resolveSwipe)
    val drawEnabledRef = rememberUpdatedState(drawingEnabled)
    val chipRectRef = rememberUpdatedState(chipRect)
    val tapActionRef = rememberUpdatedState(onTapAction)
    val strokesRef = rememberUpdatedState(pageStrokes)
    val blockTopYRef = rememberUpdatedState(blockTopY)
    val blockVisibleTopRef = rememberUpdatedState(blockVisibleTop)
    val blockVisibleBottomRef = rememberUpdatedState(blockVisibleBottom)
    val continuedIndexRef = rememberUpdatedState(continuedBlockIndex)
    val splitLineHeightRef = rememberUpdatedState(splitLineHeight)
    val pieceOfRef = rememberUpdatedState(pieceOf)
    val rangeRef = rememberUpdatedState(pageBlockRange)
    val insetRef = rememberUpdatedState(textInsetPx)

    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val touchHelperRef = remember { mutableStateOf<TouchHelper?>(null) }
    val startTouchRef = remember { mutableStateOf<TouchPoint?>(null) }
    // Screen position of the drawing surface, refreshed at each stroke start.
    val originRef = remember { mutableStateOf(0f to 0f) }
    /** Guards against the list and move callbacks both emitting one stroke. */
    val emittedRef = remember { mutableStateOf(false) }
    /** Whether a finger is on the glass right now, and when one last left it. */
    val fingerDownRef = remember { mutableStateOf(false) }
    // Seeded to "long ago" rather than 0 so the grace-period arithmetic is
    // meaningful before the first touch.
    val fingerUpAtRef = remember { mutableStateOf(0L) }
    /** Whether the pen is currently in contact, per the SDK's own signals. */
    val penActiveRef = remember { mutableStateOf(false) }
    /** Tool type of the most recent MotionEvent — the authoritative pen/finger signal. */
    val lastToolRef = remember { mutableStateOf(MotionEvent.TOOL_TYPE_UNKNOWN) }
    val penContactRef = remember { mutableStateOf(false) }
    val uiScope = rememberCoroutineScope()
    val unlockJobRef = remember { mutableStateOf<Job?>(null) }
    /**
     * True from the DOWN of an eraser contact (eraser tip, or barrel button
     * held) to its UP. Set and cleared only by the interop filter below,
     * which has to OWN that contact to see its UP at all.
     */
    val eraseModeRef = remember { mutableStateOf(false) }
    /** Points the eraser has passed over during the current contact. */
    val eraseTrail = remember { mutableListOf<Pair<Float, Float>>() }
    /**
     * Uptime when the last eraser contact lifted. Lets the raw commit path
     * recognise a barrel-button sweep whose SDK end callback lands a few ms
     * after the MotionEvent UP already cleared [eraseModeRef].
     */
    val eraseEndedAtRef = remember { mutableStateOf(0L) }
    /** Set once the SurfaceView is built, so the interop filter can ask for an unlock. */
    val unlockRequestRef = remember { mutableStateOf<((String) -> Unit)?>(null) }
    /**
     * Whether a repaint is owed, tracked separately from the unlock job that
     * asked for it. Unlock jobs supersede one another — each one cancels the
     * last — and a finger tap generates a raw-drawing cycle of its own, so
     * the `draw` unlock that follows a page tap by ~90ms was cancelling the
     * `pageTurn` unlock before it ever ran. Measured: 24 page taps, zero
     * repaints, and no log line either, because a cancelled job logs nothing.
     * The debt outlives the request: whichever unlock finally runs pays it.
     */
    val repaintPendingRef = remember { mutableStateOf(false) }
    /** Whether the driver's ink layer is owed a wipe. See [CLEAR_REASONS]. */
    val clearPendingRef = remember { mutableStateOf(false) }
    /**
     * Whether that wipe has to take the WHOLE layer rather than the repaint
     * rect.
     *
     * A page turn is the case that needs them separated. The layer must go
     * entirely — every stroke on it belongs to the page being left — while
     * the panel refresh wants to be scoped to just the pixels that ink
     * occupied, or turning a page flashes the screen. One rect cannot answer
     * both questions, and before this it was answering the wipe's.
     */
    val clearWholeRef = remember { mutableStateOf(false) }
    /**
     * Whether the owed repaint is putting a CHIP away, and so has to wait for
     * the panel to show the page without it first. See [CHIP_CLOSE_SETTLE_MS].
     */
    val settleBeforeRepaintRef = remember { mutableStateOf(false) }
    /** Overlay size in px, so a repaint can be scoped from outside a gesture. */
    val overlaySizeRef = remember { mutableStateOf(0 to 0) }
    /** Previous value of [chipOpen], to notice the transitions. */
    val chipWasOpenRef = remember { mutableStateOf(false) }

    /**
     * The region to repaint, or null for the whole view. Set by the erase
     * path, which knows exactly which pixels it changed.
     */
    val repaintRectsRef = remember { mutableStateOf<List<AndroidRect>>(emptyList()) }

    /**
     * Add a region to the next repaint. Never replaces one already queued.
     *
     * One action routinely changes two far-apart places: deleting a stroke
     * from its chip removes the ink, wherever it sits on the page, AND the
     * chip pill at the bottom. Two earlier shapes of this both failed, in
     * opposite directions. Merging them into one rectangle gave a bounding
     * box of everything in between, so deleting one underline blinked most of
     * the page — the September lesson, that the flash is the SCOPE and not
     * the mode. Then a single rect with a second slot: the chip's effect
     * wrote the slot unconditionally and OVERWROTE the ink's region, so the
     * pill was refreshed and the ink was left on the glass. That is the
     * stroke ghost, and it survived a page turn because by then the stroke
     * was gone from the model and nothing knew where it had been.
     *
     * A queue has neither failure: every region that asks gets its own
     * invalidate, at its own size, and no writer can silently displace
     * another's.
     */
    fun queueClipped(rect: AndroidRect) {
        val queued = repaintRectsRef.value
        if (queued.size >= MAX_REPAINT_RECTS) {
            // Pathological, but a runaway queue of invalidates would be
            // worse than one box: merge into the last rather than grow.
            val merged = union(queued.last(), rect) ?: rect
            repaintRectsRef.value = queued.dropLast(1) + merged
        } else if (rect !in queued) {
            repaintRectsRef.value = queued + rect
        }
    }
    fun queueRepaint(rect: AndroidRect?) {
        if (rect == null) return
        // A REFRESH AIMED OFF THE PANEL IS A GUARANTEED NO-OP, and it is worse
        // than no refresh at all because the debt is marked paid.
        //
        // Measured on the Go 7, 2026-11-23, from the device's own log:
        //   repaint(pageInk, GC, rects=[Rect(81, 1740 - 655, 1808)] +0,114)
        // against an overlay 1497 tall on a panel 1680 tall. That is the
        // clean-up that wipes ink a page turn left behind, pointed 240px
        // below the bottom of the screen — so the driver's copy of the stroke
        // stayed on the glass, invisible to `screencap` (which the driver
        // bypasses) and therefore invisible to every check made from here.
        //
        // It happens when ink can no longer be placed: a stroke is anchored
        // to a block and an offset, the reader changes type size, and the
        // offset now names a line the block no longer has. `inkRegion` does
        // the arithmetic faithfully and gets a region off the page.
        //
        // So: clip to the overlay, and DROP a rect with nothing left. The
        // repaint debt outlives the rect queue, and an empty queue already
        // means "refresh the panel outright" — which is the right answer for
        // ink we have lost track of, and the only one that reaches the glass.
        val (ow, oh) = overlaySizeRef.value
        if (ow > 0 && oh > 0) {
            val clipped = AndroidRect(rect)
            if (!clipped.intersect(0, 0, ow, oh)) {
                Log.d(TAG, "repaint rect $rect is off the overlay (${ow}x$oh) — full refresh instead")
                return
            }
            return queueClipped(clipped)
        }
        queueClipped(rect)
    }


    // A chip both APPEARING and DISAPPEARING changes the panel, and neither
    // was being paid for. While raw drawing is live the driver owns the
    // panel and Compose's output sits unseen in the framebuffer, so the
    // enclosure chip was drawn and never shown — "almost never an auto chip"
    // — and then, closed by a button or a page turn, it left its pixels
    // behind as a chip-shaped ghost over the next page. The tap-chip path
    // asked for an unlock on open and nothing else did, which is why only
    // that one was reliable.
    //
    // Scoped to the band chips live in: a solid black pill ghosts hard, but
    // repainting the page to put one away is the flash we removed earlier.
    // Hand the pen to the page, or take it away when something opens over it.
    LaunchedEffect(drawingEnabled) {
        if (drawingEnabled) {
            try {
                touchHelperRef.value?.setRawDrawingEnabled(true)
            } catch (t: Throwable) {
                Log.w(TAG, "re-enable drawing failed", t)
            }
        } else {
            // Standing the driver down is not enough on its own: ink already
            // on the glass sits above whatever Compose renders next, so an
            // open dialog would wear the page's underlines across it.
            //
            // But only the INKED pixels can bleed, so only they need
            // repainting. The first version of this asked for the whole panel
            // and that is precisely the blink the erase work removed in
            // September: the flash was never the GC mode, it was the SCOPE.
            // A page with no ink on it — the common case when the format menu
            // opens — now costs nothing at all.
            val region = inkRegion(strokesRef.value, blockTopYRef.value, insetRef.value)
            if (region == null) {
                try {
                    touchHelperRef.value?.setRawDrawingEnabled(false)
                } catch (t: Throwable) {
                    Log.w(TAG, "stand-down failed", t)
                }
                Log.d(TAG, "overlay opened over a clean page — no repaint")
            } else {
                queueRepaint(region)
                unlockRequestRef.value?.invoke("overlay")
            }
        }
    }

    /**
     * Ink can leave the page without the eraser: the chip's Delete, and now a
     * mark consumed by the question or the note it became.
     *
     * The driver keeps its own copy of every stroke below Android's
     * framebuffer, so removing one from the model changes nothing on the
     * glass — Compose redraws the page without it and the physical black
     * stays. The erase path already pays for this; these other routes did
     * not, and the more of them there are the more often a reader is left
     * looking at ink the app believes it deleted.
     *
     * Watched here rather than announced by the caller because this is the
     * only side that knows where a stroke's pixels are.
     */
    val lastStrokesRef = remember { mutableStateOf<List<Stroke>>(emptyList()) }
    val lastRangeRef = remember { mutableStateOf<IntRange?>(null) }
    /**
     * Where this page's ink sits, measured once the page has settled, and
     * kept so the NEXT page turn knows which pixels to repaint.
     *
     * It has to be captured in advance: by the time a page change is
     * observed, the block tops have already moved to the new page and the
     * departed ink can no longer be located.
     */
    val lastInkRegionRef = remember { mutableStateOf<List<AndroidRect>>(emptyList()) }
    /**
     * Whether [s] is DRAWN on this page — the renderer's own question, asked
     * for the repaint that follows a page turn.
     *
     * A split block's strokes are all handed to both of its pages and only
     * one page draws each. The region used to be taken from the lot, so the
     * page a mark was NOT on still paid a GC for it on every turn: measured
     * 2026-11-26, `repaint(pageInk, GC, rects=[Rect(37, 0 - 930, 15)])` on
     * leaving a page whose framebuffer held no ink at all.
     */
    fun drawnOnThisPage(s: Stroke): Boolean {
        val top = blockTopYRef.value(s.blockIndex) ?: return false
        val bottom = blockVisibleBottomRef.value(s.blockIndex)
            ?: overlaySizeRef.value.second.toFloat().takeIf { it > 0f }
            ?: Float.MAX_VALUE
        return belongsToThisPage(
            s, top, blockVisibleTopRef.value, bottom,
            continuesOverleaf = s.blockIndex == continuedIndexRef.value,
            lineHeightPx = splitLineHeightRef.value(s.blockIndex),
            piece = pieceOfRef.value(s.blockIndex),
        )
    }
    LaunchedEffect(pageStrokes, pageBlockRange) {
        // Only within one page. Turning the page changes this list wholesale
        // and the departed strokes belong to blocks that have moved, so their
        // region is meaningless — and a page turn already wipes the layer.
        val samePage = lastRangeRef.value == pageBlockRange
        val gone = if (samePage) lastStrokesRef.value.filter { it !in pageStrokes } else emptyList()
        // The page we just left, and the ink that was on it.
        val leftBehind = if (samePage) emptyList() else lastInkRegionRef.value
        lastStrokesRef.value = pageStrokes
        lastRangeRef.value = pageBlockRange

        if (leftBehind.isNotEmpty()) {
            // A page turn wipes the driver's layer but does not refresh the
            // panel — deliberately, because a GC on every turn is unreadable.
            // The assumption was that the new page's own content redraws over
            // the old ink. It does where the new page has text there and does
            // NOT where it does not, which is why marks from earlier pages
            // reappear as ghosts over blank space.
            //
            // Scoped to where that ink actually was, so the flash is the size
            // of the marks rather than the size of the page, and a page with
            // no ink on it still costs nothing.
            leftBehind.forEach(::queueRepaint)
            unlockRequestRef.value?.invoke("pageInk")
        }
        if (gone.isEmpty()) return@LaunchedEffect
        // An erase reaches here too, and has already scoped a repaint over
        // its sweep AND the strokes it took. Doing it again would be a
        // second flash for the same removal.
        if (SystemClock.uptimeMillis() - eraseEndedAtRef.value < ERASE_COMMIT_GRACE_MS) {
            return@LaunchedEffect
        }
        val region = inkRegion(gone, blockTopYRef.value, insetRef.value)
            ?: return@LaunchedEffect
        queueRepaint(region)
        // A backstop for the same pixels: once the stroke is out of the model
        // nothing else can say where it used to be, so if this repaint is
        // somehow missed the page turn after it has no way to clean up.
        lastInkRegionRef.value = lastInkRegionRef.value + region
        unlockRequestRef.value?.invoke("inkRemoved")
    }

    // Measured after the page has laid out, because a block's top is not
    // known before it. Runs on every pass rather than only on page change:
    // ink added or removed moves the region too.
    LaunchedEffect(pageStrokes, pageBlockRange) {
        withFrameNanos {}
        withFrameNanos {}
        lastInkRegionRef.value = inkRegions(
            pageStrokes.filter(::drawnOnThisPage), blockTopYRef.value, insetRef.value,
        )
    }

    LaunchedEffect(chipOpen) {
        if (chipWasOpenRef.value != chipOpen) {
            // Let the pill lay out and report its bounds before scoping to
            // it. Without this the FIRST chip of a session repainted the
            // fallback band — a quarter of the screen — because the effect
            // ran before onGloballyPositioned had said where the chip was.
            //
            // Deliberately NOT done on close: the pill's bounds are already
            // known, and two frames here would only delay QUEUEING the rect,
            // which risks another scheduleUnlock running first. What the
            // close waits for is the panel — see [CHIP_CLOSE_SETTLE_MS].
            if (chipOpen) {
                withFrameNanos {}
                withFrameNanos {}
            }
            val (w, h) = overlaySizeRef.value
            val known = chipRectRef.value
            if (known != null) {
                // The pill, padded — generously on the way OUT, because that
                // is the direction that ghosts. See [CHIP_CLOSE_PAD_PX].
                val pad = (if (chipOpen) REPAINT_PAD_PX else CHIP_CLOSE_PAD_PX).toInt()
                queueRepaint(
                    AndroidRect(
                        (known.left - pad).coerceAtLeast(0),
                        (known.top - pad).coerceAtLeast(0),
                        known.right + pad,
                        known.bottom + pad,
                    ),
                )
            } else if (w > 0 && h > 0) {
                // Nothing measured yet — fall back to the band.
                queueRepaint(
                    AndroidRect(
                        0,
                        (h * (1f - CHIP_BAND_FRACTION)).toInt().coerceAtLeast(0),
                        w,
                        h,
                    ),
                )
            }
            unlockRequestRef.value?.invoke(if (chipOpen) "chipShow" else "chipClose")
        }
        chipWasOpenRef.value = chipOpen
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { overlaySizeRef.value = it.size.width to it.size.height }
            // Read the tool type straight off the MotionEvent, the way
            // InkOverlay already does for barrel-button and eraser-tip
            // detection. Compose's PointerType reports this firmware's pen as
            // Touch, and the SDK's callbacks carry no tool type at all — but
            // the MotionEvent does, and it is authoritative. This replaces a
            // timing heuristic that guessed "a stroke arriving near a touch is
            // that touch", which misfired both ways.
            //
            // Returns false: this only observes, it never consumes.
            .pointerInteropFilter { event ->
                val tool = event.getToolType(0)
                lastToolRef.value = tool
                val isStylus = tool == MotionEvent.TOOL_TYPE_STYLUS ||
                    tool == MotionEvent.TOOL_TYPE_ERASER
                if (isStylus) {
                    penContactRef.value = event.actionMasked != MotionEvent.ACTION_UP &&
                        event.actionMasked != MotionEvent.ACTION_CANCEL
                }
                // The Boolean this lambda returns follows View.onTouchEvent
                // rules: answering `false` to a DOWN means "not mine", and
                // Compose then delivers NOTHING more from that contact — no
                // MOVE, no UP. So an eraser contact has to be claimed with
                // `true` on its DOWN, or its path and its release are never
                // seen. (The previous version answered false to everything;
                // its MOVE/UP branches were dead code, and the erase flag it
                // latched on DOWN could never be cleared, which turned every
                // later pen stroke into an erase sweep.) Pen and finger
                // contacts still get `false`, so the raw path and the finger
                // gestures below are untouched.
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        // Decided once per contact, from its DOWN. The SDK's
                        // own erase callbacks (onBeginRawErasing and friends)
                        // have never fired on this device, so erase is read
                        // off the MotionEvent — the way InkOverlay does, and
                        // that is proven on this hardware.
                        val erasing = tool == MotionEvent.TOOL_TYPE_ERASER ||
                            (isStylus &&
                                (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0)
                        // Logged on every contact, not only on the ones we
                        // reject. "Ink only from the pen" is decided entirely
                        // by this number, so a report of a stroke that turned
                        // a page instead of drawing is answerable in one line
                        // — and unanswerable without it.
                        Log.d(TAG, "contact down tool=$tool button=${event.buttonState}")
                        eraseModeRef.value = erasing
                        eraseTrail.clear()
                        if (erasing) {
                            eraseTrail += event.x to event.y
                            Log.d(TAG, "erase mode armed (tool=$tool button=${event.buttonState})")
                        }
                        erasing
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (eraseModeRef.value) {
                            // Historical samples too: a fast sweep batches
                            // several positions into one MOVE, and skipping
                            // them is how a sweep jumps over a stroke.
                            for (h in 0 until event.historySize) {
                                eraseTrail += event.getHistoricalX(h) to event.getHistoricalY(h)
                            }
                            eraseTrail += event.x to event.y
                        }
                        eraseModeRef.value
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (eraseModeRef.value) {
                            eraseTrail += event.x to event.y
                            val getTop = blockTopYRef.value
                            val doomed = LinkedHashSet<Stroke>()
                            eraseTrail.forEach { (x, y) ->
                                hitTestForErase(
                                    strokesRef.value, x - insetRef.value, y, getTop,
                                    blockVisibleTop = blockVisibleTopRef.value,
                                    blockVisibleBottom = blockVisibleBottomRef.value,
                                    continuedBlockIndex = continuedIndexRef.value,
                                    splitLineHeight = splitLineHeightRef.value,
                                    pieceOf = pieceOfRef.value,
                                )?.let(doomed::add)
                            }
                            Log.d(TAG, "erase trail pts=${eraseTrail.size} removed=${doomed.size}")
                            // Only these pixels changed: where the eraser
                            // swept (the driver inked that trail too) plus
                            // the strokes it removed. Repainting the region
                            // instead of the view is what keeps an erase from
                            // blinking the whole page black and back.
                            queueRepaint(
                                eraseRegion(eraseTrail, doomed, getTop, insetRef.value),
                            )
                            eraseTrail.clear()
                            eraseModeRef.value = false
                            eraseEndedAtRef.value = SystemClock.uptimeMillis()
                            if (doomed.isEmpty()) {
                                // A miss still reports, with null, so an open
                                // chip can be dismissed by an eraser tap in
                                // empty space — same contract as InkOverlay.
                                erasedRef.value(null)
                            } else {
                                doomed.forEach(erasedRef.value)
                            }
                            // The model changed, but the panel is frozen while
                            // the driver holds it, and the driver may have
                            // inked the sweep itself. The unlock shows the
                            // former and wipes the latter.
                            unlockRequestRef.value?.invoke("eraseTrail")
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    when (down.type) {
                        PointerType.Stylus, PointerType.Eraser -> {
                            // Consume the DOWN only, so the parent's page-turn
                            // gesture ignores this contact — but let every
                            // MOVE through untouched.
                            //
                            // Swallowing the moves is what limited a stroke to
                            // its begin and end sample: FEATURE_APP_PEN_TOUCH_RENDER
                            // still routes pen motion through normal Android
                            // dispatch, and consuming it here starved the SDK's
                            // move callback. Symptom was backwards-looking — a
                            // quick flick reported 20+ points while a slow,
                            // deliberate line reported 2 — because the longer
                            // the contact, the more moves we ate.
                            down.consume()
                            // Bounded, and it only consumes the RELEASE.
                            //
                            // Consuming the moves starves the SDK (that was
                            // the one-point-per-stroke bug), but the release
                            // has to be consumed or the parent reads the pen
                            // stroke as a tap and turns the page.
                            //
                            // The timeout is the important part: Onyx takes
                            // the pen at driver level, so Compose is not
                            // guaranteed to ever see the release. Without a
                            // bound this loop hung forever and awaitEachGesture
                            // never restarted — which is why tap-on-stroke
                            // worked on a fresh page and then died the moment
                            // anything was drawn.
                            withTimeoutOrNull(PEN_CONTACT_TIMEOUT_MS) {
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull() ?: break
                                    if (!ch.pressed) {
                                        ch.consume()
                                        break
                                    }
                                }
                            }
                        }
                        PointerType.Touch, PointerType.Mouse -> {
                            // This firmware reports the pen as Touch here, so
                            // Compose's type is not trustworthy — consult the
                            // MotionEvent tool type instead. A pen contact must
                            // not be treated as a tap, and must not suppress
                            // its own stroke.
                            val tool = lastToolRef.value
                            if (tool == MotionEvent.TOOL_TYPE_STYLUS ||
                                tool == MotionEvent.TOOL_TYPE_ERASER
                            ) {
                                return@awaitEachGesture
                            }
                            fingerDownRef.value = true
                            fingerUpAtRef.value = System.currentTimeMillis()
                            val at = down.position
                            val hit = hitTestForErase(
                                strokesRef.value, at.x - insetRef.value, at.y,
                                blockTopYRef.value,
                                TAP_SLOP_PX,
                                blockVisibleTopRef.value,
                                blockVisibleBottomRef.value,
                                continuedIndexRef.value,
                                splitLineHeightRef.value,
                                pieceOfRef.value,
                            )
                            Log.d(
                                TAG,
                                "finger down at=(${at.x},${at.y}) strokes=${strokesRef.value.size} hit=${hit != null}",
                            )
                            // try/finally, not plain sequence: a tap that
                            // turns the page recomposes this overlay and
                            // CANCELS the gesture coroutine mid-way. Without
                            // the finally the "finger is down" flag latched on
                            // forever, and every pen stroke after the first
                            // page turn was discarded as if a finger had made
                            // it — the pen appeared to die after one tap.
                            try {
                                val w = size.width.toFloat()
                                val h = size.height.toFloat()
                                // Before the first layout pass there is no
                                // geometry to resolve a zone against.
                                if (w > 0f) {
                                // WATCH the contact; do not decide on its DOWN.
                                //
                                // Deciding on the DOWN is what killed every
                                // swipe on this path: a contact in a turn band
                                // had already turned the page before the finger
                                // had moved far enough to be a drag, so
                                // swipe-to-turn and swipe-up-for-next-chapter
                                // both simply stopped existing the day the SDK
                                // took over the touch stream.
                                //
                                // What the three outcomes mean:
                                //   lifted quickly      — a tap. Resolve by position.
                                //   moved past the slop — a drag. Resolve by direction.
                                //   held, and still down — a press. Ours to leave
                                //     alone: it is a text selection starting, or a
                                //     finger resting on the page, and acting on
                                //     either is how a rested hand turns pages.
                                val dragStartPx = 10.dp.toPx()
                                var dx = 0f
                                var dy = 0f
                                var dragging = false
                                var release: PointerInputChange? = null
                                withTimeoutOrNull(TAP_MAX_MS) {
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val ch = ev.changes.firstOrNull() ?: break
                                        val pc = ch.positionChange()
                                        dx += pc.x
                                        dy += pc.y
                                        if (!ch.pressed) { release = ch; break }
                                        if (kotlin.math.abs(dx) > dragStartPx ||
                                            kotlin.math.abs(dy) > dragStartPx
                                        ) {
                                            dragging = true
                                            break
                                        }
                                    }
                                }
                                if (dragging) {
                                    // A deliberate swipe outlasts the tap
                                    // window, so follow it to its end on a
                                    // bound of its own. If the release never
                                    // arrives the displacement collected so
                                    // far still says what was meant.
                                    withTimeoutOrNull(DRAG_CONTACT_TIMEOUT_MS) {
                                        while (true) {
                                            val ev = awaitPointerEvent()
                                            val ch = ev.changes.firstOrNull() ?: break
                                            val pc = ch.positionChange()
                                            dx += pc.x
                                            dy += pc.y
                                            if (!ch.pressed) { release = ch; break }
                                        }
                                    }
                                }
                                if (!dragging && release == null) {
                                    Log.d(TAG, "finger held past ${TAP_MAX_MS}ms — left for selection")
                                    return@awaitEachGesture
                                }
                                // The RELEASE is what has to be consumed, and
                                // it only became possible to consume it once
                                // this branch waited for it.
                                //
                                // The reader's own detector resolves on the
                                // release and skips a contact a child already
                                // claimed. While this overlay decided on the
                                // DOWN, the two never collided: acting
                                // recomposed the reader, which re-keyed its
                                // pointerInput and cancelled its gesture
                                // before the release arrived. Deciding on the
                                // release removes that accident, and without
                                // this line both detectors would carry out the
                                // same page turn — two pages for one tap.
                                release?.consume()
                                val action = if (dragging) {
                                    resolveSwipeRef.value(dx, dy)
                                } else {
                                    resolveTapRef.value(at.x, at.y, w, h, hit)
                                }
                                // The ACTION'S NAME, never the action. A
                                // `ShowStrokeChip` carries a whole Stroke, and
                                // a data class prints every InkPoint it holds:
                                // measured at 4100 bytes for ONE line, which
                                // is most of a diagnostic log and shoves the
                                // lines worth reading out of it. (2026-11-23)
                                Log.d(
                                    TAG,
                                    "finger ${if (dragging) "drag d=($dx,$dy)" else "tap at=(${at.x},${at.y})"} " +
                                        "w=$w h=$h -> ${action.label()}",
                                )
                                when (action) {
                                    is TapAction.ShowStrokeChip -> {
                                        down.consume()
                                        tapActionRef.value(action)
                                        // The chip is Compose UI, and while raw
                                        // drawing is live the driver owns the
                                        // panel: Compose's output lands in the
                                        // framebuffer and is not shown. Without
                                        // this the chip appeared only at the NEXT
                                        // refresh — a page turn, or the unlock
                                        // after some later stroke — which read as
                                        // "tap does nothing". Any UI a finger
                                        // opens needs this.
                                        unlockRequestRef.value?.invoke("chip")
                                    }
                                    TapAction.DismissChip,
                                    TapAction.ClearSelection -> {
                                        down.consume()
                                        tapActionRef.value(action)
                                        // A chip is a solid black pill, so it
                                        // ghosts harder than ink does — it leaves
                                        // a pale rectangle where it sat. Scope the
                                        // clear to the band it lives in (bottom,
                                        // full width) rather than the whole page:
                                        // same reasoning as the erase rect, since
                                        // a page-wide GC to put one chip away is
                                        // the flash we just spent the morning
                                        // removing.
                                        queueRepaint(
                                            chipRectRef.value?.let { r ->
                                                AndroidRect(
                                                    (r.left - CHIP_CLOSE_PAD_PX.toInt())
                                                        .coerceAtLeast(0),
                                                    (r.top - CHIP_CLOSE_PAD_PX.toInt())
                                                        .coerceAtLeast(0),
                                                    r.right + CHIP_CLOSE_PAD_PX.toInt(),
                                                    r.bottom + CHIP_CLOSE_PAD_PX.toInt(),
                                                )
                                            } ?: AndroidRect(
                                                0,
                                                (size.height * (1f - CHIP_BAND_FRACTION)).toInt()
                                                    .coerceAtLeast(0),
                                                size.width,
                                                size.height,
                                            ),
                                        )
                                        unlockRequestRef.value?.invoke("chipClose")
                                    }
                                    // The dead middle. Still REPORTED — an
                                    // earlier version swallowed it here, which
                                    // is why a centre tap could not dismiss
                                    // anything: nothing downstream ever heard
                                    // about it. What it skips is the unlock,
                                    // because that wipes the driver's ink
                                    // layer and a contact that means nothing
                                    // must not cost the reader ink already on
                                    // the page.
                                    TapAction.Ignore -> tapActionRef.value(action)
                                    else -> {
                                        // BEFORE the action is carried out, not
                                        // after. A page turn replaces everything
                                        // on the panel, including ink the driver
                                        // painted for the page being left;
                                        // nothing else unlocks here, so that ink
                                        // stayed on the glass over the new page —
                                        // the "line from the previous page, cut
                                        // off at the top" report.
                                        //
                                        // Ordering is the whole fix: acting
                                        // recomposes this overlay and cancels
                                        // this gesture coroutine (see the
                                        // try/finally above), so a call placed
                                        // after it never runs. Measured: 24 page
                                        // taps, zero unlocks. scheduleUnlock
                                        // launches in a scope that outlives the
                                        // gesture, and its debounce means the
                                        // repaint lands after the new page is up.
                                        //
                                        // Every non-chip rung shares this
                                        // treatment, which is what the old code
                                        // did too: it unlocked once, here, and
                                        // let the caller sort out menu from
                                        // marker from page turn.
                                        unlockRequestRef.value?.invoke("pageTurn")
                                        tapActionRef.value(action)
                                    }
                                }
                                }
                            } finally {
                                fingerDownRef.value = false
                                fingerUpAtRef.value = System.currentTimeMillis()
                            }
                        }
                        else -> { /* Unknown type — ignore */ }
                    }
                }
            },
    ) {
        AndroidView(
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    setZOrderOnTop(true)
                    holder.setFormat(PixelFormat.TRANSPARENT)

                    val surface = this
                    // Onyx reports raw points in SCREEN coordinates, while
                    // everything on our side — block tops, stored stroke
                    // points, the Compose Canvas that redraws them — is in
                    // overlay-local space. Read the offset at the START of
                    // each stroke rather than once at surface creation: the
                    // value captured in surfaceCreated came back as
                    // (670,1054) for a view that sits near (38,200), because
                    // the surface is created before the final layout pass.
                    // Onyx reports raw points in VIEW-LOCAL coordinates, the
                    // same space Compose uses — proved by a pen contact and
                    // the Compose touch it generates reporting identical
                    // numbers, (1087,174), 2ms apart. An earlier reading of
                    // the log had this backwards and subtracted the view
                    // origin, which pushed every stored stroke (38,256) away
                    // from where a finger taps: strokes rendered displaced,
                    // hit-testing never matched, and one stroke logged a
                    // negative y of -205. No conversion is needed.
                    //
                    // Note this is the opposite of setLimitRect, which also
                    // wants view-local — the two are consistent; it was only
                    // the "points are screen space" reading that was wrong.
                    fun originOnScreen(): Pair<Float, Float> = 0f to 0f

                    // Samples collected during one pen-down, in screen space.
                    val sampleBuf = mutableListOf<TouchPoint>()

                    /**
                     * While raw drawing is enabled the driver owns the panel
                     * and ordinary posts are not shown — anything Compose
                     * draws lands in the framebuffer invisibly. Disabling and
                     * re-enabling releases it; re-enabling does not re-freeze
                     * until the next stroke begins.
                     *
                     * One mechanism behind three symptoms that looked
                     * unrelated: driver ink surviving an app restart, the
                     * Compose redraw doubling with the driver's copy, and
                     * erase appearing to do nothing while correctly editing
                     * the model.
                     *
                     * Unlocking before the frame carrying the change is
                     * committed flushes the pre-stroke buffer and makes the
                     * ink flash, hence the debounce and the two frame waits.
                     */
                    /**
                     * Wipe the SurfaceView the driver paints raw ink into.
                     * Only safe with raw drawing disabled — the driver owns
                     * the surface otherwise — so every caller sits between a
                     * `setRawDrawingEnabled(false)` and its matching `(true)`.
                     */
                    fun clearSurface(dirty: AndroidRect?) {
                        val holder = surface.holder
                        // A COPY, NEVER THE QUEUED RECT ITSELF.
                        //
                        // lockCanvas(dirty) WRITES BACK through its argument:
                        // the Surface expands it to the region it is actually
                        // going to hand over, and when the surface has not
                        // been drawn to yet it ignores the request entirely
                        // and returns the whole thing. android.graphics.Rect
                        // is mutable, the repaint queue holds the same
                        // instance, and so the pill the chip queued came back
                        // from here grown to the full overlay — which the GC
                        // that followed then repainted. Measured: queued
                        // Rect(452,1328-812,1458), repainted Rect(0,0-1264,1497).
                        //
                        // It showed only on the FIRST clear after the surface
                        // was created, which is why showing a chip blinked and
                        // closing the same chip did not, and why it has come
                        // back more than once looking like a different bug.
                        // The flash is the SCOPE — again.
                        val scratch = dirty?.let { AndroidRect(it) }
                        val canvas = try {
                            // Scoped to the region that changed where we know
                            // it. Wiping the WHOLE layer took every surviving
                            // stroke on the page with it, leaving them to be
                            // repainted from the Compose copy — which is the
                            // blink that erasing one underline produced.
                            if (scratch != null) holder.lockCanvas(scratch) else holder.lockCanvas()
                        } catch (t: Throwable) {
                            Log.w(TAG, "clearSurface: lockCanvas failed", t)
                            null
                        } ?: return
                        try {
                            canvas.drawColor(android.graphics.Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                        } finally {
                            try {
                                holder.unlockCanvasAndPost(canvas)
                            } catch (t: Throwable) {
                                Log.w(TAG, "clearSurface: post failed", t)
                            }
                        }
                    }

                    fun cancelUnlock() {
                        unlockJobRef.value?.cancel()
                        unlockJobRef.value = null
                    }

                    fun scheduleUnlock(reason: String) {
                        if (reason in REPAINT_REASONS) {
                            repaintPendingRef.value = true
                            Log.d(TAG, "repaint armed($reason)")
                        }
                        if (reason == "chipClose") settleBeforeRepaintRef.value = true
                        if (reason in CLEAR_REASONS) {
                            clearPendingRef.value = true
                            // A page turn replaces the whole page, so the
                            // whole layer goes — never a leftover rect from
                            // some earlier erase. The REPAINT that follows is
                            // scoped separately; see [clearWholeRef].
                            if (reason == "pageTurn") {
                                repaintRectsRef.value = emptyList()
                                clearWholeRef.value = true
                            }
                            Log.d(TAG, "clear armed($reason)")
                        }
                        unlockJobRef.value?.cancel()
                        unlockJobRef.value = uiScope.launch {
                            // Ink needs the debounce — unlocking before the
                            // frame carrying a stroke is committed flushes the
                            // buffer and makes it flash — but a chip is
                            // ordinary UI and only needs its frame.
                            //
                            // Waiting 200ms for one made it unpredictable:
                            // every scheduleUnlock cancels the last, so
                            // starting the next stroke inside that window
                            // cancelled the chip's unlock outright, and the
                            // chip surfaced later, mid-stroke, half-drawn, or
                            // seemingly at random. Two frames is enough, and
                            // leaves almost no window to be cancelled in.
                            if (reason !in IMMEDIATE_REASONS) delay(UNLOCK_DEBOUNCE_MS)
                            withFrameNanos {}
                            withFrameNanos {}
                            try {
                                touchHelperRef.value?.let {
                                    it.setRawDrawingEnabled(false)
                                    // With the driver stood down, wipe the
                                    // layer it drew into. Toggling alone
                                    // never cleared it: the driver keeps its
                                    // own copy of every stroke on the panel,
                                    // below Android's framebuffer — which is
                                    // why a leftover stroke is invisible to
                                    // screencap and cannot be tapped, and why
                                    // it survives a page turn to sit over
                                    // whatever text arrives next.
                                    if (clearPendingRef.value) {
                                        clearPendingRef.value = false
                                        val queued = repaintRectsRef.value
                                        if (clearWholeRef.value || queued.isEmpty()) {
                                            clearWholeRef.value = false
                                            clearSurface(null)
                                        } else {
                                            queued.forEach(::clearSurface)
                                        }
                                    }
                                    // Not unconditional: an unlock that
                                    // fires while a dialog is open must not
                                    // hand the pen back to the page beneath it.
                                    //
                                    // AND NOT YET WHEN A CHIP IS LEAVING: the
                                    // pen stays stood down until the refresh
                                    // has gone out. See [CHIP_CLOSE_SETTLE_MS].
                                    if (drawEnabledRef.value && !settleBeforeRepaintRef.value) {
                                        it.setRawDrawingEnabled(true)
                                    }
                                }
                                Log.d(TAG, "unlock($reason)")
                                // Releasing the panel is not repainting it.
                                // The driver inked those pixels directly into
                                // the framebuffer, so they survive every
                                // redraw that merely posts white over them:
                                // Compose drawing the page WITHOUT an erased
                                // stroke asks the panel to put white where it
                                // already believes white is, and the physical
                                // black stays. Hence ghosts of erased strokes,
                                // and fragments of the previous page's ink
                                // surviving a page turn.
                                //
                                // A full-quality refresh is the only thing
                                // that clears them, and it is only worth its
                                // flash when something was actually REMOVED
                                // from the panel — never after an ordinary
                                // stroke, which would flash the page on every
                                // pen lift.
                                if (repaintPendingRef.value) {
                                    // FIRST the panel shows the page without
                                    // the chip, THEN it is refreshed. The
                                    // debt stays armed across the wait, so a
                                    // job cancelled here leaves it for the
                                    // next unlock. See [CHIP_CLOSE_SETTLE_MS].
                                    val settling = settleBeforeRepaintRef.value
                                    if (settling) {
                                        withFrameNanos {}
                                        delay(CHIP_CLOSE_SETTLE_MS)
                                        settleBeforeRepaintRef.value = false
                                    }
                                    repaintPendingRef.value = false
                                    // Repaint the ROOT view, not this one.
                                    // The SurfaceView is transparent and sits
                                    // z-ordered on top; the page itself is
                                    // drawn by Compose UNDERNEATH it. Asking
                                    // the EPD to refresh this view refreshed
                                    // an empty transparent layer, so every
                                    // repaint was a well-aimed no-op — the
                                    // logs showed GC firing over sane rects
                                    // while the ghosts sat there untouched.
                                    val target = surface.rootView ?: surface
                                    val queued = repaintRectsRef.value
                                    if (queued.isNotEmpty()) {
                                        // Overlay-local → root-local: the
                                        // rects were measured against this
                                        // view. One invalidate each, never a
                                        // bounding box over the set — see
                                        // queueRepaint for what merging them
                                        // cost.
                                        val loc = IntArray(2)
                                        surface.getLocationInWindow(loc)
                                        val mode = REPAINT_MODE
                                        queued.forEach { r ->
                                            EpdController.invalidate(
                                                target,
                                                r.left + loc[0], r.top + loc[1],
                                                r.right + loc[0], r.bottom + loc[1],
                                                mode,
                                            )
                                        }
                                        Log.d(
                                            TAG,
                                            "repaint($reason, $mode, rects=$queued +${loc[0]},${loc[1]})",
                                        )
                                    } else {
                                        // Nothing to scope it to: refresh the
                                        // panel outright. repaintEveryThing
                                        // needs no view at all, so it cannot
                                        // be aimed at the wrong one.
                                        val mode = REPAINT_MODE
                                        EpdController.repaintEveryThing(mode)
                                        Log.d(TAG, "repaint($reason, $mode, everything)")
                                    }
                                    repaintRectsRef.value = emptyList()
                                    if (settling) {
                                        // Let the refresh start before the
                                        // driver is handed the panel again.
                                        delay(CHIP_CLOSE_REARM_MS)
                                    }
                                }
                            } catch (c: kotlinx.coroutines.CancellationException) {
                                // A later unlock superseded this one mid-wait.
                                // It runs the same sequence and pays the debt;
                                // rethrow so the coroutine really stops.
                                throw c
                            } catch (t: Throwable) {
                                Log.w(TAG, "unlock($reason) failed", t)
                            } finally {
                                // THE PEN ALWAYS COMES BACK. The chip-close
                                // path leaves the driver stood down across its
                                // wait, and a cancelled job must not leave the
                                // page unable to take ink. Idempotent, and
                                // `finally` runs on cancellation too.
                                if (drawEnabledRef.value) {
                                    try {
                                        touchHelperRef.value?.setRawDrawingEnabled(true)
                                    } catch (_: Throwable) {}
                                }
                            }
                        }
                    }

                    unlockRequestRef.value = { reason -> scheduleUnlock(reason) }

                    fun emitStroke(pts: List<TouchPoint>, source: String) {
                        if (pts.isEmpty()) return
                        // Ink only from the pen. Tool type comes from the
                        // MotionEvent via pointerInteropFilter — the raw
                        // callbacks carry none, and the SDK's own
                        // enableFingerTouch(false) disables the whole reader
                        // on this firmware (pen included), so it is unusable.
                        val tool = lastToolRef.value
                        if (tool != MotionEvent.TOOL_TYPE_STYLUS &&
                            tool != MotionEvent.TOOL_TYPE_ERASER
                        ) {
                            Log.d(TAG, "emit($source) n=${pts.size} dropped — tool=$tool not a pen")
                            // Unlock anyway: the driver already inked this on
                            // the panel and nothing will redraw over it.
                            scheduleUnlock("fingerStroke")
                            return
                        }
                        // Belt and braces: the primary erase path is the
                        // interop filter's MotionEvent trail; this only has
                        // to keep the eraser sweep from being COMMITTED as
                        // ink. Eraser tip: the tool type says so. Barrel
                        // button: the tool type says stylus, so rely on the
                        // erase flag — plus a short grace, because this runs
                        // on the SDK thread and can land a few ms after the
                        // UP that already cleared the flag.
                        val sinceEraseUp = SystemClock.uptimeMillis() - eraseEndedAtRef.value
                        if (eraseModeRef.value ||
                            lastToolRef.value == MotionEvent.TOOL_TYPE_ERASER ||
                            sinceEraseUp < ERASE_COMMIT_GRACE_MS
                        ) {
                            // Treat the gesture as an eraser sweep: anything
                            // it crosses goes. The driver has already inked the
                            // sweep itself on the panel; the unlock wipes it,
                            // because nothing about it is committed.
                            val getTopErase = blockTopYRef.value
                            val doomed = LinkedHashSet<Stroke>()
                            pts.forEach { p ->
                                hitTestForErase(
                                    strokesRef.value,
                                    p.x - insetRef.value, p.y, getTopErase,
                                )?.let(doomed::add)
                            }
                            // Why nothing matched, in numbers: where the sweep
                            // actually went versus where the strokes actually
                            // are, in the same coordinate space.
                            val sxs = pts.map { it.x }
                            val sys = pts.map { it.y }
                            Log.d(
                                TAG,
                                "erase sweep n=${pts.size} removed=${doomed.size} " +
                                    "sweepBox=(${sxs.min().toInt()},${sys.min().toInt()})-" +
                                    "(${sxs.max().toInt()},${sys.max().toInt()}) " +
                                    "strokes=${strokesRef.value.size}",
                            )
                            strokesRef.value.take(4).forEach { st ->
                                val top = getTopErase(st.blockIndex)
                                if (top == null) {
                                    Log.d(TAG, "  stroke blk=${st.blockIndex} top=NULL (skipped)")
                                } else {
                                    val xs2 = st.points.map { it.x }
                                    val ys2 = st.points.map { it.y + top }
                                    Log.d(
                                        TAG,
                                        "  stroke blk=${st.blockIndex} top=${top.toInt()} " +
                                            "box=(${xs2.min().toInt()},${ys2.min().toInt()})-" +
                                            "(${xs2.max().toInt()},${ys2.max().toInt()})",
                                    )
                                }
                            }
                            if (doomed.isNotEmpty()) {
                                mainHandler.post { doomed.forEach(erasedRef.value) }
                            }
                            scheduleUnlock("eraseSweep")
                            return
                        }
                        val (ox, oy) = originRef.value
                        val xs = pts.map { it.x }
                        val ys = pts.map { it.y }
                        // Anchor on the stroke's MIDDLE, not where the pen
                        // happened to land. A circle drawn around text on a
                        // paragraph's first line often starts in the gap
                        // ABOVE it — paragraph spacing is ~37px — so the
                        // "greatest top <= y" rule picked the PREVIOUS block,
                        // and every downstream step then worked faithfully on
                        // the wrong paragraph: "Let us start right at the
                        // beginning. What is an AI, really?" came back for a
                        // mark made two lines below it. The start point is
                        // arbitrary for any shape that is not a left-to-right
                        // underline; the vertical centre is inside the marked
                        // text for underlines, circles and margin bars alike.
                        val centreLocalY = ((ys.min() + ys.max()) / 2f) - oy
                        val startLocalY = pts.first().y - oy
                        val getTop = blockTopYRef.value
                        val anchorIdx = findAnchorBlockOnyx(rangeRef.value, getTop, centreLocalY)
                        Log.d(
                            TAG,
                            "emit($source) n=${pts.size} centreY=$centreLocalY startY=$startLocalY " +
                                "anchor=$anchorIdx " +
                                "extent=${(xs.max() - xs.min()).toInt()}x${(ys.max() - ys.min()).toInt()}px",
                        )
                        if (anchorIdx == null) {
                            Log.w(TAG, "emit($source): no anchor for centreY=$centreLocalY — dropped")
                            return
                        }
                        val anchorY = getTop(anchorIdx) ?: 0f
                        // A single sample is a dot, not a failure — and a
                        // degenerate one-point path draws nothing, so give it
                        // a second point to round-cap against.
                        val source2 = if (pts.size == 1) pts + pts else pts
                        val stroke = Stroke(
                            blockIndex = anchorIdx,
                            points = source2.map {
                                InkPoint(
                                    x = it.x - ox - insetRef.value,
                                    y = (it.y - oy) - anchorY,
                                    pressure = it.pressure,
                                )
                            },
                            brush = "pen",
                            created = LocalDate.now().toString(),
                        )
                        mainHandler.post { addedRef.value(stroke) }
                    }

                    val callback = object : RawInputCallback() {
                        override fun onBeginRawDrawing(shortcut: Boolean, point: TouchPoint) {
                            cancelUnlock()   // don't refresh mid-writing
                            originRef.value = originOnScreen()
                            Log.d(TAG, "onBeginRawDrawing local=(${point.x},${point.y})")
                            startTouchRef.value = point
                            emittedRef.value = false
                            sampleBuf.clear()
                            sampleBuf += point
                        }

                        override fun onEndRawDrawing(outOfLimit: Boolean, point: TouchPoint) {
                            sampleBuf += point
                            Log.d(
                                TAG,
                                "onEndRawDrawing outOfLimit=$outOfLimit samples=${sampleBuf.size}",
                            )
                            // The list callback is the documented way to get a
                            // finished stroke, but on this firmware it only
                            // ever delivered one point — every line came out a
                            // dot. The per-sample move callback is where the
                            // stroke actually lives, so accumulate there and
                            // emit here. The list callback still runs and wins
                            // if it turns out to carry more.
                            // The list callback already fired for this
                            // stroke on this firmware; emitting again saved
                            // every stroke twice.
                            if (!emittedRef.value) emitStroke(sampleBuf.toList(), "moves")
                            emittedRef.value = false
                            sampleBuf.clear()
                            scheduleUnlock("draw")
                        }

                        override fun onRawDrawingTouchPointMoveReceived(point: TouchPoint) {
                            sampleBuf += point
                        }
                        override fun onRawDrawingTouchPointListReceived(list: TouchPointList) {
                            val pts = list.points
                            Log.d(TAG, "pointList n=${pts?.size ?: 0}")
                            // Only worth using when it actually beats what the
                            // move callback collected.
                            if (pts != null && pts.size > 2) {
                                emittedRef.value = true
                                emitStroke(pts, "list")
                            }
                        }

                        // Never overridden until now. onPenUpRefresh is the
                        // pen-lift signal Compose never delivers — it hands
                        // back the rect the pen just dirtied, which is both
                        // the release we need and the hook for clearing the
                        // EPD ghost. onPenActive fires when the pen comes
                        // into range, before any contact.
                        override fun onPenActive(point: TouchPoint) {
                            penActiveRef.value = true
                            Log.d(TAG, "onPenActive at=(${point.x},${point.y})")
                        }

                        override fun onPenUpRefresh(refreshRect: RectF) {
                            penActiveRef.value = false
                            Log.d(TAG, "onPenUpRefresh rect=$refreshRect")
                        }

                        override fun onBeginRawErasing(shortcut: Boolean, point: TouchPoint) {
                            // Erasing can be the first thing that happens, so
                            // the origin may never have been read yet.
                            originRef.value = originOnScreen()
                            Log.d(TAG, "onBeginRawErasing shortcut=$shortcut origin=${originRef.value}")
                        }
                        override fun onEndRawErasing(outOfLimit: Boolean, point: TouchPoint) {
                            Log.d(TAG, "onEndRawErasing outOfLimit=$outOfLimit")
                            // Erasing edits the model, but nothing redraws
                            // while the panel is frozen — which is exactly why
                            // erase looked like it did nothing at all.
                            scheduleUnlock("erase")
                        }
                        override fun onRawErasingTouchPointMoveReceived(point: TouchPoint) {}
                        override fun onRawErasingTouchPointListReceived(list: TouchPointList) {
                            val pts = list.points
                            Log.d(TAG, "onRawErasing pts=${pts?.size}")
                            if (pts.isNullOrEmpty()) return
                            // Erase whatever the eraser passed over. Points
                            // arrive in screen space like drawing ones, so
                            // they need the same conversion before hit testing.
                            val (ox, oy) = originRef.value
                            val getTop = blockTopYRef.value
                            val doomed = LinkedHashSet<Stroke>()
                            pts.forEach { p ->
                                hitTestForErase(
                                    strokesRef.value, p.x - ox, p.y - oy, getTop,
                                )?.let(doomed::add)
                            }
                            Log.d(TAG, "onRawErasing matched ${doomed.size} stroke(s)")
                            if (doomed.isNotEmpty()) {
                                mainHandler.post { doomed.forEach(erasedRef.value) }
                            }
                        }
                    }

                    // Feature mode = pen-only, app-rendered. Hypothesis: this
                    // routes only stylus events through the raw-drawing hook,
                    // leaving finger touches on the normal Android dispatch
                    // path so Compose can see them (tap-on-stroke chip,
                    // finger page-turn). If this doesn't do it, try the other
                    // FEATURE_ constants — see javap in the aar for the set.
                    // Nullable, and a failure here is reported rather than
                    // thrown. PenSupport already keeps non-Onyx devices off
                    // this path entirely, so reaching this line means the
                    // device claims to be an Onyx and its SDK still would not
                    // start — in which case the reader drops to the
                    // MotionEvent overlay instead of taking the screen down.
                    // Every use of `helper` below already sits inside its own
                    // try/catch, so null simply makes them no-ops.
                    val helper = try {
                        TouchHelper.create(
                            this,
                            ONYX_FEATURE_MODE,
                            callback,
                            ONYX_CREATE_FLAG,
                        )
                    } catch (t: Throwable) {
                        PenSupport.rawPenUnavailable(t)
                        null
                    }
                    touchHelperRef.value = helper
                    Log.d(
                        TAG,
                        "TouchHelper.create returned=$helper mode=$ONYX_FEATURE_MODE flag=$ONYX_CREATE_FLAG",
                    )
                    // The drawable region has to be given in SCREEN
                    // coordinates. It was being given view-local (0,0,w,h),
                    // which put the live area in the wrong place — the pen
                    // only drew where the two regions happened to overlap.
                    //
                    // Deferred with post{}: getLocationOnScreen called from
                    // surfaceCreated returned (670,1054) for a view that sits
                    // near (38,200), because the surface exists before the
                    // final layout pass has positioned it.
                    fun applyLimitRect(reason: String) {
                        surface.post {
                            try {
                                // VIEW-LOCAL, not screen. Onyx offsets the
                                // rect by the view's own position internally,
                                // so passing screen coordinates double-counts
                                // it: the correct-looking Rect(38,256..) put
                                // the live region in the bottom-right corner.
                                // The offset is still read and logged, because
                                // the raw POINTS do arrive in screen space and
                                // have to be converted the other way.
                                val loc = IntArray(2)
                                surface.getLocationOnScreen(loc)
                                val bounds = AndroidRect(0, 0, surface.width, surface.height)
                                // THE SECOND ARGUMENT IS A LIST OF HOLES, AND
                                // IT STAYS EMPTY. Cutting the stroke chip out
                                // of it while the pill was up is the right
                                // diagnosis of the chip ghost — raw drawing is
                                // a hardware path, so the driver inks wherever
                                // the nib lands regardless of what Compose
                                // drew on top — and it was REVERTED on
                                // 2026-10-05 because the region never came
                                // back. The pill sits at BottomCenter, so a
                                // fixed band of the page stopped taking ink;
                                // the points still arrived and still saved, so
                                // the stroke appeared on the next page turn,
                                // which is the pair of symptoms that names the
                                // cause. Handing back emptyList() reaches the
                                // firmware as a zero-length int[], and that
                                // does not clear what was set.
                                // Read docs/onyx-pen-thread.md §T10 before
                                // putting anything in this list again: the
                                // decompiled call chain and the two candidate
                                // replacements are written up there.
                                helper?.setLimitRect(bounds, emptyList())
                                Log.d(TAG, "  (view origin on screen = ${loc[0]},${loc[1]})")
                                if (drawEnabledRef.value) helper?.setRawDrawingEnabled(true)
                                Log.d(TAG, "limitRect($reason) viewLocal=$bounds")
                            } catch (t: Throwable) {
                                Log.w(TAG, "limitRect($reason) failed", t)
                            }
                        }
                    }

                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(h: SurfaceHolder) {
                            try {
                                helper?.setStrokeWidth(3f)?.openRawDrawing()
                                helper?.setStrokeStyle(TouchHelper.STROKE_STYLE_PENCIL)
                                if (drawEnabledRef.value) helper?.setRawDrawingEnabled(true)
                                Log.d(TAG, "TouchHelper opened ${width}x$height")
                                applyLimitRect("created")
                            } catch (t: Throwable) {
                                Log.w(TAG, "TouchHelper init failed", t)
                            }
                        }
                        override fun surfaceChanged(
                            h: SurfaceHolder, format: Int, w: Int, ht: Int,
                        ) {
                            applyLimitRect("changed")
                        }
                        override fun surfaceDestroyed(h: SurfaceHolder) {
                            try { helper?.setRawDrawingEnabled(false) } catch (_: Throwable) {}
                        }
                    })

                    // A font-size or margin change re-lays out the reader and
                    // moves this surface; the drawable region has to follow it.
                    addOnLayoutChangeListener { _, l, t, _, _, oldL, oldT, _, _ ->
                        if (l != oldL || t != oldT) applyLimitRect("layout")
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        // clipToBounds is load-bearing, not tidiness. A stroke is stored
        // relative to its block, and a split paragraph's continuation reports
        // a VIRTUAL top above this overlay — so ink drawn on the last line of
        // the previous page renders at a negative y. Compose does not clip to
        // component bounds on its own, so that ink was painting over the
        // header at the top of the next page, looking like the line had
        // followed the reader across the turn. Untappable too, being outside
        // the overlay's touch area.
        Canvas(modifier = Modifier.fillMaxSize().clipToBounds()) {
            pageStrokes.forEach { s ->
                val top = blockTopY(s.blockIndex) ?: return@forEach
                if (s.points.size < 2) return@forEach
                // The slice's OWN bottom, not the page's. A head whose block
                // continues overleaf ends where its box ends, and the ink
                // below that belongs to the next piece — which is how one
                // drawing came to be rendered on two pages.
                val bottom = blockVisibleBottom(s.blockIndex) ?: size.height
                if (
                    !belongsToThisPage(
                        s, top, blockVisibleTop, bottom,
                        continuesOverleaf = s.blockIndex == continuedBlockIndex,
                        lineHeightPx = splitLineHeight(s.blockIndex),
                        piece = pieceOf(s.blockIndex),
                    )
                ) {
                    return@forEach
                }
                val path = Path().apply {
                    val first = s.points.first()
                    moveTo(first.x + textInsetPx, first.y + top)
                    for (i in 1 until s.points.size) {
                        val p = s.points[i]
                        lineTo(p.x + textInsetPx, p.y + top)
                    }
                }
                drawPath(
                    path = path,
                    color = Color.Black,
                    style = DrawStroke(
                        width = 3.5f, cap = StrokeCap.Round, join = StrokeJoin.Round,
                    ),
                )
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            try { touchHelperRef.value?.closeRawDrawing() } catch (_: Throwable) {}
            touchHelperRef.value = null
        }
    }
}

private const val TAG = "OnyxInkOverlay"

/**
 * Which TouchHelper feature mode to open with, and the flag on the four-arg
 * `create`. Both are here rather than inline because getting them right is
 * pure trial on a device — the SDK ships no docs and the constant names
 * mislead.
 *
 * The values, from javap on onyxsdk-pen 1.5.4:
 *   FEATURE_APP_TOUCH_RENDER      = 1
 *   FEATURE_SF_TOUCH_RENDER       = 2
 *   FEATURE_ALL_TOUCH_RENDER      = 3
 *   FEATURE_APP_PEN_TOUCH_RENDER  = 4
 *
 * Mode 4 is what finally let finger events reach Compose (modes tried in v1
 * and v2 swallowed them below the view). But "PEN_TOUCH" turns out to mean
 * pen AND touch: with it, every finger tap was captured as a stroke — the
 * page-turn tap drew a dot, then "hit" the dot it had just made, which is why
 * tap, page-turn and erase all appeared dead at once. The stroke count rising
 * by one per finger tap in the log is the fingerprint of it.
 *
 * The four-arg create takes a flag the three-arg forms don't expose; false is
 * the candidate for "pen input only".
 */
private const val ONYX_FEATURE_MODE = TouchHelper.FEATURE_APP_PEN_TOUCH_RENDER
private const val ONYX_CREATE_FLAG = true

/**
 * How long after a finger touches down a stroke is still treated as that
 * finger's. Measured from DOWN rather than UP because the miss case must not
 * hold the gesture open (that broke tap-to-turn-page), so the release time is
 * not observed. Long enough to cover a swipe, which is a finger contact that
 * lasts well beyond a tap.
 * Onyx reports pen and finger through the same raw callbacks with no tool
 * type, so the only way to tell them apart is that Compose *does* see the
 * finger — and anything arriving while a finger is on the glass is not ink.
 */
private const val FINGER_STROKE_GRACE_MS = 800L

/**
 * Ceiling on how long one pen contact is followed before the gesture detector
 * is freed.
 *
 * Deliberately short. Onyx takes the pen at driver level and Compose never
 * observes the lift, so waiting for it achieves nothing — the only reason to
 * wait was to consume the release, and a release that never arrives cannot be
 * consumed. It also cannot make the parent fire a page-turn, because the
 * parent needs that same release to decide a tap happened.
 *
 * So this is just a short window in which a release WOULD be consumed if one
 * did arrive (a finger the digitiser reports as a stylus, say), after which
 * the detector frees up and finger taps work again. At six seconds the pen
 * blocked every tap for six seconds after each stroke.
 */
private const val PEN_CONTACT_TIMEOUT_MS = 350L

/** How long after a stroke ends before the panel is released. */
private const val UNLOCK_DEBOUNCE_MS = 200L

/**
 * How long after an eraser contact lifts a stroke committed by the SDK is
 * still taken to be that eraser sweep rather than ink. Only the sweep itself
 * can end inside this window; nobody flips a pen over in 150 ms.
 */
private const val ERASE_COMMIT_GRACE_MS = 150L

/**
 * Unlock reasons after which the panel must be fully repainted, because ink
 * the driver had painted is now gone from the model. Everything else — a
 * committed stroke, a chip opening — only ADDS to the panel, and a redraw
 * shows that without the flash a GC costs.
 */
/**
 * Unlock reasons that must not wait out [UNLOCK_DEBOUNCE_MS]: UI the reader is
 * waiting to see or to see gone, rather than ink being committed.
 */
private val IMMEDIATE_REASONS =
    setOf("chip", "chipShow", "chipClose", "overlay", "inkRemoved")

/**
 * How long the panel is given to show the page WITHOUT a chip before the
 * refresh that cleans up after it.
 *
 * THE GHOST WAS THE ORDER, AND ONLY ONE WAY OF CLOSING A CHIP GOT IT WRONG.
 * Reported 2026-11-26: a chip closed by tapping the page ghosts almost every
 * time; a chip closed by one of its own buttons never does, and neither did
 * the Cancel button while there was one. The device's log holds the
 * difference. A tap on the PAGE is a contact inside the pen's region, so it
 * opens a raw-drawing cycle (`onBeginRawDrawing` … `onEndRawDrawing`, then
 * "dropped — tool=1 not a pen") and the driver takes the panel: Compose
 * removes the pill in the framebuffer and nobody sees it. A press on a chip
 * BUTTON logs no such cycle, so the pill visibly goes at once and the GC
 * arrives ~280ms later over a panel that already shows white.
 *
 * On the tap path the unlock and the GC were issued in the same breath: the
 * refresh went out against a panel still holding the pill, and its removal
 * followed as an ordinary partial update — which is what leaves residue.
 * The debounce in front of the unlock could not help, because while the
 * panel is frozen waiting changes nothing on the glass.
 *
 * So the close unlocks IMMEDIATELY (it is UI the reader is waiting to see
 * gone) and the refresh waits out this settle AFTER the unlock — the same
 * interval the button path has always had by accident. The debt stays armed
 * through the wait, so an unlock that supersedes this one still pays it.
 *
 * NOT YET SEEN ON THE GLASS. `screencap` cannot judge this one.
 */
private const val CHIP_CLOSE_SETTLE_MS = 250L

/**
 * How long after that refresh is issued the pen stays stood down.
 *
 * SECOND ATTEMPT, same evening. With the settle alone the ghost became
 * INTERMITTENT rather than constant: two rings dismissed four seconds apart
 * by the same kind of tap, logging the same rects and the same timings to
 * within a millisecond (unlock +79ms, GC +254ms) — one clean, one ghosted.
 * Nothing the app can log separates them, so what differs is below it, and
 * the one thing the sequence still did inside that window was hand the panel
 * BACK to the pen driver in the same breath as taking it away. The button
 * path does that too and is clean, but it never had a finger's raw-drawing
 * cycle ending ~80ms earlier for the re-enable to race.
 *
 * So across a chip close the driver stays off: stand down, let the panel
 * show the page, refresh, and only then re-arm. The cost is that the pen
 * cannot ink for about half a second after a chip is dismissed.
 *
 * AN EXPERIMENT, NOT A MEASURED CURE — it has to be judged on the glass.
 */
private const val CHIP_CLOSE_REARM_MS = 150L

/*
 * HISTORY — "chipClose" was once taken OUT of the immediate set, for a reason
 * that was half right; the note is kept because the measurement in it stands.
 *
 * A chip APPEARING wants to be immediate — it is UI the reader is waiting to
 * see, and the two frames are enough because the thing being refreshed is the
 * thing being drawn. A chip LEAVING is the opposite case: the refresh has to
 * land after the panel has actually stopped showing a solid black pill, and
 * two frames only guarantee that Compose has drawn the frame, not that the
 * controller has taken it. Measured on device: the GC fired over exactly the
 * right rectangle, 82ms after the dismiss, and the pill still ghosted — a
 * full-quality refresh issued against panel content that still had the chip
 * in it re-asserts the chip, and the removal then arrives as an ordinary
 * partial update, which is what leaves residue.
 *
 * The reason chips were made immediate in the first place no longer applies
 * to the close. It was that a later unlock cancels the pending job, so a
 * chip's repaint could be cancelled outright and never happen; since the
 * repaint debt and the rect queue both outlive the job that asked for them,
 * whichever unlock runs next pays it.
 */

private val REPAINT_REASONS =
    setOf(
        "eraseTrail", "eraseSweep", "erase", "chipClose", "chipShow", "overlay",
        "inkRemoved", "pageInk",
    )

/**
 * Reasons that need the driver's ink layer WIPED — a different question from
 * whether the panel needs refreshing, and the distinction matters.
 *
 * A page turn is the case that separates them. It needs the wipe, because the
 * driver's copy of the old page's ink would otherwise sit over the new text.
 * It does NOT need a panel refresh: every pixel on the page is being replaced
 * anyway, and the ordinary content redraw covers them. Asking for a GC as
 * well meant a full-panel flash on every single turn — measured, and
 * unbearable to read against.
 *
 * A chip needs BOTH, and only the pen reveals why: pressing a chip button
 * with the stylus makes the driver ink the spot it touched, so refreshing the
 * panel left that mark composited on top and the chip appeared to ghost.
 * The same press with a finger leaves no driver ink and no ghost. Scoped to
 * the chip band, so ink elsewhere on the page keeps its low-latency copy.
 */
private val CLEAR_REASONS =
    setOf(
        "eraseTrail", "eraseSweep", "erase", "pageTurn", "chipShow", "chipClose",
        "overlay", "inkRemoved",
    )

/**
 * How the panel is repainted once ink has been removed from it.
 *
 * GC, and it has to be GC: it is the mode that actually clears ghosting.
 * GU is a partial greyscale update — quiet, but it leaves the erased ink
 * faintly on the glass, which is the ghost this whole path exists to remove.
 * Measured both ways on the device: GU is silent and ghosts, GC is clean.
 *
 * What made GC unbearable before was never the mode, it was the SCOPE — a
 * full-panel GC blinked the whole page black and back to delete one
 * underline. Applied to the rectangle the erase actually touched, the flash
 * is a strip most of a line high and the page around it never moves.
 */
private val REPAINT_MODE = UpdateMode.GC

/**
 * Deliberately one mode for every reason.
 *
 * A gentler UpdateMode.GU was tried for chips, on the theory that the blink
 * was the mode. It was not — it was the SCOPE, exactly as the erase work found
 * in September. Once the repaint was scoped to the pill instead of a
 * quarter-screen band the flash went away on its own, and GU would have risked
 * bringing back the chip-shaped ghost that this repaint exists to prevent.
 */

/** Slop around an erased region, so antialiased edges are repainted too. */
private const val REPAINT_PAD_PX = 12f

/**
 * How far OUTSIDE a chip's own pixels the panel is refreshed when it closes.
 *
 * MEASURED, 2026-11-23, on the Go 7. A chip is a solid black pill and it
 * ghosts; the same gesture on a text SELECTION does not. Both issue a GC,
 * both land after Compose has stopped drawing the pill, and the framebuffer
 * is identical afterwards — `screencap` over the chip band came back pure
 * white, one grey level, zero non-white pixels. So the residue is on the
 * GLASS and not in the app, and the only thing separating the two paths is
 * AREA:
 *
 *   stroke chip   GC x 199..1066  y 1442..1572   (the pill + [REPAINT_PAD_PX])
 *   selection     GC x   0..1264  y 1236..1611   (the whole band, because no
 *                                                 pill had ever been measured
 *                                                 and it fell back)
 *
 * The pill itself measured x 212..1052, y 1454..1559 — so twelve pixels of
 * margin, and twelve pixels is not enough to take the halo a solid black
 * shape leaves at its own edge. The band is, which is why the path that
 * accidentally used it is the path that never ghosted.
 *
 * So the close pays for a wider margin while the OPEN keeps the tight one:
 * showing a chip has never ghosted, and widening that would be a flash
 * bought for nothing. Still far short of the full band — a quarter of the
 * page to put one pill away is the flash this file keeps removing.
 */
private const val CHIP_CLOSE_PAD_PX = 72f

/**
 * How many separate regions one unlock will refresh before merging.
 *
 * Two is the number real actions ask for — deleting a stroke refreshes the
 * ink and the chip that deleted it. The cap exists only so a queue cannot run
 * away into a storm of invalidates.
 */
private const val MAX_REPAINT_RECTS = 4

/** An eraser sweep is placed by a pen, to within about a millimetre. */
private const val ERASE_SLOP_PX = 24f

/**
 * A fingertip is not a pen. 24px is ~2mm on this panel — tighter than a tap
 * meant for a stroke actually lands — which is why the chip opened only
 * sometimes, and felt like it was ignoring taps at random.
 */
private const val TAP_SLOP_PX = 36f

/**
 * Longer than this and the contact is a press, not a tap — it belongs to text
 * selection, not to the stroke chip.
 */
private const val TAP_MAX_MS = 300L

/**
 * How long a drag may go on before the overlay stops following it.
 *
 * Only a backstop: the SDK owns this view's touch stream and Compose is not
 * guaranteed the release, so without a bound the gesture coroutine would hang
 * and never restart — which is the shape of an old bug where tap-on-stroke
 * worked on a fresh page and died the moment anything was drawn.
 */
private const val DRAG_CONTACT_TIMEOUT_MS = 1500L

/**
 * Share of the overlay's height, measured from the bottom, that a stroke chip
 * can occupy. Used to scope the GC that clears the chip's ghost, so putting a
 * chip away never repaints the page above it.
 */
private const val CHIP_BAND_FRACTION = 0.25f

/**
 * How far above a block's visible edge a stroke may start and still count as
 * this page's. Generous enough for ink drawn a little high on its line, well
 * under the ~56px line height that separates one line from the next.
 */
private const val PAGE_OWNERSHIP_SLOP_PX = 24f

private fun findAnchorBlockOnyx(
    range: IntRange,
    blockTopY: (Int) -> Float?,
    y: Float,
): Int? {
    var best: Int? = null
    var bestTop = Float.NEGATIVE_INFINITY
    for (i in range) {
        val t = blockTopY(i) ?: continue
        if (t <= y && t > bestTop) {
            best = i
            bestTop = t
        }
    }
    if (best == null) {
        for (i in range) if (blockTopY(i) != null) return i
    }
    return best
}

private fun hitTestForErase(
    strokes: List<Stroke>,
    atX: Float, atY: Float,
    blockTopY: (Int) -> Float?,
    slop: Float = ERASE_SLOP_PX,
    blockVisibleTop: (Int) -> Float? = { null },
    blockVisibleBottom: (Int) -> Float? = { null },
    continuedBlockIndex: Int? = null,
    splitLineHeight: (Int) -> Float = { 0f },
    pieceOf: (Int) -> PieceInfo? = { null },
): Stroke? {
    val slopSq = slop * slop
    return strokes.firstOrNull { s ->
        val top = blockTopY(s.blockIndex) ?: return@firstOrNull false
        // Same bounds as the renderer: ink that is not DRAWN on this page
        // cannot be tapped or erased from it either.
        val bottom = blockVisibleBottom(s.blockIndex) ?: Float.MAX_VALUE
        if (
            !belongsToThisPage(
                s, top, blockVisibleTop, bottom,
                continuesOverleaf = s.blockIndex == continuedBlockIndex,
                lineHeightPx = splitLineHeight(s.blockIndex),
                piece = pieceOf(s.blockIndex),
            )
        ) {
            return@firstOrNull false
        }
        val pts = s.points
        if (pts.isEmpty()) return@firstOrNull false
        if (distSq(pts[0].x, pts[0].y + top, atX, atY) <= slopSq) {
            return@firstOrNull true
        }
        // Distance to the stroke's SEGMENTS, not to its sample points. A
        // stroke is a line, but this only ever measured the dots it was
        // sampled at: a quick sweep samples sparsely, so a contact landing
        // between two samples of a fast underline matched nothing and
        // reported no hit at all.
        var prevX = pts[0].x
        var prevY = pts[0].y + top
        for (i in 1 until pts.size) {
            val x = pts[i].x
            val y = pts[i].y + top
            if (segmentDistSq(prevX, prevY, x, y, atX, atY) <= slopSq) {
                return@firstOrNull true
            }
            prevX = x
            prevY = y
        }
        false
    }
}

/**
 * Bounding box of one erase gesture — the sweep itself unioned with the
 * strokes it removed — padded, in overlay-local pixels. Null when there is
 * nothing to bound, which asks for a whole-view repaint instead.
 */
/**
 * Bounding box of all the ink on this page, or null when there is none.
 *
 * Shares [eraseRegion]'s geometry because it is the same question — which
 * pixels does this ink occupy — asked with no eraser trail.
 */
/** Smallest rect covering both, or whichever one exists. */
private fun union(a: AndroidRect?, b: AndroidRect?): AndroidRect? {
    if (a == null) return b
    if (b == null) return a
    return AndroidRect(
        minOf(a.left, b.left),
        minOf(a.top, b.top),
        maxOf(a.right, b.right),
        maxOf(a.bottom, b.bottom),
    )
}

private fun inkRegion(
    strokes: List<Stroke>,
    blockTopY: (Int) -> Float?,
    textInsetPx: Float = 0f,
): AndroidRect? = eraseRegion(emptyList(), strokes, blockTopY, textInsetPx)

/**
 * Where a page's ink sits, ONE RECT PER BLOCK rather than one box round all
 * of it.
 *
 * The flash is the SCOPE, and this was the last place still merging. A page
 * turn refreshes what the departed ink occupied, and the bounding box of a
 * scribble in one paragraph and an underline in another is everything in
 * between: measured 2026-11-26, `Rect(40, 881 - 1196, 1497)` — the full
 * width and 616px of a 1497px page, flashed on every turn away from it — for
 * marks that together cover a tenth of that. Ink is anchored to a block, so
 * a block is the natural grain; [queueRepaint] merges past
 * [MAX_REPAINT_RECTS], which only ever costs area, never a missed region.
 */
private fun inkRegions(
    strokes: List<Stroke>,
    blockTopY: (Int) -> Float?,
    textInsetPx: Float = 0f,
): List<AndroidRect> = strokes
    .groupBy { it.blockIndex }
    .values
    .mapNotNull { inkRegion(it, blockTopY, textInsetPx) }

/**
 * [trail] arrives in overlay space (it comes from MotionEvents) and [removed]
 * in text space (that is how strokes are stored), so the two are brought into
 * overlay space here — which is the space a repaint rect is measured in.
 */
private fun eraseRegion(
    trail: List<Pair<Float, Float>>,
    removed: Collection<Stroke>,
    blockTopY: (Int) -> Float?,
    textInsetPx: Float = 0f,
): AndroidRect? {
    var minX = Float.MAX_VALUE
    var minY = Float.MAX_VALUE
    var maxX = -Float.MAX_VALUE
    var maxY = -Float.MAX_VALUE
    var any = false

    fun add(x: Float, y: Float) {
        any = true
        if (x < minX) minX = x
        if (x > maxX) maxX = x
        if (y < minY) minY = y
        if (y > maxY) maxY = y
    }

    trail.forEach { (x, y) -> add(x, y) }
    removed.forEach { s ->
        val top = blockTopY(s.blockIndex) ?: return@forEach
        s.points.forEach { p -> add(p.x + textInsetPx, p.y + top) }
    }
    if (!any) return null
    return AndroidRect(
        (minX - REPAINT_PAD_PX).toInt().coerceAtLeast(0),
        (minY - REPAINT_PAD_PX).toInt().coerceAtLeast(0),
        (maxX + REPAINT_PAD_PX).toInt(),
        (maxY + REPAINT_PAD_PX).toInt(),
    )
}

/**
 * [s] as it should be SAVED, having just been drawn on this page.
 *
 * Asks [belongsToThisPage] — the renderer's own question, with the
 * renderer's own arguments — and when the answer is "no, another piece",
 * records this piece on the stroke so the answer becomes yes. A stroke
 * that already belongs here, or sits on a block that is not split, is
 * returned untouched: the field is written only where height cannot
 * decide, which keeps it off nearly every stroke in the file.
 *
 * [pieceBottom] null means this block owns the page's blank tail, which is
 * the same unbounded claim the hit-test makes.
 */
internal fun claimForThisPiece(
    s: Stroke,
    piece: PieceInfo?,
    virtualTop: Float?,
    blockVisibleTop: (Int) -> Float?,
    pieceBottom: Float?,
    continuesOverleaf: Boolean,
    lineHeightPx: Float,
): Stroke {
    if (piece == null || virtualTop == null) return s
    val drawnHere = belongsToThisPage(
        s, virtualTop, blockVisibleTop, pieceBottom ?: Float.MAX_VALUE,
        continuesOverleaf = continuesOverleaf,
        lineHeightPx = lineHeightPx,
        piece = piece,
    )
    return if (drawnHere) s else s.copy(piecePx = piece.start)
}

/**
 * Whether a stroke was drawn on a line this page is showing.
 *
 * Only ever false for the continuation of a split paragraph, where ink drawn
 * on the earlier part would otherwise re-render here: the stored offset is
 * relative to the block, and an underline sits BELOW its line, so a stroke on
 * the last line of the previous page lands at roughly y=0 on this one —
 * inside the clip, at the very top, looking like the line followed the reader
 * across the turn. Clipping cannot catch that; only the block's real visible
 * edge can.
 */
internal fun belongsToThisPage(
    s: Stroke,
    virtualTop: Float,
    blockVisibleTop: (Int) -> Float?,
    /** Where this piece of the block stops: the next block's top, or the page's. */
    pieceBottom: Float,
    /**
     * Whether [pieceBottom] is a SPLIT rather than the block's own end — i.e.
     * another piece of this same block opens the next page and will be asked
     * the same question about the same stroke.
     */
    continuesOverleaf: Boolean = false,
    /**
     * One line of this block's text, in pixels — what makes a mark an
     * UNDERLINE rather than a ring. Zero when unknown, which leaves every
     * mark to the plain middle rule. See [splitBoundaryShift].
     */
    lineHeightPx: Float = 0f,
    /**
     * This page's piece of a SPLIT block, or null when the block is whole.
     * See [Stroke.piecePx]: a stroke that recorded the piece it was drawn on
     * belongs to that piece and no other, whatever its height says — so long
     * as the block is still cut into the pieces it was cut into then.
     */
    piece: PieceInfo? = null,
): Boolean {
    val recorded = s.piecePx
    if (recorded != null && piece != null && recorded in piece.starts) {
        return piece.start == recorded
    }
    val points = s.points
    val lo = points.minOfOrNull { it.y } ?: return true
    val hi = points.maxOfOrNull { it.y } ?: return true
    val mid = (lo + hi) / 2f + virtualTop
    // Where the break between two pieces falls FOR THIS MARK, relative to
    // the break in the text. Both ends below add the same number, which is
    // what keeps the two answers a partition.
    val shift = splitBoundaryShift(hi - lo, lineHeightPx)
    // THE OTHER END OF THE SAME QUESTION, and it was missing. The test below
    // keeps a stroke off a CONTINUATION whose line it was not drawn on; this
    // keeps it off the HEAD when it belongs to a piece further on. Without
    // it both pieces of a split block drew every stroke the block owned, and
    // a reader who drew a mug and then opened the answer — which repaginates,
    // which can split the block — saw the mug on both pages. Reported from
    // the Boox: "now I have 2 mugs on p5 and 6."
    //
    // THE TWO ENDS HAVE TO GIVE UP THE SAME BAND. The continuation's test
    // below is slop-generous on purpose — a ring round the first word is
    // started from the margin above it — and this one was not, so a stroke
    // whose middle landed in the [split − slop, split) band satisfied BOTH
    // and was drawn twice: once on the line it was made on, and once on the
    // last line of the page before. Reported from the Boox, 2026-11-23:
    // "stroke from the first word seems duplicated to the prev page last
    // line." The band is 24px against a ~56px line, so it is most of the
    // room a generously drawn mark has above its word.
    //
    // Only when the block CONTINUES. Where pieceBottom is the block's own
    // end, nothing overleaf will claim what this gives up, and a mark under
    // the last line of a paragraph would simply stop being drawn.
    val headEnd = if (continuesOverleaf) pieceBottom + shift else pieceBottom
    if (mid >= headEnd) return false
    val visibleTop = blockVisibleTop(s.blockIndex) ?: return true
    if (visibleTop <= virtualTop) return true  // not a continuation
    // Judged by the stroke's MIDDLE, not its top.
    //
    // The top is the wrong end for every mark that is not a straight
    // underline. A circle round a word stands taller than its line and an
    // underline of the page's first visible line is started from the blank
    // margin above it — the margin that exists precisely so the first line
    // can be stroked like any other. Both put the stroke's top well above
    // the line it marks, so this read them as belonging to the previous
    // page and refused to draw them: measured on device, a stroke whose top
    // was 4px into the overlay against a visible top of 53px, drawn on the
    // first line of a continued paragraph. The mark was saved, the chip for
    // it opened, and the page stayed blank.
    //
    // The middle is the same end anchoring already picks, and for the same
    // reason. A mark genuinely made on a line now shown on the previous page
    // has its middle up there too, so it is still excluded.
    return mid >= visibleTop + shift
}

/**
 * How far from the break in the TEXT the break in the INK falls, for a mark
 * [strokeHeight] tall.
 *
 * AN UNDERLINE SITS BELOW ITS LINE, so the underline of a page's last line
 * lies at or past the foot of the head's box — in the band every earlier
 * version of this rule handed to the piece overleaf. Measured on the Go 7,
 * 2026-11-26: five underlines under the last line of a split recap, middles
 * from 11px above the break to 7px below it, and the head drew none of them.
 * The pen driver showed them until the page turned, and then they were gone
 * from the page they were made on ("put a stroke, go forward and back, it
 * will be gone") or sitting above the first line of the next ("wrong anchor,
 * repeats on both pages").
 *
 * So a FLAT mark near the break belongs to the line ABOVE it, and the
 * boundary for it moves half a line DOWN: an underline of the last line
 * stays with the head, while an underline of the continuation's first line —
 * a whole line further on — still clears it comfortably.
 *
 * A TALL mark keeps the old rule, because it is a ring and a ring is judged
 * by the line its middle is in: the boundary sits [PAGE_OWNERSHIP_SLOP_PX]
 * ABOVE the break, since a ring round the first word of a page is started
 * from the margin above it.
 *
 * In LINES, never pixels — a body line runs ~40px to ~100px across the type
 * settings, so no absolute height separates an underline from a ring twice.
 */
internal fun splitBoundaryShift(strokeHeight: Float, lineHeightPx: Float): Float =
    if (lineHeightPx > 0f && strokeHeight < lineHeightPx * FLAT_MARK_LINES) {
        lineHeightPx * UNDERLINE_REACH_LINES
    } else {
        -PAGE_OWNERSHIP_SLOP_PX
    }

/** Shorter than this share of a line, a mark is an underline and not a ring. */
private const val FLAT_MARK_LINES = 0.6f

/** How far below the break an underline of the line above it may sit. */
private const val UNDERLINE_REACH_LINES = 0.5f

private fun distSq(x1: Float, y1: Float, x2: Float, y2: Float): Float {
    val dx = x1 - x2
    val dy = y1 - y2
    return dx * dx + dy * dy
}

/** Squared distance from (px,py) to the segment (ax,ay)–(bx,by). */
private fun segmentDistSq(
    ax: Float, ay: Float, bx: Float, by: Float, px: Float, py: Float,
): Float {
    val vx = bx - ax
    val vy = by - ay
    val lenSq = vx * vx + vy * vy
    if (lenSq <= 0f) return distSq(ax, ay, px, py)
    // Where the contact projects onto the segment, clamped to its ends.
    val t = (((px - ax) * vx + (py - ay) * vy) / lenSq).coerceIn(0f, 1f)
    return distSq(ax + t * vx, ay + t * vy, px, py)
}
