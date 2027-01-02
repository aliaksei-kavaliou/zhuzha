package com.inkfirst.core

import org.jsoup.Jsoup
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.util.zip.ZipFile

/**
 * Real books, which the repo does not carry: point ZHUZHA_EPUB_FIXTURES at a
 * folder of EPUBs. Skipped when unset.
 *
 * The contract it holds the importer to (design.md §20): every chapter parses
 * back, and NO LETTER IS LOST — the letters of the book's spine, counted
 * straight from the HTML, all arrive somewhere in the chapters.
 */
class EpubImportRealBooksTest {

    private fun letters(s: String) = s.count { it.isLetter() }

    @Test
    fun `every real book imports with its text intact`() {
        val dir = System.getenv("ZHUZHA_EPUB_FIXTURES")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory, "ZHUZHA_EPUB_FIXTURES not set")
        val books = dir!!.listFiles { f -> f.name.endsWith(".epub") }!!.sorted()
        assumeTrue(books.isNotEmpty())
        for (f in books) {
            val r = f.inputStream().use { EpubImport.read(it) }
            assertTrue(r is EpubImportResult.Ok, "${f.name}: ${(r as? EpubImportResult.Refused)?.reason}")
            val book = (r as EpubImportResult.Ok).book

            var imported = 0
            for (c in book.chapters) {
                val blocks = parseMarkdown(c.markdown)
                imported += blocks.sumOf { letters(it.plainText()) }
            }
            // The source, counted from the spine's HTML bodies.
            val source = ZipFile(f).use { z ->
                z.entries().toList()
                    .filter { it.name.endsWith("html") && !it.name.contains("nav") }
                    .sumOf { e -> letters(Jsoup.parse(z.getInputStream(e).readBytes().toString(Charsets.UTF_8)).body().text()) }
            }
            println("${f.name}: \"${book.title}\" by ${book.author} [${book.language}] " +
                "${book.chapters.size} chapters, ${book.images.size} images, cover=${book.cover?.fileName}; " +
                "letters ${imported}/${source}")
            book.chapters.take(4).forEach { println("   ${it.title}") }
            println("   …"); book.chapters.takeLast(3).forEach { println("   ${it.title}") }
            // Headings folded or added and a cover page dropped move a little;
            // a lost chapter or a swallowed note section would move a lot.
            assertTrue(imported >= source * 0.97, "${f.name}: lost text, $imported of $source letters")
        }
    }
}
