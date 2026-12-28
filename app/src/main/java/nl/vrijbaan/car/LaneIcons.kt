package nl.vrijbaan.car

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.car.app.model.CarIcon
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import nl.vrijbaan.api.LaneSign
import nl.vrijbaan.api.SignalAspect

/**
 * Matrixborden als pictogram voor het autoscherm: hetzelfde beeld als `LaneBoard` op de telefoon
 * (zwart vlak met rood kruis, invoegpijl, snelheid in rode ring), maar met een gewone [Canvas] getekend,
 * omdat de auto alleen plaatjes aanneemt.
 */
object LaneIcons {
    private const val SIZE = 96
    private val cache = HashMap<Pair<SignalAspect, Int?>, CarIcon>()

    fun icon(sign: LaneSign): CarIcon = cache.getOrPut(sign.aspect to sign.speedLimitKmh) {
        CarIcon.Builder(IconCompat.createWithBitmap(draw(sign))).build()
    }

    /** "HIER" in een donker label: kop van een rij waar je nu in rijdt, in plaats van "0 m". */
    val here: CarIcon by lazy {
        val width = SIZE * 2
        val bitmap = createBitmap(width, SIZE)
        val canvas = Canvas(bitmap)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BOARD }
        canvas.drawRoundRect(RectF(0f, SIZE * 0.1f, width.toFloat(), SIZE * 0.9f), SIZE * 0.3f, SIZE * 0.3f, fill)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = WHITE
            textSize = SIZE * 0.45f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        canvas.drawText("HIER", width / 2f, SIZE / 2f - (paint.descent() + paint.ascent()) / 2, paint)
        CarIcon.Builder(IconCompat.createWithBitmap(bitmap)).build()
    }

    private fun draw(sign: LaneSign): Bitmap {
        val bitmap = createBitmap(SIZE, SIZE)
        val canvas = Canvas(bitmap)
        val s = SIZE.toFloat()
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BOARD }
        canvas.drawRoundRect(RectF(0f, 0f, s, s), s * 0.14f, s * 0.14f, fill)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = s * 0.1f
            strokeCap = Paint.Cap.ROUND
        }
        val a = s * 0.22f
        val b = s - a
        when (sign.aspect) {
            SignalAspect.RED_CROSS -> {
                stroke.color = RED
                canvas.drawLine(a, a, b, b, stroke)
                canvas.drawLine(b, a, a, b, stroke)
            }
            SignalAspect.MERGE_LEFT, SignalAspect.MERGE_RIGHT -> {
                stroke.color = WHITE
                val left = sign.aspect == SignalAspect.MERGE_LEFT
                val (sx, tx) = if (left) b to a else a to b
                canvas.drawLine(sx, a, tx, b, stroke)
                val head = s * 0.24f
                canvas.drawLine(tx, b, if (left) tx + head else tx - head, b, stroke)
                canvas.drawLine(tx, b, tx, b - head, stroke)
            }
            SignalAspect.LANE_OPEN -> {
                stroke.color = GREEN
                canvas.drawLine(s / 2, a, s / 2, b, stroke)
                canvas.drawLine(s / 2, b, a + s * 0.04f, b - s * 0.24f, stroke)
                canvas.drawLine(s / 2, b, b - s * 0.04f, b - s * 0.24f, stroke)
            }
            SignalAspect.CLOSED_AHEAD -> {
                stroke.color = AMBER
                canvas.drawLine(s / 2, a, s / 2, s * 0.6f, stroke)
                fill.color = AMBER
                canvas.drawCircle(s / 2, b, s * 0.06f, fill)
            }
            SignalAspect.END_OF_RESTRICTIONS -> {
                stroke.color = GREY
                stroke.strokeWidth = s * 0.05f
                canvas.drawCircle(s / 2, s / 2, s * 0.3f, stroke)
                canvas.drawLine(s * 0.32f, s * 0.68f, s * 0.68f, s * 0.32f, stroke)
            }
            SignalAspect.SPEED_LIMIT -> {
                stroke.color = RED
                stroke.strokeWidth = s * 0.08f
                canvas.drawCircle(s / 2, s / 2, s * 0.38f, stroke)
                text(canvas, sign.speedLimitKmh?.toString() ?: "?", s * 0.36f)
            }
            SignalAspect.BLANK -> Unit
            SignalAspect.UNKNOWN -> text(canvas, "?", s * 0.45f)
        }
        return bitmap
    }

    private fun text(canvas: Canvas, value: String, size: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = WHITE
            textSize = size
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        val y = SIZE / 2f - (paint.descent() + paint.ascent()) / 2
        canvas.drawText(value, SIZE / 2f, y, paint)
    }

    private const val BOARD = 0xFF111317.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val RED = 0xFFFF3B30.toInt()
    private const val GREEN = 0xFF34C759.toInt()
    private const val AMBER = 0xFFFFB020.toInt()
    private const val GREY = 0xFFBFC5CD.toInt()
}
