package com.inkfirst.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus

/**
 * Replaces Compose's default text-selection toolbar (the system Copy/Paste
 * popup) with our own "Ask" affordance. When SelectionContainer's selection
 * changes and Compose wants to show its toolbar, we intercept — the Reader
 * observes [selectionRect] and renders a book-styled Ask button instead of
 * the platform floating action mode.
 *
 * Getting the selected text out of Compose is trickier than it sounds:
 * TextToolbar's API gives us the copy callback but not the selection string.
 * The workaround: call the copy callback, then read what it wrote. Not
 * elegant, but reliable across Compose versions and doesn't rely on internal
 * APIs.
 *
 * WHAT IT WRITES TO IS [PrivateClipboard], NOT THE SYSTEM CLIPBOARD, and
 * that is the whole of the fix for the floating "book ⧉ ⎙" panel Android 13
 * raises over the page every time something is copied. There is no API to
 * suppress that overlay — SystemUI draws it on any clip write, and
 * EXTRA_IS_SENSITIVE only hides the TEXT inside it, not the panel. The way
 * out is not to write a clip at all.
 */
/**
 * A [ClipboardManager] that is only a variable.
 *
 * Compose's selection code copies through whatever `LocalClipboardManager`
 * provides, so providing this one in the reader's subtree means the copy
 * callback hands the selected text straight back to us and the system
 * clipboard is never touched. Nothing else in this app copies anything —
 * checked — so nothing loses a clipboard it was using.
 *
 * It is deliberately NOT a pass-through. Forwarding to the real clipboard
 * "as well" would put the overlay back, and the reader did not ask for the
 * sentence they are translating to end up in their next message.
 */
internal class PrivateClipboard : ClipboardManager {
    private var held: AnnotatedString? = null

    override fun setText(annotatedString: AnnotatedString) {
        held = annotatedString
    }

    override fun getText(): AnnotatedString? = held
}

class AskTextToolbar(
    private val clipboard: ClipboardManager,
    private val onAsk: (String) -> Unit,
    private val onAddNote: (String) -> Unit,
    private val onTranslate: (String) -> Unit,
) : TextToolbar {

    /** When non-null, a selection is active and the Reader should show the selection chips. */
    var selectionRect: Rect? by mutableStateOf(null)
        private set

    private var copyCallback: (() -> Unit)? = null

    /**
     * The selection that was dismissed, held until a *different* one arrives.
     *
     * Hiding the toolbar isn't enough to make the chip go away: the selection
     * itself is still live inside SelectionContainer, so Compose re-reports it
     * and showMenu puts the chip straight back — Cancel appeared to do
     * nothing. There is no public API to clear a SelectionContainer's
     * selection from here, so the same rect is ignored until the user selects
     * something else.
     *
     * Only needed on the path where the selection SURVIVES the dismissal —
     * Compose calling [hide] on its own. When the reader dismisses on purpose
     * the caller destroys the selection outright and uses [dismissForRebuild],
     * which deliberately remembers nothing.
     *
     * Trade-off, on this path only: re-selecting the exact same range, with a
     * pixel-identical rect and no other selection in between, won't re-open
     * the chip. Selecting anything else first clears the block.
     */
    private var dismissedRect: Rect? = null

    override val status: TextToolbarStatus
        get() = if (selectionRect != null) TextToolbarStatus.Shown else TextToolbarStatus.Hidden

    override fun hide() {
        dismissedRect = selectionRect
        selectionRect = null
        copyCallback = null
    }

    /**
     * Dismiss because the selection itself is being destroyed — the caller is
     * about to rebuild the SelectionContainer around it.
     *
     * Unlike [hide], this remembers nothing. Suppression exists to stop a
     * still-live selection from re-reporting itself and putting the chip
     * straight back, and after a rebuild nothing is live. Remembering anyway
     * had a visible cost: selecting the same passage again on purpose got no
     * chip, and because selectionRect stayed null the next tap read as a page
     * turn instead of dismissing the selection.
     */
    fun dismissForRebuild() {
        selectionRect = null
        copyCallback = null
    }

    override fun showMenu(
        rect: Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?,
    ) {
        if (rect == dismissedRect) return
        dismissedRect = null
        selectionRect = rect
        copyCallback = onCopyRequested
    }

    /** User tapped Ask — copy selection to clipboard, read it back, dispatch. */
    fun ask() = dispatch(onAsk)

    /** User tapped Add note — same selection-fetch trick as ask(). */
    fun addNote() = dispatch(onAddNote)

    /** User tapped Translate — same selection-fetch trick again. */
    fun translate() = dispatch(onTranslate)

    private fun dispatch(action: (String) -> Unit) {
        val copy = copyCallback ?: return
        copy()
        val text = clipboard.getText()?.text?.takeIf { it.isNotBlank() }
        if (text != null) action(text)
        hide()
    }
}
