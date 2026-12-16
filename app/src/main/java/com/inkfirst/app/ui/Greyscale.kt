package com.inkfirst.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.ByteArrayOutputStream

/**
 * A GREY book's pictures are greyscale — enforced here, not only asked for.
 * A book with [com.inkfirst.core.Course.colourPictures] keeps its pictures as
 * drawn; every call site goes through [decodePicture] and [pictureBytesToSave],
 * which are the one place that choice is made.
 *
 *
 * The house style tells the image model "greyscale", and the model does not
 * always listen: the shelf on the Play listing showed a cover with yellow
 * glowing wires, and a blue elephant turned up on the Boox shelf (both
 * 2026-12-08). On e-ink nobody sees it, since the panel has no colour; on a
 * phone, in an exported EPUB and in a store screenshot everybody does. The
 * standing rule: the prompt asks and the code enforces.
 *
 * Two places, for two reasons:
 * - [decodeGreyscale] on every DRAW, so the books already on disk come out
 *   grey too, without rewriting a single file the reader owns.
 * - [greyscaleImageBytes] on every SAVE, so what is on disk — and so what goes
 *   into an EPUB or a backup — is grey from now on.
 *
 * Luminance, not an average of the channels: ColorMatrix.setSaturation(0)
 * weighs green most and blue least, the way the eye does, so a blue sky and a
 * yellow glow keep their lightness instead of collapsing to one mid-grey.
 */

private val desaturate = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })

/** A grey copy of [source]. Alpha is kept, so a badge with a transparent ground stays one. */
internal fun Bitmap.toGreyscale(): Bitmap {
    val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    Canvas(out).drawBitmap(this, 0f, 0f, Paint().apply { colorFilter = desaturate })
    return out
}

/** Decodes a picture file for drawing, always grey. Null if the file cannot be decoded. */
internal fun decodeGreyscale(path: String, options: BitmapFactory.Options? = null): ImageBitmap? {
    val bitmap = BitmapFactory.decodeFile(path, options) ?: return null
    val grey = bitmap.toGreyscale()
    // The colour original is not needed past this point; free it now rather
    // than leaving a full-size picture to the garbage collector.
    if (grey !== bitmap) bitmap.recycle()
    return grey.asImageBitmap()
}

/**
 * A book's picture decoded for drawing: as stored for a colour book, grey
 * for any other. Null if the file cannot be decoded.
 */
internal fun decodePicture(
    path: String,
    colour: Boolean,
    options: BitmapFactory.Options? = null,
): ImageBitmap? =
    if (colour) BitmapFactory.decodeFile(path, options)?.asImageBitmap() else decodeGreyscale(path, options)

/**
 * A colour book's BADGE decoded for drawing: on an Onyx its accent fill is
 * turned to white, so the mascot looks on e-ink the way it does in a grey
 * book — black lines on white — instead of a solid grey blob. Everywhere
 * else it is [decodePicture].
 *
 * Only badges. A figure's colour areas grey acceptably on the panel (seen on
 * the Go 7, 2026-12-14: the jacket held); the badge is a CHARACTER, and its
 * identity is the white body every grey book has always shown.
 */
internal fun decodeBadge(path: String, colour: Boolean): ImageBitmap? {
    if (!colour || !PenSupport.isOnyxDevice) return decodePicture(path, colour)
    val src = BitmapFactory.decodeFile(path) ?: return null
    val bmp = if (src.isMutable) src else src.copy(Bitmap.Config.ARGB_8888, true).also { src.recycle() }
    val px = IntArray(bmp.width * bmp.height)
    bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
    whitenColour(px)
    bmp.setPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
    return bmp.asImageBitmap()
}


/** What a freshly drawn picture is written to disk as: as drawn for a colour book, grey for any other. */
internal fun pictureBytesToSave(bytes: ByteArray, colour: Boolean): ByteArray =
    if (colour) bytes else greyscaleImageBytes(bytes)

/**
 * [bytes] as a grey picture in the same format, ready to be written under the
 * file name already chosen for it — the extension was decided from the
 * model's mime type, so the format must not change here.
 *
 * Anything that cannot be decoded is returned untouched: a picture saved in
 * colour is a cosmetic flaw that the draw-time pass still hides, while a
 * picture lost here is a hole in the book.
 */
internal fun greyscaleImageBytes(bytes: ByteArray): ByteArray {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val format = when (bounds.outMimeType) {
        "image/png" -> Bitmap.CompressFormat.PNG
        "image/jpeg" -> Bitmap.CompressFormat.JPEG
        // WEBP is deprecated from API 30 in favour of WEBP_LOSSY/LOSSLESS,
        // which do not exist on API 26-29; this app supports those.
        @Suppress("DEPRECATION")
        "image/webp" -> Bitmap.CompressFormat.WEBP
        else -> return bytes
    }
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return bytes
    val grey = bitmap.toGreyscale()
    bitmap.recycle()
    val out = ByteArrayOutputStream(bytes.size)
    // Quality is ignored for PNG; 92 keeps a JPEG close to what came in.
    val ok = grey.compress(format, 92, out)
    grey.recycle()
    return if (ok) out.toByteArray() else bytes
}
