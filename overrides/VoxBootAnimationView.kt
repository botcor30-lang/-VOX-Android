package com.botcore.vox

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Draws only while the local panel is initializing. No minimum display time. */
class VoxBootAnimationView(context: Context) : View(context) {
    var onFinished: (() -> Unit)? = null

    private val sphere = BootSphere()
    private val point = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        color = Color.rgb(226, 246, 248)
    }
    private var startedAt = -1L
    private var ready = false

    init {
        // Do not dispatch taps to invisible dock buttons during initialization.
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun markReady() {
        if (ready) return
        ready = true
        isClickable = false
        Log.i("VOX-Boot", "ready")
        if (startedAt < 0 || !isShown || !ValueAnimator.areAnimatorsEnabled()) {
            finish()
            return
        }
        animate().alpha(0f).setDuration(180L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction { finish() }.start()
    }

    private fun finish() {
        val callback = onFinished
        onFinished = null
        visibility = GONE
        callback?.invoke()
    }

    override fun onDetachedFromWindow() {
        animate().cancel()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && !ready) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        val now = SystemClock.uptimeMillis()
        val first = startedAt < 0
        if (first) startedAt = now
        val moving = ValueAnimator.areAnimatorsEnabled()
        val age = if (moving) (now - startedAt) * .001f else 0f
        val radius = min(min(width, height) * .204f, 92f * resources.displayMetrics.density)
        if (radius <= 0f) return
        sphere.project(age, width * .5f, height * .5f, radius)
        // Each layer is a single batch. Only the near particles cast a soft fringe.
        for (i in sphere.layers.indices) {
            val count = sphere.lengths[i]
            if (count == 0) continue
            val light = i.toFloat() / sphere.layers.lastIndex
            val size = radius * (.009f + .016f * light)
            if (light > .5f) {
                point.strokeWidth = size * 3.2f
                point.alpha = (11f * light).toInt()
                canvas.drawPoints(sphere.layers[i], 0, count, point)
                point.strokeWidth = size * 1.8f
                point.alpha = (25f * light).toInt()
                canvas.drawPoints(sphere.layers[i], 0, count, point)
            }
            point.strokeWidth = size
            point.alpha = 32 + (223f * light).toInt()
            canvas.drawPoints(sphere.layers[i], 0, count, point)
        }
        if (first) Log.i("VOX-Boot", "sphere-first-frame")
        if (!ready && moving && windowVisibility == VISIBLE && isShown) postInvalidateOnAnimation()
    }
}

/** Fibonacci sampling keeps the poles as dense as the equator. Reuse all buffers. */
internal class BootSphere {
    private val count = 800
    private val x = FloatArray(count)
    private val y = FloatArray(count)
    private val z = FloatArray(count)
    val layers = Array(12) { FloatArray(count * 2) }
    val lengths = IntArray(layers.size)

    init {
        for (i in 0 until count) {
            val vertical = 1f - (2f * i + 1f) / count
            val latitude = sqrt(1f - vertical * vertical)
            val longitude = i * 2.39996323f
            x[i] = latitude * cos(longitude)
            y[i] = vertical
            z[i] = latitude * sin(longitude)
        }
    }

    fun project(seconds: Float, cx: Float, cy: Float, radius: Float) {
        lengths.fill(0)
        val yaw = seconds * .59f
        val c = cos(yaw)
        val s = sin(yaw)
        val pitch = .42f + .18f * sin(seconds * .7f)
        val cp = cos(pitch)
        val sp = sin(pitch)
        for (i in 0 until count) {
            val u = c * x[i] + s * z[i]
            val d = c * z[i] - s * x[i]
            val v = cp * y[i] - sp * d
            val depth = cp * d + sp * y[i]
            // Perspective plus an upper-left key light distinguishes near and far.
            val scale = radius * .98f / (1f - .19f * depth)
            val brightness = .5f + .37f * depth - .13f * u - .25f * v
            val layer = (brightness * layers.size).toInt().coerceIn(0, layers.lastIndex)
            val start = lengths[layer]
            layers[layer][start] = cx + u * scale
            layers[layer][start + 1] = cy + v * scale
            lengths[layer] = start + 2
        }
    }
}
