package com.inkfirst.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MarkdownTest {

    @Test
    fun `plain paragraph parses as a single Paragraph block`() {
        val blocks = parseMarkdown("Hello world.")
        assertEquals(1, blocks.size)
        val p = blocks.single() as Block.Paragraph
        assertEquals(listOf(Inline.Text("Hello world.")), p.inlines)
    }

    @Test
    fun `blank line splits paragraphs`() {
        val md = """
            First paragraph.

            Second paragraph.
        """.trimIndent()
        val blocks = parseMarkdown(md)
        assertEquals(2, blocks.size)
        assertTrue(blocks.all { it is Block.Paragraph })
    }

    @Test
    fun `multi-line paragraph joins with spaces`() {
        val md = "One line\nSecond line\nThird line."
        val p = parseMarkdown(md).single() as Block.Paragraph
        assertEquals("One line Second line Third line.", (p.inlines.single() as Inline.Text).text)
    }

    @Test
    fun `heading levels are captured`() {
        val md = "# H1\n\n## H2\n\n### H3"
        val blocks = parseMarkdown(md)
        assertEquals(3, blocks.size)
        assertEquals(1, (blocks[0] as Block.Heading).level)
        assertEquals(2, (blocks[1] as Block.Heading).level)
        assertEquals(3, (blocks[2] as Block.Heading).level)
    }

    @Test
    fun `bullet and ordered lists produce list items`() {
        val md = """
            - first bullet
            - second bullet
            1. first ordered
            2. second ordered
        """.trimIndent()
        val blocks = parseMarkdown(md)
        assertEquals(4, blocks.size)
        assertTrue(blocks[0] is Block.BulletItem)
        assertTrue(blocks[1] is Block.BulletItem)
        assertEquals(1, (blocks[2] as Block.OrderedItem).n)
        assertEquals(2, (blocks[3] as Block.OrderedItem).n)
    }

    @Test
    fun `inline bold, italic, and code parse into typed segments`() {
        val md = "This is **bold** and *italic* and `code`."
        val p = parseMarkdown(md).single() as Block.Paragraph
        val kinds = p.inlines.map { it::class.simpleName }
        assertEquals(listOf("Text", "Bold", "Text", "Italic", "Text", "Code", "Text"), kinds)
        assertEquals("bold", (p.inlines[1] as Inline.Bold).text)
        assertEquals("italic", (p.inlines[3] as Inline.Italic).text)
        assertEquals("code", (p.inlines[5] as Inline.Code).text)
    }

    @Test
    fun `unclosed inline marker is treated as a literal`() {
        val md = "This has an *unclosed italic."
        val p = parseMarkdown(md).single() as Block.Paragraph
        // No Italic emitted; the * survives as text.
        assertTrue(p.inlines.none { it is Inline.Italic })
    }

    @Test
    fun `custom fence with no params captures kind and raw body`() {
        val md = """
            ```exercise
            What is 2+2?
            answer: 4
            ```
        """.trimIndent()
        val f = parseMarkdown(md).single() as Block.CustomFence
        assertEquals("exercise", f.kind)
        assertTrue(f.params.isEmpty())
        assertTrue(f.body.contains("What is 2+2?"))
        assertTrue(f.body.contains("answer: 4"))
    }

    @Test
    fun `figure fence extracts alt param`() {
        val md = """
            ```figure alt="A diagram of the loop"
            ```
        """.trimIndent()
        val f = parseMarkdown(md).single() as Block.CustomFence
        assertEquals("figure", f.kind)
        assertEquals("A diagram of the loop", f.params["alt"])
    }

    @Test
    fun `single-line fence with same-line closer parses as empty-body`() {
        // The model routinely emits figure blocks on one line — the whole
        // opening backticks, kind, params, AND closing backticks together.
        // Without dedicated handling the trailing ``` gets swallowed into the
        // info string and the parser looks for a closer on subsequent lines.
        val md = """```figure alt="A diagram"```"""
        val f = parseMarkdown(md).single() as Block.CustomFence
        assertEquals("figure", f.kind)
        assertEquals("A diagram", f.params["alt"])
        assertEquals("", f.body)
    }

    @Test
    fun `single-line figure fence does NOT swallow following blocks`() {
        // Real chapter shape: single-line figure fence, then prose, then a
        // proper multi-line recap fence. Regression fixture — this exact
        // cascade was rendering the recap body as part of the "figure" body
        // and turning downstream fences into an empty CODE box + wrong
        // chapter-summary-inside-a-code-block on the Boox.
        val md = """
            ```figure alt="Diagram"```

            Some prose between the figure and the recap.

            ```recap
            The key point.
            ```
        """.trimIndent()
        val blocks = parseMarkdown(md)
        val fences = blocks.filterIsInstance<Block.CustomFence>()
        assertEquals(2, fences.size)
        assertEquals("figure", fences[0].kind)
        assertEquals("Diagram", fences[0].params["alt"])
        assertEquals("", fences[0].body)
        assertEquals("recap", fences[1].kind)
        assertTrue(fences[1].body.contains("The key point"))
        // Prose paragraph is preserved as its own Paragraph block.
        assertTrue(blocks.any { it is Block.Paragraph })
    }

    @Test
    fun `real chapter fixture with all block types parses without loss`() {
        val md = """
            # Chapter Title

            Welcome to chapter one. This has **bold**, *italic*, and `code`.

            ## A subsection

            Regular paragraph.

            - one bullet
            - two bullets

            ```exercise
            Question here.
            answer: The answer.
            ```

            ```figure alt="Diagram"
            ```

            ```recap
            Key idea recap.
            ```
        """.trimIndent()
        val blocks = parseMarkdown(md)
        val counts = blocks.groupingBy { it::class.simpleName }.eachCount()
        assertEquals(1, counts["Heading"]?.let { it - 1 } ?: -1, "should have 2 headings")
        assertTrue(counts["Paragraph"]!! >= 2)
        assertEquals(2, counts["BulletItem"])
        assertEquals(3, counts["CustomFence"])
    }
    @Test
    fun `a dashed line is a thematic break, not a paragraph`() {
        // The chapter model emits these as section separators several times
        // per chapter; before Rule existed they rendered as a literal "---".
        val blocks = parseMarkdown("Before.\n\n---\n\nAfter.")
        assertEquals(3, blocks.size)
        assertTrue(blocks[1] is Block.Rule)
    }

    @Test
    fun `asterisk and underscore breaks parse too, but a bullet does not`() {
        assertTrue(parseMarkdown("***").single() is Block.Rule)
        assertTrue(parseMarkdown("___").single() is Block.Rule)
        assertTrue(parseMarkdown("- a list item").single() is Block.BulletItem)
        // Two dashes is not a break — CommonMark wants three.
        assertTrue(parseMarkdown("--").single() is Block.Paragraph)
    }

    // --- cutting a fence body at an offset the READER sees ---------------

    private fun plainOf(md: String) = parseInlines(md).joinToString("") { it.plainText() }

    @Test
    fun `a cut after markup lands where the reader sees it, not markers early`() {
        // Code review, 2026-11-30: a fence split took the layout's offset
        // straight into the Markdown, which is longer by every ** and `.
        val md = "The **Issuer** holds it. The `ISO 8583` code is 05. Then we wait."
        val plain = plainOf(md)
        val cut = plain.indexOf(" Then")
        val (head, tail) = splitInlineMarkdownAt(md, cut)
        assertEquals("The **Issuer** holds it. The `ISO 8583` code is 05.", head)
        assertEquals("Then we wait.", tail)
        assertEquals(plain.substring(0, cut).trimEnd(), plainOf(head))
    }

    @Test
    fun `a cut inside bold closes it on the head and reopens it on the tail`() {
        val md = "It places **an authorization hold on the account** today."
        val cut = plainOf(md).indexOf(" hold")
        val (head, tail) = splitInlineMarkdownAt(md, cut)
        assertEquals("It places **an authorization**", head)
        assertEquals("**hold on the account** today.", tail)
        assertEquals(listOf(Inline.Text("It places "), Inline.Bold("an authorization")), parseInlines(head))
    }

    @Test
    fun `a cut at the start of a run keeps its markers whole`() {
        val md = "First. **Second** part."
        val cut = plainOf(md).indexOf("Second")
        assertEquals("First." to "**Second** part.", splitInlineMarkdownAt(md, cut))
    }

    @Test
    fun `unmatched markers stay literal and still cut in the right place`() {
        val md = "A * lone star. And `more"
        val cut = plainOf(md).indexOf(" And")
        assertEquals("A * lone star." to "And `more", splitInlineMarkdownAt(md, cut))
    }

    @Test
    fun `parseInlines is unchanged by the bookkeeping`() {
        assertEquals(
            listOf(
                Inline.Text("a "), Inline.Bold("b"), Inline.Text(" "),
                Inline.Italic("c"), Inline.Text(" "), Inline.Code("d"), Inline.Text(" **e"),
            ),
            parseInlines("a **b** *c* `d` **e"),
        )
    }

    // ---- Tables ----

    private fun cellText(cell: List<Inline>) = cell.joinToString("") { it.plainText() }

    @Test
    fun `a pipe table parses as one Table block`() {
        val md = """
            Before.

            | Fruit | Weight (g) | Diameter (cm) | Label |
            |-------|-----------:|:-------------:|-------|
            | Mandarin | 80 | 6 | mandarin |
            | Grapefruit | 350 | 11 | grapefruit |

            After.
        """.trimIndent()
        val blocks = parseMarkdown(md)
        assertEquals(3, blocks.size)
        val t = blocks[1] as Block.Table
        assertEquals(listOf("Fruit", "Weight (g)", "Diameter (cm)", "Label"), t.header.map(::cellText))
        assertEquals(2, t.rows.size)
        assertEquals(listOf("Grapefruit", "350", "11", "grapefruit"), t.rows[1].map(::cellText))
        assertEquals(false, t.cont)
    }

    @Test
    fun `outer pipes are optional`() {
        val t = parseMarkdown("a | b\n--- | ---\n1 | 2").single() as Block.Table
        assertEquals(listOf("a", "b"), t.header.map(::cellText))
        assertEquals(listOf("1", "2"), t.rows.single().map(::cellText))
    }

    @Test
    fun `cells keep their inline markup`() {
        val t = parseMarkdown("| a | b |\n|---|---|\n| **bold** | `x` |").single() as Block.Table
        assertEquals(listOf(Inline.Bold("bold")), t.rows.single()[0])
        assertEquals(listOf(Inline.Code("x")), t.rows.single()[1])
    }

    @Test
    fun `an escaped pipe or one inside backticks stays in its cell`() {
        val t = parseMarkdown("| cmd | note |\n|---|---|\n| `a | b` | x \\| y |").single() as Block.Table
        assertEquals(listOf("a | b", "x | y"), t.rows.single().map(::cellText))
    }

    @Test
    fun `ragged rows are padded and trimmed to the header`() {
        val t = parseMarkdown("| a | b | c |\n|---|---|---|\n| 1 |\n| 1 | 2 | 3 | 4 |").single() as Block.Table
        assertEquals(listOf("1", "", ""), t.rows[0].map(::cellText))
        assertEquals(listOf("1", "2", "3"), t.rows[1].map(::cellText))
    }

    @Test
    fun `a header with no body rows is still a table`() {
        val t = parseMarkdown("| a | b |\n|---|---|").single() as Block.Table
        assertTrue(t.rows.isEmpty())
    }

    @Test
    fun `without a delimiter row a pipe line is prose`() {
        val blocks = parseMarkdown("| a | b |\n| 1 | 2 |")
        assertTrue(blocks.single() is Block.Paragraph)
    }

    @Test
    fun `a delimiter with the wrong cell count is not a table`() {
        assertTrue(parseMarkdown("| a | b |\n|---|\n| 1 | 2 |").single() is Block.Paragraph)
    }

    /**
     * Stored marks, ink and bookmarks are indexed by block. Before tables were
     * parsed, a table glued to prose was ONE paragraph — so it must stay one,
     * or every index after it moves.
     */
    @Test
    fun `a table glued to prose above stays one paragraph`() {
        val blocks = parseMarkdown("Here is the data:\n| a | b |\n|---|---|\n| 1 | 2 |\n\nNext.")
        assertEquals(2, blocks.size)
        assertTrue(blocks[0] is Block.Paragraph)
    }

    @Test
    fun `a table glued to prose below stays one paragraph`() {
        val blocks = parseMarkdown("| a | b |\n|---|---|\n| 1 | 2 |\nSo the grapefruit is heavier.\n\nNext.")
        assertEquals(2, blocks.size)
        assertTrue(blocks[0] is Block.Paragraph)
    }

    @Test
    fun `a table may be followed directly by a heading or a list`() {
        val blocks = parseMarkdown("| a | b |\n|---|---|\n| 1 | 2 |\n## Next\n- item")
        assertEquals(listOf(Block.Table::class, Block.Heading::class, Block.BulletItem::class), blocks.map { it::class })
    }

    @Test
    fun `a row that would start its own block ends the table`() {
        // The old parser made "- a | b" a bullet; it must stay one, or the
        // blocks after it renumber.
        val blocks = parseMarkdown("| a | b |\n|---|---|\n| 1 | 2 |\n- x | y")
        assertEquals(listOf(Block.Table::class, Block.BulletItem::class), blocks.map { it::class })
    }

    @Test
    fun `table plain text is a row per line and a tab per cell`() {
        val t = parseMarkdown("| a | **b** |\n|---|---|\n| 1 | 2 |").single()
        assertEquals("a\tb\n1\t2", t.plainText())
    }
}
