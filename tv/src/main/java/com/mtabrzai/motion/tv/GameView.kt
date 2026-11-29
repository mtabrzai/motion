package com.mtabrzai.motion.tv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import kotlin.math.min

class GameView(context: Context) : View(context) {

    private var cx = -1f
    private var cy = -1f
    private val radius: Float
        get() = min(width, height) / 10f

    private val bgPaint = Paint().apply { color = Color.rgb(24, 32, 56) }
    private val gridPaint = Paint().apply {
        color = Color.rgb(40, 52, 88)
        strokeWidth = 2f
    }
    private val crossPaint = Paint().apply {
        color = Color.argb(90, 255, 255, 255)
        strokeWidth = 3f
    }
    private val shadowPaint = Paint().apply {
        color = Color.argb(60, 0, 0, 0)
        style = Paint.Style.FILL
    }
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val pupilPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(30, 30, 40)
        style = Paint.Style.FILL
    }
    private val mouthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(30, 30, 40)
        style = Paint.Style.STROKE
        strokeWidth = 6f
        strokeCap = Paint.Cap.ROUND
    }

    fun setPosition(eastMeters: Double, northMeters: Double) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val halfRange = PLAY_RANGE_METERS / 2.0
        val x = (w / 2f + (eastMeters / halfRange) * (w / 2f)).toFloat().coerceIn(radius, w - radius)
        val y = (h / 2f - (northMeters / halfRange) * (h / 2f)).toFloat().coerceIn(radius, h - radius)
        cx = x
        cy = y
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val step = min(width, height) / 8f
        var gx = step
        while (gx < w) {
            canvas.drawLine(gx, 0f, gx, h, gridPaint)
            gx += step
        }
        var gy = step
        while (gy < h) {
            canvas.drawLine(0f, gy, w, gy, gridPaint)
            gy += step
        }

        val ox = w / 2f
        val oy = h / 2f
        canvas.drawLine(ox - 24f, oy, ox + 24f, oy, crossPaint)
        canvas.drawLine(ox, oy - 24f, ox, oy + 24f, crossPaint)

        if (cx < 0f) {
            cx = ox
            cy = oy
        }

        val r = radius
        bodyPaint.shader = LinearGradient(
            cx, cy - r, cx, cy + r,
            Color.rgb(255, 179, 0), Color.rgb(255, 111, 0),
            Shader.TileMode.CLAMP
        )
        canvas.drawOval(cx - r * 1.3f, cy + r * 0.85f, cx + r * 1.3f, cy + r * 1.15f, shadowPaint)
        canvas.drawCircle(cx, cy, r, bodyPaint)

        val ex = r * 0.38f
        val ey = cy - r * 0.25f
        val er = r * 0.22f
        canvas.drawCircle(cx - ex, ey, er, eyePaint)
        canvas.drawCircle(cx + ex, ey, er, eyePaint)
        canvas.drawCircle(cx - ex, ey, er * 0.5f, pupilPaint)
        canvas.drawCircle(cx + ex, ey, er * 0.5f, pupilPaint)

        canvas.drawArc(cx - r * 0.45f, cy - r * 0.1f, cx + r * 0.45f, cy + r * 0.55f, 15f, 150f, false, mouthPaint)
    }

    companion object {
        const val PLAY_RANGE_METERS = 20.0
    }
}
