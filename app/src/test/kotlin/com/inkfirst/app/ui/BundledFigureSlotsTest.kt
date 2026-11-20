package com.inkfirst.app.ui

import java.io.File
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A bundled book may not ship a figure slot with nothing in it.
 *
 * An empty slot is not a blank space. The renderer prints the slot's BRIEF —
 * the `alt=` text, which is written for an illustrator and not for a reader —
 * and a later "Draw N figures" run will cheerfully fill a screenshot slot
 * with a cartoon. A silent hole would be worse, which is why it prints
 * something, but neither is a thing to ship.
 *
 * It is guarded here rather than trusted because the way it happens is
 * invisible. `tools/AnnotateFigures.java` published only the raws that had a
 * MARK in `tools/figure-marks.txt`, so a screenshot nobody needed to ring
 * never reached the book folder and had to be carried across by hand — it was
 * fixed on 2026-11-20, and until then two of the manual's five raws were in
 * the APK purely because somebody remembered. Nothing about the chapter
 * source shows which case you are in.
 *
 * Deliberately NOT asserted: how a figure looks, or that it is the RIGHT
 * picture. Only that the slot the prose opens has something to put in it.
 */
class BundledFigureSlotsTest {

    /** `src="…"` on a fence, which is what names the file. */
    private val srcAttr = Regex("""src="([^"]+)"""")

    @Test
    fun `every figure fence in a bundled book names a file that exists`() {
        val demo = File("src/main/assets/demo")
        assertTrue(demo.isDirectory, "expected to run from the app module: ${demo.absolutePath}")

        val books = demo.listFiles()?.filter { it.isDirectory }.orEmpty()
        assertTrue(books.isNotEmpty(), "no bundled books found in ${demo.absolutePath}")

        val holes = mutableListOf<String>()
        var slots = 0

        books.forEach { book ->
            val chapters = File(book, "chapters").listFiles().orEmpty()
                // `<slug>.previous.md` is the pre-rewrite backup the rewrite
                // feature leaves behind. The reader loads `<slug>.md` and
                // never looks at it, so a stale reference inside one is
                // history rather than a hole — and it WILL be stale, because
                // the point of a rewrite is that the new chapter differs.
                .filter { it.isFile && it.name.endsWith(".md") && !it.name.endsWith(".previous.md") }

            chapters.forEach { chapter ->
                chapter.readLines().forEach { line ->
                    if (!line.startsWith("```figure")) return@forEach
                    slots++
                    val named = srcAttr.find(line)?.groupValues?.get(1)
                    if (named == null) {
                        holes += "${book.name}/${chapter.name}: a figure fence names no src"
                        return@forEach
                    }
                    if (!File(File(book, "figures"), named).isFile) {
                        holes += "${book.name}/${chapter.name}: src=\"$named\" has no file in figures/"
                    }
                }
            }
        }

        assertTrue(slots > 0, "no figure fences found at all — the scan is looking in the wrong place")
        assertTrue(
            holes.isEmpty(),
            "bundled books must ship every figure they open a slot for:\n" +
                holes.joinToString("\n") { "  $it" },
        )
    }
}
