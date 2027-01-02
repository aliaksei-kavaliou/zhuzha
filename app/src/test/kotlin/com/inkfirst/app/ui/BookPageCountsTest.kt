package com.inkfirst.app.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class BookPageCountsTest {
    @TempDir lateinit var dir: File
    private val scope = CoroutineScope(Dispatchers.Default)

    private fun key(book: String, font: Float) = "$book|3|1000|1500|$font|1.5|2.6|1.0|42"

    @Test
    fun `a count saved by one process is read back by the next`() = runBlocking {
        val k = key("alice-t1", 1.0f)
        BookPageCounts.count(k, dir, scope) { intArrayOf(3, 20, 7) }
        BookPageCounts.forgetMemory()
        assertArrayEquals(intArrayOf(3, 20, 7), BookPageCounts.load(dir, k))
    }

    @Test
    fun `another layout misses, so a font change counts again`() = runBlocking {
        BookPageCounts.count(key("alice-t2", 1.0f), dir, scope) { intArrayOf(1, 2, 3) }
        BookPageCounts.forgetMemory()
        assertNull(BookPageCounts.load(dir, key("alice-t2", 1.5f)))
    }

    @Test
    fun `each book keeps its last four layouts`() = runBlocking {
        val fonts = listOf(0.85f, 1.0f, 1.15f, 1.3f, 1.5f)
        fonts.forEachIndexed { i, f -> BookPageCounts.count(key("alice-t3", f), dir, scope) { intArrayOf(i) } }
        BookPageCounts.forgetMemory()
        assertNull(BookPageCounts.load(dir, key("alice-t3", 0.85f)))
        assertArrayEquals(intArrayOf(4), BookPageCounts.load(dir, key("alice-t3", 1.5f)))
        assertArrayEquals(intArrayOf(1), BookPageCounts.load(dir, key("alice-t3", 1.0f)))
        assertEquals(4, File(dir, "alice-t3.txt").readLines().size)
    }
}
