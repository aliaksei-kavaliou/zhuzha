package com.inkfirst.app

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import android.app.Activity
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.navigation.compose.rememberNavController
import com.inkfirst.app.data.courseStoreFor
import com.inkfirst.core.currentChapter
import com.inkfirst.core.resumeBlock
import com.inkfirst.core.resumeOffset
import com.inkfirst.app.ui.BackupScreen
import com.inkfirst.app.ui.ExportScreen
import com.inkfirst.app.ui.CourseDetailScreen
import com.inkfirst.app.ui.InkFirstTheme
import com.inkfirst.app.ui.LibraryScreen
import com.inkfirst.app.ui.NewCourseScreen
import com.inkfirst.app.ui.PageKeys
import com.inkfirst.app.ui.ReaderChrome
import com.inkfirst.app.ui.ReaderNotesScreen
import com.inkfirst.app.ui.ReaderScreen
import com.inkfirst.app.ui.SearchScreen
import com.inkfirst.app.ui.SettingsScreen

private object Routes {
    const val LIBRARY = "library"
    const val SETTINGS = "settings"
    const val BACKUP = "backup"
    const val NEW_COURSE = "new-course"
    // A trailing "/-" segment means "no current chapter" (from the Library entry).
    // From the Reader menu we pass the current chapterSlug so the Contents page
    // can highlight the "you are here" row.
    const val COURSE_DETAIL = "course/{slug}/{currentChapter}"
    // `offset`: characters into the block where the page starts — see
    // PagePosition. Optional, so a route without it opens at the block.
    const val READER = "reader/{courseSlug}/{chapterSlug}/{blockIndex}?offset={offset}"
    const val READER_NOTES = "reader-notes/{slug}"
    fun readerNotes(slug: String) = "reader-notes/$slug"
    const val SEARCH = "search/{slug}"
    fun search(slug: String) = "search/$slug"
    const val EXPORT = "export/{slug}"
    fun export(slug: String) = "export/$slug"
    fun courseDetail(slug: String, currentChapter: String? = null) =
        "course/$slug/${currentChapter?.takeIf { it.isNotBlank() } ?: "-"}"
    fun reader(courseSlug: String, chapterSlug: String, blockIndex: Int = 0, charOffset: Int = 0) =
        "reader/$courseSlug/$chapterSlug/$blockIndex?offset=$charOffset"
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // EDGE TO EDGE, so a system bar PAINTS OVER the app instead of
        // shrinking it. With the default (true) the window gives up its top
        // 24dp whenever the status bar is visible, and in the reader that is
        // not cosmetic: the paginator measures what is left, so the bar
        // appearing took chapter 1 from 20 pages to 22 and back on close.
        // Measured, 2026-10-02, before this line existed.
        //
        // The space is given back deliberately below, per route, which is
        // what makes the reader able to keep the full height while every
        // other screen still sits inside the bars.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent {
            InkFirstTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    InkFirstApp()
                }
            }
        }
    }

    /**
     * The Boox side buttons, caught at the door.
     *
     * They arrive as VolumeUp / VolumeDown, so not consuming them puts
     * Android's volume slider over the page. A Compose key handler can only
     * consume them while something in its subtree holds focus, and on the pen
     * path focus moves around constantly — the SDK's SurfaceView, any
     * TextButton on the page, the selection container being rebuilt. Here
     * focus is not part of the question. See [PageKeys].
     *
     * Both the DOWN and the UP are consumed: releasing an unconsumed
     * VolumeUp is enough on its own to raise the slider.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val forward = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> true
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_PAGE_UP -> false
            else -> return super.dispatchKeyEvent(event)
        }
        if (!PageKeys.claimed()) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN) PageKeys.dispatch(forward)
        return true
    }
}

@Composable
private fun InkFirstApp() {
    val nav = rememberNavController()
    val context = LocalContext.current

    // The status bar is hidden while a chapter is open and shown everywhere
    // else — and it is owned HERE, by the one thing that knows which screen is
    // up, rather than by ReaderScreen itself.
    //
    // ReaderScreen owned it first and lost it on chapter-to-chapter
    // navigation. Compose composes the incoming destination before disposing
    // the outgoing one, so the new screen hid the bar and the old screen's
    // onDispose then showed it again — the bar came back while still inside
    // the reader, which is exactly where it was not wanted. A single owner
    // keyed on the current route has no ordering to get wrong.
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    val view = LocalView.current
    // Also keyed on the menu: opening it means you have stopped reading and
    // started operating the app, which is when a clock is worth seeing. Free
    // now that the window is edge-to-edge — the bar paints over the running
    // head instead of pushing the page down.
    val menuOpen = ReaderChrome.menuOpen
    LaunchedEffect(route, menuOpen) {
        val window = (view.context as? Activity)?.window ?: return@LaunchedEffect
        val bars = WindowCompat.getInsetsController(window, view)
        bars.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        // DARK ICONS. Edge-to-edge, the bar has no background of its own and
        // paints over our white page, and the default icons are white: on a
        // phone the clock was shown and invisible (Android reported the bar
        // visible while the screenshot was blank, 2026-12-29). Onyx draws its
        // own dark bar, which is why the clock was only ever seen on the Boox.
        bars.isAppearanceLightStatusBars = true
        // The navigation bar always stays: the reader's only back affordance
        // is one "≡ Contents" link, and a screen you can get stuck in is worse
        // than a screen with a clock on it.
        if (route == Routes.READER && !menuOpen) {
            bars.hide(WindowInsetsCompat.Type.statusBars())
        } else {
            bars.show(WindowInsetsCompat.Type.statusBars())
        }
    }

    // Resolve at cold start: if the last-read pointer names a course + chapter
    // that still exist on disk, push the Reader on top of Library so back
    // still lands on the shelf. Otherwise stay on Library. Computed once via
    // `remember(Unit)` — we don't want auto-resume triggering on config changes.
    val resumeRoute = remember {
        val store = courseStoreFor(context)
        val pointer = store.readLastRead() ?: return@remember null
        val course = store.load(pointer.courseSlug)
        val chapter = course?.chapters?.firstOrNull { it.slug == pointer.chapterSlug }
        if (course == null || chapter == null) {
            // Course/chapter gone (deleted, renamed) — drop the stale pointer.
            store.clearLastRead()
            return@remember null
        }
        // A cold start puts you back exactly where you were, whatever the
        // chapter's status says. Resuming only READING chapters meant that
        // reaching the last page — which flips a chapter to DONE — threw the
        // position away, so finishing a chapter in the evening and opening
        // the app next morning landed on its first page. PENDING opens on the
        // CompilePrompt regardless of blockIndex.
        //
        // [resumeBlock], not the raw index: a finished chapter records no
        // place at all now, and resuming it means its LAST page — the one
        // with "next chapter →" on it — not its first. The Contents asks a
        // different question and gets a different answer.
        Routes.reader(course.slug, chapter.slug, chapter.resumeBlock, chapter.resumeOffset)
    }

    if (resumeRoute != null) {
        LaunchedEffect(Unit) {
            nav.navigate(resumeRoute) { launchSingleTop = true }
        }
    }

    // Now that the window no longer reserves space for the bars, each screen
    // asks for what it wants. Everything but the reader sits inside both bars,
    // exactly where it sat before. The READER takes only the navigation bar:
    // it hides the status bar anyway, and when the menu shows it again it must
    // paint OVER the running head rather than push the page down.
    //
    // Net effect on heights: unchanged. A non-reader screen had
    // screen − status − nav and still does; the reader had screen − nav and
    // still does. The migration itself repaginates nothing.
    // Read OUTSIDE the padded Box below, so nothing has consumed it yet.
    // Snapshot-backed, which is what lets the reader's entry wait on it.
    val statusBarTop = rememberUpdatedState(
        WindowInsets.statusBars.getTop(LocalDensity.current),
    )
    val barInsets =
        if (route == Routes.READER) WindowInsets.navigationBars else WindowInsets.systemBars
    Box(Modifier.windowInsetsPadding(barInsets)) {
    // NO TRANSITIONS. Navigation-compose fades by default (~700 ms), and for
    // that whole fade BOTH screens are on the panel while `route` already
    // names the new one — so tapping a book hid the status bar and switched
    // the insets to the reader's while the SHELF was still showing, and the
    // shelf, sized from both axes, visibly re-laid itself out before the book
    // arrived. Reported 2026-11-28. E-ink has no business with a fade anyway.
    NavHost(
        navController = nav,
        startDestination = Routes.LIBRARY,
        enterTransition = { EnterTransition.None },
        exitTransition = { ExitTransition.None },
        popEnterTransition = { EnterTransition.None },
        popExitTransition = { ExitTransition.None },
    ) {
        composable(Routes.LIBRARY) {
            LibraryScreen(
                onNewCourse = { nav.navigate(Routes.NEW_COURSE) },
                onSettings = { nav.navigate(Routes.SETTINGS) },
                // A BOOK YOU ARE READING OPENS WHERE YOU LEFT IT; one you
                // have never opened shows its Contents.
                //
                // Tapping a book on the shelf always landed on the Contents,
                // which is the right page for a book you have not started —
                // you want to see what is in it — and the wrong one for the
                // book you were in last night, where it is a toll gate
                // between you and the sentence you stopped at.
                //
                // Same resolution as the cold-start resume above, and the
                // same resulting stack: [Library, Reader], with no Contents
                // between them. That shape is already handled — the Contents
                // header navigates to LIBRARY by name rather than popping,
                // precisely because a pop from [Library, Reader, Contents]
                // landed back in the chapter you were trying to leave.
                onOpenCourse = { slug ->
                    val store = courseStoreFor(context)
                    val course = store.load(slug)
                    val chapter = course?.currentChapter
                    if (chapter == null) {
                        nav.navigate(Routes.courseDetail(slug))
                    } else {
                        // Same question the cold start asks, so the same
                        // answer — see [resumeBlock].
                        nav.navigate(Routes.reader(slug, chapter.slug, chapter.resumeBlock, chapter.resumeOffset))
                    }
                },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                onDone = { nav.popBackStack() },
                onBackup = { nav.navigate(Routes.BACKUP) },
            )
        }
        composable(Routes.BACKUP) {
            BackupScreen(onDone = { nav.popBackStack() })
        }
        composable(Routes.NEW_COURSE) {
            NewCourseScreen(
                onBack = { nav.popBackStack() },
                onCourseCreated = { slug ->
                    nav.navigate(Routes.courseDetail(slug)) {
                        popUpTo(Routes.LIBRARY) { inclusive = false }
                    }
                },
                onSettings = { nav.navigate(Routes.SETTINGS) },
            )
        }
        composable(Routes.COURSE_DETAIL) { entry ->
            val slug = entry.arguments?.getString("slug").orEmpty()
            val currentChapter = entry.arguments?.getString("currentChapter")
                ?.takeIf { it != "-" && it.isNotBlank() }
            CourseDetailScreen(
                slug = slug,
                currentChapterSlug = currentChapter,
                // "≡ Library" means Library, so name the destination instead
                // of popping. Auto-resume cold-starts into [Library, Reader]
                // with no Contents between them, so Reader → Contents leaves
                // [Library, Reader, Contents] — and a pop from there landed
                // back in the chapter the user was trying to leave. Same
                // failure the Reader header had before a0fe57f.
                onBack = {
                    nav.navigate(Routes.LIBRARY) {
                        popUpTo(Routes.LIBRARY) { inclusive = false }
                        launchSingleTop = true
                    }
                },
                onOpenReaderNotes = { nav.navigate(Routes.readerNotes(slug)) },
                onSearch = { nav.navigate(Routes.search(slug)) },
                onExport = { nav.navigate(Routes.export(slug)) },
                onReadChapter = { chapterSlug, blockIndex, charOffset ->
                    nav.navigate(Routes.reader(slug, chapterSlug, blockIndex, charOffset))
                },
            )
        }
        composable(Routes.SEARCH) { entry ->
            val slug = entry.arguments?.getString("slug").orEmpty()
            SearchScreen(
                slug = slug,
                // Same rule as the reader-notes screen: name the destination
                // rather than popping, so arriving here from anywhere leaves
                // the reader where the label said they would be.
                onBack = {
                    nav.navigate(Routes.courseDetail(slug)) {
                        popUpTo(Routes.COURSE_DETAIL) { inclusive = true }
                        launchSingleTop = true
                    }
                },
                onOpenHit = { chapterSlug, blockIndex ->
                    nav.navigate(Routes.reader(slug, chapterSlug, blockIndex))
                },
            )
        }
        composable(Routes.EXPORT) { entry ->
            val slug = entry.arguments?.getString("slug").orEmpty()
            ExportScreen(
                slug = slug,
                // Pops BACK TO the Contents entry rather than building a
                // fresh one. Navigating with `popUpTo(inclusive = true)`
                // destroyed it and created a replacement, so Contents lost
                // its state and reopened at its default page — reported as
                // "back from export goes to the first TOC page, not the page
                // where export opened".
                //
                // Export is reached from Contents and nowhere else, so there
                // is always an entry to go back to; the fallback is for a
                // deep link that never happens today.
                onBack = {
                    if (!nav.popBackStack(Routes.COURSE_DETAIL, inclusive = false)) {
                        nav.navigate(Routes.courseDetail(slug)) { launchSingleTop = true }
                    }
                },
            )
        }
        composable(Routes.READER_NOTES) { entry ->
            val slug = entry.arguments?.getString("slug").orEmpty()
            ReaderNotesScreen(
                slug = slug,
                // Always Contents, never a bare pop: this screen is reached
                // from the Contents list AND from the reader's own menu, and
                // popping one entry from the second lands back in the chapter
                // rather than where the label says.
                //
                // But popping TO Contents does both jobs — it unwinds the
                // reader as well when that is what sits between — and unlike
                // the old navigate-with-inclusive it keeps the EXISTING entry,
                // so Contents does not lose its page. Same defect as the
                // export screen's back; same fix.
                onBack = {
                    if (!nav.popBackStack(Routes.COURSE_DETAIL, inclusive = false)) {
                        nav.navigate(Routes.courseDetail(slug)) { launchSingleTop = true }
                    }
                },
            )
        }
        composable(
            Routes.READER,
            arguments = listOf(navArgument("offset") { type = NavType.StringType; defaultValue = "0" }),
        ) { entry ->
            val courseSlug = entry.arguments?.getString("courseSlug").orEmpty()
            val chapterSlug = entry.arguments?.getString("chapterSlug").orEmpty()
            val blockIndex = entry.arguments?.getString("blockIndex")?.toIntOrNull() ?: 0
            val charOffset = entry.arguments?.getString("offset")?.toIntOrNull() ?: 0
            // WHITE FIRST, THEN THE PAGE. The reader is laid out edge to edge
            // and hides the status bar, but the bar goes a moment AFTER the
            // screen arrives — so the page was drawn under the clock and the
            // two showed mixed until it went. Reported 2026-11-28, once the
            // fade that used to cover it came out. So the entry shows a blank
            // page until the bar has actually gone, and only then sets the
            // book. Chapter-to-chapter arrives with the bar already hidden and
            // skips the wait; the timeout is for a device that never reports it.
            var revealed by remember { mutableStateOf(statusBarTop.value == 0) }
            if (!revealed) {
                LaunchedEffect(Unit) {
                    withTimeoutOrNull(READER_REVEAL_TIMEOUT_MS) {
                        snapshotFlow { statusBarTop.value }.first { it == 0 }
                    }
                    revealed = true
                }
                Box(Modifier.fillMaxSize().background(Color.White))
            } else {
                ReaderScreen(
                    courseSlug = courseSlug,
                    chapterSlug = chapterSlug,
                    startBlockIndex = blockIndex,
                    startCharOffset = charOffset,
                    onBack = { nav.popBackStack() },
                    onSettings = { nav.navigate(Routes.SETTINGS) },
                    onOpenContents = {
                        // Reader → Contents shouldn't stack a new Contents entry each
                        // time; pop any existing Contents off first so the back stack
                        // stays flat (Library → Contents → Reader), and the new
                        // Contents entry can pass the current-chapter highlight.
                        nav.navigate(Routes.courseDetail(courseSlug, chapterSlug)) {
                            popUpTo(Routes.COURSE_DETAIL) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                    // Back to the shelf by POPPING to it, so the Library
                    // keeps its page and the stack does not grow a second
                    // shelf on top of the book. The shelf is the start
                    // destination, so it is always there to pop to.
                    onOpenLibrary = {
                        if (!nav.popBackStack(Routes.LIBRARY, inclusive = false)) {
                            nav.navigate(Routes.LIBRARY) { launchSingleTop = true }
                        }
                    },
                    onOpenReaderNotes = { nav.navigate(Routes.readerNotes(courseSlug)) },
                    onSearch = { nav.navigate(Routes.search(courseSlug)) },
                    onOpenChapter = { newChapterSlug, newBlockIndex ->
                        nav.navigate(Routes.reader(courseSlug, newChapterSlug, newBlockIndex)) {
                            popUpTo(Routes.READER) { inclusive = true }
                        }
                    },
                )
            }
        }
    }
    }
}

/** How long a reader entry waits for the status bar to go before setting the page anyway. */
private const val READER_REVEAL_TIMEOUT_MS = 600L
