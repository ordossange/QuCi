package com.arslan.textgrab

import android.graphics.Bitmap
import android.graphics.RectF

// Shared BigBang text helpers: paragraph grouping (used by both the capture
// service and the preview overlay) and the "re-run OCR" path used from
// BigBangActivity — the full ML Kit auto-detect + Paddle script refinement
// pipeline (Japanese/Korean/Cyrillic etc.) on the existing screenshot.
object BigBangOcr {

    class Paragraph(
        val box: RectF,
        val text: String,
        val ranges: List<IntRange>,
        val boxes: List<RectF>,
    )

    // Merge text fragments into visual paragraphs, keeping source order. Fragments on
    // the same line are joined inline; lines close below each other form one paragraph.
    // Tall fragments (a whole comment in one node) are subdivided into visual lines
    // using OCR line geometry, so a tap maps to the line the finger actually pressed.
    fun groupParagraphs(
        entries: List<Pair<RectF, String>>,
        ocrLineBoxes: List<RectF>,
    ): List<Paragraph> {
        val boxes = ArrayList<RectF>()
        val texts = ArrayList<StringBuilder>()
        val ranges = ArrayList<MutableList<IntRange>>()
        val entryBoxes = ArrayList<MutableList<RectF>>()
        entries.forEach { (box, text) ->
            val previous = boxes.lastOrNull()
            val merge = previous != null && belongsToParagraph(previous, box)
            if (previous != null && merge) {
                if (isSameLine(previous, box)) {
                    val needSpace = texts.last().lastOrNull()?.isAsciiWord() == true &&
                        text.firstOrNull()?.isAsciiWord() == true
                    if (needSpace) texts.last().append(' ')
                } else {
                    texts.last().append('\n')
                }
                previous.union(box)
                val start = texts.last().length
                texts.last().append(text)
                ranges.last().add(start until texts.last().length)
                entryBoxes.last().add(box)
            } else {
                boxes.add(RectF(box))
                texts.add(StringBuilder(text))
                ranges.add(mutableListOf(0 until text.length))
                entryBoxes.add(mutableListOf(box))
            }
        }
        val paragraphs = ArrayList<Paragraph>(boxes.size)
        boxes.indices.forEach { i ->
            val fragmentBoxes = ArrayList<RectF>()
            val fragmentRanges = ArrayList<IntRange>()
            entryBoxes[i].forEachIndexed { j, entryBox ->
                val entryRange = ranges[i][j]
                val entryText = texts[i].substring(entryRange)
                val lineCount = ocrLineBoxes.count { line ->
                    line.centerY() >= entryBox.top && line.centerY() <= entryBox.bottom &&
                        minOf(line.right, entryBox.right) -
                            maxOf(line.left, entryBox.left) > 0f
                }.coerceAtLeast(1)
                val bandBoxes = bandBoxes(entryBox, lineCount)
                val bandRanges = bandCharRanges(entryText, lineCount)
                bandBoxes.forEachIndexed { b, bandBox ->
                    val sub = bandRanges.getOrNull(b) ?: return@forEachIndexed
                    if (sub.isEmpty()) return@forEachIndexed
                    fragmentBoxes.add(bandBox)
                    fragmentRanges.add((entryRange.first + sub.first)..(entryRange.first + sub.last))
                }
            }
            val text = texts[i].toString()
            if (text.isNotBlank() && fragmentBoxes.isNotEmpty()) {
                paragraphs.add(Paragraph(boxes[i], text, fragmentRanges, fragmentBoxes))
            }
        }
        return paragraphs
    }

    // Blocking; call from a background dispatcher. Returns paragraph texts, or null
    // when nothing readable was found.
    suspend fun rerun(bitmap: Bitmap): List<String>? {
        val read = OcrEngine.read(bitmap)
        val refined = OcrEngine.refine(bitmap, read)
        val result = refined ?: read.result
        val entries = result.lineBoxes.indices.mapNotNull { i ->
            val text = result.lineTexts.getOrElse(i) { "" }.trim()
            if (text.isBlank()) null else result.lineBoxes[i] to text
        }.sortedBy { it.first.top }
        if (entries.isEmpty()) return null
        return groupParagraphs(entries, emptyList()).map { it.text }
    }

    private fun bandBoxes(box: RectF, count: Int): List<RectF> {
        if (count <= 1) return listOf(box)
        val step = box.height() / count
        return (0 until count).map { i ->
            RectF(box.left, box.top + i * step, box.right, box.top + (i + 1) * step)
        }
    }

    // Char ranges of visual text lines inside one fragment, assuming uniform glyph
    // width (CJK chars count double compared to ASCII).
    private fun bandCharRanges(text: String, count: Int): List<IntRange> {
        if (count <= 1) return listOf(text.indices)
        val units = FloatArray(text.length) { if (isWide(text[it])) 1f else 0.5f }
        val total = units.sum()
        if (total <= 0f) return listOf(text.indices)
        val perBand = total / count
        val result = ArrayList<IntRange>(count)
        var acc = 0f
        var band = 0
        var start = 0
        for (i in text.indices) {
            if (band < count - 1 && acc >= (band + 1) * perBand) {
                result.add(start until i)
                start = i
                band++
            }
            acc += units[i]
        }
        result.add(start until text.length)
        while (result.size < count) result.add(IntRange.EMPTY)
        return result
    }

    private fun isWide(c: Char): Boolean = when (c.code) {
        in 0x2E80..0x9FFF, in 0xAC00..0xD7AF, in 0xF900..0xFAFF, in 0xFF00..0xFFEF -> true
        else -> false
    }

    private fun belongsToParagraph(previous: RectF, box: RectF): Boolean {
        return if (isSameLine(previous, box)) {
            val gapX = box.left - previous.right
            val avgHeight = (previous.height() + box.height()) / 2f
            gapX <= avgHeight * 1.5f
        } else {
            val gap = box.top - previous.bottom
            val avgHeight = (previous.height() + box.height()) / 2f
            val hOverlap = minOf(previous.right, box.right) - maxOf(previous.left, box.left)
            gap <= avgHeight * 0.9f && hOverlap > 0f
        }
    }

    private fun isSameLine(a: RectF, b: RectF): Boolean {
        val overlap = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        return overlap > 0f && overlap > 0.5f * minOf(a.height(), b.height())
    }

    private fun Char.isAsciiWord(): Boolean = isLetterOrDigit() && code < 128
}
