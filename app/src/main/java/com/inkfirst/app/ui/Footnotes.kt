package com.inkfirst.app.ui

import com.inkfirst.core.Annotation
import com.inkfirst.core.Block
import com.inkfirst.core.plainText

/** The [Annotation.kind] of a footnote mark. Never stored: see [footnoteMarks]. */
const val FOOTNOTE_KIND = "footnote"

private val NOTE_LINE = Regex("""^\[(\d{1,4})]\s+(.+)""", RegexOption.DOT_MATCHES_ALL)
private val NOTE_MARK = Regex("""\[(\d{1,4})]""")

/**
 * The footnote marks of an imported chapter, as annotations the reader can
 * tap — one per note, on the first block that cites it.
 *
 * An imported book carries its notes the way the importer wrote them: "[10]"
 * in the text, and after the chapter's last rule a line "[10] the note". On
 * its own that was a mark nothing answered to and a note thirty pages away
 * (Boox, 2026-12-29). Dressing each mark as an annotation gives it what a
 * reader's own note already has — an underline and a margin glyph that opens
 * it — through the one tap path that works with the pen live, instead of a
 * second one.
 *
 * Built in memory from the chapter, NEVER written to course.json: the note
 * belongs to the book, not to the reader, and it must not turn up in their
 * notes list or count.
 *
 * [blocks] is the reader's own list, so the indices are the reader's.
 */
fun footnoteMarks(blocks: List<Block>, chapterSlug: String): List<Annotation> {
    val rule = blocks.indexOfLast { it is Block.Rule }
    if (rule < 0) return emptyList()
    val notes = LinkedHashMap<String, String>()
    for (b in blocks.subList(rule + 1, blocks.size)) {
        if (b !is Block.Paragraph) continue
        val m = NOTE_LINE.find(b.plainText().trim()) ?: continue
        notes.putIfAbsent(m.groupValues[1], m.groupValues[2].trim())
    }
    if (notes.isEmpty()) return emptyList()
    val out = ArrayList<Annotation>()
    val placed = HashSet<String>()
    for (i in 0 until rule) {
        for (m in NOTE_MARK.findAll(blocks[i].plainText())) {
            val n = m.groupValues[1]
            val note = notes[n] ?: continue
            if (!placed.add(n)) continue
            out += Annotation(
                chapterSlug = chapterSlug,
                blockIndex = i,
                quote = "[$n]",
                note = note,
                created = "",
                kind = FOOTNOTE_KIND,
            )
        }
    }
    return out
}
