package com.inkfirst.app.ui

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.inkfirst.app.InkFirstApplication
import com.inkfirst.app.data.coursesRootFor
import com.inkfirst.core.CourseStore
import com.inkfirst.core.EpubImport
import com.inkfirst.core.EpubImportResult
import com.inkfirst.core.ImportRefusal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Where an EPUB import stands. The shelf reads it; nothing is called back. */
internal sealed interface ImportState {
    data object Idle : ImportState
    data object Working : ImportState
    data class Done(val slug: String, val title: String) : ImportState
    data class Refused(val reason: ImportRefusal) : ImportState
    /** The book was read but could not be written: storage, mostly. */
    data object Failed : ImportState
}

/**
 * EPUB imports in flight — design.md §20.
 *
 * WORK THAT OUTLIVES A SCREEN REPORTS TO THE PROCESS (the standing rule): a
 * big book takes seconds to read, and a reader who leaves the shelf meanwhile
 * must still find the book there. So the work runs in the application's
 * `longRunning` scope, the state lives here, and the shelf ASKS. Finishing
 * bumps [BackgroundWork], the one counter that means "re-read the disk".
 */
internal object EpubImports {
    var state by mutableStateOf<ImportState>(ImportState.Idle)
        private set

    /**
     * The reader tapped Later on "Importing…": the work goes on, the dialog
     * goes away, and the outcome is shown the next time the shelf is up.
     */
    var progressHidden by mutableStateOf(false)
        private set

    fun hideProgress() {
        progressHidden = true
    }

    fun start(context: Context, uri: Uri) {
        // One at a time. A second pick while the first is still reading
        // brings its progress back rather than doing nothing visible.
        if (state == ImportState.Working) {
            progressHidden = false
            return
        }
        progressHidden = false
        state = ImportState.Working
        val app = context.applicationContext as InkFirstApplication
        app.longRunning.launch(Dispatchers.IO) {
            val result = try {
                app.contentResolver.openInputStream(uri)?.use { EpubImport.read(it) }
                    ?: EpubImportResult.Refused(ImportRefusal.NOT_AN_EPUB)
            } catch (e: Exception) {
                EpubImportResult.Refused(ImportRefusal.NOT_AN_EPUB)
            }
            state = when (result) {
                is EpubImportResult.Refused -> ImportState.Refused(result.reason)
                is EpubImportResult.Ok -> try {
                    val course = CourseStore(coursesRootFor(app))
                        .createImported(
                            result.book,
                            created = LocalDate.now().toString(),
                            // Colour on a phone, grey on an Onyx: the same
                            // default a new book gets (NewCourseScreen).
                            colourPictures = !PenSupport.isOnyxDevice,
                        )
                    BackgroundWork.announce()
                    ImportState.Done(course.slug, course.title)
                } catch (e: Exception) {
                    ImportState.Failed
                }
            }
        }
    }

    /** The reader has read the outcome. */
    fun acknowledge() {
        if (state != ImportState.Working) state = ImportState.Idle
    }
}
