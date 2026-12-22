package com.anas.deviceagent

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

/**
 * The design system for the app's own screens: one place for the palette, the type
 * scale, the glass surfaces, the states and the motion, so every screen is built the
 * same way. Nothing here is used by the lock screen, the Always-On screen or the
 * wallpapers - they keep drawing themselves exactly as they did.
 */
object Ui {
    // palette (dark glass, one accent: white; colour only carries state)
    val BG_TOP = 0xFF05070C.toInt()
    val BG_BOT = 0xFF030408.toInt()
    val TEXT = 0xFFEDF1F8.toInt()
    val DIM = 0xFF9AA4B4.toInt()
    val FAINT = 0xFF6B7280.toInt()
    val BLUE_DEEP = 0xFF2A63F0.toInt()
    val GREEN = 0xFF4ADE80.toInt()
    val GREEN_BG = 0xFF17321F.toInt()
    val RED = 0xFFF87171.toInt()
    val RED_BG = 0xFF2A1416.toInt()
    val AMBER = 0xFFFBBF24.toInt()
    val BLUE = 0xFF7DB2FF.toInt()

    // glass layers
    const val A_CARD = 0x12FFFFFF
    const val A_CARD2 = 0x1AFFFFFF
    const val A_TRACK = 0x0FFFFFFF
    const val A_SEL = 0x24FFFFFF
    const val A_STROKE = 0x16FFFFFF
    const val A_STROKE_SOFT = 0x10FFFFFF
    const val A_RIPPLE = 0x33FFFFFF
    const val HAIRLINE = 0x14FFFFFF

    /** Marks a view as a settings row, so a [Column] can gather rows into one card. */
    val ROW_TAG = Any()
    private val GROUP_TAG = Any()

    /**
     * A vertical container that gathers consecutive settings rows into one glass card
     * with hairline dividers between them, the way the new screens look. Screens keep
     * adding rows one by one; the grouping happens here.
     */
    class Column(c: Context) : LinearLayout(c) {
        init { orientation = VERTICAL }

        override fun addView(child: View, index: Int, params: ViewGroup.LayoutParams) {
            if (child.tag !== ROW_TAG) {
                super.addView(child, index, params)
                return
            }
            val last = if (childCount > 0) getChildAt(childCount - 1) else null
            if (last != null && last.tag === GROUP_TAG) {
                put(last as LinearLayout, child)
                return
            }
            val group = LinearLayout(context).apply {
                orientation = VERTICAL
                background = shape(24f, A_CARD, A_STROKE, 1f, context)
                clipToOutline = true
                tag = GROUP_TAG
            }
            super.addView(group, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            put(group, child)
        }

        private fun put(group: LinearLayout, row: View) {
            if (group.childCount > 0) {
                val line = View(context).apply { setBackgroundColor(HAIRLINE) }
                group.addView(line, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 1).apply {
                    marginStart = dp(context, 16f); marginEnd = dp(context, 16f)
                })
            }
            group.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    /** A glass card that also separates consecutive rows with a hairline. */
    class CardBox(c: Context, radiusDp: Float, fill: Int) : LinearLayout(c) {
        init {
            orientation = VERTICAL
            background = shape(radiusDp, fill, A_STROKE, 1f, c)
            clipToOutline = true
        }

        override fun addView(child: View, index: Int, params: ViewGroup.LayoutParams) {
            if (child.tag === ROW_TAG && childCount > 0) {
                val line = View(context).apply { setBackgroundColor(HAIRLINE) }
                super.addView(line, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 1).apply {
                    marginStart = dp(context, 16f); marginEnd = dp(context, 16f)
                })
            }
            super.addView(child, index, params)
        }
    }

    private var reg: Typeface? = null
    private var bold: Typeface? = null

    fun tf(c: Context, isBold: Boolean): Typeface {
        val cached = if (isBold) bold else reg
        if (cached != null) return cached
        val t = try {
            Typeface.createFromAsset(c.assets, if (isBold) "island_cairo_b.ttf" else "island_cairo_m.ttf")
        } catch (e: Throwable) {
            if (isBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        if (isBold) bold = t else reg = t
        return t
    }

    fun dp(c: Context, v: Float): Int = (v * c.resources.displayMetrics.density + 0.5f).toInt()
    fun dpi(c: Context, v: Int): Int = dp(c, v.toFloat())

    fun shape(radiusDp: Float, fill: Int, stroke: Int = 0, strokeDp: Float = 1f, c: Context? = null): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = if (c != null) dp(c, radiusDp).toFloat() else radiusDp
            setColor(fill)
            if (stroke != 0) setStroke(if (c != null) dp(c, strokeDp).coerceAtLeast(1) else strokeDp.toInt().coerceAtLeast(1), stroke)
        }

    /** Text with the design's type scale. */
    fun txt(c: Context, s: CharSequence, size: Float, color: Int = TEXT, isBold: Boolean = false): TextView =
        TextView(c).apply {
            text = s
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            setTextColor(color)
            typeface = tf(c, isBold)
            includeFontPadding = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
        }

    /** A press that answers: scale down on touch, spring back on release. No layout pass. */
    fun press(v: View, scale: Float = 0.97f) {
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> view.animate().scaleX(scale).scaleY(scale)
                    .setDuration(90).setInterpolator(DecelerateInterpolator()).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.animate().scaleX(1f).scaleY(1f)
                    .setDuration(230).setInterpolator(OvershootInterpolator(1.8f)).start()
            }
            false
        }
    }

    /** Glass surface + ripple, so a card or row that is tappable shows it. */
    fun surface(v: View, c: Context, radiusDp: Float, fill: Int, stroke: Int = A_STROKE, strokeDp: Float = 1f) {
        val content = shape(radiusDp, fill, stroke, strokeDp, c)
        val mask = shape(radiusDp, Color.WHITE, 0, 0f, c)
        v.background = RippleDrawable(ColorStateList.valueOf(A_RIPPLE), content, mask)
    }

    /** Disabled state: dimmed, not tappable, still readable. */
    fun enabled(v: View, on: Boolean) {
        v.isEnabled = on
        v.alpha = if (on) 1f else 0.38f
    }

    fun card(c: Context, padDp: Int = 16, radiusDp: Float = 24f, fill: Int = A_CARD): LinearLayout =
        CardBox(c, radiusDp, fill).apply {
            setPadding(dpi(c, padDp), dpi(c, padDp), dpi(c, padDp), dpi(c, padDp))
        }

    fun space(c: Context, hDp: Int): View = View(c).apply {
        layoutParams = LinearLayout.LayoutParams(1, dpi(c, hDp))
    }

    fun hspace(c: Context, wDp: Int): View = View(c).apply {
        layoutParams = LinearLayout.LayoutParams(dpi(c, wDp), 1)
    }

    /** Screen header: big title, one quiet line under it. */
    fun header(c: Context, title: String, sub: String?): LinearLayout =
        LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpi(c, 20), dpi(c, 18), dpi(c, 20), dpi(c, 10))
            addView(txt(c, title, 30f, TEXT, true))
            if (sub != null) {
                addView(space(c, 4))
                addView(txt(c, sub, 13.5f, DIM))
            }
        }

    fun section(c: Context, label: String): TextView =
        txt(c, label, 12f, FAINT).apply {
            setPadding(dpi(c, 6), dpi(c, 18), dpi(c, 6), dpi(c, 7))
        }

    /** A settings row: bold label, quiet line under it, chevron when it opens something. */
    fun row(c: Context, label: String, value: String? = null, onClick: (() -> Unit)? = null): LinearLayout {
        val row = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dpi(c, 72)
            setPadding(dpi(c, 16), dpi(c, 12), dpi(c, 16), dpi(c, 12))
            tag = ROW_TAG
        }
        if (onClick != null) {
            row.isClickable = true
            row.setOnClickListener { onClick() }
            row.background = RippleDrawable(ColorStateList.valueOf(A_RIPPLE), null, null)
            press(row, 0.985f)
        }
        val texts = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        texts.addView(txt(c, label, 15.5f, TEXT, true))
        if (!value.isNullOrEmpty()) {
            texts.addView(space(c, 3))
            texts.addView(txt(c, value, 12.5f, DIM).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        }
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (onClick != null) {
            row.addView(txt(c, "‹", 22f, FAINT).apply { gravity = Gravity.CENTER })
        }
        return row
    }

    fun primary(c: Context, label: String, onClick: () -> Unit): TextView =
        txt(c, label, 15.5f, 0xFFFFFFFF.toInt(), true).apply {
            gravity = Gravity.CENTER
            setPadding(dpi(c, 20), dpi(c, 15), dpi(c, 20), dpi(c, 15))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFF4E92FF.toInt(), BLUE_DEEP)).apply {
                cornerRadius = dp(c, 16f).toFloat()
            }
            isClickable = true
            setOnClickListener { onClick() }
            press(this)
        }

    fun ghost(c: Context, label: String, onClick: () -> Unit): TextView =
        txt(c, label, 15f, TEXT, true).apply {
            gravity = Gravity.CENTER
            setPadding(dpi(c, 18), dpi(c, 14), dpi(c, 18), dpi(c, 14))
            surface(this, c, 16f, A_CARD2, A_STROKE)
            isClickable = true
            setOnClickListener { onClick() }
            press(this)
        }

    fun danger(c: Context, label: String, onClick: () -> Unit): TextView =
        txt(c, label, 15f, RED, true).apply {
            gravity = Gravity.CENTER
            setPadding(dpi(c, 18), dpi(c, 14), dpi(c, 18), dpi(c, 14))
            surface(this, c, 999f, RED_BG, 0x33F87171)
            isClickable = true
            setOnClickListener { onClick() }
            press(this)
        }

    /** Segmented control. Re-renders itself so the selected segment always shows. */
    fun seg(c: Context, items: List<String>, selected: Int, onPick: (Int) -> Unit): LinearLayout {
        val track = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            background = shape(999f, A_TRACK, A_STROKE_SOFT, 1f, c)
            setPadding(dpi(c, 4), dpi(c, 4), dpi(c, 4), dpi(c, 4))
        }
        items.forEachIndexed { i, label ->
            val sel = i == selected
            val t = txt(c, label, 13.5f, if (sel) TEXT else FAINT, sel).apply {
                gravity = Gravity.CENTER
                setPadding(dpi(c, 8), dpi(c, 9), dpi(c, 8), dpi(c, 9))
                if (sel) background = shape(999f, 0x3D4E92FF, 0x5A6EA8FF, 1f, c)
                isClickable = true
                setOnClickListener {
                    if (i == selected) return@setOnClickListener
                    onPick(i)
                }
                press(this, 0.94f)
            }
            track.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        return track
    }

    fun switchRow(c: Context, label: String, sub: String?, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        val row = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dpi(c, 72)
            setPadding(dpi(c, 16), dpi(c, 12), dpi(c, 16), dpi(c, 12))
            tag = ROW_TAG
        }
        val texts = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(txt(c, label, 15.5f, TEXT, true))
        if (!sub.isNullOrEmpty()) {
            texts.addView(space(c, 3))
            texts.addView(txt(c, sub, 12.5f, DIM))
        }
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sw = Switch(c).apply {
            isChecked = checked
            thumbTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
            trackTintList = ColorStateList.valueOf(if (checked) 0xFF3E7BFF.toInt() else 0x33FFFFFF)
            setOnCheckedChangeListener { _, on ->
                thumbTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
                trackTintList = ColorStateList.valueOf(if (on) 0xFF3E7BFF.toInt() else 0x33FFFFFF)
                onChange(on)
            }
        }
        row.addView(sw)
        row.isClickable = true
        row.background = RippleDrawable(ColorStateList.valueOf(A_RIPPLE), null, null)
        row.setOnClickListener { sw.isChecked = !sw.isChecked }
        return row
    }

    fun slider(c: Context, label: String, min: Int, max: Int, value: Int, fmt: (Int) -> String, onChange: (Int) -> Unit): LinearLayout {
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpi(c, 16), dpi(c, 14), dpi(c, 16), dpi(c, 10))
            tag = ROW_TAG
        }
        val head = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val name = txt(c, label, 14.5f, TEXT, true)
        val valTxt = txt(c, fmt(value), 13f, DIM)
        head.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(valTxt)
        box.addView(head)
        val bar = SeekBar(c).apply {
            this.max = (max - min).coerceAtLeast(1)
            progress = (value - min).coerceIn(0, this.max)
            progressTintList = ColorStateList.valueOf(0xFF4E92FF.toInt())
            thumbTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val v = p + min
                    valTxt.text = fmt(v)
                    onChange(v)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        box.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return box
    }

    fun badge(c: Context, label: String, fg: Int, bg: Int): TextView =
        txt(c, label, 11.5f, fg, true).apply {
            setPadding(dpi(c, 9), dpi(c, 4), dpi(c, 9), dpi(c, 4))
            background = shape(999f, bg, 0, 0f, c)
        }

    /** Empty / loading / error, all the same shape so a screen never shows a blank hole. */
    fun stateBox(c: Context, mark: String, title: String, body: String, action: String? = null, onAction: (() -> Unit)? = null): LinearLayout {
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dpi(c, 24), dpi(c, 34), dpi(c, 24), dpi(c, 34))
            background = shape(24f, A_CARD, A_STROKE_SOFT, 1f, c)
        }
        box.addView(txt(c, mark, 26f, FAINT).apply { gravity = Gravity.CENTER })
        box.addView(space(c, 10))
        box.addView(txt(c, title, 16f, TEXT, true).apply { gravity = Gravity.CENTER })
        box.addView(space(c, 6))
        box.addView(txt(c, body, 13f, DIM).apply { gravity = Gravity.CENTER })
        if (action != null && onAction != null) {
            box.addView(space(c, 16))
            box.addView(ghost(c, action) { onAction() })
        }
        return box
    }

    fun field(c: Context, hint: String, value: String, secret: Boolean = false, ltr: Boolean = true): EditText =
        EditText(c).apply {
            this.hint = hint
            setText(value)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(TEXT)
            setHintTextColor(FAINT)
            typeface = tf(c, false)
            includeFontPadding = false
            setPadding(dpi(c, 16), dpi(c, 13), dpi(c, 16), dpi(c, 13))
            background = shape(16f, A_TRACK, A_STROKE, 1f, c)
            maxLines = 1
            if (secret) inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            if (ltr) {
                textDirection = View.TEXT_DIRECTION_LTR
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
            }
        }

    /** Fade + rise, used for bubbles and cards arriving. Cheap: alpha and translation only. */
    fun enter(v: View, delay: Long = 0L, riseDp: Int = 10) {
        val d = dp(v.context, riseDp.toFloat()).toFloat()
        v.alpha = 0f
        v.translationY = d
        v.animate().alpha(1f).translationY(0f).setStartDelay(delay)
            .setDuration(220).setInterpolator(DecelerateInterpolator()).start()
    }

    fun scrollBody(c: Context, content: View): ScrollView =
        ScrollView(c).apply {
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

    fun col(c: Context): LinearLayout = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }

    fun pad(c: Context, v: View, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0): View {
        v.setPadding(dpi(c, l), dpi(c, t), dpi(c, r), dpi(c, b))
        return v
    }

    fun imageCircle(c: Context, mark: String, size: Int = 36): TextView =
        txt(c, mark, 15f, TEXT, true).apply {
            gravity = Gravity.CENTER
            background = shape(999f, A_CARD2, A_STROKE, 1f, c)
            layoutParams = LinearLayout.LayoutParams(dpi(c, size), dpi(c, size))
        }

    fun bar(c: Context, heightDp: Int, fill: Int): View = View(c).apply {
        background = shape(999f, fill, 0, 0f, c)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpi(c, heightDp))
    }

    fun divider(c: Context): View = View(c).apply {
        setBackgroundColor(0x14FFFFFF)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply {
            topMargin = dpi(c, 12); bottomMargin = dpi(c, 12)
        }
    }

    fun keyValue(c: Context, k: String, v: String): LinearLayout =
        LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dpi(c, 5), 0, dpi(c, 5))
            addView(txt(c, k, 13f, DIM), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(txt(c, v, 13f, TEXT, true))
        }

    fun lpFull(c: Context, topDp: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dpi(c, topDp)
        }

    fun fillWidth(v: View, c: Context, topDp: Int = 0): View {
        v.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dpi(c, topDp)
        }
        return v
    }
}
