package dev.clydevibe.obd

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import kotlin.math.max
import kotlin.math.min

/** Lightweight dependency-free trend chart for the currently selected live OBD sensor. */
class ObdLiveChartView(context: Context) : View(context) {
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF293746.toInt(); strokeWidth = 1f }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF55B8F2.toInt(); strokeWidth = 3f; style = Paint.Style.STROKE }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF83CFFF.toInt(); style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9BAABD.toInt(); textSize = 11f }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE1E8F0.toInt(); textSize = 15f; typeface = android.graphics.Typeface.DEFAULT_BOLD }
    private val samples = ArrayDeque<Float>()
    private var label = "Live sensor trend"
    private var latest = "Waiting for samples"

    val sampleCount: Int get() = samples.size

    fun clear() {
        samples.clear()
        label = "Live sensor trend"
        latest = "Waiting for samples"
        invalidate()
    }

    fun addSample(sensorLabel: String, displayValue: String, value: Float) {
        label = sensorLabel
        latest = displayValue
        samples.addLast(value)
        while (samples.size > 90) samples.removeFirst()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(0xFF111A24.toInt())
        val left = paddingLeft + 12f
        val right = width - paddingRight - 12f
        val top = paddingTop + 38f
        val bottom = height - paddingBottom - 18f
        canvas.drawText(label, left, paddingTop + 19f, textPaint)
        canvas.drawText(latest, right - valuePaint.measureText(latest), paddingTop + 20f, valuePaint)
        if (right <= left || bottom <= top) return
        for (i in 0..3) {
            val y = top + (bottom - top) * i / 3f
            canvas.drawLine(left, y, right, y, gridPaint)
        }
        if (samples.size < 2) {
            canvas.drawText("Collecting trend samples…", left, (top + bottom) / 2f, textPaint)
            return
        }
        val low = samples.minOrNull() ?: 0f
        val high = samples.maxOrNull() ?: 1f
        val range = max(high - low, 0.5f)
        val path = Path()
        samples.forEachIndexed { index, sample ->
            val x = left + (right - left) * index / max(samples.size - 1, 1)
            val y = bottom - (sample - low) / range * (bottom - top)
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        canvas.drawPath(path, linePaint)
        val lastX = right
        val lastY = bottom - ((samples.last() - low) / range) * (bottom - top)
        canvas.drawCircle(lastX, min(max(lastY, top), bottom), 4f, dotPaint)
    }
}
