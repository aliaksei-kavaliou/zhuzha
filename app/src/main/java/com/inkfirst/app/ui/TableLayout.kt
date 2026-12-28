package com.inkfirst.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkfirst.core.Block
import com.inkfirst.core.Inline
import kotlin.math.ceil
import kotlin.math.roundToInt

/*
 * TABLES — one layout, read by the renderer AND the paginator.
 *
 * Every height on a page is decided here, once, in pixels. The renderer does
 * not let Compose size the rows: it gives each row the exact height this file
 * measured and each column the exact width. That is the standing pagination
 * rule taken one step further than usual — "an estimate that computes
 * independently of its renderer is this file's recurring bug" — by making the
 * renderer not compute at all.
 *
 * Two shapes:
 *
 *  - GRID, when every column can be at least as wide as its longest word.
 *    Columns start at that minimum and share the rest of the measure in
 *    proportion to how much more each would like (the usual auto-table rule).
 *
 *    If they cannot at the cell size, the grid is tried once more at
 *    [TABLE_TIGHT_SCALE] of it — what a printed book does with a wide table
 *    before it gives up on the grid. Four columns of ten-letter words do not
 *    fit a phone at 16sp and do at 14sp (measured on a 411dp phone,
 *    2026-12-28, a mandarin/grapefruit training table).
 *
 *  - STACKED, when they cannot — a narrow phone, a large font, a wide table.
 *    Each row becomes a small entry: the first cell in bold, then one
 *    "Heading: value" line per other column. Nothing is lost and nothing is
 *    set sideways. Rotating the table was considered and rejected: it means
 *    turning the device for one block and back for the next page.
 *
 * Which shape depends on the page width and the type settings only — never
 * on anything the reader is doing — so it obeys "nothing a reader does may
 * repaginate".
 *
 * Horizontal rules only, in Ink: one above, one under the header, one below.
 * E-ink has no grey (no header fill), and the EPUB rule against side borders
 * applies in spirit here too — a book's table is set this way on paper.
 */

/** How cell text is set. A whole style, passed with `style =`, never in parts. */
internal fun tableCellStyle(fontScale: Float, lineSpacing: Float): TextStyle = TextStyle(
    fontFamily = FontFamily.Serif,
    fontSize = 16.sp * fontScale,
    lineHeight = 24.sp * fontScale * lineSpacing,
    // No hyphenation: a column is never narrower than its longest word (see
    // [tableLayout]), so a word never needs breaking, and a hyphen in a
    // narrow column of numbers and labels reads as a minus sign.
    hyphens = Hyphens.None,
)

internal fun tableHeaderStyle(fontScale: Float, lineSpacing: Float): TextStyle =
    tableCellStyle(fontScale, lineSpacing).copy(fontWeight = FontWeight.Bold)

private val TABLE_GUTTER = 12.dp
/** The one smaller size a grid may drop to before the table is stacked instead. */
private const val TABLE_TIGHT_SCALE = 0.875f
private val TABLE_CELL_PAD_V = 6.dp
private val TABLE_RULE = 1.dp
private val TABLE_SPACE_ABOVE = 4.dp
/** Matches ParagraphBlock's bottom padding, so a table sits in prose like a paragraph. */
private val TABLE_SPACE_BELOW = 20.dp
private val TABLE_STACK_GAP = 10.dp

/**
 * A table measured for one page width. All values are whole pixels, and the
 * total is exactly what [TableBlock] draws.
 */
internal data class TableLayout(
    val stacked: Boolean,
    /** What the cell type is scaled by: 1, or [TABLE_TIGHT_SCALE] for a tight grid. */
    val typeScale: Float,
    /** Grid only: each column's width. Empty when [stacked]. */
    val colWidthsPx: List<Int>,
    /** Grid only: columns whose every body cell is a number, set flush right. */
    val numericCols: List<Boolean> = emptyList(),
    /** Grid only: headers that wrap, and so break before their "(" — see [cellText]. */
    val headerBreaks: List<Boolean> = emptyList(),
    val gutterPx: Int,
    /** Grid only: the header row, padding included. Zero when [stacked]. */
    val headerPx: Int,
    /** Each body row, padding included (stacked: the entry and its gap). */
    val rowPx: List<Int>,
    val ruleStrokePx: Int,
    val spaceAbovePx: Int,
    val spaceBelowPx: Int,
    val cellPadPx: Int,
    /** Stacked only: the air above each entry, and under the last one. */
    val stackGapPx: Int,
) {
    /** Everything above the first body row: air, top rule, header, the rule under it. */
    val headPx: Int get() = spaceAbovePx + ruleStrokePx + (if (stacked) 0 else headerPx + ruleStrokePx)

    /** Everything below the last body row: the bottom rule and the air under it. */
    val footPx: Int get() = (if (stacked) stackGapPx else 0) + ruleStrokePx + spaceBelowPx

    /** The whole table. */
    val totalPx: Int get() = headPx + rowPx.sum() + footPx

    /** What one piece draws: the head (repeated on a continuation), its rows, the foot. */
    fun piecePx(table: Block.Table): Int =
        headPx + rowPx.subList(table.from, table.until).sum() + footPx
}

/** The text a stacked entry sets for one row. Shared by measure and render. */
internal fun stackedEntry(table: Block.Table, row: List<List<Inline>>): AnnotatedString =
    buildAnnotatedString {
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
            append(renderInlines(row.firstOrNull().orEmpty()))
        }
        for (c in 1 until row.size) {
            val value = renderInlines(row[c])
            if (value.isEmpty()) continue
            append("\n")
            val label = renderInlines(table.header.getOrNull(c).orEmpty())
            if (label.isNotEmpty()) {
                append(label)
                append(": ")
            }
            append(value)
        }
    }

internal fun tableLayout(
    table: Block.Table,
    widthPx: Int,
    density: Density,
    measurer: TextMeasurer,
    fontScale: Float,
    lineSpacing: Float,
): TableLayout = with(density) {
    // Measured over EVERY row whatever piece asks — see Block.Table. The
    // whole-range copy also makes every piece of one table the same cache key.
    val whole = table.copy(from = 0, until = table.rows.size)
    gridLayout(whole, widthPx, measurer, fontScale, lineSpacing, 1f)
        ?: gridLayout(whole, widthPx, measurer, fontScale, lineSpacing, TABLE_TIGHT_SCALE)
        ?: stackedLayout(whole, widthPx, measurer, fontScale, lineSpacing)
}

private fun Density.stackedLayout(
    table: Block.Table,
    widthPx: Int,
    measurer: TextMeasurer,
    fontScale: Float,
    lineSpacing: Float,
): TableLayout {
    val cellStyle = tableCellStyle(fontScale, lineSpacing)
    val gap = TABLE_STACK_GAP.roundToPx()
    val rows = table.rows.map { row ->
        measurer.measure(
            stackedEntry(table, row), cellStyle, constraints = Constraints(maxWidth = widthPx),
        ).size.height + gap
    }
    return TableLayout(
        stacked = true, typeScale = 1f, colWidthsPx = emptyList(),
        gutterPx = TABLE_GUTTER.roundToPx(), headerPx = 0, rowPx = rows,
        ruleStrokePx = TABLE_RULE.roundToPx().coerceAtLeast(1),
        spaceAbovePx = TABLE_SPACE_ABOVE.roundToPx(), spaceBelowPx = TABLE_SPACE_BELOW.roundToPx(),
        cellPadPx = TABLE_CELL_PAD_V.roundToPx(), stackGapPx = gap,
    )
}

/**
 * THE DATA SIZES THE COLUMNS, NOT THE HEADER. A header is often a whole
 * phrase over a column of one-digit cells — "Label (0 = Mandarin, 1 =
 * Grapefruit)" over 0s and 1s — and sizing by it gave that column the most
 * room and left white beside every 0 while "Fruit A" was squeezed (Boox,
 * 2026-12-28). So:
 *  - when every cell, header included, fits on one line, that is the grid;
 *  - otherwise, when every BODY cell fits ([bodyW], never under its column's
 *    longest word [minW]), each column gets that and the spare is spread
 *    EVENLY: the header wraps inside its column, and no column grows past
 *    its one-line width [fullW];
 *  - otherwise the body itself must wrap, and [shareColumnWidths] decides.
 */
internal fun columnWidths(minW: IntArray, bodyW: IntArray, fullW: IntArray, room: Int): List<Int> {
    val cols = minW.size
    if (fullW.sum() <= room) return fullW.toList()
    val base = IntArray(cols) { maxOf(bodyW[it], minW[it]) }
    if (base.sum() > room) return shareColumnWidths(minW, base, room)
    // Water-filling: equal shares; a column capped at fullW hands its excess on.
    val widths = base.copyOf()
    var spare = room - base.sum()
    while (spare > 0) {
        val open = (0 until cols).filter { widths[it] < fullW[it] }
        if (open.isEmpty()) break
        val share = spare / open.size
        if (share == 0) {
            // Fewer pixels than columns: one each, from the left.
            for (c in open.take(spare)) widths[c]++
            break
        }
        for (c in open) {
            val add = minOf(share, fullW[c] - widths[c])
            widths[c] += add
            spare -= add
        }
    }
    return widths.toList()
}

/** A lone "=" or dash between spaces: the spaces around it must not break. */
private val BOUND_OPERATOR = Regex(" ([=\\-\u2013\u2014]) ")

/**
 * What a grid cell sets: its inlines, with two line-break rules a printed
 * table follows (Boox, 2026-12-28, "Label (0 = Mandarin, 1 = Grapefruit)"):
 *  - a lone "=" or dash never ends a line: "0 = Mandarin" breaks as a unit;
 *  - a wrapping HEADER ([breakBeforeParen]) starts its "(" on a new line, so
 *    "Label" stands alone over "(0 = Mandarin, 1 = Grapefruit)".
 * Every change swaps a space for a character of the same length — a
 * no-break space or a line break — so span offsets still hold. The width,
 * the measured height and the drawn cell all go through here.
 */
internal fun cellText(inlines: List<Inline>, breakBeforeParen: Boolean = false): AnnotatedString {
    val rendered = renderInlines(inlines)
    val chars = rendered.text.toCharArray()
    for (m in BOUND_OPERATOR.findAll(rendered.text)) {
        chars[m.range.first] = '\u00A0'
        chars[m.range.last] = '\u00A0'
    }
    if (breakBeforeParen) {
        val paren = rendered.text.indexOf(" (")
        if (paren > 0) chars[paren] = '\n'
    }
    val text = String(chars)
    if (text == rendered.text) return rendered
    return AnnotatedString(text, rendered.spanStyles, rendered.paragraphStyles)
}

/** A number: digits with an optional sign, separators, decimal point or %. */
private val NUMBER = Regex("^[-+\u2212]?\\d[\\d\\s.,\u00A0\u202F]*%?$")

/**
 * A column of numbers is set flush right, so 85 and 105 line up by digit, as
 * a paper book sets them. Decided from the BODY, since the header is words;
 * an empty cell neither makes nor breaks it, and a column of empties is text.
 * The model's `:---` markers are no help: it writes `:---` everywhere.
 */
internal fun isNumericColumn(cells: List<String>): Boolean {
    val filled = cells.map { it.trim() }.filter { it.isNotEmpty() }
    return filled.isNotEmpty() && filled.all { NUMBER.matches(it) }
}

/**
 * How [room] pixels are shared between columns that need at least [minW]
 * (their longest word) and would like [maxW] (their longest cell on one line).
 * The caller has already checked that the floors fit.
 *
 * A NARROW COLUMN IS SET WHOLE FIRST. Sharing only in proportion to what each
 * column wants starves a short column beside a long one: "Fruit A" next to
 * "Label (0 = Mandarin, 1 = Grapefruit)" got a few pixels over "Fruit" and
 * broke its "A" onto a line of its own (Boox, 2026-12-28), while the long
 * column wraps anyway and hardly noticed the pixels it took. So any column
 * whose whole width fits in an equal share of what is left gets it outright,
 * repeated until none does — and only then is the rest shared by want, over
 * the floors. A column is only granted its whole width if the columns still
 * waiting keep their floors.
 */
internal fun shareColumnWidths(minW: IntArray, maxW: IntArray, room: Int): List<Int> {
    val cols = minW.size
    if (maxW.sum() <= room) return maxW.toList()
    val widths = minW.copyOf()
    val settled = BooleanArray(cols)
    var left = room
    while (true) {
        val open = (0 until cols).filter { !settled[it] }
        if (open.isEmpty()) return widths.toList()
        val fair = left / open.size
        val narrow = open.filter { maxW[it] <= fair }
        val restFloors = open.filterNot { it in narrow }.sumOf { minW[it] }
        if (narrow.isEmpty() || left - narrow.sumOf { maxW[it] } < restFloors) break
        for (c in narrow) {
            widths[c] = maxW[c]
            settled[c] = true
            left -= maxW[c]
        }
    }
    // Every open column gets its floor; what is left is shared out by how much
    // MORE each would like. Integer division, so the sum never exceeds the room.
    val open = (0 until cols).filter { !settled[it] }
    val spare = left - open.sumOf { minW[it] }
    val totalWant = open.sumOf { maxW[it] - minW[it] }.coerceAtLeast(1)
    for (c in open) {
        widths[c] = minW[c] + (spare.toLong() * (maxW[c] - minW[c]) / totalWant).toInt()
    }
    return widths.toList()
}

/** The grid at [typeScale] of the cell size, or null when its columns cannot fit. */
private fun Density.gridLayout(
    table: Block.Table,
    widthPx: Int,
    measurer: TextMeasurer,
    fontScale: Float,
    lineSpacing: Float,
    typeScale: Float,
): TableLayout? {
    val cellStyle = tableCellStyle(fontScale * typeScale, lineSpacing)
    val headStyle = tableHeaderStyle(fontScale * typeScale, lineSpacing)
    val gutter = TABLE_GUTTER.roundToPx()
    val pad = TABLE_CELL_PAD_V.roundToPx()
    val rule = TABLE_RULE.roundToPx().coerceAtLeast(1)
    val above = TABLE_SPACE_ABOVE.roundToPx()
    val below = TABLE_SPACE_BELOW.roundToPx()
    val cols = table.header.size

    fun widest(text: AnnotatedString, style: TextStyle): Int =
        ceil(measurer.measure(text, style, softWrap = false).size.width.toFloat()).toInt()

    // A column's floor is its longest word, measured WITH its spans — a bold
    // word is wider than the same word plain.
    fun longestWord(text: AnnotatedString, style: TextStyle): Int {
        var best = 0
        Regex("\\S+").findAll(text.text).forEach { m ->
            best = maxOf(best, widest(text.subSequence(m.range.first, m.range.last + 1), style))
        }
        return best
    }

    val allRows: List<Pair<List<List<Inline>>, TextStyle>> =
        listOf(table.header to headStyle) + table.rows.map { it to cellStyle }
    val minW = IntArray(cols)
    val maxW = IntArray(cols)
    val bodyW = IntArray(cols)
    val headW = IntArray(cols)
    for ((i, rowAndStyle) in allRows.withIndex()) {
        val (row, style) = rowAndStyle
        for (c in 0 until cols) {
            val text = cellText(row.getOrElse(c) { emptyList() })
            if (text.isEmpty()) continue
            val whole = widest(text, style)
            if (i == 0) headW[c] = whole
            minW[c] = maxOf(minW[c], longestWord(text, style))
            maxW[c] = maxOf(maxW[c], whole)
            if (i > 0) bodyW[c] = maxOf(bodyW[c], whole) // i == 0 is the header
        }
    }
    val gutters = gutter * (cols - 1).coerceAtLeast(0)
    val fitsAsGrid = cols > 0 && minW.sum() + gutters <= widthPx

    if (!fitsAsGrid) return null

    val widths = columnWidths(minW, bodyW, maxW, widthPx - gutters)

    // A header too wide for its column will wrap; it then breaks before its "(".
    val headerBreaks = List(cols) { c -> headW[c] > widths[c] }

    fun rowHeight(row: List<List<Inline>>, style: TextStyle, header: Boolean = false): Int {
        var h = 0
        for (c in 0 until cols) {
            val text = cellText(row.getOrElse(c) { emptyList() }, header && headerBreaks[c])
            val measured = measurer.measure(
                text, style, constraints = Constraints(maxWidth = widths[c].coerceAtLeast(1)),
            ).size.height
            h = maxOf(h, measured)
        }
        return h + 2 * pad
    }

    return TableLayout(
        stacked = false,
        typeScale = typeScale,
        colWidthsPx = widths,
        numericCols = List(cols) { c ->
            isNumericColumn(table.rows.map { renderInlines(it.getOrElse(c) { emptyList() }).text })
        },
        gutterPx = gutter,
        headerBreaks = headerBreaks,
        headerPx = rowHeight(table.header, headStyle, header = true),
        rowPx = table.rows.map { rowHeight(it, cellStyle) },
        ruleStrokePx = rule,
        spaceAbovePx = above,
        spaceBelowPx = below,
        cellPadPx = pad,
        stackGapPx = 0,
    )
}

/**
 * What a heading above a table needs beside it to not be orphaned: the
 * table's head and its first two rows — the same "two lines under a heading"
 * a paragraph is held to, in rows.
 */
internal fun tableKeepWithHeadingPx(table: Block.Table, layout: TableLayout): Int =
    layout.headPx +
        layout.rowPx.subList(table.from, table.until).take(minRowsPerPiece(layout)).sum() +
        layout.footPx

/** A piece of a split GRID never holds fewer body rows than this. */
internal const val MIN_TABLE_ROWS = 2

/**
 * A stacked entry is already several lines — a name and a line per column —
 * so one of them carries a page the way [MIN_TABLE_ROWS] grid rows do.
 * Holding stacked tables to two moved a three-entry table whole and left half
 * a phone page white (emulator, 2026-12-28).
 */
private fun minRowsPerPiece(layout: TableLayout): Int = if (layout.stacked) 1 else MIN_TABLE_ROWS

/**
 * Cuts a table between rows so its head fits [remainingPx]. Both pieces keep
 * the header (a continuation repeats it) and both keep at least
 * [minRowsPerPiece] body rows, or this refuses and the table moves whole.
 *
 * The third value is what the head SHOWED of the table's body — the rows
 * only, not the header it repeats. A stroke is stored in the whole table's
 * frame, and in that frame row k begins after every row before it; on the
 * continuation it begins straight under the repeated header. So the shift
 * between the two frames is the rows already shown and nothing else.
 */
internal fun splitTable(
    table: Block.Table,
    remainingPx: Int,
    layout: TableLayout,
): Triple<Block.Table, Block.Table, Int>? {
    // This piece's rows only — a continuation is cut again from where it starts.
    val rows = layout.rowPx.subList(table.from, table.until)
    val min = minRowsPerPiece(layout)
    if (rows.size < 2 * min) return null
    var used = layout.headPx + layout.footPx
    var k = 0
    while (k < rows.size && used + rows[k] <= remainingPx) {
        used += rows[k]
        k++
    }
    k = minOf(k, rows.size - min)
    if (k < min) return null
    val cut = table.from + k
    return Triple(
        table.copy(until = cut),
        table.copy(from = cut),
        rows.take(k).sum(),
    )
}

/**
 * Draws a table at exactly the sizes [tableLayout] measured. Width comes from
 * the constraints, which is the same content width the paginator is handed.
 */
@Composable
internal fun TableBlock(table: Block.Table, fontScale: Float, lineSpacing: Float) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val widthPx = constraints.maxWidth
        val whole = remember(table) { table.copy(from = 0, until = table.rows.size) }
        val layout = remember(whole, widthPx, fontScale, lineSpacing, density) {
            tableLayout(table, widthPx, density, measurer, fontScale, lineSpacing)
        }
        val cellStyle = tableCellStyle(fontScale * layout.typeScale, lineSpacing)
        val headStyle = tableHeaderStyle(fontScale * layout.typeScale, lineSpacing)
        with(density) {
            @Composable
            fun Rule() = Box(
                Modifier.fillMaxWidth().height(layout.ruleStrokePx.toDp()).background(Ink),
            )

            @Composable
            fun GridRow(row: List<List<Inline>>, heightPx: Int, style: TextStyle, header: Boolean = false) {
                Row(Modifier.height(heightPx.toDp())) {
                    layout.colWidthsPx.forEachIndexed { c, w ->
                        if (c > 0) Spacer(Modifier.width(layout.gutterPx.toDp()))
                        // Alignment moves glyphs along a line and never
                        // changes where it breaks, so the measured heights hold.
                        val numeric = layout.numericCols.getOrElse(c) { false }
                        Text(
                            text = cellText(
                                row.getOrElse(c) { emptyList() },
                                header && layout.headerBreaks.getOrElse(c) { false },
                            ),
                            style = if (numeric) style.copy(textAlign = TextAlign.End) else style,
                            color = Ink,
                            modifier = Modifier
                                .width(w.toDp())
                                .padding(vertical = layout.cellPadPx.toDp()),
                        )
                    }
                }
            }

            Column(Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(layout.spaceAbovePx.toDp()))
                Rule()
                if (layout.stacked) {
                    for (r in table.from until table.until) {
                        val row = table.rows[r]
                        Box(Modifier.height(layout.rowPx[r].toDp())) {
                            Text(
                                text = stackedEntry(table, row),
                                style = cellStyle,
                                color = Ink,
                                // The entry's gap sits ABOVE its text, so the
                                // first entry clears the top rule; the row's
                                // height is text + gap, as measured.
                                modifier = Modifier.fillMaxWidth().padding(top = layout.stackGapPx.toDp()),
                            )
                        }
                    }
                    Spacer(Modifier.height(layout.stackGapPx.toDp()))
                } else {
                    GridRow(table.header, layout.headerPx, headStyle, header = true)
                    Rule()
                    for (r in table.from until table.until) GridRow(table.rows[r], layout.rowPx[r], cellStyle)
                }
                Rule()
                Spacer(Modifier.height(layout.spaceBelowPx.toDp()))
            }
        }
    }
}

