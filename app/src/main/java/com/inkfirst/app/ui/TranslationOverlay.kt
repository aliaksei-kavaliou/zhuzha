package com.inkfirst.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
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
 * The translation, shown where the chip that asked for it was.
 *
 * NOT A MODAL, and that is a display decision rather than a style one. The
 * other overlays in this app dim the page behind them with [Scrim], which on
 * a reflective panel means the controller repaints the whole screen twice —
 * once to put the dimming up and once to take it away. For a single glossed
 * word that is an absurd price. This paints one box at the foot of the page
 * and leaves the rest of the paper alone.
 *
 * NOT A BLOCK EITHER. Nothing a reader does may repaginate, and a gloss
 * inserted into the flow would move the very line they are looking at out
 * from under their finger. It floats in the outer Box with the chips.
 *
 * It is dismissed by tapping the page, which is the verb the chips already
 * taught when Cancel came off them — [Gloss] counts as `chipOpen` for the
 * tap ladder, so that rung was already there and needed nothing new.
 */
@Composable
internal fun TranslationOverlay(
    gloss: Gloss,
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            // Clear of the footer line, at the same height the
            // chips stand at — this panel answers one of them.
            .padding(start = 16.dp, end = 16.dp, bottom = 64.dp)
            .background(Paper)
            .border(1.dp, Ink)
            // Swallow taps on the panel itself: dismissal is a tap on the
            // PAGE, and a reader reaching for the Download button must not
            // lose the panel by missing it by two pixels.
            .pointerInput(Unit) { detectTapGestures { /* swallow */ } }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // What was asked about, set as a quotation rather than as a heading:
        // it is the reader's own selection coming back to them, and its job
        // is to confirm that the right words were caught.
        Text(
            text = gloss.source,
            fontFamily = FontFamily.Serif,
            fontStyle = FontStyle.Italic,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = Muted,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        HorizontalDivider(thickness = 1.dp, color = Hairline)
        when (val s = gloss.state) {
            is GlossState.Done -> Text(
                text = s.text,
                fontFamily = FontFamily.Serif,
                fontSize = 18.sp,
                lineHeight = 26.sp,
                color = Ink,
            )
            // NO SPINNER. E-ink cannot animate, and a progress indicator on
            // this panel would either not move or cost a repaint per frame.
            // A sentence that says what is happening is the whole of the
            // feedback this device can give.
            GlossState.Working -> Status(stringResource(R.string.translating))
            GlossState.Downloading -> Status(stringResource(R.string.translation_downloading))
            GlossState.NeedsPack -> {
                Status(stringResource(R.string.translation_pack_needed, gloss.toName))
                TextButton(onClick = onDownload) {
                    Text(
                        text = stringResource(R.string.translation_download),
                        fontFamily = FontFamily.Serif,
                        fontSize = 16.sp,
                        color = Ink,
                    )
                }
            }
            is GlossState.Failed -> Status(s.label)
        }
    }
}

@Composable
private fun Status(text: String) {
    Text(
        text = text,
        fontFamily = FontFamily.Serif,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        color = Ink,
    )
}
