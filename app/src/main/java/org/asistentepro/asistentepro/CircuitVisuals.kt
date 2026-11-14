package org.asistentepro.asistentepro

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.view.View
import kotlin.math.*

/** Native canvas graphics; no video, bitmap sequence or web runtime. */
internal class CircuitSurface(private val density: Float) : Drawable() {
    var phase = VoicePhase.Idle
    var error = false
    var progress = .22f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val track = Path()
    private val beam = Path()
    private val measure = PathMeasure()
    private val area = RectF()
    private val point = FloatArray(2)
    private var fill: Shader? = null
    private var spectrum: Shader? = null
    override fun onBoundsChange(bounds: Rect) {
        area.set(bounds); area.inset(2f * density, 2f * density)
        track.reset(); track.addRoundRect(area, min(34f * density, area.height() / 2), min(34f * density, area.height() / 2), Path.Direction.CW); measure.setPath(track, false)
        fill = LinearGradient(0f, 0f, bounds.width().toFloat(), bounds.height().toFloat(), intArrayOf(Color.rgb(21, 27, 42), Color.rgb(8, 11, 21)), null, Shader.TileMode.CLAMP)
        spectrum = LinearGradient(0f, 0f, bounds.width().toFloat(), 0f, intArrayOf(Color.rgb(56, 218, 255), Color.rgb(131, 139, 255), Color.rgb(181, 121, 255)), null, Shader.TileMode.CLAMP)
    }
    override fun draw(canvas: Canvas) {
        paint.shader = fill; paint.style = Paint.Style.FILL; paint.alpha = 246; canvas.drawPath(track, paint)
        paint.shader = null; paint.style = Paint.Style.STROKE; paint.strokeWidth = density; paint.color = Color.rgb(88, 108, 148); paint.alpha = 140; canvas.drawPath(track, paint)
        paint.strokeWidth = density * .7f; paint.color = Color.rgb(78, 144, 190); paint.alpha = 65
        val y = area.top + 5 * density
        for (side in 0..1) {
            val x = area.left + area.width() * if (side == 0) .24f else .65f
            beam.reset(); beam.moveTo(x, y); beam.lineTo(x + 18 * density, y); beam.lineTo(x + 22 * density, y + 3 * density); beam.lineTo(x + 44 * density, y + 3 * density)
            canvas.drawPath(beam, paint); paint.style = Paint.Style.FILL; canvas.drawCircle(x, y, density * 1.4f, paint); paint.style = Paint.Style.STROKE
        }
        val length = measure.length
        if (length <= 0f) return
        val start = (progress * length) % length
        val span = length * if (phase == VoicePhase.Thinking) .22f else .12f
        beam.reset(); measure.getSegment(start, min(start + span, length), beam, true)
        if (start + span > length) measure.getSegment(0f, start + span - length, beam, true)
        paint.shader = if (error) null else spectrum; paint.color = Color.rgb(255, 191, 128)
        paint.strokeCap = Paint.Cap.ROUND; paint.strokeWidth = 6 * density; paint.alpha = if (phase == VoicePhase.Idle) 24 else 40; canvas.drawPath(beam, paint)
        paint.strokeWidth = 1.6f * density; paint.alpha = if (phase == VoicePhase.Idle) 145 else 245; canvas.drawPath(beam, paint)
        measure.getPosTan((start + span) % length, point, null)
        paint.shader = null; paint.style = Paint.Style.FILL; paint.color = if (error) Color.rgb(255, 192, 139) else Color.rgb(150, 234, 255)
        paint.alpha = 32; canvas.drawCircle(point[0], point[1], 5 * density, paint)
        paint.alpha = 240; canvas.drawCircle(point[0], point[1], 1.8f * density, paint)
    }
    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

internal class CircuitCore(context: Context) : View(context) {
    var phase = VoicePhase.Idle
    var progress = .22f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val radius = min(cx, cy) * .85f
        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(cx, cy, radius, intArrayOf(Color.rgb(35, 57, 88), Color.rgb(10, 16, 28)), null, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, radius, paint)
        val pulse = sin(progress * (Math.PI * 2).toFloat() * if (phase == VoicePhase.Speaking) 3 else 2) * .04f
        paint.shader = null; paint.style = Paint.Style.STROKE; paint.strokeWidth = radius * .035f; paint.color = Color.rgb(73, 104, 145)
        canvas.drawCircle(cx, cy, radius * .82f, paint)
        paint.shader = SweepGradient(cx, cy, intArrayOf(Color.rgb(43, 214, 255), Color.rgb(162, 112, 255), Color.rgb(43, 214, 255)), null)
        canvas.save(); canvas.rotate(progress * 360, cx, cy)
        paint.strokeWidth = radius * .06f; canvas.drawArc(cx - radius * .82f, cy - radius * .82f, cx + radius * .82f, cy + radius * .82f, 12f, if (phase == VoicePhase.Thinking) 242f else 95f, false, paint)
        for (i in 0..3) {
            val angle = i * (Math.PI / 2).toFloat()
            paint.style = Paint.Style.FILL; canvas.drawCircle(cx + cos(angle) * radius * .82f, cy + sin(angle) * radius * .82f, radius * .055f, paint)
        }
        canvas.restore()
        paint.shader = LinearGradient(cx - radius, cy, cx + radius, cy + radius, intArrayOf(Color.rgb(68, 226, 255), Color.rgb(109, 126, 255), Color.rgb(191, 128, 255)), null, Shader.TileMode.CLAMP)
        paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND; paint.strokeWidth = radius * (.19f + pulse)
        val r = radius * .42f
        path.reset(); path.moveTo(cx - r, cy - r); path.cubicTo(cx + r * .3f, cy - r * 1.1f, cx - r * .3f, cy + r * 1.1f, cx + r, cy + r); canvas.drawPath(path, paint)
        path.reset(); path.moveTo(cx + r, cy - r); path.cubicTo(cx + r * 1.1f, cy + r * .2f, cx - r * 1.1f, cy - r * .2f, cx - r, cy + r); canvas.drawPath(path, paint)
        paint.shader = null
    }
}

internal class CapsuleIcon(private val kind: String, tint: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tint; strokeWidth = 1.8f; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    override fun draw(canvas: Canvas) {
        canvas.save(); canvas.translate(bounds.left.toFloat(), bounds.top.toFloat()); canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
        when (kind) {
            "expand", "collapse" -> { val a = if (kind == "expand") 14f else 10f; val b = if (kind == "expand") 10f else 14f; canvas.drawLine(8f, a, 12f, b, paint); canvas.drawLine(12f, b, 16f, a, paint) }
            "close" -> { canvas.drawLine(7f, 7f, 17f, 17f, paint); canvas.drawLine(17f, 7f, 7f, 17f, paint) }
            "stop" -> { paint.style = Paint.Style.FILL; canvas.drawRoundRect(7f, 7f, 17f, 17f, 2f, 2f, paint) }
            else -> {
                canvas.drawRoundRect(9f, 3f, 15f, 14f, 3f, 3f, paint); canvas.drawArc(6f, 7f, 18f, 18f, 0f, 180f, false, paint)
                canvas.drawLine(12f, 18f, 12f, 21f, paint); canvas.drawLine(9f, 21f, 15f, 21f, paint)
            }
        }
        canvas.restore()
    }
    override fun getIntrinsicWidth() = 24
    override fun getIntrinsicHeight() = 24
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

internal data class CapsuleOffset(val x: Int, val y: Int)
internal object CapsulePlacement {
    fun clamp(x: Int, y: Int, screenWidth: Int, screenHeight: Int, width: Int, height: Int, margin: Int): CapsuleOffset {
        val horizontal = ((screenWidth - width) / 2 - margin).coerceAtLeast(0)
        val vertical = (screenHeight - height - margin).coerceAtLeast(margin)
        return CapsuleOffset(x.coerceIn(-horizontal, horizontal), y.coerceIn(margin, vertical))
    }
}
