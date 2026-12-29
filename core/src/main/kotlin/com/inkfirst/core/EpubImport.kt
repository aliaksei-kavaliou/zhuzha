package com.inkfirst.core

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URLDecoder
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * A book read out of an EPUB, ready for [CourseStore.createImported].
 * Nothing in it was generated: the chapters are the author's text, set in
 * the app's chapter Markdown. See docs/design.md §20.
 */
class ImportedBook(
    val title: String,
    val author: String,
    /** An English language NAME ("Russian"), as `course.json` stores it. */
    val language: String,
    val chapters: List<ImportedChapter>,
    val cover: ImportedImage?,
    /** Pictures the chapters' figure fences point at, by the name in `src=`. */
    val images: List<ImportedImage>,
)

class ImportedChapter(val title: String, val markdown: String)

class ImportedImage(val fileName: String, val bytes: ByteArray)

/** Why a file was not imported. Each is one sentence on the screen. */
enum class ImportRefusal {
    /** Protected by DRM. Refused, never decrypted. */
    DRM,
    /** Not a zip, or no readable package document inside. */
    NOT_AN_EPUB,
    /** Past the size caps: too big to be a book, or built to look like one. */
    TOO_LARGE,
    /** It opened, and there was no text to read. */
    NO_TEXT,
}

sealed interface EpubImportResult {
    class Ok(val book: ImportedBook) : EpubImportResult
    class Refused(val reason: ImportRefusal) : EpubImportResult
}

/**
 * EPUB in, [ImportedBook] out. No Android here, so every rule is a JVM test
 * against real files (docs/design.md §20 has the reasoning; the short form):
 *  - a DRM marker refuses the book; font obfuscation is not DRM;
 *  - the TABLE OF CONTENTS decides what a chapter is, not the spine's files;
 *  - prose is escaped so it can never become Markdown syntax;
 *  - the zip is read under caps, and no entry name is ever used as a path.
 */
object EpubImport {

    /** Caps for the zip. A real book is a few MB; an illustrated one, tens. */
    internal const val MAX_ENTRIES = 10_000
    internal const val MAX_ENTRY_BYTES = 64L * 1024 * 1024
    internal const val MAX_TOTAL_BYTES = 160L * 1024 * 1024

    /**
     * A piece of the stream with less prose than this, under a TOC entry
     * that has children (a part or book page with an epigraph), is folded
     * into the chapter after it rather than standing as a chapter of its own.
     */
    private const val PARENT_FOLD_CHARS = 1_500

    /** Font obfuscation: scrambles embedded fonts only. Not DRM (§20). */
    private val FONT_OBFUSCATION = setOf(
        "http://www.idpf.org/2008/embedding",
        "http://ns.adobe.com/pdf/enc#RC",
    )

    private val IMAGE_TYPES = mapOf(
        "jpg" to "jpg", "jpeg" to "jpg", "png" to "png", "gif" to "gif", "webp" to "webp",
    )

    fun read(input: InputStream): EpubImportResult {
        val files = try {
            unzip(input)
        } catch (e: TooLarge) {
            return EpubImportResult.Refused(ImportRefusal.TOO_LARGE)
        } catch (e: Exception) {
            return EpubImportResult.Refused(ImportRefusal.NOT_AN_EPUB)
        } ?: return EpubImportResult.Refused(ImportRefusal.NOT_AN_EPUB)
        if (isProtected(files)) return EpubImportResult.Refused(ImportRefusal.DRM)
        val book = try {
            Reader(files).read()
        } catch (e: Exception) {
            null
        } ?: return EpubImportResult.Refused(ImportRefusal.NOT_AN_EPUB)
        if (book.chapters.isEmpty()) return EpubImportResult.Refused(ImportRefusal.NO_TEXT)
        return EpubImportResult.Ok(book)
    }

    private class TooLarge : Exception()

    /**
     * Every entry, by its name, under the caps. Sizes are COUNTED while
     * reading — a zip header's size is the attacker's to write. Names are
     * keys only: nothing here or after builds a file path out of one.
     */
    private fun unzip(input: InputStream): Map<String, ByteArray>? {
        val out = HashMap<String, ByteArray>()
        var total = 0L
        ZipInputStream(input).use { zip ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                if (out.size >= MAX_ENTRIES) throw TooLarge()
                val bytes = ByteArrayOutputStream()
                var size = 0L
                while (true) {
                    val n = zip.read(buf)
                    if (n < 0) break
                    size += n
                    total += n
                    if (size > MAX_ENTRY_BYTES || total > MAX_TOTAL_BYTES) throw TooLarge()
                    bytes.write(buf, 0, n)
                }
                out[entry.name.trimStart('/')] = bytes.toByteArray()
            }
        }
        return out.takeIf { it.isNotEmpty() }
    }

    /**
     * DRM, by its markers. Adobe ADEPT leaves `rights.xml`, Apple FairPlay
     * `sinf.xml`, Readium LCP `license.lcpl`; any of them, or an
     * `encryption.xml` that encrypts something other than a font, refuses.
     */
    internal fun isProtected(files: Map<String, ByteArray>): Boolean {
        val names = files.keys.map { it.lowercase() }
        if (names.any {
                it == "meta-inf/rights.xml" || it == "meta-inf/sinf.xml" ||
                    it.endsWith("license.lcpl") || it == "itunesmetadata.plist"
            }
        ) return true
        val enc = files.entries.firstOrNull { it.key.equals("META-INF/encryption.xml", ignoreCase = true) }
            ?: return false
        val doc = Jsoup.parse(String(enc.value, Charsets.UTF_8), "", Parser.xmlParser())
        val methods = doc.allElements.filter { local(it) == "encryptionmethod" }
            .map { it.attr("Algorithm").trim() }
        // An encryption.xml with nothing encrypted in it is harmless.
        return methods.any { it !in FONT_OBFUSCATION }
    }

    private fun local(e: Element): String = e.tagName().substringAfter(':').lowercase()

    // ---------------------------------------------------------------------

    /** A TOC entry: where it points, what it is called, and whether it has children. */
    private class TocEntry(val label: String, val doc: String, val fragment: String?, val hasChildren: Boolean)

    private enum class Style { PLAIN, ITALIC, BOLD, CODE }

    private class Run(val text: String, val style: Style)

    /** The importer's own blocks, written out as Markdown at the end. */
    private sealed interface IBlock {
        class Heading(var level: Int, val runs: List<Run>) : IBlock
        class Para(val runs: List<Run>) : IBlock
        class Item(val ordered: Int?, val runs: List<Run>) : IBlock
        object Rule : IBlock
        class Table(val header: List<List<Run>>, val rows: List<List<List<Run>>>) : IBlock
        class Figure(val src: String, val alt: String) : IBlock
        /** A footnote mark's text, collected for the end of the chapter. */
        class Note(val mark: String, val text: String) : IBlock
    }

    private class Reader(val files: Map<String, ByteArray>) {
        private val docs = LinkedHashMap<String, Document>()
        private val byId = HashMap<String, Element>()
        private val noteTargets = HashSet<Element>()
        private val images = LinkedHashMap<String, ImportedImage>()

        private val stream = ArrayList<IBlock>()
        /** "doc#id" and "doc" -> the index of the first block at or after it. */
        private val anchors = HashMap<String, Int>()

        fun read(): ImportedBook? {
            val container = text("META-INF/container.xml") ?: return null
            val opfPath = Jsoup.parse(container, "", Parser.xmlParser()).allElements
                .firstOrNull { local(it) == "rootfile" }?.attr("full-path")?.trimStart('/')
                ?: return null
            val opf = Jsoup.parse(text(opfPath) ?: return null, "", Parser.xmlParser())
            val base = opfPath.substringBeforeLast('/', "")

            val meta = opf.allElements
            val title = meta.firstOrNull { local(it) == "title" }?.text()?.trim().orEmpty()
            val author = meta.filter { local(it) == "creator" }.joinToString(", ") { it.text().trim() }
            val language = languageName(meta.firstOrNull { local(it) == "language" }?.text())

            class Item(val id: String, val path: String, val type: String, val props: String)
            val manifest = meta.filter { local(it) == "item" }.map {
                Item(it.attr("id"), resolve(base, it.attr("href")), it.attr("media-type"), it.attr("properties"))
            }
            val byManifestId = manifest.associateBy { it.id }
            val spine = meta.filter { local(it) == "itemref" && it.attr("linear") != "no" }
                .mapNotNull { byManifestId[it.attr("idref")] }
                .filter { it.type.contains("html") && files.containsKey(it.path) }

            for (item in spine) {
                val doc = Jsoup.parse(xhtmlForHtmlParser(String(files.getValue(item.path), Charsets.UTF_8)), "")
                docs[item.path] = doc
                doc.getAllElements().forEach { e -> if (e.id().isNotEmpty()) byId["${item.path}#${e.id()}"] = e }
            }
            findNotes()
            for ((path, doc) in docs) {
                anchors.putIfAbsent(path, stream.size)
                walkChildren(doc.body(), path, Ctx())
            }

            val coverItem = manifest.firstOrNull { "cover-image" in it.props.split(' ') }
                ?: meta.firstOrNull { local(it) == "meta" && it.attr("name") == "cover" }
                    ?.attr("content")?.let { byManifestId[it] }
            val cover = coverItem?.let { item ->
                val ext = IMAGE_TYPES[item.path.substringAfterLast('.').lowercase()] ?: return@let null
                files[item.path]?.let { ImportedImage("cover.$ext", it) }
            }

            val navItem = manifest.firstOrNull { "nav" in it.props.split(' ') }
            val ncxItem = manifest.firstOrNull { it.type == "application/x-dtbncx+xml" }
            val toc = (navItem?.let { navToc(it.path) }.orEmpty())
                .ifEmpty { ncxItem?.let { ncxToc(it.path) }.orEmpty() }

            val chapters = chapters(toc, title)
            return ImportedBook(
                title = title.ifBlank { chapters.firstOrNull()?.title ?: "Book" },
                author = author,
                language = language,
                chapters = chapters,
                cover = cover,
                images = images.values.toList(),
            )
        }

        private fun text(path: String): String? = files[path]?.toString(Charsets.UTF_8)

        // --- table of contents -------------------------------------------

        private fun navToc(path: String): List<TocEntry> {
            val doc = Jsoup.parse(xhtmlForHtmlParser(text(path) ?: return emptyList()), "")
            val base = path.substringBeforeLast('/', "")
            val nav = doc.select("nav").firstOrNull { it.attr("epub:type").split(' ').contains("toc") }
                ?: doc.select("nav").firstOrNull() ?: return emptyList()
            val out = ArrayList<TocEntry>()
            fun walk(ol: Element) {
                for (li in ol.children().filter { it.tagName() == "li" }) {
                    val a = li.children().firstOrNull { it.tagName() == "a" }
                    val sub = li.children().firstOrNull { it.tagName() == "ol" || it.tagName() == "ul" }
                    if (a != null && a.attr("href").isNotBlank()) {
                        val (d, f) = split(resolveHref(base, a.attr("href")))
                        out += TocEntry(a.text().trim(), d, f, sub != null && sub.children().isNotEmpty())
                    }
                    if (sub != null) walk(sub)
                }
            }
            nav.children().filter { it.tagName() == "ol" || it.tagName() == "ul" }.forEach { walk(it) }
            return out
        }

        private fun ncxToc(path: String): List<TocEntry> {
            val doc = Jsoup.parse(text(path) ?: return emptyList(), "", Parser.xmlParser())
            val base = path.substringBeforeLast('/', "")
            val out = ArrayList<TocEntry>()
            fun walk(parent: Element) {
                for (np in parent.children().filter { local(it) == "navpoint" }) {
                    val label = np.children().firstOrNull { local(it) == "navlabel" }?.text()?.trim().orEmpty()
                    val src = np.children().firstOrNull { local(it) == "content" }?.attr("src").orEmpty()
                    val kids = np.children().any { local(it) == "navpoint" }
                    if (src.isNotBlank()) {
                        val (d, f) = split(resolveHref(base, src))
                        out += TocEntry(label, d, f, kids)
                    }
                    walk(np)
                }
            }
            doc.allElements.firstOrNull { local(it) == "navmap" }?.let { walk(it) }
            return out
        }

        private fun split(target: String): Pair<String, String?> =
            target.substringBefore('#') to target.substringAfter('#', "").ifEmpty { null }

        // --- footnotes ---------------------------------------------------

        /** The element a link points at, when it is inside the book. */
        private fun targetOf(a: Element, docPath: String): Element? {
            val href = a.attr("href")
            if (!href.contains('#') || href.startsWith("http")) return null
            val base = docPath.substringBeforeLast('/', "")
            val resolved = if (href.startsWith("#")) docPath + href else resolveHref(base, href)
            return byId[resolved]
        }

        /**
         * A link is a footnote mark when the book says so (`epub:type`
         * noteref), when its class says note, or when its target says it is a
         * note. Bare short links ("1", "[2]", "*") into an `aside` count too.
         */
        private fun isNoteRef(a: Element, docPath: String): Boolean {
            val type = a.attr("epub:type")
            if ("noteref" in type) return true
            val target = targetOf(a, docPath) ?: return false
            val tType = target.attr("epub:type") + " " + (target.parent()?.attr("epub:type") ?: "")
            if (Regex("foot|end|rear").containsMatchIn(tType) && "note" in tType) return true
            if (a.className().contains("note", ignoreCase = true)) return true
            // Gutenberg: the link points at an empty <a id> inside <p class="footnote">.
            val holder = noteContainer(target)
            if (holder.className().contains("footnote", ignoreCase = true)) return true
            val mark = a.text().trim().trim('[', ']', '(', ')')
            return mark.length in 1..3 && (target.tagName() == "aside" || target.parent()?.tagName() == "aside")
        }

        private fun findNotes() {
            for ((path, doc) in docs) {
                for (a in doc.select("a[href]")) {
                    if (!isNoteRef(a, path)) continue
                    noteTargets += noteContainer(targetOf(a, path) ?: continue)
                }
            }
        }

        /**
         * What a note's text lives in. royallib points at a heading inside a
         * section, so the note is the section; most point at the note itself.
         */
        private fun noteContainer(target: Element): Element {
            val parent = target.parent() ?: return target
            return when {
                target.tagName().matches(Regex("h[1-6]")) -> parent
                // An empty anchor marks a place; the note is what holds it.
                target.text().isBlank() && target.children().isEmpty() -> parent
                else -> target
            }
        }

        private fun noteText(container: Element, ref: Element): String {
            val copy = container.clone()
            copy.select("h1,h2,h3,h4,h5,h6").remove()
            // Back-links: typed as one, worded as one, or pointing back at
            // the mark itself (Gutenberg opens every note with its "[1]").
            copy.select("a").filter {
                "backlink" in it.attr("epub:type") || it.className().contains("back", true) ||
                    it.text().trim() in setOf("↩", "↑", "^", "Back", "back") ||
                    (ref.id().isNotEmpty() && it.attr("href").substringAfter('#', "") == ref.id())
            }.forEach { it.remove() }
            return collapse(copy.text()).trim()
        }

        // --- the stream --------------------------------------------------

        private data class Ctx(val italic: Boolean = false)

        private val BLOCK_TAGS = setOf(
            "p", "div", "section", "article", "main", "header", "footer", "aside", "blockquote",
            "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "li", "table", "hr", "figure", "pre",
            "dl", "dt", "dd", "nav", "body", "center",
        )

        private fun isBlock(n: Node): Boolean = n is Element && (n.tagName() in BLOCK_TAGS || isLoneImage(n))

        private fun isLoneImage(e: Element): Boolean = e.tagName() == "img" || e.tagName() == "svg"

        /**
         * Records where [e]'s id lands in the stream. A LEAF block ([deep])
         * also records the ids inside it — an `<a id>` at the start of a
         * heading marks the heading. A container must not: royallib nests the
         * whole book in sections, and marking every descendant at the
         * container's start put every chapter's anchor at its part's start.
         */
        private fun mark(e: Element, docPath: String, deep: Boolean = false) {
            if (e.id().isNotEmpty()) anchors.putIfAbsent("$docPath#${e.id()}", stream.size)
            if (deep) for (inner in e.select("[id]")) anchors.putIfAbsent("$docPath#${inner.id()}", stream.size)
        }

        /** Mixed content: runs of inline nodes become paragraphs, blocks recurse. */
        private fun walkChildren(parent: Element, docPath: String, ctx: Ctx) {
            val pending = ArrayList<Node>()
            fun flush() {
                if (pending.isEmpty()) return
                paragraphs(pending, docPath, ctx)
                pending.clear()
            }
            for (child in parent.childNodes()) {
                if (child is Element && child in noteTargets) {
                    flush(); continue
                }
                if (isBlock(child)) {
                    flush()
                    block(child as Element, docPath, ctx)
                } else {
                    pending += child
                }
            }
            flush()
        }

        private fun block(e: Element, docPath: String, ctx: Ctx) {
            when (val tag = e.tagName()) {
                "script", "style", "head", "title" -> return
                "h1", "h2", "h3", "h4", "h5", "h6" -> {
                    mark(e, docPath, deep = true)
                    val runs = inline(e.childNodes(), docPath, ctx.copy(italic = false))
                        .let(::joinHeadingLines)
                    if (plain(runs).isNotBlank()) stream += IBlock.Heading(tag[1] - '0', runs)
                }
                "p", "dt", "dd" -> {
                    val c = if (isVerse(e)) ctx.copy(italic = true) else ctx
                    if (e.childNodes().any { isBlock(it) }) {
                        mark(e, docPath); walkChildren(e, docPath, c); return
                    }
                    paragraphs(e.childNodes(), docPath, c, e)
                }
                "hr" -> stream += IBlock.Rule
                "img", "svg" -> figure(e, docPath)
                "ul", "ol" -> {
                    mark(e, docPath)
                    var n = e.attr("start").toIntOrNull() ?: 1
                    for (li in e.children().filter { it.tagName() == "li" }) {
                        mark(li, docPath, deep = true)
                        val own = li.childNodes().filterNot { it is Element && (it.tagName() == "ul" || it.tagName() == "ol") }
                        val runs = joinLines(inline(own, docPath, ctx))
                        if (plain(runs).isNotBlank()) {
                            stream += IBlock.Item(if (tag == "ol") n else null, runs)
                        }
                        n++
                        li.children().filter { it.tagName() == "ul" || it.tagName() == "ol" }
                            .forEach { block(it, docPath, ctx) }
                    }
                }
                "table" -> table(e, docPath, ctx)
                "pre" -> {
                    mark(e, docPath)
                    for (line in e.wholeText().lines()) {
                        if (line.isNotBlank()) stream += IBlock.Para(listOf(Run(line.trim(), Style.CODE)))
                    }
                }
                "blockquote" -> {
                    mark(e, docPath); walkChildren(e, docPath, ctx.copy(italic = true))
                }
                else -> {
                    mark(e, docPath)
                    walkChildren(e, docPath, if (isVerse(e)) ctx.copy(italic = true) else ctx)
                }
            }
        }

        /** An epigraph, poem or stanza is set in italics, as the spike settled. */
        private fun isVerse(e: Element): Boolean {
            val cls = e.className().lowercase()
            return listOf("epigraph", "poem", "stanza", "verse").any { it in cls } ||
                "epigraph" in e.attr("epub:type")
        }

        /**
         * One `<p>` (or a run of loose inline nodes) — split at `<br>`, since
         * a line break in a book is a line of verse or an address, and the
         * chapter Markdown joins a paragraph's lines into one.
         */
        private fun paragraphs(nodes: List<Node>, docPath: String, ctx: Ctx, owner: Element? = null) {
            owner?.let { mark(it, docPath, deep = true) }
            // Loose inline runs can carry an anchor too (`<a id>` in a div).
            nodes.filterIsInstance<Element>().forEach { mark(it, docPath, deep = true) }
            // A paragraph that is only a picture is a figure.
            val elements = nodes.filterIsInstance<Element>()
            val textless = nodes.all { it !is TextNode || it.text().isBlank() }
            if (textless && elements.size == 1) {
                val img = if (isLoneImage(elements[0])) elements[0] else elements[0].selectFirst("img, image")
                if (img != null && elements[0].text().isBlank()) {
                    figure(img, docPath); return
                }
            }
            for (line in splitOnBreaks(inline(nodes, docPath, ctx))) {
                if (plain(line).isNotBlank()) stream += IBlock.Para(trimRuns(line))
            }
        }

        private fun figure(e: Element, docPath: String) {
            mark(e, docPath)
            val href = when {
                e.tagName() == "img" -> e.attr("src")
                else -> (e.selectFirst("image")?.let { it.attr("xlink:href").ifEmpty { it.attr("href") } }).orEmpty()
            }
            if (href.isBlank()) return
            val path = resolveHref(docPath.substringBeforeLast('/', ""), href).substringBefore('#')
            val ext = IMAGE_TYPES[path.substringAfterLast('.').lowercase()] ?: return
            val bytes = files[path] ?: return
            val name = images[path]?.fileName ?: "img-${images.size + 1}.$ext"
            images.putIfAbsent(path, ImportedImage(name, bytes))
            stream += IBlock.Figure(name, collapse(e.attr("alt")).trim())
        }

        private fun table(e: Element, docPath: String, ctx: Ctx) {
            mark(e, docPath)
            val rows = e.select("tr").filter { tr -> tr.closest("table") == e }
            if (rows.isEmpty()) return
            fun cells(tr: Element) = tr.children().filter { it.tagName() == "td" || it.tagName() == "th" }
                .map { joinLines(inline(it.childNodes(), docPath, ctx)).let(::trimRuns) }
            val first = rows.first()
            val hasHeader = first.children().all { it.tagName() == "th" } || first.parent()?.tagName() == "thead"
            val header = if (hasHeader) cells(first) else emptyList()
            val body = (if (hasHeader) rows.drop(1) else rows).map(::cells)
            val cols = maxOf(header.size, body.maxOfOrNull { it.size } ?: 0)
            // A one-column "table" is layout, not data: its cells are paragraphs.
            if (cols <= 1) {
                (listOfNotNull(header.firstOrNull()) + body.mapNotNull { it.firstOrNull() })
                    .filter { plain(it).isNotBlank() }.forEach { stream += IBlock.Para(it) }
                return
            }
            fun pad(r: List<List<Run>>) = List(cols) { r.getOrElse(it) { emptyList() } }
            stream += IBlock.Table(pad(header.ifEmpty { List(cols) { emptyList() } }), body.map(::pad))
        }

        /** Inline nodes to runs. A `<br>` is kept as a "\n" run, split later. */
        private fun inline(nodes: List<Node>, docPath: String, ctx: Ctx): List<Run> {
            val out = ArrayList<Run>()
            val base = if (ctx.italic) Style.ITALIC else Style.PLAIN
            fun walk(n: Node, style: Style) {
                when (n) {
                    is TextNode -> out += Run(collapse(n.wholeText), style)
                    is Element -> {
                        if (n in noteTargets) return
                        when (n.tagName()) {
                            "br" -> out += Run("\n", style)
                            "em", "i", "cite", "dfn", "var" ->
                                n.childNodes().forEach { walk(it, if (style == Style.PLAIN) Style.ITALIC else style) }
                            "strong", "b" -> n.childNodes().forEach { walk(it, Style.BOLD) }
                            "code", "kbd", "tt", "samp" -> out += Run(collapse(n.text()), Style.CODE)
                            "img", "svg", "script", "style" -> Unit
                            "a" -> if (isNoteRef(n, docPath)) {
                                val target = targetOf(n, docPath)
                                val markText = n.text().trim().trim('[', ']', '(', ')').ifEmpty { "*" }
                                out += Run("[$markText]", Style.PLAIN)
                                if (target != null) stream += IBlock.Note(markText, noteText(noteContainer(target), n))
                            } else {
                                n.childNodes().forEach { walk(it, style) }
                            }
                            else -> n.childNodes().forEach { walk(it, style) }
                        }
                    }
                }
            }
            nodes.forEach { walk(it, base) }
            return out
        }

        // --- chapters ----------------------------------------------------

        private fun chapters(toc: List<TocEntry>, bookTitle: String): List<ImportedChapter> {
            // Each usable TOC entry is a cut; out-of-order ones are dropped.
            class Cut(val at: Int, val entry: TocEntry?)
            val cuts = ArrayList<Cut>()
            for (t in toc) {
                val at = (t.fragment?.let { anchors["${t.doc}#$it"] }) ?: anchors[t.doc] ?: continue
                if (cuts.isNotEmpty() && at <= cuts.last().at) continue
                cuts += Cut(at, t)
            }
            if (cuts.isEmpty()) {
                // No usable TOC: one chapter per spine document.
                docs.keys.mapNotNull { anchors[it] }.distinct().sorted().forEach { cuts += Cut(it, null) }
            }
            if (cuts.isEmpty() || cuts.first().at > 0) cuts.add(0, Cut(0, null))

            class Piece(val blocks: List<IBlock>, val entry: TocEntry?)
            val pieces = cuts.mapIndexed { i, c ->
                Piece(stream.subList(c.at, cuts.getOrNull(i + 1)?.at ?: stream.size).toList(), c.entry)
            }

            val labelKeys = toc.map { lettersOf(it.label) }.filter { it.isNotEmpty() }.toSet()
            val out = ArrayList<ImportedChapter>()
            val carried = ArrayList<IBlock>()
            for ((i, p) in pieces.withIndex()) {
                // THE BOOK'S OWN CONTENTS PAGE IS LEFT OUT. Its links do not
                // survive import, so it read as a list you could not tap, a
                // chapter of its own, above the app's Contents that does the
                // same job (Gutenberg's Alice, 2026-12-29).
                if (p.entry != null && looksLikeContents(p.blocks, labelKeys)) continue
                val prose = proseChars(p.blocks)
                val last = i == pieces.lastIndex
                // A heading with nothing under it and nothing nested under it
                // in the TOC (Gutenberg's "FOOTNOTES", once its notes moved
                // into their chapters) is dropped, not folded into a stranger.
                if (prose == 0 && p.entry != null && !p.entry.hasChildren) continue
                val fold = !last && (prose == 0 || (p.entry?.hasChildren == true && prose < PARENT_FOLD_CHARS))
                if (fold) {
                    // A part page: its headings open the next chapter, at the top level.
                    p.blocks.forEach { if (it is IBlock.Heading) it.level = 1 }
                    carried += p.blocks
                    continue
                }
                val blocks = carried + p.blocks
                carried.clear()
                if (proseChars(blocks) == 0) continue
                // The TOC's label, but spelled as the chapter's own heading
                // when the two differ only in punctuation and spacing: a nav
                // flattens "I<br/>Федор…" to "I Федор…", the heading keeps "I.".
                val ownHeading = p.blocks.firstNotNullOfOrNull { (it as? IBlock.Heading)?.let { h -> plain(h.runs).trim() } }
                val label = p.entry?.label?.takeIf { it.isNotBlank() }
                val title = (if (label != null && ownHeading != null && lettersOf(label) == lettersOf(ownHeading)) ownHeading else label)
                    ?: blocks.firstNotNullOfOrNull { (it as? IBlock.Heading)?.let { h -> plain(h.runs).trim() } }
                    ?: if (out.isEmpty()) bookTitle else "${out.size + 1}"
                out += ImportedChapter(title, markdown(blocks, carried = blocks.size - p.blocks.size))
            }
            return out
        }

        /**
         * A section that is mostly the book's own chapter titles, one per
         * line: at least [CONTENTS_MIN_TITLES] of them, and most of its lines.
         * A chapter that NAMES other chapters in its prose never qualifies,
         * because its paragraphs are not titles.
         */
        private fun looksLikeContents(blocks: List<IBlock>, labelKeys: Set<String>): Boolean {
            if (labelKeys.isEmpty()) return false
            val lines = blocks.flatMap { b ->
                when (b) {
                    is IBlock.Para -> listOf(plain(b.runs))
                    is IBlock.Item -> listOf(plain(b.runs))
                    is IBlock.Table -> b.rows.map { r -> r.joinToString(" ") { plain(it) } }
                    else -> emptyList()
                }
            }.map { lettersOf(it) }.filter { it.isNotEmpty() }
            val titles = lines.count { it in labelKeys }
            return titles >= CONTENTS_MIN_TITLES && titles * 10 >= lines.size * 6
        }

        private fun proseChars(blocks: List<IBlock>): Int = blocks.sumOf { b ->
            when (b) {
                is IBlock.Para -> plain(b.runs).length
                is IBlock.Item -> plain(b.runs).length
                is IBlock.Table -> b.rows.sumOf { r -> r.sumOf { plain(it).length } }
                else -> 0
            }
        }

        /**
         * Headings: the chapter's own title (its first heading after the
         * [carried] blocks folded in from a part page) is `##`, the part's
         * headings `#`, and every heading inside the chapter `###` — the shape
         * the reader reads as "opens with its title" and the Karamazov spike
         * settled on.
         */
        private fun markdown(blocks: List<IBlock>, carried: Int): String {
            val notes = ArrayList<IBlock.Note>()
            val lines = ArrayList<String>()
            var titleSeen = false
            // Where the chapter's own lines begin: a footnote writes no line,
            // so a block's index is not a line's.
            var ownLines = 0
            for ((i, b) in blocks.withIndex()) {
                if (i == carried) ownLines = lines.size
                when (b) {
                    is IBlock.Heading -> {
                        val level = when {
                            i < carried -> 1
                            !titleSeen && lines.drop(ownLines).none { !it.startsWith("#") } -> 2
                            else -> 3
                        }
                        if (level == 2) titleSeen = true
                        lines += "#".repeat(level) + " " + inlineMd(b.runs)
                    }
                    is IBlock.Para -> lines += guardLineStart(inlineMd(b.runs))
                    is IBlock.Item -> lines += if (b.ordered != null) "${b.ordered}. ${inlineMd(b.runs)}"
                    else "- ${inlineMd(b.runs)}"
                    is IBlock.Rule -> lines += "---"
                    is IBlock.Table -> lines += tableMd(b)
                    is IBlock.Figure -> lines += "```figure src=\"${b.src}\" alt=\"${b.alt.replace('"', '\'')}\"```"
                    is IBlock.Note -> notes += b
                }
            }
            if (notes.isNotEmpty()) {
                lines += "---"
                notes.forEach { lines += guardLineStart(escapeText("[${it.mark}] ${it.text}")) }
            }
            return lines.joinToString("\n\n") + "\n"
        }

        private fun tableMd(t: IBlock.Table): String {
            fun row(cells: List<List<Run>>) =
                "| " + cells.joinToString(" | ") { inlineMd(it).replace("|", "\\|") } + " |"
            return (listOf(row(t.header), "|" + t.header.joinToString("|") { " --- " } + "|") + t.rows.map(::row))
                .joinToString("\n")
        }
    }

    // --- text helpers, shared and tested ------------------------------------

    private val VOID = setOf(
        "area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr",
        // SVG and MathML children are self-closing by nature and harmless open.
        "image", "path", "rect", "circle", "line", "use",
    )

    /**
     * XHTML written self-closing — `<a id="fn-1"/>` — is not self-closing to an
     * HTML parser: the anchor stays open and swallows the paragraph after it
     * (Gutenberg, every footnote). Rewritten as open-and-close first, for
     * every tag that is not void anyway.
     */
    internal fun xhtmlForHtmlParser(s: String): String =
        Regex("<([A-Za-z][\\w:-]*)(\\s[^<>]*?)?/>").replace(s) { m ->
            val tag = m.groupValues[1]
            if (tag.lowercase() in VOID) m.value else "<$tag${m.groupValues[2]}></$tag>"
        }

    private fun collapse(s: String): String = s.replace(Regex("[ \\t\\r\\n\\f]+"), " ")

    private fun plain(runs: List<Run>): String = runs.joinToString("") { it.text }

    private fun joinLines(runs: List<Run>): List<Run> = runs.map { if (it.text == "\n") Run(" ", it.style) else it }

    /**
     * A heading set on two lines — `I<br/>Федор Павлович Карамазов`,
     * `Chapter 1<br/>The Beginning` — reads as two phrases, so on one line it
     * takes a full stop between them: "I. Федор Павлович Карамазов". Not when
     * the first line already ends in punctuation of its own.
     */
    private fun joinHeadingLines(runs: List<Run>): List<Run> {
        val out = ArrayList<Run>()
        for (r in runs) {
            if (r.text != "\n") { out += r; continue }
            val before = out.joinToString("") { it.text }.trimEnd()
            out += Run(if (before.isEmpty() || before.last() in HEADING_STOPS) " " else ". ", r.style)
        }
        return out
    }

    private fun splitOnBreaks(runs: List<Run>): List<List<Run>> {
        val out = ArrayList<List<Run>>()
        var cur = ArrayList<Run>()
        for (r in runs) {
            if (r.text == "\n") { out += cur; cur = ArrayList() } else cur += r
        }
        out += cur
        return out
    }

    private fun trimRuns(runs: List<Run>): List<Run> {
        val list = runs.toMutableList()
        while (list.isNotEmpty() && list.first().text.isBlank()) list.removeAt(0)
        while (list.isNotEmpty() && list.last().text.isBlank()) list.removeAt(list.lastIndex)
        if (list.isEmpty()) return list
        list[0] = Run(list[0].text.trimStart(), list[0].style)
        list[list.lastIndex] = Run(list.last().text.trimEnd(), list.last().style)
        return list
    }

    /**
     * Runs to inline Markdown. Neighbouring runs of one style merge first —
     * `*a**b*` would read as bold — and a styled run keeps its outer spaces
     * OUTSIDE the markers, where they cannot pair with anything.
     */
    private fun inlineMd(runs: List<Run>): String {
        val merged = ArrayList<Run>()
        for (r in trimRuns(runs)) {
            val prev = merged.lastOrNull()
            if (prev != null && prev.style == r.style) merged[merged.lastIndex] = Run(prev.text + r.text, r.style)
            else merged += r
        }
        val sb = StringBuilder()
        for (r in merged) {
            val text = escapeText(r.text)
            if (r.style == Style.PLAIN || text.isBlank()) { sb.append(text); continue }
            val lead = text.takeWhile { it == ' ' }
            val trail = text.takeLastWhile { it == ' ' }
            val core = text.trim()
            val mark = when (r.style) { Style.ITALIC -> "*"; Style.BOLD -> "**"; else -> "`" }
            sb.append(lead).append(mark).append(core).append(mark).append(trail)
        }
        return collapse(sb.toString()).trim()
    }

    /**
     * Prose must never become syntax. The chapter Markdown has no escape
     * character, so the two inline markers are swapped for look-alikes.
     */
    internal fun escapeText(s: String): String = s.replace('*', '\u2217').replace('`', '\u02CB')

    /**
     * A paragraph that would OPEN as syntax — a heading, a list item, a
     * fence, a rule — gets an invisible word joiner in front, which the
     * parser does not trim and the reader does not draw.
     */
    internal fun guardLineStart(line: String): String {
        val t = line.trimStart()
        val risky = t.startsWith("#") || t.startsWith("```") || t.startsWith("- ") ||
            t.startsWith("* ") || Regex("^\\d+\\.\\s").containsMatchIn(t) ||
            Regex("^(-{3,}|\\*{3,}|_{3,})$").matches(t)
        return if (risky) "\u2060" + t else t
    }

    /** `dc:language` to the English name course.json stores; English when absent. */
    internal fun languageName(code: String?): String {
        val tag = code?.trim().orEmpty()
        if (tag.isEmpty()) return "English"
        val name = Locale.forLanguageTag(tag).getDisplayLanguage(Locale.ENGLISH)
        return name.ifBlank { "English" }
    }

    /** An href resolved against the folder of the document it appears in. */
    internal fun resolveHref(baseDir: String, href: String): String {
        val decoded = try {
            URLDecoder.decode(href.replace("+", "%2B"), "UTF-8")
        } catch (e: IllegalArgumentException) {
            href
        }
        val frag = decoded.substringAfter('#', "")
        val path = resolve(baseDir, decoded.substringBefore('#'))
        return if (frag.isEmpty()) path else "$path#$frag"
    }

    private fun resolve(baseDir: String, rel: String): String {
        val parts = ArrayList<String>()
        if (!rel.startsWith("/")) baseDir.split('/').filter { it.isNotEmpty() }.forEach { parts += it }
        for (seg in rel.split('/')) {
            when (seg) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts += seg
            }
        }
        return parts.joinToString("/")
    }
}

/** Ends a heading's first line well enough that a joined second line needs no full stop. */
private const val HEADING_STOPS = ".!?:;…—–-,"

private fun lettersOf(s: String): String = s.filter { it.isLetterOrDigit() }.lowercase()

/** How many chapter titles a list needs before it counts as the book's own contents page. */
private const val CONTENTS_MIN_TITLES = 3
