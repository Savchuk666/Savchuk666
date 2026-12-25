package ua.savchuk.marstek

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private val MEDIUM = Typeface.create("sans-serif-medium", Typeface.BOLD)

/**
 * Animated energy flow: solar on top, AC port left, backup outlet right,
 * CT meter below and the battery ring in the middle.
 */
class FlowView(context: Context, private val p: Palette) : View(context) {
    var soc: Double? = null
    var battery: Double? = null
    var solar: Double? = null
    var ongrid: Double? = null
    var offgrid: Double? = null
    var meter: Double? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = resources.displayMetrics.density

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val width = MeasureSpec.getSize(widthSpec)
        setMeasuredDimension(width, min(width * 1.08f, 440 * d).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val ring = min(width, height) * 0.19f
        val node = 27 * d
        val top = node + 6 * d
        val bottom = height - node - 40 * d
        val side = node + 16 * d

        // Flows run from the source towards the consumer.
        line(canvas, cx, top + node, cx, cy - ring - 8 * d, solar, p.solar)
        line(canvas, cx - ring - 8 * d, cy, side + node, cy, ongrid, p.grid)
        line(canvas, cx + ring + 8 * d, cy, width - side - node, cy, offgrid, p.backup)
        line(canvas, cx, bottom - node, cx, cy + ring + 8 * d, meter, p.grid)

        ring(canvas, cx, cy, ring)
        node(canvas, cx, top, "sun", "Сонце", solar, p.solar, labelRight = true)
        node(canvas, side, cy, "grid", "AC порт", ongrid, p.grid)
        node(canvas, width - side, cy, "plug", "Резерв", offgrid, p.backup)
        node(canvas, cx, bottom, "home", meterLabel(), meter?.let { abs(it) }, p.grid)

        if (isShown && listOf(solar, ongrid, offgrid, meter).any { abs(it ?: 0.0) >= 1 }) {
            postInvalidateDelayed(40)
        }
    }

    private fun meterLabel() = meter.let {
        when {
            it == null -> "Лічильник CT"
            it < -1 -> "В мережу"
            else -> "З мережі"
        }
    }

    private fun line(canvas: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, power: Double?, color: Int) {
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = 3 * d
        paint.color = p.line
        canvas.drawLine(x1, y1, x2, y2, paint)
        val watts = power ?: return
        if (abs(watts) < 1) return
        val shift = (System.currentTimeMillis() % 1000) / 1000f * 18 * d
        paint.color = color
        paint.strokeWidth = 4 * d
        paint.pathEffect = DashPathEffect(floatArrayOf(6 * d, 12 * d), if (watts > 0) 18 * d - shift else shift)
        canvas.drawLine(x1, y1, x2, y2, paint)
        paint.pathEffect = null
    }

    private fun ring(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        paint.style = Paint.Style.FILL
        paint.color = p.card
        canvas.drawCircle(cx, cy, r + 6 * d, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 10 * d
        paint.color = p.raised
        canvas.drawCircle(cx, cy, r, paint)
        val level = (soc ?: 0.0).toFloat().coerceIn(0f, 100f)
        val color = if (soc != null && level < 15) p.danger else p.accent
        paint.shader = SweepGradient(cx, cy, intArrayOf(color, blend(color, p.grid), color), null)
        canvas.save()
        canvas.rotate(-90f, cx, cy)
        canvas.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), 0f, 3.6f * level, false, paint)
        canvas.restore()
        paint.shader = null

        val value = soc?.let { "${it.toInt()}%" } ?: "—"
        text(canvas, value, cx, cy + 8 * d, r * 0.55f, p.text, true)
        val flow = battery
        val state = when {
            flow == null -> "Батарея"
            flow > 10 -> "Заряд ${Format.power(flow)}"
            flow < -10 -> "Розряд ${Format.power(-flow)}"
            else -> "Очікування"
        }
        text(canvas, state, cx, cy + r * 0.48f, min(12 * d, r * 0.17f), p.muted, false)
    }

    private fun blend(a: Int, b: Int): Int {
        fun mix(shift: Int) = (((a shr shift and 255) + (b shr shift and 255)) / 2) shl shift
        return (255 shl 24) or mix(16) or mix(8) or mix(0)
    }

    private fun node(
        canvas: Canvas, x: Float, y: Float, icon: String, title: String,
        power: Double?, color: Int, labelRight: Boolean = false,
    ) {
        val r = 27 * d
        val active = abs(power ?: 0.0) >= 1
        paint.style = Paint.Style.FILL
        paint.color = p.card
        canvas.drawCircle(x, y, r, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2 * d
        paint.color = if (active) color else p.line
        canvas.drawCircle(x, y, r, paint)
        icon(canvas, icon, x, y, if (active) color else p.muted)
        val tx = if (labelRight) x + r + 48 * d else x
        val ty = if (labelRight) y - 2 * d else y + r + 18 * d
        text(canvas, Format.power(power), tx, ty, 15 * d, p.text, true)
        text(canvas, title, tx, ty + 15 * d, 11 * d, p.muted, false)
    }

    private fun icon(canvas: Canvas, name: String, x: Float, y: Float, color: Int) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2 * d
        paint.color = color
        val u = d
        val path = Path()
        fun move(a: Float, b: Float) = path.moveTo(x + a * u, y + b * u)
        fun to(a: Float, b: Float) = path.lineTo(x + a * u, y + b * u)
        when (name) {
            "sun" -> {
                canvas.drawCircle(x, y, 5 * u, paint)
                for (i in 0 until 8) {
                    canvas.save()
                    canvas.rotate(i * 45f, x, y)
                    canvas.drawLine(x, y - 9 * u, x, y - 12 * u, paint)
                    canvas.restore()
                }
            }
            "grid" -> {
                move(-7f, 11f); to(0f, -11f); to(7f, 11f)
                move(-9f, -5f); to(9f, -5f); move(-4f, 3f); to(4f, 3f)
            }
            "plug" -> {
                move(-5f, -11f); to(-5f, -4f); move(5f, -11f); to(5f, -4f)
                move(-8f, -4f); to(8f, -4f); to(8f, 1f); to(3f, 6f); to(-3f, 6f); to(-8f, 1f); path.close()
                move(0f, 6f); to(0f, 12f)
            }
            else -> {
                move(-11f, 0f); to(0f, -10f); to(11f, 0f)
                move(-8f, -2f); to(-8f, 10f); to(8f, 10f); to(8f, -2f)
            }
        }
        canvas.drawPath(path, paint)
    }

    private fun text(canvas: Canvas, value: String, x: Float, y: Float, size: Float, color: Int, bold: Boolean) {
        paint.style = Paint.Style.FILL
        paint.color = color
        paint.textSize = size
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = if (bold) MEDIUM else Typeface.DEFAULT
        canvas.drawText(value, x, y, paint)
    }
}

/** Line chart with a gradient fill; touch it to read a point. */
class ChartView(
    context: Context,
    private val p: Palette,
    private val points: List<Pair<Long, Float>>,
    private val from: Long,
    private val to: Long,
    private val color: Int,
    private val unit: String,
    private val fixedMax: Float? = null,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = resources.displayMetrics.density
    private var touched: Float? = null
    private val clock = SimpleDateFormat(if (to - from >= 86_400_000L) "dd.MM HH:mm" else "HH:mm", Locale.ROOT)

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), (170 * d).toInt())
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        touched = when (event.action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> event.x
            else -> null
        }
        if (event.action == MotionEvent.ACTION_DOWN) parent.requestDisallowInterceptTouchEvent(true)
        invalidate()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        paint.textSize = 11 * d
        if (points.size < 2) {
            paint.style = Paint.Style.FILL
            paint.color = p.muted
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText("Дані накопичуються, поки застосунок відкритий", width / 2f, height / 2f, paint)
            return
        }
        val low = min(0f, points.minOf { it.second })
        val high = fixedMax ?: max(points.maxOf { it.second } * 1.15f, low + 10f)
        val top = 22 * d
        val bottom = height - 18 * d
        fun x(time: Long) = (time - from).toFloat() / (to - from) * width
        fun y(v: Float) = bottom - (v - low) / (high - low) * (bottom - top)

        paint.strokeWidth = d
        for (value in listOf(high, (high + low) / 2, low)) {
            paint.style = Paint.Style.STROKE
            paint.color = p.line
            canvas.drawLine(0f, y(value), width.toFloat(), y(value), paint)
            paint.style = Paint.Style.FILL
            paint.color = p.muted
            paint.textAlign = Paint.Align.LEFT
            canvas.drawText("${value.toInt()} $unit", 0f, y(value) - 3 * d, paint)
        }

        // A pause longer than five minutes breaks the line instead of inventing data.
        val segments = mutableListOf(mutableListOf(points.first()))
        for (i in 1 until points.size) {
            if (points[i].first - points[i - 1].first > 300_000) segments.add(mutableListOf())
            segments.last().add(points[i])
        }
        for (segment in segments) {
            val line = Path()
            segment.forEachIndexed { i, (t, v) -> if (i == 0) line.moveTo(x(t), y(v)) else line.lineTo(x(t), y(v)) }
            val area = Path(line).apply {
                lineTo(x(segment.last().first), y(max(low, 0f)))
                lineTo(x(segment.first().first), y(max(low, 0f)))
                close()
            }
            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(
                0f, top, 0f, bottom, (color and 0x00FFFFFF) or 0x66000000, color and 0x00FFFFFF, Shader.TileMode.CLAMP,
            )
            canvas.drawPath(area, paint)
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2 * d
            paint.color = color
            canvas.drawPath(line, paint)
        }

        paint.style = Paint.Style.FILL
        paint.color = p.muted
        paint.textAlign = Paint.Align.LEFT
        canvas.drawText(clock.format(Date(from)), 0f, height - 3 * d, paint)
        paint.textAlign = Paint.Align.RIGHT
        canvas.drawText(clock.format(Date(to)), width.toFloat(), height - 3 * d, paint)

        touched?.let { tx ->
            val (t, v) = points.minByOrNull { abs(x(it.first) - tx) } ?: return
            paint.color = p.text
            paint.strokeWidth = d
            canvas.drawLine(x(t), top, x(t), bottom, paint)
            canvas.drawCircle(x(t), y(v), 4 * d, paint)
            paint.textAlign = Paint.Align.RIGHT
            paint.typeface = MEDIUM
            canvas.drawText("${clock.format(Date(t))} · ${v.toInt()} $unit", width.toFloat(), 12 * d, paint)
            paint.typeface = Typeface.DEFAULT
        }
    }
}
