package dev.clydevibe.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View

/** Platform-independent normalized stroke model, allowing annotation behavior to be tested. */
internal class ScreenshotAnnotationModel {
    data class Point(val x: Float, val y: Float)
    private val strokes = mutableListOf<MutableList<Point>>()

    fun begin(x: Float, y: Float) {
        strokes += mutableListOf(point(x, y))
    }

    fun append(x: Float, y: Float) {
        strokes.lastOrNull()?.add(point(x, y))
    }

    fun undo() {
        if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex)
    }

    fun clear() = strokes.clear()

    fun snapshot(): List<List<Point>> = strokes.map { it.toList() }

    private fun point(x: Float, y: Float) =
        Point(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
}

/** Touch annotation overlay that preserves source screenshot dimensions when exporting. */
internal class ScreenshotAnnotationView(
    context: Context,
    private val source: Bitmap,
) : View(context) {
    private val model = ScreenshotAnnotationModel()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xffff4d5d.toInt()
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 0.0045f
    }
    var drawingEnabled: Boolean = false

    init {
        isFocusable = true
        contentDescription = "Device screenshot with optional drawing annotations"
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
        val desiredHeight = (width.toFloat() * source.height / source.width).toInt().coerceAtLeast(1)
        setMeasuredDimension(width, resolveSize(desiredHeight, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawBitmap(source, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), bitmapPaint)
        drawStrokes(canvas, width.toFloat(), height.toFloat())
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!drawingEnabled || width <= 0 || height <= 0) return false
        val x = event.x / width.toFloat()
        val y = event.y / height.toFloat()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                model.begin(x, y)
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                model.append(x, y)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                model.append(x, y)
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    fun undoAnnotation() {
        model.undo()
        invalidate()
    }

    fun clearAnnotations() {
        model.clear()
        invalidate()
    }

    fun renderAnnotatedBitmap(): Bitmap {
        val result = source.copy(Bitmap.Config.ARGB_8888, true)
        drawStrokes(Canvas(result), result.width.toFloat(), result.height.toFloat())
        return result
    }

    private fun drawStrokes(canvas: Canvas, targetWidth: Float, targetHeight: Float) {
        canvas.save()
        canvas.scale(targetWidth, targetHeight)
        model.snapshot().forEach { points ->
            if (points.isEmpty()) return@forEach
            val path = Path().apply {
                moveTo(points.first().x, points.first().y)
                points.drop(1).forEach { lineTo(it.x, it.y) }
                if (points.size == 1) lineTo(points.first().x + 0.0001f, points.first().y + 0.0001f)
            }
            canvas.drawPath(path, strokePaint)
        }
        canvas.restore()
    }
}
