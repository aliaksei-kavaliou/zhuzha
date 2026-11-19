package com.inkfirst.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkfirst.app.R

/**
 * A phrase the reader asked about, and how far the answer has got.
 *
 * [from] and [to] are BCP-47 codes; [toName] is the language's name as the
 * reader wrote it in Settings, because that is what a sentence about a
 * download should say.
 */
internal data class Gloss(
    val source: String,
    val from: String,
    val to: String,
    val toName: String,
    val state: GlossState,
)

internal sealed interface GlossState {
    /** The pair has never been used on this device. The reader is asked first. */
    data object NeedsPack : GlossState
    data object Downloading : GlossState
    data object Working : GlossState
    data class Done(val text: String) : GlossState
    data class Failed(val label: String) : GlossState
}

/**
 * The translation, as the same modal the note viewer uses.
 *
 * IT WAS A BAR AT THE FOOT OF THE PAGE FIRST, on the reasoning that a scrim
 * costs a full repaint on this panel and one glossed word should not. The
 * device disagreed, and the report names the cost exactly: *"it looks strange
 * in the bottom and you don't know naturally where to click to hide it"*. A
 * panel that floats over the page with the page still live underneath gives
 * the reader nothing to aim at — and the one thing they did aim at, the right
 * edge, is a page-turn band everywhere else in the book.
 *
 * The dimmed page IS the affordance. It says the page is not listening, so
 * anywhere is safe to tap, and it is a sentence the reader has already been
 * taught by [NoteViewOverlay]. Close is here for the same reason it is there:
 * on a modal an explicit way out is furniture, not the Cancel that came off
 * the chips. A chip sits in the page's own tap ladder and dismiss-by-tap is a
 * verb the reader already has; a modal is a different thing wearing a
 * different shape.
 *
 * STILL NOT A BLOCK. Nothing a reader does may repaginate, and a gloss in the
 * flow would move the line out from under their own finger.
 */
@Composable
internal fun TranslationOverlay(
    gloss: Gloss,
    onDownload: () -> Unit,
    onClose: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Scrim)
            .pointerInput(Unit) { detectTapGestures { onClose() } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .background(Paper)
                .border(1.dp, Hairline)
                // Swallow taps on the card: a reader reaching for Download
                // must not lose the panel by missing it by two pixels.
                .pointerInput(Unit) { detectTapGestures { /* swallow */ } }
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = gloss.toName.uppercase(),
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                color = Muted,
            )
            // What was asked about, set as a quotation rather than a heading:
            // it is the reader's own selection coming back to them, and its
            // job is to confirm the right words were caught.
            Text(
                text = "\"${gloss.source.trim()}\"",
                fontFamily = FontFamily.Serif,
                fontStyle = FontStyle.Italic,
                fontSize = 15.sp,
                lineHeight = 22.sp,
                color = Muted,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 8.dp),
            )
            HorizontalDivider(color = Hairline)
            when (val s = gloss.state) {
                // Selectable, like the note viewer's body — a reader who
                // wants the translated phrase somewhere else should not have
                // to retype Cyrillic by eye.
                is GlossState.Done -> SelectionContainer {
                    Text(
                        text = s.text,
                        fontFamily = FontFamily.Serif,
                        fontSize = 17.sp,
                        lineHeight = 25.sp,
                        color = Ink,
                    )
                }
                // NO SPINNER. E-ink cannot animate, and a progress indicator
                // would either not move or cost a repaint per frame. A
                // sentence saying what is happening is the whole of the
                // feedback this device can give.
                GlossState.Working -> Status(stringResource(R.string.translating))
                GlossState.Downloading -> Status(stringResource(R.string.translation_downloading))
                GlossState.NeedsPack ->
                    Status(stringResource(R.string.translation_pack_needed, gloss.toName))
                is GlossState.Failed -> Status(s.label)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (gloss.state is GlossState.NeedsPack) {
                    TextButton(onClick = onDownload) {
                        Text(stringResource(R.string.translation_download), color = Ink)
                    }
                } else {
                    // Holds the row's shape so Close does not jump sideways
                    // between states on a panel that has no animation to
                    // soften the move.
                    Box(Modifier)
                }
                TextButton(onClick = onClose) {
                    Text(stringResource(R.string.close), color = Ink)
                }
            }
        }
    }
}

@Composable
private fun Status(text: String) {
    Text(
        text = text,
        fontFamily = FontFamily.Serif,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        color = Ink,
    )
}
