package com.lessoften.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.*
import android.widget.*

private val ink = Color.rgb(230, 232, 223)
private val muted = Color.rgb(167, 175, 161)
private val ground = Color.rgb(23, 25, 23)
private val Context.density get() = resources.displayMetrics.density

/** Full-screen countdown. The wait advances only while this is attached. */
class GateView(context: Context, label: String, quote: Quote, sessionsToday: Int?, sessionMillis: Long, start: () -> Unit, cancel: () -> Unit) : ScrollView(context) {
    private val appIcon = ImageView(context).apply { visibility = GONE }
    private val countdown: TextView
    private val hint: TextView
    private val error: TextView
    private val startButton: Button
    private val startLabel = "Start ${sessionMillis / 60_000}-minute session"
    init {
        setBackgroundColor(ground)
        isFillViewport = true
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28.dp, 32.dp, 28.dp, 24.dp)
        }
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        fun text(value: String, size: Float, color: Int = ink) = TextView(context).apply {
            text = value; textSize = size; setTextColor(color); setPadding(0, 6.dp, 0, 6.dp)
        }
        fun spacer() = column.addView(Space(context), LinearLayout.LayoutParams(1, 0, 1f))
        val header = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(appIcon, LinearLayout.LayoutParams(36.dp, 36.dp).apply { marginEnd = 14.dp })
        header.addView(text(label, 26f), LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        column.addView(header)
        column.addView(text("One session opens every Restricted app", 13f, muted))
        if (sessionsToday != null) column.addView(text("$sessionsToday ${if (sessionsToday == 1) "session" else "sessions"} started today", 13f, muted))
        countdown = text("", 64f).apply { fontFeatureSettings = "tnum" }
        column.addView(countdown, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = 20.dp })
        hint = text("", 14f, muted); column.addView(hint)
        spacer()
        column.addView(text(quote.text, 23f).apply { typeface = Typeface.SERIF; setLineSpacing(0f, 1.15f) })
        column.addView(text(quote.attribution, 13f, muted))
        spacer()
        error = text("", 15f); column.addView(error)
        fun button(label: String, prominent: Boolean, action: () -> Unit) = Button(context).apply {
            text = label; isAllCaps = false; minHeight = 48.dp
            setTextColor(if (prominent) ground else ink)
            backgroundTintList = null
            fun shape(fill: Int) = GradientDrawable().apply { setColor(fill); cornerRadius = 12.dp.toFloat() }
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), shape(Color.rgb(125, 143, 116)))
                addState(intArrayOf(android.R.attr.state_focused), shape(Color.rgb(125, 143, 116)))
                addState(intArrayOf(), shape(if (prominent) Color.rgb(166, 183, 154) else Color.rgb(35, 42, 34)))
            }
            setOnClickListener { action() }
        }
        // Invisible rather than absent, so finishing the wait does not move the quote.
        startButton = button(startLabel, true, start).apply { visibility = INVISIBLE }
        column.addView(startButton, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = 10.dp })
        column.addView(button("Go Home", false, cancel), LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        isFocusableInTouchMode = true
    }
    fun showWait(remaining: Long) {
        val ready = remaining == 0L
        val value = clockText(remaining)
        if (countdown.text.toString() != value) countdown.text = value
        val message = if (ready) "Ready when you are." else "The wait only counts down on this screen."
        if (hint.text.toString() != message) hint.text = message
        val visible = if (ready) VISIBLE else INVISIBLE
        if (startButton.visibility != visible) startButton.visibility = visible
    }
    fun showError(message: String) { error.text = message }
    fun setAppIcon(bitmap: Bitmap?) { if (bitmap != null) { appIcon.setImageBitmap(bitmap); appIcon.visibility = VISIBLE } }
    private val Int.dp get() = (this * context.density).toInt()
}

/** Time left in the session, drawn over Restricted apps. Its window never takes touches or focus. */
class SessionPill(context: Context) : TextView(context) {
    init {
        val pad = (10 * context.density).toInt()
        setPadding(pad, pad / 4, pad, pad / 4)
        textSize = 13f; fontFeatureSettings = "tnum"; setTextColor(ink)
        background = GradientDrawable().apply { setColor(Color.argb(215, 23, 25, 23)); cornerRadius = 100 * context.density }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    fun showTime(millis: Long) { val value = clockText(millis); if (text.toString() != value) text = value }
}
