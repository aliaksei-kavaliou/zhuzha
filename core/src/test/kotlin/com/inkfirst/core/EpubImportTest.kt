package com.inkfirst.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** docs/design.md §20, rule by rule, against EPUBs built here. */
class EpubImportTest {

    private fun zip(files: Map<String, String>, binary: Map<String, ByteArray> = emptyMap()): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            (files.mapValues { it.value.toByteArray() } + binary).forEach { (name, bytes) ->
                z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private val container = """<?xml version="1.0"?>
        <container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0">
          <rootfiles><rootfile full-path="OPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
        </container>"""

    private fun opf(spine: List<String>, extraManifest: String = "", lang: String = "en") = """<?xml version="1.0"?>
        <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
          <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
            <dc:title>A Test Book</dc:title><dc:creator>Ann Author</dc:creator><dc:language>$lang</dc:language>
          </metadata>
          <manifest>
            ${spine.joinToString("\n") { """<item id="$it" href="$it.xhtml" media-type="application/xhtml+xml"/>""" }}
            $extraManifest
          </manifest>
          <spine>${spine.joinToString("") { """<itemref idref="$it"/>""" }}</spine>
        </package>"""

    private fun xhtml(body: String) =
        """<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body>$body</body></html>"""

    private fun book(vararg docs: Pair<String, String>, extra: Map<String, String> = emptyMap(), manifest: String = "", lang: String = "en") =
        zip(
            mapOf("mimetype" to "application/epub+zip", "META-INF/container.xml" to container,
                "OPS/content.opf" to opf(docs.map { it.first }, manifest, lang)) +
                docs.associate { "OPS/${it.first}.xhtml" to xhtml(it.second) } + extra,
        )

    private fun ok(bytes: ByteArray): ImportedBook {
        val r = EpubImport.read(ByteArrayInputStream(bytes))
        assertTrue(r is EpubImportResult.Ok, "refused: ${(r as? EpubImportResult.Refused)?.reason}")
        return (r as EpubImportResult.Ok).book
    }

    private fun refused(bytes: ByteArray) = (EpubImport.read(ByteArrayInputStream(bytes)) as? EpubImportResult.Refused)?.reason

    private val prose = "Some prose that is long enough to be a chapter of its own. ".repeat(3)

    @Test
    fun `metadata comes from the package`() {
        val b = ok(book("a" to "<h1>One</h1><p>$prose</p>", lang = "ru"))
        assertEquals("A Test Book", b.title)
        assertEquals("Ann Author", b.author)
        assertEquals("Russian", b.language)
        assertEquals("ru", langCodeOrNull(b.language), "Translate must find the book's language")
    }

    @Test
    fun `without a table of contents each spine document is a chapter`() {
        val b = ok(book("a" to "<h1>One</h1><p>$prose</p>", "b" to "<h1>Two</h1><p>$prose</p>"))
        assertEquals(listOf("One", "Two"), b.chapters.map { it.title })
        assertTrue(b.chapters[0].markdown.startsWith("## One"), b.chapters[0].markdown)
    }

    /** Gutenberg and royallib: several chapters in ONE file, the TOC points at anchors. */
    @Test
    fun `the table of contents cuts one file at its anchors and folds a part page`() {
        val nav = xhtml("""<nav epub:type="toc"><ol>
            <li><a href="a.xhtml#p1">Part One</a><ol>
              <li><a href="a.xhtml#c1">I. First</a></li>
              <li><a href="a.xhtml#c2">II. Second</a></li></ol></li></ol></nav>""")
        val body = """<h2 id="p1">Part One</h2><p class="epigraph">A short epigraph.</p>
            <h3 id="c1">I. First</h3><p>$prose</p><h3 id="c2">II. Second</h3><p>$prose</p>"""
        val b = ok(book("a" to body, extra = mapOf("OPS/nav.xhtml" to nav),
            manifest = """<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>"""))
        assertEquals(listOf("I. First", "II. Second"), b.chapters.map { it.title })
        val first = b.chapters[0].markdown
        assertTrue(first.startsWith("# Part One\n\n*A short epigraph.*\n\n## I. First"), first)
        assertFalse(b.chapters[1].markdown.contains("Part One"))
    }

    /** Gutenberg's Alice: a "Contents" section whose table rows are the chapter titles. */
    @Test
    fun `the book's own contents page is left out, a chapter naming chapters is not`() {
        val nav = xhtml("""<nav epub:type="toc"><ol>
            <li><a href="a.xhtml#toc">Contents</a></li>
            <li><a href="a.xhtml#c1">CHAPTER I. Down the Rabbit-Hole</a></li>
            <li><a href="a.xhtml#c2">CHAPTER II. The Pool of Tears</a></li>
            <li><a href="a.xhtml#c3">CHAPTER III. A Caucus-Race</a></li>
            <li><a href="a.xhtml#c4">Afterword</a></li></ol></nav>""")
        val rows = listOf("I." to "Down the Rabbit-Hole", "II." to "The Pool of Tears", "III." to "A Caucus-Race")
            .joinToString("") { (n, t) -> "<tr><td>CHAPTER $n</td><td>$t</td></tr>" }
        val body = """<h2 id="toc">Contents</h2><table>$rows</table>
            <h2 id="c1">CHAPTER I. Down the Rabbit-Hole</h2><p>$prose</p>
            <h2 id="c2">CHAPTER II. The Pool of Tears</h2><p>$prose</p>
            <h2 id="c3">CHAPTER III. A Caucus-Race</h2><p>$prose</p>
            <h2 id="c4">Afterword</h2><p>CHAPTER I. Down the Rabbit-Hole</p><p>$prose</p><p>$prose</p>"""
        val b = ok(book("a" to body, extra = mapOf("OPS/nav.xhtml" to nav),
            manifest = """<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>"""))
        assertEquals(
            listOf("CHAPTER I. Down the Rabbit-Hole", "CHAPTER II. The Pool of Tears", "CHAPTER III. A Caucus-Race", "Afterword"),
            b.chapters.map { it.title },
        )
    }

    /** royallib: `<h4>I<br/>Федор…</h4>`, and a nav that flattens it to "I Федор…". */
    @Test
    fun `a heading on two lines joins with a full stop, and the title keeps it`() {
        val nav = xhtml("""<nav epub:type="toc"><ol>
            <li><a href="a.xhtml#c1">I Федор Павлович</a></li>
            <li><a href="a.xhtml#c2">Chapter Two</a></li></ol></nav>""")
        val body = """<h3 id="c1">I<br/>Федор Павлович</h3><p>$prose</p>
            <h3 id="c2">Chapter 2.<br/> Already stopped</h3><p>$prose</p>"""
        val b = ok(book("a" to body, extra = mapOf("OPS/nav.xhtml" to nav),
            manifest = """<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>"""))
        assertEquals("I. Федор Павлович", b.chapters[0].title)
        assertTrue(b.chapters[0].markdown.startsWith("## I. Федор Павлович\n"), b.chapters[0].markdown)
        assertEquals("Chapter Two", b.chapters[1].title, "a label that differs in words is the TOC's own")
        assertTrue(b.chapters[1].markdown.startsWith("## Chapter 2. Already stopped\n"), b.chapters[1].markdown)
    }

    @Test
    fun `an EPUB 2 NCX is read when there is no nav`() {
        val ncx = """<?xml version="1.0"?><ncx xmlns="http://www.daisy.org/z3986/2005/ncx/"><navMap>
            <navPoint id="n1"><navLabel><text>Alpha</text></navLabel><content src="a.xhtml#x"/></navPoint>
            <navPoint id="n2"><navLabel><text>Beta</text></navLabel><content src="a.xhtml#y"/></navPoint>
            </navMap></ncx>"""
        val b = ok(book("a" to """<p id="x">$prose</p><p id="y">$prose</p>""",
            extra = mapOf("OPS/toc.ncx" to ncx),
            manifest = """<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>"""))
        assertEquals(listOf("Alpha", "Beta"), b.chapters.map { it.title })
    }

    @Test
    fun `footnotes become marks and a notes section, and their document leaves no chapter`() {
        val b = ok(book(
            "a" to """<h1>One</h1><p>$prose<a epub:type="noteref" href="n.xhtml#f1">1</a> more.</p>""",
            "n" to """<aside epub:type="footnote" id="f1"><p>The note itself. <a href="a.xhtml" epub:type="backlink">↩</a></p></aside>""",
        ))
        assertEquals(1, b.chapters.size, b.chapters.map { it.title }.toString())
        val md = b.chapters[0].markdown
        assertTrue(md.contains("more.") && md.contains("[1] more."), md)
        assertTrue(md.trimEnd().endsWith("---\n\n[1] The note itself."), md)
    }

    @Test
    fun `prose never becomes syntax`() {
        val b = ok(book("a" to """<h1>One</h1><p>$prose</p>
            <p># not a heading</p><p>- not a bullet</p><p>1. not a list</p><p>---</p>
            <p>a * star and a ` tick</p><p>x | y</p><p>```fence</p>"""))
        val blocks = parseMarkdown(b.chapters[0].markdown)
        assertTrue(blocks.drop(1).all { it is Block.Paragraph }, blocks.toString())
        // The two inline markers come back as look-alikes, by design.
        val text = blocks.drop(2).joinToString("\n") { it.plainText() }
            .replace('\u2217', '*').replace('\u02CB', '`')
        for (s in listOf("# not a heading", "- not a bullet", "1. not a list", "---", "x | y", "```fence")) {
            assertTrue(text.contains(s), "lost \"$s\" in $text")
        }
    }

    @Test
    fun `emphasis survives as emphasis`() {
        val b = ok(book("a" to "<h1>One</h1><p>$prose <em>tilted</em> and <strong>heavy</strong>.</p>"))
        val p = parseMarkdown(b.chapters[0].markdown)[1] as Block.Paragraph
        assertTrue(p.inlines.contains(Inline.Italic("tilted")), p.toString())
        assertTrue(p.inlines.contains(Inline.Bold("heavy")), p.toString())
    }

    @Test
    fun `a line break splits verse into lines`() {
        val b = ok(book("a" to "<h1>One</h1><p>$prose</p><p>First line<br/>Second line</p>"))
        val blocks = parseMarkdown(b.chapters[0].markdown)
        assertEquals("First line", blocks[2].plainText())
        assertEquals("Second line", blocks[3].plainText())
    }

    @Test
    fun `a data table becomes a table`() {
        val b = ok(book("a" to """<h1>One</h1><p>$prose</p><table>
            <tr><th>Fruit</th><th>Weight</th></tr><tr><td>A</td><td>85</td></tr></table>"""))
        val t = parseMarkdown(b.chapters[0].markdown).filterIsInstance<Block.Table>().single()
        assertEquals(1, t.rows.size)
    }

    @Test
    fun `a picture is a figure with a name the importer chose`() {
        val png = byteArrayOf(-119, 80, 78, 71)
        val bytes = zip(
            mapOf("mimetype" to "application/epub+zip", "META-INF/container.xml" to container,
                "OPS/content.opf" to opf(listOf("a")),
                "OPS/a.xhtml" to xhtml("""<h1>One</h1><p>$prose</p><p><img src="../evil/../img/p%20ic.png" alt="A pic"/></p>""")),
            binary = mapOf("img/p ic.png" to png),
        )
        val b = ok(bytes)
        assertEquals(listOf("img-1.png"), b.images.map { it.fileName })
        val fig = parseMarkdown(b.chapters[0].markdown).filterIsInstance<Block.CustomFence>().single()
        assertEquals("figure", fig.kind)
        assertEquals("img-1.png", fig.params["src"])
    }

    // --- refusals -----------------------------------------------------------

    @Test
    fun `DRM markers refuse the book`() {
        val base = arrayOf("a" to "<h1>One</h1><p>$prose</p>")
        assertEquals(ImportRefusal.DRM, refused(book(*base, extra = mapOf("META-INF/rights.xml" to "<rights/>"))))
        assertEquals(ImportRefusal.DRM, refused(book(*base, extra = mapOf("META-INF/sinf.xml" to "<sinf/>"))))
        assertEquals(ImportRefusal.DRM, refused(book(*base, extra = mapOf("META-INF/license.lcpl" to "{}"))))
        val encrypted = """<encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container"
            xmlns:enc="http://www.w3.org/2001/04/xmlenc#"><enc:EncryptedData>
            <enc:EncryptionMethod Algorithm="http://www.w3.org/2001/04/xmlenc#aes128-cbc"/>
            <enc:CipherData><enc:CipherReference URI="OPS/a.xhtml"/></enc:CipherData></enc:EncryptedData></encryption>"""
        assertEquals(ImportRefusal.DRM, refused(book(*base, extra = mapOf("META-INF/encryption.xml" to encrypted))))
    }

    @Test
    fun `font obfuscation is not DRM`() {
        val fonts = """<encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container"
            xmlns:enc="http://www.w3.org/2001/04/xmlenc#"><enc:EncryptedData>
            <enc:EncryptionMethod Algorithm="http://www.idpf.org/2008/embedding"/>
            <enc:CipherData><enc:CipherReference URI="OPS/font.otf"/></enc:CipherData></enc:EncryptedData></encryption>"""
        ok(book("a" to "<h1>One</h1><p>$prose</p>", extra = mapOf("META-INF/encryption.xml" to fonts)))
    }

    @Test
    fun `not a zip, no package, and no text are refused`() {
        assertEquals(ImportRefusal.NOT_AN_EPUB, refused("hello".toByteArray()))
        assertEquals(ImportRefusal.NOT_AN_EPUB, refused(zip(mapOf("a.txt" to "x"))))
        assertEquals(ImportRefusal.NO_TEXT, refused(book("a" to "<p></p>")))
    }

    @Test
    fun `a zip bomb is refused by what it unpacks to, not by what it says`() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("big.bin"))
            val zeros = ByteArray(1 shl 20)
            repeat((EpubImport.MAX_ENTRY_BYTES / zeros.size).toInt() + 1) { z.write(zeros) }
            z.closeEntry()
        }
        assertEquals(ImportRefusal.TOO_LARGE, refused(out.toByteArray()))
    }

    @Test
    fun `hrefs resolve against their own folder`() {
        assertEquals("OPS/img/a b.png", EpubImport.resolveHref("OPS/text", "../img/a%20b.png"))
        assertEquals("OPS/text/c.xhtml#x", EpubImport.resolveHref("OPS/text", "c.xhtml#x"))
        assertEquals("a.png", EpubImport.resolveHref("", "../../a.png"))
    }
}
