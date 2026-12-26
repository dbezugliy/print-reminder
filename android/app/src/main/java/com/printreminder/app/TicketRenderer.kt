package com.printreminder.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.icu.text.BreakIterator
import com.printreminder.app.core.EscPos
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Draws a ticket exactly like GenerateService in the PC backend. The odd-looking details (whole-pixel
 * letter advances, no kerning) copy how Java lays out text, so tickets wrap and measure the same.
 */
class TicketRenderer private constructor(private val font: Typeface, private val ascentRatio: Float, private val descentRatio: Float) {
    private val width = EscPos.WIDTH
    private val margin = 40

    private fun paint(size: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = font
        textSize = size
        color = Color.BLACK
        hinting = Paint.HINTING_OFF
        isSubpixelText = true
        fontFeatureSettings = "'kern' 0, 'liga' 0, 'clig' 0"
    }

    /** One line of text split into characters, each with a whole-pixel advance. */
    private class Line(val glyphs: List<String>, val advances: List<Int>) {
        val advance = advances.sum()
        fun draw(c: Canvas, x: Float, y: Float, p: Paint) {
            var at = x
            glyphs.forEachIndexed { i, g -> c.drawText(g, at, y, p); at += advances[i] }
        }

        fun inkWidth(p: Paint): Float {
            val all = RectF()
            var at = 0f
            val path = Path()
            val r = RectF()
            glyphs.forEachIndexed { i, g ->
                p.getTextPath(g, 0, g.length, at, 0f, path)
                path.computeBounds(r, true)
                if (!r.isEmpty) all.union(r)
                at += advances[i]
            }
            return all.width()
        }
    }

    private fun line(text: String, p: Paint): Line {
        val g = mutableListOf<String>()
        val it = BreakIterator.getCharacterInstance().apply { setText(text) }
        var start = it.first()
        var end = it.next()
        while (end != BreakIterator.DONE) { g += text.substring(start, end); start = end; end = it.next() }
        // Measured large and scaled down: at small sizes Android reads a width table in the font that Java ignores.
        val ruler = paint(1000f)
        return Line(g, g.map { c -> (ruler.measureText(c) * p.textSize / 1000f).roundToInt() })
    }

    /** Wraps at word boundaries; a word wider than the ticket is split between letters. */
    private fun wrap(text: String, p: Paint, limit: Int): List<Line> = text.split('\n').flatMap { para ->
        val full = line(para, p)
        val breaks = BreakIterator.getLineInstance().apply { setText(para) }
        val lines = mutableListOf<Line>()
        val offsets = full.glyphs.runningFold(0) { a, s -> a + s.length }
        var i = 0
        while (i < full.glyphs.size) {
            var used = 0
            var end = i
            while (end < full.glyphs.size && used + full.advances[end] <= limit) { used += full.advances[end]; end++ }
            if (end < full.glyphs.size) {
                // Spaces may hang past the edge.
                while (end < full.glyphs.size && full.glyphs[end].isBlank()) end++
                if (end < full.glyphs.size && !breaks.isBoundary(offsets[end])) {
                    val b = offsets.indexOf(breaks.preceding(offsets[end]))
                    if (b > i) end = b
                }
                if (end == i) end++
            }
            lines += Line(full.glyphs.subList(i, end), full.advances.subList(i, end))
            i = end
        }
        lines
    }

    fun render(title: String, senderLines: List<String>, priority: Int, printedAt: LocalDateTime = LocalDateTime.now()): Bitmap {
        val size = max(24f, 72f * (1 - title.length / 150f))
        val titlePaint = paint(size)
        val body = if (title.isBlank()) emptyList() else wrap(title.trim(), titlePaint, width - 2 * margin)
        val ascent = size * ascentRatio
        val descent = size * descentRatio

        val estimate = 400 + ceil(body.size * (ascent + descent)).toInt() + senderLines.size * 40
        val bmp = Bitmap.createBitmap(width, estimate, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        var y = 10

        val marks = when (priority) { 1 -> "*"; 2 -> "* *"; 3 -> "* * *"; else -> "" }
        if (marks.isNotEmpty()) {
            y += 30
            val p = paint(30f)
            val l = line(marks, p)
            l.draw(c, ((width - l.advance) / 2).toFloat(), y.toFloat(), p)
        }
        for (l in body) {
            // Whole pixels at each step, as in the backend's int arithmetic.
            y = (y + ascent).toInt()
            l.draw(c, margin + (width - 2 * margin - l.inkWidth(titlePaint)) / 2, y.toFloat(), titlePaint)
            y = (y + descent).toInt()
        }

        val rule = Paint().apply { color = Color.BLACK }
        fun ruler() = c.drawRect(margin - 4f, y - 4f, width - margin + 4f, y + 4f, rule)
        y += 20
        ruler()
        y += 40

        if (senderLines.isNotEmpty()) {
            senderLines.forEachIndexed { i, s ->
                if (i > 0) y += 34
                var p = paint(28f)
                var l = line(s, p)
                // The backend lets long lines run off the paper; shrink those instead.
                if (l.advance > width - 2 * margin) {
                    p = paint(max(16f, 28f * (width - 2 * margin) / l.advance))
                    l = line(s, p)
                }
                l.draw(c, ((width - l.advance) / 2).toFloat(), y.toFloat(), p)
            }
            y += 20
            ruler()
            y += 40
        }

        val p = paint(24f)
        line(printedAt.format(DateTimeFormatter.ofPattern("yyyy-MM-dd")), p).draw(c, margin.toFloat(), y.toFloat(), p)
        val time = line(printedAt.format(DateTimeFormatter.ofPattern("HH:mm")), p)
        time.draw(c, (width - time.advance - margin).toFloat(), y.toFloat(), p)

        return Bitmap.createBitmap(bmp, 0, 0, width, y + 50)
    }

    companion object {
        fun of(c: Context, font: String = Fonts.TICKET): TicketRenderer {
            val face = Fonts.load(c, font)
            // The original font's own metrics (hhea), not the rounded or padded values some Android versions report.
            if (font == Fonts.TICKET) return TicketRenderer(face, 70.344025f / 72f, 16.488007f / 72f)
            val m = Paint().apply { typeface = face; textSize = 1000f }.fontMetrics
            return TicketRenderer(face, -m.ascent / 1000f, m.descent / 1000f)
        }
    }
}

fun Bitmap.toEscPos(): ByteArray {
    val px = IntArray(width * height)
    getPixels(px, 0, width, 0, 0, width, height)
    return EscPos.encode(px, height)
}
