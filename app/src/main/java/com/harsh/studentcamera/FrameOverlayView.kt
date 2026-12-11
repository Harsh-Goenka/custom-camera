package com.harsh.studentcamera

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import java.util.Locale

/** Draws the millimetre frame guide, its size label and optional rule-of-thirds grid. */
class FrameOverlayView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    var widthMm = 35f
        set(v) { field = v; invalidate() }
    var heightMm = 45f
        set(v) { field = v; invalidate() }
    var showGrid = true
        set(v) { field = v; invalidate() }

    private val dp = resources.displayMetrics.density

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(36, 255, 255, 255); strokeWidth = 1f * dp
    }
    private val dimPaint = Paint().apply { color = Color.argb(90, 10, 10, 11) }
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.argb(235, 245, 245, 247); strokeWidth = 1.5f * dp
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(245, 245, 247); textSize = 12f * dp
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); textAlign = Paint.Align.CENTER
        setShadowLayer(4f * dp, 0f, 0f, Color.argb(160, 0, 0, 0))
    }
    private val rect = RectF()
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (showGrid) {
            for (i in 1..2) {
                canvas.drawLine(w * i / 3f, 0f, w * i / 3f, h, gridPaint)
                canvas.drawLine(0f, h * i / 3f, w, h * i / 3f, gridPaint)
            }
        }
        val b = FrameMath.fit(w, h, widthMm, heightMm)
        rect.set(b.left, b.top, b.right, b.bottom)

        path.reset()
        path.fillType = Path.FillType.EVEN_ODD
        path.addRect(0f, 0f, w, h, Path.Direction.CW)
        path.addRoundRect(rect, 4f * dp, 4f * dp, Path.Direction.CW)
        canvas.drawPath(path, dimPaint)
        canvas.drawRoundRect(rect, 4f * dp, 4f * dp, framePaint)

        canvas.drawText(label(), rect.centerX(), rect.top - 10f * dp, labelPaint)
    }

    private fun label(): String {
        fun f(v: Float) = if (v % 1f == 0f) v.toInt().toString() else String.format(Locale.US, "%.1f", v)
        return "${f(widthMm)} × ${f(heightMm)} mm"
    }
}
