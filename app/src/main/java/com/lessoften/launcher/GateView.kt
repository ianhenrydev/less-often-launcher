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
private val ground = Color.rgb(23, 25, 23)
private val Context.density get() = resources.displayMetrics.density

/** Full-screen countdown over a painting. The wait advances only while this is attached, and once it has begun. */
class GateView(context: Context, label: String, detail: String, quote: Quote, painting: Painting, private val finishLabel: String, cancelLabel: String,
    begin: () -> Unit, finish: () -> Unit, cancel: () -> Unit) : FrameLayout(context) {
    private val art = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    private val appIcon = ImageView(context).apply { visibility = GONE }
    private val countdown: TextView
    private val hint: TextView
    private val error: TextView
    private val actionButton: Button
    private var begun = false
    init {
        setBackgroundColor(ground)
        addView(art, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        // Keeps text readable at both ends and leaves the middle of the painting clear.
        addView(View(context).apply {
            background = GradientDrawable().apply {
                // Large text reaches the middle, so the clear band closes.
                val middle = if (context.resources.configuration.fontScale > 1.3f) 150 else 15
                setColors(intArrayOf(175, 160, middle, 170, 200).map { Color.argb(it, 14, 16, 14) }.toIntArray(),
                    floatArrayOf(0f, 0.3f, 0.46f, 0.62f, 1f))
                orientation = GradientDrawable.Orientation.TOP_BOTTOM
            }
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val scroll = ScrollView(context).apply { isFillViewport = true }
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28.dp, 28.dp, 28.dp, 24.dp)
        }
        scroll.addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        fun text(value: String, size: Float, color: Int = ink) = TextView(context).apply {
            text = value; textSize = size; setTextColor(color); setPadding(0, 6.dp, 0, 6.dp); setShadowLayer(4f * context.resources.displayMetrics.density, 0f, 0f, Color.argb(200, 14, 16, 14))
        }
        val soft = Color.rgb(205, 210, 198)
        val header = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(appIcon, LinearLayout.LayoutParams(36.dp, 36.dp).apply { marginEnd = 14.dp })
        header.addView(text(label, 26f), LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        column.addView(header)
        column.addView(text(detail, 13f, soft))
        countdown = text("", 64f).apply { fontFeatureSettings = "tnum" }
        column.addView(countdown)
        hint = text("", 17f); column.addView(hint)
        column.addView(Space(context), LinearLayout.LayoutParams(1, 0, 1f).apply { topMargin = 48.dp })
        column.addView(text(quote.text, 21f).apply { typeface = Typeface.SERIF; setLineSpacing(0f, 1.15f) })
        column.addView(text(quote.attribution, 13f, soft))
        error = text("", 15f).apply { visibility = GONE }; column.addView(error)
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
        actionButton = button(finishLabel, true) { if (begun) finish() else begin() }.apply { visibility = INVISIBLE }
        column.addView(actionButton, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = 10.dp; bottomMargin = 10.dp })
        column.addView(button(cancelLabel, false, cancel), LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        column.addView(text(painting.credit, 11f, soft))
        setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            scroll.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        isFocusableInTouchMode = true
    }
    /** Before the wait has [begun], the button starts it: [beginLabel]. Afterwards the button appears only at zero. */
    fun showWait(remaining: Long, begun: Boolean, beginLabel: String) {
        this.begun = begun
        keepScreenOn = begun
        val ready = begun && remaining == 0L
        val action = if (begun) finishLabel else beginLabel
        if (actionButton.text.toString() != action) actionButton.text = action
        val value = clockText(remaining)
        if (countdown.text.toString() != value) countdown.text = value
        val message = if (ready) "Ready, if you still want to." else "Do you really want to do this?"
        if (hint.text.toString() != message) hint.text = message
        val visible = if (ready || !begun) VISIBLE else INVISIBLE
        if (actionButton.visibility != visible) actionButton.visibility = visible
    }
    fun showError(message: String) { error.text = message; error.visibility = VISIBLE }
    fun setPainting(bitmap: Bitmap?) { if (bitmap != null) { art.setImageBitmap(bitmap); art.animate().alpha(1f).setDuration(600) } }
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
