package com.inkfirst.app

import android.app.Application
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import com.inkfirst.app.data.DebugLog
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * Custom Application solely so we can install the hidden-API bypass Onyx's
 * pen SDK needs on Android 11+ (SDK_INT >= R). The SDK reaches into internal
 * graphics + display APIs that Google restricted for third-party apps.
 *
 * WHAT THE EXEMPTION ACTUALLY BUYS is the DRIVER'S LIVE RENDERING, not
 * initialisation. This comment used to say `TouchHelper` throws at init
 * without it. It does not — measured on the Go 7 (Android 13, onyxsdk-pen
 * 1.5.4, hiddenapibypass 6.1) on 2026-10-29 by building with the exemption
 * switched off: `TouchHelper.create` returned a helper, `opened 1264x1497`,
 * and `onBeginRawDrawing` / `pointList n=211` fired normally. Points arrived
 * and strokes saved. The only thing missing was ink under the nib — each
 * stroke appeared once it was FINISHED, drawn by the app rather than marked
 * by the driver. So the failure mode is degraded live ink, not a dead pen,
 * and not a crash.
 *
 * Passing an empty string exempts ALL hidden APIs — Onyx's SDK touches
 * several.
 *
 * The call is wrapped because it is NOT guaranteed to work and must never
 * take the app down with it. Recent ART versions (the default on Android 16,
 * reachable on Android 12+ through the mainline module) close the loophole
 * the bypass relies on, and Play's review flags this dependency BY NAME for
 * exactly that reason — passable with "proceed anyway" as of 2026-10-29. An
 * uncaught throw in `Application.onCreate` would be a launch crash on every
 * screen, and it would be invisible HERE, since the Boox is unlikely to ever
 * ship the newer runtime, while firing on a reader's phone. On a phone
 * nothing is lost anyway: `TouchHelper` never comes up there (see
 * `OnyxInkOverlay`), so a failed exemption costs a path the device does not
 * use.
 *
 * `BuildConfig.APPLY_HIDDEN_API_BYPASS` exists to ANSWER that question rather
 * than to configure anything: `-Pzhuzha.hiddenApiBypass=false` builds without
 * installing the exemption, which is how the above was measured. The default
 * is true, so release builds are unaffected. The one remaining way to drop
 * the dependency — and Play's notice with it — is onyxsdk-pen 1.5.8: if Onyx
 * removed the hidden-API use on their side, the library and this flag both
 * go. Untested.
 */
class InkFirstApplication : Application() {

    /**
     * For work that must outlive the screen that started it.
     *
     * Compiling a chapter is text generation, a safety check, figures, badges
     * and a memory update — minutes of wall clock and REAL MONEY, several API
     * calls deep. Tied to `rememberCoroutineScope()` it died whenever the
     * reader was navigated away from or the Activity was destroyed in the
     * background, which on Onyx firmware is eager rather than rare: the reader
     * paid for half a chapter and got nothing.
     *
     * SupervisorJob so one failed compile does not cancel another. This scope
     * is never cancelled — it belongs to the process, and the process ending
     * is the only thing that should stop a compile.
     *
     * It does NOT survive process death. The work completes and the chapter is
     * saved, but a screen returning afterwards will not reattach to a compile
     * in flight — it sees the finished chapter instead. That is a far better
     * failure than losing the work, and the fix for the rest is WorkManager,
     * which is not worth its weight here.
     */
    val longRunning = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        // FIRST, so a crash in anything below is still recorded. Does
        // nothing at all unless the reader has turned the log on.
        DebugLog.apply(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            BuildConfig.APPLY_HIDDEN_API_BYPASS
        ) {
            try {
                HiddenApiBypass.addHiddenApiExemptions("")
            } catch (t: Throwable) {
                Log.w(TAG, "hidden-API bypass unavailable; stylus will be off", t)
            }
        }
    }

    private companion object {
        const val TAG = "ZhuzhaApp"
    }
}
