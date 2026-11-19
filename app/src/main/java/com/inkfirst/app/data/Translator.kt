package com.inkfirst.app.data

import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import com.google.mlkit.nl.translate.Translator as MlKitTranslator

/**
 * On-device translation of a phrase the reader marked.
 *
 * WHY ML KIT AND NOT GEMINI. The app already has a model that would write a
 * better gloss, and it is the wrong tool for this. A translation has to come
 * back while the reader's finger is still on the page, it has to work on a
 * train, and it has to work in the bundled books — which have no API key
 * behind them at all. Gemini is none of those. What Gemini is for is the Ask
 * chip beside this one: *explain* this, in context, at length. Two different
 * questions, and the reader picks which one they are asking by which button
 * they press.
 *
 * THE PACKS ARE A ONE-TIME COST AND THE READER IS TOLD. A language is about
 * 30 MB, fetched through Play Services, and after that the pair is offline
 * and free forever. Downloading tens of megabytes on someone's cellular data
 * without asking is not something a reading app gets to do, so the first use
 * of a pair asks.
 *
 * ONE TRANSLATOR IS CACHED, not a pool. A reader translates out of the book
 * they are holding into the language they speak; the pair changes when they
 * open a book in another language, which is rare. Holding one and closing it
 * on a change keeps the model in memory for the common case without the
 * lifecycle of a cache.
 */
class Translator {

    private var open: Pair<String, String>? = null
    private var cached: MlKitTranslator? = null

    /**
     * Whether ML Kit can translate between these two at all.
     *
     * Asked of ML Kit rather than answered from a list of our own: it
     * supports about sixty languages and the set is theirs to change, and a
     * second copy of it here would be a second copy to get wrong.
     */
    fun supports(code: String): Boolean = TranslateLanguage.fromLanguageTag(code) != null

    /** Whether the pair still needs a pack fetched before it can be used. */
    suspend fun needsDownload(from: String, to: String): Boolean {
        val manager = RemoteModelManager.getInstance()
        return listOf(from, to).any { code ->
            val model = TranslateRemoteModel.Builder(code).build()
            !(manager.isModelDownloaded(model).awaitOrNull() ?: false)
        }
    }

    /** Fetches the packs for a pair. Safe to call when they are already here. */
    suspend fun download(from: String, to: String): Result<Unit> = runCatching {
        // No `requireWifi()`. The reader asked for this and is waiting for
        // it; refusing because they are on cellular, having already shown
        // them the size and been told yes, would be answering a question
        // they already answered.
        translator(from, to).downloadModelIfNeeded(DownloadConditions.Builder().build())
            .awaitOrThrow()
        Unit
    }

    suspend fun translate(text: String, from: String, to: String): Result<String> = runCatching {
        translator(from, to).translate(text).awaitOrThrow()
    }

    /** Called when the reader leaves the book. ML Kit holds native memory. */
    fun close() {
        cached?.close()
        cached = null
        open = null
    }

    private fun translator(from: String, to: String): MlKitTranslator {
        val pair = from to to
        if (open == pair) cached?.let { return it }
        close()
        val built = Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(from)
                .setTargetLanguage(to)
                .build(),
        )
        open = pair
        cached = built
        return built
    }
}

/**
 * A Play Services [Task] as a suspending call.
 *
 * Written out rather than pulling in `kotlinx-coroutines-play-services` for
 * two functions. `addOnCompleteListener` fires on the main looper and is
 * called exactly once, which is the whole contract this needs.
 */
private suspend fun <T> Task<T>.awaitOrThrow(): T = suspendCancellableCoroutine { cont ->
    addOnCompleteListener { task ->
        if (task.isSuccessful) {
            @Suppress("UNCHECKED_CAST")
            cont.resume(task.result as T)
        } else {
            cont.resumeWith(Result.failure(task.exception ?: IllegalStateException("cancelled")))
        }
    }
}

private suspend fun <T> Task<T>.awaitOrNull(): T? =
    runCatching { awaitOrThrow() }.getOrNull()
