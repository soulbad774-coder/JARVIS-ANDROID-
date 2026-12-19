package com.ruhullah.jarvis

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Lightweight animated blue JARVIS orb, drawn locally without network/image dependencies. */
class JarvisOrbView(context: Context) : View(context) {
    private val sphere = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fur = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val arrow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(248, 250, 255)
        style = Paint.Style.FILL
        setShadowLayer(8f, 0f, 3f, 0x887DBDFF.toInt())
    }
    private val eyes = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF111827.toInt()
        style = Paint.Style.FILL
    }
    private val furAngles = FloatArray(220).also { values ->\n        val seeded = Random(42)\n        for (i in values.indices) values[i] = seeded.nextFloat() * 360f\n    }
    private var phase = 0f
    private var animator: ValueAnimator? = null

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        contentDescription = "Animated JARVIS assistant orb"
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 3600L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = minOf(width, height) * 0.34f
        val pulse = 1f + 0.018f * sin(phase * Math.PI * 2).toFloat()
        val r = radius * pulse

        glow.shader = RadialGradient(cx, cy, r * 1.45f,
            intArrayOf(0x6652C9FF, 0x22218BFF, Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r * 1.45f, glow)

        sphere.shader = RadialGradient(cx - r * 0.34f, cy - r * 0.42f, r * 1.5f,
            intArrayOf(0xFF9DEBFF.toInt(), 0xFF168DEB.toInt(), 0xFF0750C8.toInt(), 0xFF031C66.toInt()),
            floatArrayOf(0f, 0.36f, 0.76f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r, sphere)

        // Fine blue fibers around the sphere's edge give the orb a soft, fuzzy silhouette.
        fur.color = 0xAA9BEAFF.toInt()
        val random = Random(42)
        for (i in furAngles.indices) {
            val a = Math.toRadians(furAngles[i].toDouble())
            val jitter = random.nextFloat() * r * 0.055f
            val inner = r * (0.91f + random.nextFloat() * 0.035f)
            val outer = r + jitter + r * 0.025f
            fur.strokeWidth = 0.7f + random.nextFloat() * 1.15f
            canvas.drawLine(
                cx + cos(a).toFloat() * inner, cy + sin(a).toFloat() * inner,
                cx + cos(a).toFloat() * outer, cy + sin(a).toFloat() * outer, fur
            )
        }

        canvas.save()
        canvas.rotate(phase * 360f, cx, cy)
        ring.shader = SweepGradient(cx, cy, intArrayOf(
            Color.TRANSPARENT, 0xFFB5F2FF.toInt(), 0xFF1C9EFF.toInt(), Color.TRANSPARENT
        ), null)
        canvas.drawOval(cx - r * 1.08f, cy - r * 0.94f, cx + r * 1.08f, cy + r * 0.94f, ring)
        canvas.restore()

        // Rounded white directional mark, kept visually centered while the halo rotates.
        val mark = Path().apply {
            moveTo(cx - r * 0.48f, cy - r * 0.56f)
            cubicTo(cx - r * 0.58f, cy - r * 0.68f, cx - r * 0.48f, cy - r * 0.78f, cx - r * 0.31f, cy - r * 0.70f)
            lineTo(cx + r * 0.52f, cy - r * 0.22f)
            cubicTo(cx + r * 0.68f, cy - r * 0.12f, cx + r * 0.68f, cy + r * 0.08f, cx + r * 0.48f, cy + r * 0.14f)
            lineTo(cx + r * 0.13f, cy + r * 0.22f)
            lineTo(cx - r * 0.08f, cy + r * 0.64f)
            cubicTo(cx - r * 0.18f, cy + r * 0.84f, cx - r * 0.39f, cy + r * 0.80f, cx - r * 0.43f, cy + r * 0.57f)
            close()
        }
        canvas.drawPath(mark, arrow)
        canvas.drawOval(cx - r * 0.23f, cy - r * 0.27f, cx - r * 0.11f, cy - r * 0.02f, eyes)
        canvas.drawOval(cx + r * 0.02f, cy - r * 0.24f, cx + r * 0.15f, cy + r * 0.01f, eyes)

        sphere.shader = null
        glow.shader = null
        ring.shader = null
    }
}
