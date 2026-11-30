package com.inkfirst.core

/**
 * The subset of Markdown Zhuzha chapters use. See docs/design.md §2 —
 * vanilla Markdown plus the three custom fenced-block kinds (exercise,
 * recap, figure). Kept lean on purpose: no links, block quotes, tables,
 * HR, or nested lists. A `commonmark` swap-in is possible later without
 * touching callers because [Block] stays as the contract.
 */
sealed interface Block {
    /**
     * [coverSrc] is set by the reader, never by the parser: when a chapter
     * opens with its own h1, the chapter cover is attached to that heading so
     * the picture renders *after* the title. Tagging the existing block keeps
     * every annotation and ink anchor at its index, which prepending a block
     * would not.
     */
    data class Heading(
        val level: Int,
        val inlines: List<Inline>,
        val coverSrc: String? = null,
    ) : Block
    data class Paragraph(val inlines: List<Inline>) : Block
    /**
     * [cont] marks a piece carried over a page break by the paginator. The
     * marker column is kept — the text stays in its hanging indent — but the
     * bullet itself is not drawn again, because a repeated "•" reads as a
     * second bullet and a repeated "3." as a second item three. Never set by
     * the parser; a file on disk has no page breaks in it.
     */
    data class BulletItem(val inlines: List<Inline>, val cont: Boolean = false) : Block
    data class OrderedItem(
        val n: Int,
        val inlines: List<Inline>,
        val cont: Boolean = false,
    ) : Block
    /**
     * A thematic break — a line of `---`, `***` or `___`. The chapter model
     * emits these as section separators several times per chapter; before
     * this existed they fell through to [Paragraph] and rendered as a literal
     * "---" on the page.
     */
    data object Rule : Block
    /** `kind` matches the fence info word — "exercise", "recap", "figure", or anything the model emits. */
    data class CustomFence(val kind: String, val params: Map<String, String>, val body: String) : Block
}

sealed interface Inline {
    data class Text(val text: String) : Inline
    data class Bold(val text: String) : Inline
    data class Italic(val text: String) : Inline
    data class Code(val text: String) : Inline
}

/**
 * Parses a chapter Markdown blob into a flat list of blocks. Robust to
 * ragged input: unclosed fences swallow to EOF; missing inline close-markers
 * are treated as literal characters.
 */
fun parseMarkdown(input: String): List<Block> {
    // Book-typography normalization: em-dashes (U+2014) read tightly on narrow
    // e-ink pages when used US-style (word—word). Force a space on each side —
    // matches UK convention and dodges cramped renders. Regular hyphens ("-")
    // used for compound modifiers (brand-new) are untouched.
    val normalized = input.replace(Regex("\\s*—\\s*"), " — ")

    val blocks = mutableListOf<Block>()
    val paragraphBuf = mutableListOf<String>()

    fun flushParagraph() {
        if (paragraphBuf.isNotEmpty()) {
            blocks += Block.Paragraph(parseInlines(paragraphBuf.joinToString(" ")))
            paragraphBuf.clear()
        }
    }

    val lines = normalized.lines()
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()

        when {
            trimmed.isEmpty() -> flushParagraph()

            trimmed.startsWith("```") -> {
                flushParagraph()
                val afterOpen = trimmed.removePrefix("```")
                // Single-line fence: ```kind params...``` — opener and closer
                // on the same line. Common shape emitted by the model for
                // empty-body figure blocks (all content in the alt= param).
                // Without this branch the parser would treat the trailing ```
                // as part of the info string and swallow every following line
                // up to the NEXT ``` — cascading into wrong fence boundaries
                // downstream (was breaking exercise/recap/code on real chapters).
                val closeOnSameLine = afterOpen.indexOf("```")
                if (closeOnSameLine >= 0) {
                    val info = afterOpen.substring(0, closeOnSameLine).trim()
                    val (kind, params) = parseFenceInfo(info)
                    blocks += Block.CustomFence(kind, params, "")
                } else {
                    val (kind, params) = parseFenceInfo(afterOpen.trim())
                    val body = StringBuilder()
                    i++
                    while (i < lines.size && !lines[i].trim().startsWith("```")) {
                        if (body.isNotEmpty()) body.append('\n')
                        body.append(lines[i])
                        i++
                    }
                    blocks += Block.CustomFence(kind, params, body.toString())
                    // fall through to the i++ below to skip the closing ``` (if any)
                }
            }

            trimmed.startsWith("#") -> {
                flushParagraph()
                val level = trimmed.takeWhile { it == '#' }.length.coerceAtMost(6)
                blocks += Block.Heading(level, parseInlines(trimmed.drop(level).trim()))
            }

            // Must precede the bullet branch only in spirit — "---" has no
            // space after the dash so it never matches "- " — but keeping it
            // above keeps the reading order obvious.
            THEMATIC_BREAK.matches(trimmed) -> {
                flushParagraph()
                blocks += Block.Rule
            }

            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                flushParagraph()
                blocks += Block.BulletItem(parseInlines(trimmed.drop(2)))
            }

            ORDERED_LIST.matches(trimmed) -> {
                flushParagraph()
                val m = ORDERED_LIST.matchEntire(trimmed)!!
                blocks += Block.OrderedItem(m.groupValues[1].toInt(), parseInlines(m.groupValues[2]))
            }

            else -> paragraphBuf += trimmed
        }
        i++
    }
    flushParagraph()
    return blocks
}

private val ORDERED_LIST = Regex("""^(\d+)\.\s+(.*)$""")

private val THEMATIC_BREAK = Regex("""^(-{3,}|\*{3,}|_{3,})$""")

internal fun parseFenceInfo(info: String): Pair<String, Map<String, String>> {
    if (info.isEmpty()) return "" to emptyMap()
    val sp = info.indexOfAny(charArrayOf(' ', '\t'))
    if (sp == -1) return info to emptyMap()
    val kind = info.substring(0, sp)
    val paramsPart = info.substring(sp + 1)
    val params = mutableMapOf<String, String>()
    Regex("""(\w+)="([^"]*)"""").findAll(paramsPart).forEach { m ->
        params[m.groupValues[1]] = m.groupValues[2]
    }
    return kind to params
}

/**
 * Inline markup within one run of text. Public because fenced-block bodies
 * (exercise, recap) are held as raw strings rather than parsed blocks, and the
 * reader has to parse those spans itself — an exercise says "call
 * `torch.tensor()`" as readily as a paragraph does.
 */
fun parseInlines(text: String): List<Inline> = parseInlineRuns(text).map { it.inline }

/**
 * One inline run and where it came from: [contentStart] is the raw index of
 * its first character of TEXT (after any opening [delimiter]), and
 * [plainStart] is where that text begins in the plain string the reader sets.
 */
private class InlineRun(
    val inline: Inline,
    val delimiter: String,
    val contentStart: Int,
    val plainStart: Int,
) {
    val length get() = inline.plainText().length
}

private fun parseInlineRuns(text: String): List<InlineRun> {
    if (text.isEmpty()) return emptyList()
    val out = mutableListOf<InlineRun>()
    val buf = StringBuilder()
    var bufStart = 0
    var plain = 0
    var i = 0

    fun flushText() {
        if (buf.isNotEmpty()) {
            out += InlineRun(Inline.Text(buf.toString()), "", bufStart, plain)
            plain += buf.length
            buf.clear()
        }
    }
    fun literal(c: Char) {
        if (buf.isEmpty()) bufStart = i
        buf.append(c); i++
    }
    fun run(inline: Inline, delimiter: String, end: Int) {
        flushText()
        out += InlineRun(inline, delimiter, i + delimiter.length, plain)
        plain += inline.plainText().length
        i = end + delimiter.length
    }

    while (i < text.length) {
        val c = text[i]
        when {
            c == '*' && i + 1 < text.length && text[i + 1] == '*' -> {
                val end = text.indexOf("**", startIndex = i + 2)
                if (end == -1) literal(c) else run(Inline.Bold(text.substring(i + 2, end)), "**", end)
            }
            c == '*' -> {
                val end = text.indexOf('*', startIndex = i + 1)
                if (end == -1) literal(c) else run(Inline.Italic(text.substring(i + 1, end)), "*", end)
            }
            c == '`' -> {
                val end = text.indexOf('`', startIndex = i + 1)
                if (end == -1) literal(c) else run(Inline.Code(text.substring(i + 1, end)), "`", end)
            }
            else -> literal(c)
        }
    }
    flushText()
    return out
}

/**
 * Cuts inline Markdown at [plainCut], an offset into the text as the reader
 * SEES it — markup dropped — and returns the two halves as Markdown again,
 * trimmed at the cut.
 *
 * A cut is chosen against a layout of the plain text, and the plain text is
 * shorter than the source by every `**`, `*` and backtick before the cut. A
 * fence split used the layout's offset straight on the source, so a task with
 * `**Issuer**` in it was cut a few characters early and its head was charged
 * the wrong number of lines — the continuation's virtual top off by a line,
 * and the ink drift that fix existed to stop (code review, 2026-11-30).
 *
 * A cut inside emphasis closes it on the head and reopens it on the tail, so
 * neither half shows a stray `**`.
 */
fun splitInlineMarkdownAt(text: String, plainCut: Int): Pair<String, String> {
    val runs = parseInlineRuns(text)
    val run = runs.firstOrNull { plainCut >= it.plainStart && plainCut < it.plainStart + it.length }
        ?: return text.trimEnd() to ""
    val offset = plainCut - run.plainStart
    if (offset == 0) {
        val rawCut = run.contentStart - run.delimiter.length
        return text.substring(0, rawCut).trimEnd() to text.substring(rawCut).trimStart()
    }
    val rawCut = run.contentStart + offset
    val head = text.substring(0, rawCut).trimEnd()
    val tail = text.substring(rawCut).trimStart()
    return (head + run.delimiter) to (run.delimiter + tail)
}

/**
 * The text of a block as a reader sees it, with the markup dropped.
 *
 * Fence bodies count: an exercise or a recap is chapter content, and a recap
 * is often where a concept got its clearest one-line statement.
 *
 * Public and shared rather than copied, because this rule had already been
 * written twice — once for search, once for reporting — and a rule living in
 * two places is the `kebabOf` lesson, which cost two separate fixes for one
 * defect. A reader reporting an offensive passage and a reader searching for
 * it must be looking at the same text.
 */
fun Block.plainText(): String = when (this) {
    is Block.Heading -> inlines.joinToString("") { it.plainText() }
    is Block.Paragraph -> inlines.joinToString("") { it.plainText() }
    is Block.BulletItem -> inlines.joinToString("") { it.plainText() }
    is Block.OrderedItem -> inlines.joinToString("") { it.plainText() }
    is Block.CustomFence -> body
    Block.Rule -> ""
}

/** One inline run's text, whatever emphasis it carried. */
fun Inline.plainText(): String = when (this) {
    is Inline.Text -> text
    is Inline.Bold -> text
    is Inline.Italic -> text
    is Inline.Code -> text
}
