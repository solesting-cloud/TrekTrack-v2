package com.trektrack.gps

import android.content.Context
import android.graphics.*
import android.view.View
import androidx.core.content.ContextCompat
import java.util.Locale

class ElevationChartView(context: Context, private val points: List<Float>) : View(context) {
    private val primaryColor = ContextCompat.getColor(context, R.color.primary)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = primaryColor
        strokeWidth = 5f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (points.size < 2) return
        val w = width.toFloat()
        val h = height.toFloat()
        val pad = 8f
        val minV = points.min()
        val maxV = points.max()
        val span = (maxV - minV).coerceAtLeast(1f)

        val topAlpha = Color.argb(95, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor))
        val botAlpha = Color.argb(10, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor))
        fillPaint.shader = LinearGradient(0f, pad, 0f, h - pad, topAlpha, botAlpha, Shader.TileMode.CLAMP)

        val strokePath = Path()
        val fillPath = Path()

        points.forEachIndexed { idx, ele ->
            val x = pad + (idx.toFloat() / (points.size - 1)) * (w - 2 * pad)
            val norm = (ele - minV) / span
            val y = (h - pad) - norm * (h - 2 * pad)
            if (idx == 0) {
                strokePath.moveTo(x, y)
                fillPath.moveTo(x, h - pad)
                fillPath.lineTo(x, y)
            } else {
                strokePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(w - pad, h - pad)
        fillPath.close()

        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(strokePath, linePaint)
    }
}

class PeriodBarChartView(
    context: Context,
    private val labels: List<String>,
    private val values: List<Double>
) : View(context) {

    private val dpScale = context.resources.displayMetrics.density
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.primary)
        style = Paint.Style.FILL
    }
    private val emptyBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.chart_bar_empty)
        style = Paint.Style.FILL
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.chart_grid)
        strokeWidth = 1f * dpScale
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(6f * dpScale, 6f * dpScale), 0f)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_muted)
        textSize = 10f * dpScale
        textAlign = Paint.Align.CENTER
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_white)
        textSize = 9.5f * dpScale
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (labels.isEmpty() || values.isEmpty()) return

        val w = width.toFloat()
        val h = height.toFloat()
        val topPad = 18f * dpScale
        val bottomPad = 20f * dpScale
        val chartH = (h - topPad - bottomPad).coerceAtLeast(20f)
        val baseY = topPad + chartH

        // Linee guida orizzontali tratteggiate
        canvas.drawLine(0f, topPad, w, topPad, gridPaint)
        canvas.drawLine(0f, topPad + chartH * 0.5f, w, topPad + chartH * 0.5f, gridPaint)
        canvas.drawLine(0f, baseY, w, baseY, gridPaint)

        val count = labels.size
        val slotW = w / count
        val barW = (slotW * 0.52f).coerceIn(8f * dpScale, 32f * dpScale)
        val corner = 6f * dpScale
        val maxVal = (values.maxOrNull() ?: 0.0).coerceAtLeast(1.0)

        for (i in 0 until count) {
            val v = values.getOrElse(i) { 0.0 }
            val cx = slotW * i + slotW / 2f
            val left = cx - barW / 2f
            val right = cx + barW / 2f

            if (v > 0.05) {
                val barH = ((v / maxVal).toFloat() * chartH).coerceAtLeast(6f * dpScale)
                val rect = RectF(left, baseY - barH, right, baseY)
                canvas.drawRoundRect(rect, corner, corner, barPaint)
                if (count <= 8 || v >= maxVal * 0.4) {
                    val labelVal = if (v >= 10.0) String.format(Locale.ITALY, "%.0f", v) else String.format(Locale.ITALY, "%.1f", v)
                    canvas.drawText(labelVal, cx, baseY - barH - 4f * dpScale, valuePaint)
                }
            } else {
                val emptyH = 4f * dpScale
                val rect = RectF(left, baseY - emptyH, right, baseY)
                canvas.drawRoundRect(rect, 3f * dpScale, 3f * dpScale, emptyBarPaint)
            }

            canvas.drawText(labels[i], cx, h - 4f * dpScale, labelPaint)
        }
    }
}
