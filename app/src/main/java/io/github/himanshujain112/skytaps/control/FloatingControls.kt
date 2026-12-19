package io.github.himanshujain112.skytaps.control

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.*
import io.github.himanshujain112.skytaps.R
import io.github.himanshujain112.skytaps.ui.NimbusView
import io.github.himanshujain112.skytaps.ui.NimbusView.Mood
import kotlin.math.abs
import kotlin.math.roundToInt

/** One focus-free accessory at the edge of the display. Only the bubble and mascot intercept touches. */
internal class FloatingControls(private val context: Context) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val ink = Color.rgb(29, 30, 54)
    private val purple = Color.rgb(96, 79, 235)
    private val red = Color.rgb(193, 41, 68)
    private val metrics get() = context.resources.displayMetrics
    private fun dp(n: Int) = (n * metrics.density).roundToInt()
    private fun pill(color: Int) = GradientDrawable().apply {
        cornerRadius = dp(21).toFloat()
        setColor(color)
    }
    private fun params() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START }
    private val position = params().apply { x = dp(4); y = dp(110) }
    private var onRight = true
    private val row = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
    }
    private val nimbus = NimbusView(context)
    private val handle = DragHandle(context).apply { addView(nimbus, dp(65), dp(65)) }
    private val bubble = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(7), dp(8), dp(7))
        background = pill(ink)
    }
    private val tail = View(context).apply { setBackgroundColor(ink); rotation = 45f }
    private val outline = View(context).apply {
        background = pill(Color.TRANSPARENT).apply { cornerRadius = dp(6).toFloat(); setStroke(dp(3), purple) }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private var canFold = false
    private var folded = false
    private val collapse = Runnable {
        if (canFold && row.isAttachedToWindow) {
            folded = true
            positionBubble()
        }
    }

    private fun highlight(bounds: String?) {
        if (outline.isAttachedToWindow) wm.removeViewImmediate(outline)
        if (bounds == null) return
        val r = Rect.unflattenFromString(bounds) ?: return
        if (r.isEmpty) return
        if (position.y + dp(200) > r.top && position.y < r.bottom) {
            position.y = if (r.centerY() > metrics.heightPixels / 2) dp(36)
                else (metrics.heightPixels - dp(275)).coerceAtLeast(0)
        }
        wm.addView(outline, params().apply {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            x = r.left
            y = r.top
            width = r.width()
            height = r.height()
        })
    }

    fun hide() {
        row.removeCallbacks(collapse)
        highlight(null)
        if (row.isAttachedToWindow) wm.removeViewImmediate(row)
        bubble.removeAllViews()
    }

    fun idle(speak: () -> Unit, type: () -> Unit, close: () -> Unit) =
        display(null, Mood.RESTING) {
            icon(R.drawable.ic_mic, "Speak", purple, speak)
            icon(R.drawable.ic_keyboard, "Type a command", ink, type)
            icon(R.drawable.ic_close, "Hide Nimbus", ink, close)
        }

    fun busy(status: String, stop: () -> Unit) = display(status, Mood.THINKING) {
        button("Stop", red, stop)
    }

    fun listening(text: String, stop: () -> Unit) = display(text, Mood.LISTENING) {
        addView(TextView(context).apply {
            setTextColor(Color.rgb(129, 243, 214))
            textSize = 13f
            setText(R.string.live_badge)
            gravity = Gravity.CENTER_VERTICAL
        }, dp(64), dp(44))
        button("Stop", red, stop)
    }

    fun review(label: String, bounds: String?, allow: () -> Unit, stop: () -> Unit) =
        display(label, Mood.ASKING, bounds) {
            button("Allow", purple, allow)
            button("Stop", red, stop)
        }

    fun result(text: String, done: () -> Unit) = display(text, Mood.HAPPY) {
        button("Done", purple, done)
    }

    private fun display(message: String?, mood: Mood, bounds: String? = null, actions: LinearLayout.() -> Unit) {
        row.removeCallbacks(collapse)
        highlight(bounds)
        nimbus.mood = mood
        canFold = mood == Mood.RESTING
        folded = false
        handle.contentDescription = if (canFold) "Nimbus, toggle controls" else "Nimbus, move to other edge"
        bubble.removeAllViews()
        if (message != null) {
            val label = TextView(context).apply {
                text = message
                textSize = 15f
                setTextColor(Color.WHITE)
                setPadding(dp(7), dp(4), dp(7), dp(9))
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }
            val scroll = ScrollView(context).apply { addView(label) }
            val width = dp(218).coerceAtMost((metrics.widthPixels - dp(116)).coerceAtLeast(dp(120)))
            label.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), 0)
            bubble.addView(scroll, width, label.measuredHeight.coerceAtMost(dp(124)))
        }
        bubble.addView(LinearLayout(context).apply { gravity = Gravity.CENTER; actions() })
        positionBubble()
        if (canFold) row.postDelayed(collapse, 5500)
    }

    private fun positionBubble() {
        // Keep the mascot attached while dragging so Android keeps dispatching touch events.
        if (handle.parent == null) row.addView(handle, dp(65), dp(65))
        row.removeView(tail)
        row.removeView(bubble)
        if (!folded) {
            row.addView(tail, if (onRight) 0 else 1, LinearLayout.LayoutParams(dp(12), dp(12)).apply {
                if (onRight) leftMargin = -dp(7) else rightMargin = -dp(7)
            })
            row.addView(bubble, if (onRight) 0 else 2)
        }
        position.gravity = Gravity.TOP or if (onRight) Gravity.END else Gravity.START
        if (!row.isAttachedToWindow) wm.addView(row, position) else wm.updateViewLayout(row, position)
    }

    private fun LinearLayout.icon(icon: Int, label: String, color: Int, action: () -> Unit) {
        addView(ImageButton(context).apply {
            background = pill(color)
            setImageResource(icon)
            contentDescription = label
            setOnClickListener { action() }
        }, dp(48), dp(48))
    }

    private fun LinearLayout.button(title: String, color: Int, action: () -> Unit) {
        addView(TextView(context).apply {
            background = pill(color)
            setTextColor(Color.WHITE)
            text = title
            textSize = 15f
            gravity = Gravity.CENTER
            setOnClickListener { isEnabled = false; action() }
        }, LinearLayout.LayoutParams(dp(81), dp(48)).apply { marginStart = dp(4) })
    }

    private inner class DragHandle(context: Context) : FrameLayout(context) {
        private var startX = 0f
        private var startY = 0f
        private var startTop = 0
        private var moved = false
        init { isClickable = true }

        override fun performClick(): Boolean {
            super.performClick()
            row.removeCallbacks(collapse)
            if (canFold) folded = !folded else onRight = !onRight
            positionBubble()
            return true
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    row.removeCallbacks(collapse)
                    startX = event.rawX
                    startY = event.rawY
                    startTop = position.y
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!moved && abs(event.rawX - startX) < dp(5) && abs(event.rawY - startY) < dp(5)) return true
                    moved = true
                    position.y = (startTop + event.rawY - startY).roundToInt()
                        .coerceIn(0, (metrics.heightPixels - row.height).coerceAtLeast(0))
                    val right = event.rawX > metrics.widthPixels / 2
                    if (right != onRight) {
                        onRight = right
                        positionBubble()
                    } else wm.updateViewLayout(row, position)
                }
                MotionEvent.ACTION_UP -> if (!moved) performClick()
            }
            return true
        }
    }
}
