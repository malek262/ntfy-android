package io.heckel.ntfy.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.widget.FrameLayout
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** A stationary sound wave behind the animated bell. The envelope leaves the center clear. */
class AlertSignalView(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    private val curves = List(7) { Path() }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wave = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    init { setWillNotDraw(false) }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w == 0 || h == 0) return
        val coral = Color.rgb(255, 123, 96)
        glow.shader = RadialGradient(w / 2f, h / 2f, h / 2f,
            intArrayOf(0xB2D34732.toInt(), 0x449C3525, 0x009C3525), null, Shader.TileMode.CLAMP)
        wave.shader = LinearGradient(0f, 0f, w.toFloat(), 0f,
            intArrayOf(0x22FF927D, coral, 0x00FF927D, 0x00FF927D, coral, 0x22FF927D),
            floatArrayOf(0f, .22f, .42f, .58f, .78f, 1f), Shader.TileMode.CLAMP)
        curves.forEachIndexed { i, path ->
            path.rewind()
            val offset = (i - 3) / 3.0
            for (step in 0..240) {
                val t = step / 240.0
                val envelope = exp(-60 * (t - .24) * (t - .24)) + exp(-60 * (t - .76) * (t - .76))
                val phase = 10 * PI * t + .8 * offset
                val amplitude = (sin(phase) * .12 + offset * .10) * envelope
                val x = (w * t).toFloat()
                val y = (h * (.5 + amplitude)).toFloat()
                if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), glow)
        curves.forEachIndexed { i, path ->
            wave.alpha = if (i == 3) 200 else 72
            wave.strokeWidth = resources.displayMetrics.density * if (i == 3) 1.3f else .7f
            canvas.drawPath(path, wave)
        }
    }
}
