package io.github.himanshujain112.skytaps.ui

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import androidx.core.graphics.withSave
import kotlin.math.min
import kotlin.math.sin

/** The same cloud companion appears on the home screen and in the accessibility overlay. */
class NimbusView(context: Context) : View(context) {
    enum class Mood { RESTING, LISTENING, THINKING, ASKING, HAPPY }
    var mood = Mood.RESTING
        set(value) {
            if (field != value) { field = value; invalidate() }
        }

    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val outline = Color.rgb(61, 48, 139)
    private val face = Color.rgb(40, 33, 101)
    private val ice = Color.rgb(127, 245, 217)
    private val fluff = Path().apply {
        moveTo(32f, 84f)
        cubicTo(18f, 85f, 9f, 76f, 9f, 63f)
        cubicTo(9f, 54f, 13f, 48f, 20f, 44f)
        cubicTo(19f, 32f, 28f, 25f, 38f, 25f)
        cubicTo(43f, 15f, 55f, 11f, 66f, 17f)
        cubicTo(72f, 20f, 76f, 26f, 77f, 34f)
        cubicTo(88f, 35f, 95f, 44f, 93f, 55f)
        cubicTo(102f, 71f, 87f, 88f, 71f, 84f)
        cubicTo(65f, 94f, 44f, 97f, 32f, 84f)
        close()
    }
    private val cloud = LinearGradient(50f, 39f, 50f, 92f, Color.WHITE, Color.rgb(200, 202, 255), Shader.TileMode.CLAMP)
    private val headset = Path().apply { moveTo(14f, 62f); cubicTo(7f, 2f, 94f, -4f, 90f, 60f) }
    private val smile = Path().apply { moveTo(45f, 66f); quadTo(51f, 74f, 57f, 66f) }
    private val star = Path().apply {
        moveTo(81f, 3f); quadTo(83f, 17f, 96f, 18f); quadTo(83f, 20f, 81f, 33f)
        quadTo(79f, 20f, 66f, 18f); quadTo(79f, 17f, 81f, 3f); close()
    }
    private val headphones = LinearGradient(4f, 49f, 22f, 76f, Color.rgb(152, 144, 255),
        Color.rgb(97, 77, 228), Shader.TileMode.CLAMP)
    private val blink = Runnable { invalidate() }

    private fun paint(color: Int, line: Float = 0f, gradient: Shader? = null): Paint = pen.apply {
        shader = gradient
        this.color = color
        style = if (line > 0) Paint.Style.STROKE else Paint.Style.FILL
        strokeWidth = line
    }

    override fun onDraw(canvas: Canvas) = canvas.withSave {
        val time = SystemClock.uptimeMillis()
        val phase = time % 4600
        val speaking = mood == Mood.LISTENING || mood == Mood.THINKING
        val scale = min(width, height) / 108f
        translate((width - 104 * scale) / 2f, (height - 100 * scale) / 2f)
        scale(scale, scale)
        if (mood == Mood.ASKING) rotate(-7f, 52f, 50f)
        drawPath(fluff, paint(Color.WHITE, 8f))
        drawPath(fluff, paint(Color.WHITE, gradient = cloud))
        drawPath(fluff, paint(outline, 3f))
        drawPath(headset, paint(outline, 8f))
        drawPath(headset, paint(Color.rgb(138, 119, 247), 3.3f))
        for (side in 0..1) {
            withSave {
                if (side == 1) scale(-1f, 1f, 52f, 50f)
                rotate(6f, 12f, 60f)
                drawRoundRect(3f, 45f, 18f, 72f, 7f, 7f, paint(Color.WHITE, 7f))
                drawRoundRect(3f, 45f, 18f, 72f, 7f, 7f, paint(Color.WHITE, gradient = headphones))
                drawRoundRect(3f, 45f, 18f, 72f, 7f, 7f, paint(outline, 3.5f))
                drawLine(9f, 51f, 9f, 57f, paint(ice, 3f))
            }
            val x = if (side == 0) 36f else 68f
            val y = if (mood == Mood.ASKING && side == 1) 51f else 54f
            if (phase < 140L || mood == Mood.HAPPY) {
                drawArc(x-5f, y-2f, x+5f, y+7f, 195f, 150f, false, paint(face, 3.8f))
            } else {
                drawOval(x-5f, y-7.5f, x+5f, y+7.5f, paint(face))
                drawCircle(x-1.5f, y-3f, 1.8f, paint(Color.WHITE))
            }
            val cheek = if (side == 0) 28f else 76f
            drawOval(cheek-5.5f, 63f, cheek+5.5f, 69f, paint(Color.rgb(255, 172, 192)))
        }
        if (speaking) {
            for (i in -1..1) {
                val h = 2f + 2.4f * (1 + sin(time / 155.0 + i * 2)).toFloat()
                drawLine(52f + i * 5, 69f-h, 52f + i * 5, 69f+h, paint(face, 3.2f))
            }
        } else drawPath(smile, paint(face, 3.6f))
        drawPath(star, paint(outline, 5f))
        drawPath(star, paint(ice))
        removeCallbacks(blink)
        postDelayed(blink, if (speaking) 80L else if (phase < 140L) 145L - phase else 4605L - phase)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(blink)
        super.onDetachedFromWindow()
    }
}
