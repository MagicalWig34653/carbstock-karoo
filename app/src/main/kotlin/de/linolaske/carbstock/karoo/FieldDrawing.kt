package de.linolaske.carbstock.karoo

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import carbstock.core.Field
import carbstock.core.FieldContent
import carbstock.core.FieldState
import carbstock.core.Pic
import carbstock.core.Shape
import kotlin.math.min

/** The share of a large field's height that its two buttons take; the clickable layer in field.xml uses the same. */
const val BUTTON_SHARE = 0.28f

/** Something drawn, for the tests: nothing may leave the field or run into something else. */
data class Part(val what: String, val box: RectF, val textPx: Float? = null)

class Drawing(val bitmap: Bitmap, val parts: List<Part>)

/** Does a field of this size carry buttons? Only the large one. */
fun isLarge(width: Int, height: Int) = width >= WIDE_FROM && height >= TALL_FROM

private const val WIDE_FROM = 340
private const val TALL_FROM = 260
/** Smaller text cannot be read on the move. */
private const val MIN_TEXT_PX = 17.5f
private const val YELLOW = 0xffffd21f.toInt()
private const val ON_YELLOW = 0xff15151a.toInt()

fun drawField(context: Context, content: FieldContent, width: Int, height: Int): Drawing {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    return Painter(Canvas(bitmap), width, height, night, content).let { it.draw(); Drawing(bitmap, it.parts) }
}

/** Draws in the units of the approved sketch: a small field is 110 × 84 of them, scaled to what the Karoo gives. */
private class Painter(private val canvas: Canvas, width: Int, height: Int, night: Boolean, private val c: FieldContent) {
    private val wide = width >= WIDE_FROM
    private val tall = height >= TALL_FROM
    private val scale = min(width / if (wide) 222f else 110f, height / if (tall) 168f else 84f)
    private val w = width / scale
    private val h = height / scale
    private val due = c.state == FieldState.DUE
    private val background = if (due) YELLOW else if (night) 0xff000000.toInt() else 0xffffffff.toInt()
    private val ink = if (due) ON_YELLOW else if (night) 0xffffffff.toInt() else ON_YELLOW
    private val muted = if (due) ON_YELLOW else if (night) 0xffc3cad3.toInt() else 0xff474d57.toInt()
    private val track = if (night) 0xff39424c.toInt() else 0xffd8dce2.toInt()
    private val bar = if (night) YELLOW else 0xffd99b00.toInt()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val parts = mutableListOf<Part>()

    private val pad = 6f

    fun draw() {
        canvas.drawColor(background)
        canvas.scale(scale, scale)
        var top = pad
        if (c.paused) {
            text("Pause", w - pad, top + 9, 10f, muted, right = true, bold = true)
            top += 12
        }
        when (c.state) {
            FieldState.MESSAGE -> message(top)
            FieldState.AMOUNT -> amount(top)
            FieldState.LIST -> list(top)
            else -> item(top)
        }
    }

    // --- primitives; all coordinates in sketch units

    private fun note(what: String, box: RectF, textSize: Float? = null) {
        parts += Part(what, RectF(box.left * scale, box.top * scale, box.right * scale, box.bottom * scale), textSize?.times(scale))
    }

    private fun style(size: Float, color: Int, bold: Boolean) {
        paint.style = Paint.Style.FILL
        paint.textSize = size
        paint.color = color
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
        paint.textAlign = Paint.Align.LEFT
    }

    private fun widthOf(value: String, size: Float, bold: Boolean): Float {
        style(size, ink, bold)
        return paint.measureText(value)
    }

    /** The size at which [value] fits into [max]: shrinking first, but never below what can be read on the move. */
    private fun fitting(value: String, size: Float, max: Float, bold: Boolean): Pair<String, Float> {
        val least = MIN_TEXT_PX / scale
        val start = maxOf(size, least)
        val wanted = widthOf(value, start, bold)
        if (wanted <= max) return value to start
        val smaller = (start * max / wanted).coerceAtLeast(least)
        var shown = value
        while (widthOf(shown, smaller, bold) > max && shown.length > 2) shown = shown.dropLast(2).trimEnd() + "…"
        return shown to smaller
    }

    /** [y] is the baseline. Returns the width used. */
    private fun text(value: String, x: Float, y: Float, size: Float, color: Int = ink, bold: Boolean = false,
                     max: Float = w - 2 * pad, right: Boolean = false, center: Boolean = false): Float {
        if (value.isEmpty()) return 0f
        val (shown, fitted) = fitting(value, size, max, bold)
        style(fitted, color, bold)
        val width = paint.measureText(shown)
        val left = if (right) x - width else if (center) x - width / 2 else x
        canvas.drawText(shown, left, y, paint)
        // digits and capitals reach from the baseline to about three quarters of the size, some letters a little below
        val below = if (shown.any { it in "gjpqy·" }) 0.2f else 0.02f
        note(shown, RectF(left, y - fitted * 0.76f, left + width, y + fitted * below), fitted)
        return width
    }

    private fun rect(box: RectF, color: Int, radius: Float = 0f) {
        paint.style = Paint.Style.FILL
        paint.color = color
        canvas.drawRoundRect(box, radius, radius, paint)
    }

    // --- layouts

    private fun message(top: Float) {
        val lines = wrap(c.title, 17f, true) + wrap(c.subtitle, 12f, false)
        val titleLines = wrap(c.title, 17f, true).size
        val showPic = c.pic != null && tall
        val block = lines.indices.sumOf { if (it < titleLines) 20.0 else 15.0 }.toFloat() + if (showPic) 70 else 0
        var y = top + (h - top - pad - block) / 2
        if (showPic) {
            pic(c.pic!!, RectF(w / 2 - 15, y, w / 2 + 15, y + 62))
            y += 70
        }
        lines.forEachIndexed { i, line ->
            val title = i < titleLines
            y += if (title) 20 else 15
            text(line, w / 2, y - 4, if (title) 17f else 12f, if (title) ink else muted, bold = title, center = true)
        }
    }

    private fun wrap(value: String, size: Float, bold: Boolean): List<String> {
        val lines = mutableListOf<String>()
        for (word in value.split(' ')) {
            val joined = lines.lastOrNull()?.let { "$it $word" }
            if (joined != null && widthOf(joined, size, bold) <= w - 2 * pad) lines[lines.lastIndex] = joined else lines += word
        }
        return lines
    }

    /** "Als Nächstes", "Nur Essen", "Nur Trinken": sign, time, and with room the name. Small shows sign and minutes only. */
    private fun item(top: Float) {
        val large = wide && tall && c.confirm != null
        val bottom = if (large) h * (1 - BUTTON_SHARE) else h - pad
        val area = RectF(pad, top, w - pad, bottom)
        val numberSize = if (c.value == "Jetzt") 24f else if (c.unit == "km") 28f else 34f
        val number = maxOf(widthOf(c.value, numberSize, true), widthOf(c.unit, 14f, true))
        val block = numberSize * 0.76f + if (c.unit.isEmpty()) 0f else 17f
        fun numberAt(x: Float, y: Float) {
            text(c.value, x, y + numberSize * 0.76f, numberSize, bold = true, max = w - 2 * pad, center = true)
            if (c.unit.isNotEmpty()) text(c.unit, x, y + block - 3, 14f, bold = true, center = true)
        }
        val height = area.height()
        if (!wide && tall) {
            val picHeight = min(height - block - 10, 92f)
            val start = area.top + (height - picHeight - 8 - block) / 2
            pic(c.pic!!, RectF(w / 2 - picHeight * 0.24f, start, w / 2 + picHeight * 0.24f, start + picHeight))
            numberAt(w / 2, start + picHeight + 8)
            return
        }
        val picHeight = min(height - 4, if (tall) 84f else 62f)
        val picWidth = picHeight * 0.48f
        val detailed = wide && c.title.isNotEmpty()
        val gap = 9f
        var x = if (detailed) area.left + 4 else (w - picWidth - gap - number) / 2
        pic(c.pic!!, RectF(x, area.centerY() - picHeight / 2, x + picWidth, area.centerY() + picHeight / 2))
        x += picWidth + gap
        numberAt(x + number / 2, area.centerY() - block / 2)
        if (detailed) {
            x += number + gap
            val max = w - pad - x
            text(c.title, x, area.centerY() - 1, 17f, bold = true, max = max)
            text(c.subtitle, x, area.centerY() + 17, 13f, muted, max = max)
        }
        if (large) buttons()
    }

    private fun buttons() {
        val top = h * (1 - BUTTON_SHARE) + 2
        val half = w / 2
        listOf("Später" to RectF(pad, top, half - 3, h - pad), c.confirm!! to RectF(half + 3, top, w - pad, h - pad))
            .forEachIndexed { i, (label, box) ->
                // on a yellow field the confirming button is the dark one
                rect(box, if (!due) (if (i == 1) YELLOW else track) else if (i == 1) ON_YELLOW else 0x22000000, 7f)
                val color = if (i == 0) ink else if (due) 0xffffffff.toInt() else ON_YELLOW
                text(label, box.centerX(), box.centerY() + 5, 14f, color, bold = true, max = box.width() - 6, center = true)
            }
    }

    private fun amount(top: Float) {
        val label = c.title
        if (wide) {
            val row = top + 26
            val of = widthOf(c.subtitle, 13f, false)
            val value = widthOf(c.value, 28f, true)
            text(label, pad + 2, row, 13f, muted, max = w - 2 * pad - of - value - 14)
            text(c.subtitle, w - pad - 2, row, 13f, muted, right = true)
            text(c.value, w - pad - 7 - of, row, 28f, bold = true, right = true)
            bar(row + 12)
            if (tall && c.perHour != null) {
                text("je Stunde", pad + 2, h - pad - 30, 13f, muted)
                text(c.perHour!!, pad + 2, h - pad - 4, 28f, bold = true)
            }
        } else {
            text(label, pad + 2, top + 10, 12f, muted)
            text(c.value, pad + 2, top + 40, 33f, bold = true)
            text(c.subtitle, pad + 2, top + 57, 12f, muted)
            if (tall) {
                bar(top + 70)
                if (c.perHour != null) {
                    text("je Stunde", pad + 2, h - pad - 28, 12f, muted)
                    text(c.perHour!!, pad + 2, h - pad - 4, 26f, bold = true)
                }
            }
        }
    }

    /** Filled up to what went in; the line is the plan until now. */
    private fun bar(y: Float) {
        val box = RectF(pad + 2, y, w - pad - 2, y + 9)
        rect(box, track, 4f)
        val fill = (c.fill ?: 0.0).coerceIn(0.0, 1.0).toFloat()
        if (fill > 0) rect(RectF(box.left, box.top, box.left + box.width() * fill, box.bottom), bar, 4f)
        c.marker?.let {
            val x = box.left + (box.width() - 2) * it.coerceIn(0.0, 1.0).toFloat()
            rect(RectF(x, box.top - 3, x + 2, box.bottom + 3), ink)
        }
        note("Balken", RectF(box.left, box.top - 3, box.right, box.bottom + 3))
    }

    private fun list(top: Float) {
        val room = h - top - pad
        val rows = c.rows.take((room / 27f).toInt().coerceIn(1, c.rows.size))
        val height = min(room / rows.size, 42f)
        rows.forEachIndexed { i, row ->
            val y = top + i * height
            val now = row.value == "Jetzt"
            if (now) rect(RectF(0f, y, w, y + height), YELLOW)
            val color = if (now) ON_YELLOW else ink
            val picHeight = height - 5
            pic(row.pic, RectF(pad, y + 2.5f, pad + picHeight * 0.55f, y + 2.5f + picHeight))
            val time = text(row.value, w - pad, y + height / 2 + 5.5f, 15f, color, bold = true, right = true)
            val x = pad + picHeight * 0.55f + 9
            val max = w - pad - time - 8 - x
            if (wide || max >= 60) text(row.name, x, y + height / 2 + 5.5f, 15f, color, bold = true, max = max)
        }
    }

    // --- signs, drawn into their box

    private fun pic(p: Pic, box: RectF) {
        val x = box.left
        val y = box.top
        val bw = box.width()
        val bh = box.height()
        fun r(l: Float, t: Float, r: Float, b: Float) = RectF(x + bw * l, y + bh * t, x + bw * r, y + bh * b)
        val color = p.color or 0xff000000.toInt()
        val light = 0xffe4e8ee.toInt()
        val outline = 0xff6d7480.toInt()
        fun body(shape: RectF, fill: Int, radius: Float) {
            rect(shape, fill, radius)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1f
            paint.color = outline
            canvas.drawRoundRect(shape, radius, radius, paint)
        }
        fun drop(cx: Float, cy: Float, size: Float, fill: Int) {
            paint.style = Paint.Style.FILL
            paint.color = fill
            canvas.drawPath(Path().apply {
                moveTo(cx, cy - size)
                cubicTo(cx + size, cy, cx + size * 0.8f, cy + size * 0.8f, cx, cy + size * 0.8f)
                cubicTo(cx - size * 0.8f, cy + size * 0.8f, cx - size, cy, cx, cy - size)
            }, paint)
        }
        when (p.shape) {
            Shape.BOTTLE -> {
                rect(r(0.36f, 0.02f, 0.64f, 0.14f), outline, bw * 0.08f)
                rect(r(0.22f, 0.12f, 0.78f, 0.26f), 0xffc9ced6.toInt(), bw * 0.2f)
                body(r(0.1f, 0.24f, 0.9f, 0.98f), light, bw * 0.16f)
                val level = p.level.coerceIn(0.0, 1.0).toFloat()
                if (level > 0.02f) rect(r(0.13f, 0.96f - 0.7f * level, 0.87f, 0.96f), color, bw * 0.1f)
            }
            Shape.GEL -> {
                body(r(0.3f, 0.03f, 0.7f, 0.18f), color, bw * 0.08f)
                body(r(0.12f, 0.16f, 0.88f, 0.97f), color, bw * 0.14f)
                drop(box.centerX(), y + bh * 0.58f, bw * 0.2f, if (p.color == 0xffffff || p.color == 0xf2f3f5) outline else 0xffffffff.toInt())
            }
            Shape.BAR -> {
                body(r(0.16f, 0.05f, 0.84f, 0.95f), color, bw * 0.08f)
                rect(r(0.24f, 0.09f, 0.76f, 0.24f), 0xff8a5a32.toInt(), bw * 0.06f)
                rect(r(0.16f, 0.5f, 0.84f, 0.62f), light)
            }
            Shape.CAPSULE -> {
                body(r(0.24f, 0.2f, 0.76f, 0.82f), light, bw * 0.26f)
                rect(r(0.27f, 0.22f, 0.73f, 0.5f), 0xffe0663a.toInt(), bw * 0.22f)
            }
            Shape.FOOD -> {
                body(r(0.1f, 0.26f, 0.9f, 0.74f), color, bw * 0.4f)
                rect(r(0.32f, 0.4f, 0.46f, 0.5f), light, bw * 0.07f)
                rect(r(0.56f, 0.52f, 0.7f, 0.62f), light, bw * 0.07f)
            }
            Shape.WATER -> drop(box.centerX(), box.centerY() + bh * 0.06f, min(bw * 0.45f, bh * 0.36f), color)
        }
        if (p.caffeine) bolt(x + bw * 0.62f, y, bw * 0.38f)
        if (p.noElectrolytes) noSalt(x, y + bh - bw * 0.42f, bw * 0.42f)
        note("Zeichen", box)
    }

    /** Lightning: with caffeine. */
    private fun bolt(x: Float, y: Float, s: Float) {
        rect(RectF(x, y, x + s, y + s * 1.2f), ON_YELLOW, s * 0.25f)
        paint.style = Paint.Style.FILL
        paint.color = YELLOW
        canvas.drawPath(Path().apply {
            moveTo(x + s * 0.62f, y + s * 0.1f)
            lineTo(x + s * 0.18f, y + s * 0.68f)
            lineTo(x + s * 0.46f, y + s * 0.68f)
            lineTo(x + s * 0.36f, y + s * 1.1f)
            lineTo(x + s * 0.82f, y + s * 0.5f)
            lineTo(x + s * 0.54f, y + s * 0.5f)
            close()
        }, paint)
    }

    /** A salt shaker struck through: without electrolytes. */
    private fun noSalt(x: Float, y: Float, s: Float) {
        rect(RectF(x, y, x + s, y + s), 0xffffffff.toInt(), s * 0.5f)
        rect(RectF(x + s * 0.34f, y + s * 0.38f, x + s * 0.66f, y + s * 0.82f), ON_YELLOW, s * 0.06f)
        rect(RectF(x + s * 0.38f, y + s * 0.18f, x + s * 0.62f, y + s * 0.34f), ON_YELLOW, s * 0.1f)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = s * 0.12f
        paint.color = 0xffc7361f.toInt()
        canvas.drawLine(x + s * 0.16f, y + s * 0.84f, x + s * 0.84f, y + s * 0.16f, paint)
        canvas.drawCircle(x + s / 2, y + s / 2, s / 2, paint)
    }
}
