package com.botcore.vox

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.Choreographer

/** One soft glowing blob. Positions are fractions of the screen, radius is a fraction of its longer side. */
class VoxBlob(
    val color: Int,
    val radius: Float,
    val alpha: Float,
    val cx: Float, val cy: Float,
    val ax: Float, val ay: Float,
    val fx: Float, val fy: Float,
    val px: Float, val py: Float
)

class VoxBackdropSpec(
    val id: String,
    val title: String,
    val subtitle: String,
    val baseTop: Int,
    val baseBottom: Int,
    val blobs: List<VoxBlob>,
    /** Blobs travel on an orbit around the centre instead of drifting on small waves. */
    val orbit: Boolean = false,
    /** Frame used for previews and for the static (animation off) mode. */
    val stillTime: Float = 9f
)

object VoxBackdrops {
    private fun c(r: Int, g: Int, b: Int) = Color.rgb(r, g, b)

    val all: List<VoxBackdropSpec> = listOf(
        VoxBackdropSpec(
            "aurora", "Aurora Veil", "Холодный изумруд и розовый шампань",
            c(6, 9, 12), c(10, 16, 19),
            listOf(
                VoxBlob(c(60, 200, 190), 0.60f, 0.55f, 0.25f, 0.20f, 0.18f, 0.10f, 0.11f, 0.13f, 0.0f, 1.2f),
                VoxBlob(c(96, 212, 156), 0.48f, 0.40f, 0.78f, 0.38f, 0.16f, 0.12f, 0.09f, 0.10f, 2.1f, 0.4f),
                VoxBlob(c(240, 170, 192), 0.44f, 0.34f, 0.30f, 0.78f, 0.20f, 0.10f, 0.08f, 0.12f, 4.0f, 2.2f),
                VoxBlob(c(150, 190, 222), 0.40f, 0.30f, 0.82f, 0.82f, 0.14f, 0.12f, 0.10f, 0.07f, 1.0f, 3.1f)
            )
        ),
        VoxBackdropSpec(
            "pearl", "Pearl Mist", "Жемчужная дымка на графите",
            c(10, 11, 13), c(16, 18, 20),
            listOf(
                VoxBlob(c(236, 240, 244), 0.66f, 0.26f, 0.30f, 0.24f, 0.14f, 0.08f, 0.07f, 0.09f, 0.4f, 1.0f),
                VoxBlob(c(232, 202, 218), 0.50f, 0.22f, 0.80f, 0.45f, 0.14f, 0.10f, 0.06f, 0.08f, 2.4f, 0.2f),
                VoxBlob(c(190, 226, 236), 0.50f, 0.22f, 0.40f, 0.82f, 0.16f, 0.08f, 0.08f, 0.06f, 3.9f, 2.6f)
            )
        ),
        VoxBackdropSpec(
            "ink", "Ink Bloom", "Тёмные чернила, фиолетовый дым",
            c(7, 6, 12), c(12, 10, 20),
            listOf(
                VoxBlob(c(120, 90, 210), 0.66f, 0.52f, 0.30f, 0.30f, 0.16f, 0.12f, 0.07f, 0.09f, 0.0f, 0.8f),
                VoxBlob(c(70, 60, 170), 0.60f, 0.50f, 0.78f, 0.60f, 0.18f, 0.12f, 0.06f, 0.08f, 2.5f, 1.9f),
                VoxBlob(c(170, 80, 170), 0.42f, 0.30f, 0.20f, 0.80f, 0.14f, 0.10f, 0.08f, 0.07f, 4.2f, 0.5f),
                VoxBlob(c(190, 170, 240), 0.34f, 0.26f, 0.70f, 0.18f, 0.12f, 0.10f, 0.09f, 0.10f, 1.4f, 3.4f)
            ),
            stillTime = 14f
        ),
        VoxBackdropSpec(
            "ember", "Ember Glass", "Тёплый янтарь и медь",
            c(11, 7, 6), c(17, 10, 9),
            listOf(
                VoxBlob(c(240, 160, 80), 0.58f, 0.44f, 0.24f, 0.26f, 0.16f, 0.10f, 0.08f, 0.10f, 0.3f, 1.1f),
                VoxBlob(c(225, 100, 120), 0.52f, 0.38f, 0.80f, 0.42f, 0.16f, 0.12f, 0.07f, 0.09f, 2.2f, 0.4f),
                VoxBlob(c(190, 110, 70), 0.46f, 0.38f, 0.40f, 0.82f, 0.18f, 0.10f, 0.09f, 0.07f, 3.8f, 2.4f),
                VoxBlob(c(240, 210, 160), 0.30f, 0.22f, 0.75f, 0.12f, 0.12f, 0.10f, 0.10f, 0.11f, 1.1f, 3.0f)
            )
        ),
        VoxBackdropSpec(
            "swirl", "Swirl Core", "Вращающийся спектр вокруг света",
            c(7, 8, 11), c(10, 12, 16),
            listOf(
                VoxBlob(c(120, 230, 130), 0.46f, 0.42f, 0f, 0f, 0.34f, 0.26f, 0.18f, 0f, 0.0f, 0f),
                VoxBlob(c(80, 210, 240), 0.46f, 0.42f, 0f, 0f, 0.34f, 0.26f, 0.18f, 0f, 1.05f, 0f),
                VoxBlob(c(100, 130, 250), 0.46f, 0.42f, 0f, 0f, 0.34f, 0.26f, 0.18f, 0f, 2.1f, 0f),
                VoxBlob(c(240, 110, 190), 0.46f, 0.42f, 0f, 0f, 0.34f, 0.26f, 0.18f, 0f, 3.15f, 0f),
                VoxBlob(c(250, 120, 80), 0.46f, 0.42f, 0f, 0f, 0.34f, 0.26f, 0.18f, 0f, 4.2f, 0f),
                VoxBlob(c(240, 230, 110), 0.46f, 0.40f, 0f, 0f, 0.34f, 0.26f, 0.18f, 0f, 5.25f, 0f),
                VoxBlob(c(255, 255, 255), 0.36f, 0.30f, 0.5f, 0.45f, 0f, 0f, 0f, 0f, 0f, 0f)
            ),
            orbit = true,
            stillTime = 5f
        )
    )

    fun byId(id: String?): VoxBackdropSpec? = all.firstOrNull { it.id == id }
}

/**
 * Animated backdrop. Soft radial blobs drift over a dark base, followed by a scrim that keeps text readable.
 *
 * Cost control: 30 fps cap, a unit-radius shader per blob that is only re-matrixed (no allocation per frame),
 * circles instead of full-screen rects, and it stops completely when hidden, paused, or [animated] is false.
 */
class VoxLiveBackdrop(
    private val spec: VoxBackdropSpec,
    private val intensity: Float,
    private val animated: Boolean
) : Drawable(), Choreographer.FrameCallback {

    private val basePaint = Paint()
    private val blobPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val scrimPaint = Paint()
    private val matrix = Matrix()
    private val shaders: List<RadialGradient> = spec.blobs.map { b ->
        RadialGradient(0f, 0f, 1f,
            intArrayOf(Color.argb(255, Color.red(b.color), Color.green(b.color), Color.blue(b.color)),
                Color.argb(120, Color.red(b.color), Color.green(b.color), Color.blue(b.color)),
                Color.argb(0, Color.red(b.color), Color.green(b.color), Color.blue(b.color))),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
    }

    private var time = spec.stillTime
    private var lastFrameNanos = 0L
    private var running = false
    private var paused = false

    val baseColor: Int get() = spec.baseBottom

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        if (bounds.height() <= 0) return
        basePaint.shader = LinearGradient(0f, bounds.top.toFloat(), 0f, bounds.bottom.toFloat(), spec.baseTop, spec.baseBottom, Shader.TileMode.CLAMP)
        scrimPaint.shader = LinearGradient(0f, bounds.top.toFloat(), 0f, bounds.bottom.toFloat(),
            intArrayOf(Color.argb(46, 0, 0, 0), Color.argb(70, 0, 0, 0), Color.argb(120, 0, 0, 0)),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return
        canvas.drawRect(b, basePaint)
        val longSide = maxOf(w, h)
        val t = time
        spec.blobs.forEachIndexed { i, blob ->
            val x: Float
            val y: Float
            if (spec.orbit && blob.ax > 0f) {
                val ang = t * blob.fx + blob.px
                x = b.left + w * (0.5f + blob.ax * Math.cos(ang.toDouble()).toFloat())
                y = b.top + h * (0.45f + blob.ay * Math.sin(ang.toDouble()).toFloat())
            } else {
                x = b.left + w * (blob.cx + blob.ax * Math.sin((t * blob.fx + blob.px).toDouble()).toFloat())
                y = b.top + h * (blob.cy + blob.ay * Math.cos((t * blob.fy + blob.py).toDouble()).toFloat())
            }
            val r = blob.radius * longSide
            matrix.setScale(r, r)
            matrix.postTranslate(x, y)
            val shader = shaders[i]
            shader.setLocalMatrix(matrix)
            blobPaint.shader = shader
            blobPaint.alpha = (255f * blob.alpha * intensity).toInt().coerceIn(0, 255)
            canvas.drawCircle(x, y, r, blobPaint)
        }
        canvas.drawRect(b, scrimPaint)
    }

    // --- frame loop -----------------------------------------------------------------------------------------

    /** Called by the Activity lifecycle (and by the system through [setVisible]). */
    fun setPaused(value: Boolean) {
        paused = value
        refreshLoop()
    }

    private fun refreshLoop() {
        val shouldRun = animated && !paused && isVisible
        if (shouldRun && !running) {
            running = true
            lastFrameNanos = 0L
            Choreographer.getInstance().postFrameCallback(this)
        } else if (!shouldRun && running) {
            running = false
            Choreographer.getInstance().removeFrameCallback(this)
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        // Replaced as a background (settings changed): nobody draws us any more, stop the loop.
        if (callback == null && lastFrameNanos != 0L) { running = false; return }
        if (lastFrameNanos == 0L) lastFrameNanos = frameTimeNanos
        val dt = (frameTimeNanos - lastFrameNanos) / 1_000_000_000f
        // 30 fps is plenty for slow light and halves the GPU work on 4–6 GB phones.
        if (dt >= 0.032f) {
            time += dt.coerceAtMost(0.1f)
            lastFrameNanos = frameTimeNanos
            invalidateSelf()
        }
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
        val changed = super.setVisible(visible, restart)
        refreshLoop()
        return changed
    }

    override fun setAlpha(alpha: Int) { basePaint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { basePaint.colorFilter = colorFilter }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}
