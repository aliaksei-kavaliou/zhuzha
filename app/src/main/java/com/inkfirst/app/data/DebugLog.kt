package com.inkfirst.app.data

import android.content.Context
import android.os.Build
import android.util.Log
import com.inkfirst.app.BuildConfig
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A log the device keeps for itself.
 *
 * WHY THIS EXISTS. Everything interesting about this app happens on a Boox
 * that is not plugged into anything: the pen, the panel, the page turns. By
 * the time the device reaches a cable, `adb logcat` has long since rolled the
 * evening away, and the only record left is what the reader can remember. A
 * night's reading produced seven reports and three of them could not be
 * answered at all without being there. So the device writes its own copy.
 *
 * WHAT IT IS NOT. Not analytics, not a crash service, and nothing leaves the
 * device on its own. The file sits in app-private storage and goes nowhere
 * unless the reader taps Share, which is an action they take, not one the app
 * takes. That line matters beyond taste: `docs/play/data-safety.md` declares
 * "no crash logs, no diagnostics", and the declaration stays true precisely
 * because this collects nothing — a share sheet is Play's user-initiated
 * transfer, the same carve-out the EPUB export already relies on.
 *
 * OFF BY DEFAULT, and it costs nothing while it is off: no thread, no file,
 * no handler.
 *
 * HOW IT CAPTURES. By draining this process's own logcat rather than by
 * routing 77 existing `Log.d` call sites through a facade. Since Android 4.1
 * `logd` only hands an app its own entries, so no permission is involved and
 * nothing else on the device is readable. The win is that every line already
 * written — `InkGesture`'s stroke extraction, the Onyx overlay's repaint
 * queue, the tap ladder's decisions — lands in the file without a single call
 * site changing, which is exactly the material last night's reports needed.
 *
 * It can fail. Some firmwares refuse an app `exec` of /system/bin/logcat, and
 * if this one does the drain simply does not start — the file, the session
 * header and the crash handler all still work, and [write] remains a direct
 * path that does not depend on the drain being alive.
 */
object DebugLog {

    private const val TAG = "DebugLog"

    /**
     * The cap, per file, with one older file kept behind it — so four
     * megabytes at the very worst.
     *
     * Sized for a WHOLE EVENING, because the thing being chased is usually
     * the fifth odd thing that happened rather than the first, and a log that
     * has rolled past it is no log at all. The failure to avoid at the other
     * end is a reader's storage quietly filling because a switch was left on
     * in March, which is what the cap and the single spare file are for.
     */
    private const val MAX_BYTES = 2L * 1024L * 1024L

    private val stamp = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    /** Guards [writer], [written] and [drain] together — they move as one. */
    private val lock = Any()

    private var writer: BufferedWriter? = null
    private var written = 0L
    private var drain: Process? = null
    private var drainThread: Thread? = null
    private var crashHandlerInstalled = false

    fun logsDir(context: Context): File = File(context.filesDir, "logs")

    /** The file being written now. The older one sits beside it as `.1`. */
    fun currentFile(context: Context): File = File(logsDir(context), "zhuzha.log")

    fun previousFile(context: Context): File = File(logsDir(context), "zhuzha.log.1")

    /** Total bytes on disk across both files — what Settings prints. */
    fun sizeBytes(context: Context): Long =
        currentFile(context).length() + previousFile(context).length()

    /**
     * Start or stop according to the stored preference.
     *
     * The one entry point, so the Application's cold start and Settings' Save
     * cannot disagree about whether the log is running. Idempotent in both
     * directions.
     */
    fun apply(context: Context) {
        if (ReaderPrefs(context).getDiagnosticLog()) start(context) else stop()
    }

    private fun start(context: Context) {
        synchronized(lock) {
            if (writer != null) return
            val app = context.applicationContext
            drainContext = app
            try {
                logsDir(app).mkdirs()
                val file = currentFile(app)
                written = file.length()
                writer = BufferedWriter(FileWriter(file, /* append = */ true))
            } catch (t: Throwable) {
                Log.w(TAG, "could not open the diagnostic log", t)
                writer = null
                return
            }
            appendLocked(sessionHeader())
            installCrashHandler()
            startDrain(app)
        }
    }

    fun stop() {
        synchronized(lock) {
            // Remembered so a restart in this same process reads logcat from
            // HERE on, not from the top of its ring buffer. See [startDrain].
            if (drain != null) stoppedAt = logcatTime.format(Date())
            drain?.let { runCatching { it.destroy() } }
            drain = null
            drainThread = null
            writer?.let { w ->
                runCatching {
                    w.write("--- log stopped ---\n")
                    w.flush()
                    w.close()
                }
            }
            writer = null
            written = 0L
        }
    }

    /**
     * Put one line in the log directly.
     *
     * For anything that must be recorded whether or not the drain came up —
     * the session header and the crash trace use it, and so should any future
     * caller that cannot afford to find out later that logcat was unavailable.
     */
    fun write(line: String) {
        synchronized(lock) { appendLocked("${stamp.format(Date())} $line") }
    }

    /** Delete both files. Returns false if anything refused to go. */
    fun clear(context: Context): Boolean {
        synchronized(lock) {
            val wasRunning = writer != null
            stop()
            val gone = currentFile(context).let { !it.exists() || it.delete() } &&
                previousFile(context).let { !it.exists() || it.delete() }
            if (wasRunning) start(context)
            return gone
        }
    }

    // ---- internals; every one of these runs with [lock] held ----

    private fun appendLocked(line: String) {
        val w = writer ?: return
        try {
            w.write(line)
            w.write("\n")
            // Flushed per line on purpose. The whole point of this file is to
            // survive the thing that went wrong, and a buffer that has not
            // reached the disk when the process dies records nothing about
            // the moment worth recording.
            w.flush()
            written += line.length + 1
            if (written >= MAX_BYTES) rollLocked()
        } catch (t: Throwable) {
            // Never take the app down over its own logging. Drop the writer
            // so we stop trying rather than throwing on every line after.
            Log.w(TAG, "diagnostic log write failed; stopping", t)
            runCatching { w.close() }
            writer = null
        }
    }

    private fun rollLocked() {
        val w = writer ?: return
        runCatching { w.close() }
        writer = null
        written = 0L
        val dir = drainContext ?: return
        val current = currentFile(dir)
        val previous = previousFile(dir)
        runCatching {
            if (previous.exists()) previous.delete()
            current.renameTo(previous)
            writer = BufferedWriter(FileWriter(current, /* append = */ false))
        }.onFailure { Log.w(TAG, "diagnostic log rollover failed", it) }
    }

    /**
     * Held so [rollLocked] can name the files without a Context of its own.
     * Application context only — never an Activity, which this would outlive.
     */
    private var drainContext: Context? = null

    /** When the drain last stopped, in logcat's own `-T` format; null before the first stop. */
    private var stoppedAt: String? = null
    private val logcatTime = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    private fun sessionHeader(): String = buildString {
        append("\n==== zhuzha ")
        append(BuildConfig.VERSION_NAME)
        append(" (")
        append(BuildConfig.VERSION_CODE)
        append(if (BuildConfig.DEBUG) ", debug" else ", release")
        append(") — ")
        append(stamp.format(Date()))
        append(" — ")
        append(Build.MANUFACTURER)
        append(' ')
        append(Build.MODEL)
        append(", Android ")
        append(Build.VERSION.RELEASE)
        append(" (API ")
        append(Build.VERSION.SDK_INT)
        append(") ====")
    }

    private fun installCrashHandler() {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // Written directly rather than through Log, because the drain is
            // a separate process reading a buffer and there is no reason to
            // believe it will be scheduled again before this one dies.
            synchronized(lock) {
                appendLocked(
                    "${stamp.format(Date())} ==== CRASH on thread ${thread.name} ====",
                )
                appendLocked(Log.getStackTraceString(error))
            }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun startDrain(context: Context) {
        drainContext = context
        // WHERE TO START READING. A restart in the same process — Clear log,
        // or the switch turned off and on — starts from the moment the drain
        // stopped. This comment used to promise a `-T` the argument list did
        // not have, so Clear log deleted the file and then refilled it with
        // the minutes it had just cleared (code review, 2026-11-30). A COLD
        // start has nothing to skip and keeps everything this pid has said,
        // which is how a launch's own first lines get in.
        val since = stoppedAt?.let { listOf("-T", it) }.orEmpty()
        val process = try {
            ProcessBuilder(
                // `--pid` is belt and braces: logd already restricts an app to
                // its own entries.
                listOf(
                    "logcat",
                    "--pid=${android.os.Process.myPid()}",
                    "-v", "threadtime",
                ) + since + listOf(
                    // Three framework tags silenced, everything else kept at
                    // DEBUG. Not a taste judgement: one HWUI "Davey!" line is
                    // ~600 bytes of frame timings and they arrive in bursts —
                    // and on this device that tag is OpenGLRenderer, not HWUI,
                    // which is why the first pass still let them through.
                    // so unfiltered they are most of the file and the pen's
                    // own lines roll away behind them. A denylist of two is
                    // small enough to stay honest if it goes stale — anything
                    // new that turns chatty still lands in the log, where it
                    // can be seen and dealt with.
                    "HWUI:S", "OpenGLRenderer:S", "Choreographer:S", "*:D",
                ),
            ).redirectErrorStream(true).start()
        } catch (t: Throwable) {
            appendLocked(
                "${stamp.format(Date())} $TAG: logcat unavailable on this device " +
                    "(${t.javaClass.simpleName}) — crash reports still work",
            )
            return
        }
        drain = process
        drainThread = Thread {
            try {
                process.inputStream.bufferedReader().forEachLine { line ->
                    synchronized(lock) {
                        if (writer == null) return@forEachLine
                        appendLocked(line)
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "diagnostic drain ended", t)
            }
        }.apply {
            isDaemon = true
            name = "zhuzha-log-drain"
            start()
        }
    }
}
