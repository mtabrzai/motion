package com.mtabrzai.motion.tv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.view.View
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class GameView(context: Context) : View(context) {

    interface GameListener {
        fun onScoreChanged(score: Int)
        fun onGameOver(score: Int)
    }

    var listener: GameListener? = null

    private var playing = false
    private var gameOver = false
    private var score = 0
    private var starPoints = 0
    private var elapsedMs = 0L

    private var playerX = -1f
    private var playerY = -1f
    private var targetX = -1f
    private var targetY = -1f

    private var monsterX = 0f
    private var monsterY = 0f

    var playHalfWidthMeters = feetToMeters(DEFAULT_WIDTH_FT) / 2.0
        private set
    var playHalfDepthMeters = feetToMeters(DEFAULT_DEPTH_FT) / 2.0
        private set
    var difficultyLevel = 1
        private set

    private var promptX = 0f
    private var promptY = 0f

    private class Star(val x: Float, val y: Float, val bornAt: Long, val ttlMs: Long)

    private val stars = mutableListOf<Star>()
    private var nextStarAt = 0L

    private val skyStars = List(70) {
        Triple(Random.nextFloat(), Random.nextFloat(), Random.nextFloat() * 6.28f)
    }

    private val playerRadius: Float get() = min(width, height) / 16f
    private val monsterRadius: Float get() = min(width, height) / 18f
    private val starRadius: Float get() = min(width, height) / 32f

    private val loopHandler = Handler(Looper.getMainLooper())
    private var lastTick = 0L
    private val loop = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            val dt = if (lastTick == 0L) 16L else (now - lastTick).coerceIn(1, 50)
            lastTick = now
            update(now, dt)
            invalidate()
            loopHandler.postDelayed(this, 16L)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastTick = 0L
        loopHandler.post(loop)
    }

    override fun onDetachedFromWindow() {
        loopHandler.removeCallbacks(loop)
        super.onDetachedFromWindow()
    }

    fun configure(widthFeet: Double, depthFeet: Double, level: Int) {
        playHalfWidthMeters = feetToMeters(widthFeet.coerceIn(3.0, 12.0)) / 2.0
        playHalfDepthMeters = feetToMeters(depthFeet.coerceIn(4.0, 16.0)) / 2.0
        difficultyLevel = level.coerceIn(1, 3)
        gameOver = false
        invalidate()
    }

    fun setCalibrationPrompt(xDirection: Float, yDirection: Float) {
        promptX = xDirection
        promptY = yDirection
        invalidate()
    }

    fun setPosition(xMeters: Double, yMeters: Double) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        targetX = (w / 2f + (xMeters / playHalfWidthMeters) * (w / 2f)).toFloat().coerceIn(playerRadius, w - playerRadius)
        targetY = (h / 2f - (yMeters / playHalfDepthMeters) * (h / 2f)).toFloat().coerceIn(playerRadius, h - playerRadius)
        if (playerX < 0f) {
            playerX = targetX
            playerY = targetY
        }
    }

    fun startGame() {
        if (width == 0 || height == 0) {
            post { startGame() }
            return
        }
        val now = System.currentTimeMillis()
        score = 0
        starPoints = 0
        elapsedMs = 0L
        gameOver = false
        playing = true
        stars.clear()
        nextStarAt = now + 1200L
        val w = width.toFloat()
        val h = height.toFloat()
        playerX = w / 2f
        playerY = h / 2f
        targetX = playerX
        targetY = playerY
        monsterX = if (Random.nextBoolean()) monsterRadius * 2f else w - monsterRadius * 2f
        monsterY = if (Random.nextBoolean()) monsterRadius * 2f else h - monsterRadius * 2f
        listener?.onScoreChanged(0)
        invalidate()
    }

    fun stopGame() {
        playing = false
        gameOver = false
        score = 0
        starPoints = 0
        elapsedMs = 0L
        stars.clear()
        playerX = width / 2f
        playerY = height / 2f
        targetX = playerX
        targetY = playerY
        listener?.onScoreChanged(0)
        invalidate()
    }

    private fun update(now: Long, dtMs: Long) {
        if (!playing || gameOver) return
        elapsedMs += dtMs
        val newScore = (elapsedMs / 1000).toInt() + starPoints
        if (newScore != score) {
            score = newScore
            listener?.onScoreChanged(score)
        }
        val dt = dtMs / 1000f
        if (playerX >= 0f) {
            val ease = min(1f, dt * 10f)
            playerX += (targetX - playerX) * ease
            playerY += (targetY - playerY) * ease
        }
        val baseSpeed = 55f + difficultyLevel * 35f
        val rampSpeed = elapsedMs / 1000f * (2f + difficultyLevel * 1.5f)
        val speed = min(390f, baseSpeed + rampSpeed)
        val weave = max(18f, 72f - difficultyLevel * 14f)
        val chaseX = playerX + sin(now / 520.0).toFloat() * weave
        val chaseY = playerY + cos(now / 670.0).toFloat() * weave
        val dx = chaseX - monsterX
        val dy = chaseY - monsterY
        val dist = sqrt(dx * dx + dy * dy)
        if (dist > 1f) {
            monsterX = (monsterX + dx / dist * speed * dt).coerceIn(monsterRadius, width - monsterRadius)
            monsterY = (monsterY + dy / dist * speed * dt).coerceIn(monsterRadius, height - monsterRadius)
        }
        if (now >= nextStarAt) {
            val m = starRadius + 60f
            val w = width.toFloat()
            val h = height.toFloat()
            if (w > 2 * m && h > 2 * m) {
                val sx = Random.nextFloat() * (w - 2 * m) + m
                val sy = Random.nextFloat() * (h - 2 * m) + m
                val farFromPlayer = sqrt((sx - playerX) * (sx - playerX) + (sy - playerY) * (sy - playerY)) > 200f
                val farFromMonster = sqrt((sx - monsterX) * (sx - monsterX) + (sy - monsterY) * (sy - monsterY)) > 200f
                if (farFromPlayer && farFromMonster) {
                    stars.add(Star(sx, sy, now, 6000L))
                }
            }
            nextStarAt = now + 1800L
        }
        val pr = playerRadius
        val collected = stars.filter { s ->
            sqrt((s.x - playerX) * (s.x - playerX) + (s.y - playerY) * (s.y - playerY)) < pr * 0.9f + starRadius
        }
        if (collected.isNotEmpty()) {
            stars.removeAll(collected)
            starPoints += 10 * collected.size
            score = (elapsedMs / 1000).toInt() + starPoints
            listener?.onScoreChanged(score)
        }
        stars.removeIf { now - it.bornAt > it.ttlMs }
        val mr = monsterRadius
        val hit = sqrt((monsterX - playerX) * (monsterX - playerX) + (monsterY - playerY) * (monsterY - playerY)) < pr * 0.62f + mr * 0.62f
        if (hit) {
            gameOver = true
            playing = false
            listener?.onGameOver(score)
        }
    }

    private val skyPaint = Paint()
    private val groundPaint = Paint()
    private val skyStarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val crossPaint = Paint().apply {
        color = Color.argb(70, 255, 255, 255)
        strokeWidth = 3f
    }
    private val boundaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(100, 120, 220, 255)
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }
    private val promptPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(125, 80, 220, 255)
        style = Paint.Style.FILL
    }
    private val shadowPaint = Paint().apply {
        color = Color.argb(60, 0, 0, 0)
        style = Paint.Style.FILL
    }
    private val playerBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val eyeWhitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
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
    private val cheekPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 255, 90, 90) }
    private val monsterBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val spikePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(160, 30, 40) }
    private val browPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(40, 10, 15)
        style = Paint.Style.STROKE
        strokeWidth = 5f
        strokeCap = Paint.Cap.ROUND
    }
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(255, 215, 0)
        style = Paint.Style.FILL
    }
    private val starGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(60, 255, 215, 0) }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
    }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.LTGRAY
        textAlign = Paint.Align.CENTER
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val now = System.currentTimeMillis()

        skyPaint.shader = LinearGradient(0f, 0f, 0f, h, Color.rgb(10, 14, 46), Color.rgb(48, 24, 78), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, skyPaint)
        val groundH = h * 0.10f
        groundPaint.shader = LinearGradient(0f, h - groundH, 0f, h, Color.rgb(24, 80, 40), Color.rgb(10, 42, 22), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, h - groundH, w, h, groundPaint)
        for (s in skyStars) {
            val a = (110 + 90 * sin(now / 350.0 * (1 + s.third) + s.third * 7)).toInt().coerceIn(30, 220)
            skyStarPaint.alpha = a
            canvas.drawCircle(s.first * w, s.second * (h - groundH), 1f + s.third, skyStarPaint)
        }

        val ox = w / 2f
        val oy = h / 2f
        canvas.drawRect(18f, 18f, w - 18f, h - 18f, boundaryPaint)
        canvas.drawLine(ox - 22f, oy, ox + 22f, oy, crossPaint)
        canvas.drawLine(ox, oy - 22f, ox, oy + 22f, crossPaint)
        if (promptX != 0f || promptY != 0f) {
            drawCalibrationArrow(canvas, ox, oy, promptX, -promptY, min(w, h) * 0.16f)
        }

        if (playing || gameOver) {
            for (s in stars) {
                val remaining = s.ttlMs - (now - s.bornAt)
                if (remaining < 1500L && sin(now / 90.0) <= 0) continue
                canvas.save()
                canvas.translate(s.x, s.y)
                canvas.rotate((now / 25.0 % 360.0).toFloat())
                canvas.drawCircle(0f, 0f, starRadius * 1.7f, starGlowPaint)
                canvas.drawPath(starPath(starRadius), starPaint)
                canvas.restore()
            }

            drawMonster(canvas, monsterX + sin(now / 120.0).toFloat() * 4f, monsterY + cos(now / 150.0).toFloat() * 4f, monsterRadius, now)
        }

        if (playerX >= 0f) {
            drawPlayer(canvas, playerX, playerY, playerRadius, now)
        }

        if (gameOver) {
            canvas.drawRect(0f, 0f, w, h, Paint().apply { color = Color.argb(160, 5, 5, 20) })
            textPaint.textSize = min(w, h) / 11f
            canvas.drawText("GAME OVER", w / 2f, h / 2f - min(w, h) / 30f, textPaint)
            subTextPaint.textSize = min(w, h) / 22f
            canvas.drawText("Score: $score — tap Restart on the phone", w / 2f, h / 2f + min(w, h) / 18f, subTextPaint)
        }
    }

    private fun drawCalibrationArrow(canvas: Canvas, cx: Float, cy: Float, dx: Float, dy: Float, size: Float) {
        val len = sqrt(dx * dx + dy * dy)
        if (len == 0f) return
        val ux = dx / len
        val uy = dy / len
        val px = -uy
        val py = ux
        val endX = cx + ux * size * 2.1f
        val endY = cy + uy * size * 2.1f
        val path = Path().apply {
            moveTo(cx - ux * size * 0.5f + px * size * 0.22f, cy - uy * size * 0.5f + py * size * 0.22f)
            lineTo(endX - ux * size * 0.55f + px * size * 0.22f, endY - uy * size * 0.55f + py * size * 0.22f)
            lineTo(endX - ux * size * 0.55f + px * size * 0.55f, endY - uy * size * 0.55f + py * size * 0.55f)
            lineTo(endX, endY)
            lineTo(endX - ux * size * 0.55f - px * size * 0.55f, endY - uy * size * 0.55f - py * size * 0.55f)
            lineTo(endX - ux * size * 0.55f - px * size * 0.22f, endY - uy * size * 0.55f - py * size * 0.22f)
            lineTo(cx - ux * size * 0.5f - px * size * 0.22f, cy - uy * size * 0.5f - py * size * 0.22f)
            close()
        }
        canvas.drawPath(path, promptPaint)
    }

    private fun drawPlayer(canvas: Canvas, x: Float, y: Float, r: Float, now: Long) {
        val cy = y + sin(now / 90.0).toFloat() * r * 0.06f
        canvas.drawOval(x - r * 1.25f, cy + r * 0.9f, x + r * 1.25f, cy + r * 1.15f, shadowPaint)
        playerBodyPaint.shader = RadialGradient(
            x - r * 0.35f, cy - r * 0.4f, r * 1.5f,
            Color.rgb(255, 205, 70), Color.rgb(235, 105, 15), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(x, cy, r, playerBodyPaint)
        val dx = targetX - x
        val dy = targetY - y
        val len = sqrt(dx * dx + dy * dy)
        val lookX = if (len > 1f) dx / len else 0f
        val lookY = if (len > 1f) dy / len else 0f
        val ex = r * 0.38f
        val ey = cy - r * 0.22f
        val er = r * 0.24f
        canvas.drawCircle(x - ex, ey, er, eyeWhitePaint)
        canvas.drawCircle(x + ex, ey, er, eyeWhitePaint)
        canvas.drawCircle(x - ex + lookX * er * 0.4f, ey + lookY * er * 0.4f, er * 0.5f, pupilPaint)
        canvas.drawCircle(x + ex + lookX * er * 0.4f, ey + lookY * er * 0.4f, er * 0.5f, pupilPaint)
        canvas.drawCircle(x - r * 0.55f, cy + r * 0.12f, r * 0.14f, cheekPaint)
        canvas.drawCircle(x + r * 0.55f, cy + r * 0.12f, r * 0.14f, cheekPaint)
        canvas.drawArc(x - r * 0.42f, cy - r * 0.05f, x + r * 0.42f, cy + r * 0.5f, 15f, 150f, false, mouthPaint)
    }

    private fun drawMonster(canvas: Canvas, x: Float, y: Float, r: Float, now: Long) {
        val spikes = 8
        for (i in 0 until spikes) {
            val angle = Math.toRadians(i * 360.0 / spikes + now / 40.0)
            val baseA1 = angle - 0.22
            val baseA2 = angle + 0.22
            val path = Path().apply {
                moveTo(x + cos(baseA1).toFloat() * r * 0.9f, y + sin(baseA1).toFloat() * r * 0.9f)
                lineTo(x + cos(angle).toFloat() * r * 1.35f, y + sin(angle).toFloat() * r * 1.35f)
                lineTo(x + cos(baseA2).toFloat() * r * 0.9f, y + sin(baseA2).toFloat() * r * 0.9f)
                close()
            }
            canvas.drawPath(path, spikePaint)
        }
        monsterBodyPaint.shader = RadialGradient(
            x - r * 0.3f, y - r * 0.35f, r * 1.4f,
            Color.rgb(220, 60, 70), Color.rgb(120, 15, 30), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(x, y, r, monsterBodyPaint)
        val ex = r * 0.36f
        val ey = y - r * 0.15f
        val er = r * 0.22f
        canvas.drawCircle(x - ex, ey, er, eyeWhitePaint)
        canvas.drawCircle(x + ex, ey, er, eyeWhitePaint)
        canvas.drawCircle(x - ex + r * 0.06f, ey, er * 0.5f, pupilPaint)
        canvas.drawCircle(x + ex - r * 0.06f, ey, er * 0.5f, pupilPaint)
        canvas.drawLine(x - ex - er, ey - er * 1.4f, x - ex + er, ey - er * 0.4f, browPaint)
        canvas.drawLine(x + ex + er, ey - er * 1.4f, x + ex - er, ey - er * 0.4f, browPaint)
        canvas.drawArc(x - r * 0.35f, y + r * 0.3f, x + r * 0.35f, y + r * 0.7f, 195f, 150f, false, mouthPaint)
    }

    private fun starPath(r: Float): Path {
        val path = Path()
        for (i in 0 until 10) {
            val angle = Math.toRadians(-90.0 + i * 36.0)
            val radius = if (i % 2 == 0) r else r * 0.45f
            val px = cos(angle).toFloat() * radius
            val py = sin(angle).toFloat() * radius
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        return path
    }

    companion object {
        private const val DEFAULT_WIDTH_FT = 4.0
        private const val DEFAULT_DEPTH_FT = 6.0

        fun feetToMeters(feet: Double) = feet * 0.3048
    }
}
