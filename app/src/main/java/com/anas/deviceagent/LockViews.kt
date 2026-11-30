package com.anas.deviceagent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.Interpolator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Spring interpolator for iOS-like spring animations (cubic-bezier(0.16, 1, 0.3, 1) equivalent) */
class SpringInterpolator : Interpolator {
    override fun getInterpolation(t: Float): Float {
        // Approximation of cubic-bezier(0.16, 1, 0.3, 1)
        // Using a spring physics approximation
        if (t <= 0f) return 0f
        if (t >= 1f) return 1f
        val overshoot = 1.15
        return 1f - Math.pow(2.0, -10.0 * t).toFloat() * Math.sin((t - overshoot / 4.0) * (2.0 * Math.PI) / overshoot).toFloat()
    }
}

/**
 * Liquid Glass (Glassmorphism) drawing utilities.
 * Reduced blur, layered gradients for depth, iOS 26 style.
 */
object LiquidGlass {
    /** Base glass alpha (0-255) - reduced from heavy blur */
    private const val BASE_ALPHA = 40
    /** Highlight top alpha */
    private const val HIGHLIGHT_TOP_ALPHA = 55
    /** Highlight bottom alpha */
    private const val HIGHLIGHT_BOTTOM_ALPHA = 8
    /** Border alpha */
    private const val BORDER_ALPHA = 75
    /** Shadow alpha */
    private const val SHADOW_ALPHA = 60
    /** Inner glow alpha */
    private const val INNER_GLOW_ALPHA = 25

    /** Draws the liquid glass background with layered gradients (no heavy blur bitmap) */
    fun drawGlassBackground(
        canvas: Canvas,
        rect: RectF,
        radius: Float,
        alpha: Int = 255,
        blurBitmap: Bitmap? = null,
        dstRect: RectF? = null,
        inPaint: Paint? = null,
        darkOverlayAlpha: Int = 35
    ) {
        val sc = canvas.saveLayerAlpha(rect.left - 2, rect.top - 2, rect.right + 2, rect.bottom + 2, alpha)

        // 1. Base white fill
        val baseFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawRoundRect(rect, radius, radius, baseFill)

        // 2. Blur bitmap if provided (subtle)
        if (blurBitmap != null && dstRect != null && inPaint != null) {
            canvas.drawBitmap(blurBitmap, null, dstRect, inPaint)
        }

        // 3. Dark overlay for contrast/readability
        val darkPaint = Paint().apply {
            color = Color.argb((darkOverlayAlpha * alpha / 255).coerceIn(0, 255), 12, 14, 18)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
        }
        canvas.drawRect(rect, darkPaint)

        // 4. Top highlight gradient (main glass shine)
        val highlightPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP) }
        highlightPaint.shader = LinearGradient(
            0f, rect.top, 0f, rect.bottom,
            intArrayOf(
                Color.argb((HIGHLIGHT_TOP_ALPHA * alpha / 255).coerceIn(0, 255), 255, 255, 255),
                Color.argb((HIGHLIGHT_BOTTOM_ALPHA * alpha / 255).coerceIn(0, 255), 255, 255, 255)
            ),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, radius, radius, highlightPaint)

        // 5. Inner top glow (thin bright line at top)
        val innerGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
            color = Color.argb((INNER_GLOW_ALPHA * alpha / 255).coerceIn(0, 255), 255, 255, 255)
        }
        val innerRect = RectF(rect.left + 1, rect.top + 1, rect.right - 1, rect.top + radius * 0.6f)
        canvas.drawRoundRect(innerRect, radius - 1, radius - 1, innerGlow)

        // 6. Border
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.3f
            color = Color.argb((BORDER_ALPHA * alpha / 255).coerceIn(0, 255), 235, 240, 250)
        }
        canvas.drawRoundRect(rect, radius, radius, borderPaint)

        canvas.restoreToCount(sc)
    }

    /** Draws a subtle drop shadow behind the glass element */
    fun drawGlassShadow(
        canvas: Canvas,
        rect: RectF,
        radius: Float,
        alpha: Int = 255,
        elevation: Float = 8f,
        yOffset: Float = 4f
    ) {
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb((SHADOW_ALPHA * alpha / 255).coerceIn(0, 255), 0, 0, 0)
            maskFilter = BlurMaskFilter(elevation, BlurMaskFilter.Blur.NORMAL)
        }
        val shadowRect = RectF(
            rect.left, rect.top + yOffset,
            rect.right, rect.bottom + yOffset
        )
        canvas.drawRoundRect(shadowRect, radius, radius, shadowPaint)
    }

    /** Draws the liquid glass button background (for torch/camera) */
    fun drawGlassButton(
        canvas: Canvas,
        rect: RectF,
        radius: Float,
        alpha: Int = 255,
        isActive: Boolean = false,
        blurBitmap: Bitmap? = null,
        dstRect: RectF? = null,
        inPaint: Paint? = null
    ) {
        val sc = canvas.saveLayerAlpha(rect.left - 2, rect.top - 2, rect.right + 2, rect.bottom + 2, alpha)

        // Base fill
        val baseFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawRoundRect(rect, radius, radius, baseFill)

        // Blur bitmap (subtle)
        if (blurBitmap != null && dstRect != null && inPaint != null) {
            canvas.drawBitmap(blurBitmap, null, dstRect, inPaint)
        }

        // Dark overlay - slightly more for active state
        val darkAlpha = if (isActive) 50 else 35
        val darkPaint = Paint().apply {
            color = Color.argb((darkAlpha * alpha / 255).coerceIn(0, 255), 12, 14, 18)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
        }
        canvas.drawRect(rect, darkPaint)

        // Highlight gradient
        val highlightPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP) }
        highlightPaint.shader = LinearGradient(
            0f, rect.top, 0f, rect.bottom,
            intArrayOf(
                Color.argb((60 * alpha / 255).coerceIn(0, 255), 255, 255, 255),
                Color.argb((10 * alpha / 255).coerceIn(0, 255), 255, 255, 255)
            ),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, radius, radius, highlightPaint)

        // Inner top glow
        val innerGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.2f
            color = Color.argb((30 * alpha / 255).coerceIn(0, 255), 255, 255, 255)
        }
        val innerRect = RectF(rect.left + 1, rect.top + 1, rect.right - 1, rect.top + radius * 0.5f)
        canvas.drawRoundRect(innerRect, radius - 1, radius - 1, innerGlow)

        // Border - brighter for active
        val borderAlpha = if (isActive) 100 else 75
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.2f
            color = Color.argb((borderAlpha * alpha / 255).coerceIn(0, 255), 235, 240, 250)
        }
        canvas.drawRoundRect(rect, radius, radius, borderPaint)

        canvas.restoreToCount(sc)
    }

    /** Interpolator for staggered entrance animations */
    const val ENTRANCE_INTERPOLATOR = "cubic-bezier(0.16, 1, 0.3, 1)"
    const val ENTRANCE_DURATION_MS = 600L
    const val STAGGER_DELAY_MS = 80L
}

/** Everything is drawn in a 720x1600 design space, scaled to cover the screen (same crop as the photo). */
object LockDesign {
    const val W = 720f
    const val H = 1600f
    fun scale(w: Int, h: Int) = Math.max(w / W, h / H)
    fun apply(c: Canvas, w: Int, h: Int) {
        val s = scale(w, h)
        c.translate((w - W * s) / 2f, (h - H * s) / 2f)
        c.scale(s, s)
    }
}

class LockPhotoView(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.FILTER_BITMAP_FLAG)
    override fun onDraw(c: Canvas) {
        val b = LockAssets.photo ?: run { c.drawColor(Color.BLACK); return }
        c.save(); LockDesign.apply(c, width, height); c.drawBitmap(b, 0f, 0f, p); c.restore()
    }
}

/** His outline glow and the cut-out. */
class LockFigureView(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.FILTER_BITMAP_FLAG)
    private val gp = Paint(Paint.FILTER_BITMAP_FLAG).apply { color = Color.argb(70, 225, 232, 245) }
    override fun onDraw(c: Canvas) {
        val cut = LockAssets.cut ?: return
        c.save(); LockDesign.apply(c, width, height)
        LockAssets.glow?.let { c.drawBitmap(it, 0f, 0f, gp) }
        c.drawBitmap(cut, 0f, 0f, p)
        c.restore()
    }
}

/** The giant clock with real blurred glass, and the date above it. Static, so it is drawn once a minute. */
class LockClockView(ctx: Context, private val dateOnly: Boolean = false) : View(ctx) {
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = try { Typeface.createFromAsset(ctx.assets, "clock_font.otf") } catch (e: Throwable) { Typeface.create("sans-serif-condensed", Typeface.NORMAL) }; textSize = 400f }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val inP = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN) }
    private val atop = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
    private val tint = Paint().apply { color = Color.argb(34, 255, 255, 255); xfermode = atop }
    private val grad = Paint().apply { xfermode = atop }
    private val hi = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 7f; color = Color.argb(215, 255, 255, 255); xfermode = atop }
    private val lo = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 9f; color = Color.argb(110, 0, 0, 0); xfermode = atop }
    private val hair = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.8f; color = Color.argb(150, 255, 255, 255) }
    private val datePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 255, 255, 255); textSize = 36f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); textAlign = Paint.Align.CENTER
        setShadowLayer(6f, 0f, 2f, Color.argb(120, 0, 0, 0))
    }
    private var path = Path(); private var pathFor = ""
    private val dst = RectF(0f, 0f, LockDesign.W, LockDesign.H)
    private val target = RectF(38f, 235f, 682f, 800f)

    private fun timeText(): String = SimpleDateFormat("h:mm", Locale.US).format(Date())

    private fun buildPath(txt: String) {
        if (txt == pathFor) return
        val pth = Path(); tp.getTextPath(txt, 0, txt.length, 0f, 0f, pth)
        val b = RectF(); pth.computeBounds(b, true)
        val m = Matrix(); m.setRectToRect(b, target, Matrix.ScaleToFit.FILL); pth.transform(m)
        path = pth; pathFor = txt
        grad.shader = LinearGradient(0f, target.top, 0f, target.bottom, Color.argb(70, 255, 255, 255), Color.argb(0, 255, 255, 255), Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        c.save(); LockDesign.apply(c, width, height)
        if (dateOnly) {
            val d = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date())
            c.drawText(d, LockDesign.W / 2f, 178f, datePaint)
        } else {
            buildPath(timeText())
            val blur = LockAssets.blurP
            val sc = c.saveLayer(0f, 0f, LockDesign.W, LockDesign.H, null)
            c.drawPath(path, fill)
            if (blur != null) c.drawBitmap(blur, null, dst, inP)
            c.drawRect(dst, tint)
            c.drawRect(target, grad)
            c.save(); c.translate(2.5f, 2.5f); c.drawPath(path, hi); c.restore()
            c.save(); c.translate(-3.5f, -3.5f); c.drawPath(path, lo); c.restore()
            c.restoreToCount(sc)
            c.drawPath(path, hair)
        }
        c.restore()
    }
}

/**
 * Liquid Glass Clock View - iOS 26 style liquid glass pill.
 * Uses layered gradients instead of heavy blur, SF Pro Display thin font, spring animations.
 */
class LiquidGlassClockView(ctx: Context) : View(ctx) {
    // Time text - SF Pro Display thin (weight 200) or system-ui fallback
    private val timePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL) // weight ~300, closest to SF Pro Display Thin
        textSize = 84f // Design space units (720x1600), LockDesign.apply scales canvas
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        // Subtle shadow for depth
        setShadowLayer(4f, 0f, 2f, Color.argb(80, 0, 0, 0))
    }
    // Date text
    private val datePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(190, 255, 255, 255)
        textSize = 15f // Design space units
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
        setShadowLayer(2f, 0f, 1f, Color.argb(60, 0, 0, 0))
    }

    // Animation state
    private var entranceProgress = 0f
    private var targetProgress = 0f
    private var animStartTime = 0L
    private val animDuration = LiquidGlass.ENTRANCE_DURATION_MS
    private val springInterpolator = SpringInterpolator()

    // Pill dimensions (in design space 720x1600)
    private val pillPaddingHorizontal = 40f
    private val pillPaddingVertical = 16f
    private val pillRadius = 48f
    private val pillTopY = 180f // Position from top in design space

    private val inPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
    }
    private val dstRect = RectF(0f, 0f, LockDesign.W, LockDesign.H)

    init {
        setWillNotDraw(false)
    }

    private fun timeText(): String = SimpleDateFormat("h:mm", Locale.US).format(Date())

    private fun dateText(): String = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date()).uppercase()

    /** Starts the entrance animation */
    fun startEntrance() {
        targetProgress = 1f
        animStartTime = System.currentTimeMillis()
        animateEntrance()
    }

    /** Resets animation state (when screen turns off) */
    fun reset() {
        entranceProgress = 0f
        targetProgress = 0f
        invalidate()
    }

    private fun animateEntrance() {
        if (entranceProgress >= 1f) return
        val elapsed = System.currentTimeMillis() - animStartTime
        val progress = (elapsed.toFloat() / animDuration).coerceIn(0f, 1f)
        entranceProgress = springInterpolator.getInterpolation(progress)
        invalidate()
        if (progress < 1f) {
            postOnAnimation { animateEntrance() }
        } else {
            entranceProgress = 1f
            invalidate()
        }
    }

    /** Calculates the pill bounds based on text width */
    private fun getPillBounds(): RectF {
        val timeStr = timeText()
        val dateStr = dateText()
        val timeWidth = timePaint.measureText(timeStr)
        val dateWidth = datePaint.measureText(dateStr)
        val contentWidth = Math.max(timeWidth, dateWidth) + pillPaddingHorizontal * 2
        val contentHeight = timePaint.fontMetrics.run { descent - ascent } + datePaint.fontMetrics.run { descent - ascent } + pillPaddingVertical * 2 + 8f // 8f gap between time and date

        val centerX = LockDesign.W / 2f
        val left = centerX - contentWidth / 2f
        val top = pillTopY
        return RectF(left, top, left + contentWidth, top + contentHeight)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        LockDesign.apply(canvas, width, height)

        // Apply entrance animation transform
        val pillBounds = getPillBounds()
        val translateY = (1f - entranceProgress) * 30f * LockDesign.scale(width, height)
        val scale = 0.95f + entranceProgress * 0.05f

        canvas.save()
        canvas.translate(0f, translateY)
        canvas.scale(scale, scale, pillBounds.centerX(), pillBounds.centerY())

        // Draw liquid glass pill background
        val alpha = (entranceProgress * 255).toInt()
        val blur = LockAssets.blurP

        LiquidGlass.drawGlassBackground(
            canvas = canvas,
            rect = pillBounds,
            radius = pillRadius,
            alpha = alpha,
            blurBitmap = blur,
            dstRect = dstRect,
            inPaint = inPaint,
            darkOverlayAlpha = 35
        )

        // Draw subtle shadow behind pill
        LiquidGlass.drawGlassShadow(
            canvas = canvas,
            rect = pillBounds,
            radius = pillRadius,
            alpha = alpha,
            elevation = 12f * entranceProgress,
            yOffset = 6f * entranceProgress
        )

        // Draw time text
        val timeBaseline = pillBounds.centerY() - (datePaint.fontMetrics.descent - datePaint.fontMetrics.ascent) / 2f - 6f
        canvas.drawText(timeText(), pillBounds.centerX(), timeBaseline, timePaint)

        // Draw date text
        val dateBaseline = pillBounds.centerY() + (timePaint.fontMetrics.descent - timePaint.fontMetrics.ascent) / 2f + 10f
        canvas.drawText(dateText(), pillBounds.centerX(), dateBaseline, datePaint)

        canvas.restore()
        canvas.restore()
    }
}

/** Glass notification cards, torch and camera buttons. The drawer motion moves the whole view, so it costs nothing per frame.
 *  expand 0 = stack at the bottom, 1 = scrollable list. */
class LockCardsView(ctx: Context) : View(ctx) {
    var items: List<NItem> = emptyList()
        set(v) {
            field = v.take(12)
            offX = FloatArray(12)
            alp = FloatArray(12) { 1f }
            // Reset entrance animation for new items
            entranceProgress = FloatArray(12) { 0f }
            entranceStarted = BooleanArray(12) { false }
            clampScroll(); invalidate()
        }
    var expand = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    var scroll = 0f
        set(v) { field = v; clampScroll(); invalidate() }
    var torchOn = false
        set(v) { field = v; invalidate() }
    private var offX = FloatArray(12)
    private var alp = FloatArray(12) { 1f }
    // Entrance animation state per card
    private var entranceProgress = FloatArray(12) { 0f }
    private var entranceStarted = BooleanArray(12) { false }
    private var entranceAnimStartTime = LongArray(12) { 0 }
    private val cw = 648f; private val ch = 116f; private val gap = 14f; private val baseBottom = 1336f
    private val listTop = 330f
    private val inP = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN) }
    private val atop = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val dark = Paint().apply { color = Color.argb(92, 12, 14, 18); xfermode = atop }
    private val sheen = Paint().apply { xfermode = atop }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.3f; color = Color.argb(75, 235, 240, 250) }
    private val title = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 29f; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) }
    private val body = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(225, 255, 255, 255); textSize = 25f }
    private val meta = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 255, 255, 255); textSize = 21f; textAlign = Paint.Align.RIGHT }
    private val head = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 44f; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) }
    private val pillT = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 24f; textAlign = Paint.Align.CENTER }
    private val ip = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(130, 255, 255, 255) }
    private val ico = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(240, 245, 247, 250) }
    private val hint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 255, 255, 255); textSize = 24f; textAlign = Paint.Align.CENTER }
    private val dst = RectF(0f, 0f, LockDesign.W, LockDesign.H)
    private val inPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN) }
    // Buttons - updated to liquid glass style (22px radius)
    private val btnL = RectF(36f, 1420f, 108f, 1492f)  // 72x72, 22px radius
    private val btnR = RectF(612f, 1420f, 684f, 1492f) // 72x72, 22px radius
    private val clearAll = RectF(500f, 215f, 680f, 275f)

    // Animation constants
    private val ENTRANCE_DURATION = 500L
    private val STAGGER_DELAY = 80L
    private val springInterpolator = SpringInterpolator()

    private fun maxScroll() = Math.max(0f, listTop + items.size * (ch + gap) - 1400f)
    private fun clampScroll() { if (scroll > maxScroll()) scroll = maxScroll(); if (scroll < 0f) scroll = 0f }
    fun maxScrollPx() = maxScroll() * LockDesign.scale(width, height)
    fun canExpand() = items.size > 1

    private fun rectFor(i: Int): RectF {
        val x = (LockDesign.W - cw) / 2f
        val vis = Math.min(items.size, 3)
        val slot = Math.min(i, vis - 1)
        val ct = baseBottom - (vis - slot) * (ch + gap) + gap
        val et = listTop + i * (ch + gap) - scroll
        val t = ct + (et - ct) * expand
        return RectF(x, t, x + cw, t + ch)
    }
    private fun alphaFor(i: Int): Float {
        val vis = Math.min(items.size, 3)
        val base = if (i >= vis) expand else 1f
        return base * alp[i]
    }
    private fun toDesign(px: Float, py: Float): FloatArray {
        val s = LockDesign.scale(width, height)
        return floatArrayOf((px - (width - LockDesign.W * s) / 2f) / s, (py - translationY - (height - LockDesign.H * s) / 2f) / s)
    }
    fun cardAt(px: Float, py: Float): Int {
        val p = toDesign(px, py)
        if (expand > 0.5f && p[1] < 290f) return -1
        for (i in items.indices.reversed()) { if (alphaFor(i) < 0.3f) continue; if (rectFor(i).contains(p[0], p[1])) return i }
        return -1
    }
    fun buttonAt(px: Float, py: Float): Int {
        if (expand > 0.5f) return -1
        val p = toDesign(px, py)
        return if (btnL.contains(p[0], p[1])) 0 else if (btnR.contains(p[0], p[1])) 1 else -1
    }
    fun clearAllAt(px: Float, py: Float): Boolean {
        if (expand < 0.8f || items.isEmpty()) return false
        val p = toDesign(px, py); return clearAll.contains(p[0], p[1])
    }
    fun keyAt(i: Int): String? = items.getOrNull(i)?.key
    fun itemAt(i: Int): NItem? = items.getOrNull(i)
    fun designScale() = LockDesign.scale(width, height)

    fun setDrag(i: Int, dxScreen: Float) {
        if (i !in items.indices) return
        val s = LockDesign.scale(width, height)
        offX[i] = Math.max(0f, dxScreen) / s
        alp[i] = (1f - offX[i] / (cw * 0.9f)).coerceIn(0.15f, 1f)
        invalidate()
    }

    fun release(i: Int, dismiss: Boolean, onGone: () -> Unit) {
        if (i !in items.indices) return
        val from = offX[i]; val a0 = alp[i]
        val to = if (dismiss) LockDesign.W else 0f
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (dismiss) 180L else 160L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val f = it.animatedValue as Float
                if (i < offX.size) { offX[i] = from + (to - from) * f; alp[i] = if (dismiss) a0 * (1f - f) else a0 + (1f - a0) * f }
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { if (dismiss) onGone() }
            })
            start()
        }
    }

    private fun ago(t: Long): String {
        val m = ((System.currentTimeMillis() - t) / 60000L).toInt()
        return if (m < 1) "now" else if (m < 60) "${m}m" else if (m < 1440) "${m / 60}h" else "${m / 1440}d"
    }

    /** Draws a liquid glass notification card with icon circle */
    private fun drawLiquidGlassCard(
        canvas: Canvas,
        rect: RectF,
        alpha: Int,
        item: NItem,
        blur: Bitmap?,
        entranceProgress: Float
    ) {
        val scale = LockDesign.scale(width, height)
        val cardRadius = 24f // Updated from 42f to 24f for more rounded iOS 26 style
        val iconSize = 44f
        val iconRadius = 14f
        val iconLeft = rect.left + 16f
        val iconCenterY = rect.centerY()
        val iconRect = RectF(
            iconLeft, iconCenterY - iconSize / 2f,
            iconLeft + iconSize, iconCenterY + iconSize
        )
        val contentLeft = iconRect.right + 14f
        val contentRight = rect.right - 24f
        val timeRight = rect.right - 16f

        // Apply entrance animation transform
        val translateY = (1f - entranceProgress) * 40f * scale
        val scaleAnim = 0.92f + entranceProgress * 0.08f

        canvas.save()
        canvas.translate(0f, translateY)
        canvas.scale(scaleAnim, scaleAnim, rect.centerX(), rect.centerY())

        // Draw liquid glass card background
        LiquidGlass.drawGlassBackground(
            canvas = canvas,
            rect = rect,
            radius = cardRadius,
            alpha = alpha,
            blurBitmap = blur,
            dstRect = dst,
            inPaint = inPaint,
            darkOverlayAlpha = 35
        )

        // Draw subtle shadow
        LiquidGlass.drawGlassShadow(
            canvas = canvas,
            rect = rect,
            radius = cardRadius,
            alpha = alpha,
            elevation = 8f * entranceProgress,
            yOffset = 4f * entranceProgress
        )

        canvas.restore()

        // Draw icon circle with glass effect
        val iconAlpha = (alpha * entranceProgress).toInt()
        if (iconAlpha > 0) {
            LiquidGlass.drawGlassBackground(
                canvas = canvas,
                rect = iconRect,
                radius = iconRadius,
                alpha = iconAlpha,
                blurBitmap = blur,
                dstRect = dst,
                inPaint = inPaint,
                darkOverlayAlpha = 25
            )

            // Draw app icon or fallback letter
            val ic = item.icon
            val iconInset = 8f
            val iconDrawRect = RectF(
                iconRect.left + iconInset, iconRect.top + iconInset,
                iconRect.right - iconInset, iconRect.bottom - iconInset
            )
            canvas.save()
            val clipPath = Path().apply { addRoundRect(iconDrawRect, iconRadius - iconInset, iconRadius - iconInset, Path.Direction.CW) }
            canvas.clipPath(clipPath)
            if (ic != null) {
                canvas.drawBitmap(ic, null, iconDrawRect, ip)
            } else {
                // Fallback: first letter of app name
                val letterPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textSize = 20f * scale
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    textAlign = Paint.Align.CENTER
                }
                val letter = (item.app.firstOrNull() ?: '?').toString().uppercase()
                canvas.drawText(letter, iconDrawRect.centerX(), iconDrawRect.centerY() - letterPaint.fontMetrics.run { (ascent + descent) / 2 }, letterPaint)
            }
            canvas.restore()
        }

        // Draw notification content
        val textAlpha = (alpha * entranceProgress).toInt()
        if (textAlpha > 0) {
            val appPaint = TextPaint().apply { this.set(title); alpha = textAlpha }
            val titlePaint = TextPaint().apply { this.set(title); alpha = textAlpha }
            val bodyPaint = TextPaint().apply { this.set(body); alpha = textAlpha }
            val metaPaint = TextPaint().apply { this.set(meta); alpha = textAlpha }

            val appText = item.app
            val titleText = if (item.title.isNotBlank()) item.title else item.app
            val bodyText = if (item.text.isNotBlank()) item.text else item.app
            val timeTextStr = ago(item.time)

            val maxContentWidth = contentRight - contentLeft - 10f

            // App name (small, semi-transparent)
            canvas.drawText(
                TextUtils.ellipsize(appText, appPaint, maxContentWidth, TextUtils.TruncateAt.END).toString(),
                contentLeft, rect.top + 20f * scale, appPaint
            )

            // Title
            canvas.drawText(
                TextUtils.ellipsize(titleText, titlePaint, maxContentWidth, TextUtils.TruncateAt.END).toString(),
                contentLeft, rect.top + 46f * scale, titlePaint
            )

            // Body
            canvas.drawText(
                TextUtils.ellipsize(bodyText, bodyPaint, maxContentWidth, TextUtils.TruncateAt.END).toString(),
                contentLeft, rect.top + 74f * scale, bodyPaint
            )

            // Time (right aligned)
            canvas.drawText(timeTextStr, timeRight - metaPaint.measureText(timeTextStr), rect.top + 32f * scale, metaPaint)
        }
    }

    /** Draws liquid glass button (torch/camera) */
    private fun drawLiquidGlassButton(
        canvas: Canvas,
        rect: RectF,
        alpha: Int,
        isActive: Boolean,
        blur: Bitmap?,
        entranceProgress: Float
    ) {
        val scale = LockDesign.scale(width, height)
        val btnRadius = 22f

        // Apply entrance animation
        val translateY = (1f - entranceProgress) * 20f * scale
        val scaleAnim = 0.95f + entranceProgress * 0.05f

        canvas.save()
        canvas.translate(0f, translateY)
        canvas.scale(scaleAnim, scaleAnim, rect.centerX(), rect.centerY())

        LiquidGlass.drawGlassButton(
            canvas = canvas,
            rect = rect,
            radius = btnRadius,
            alpha = alpha,
            isActive = isActive,
            blurBitmap = blur,
            dstRect = dst,
            inPaint = inPaint
        )

        canvas.restore()
    }

    override fun onDraw(c: Canvas) {
        c.save(); LockDesign.apply(c, width, height)
        val blur = LockAssets.blurPC

        // Update entrance animations for cards
        val now = System.currentTimeMillis()
        for (i in items.indices) {
            if (!entranceStarted[i]) {
                entranceStarted[i] = true
                entranceAnimStartTime[i] = now + (i.toLong() * STAGGER_DELAY)
            }
            if (entranceAnimStartTime[i] > 0 && now >= entranceAnimStartTime[i]) {
                val elapsed = now - entranceAnimStartTime[i]
                val progress = (elapsed.toFloat() / ENTRANCE_DURATION).coerceIn(0f, 1f)
                entranceProgress[i] = springInterpolator.getInterpolation(progress)
            } else if (entranceAnimStartTime[i] > 0) {
                entranceProgress[i] = 0f
            } else {
                entranceProgress[i] = 1f
            }
        }

        // Buttons (torch/camera) - only when not expanded
        val bl = ((1f - expand) * 255).toInt()
        if (bl > 4) {
            val btnEntranceProgress = if (entranceStarted[0]) entranceProgress[0] else 1f
            drawLiquidGlassButton(c, btnL, bl, torchOn, blur, btnEntranceProgress)
            drawLiquidGlassButton(c, btnR, bl, false, blur, btnEntranceProgress)

            // Draw torch icon
            val cx = btnL.centerX(); val cy = btnL.centerY()
            val iconAlpha = (bl * btnEntranceProgress).toInt()
            ico.alpha = iconAlpha
            ico.color = if (torchOn) Color.argb(iconAlpha, 30, 34, 40) else Color.argb(iconAlpha, 245, 247, 250)
            val scale = LockDesign.scale(width, height)
            c.drawRoundRect(RectF(cx - 11 * scale, cy - 28 * scale, cx + 11 * scale, cy - 10 * scale), 5f * scale, 5f * scale, ico)
            val tp = Path()
            tp.moveTo(cx - 11 * scale, cy - 10 * scale)
            tp.lineTo(cx + 11 * scale, cy - 10 * scale)
            tp.lineTo(cx + 7 * scale, cy + 4 * scale)
            tp.lineTo(cx - 7 * scale, cy + 4 * scale)
            tp.close()
            c.drawPath(tp, ico)
            c.drawRoundRect(RectF(cx - 7 * scale, cy + 4 * scale, cx + 7 * scale, cy + 30 * scale), 4f * scale, 4f * scale, ico)

            // Draw camera icon
            ico.color = Color.argb(iconAlpha, 245, 247, 250)
            val rx = btnR.centerX(); val ry = btnR.centerY()
            c.drawRoundRect(RectF(rx - 28 * scale, ry - 18 * scale, rx + 28 * scale, ry + 22 * scale), 10f * scale, 10f * scale, ico)
            ico.color = Color.argb(iconAlpha, 40, 44, 52)
            c.drawCircle(rx, ry + 2 * scale, 13f * scale, ico)
            ico.color = Color.argb(iconAlpha, 245, 247, 250)
            c.drawCircle(rx, ry + 2 * scale, 8f * scale, ico)

            hint.alpha = (bl * 0.7f).toInt()
            c.drawText("Swipe up to unlock", LockDesign.W / 2f, 1548f, hint)
            c.drawRoundRect(RectF(LockDesign.W / 2f - 70f, 1566f, LockDesign.W / 2f + 70f, 1572f), 3f, 3f, bar)
            if (items.size > 3) {
                val pr = RectF(LockDesign.W / 2f - 80f, 1352f, LockDesign.W / 2f + 80f, 1394f)
                LiquidGlass.drawGlassBackground(
                    canvas = c, rect = pr, radius = 21f, alpha = bl,
                    blurBitmap = blur, dstRect = dst, inPaint = inPaint, darkOverlayAlpha = 25
                )
                pillT.alpha = bl
                c.drawText("+${items.size - 3} more", LockDesign.W / 2f, 1382f, pillT)
            }
        }

        // Header of the expanded list
        if (expand > 0.05f) {
            val a = (expand * 255).toInt()
            head.alpha = a
            c.drawText("Notifications", 40f, 255f, head)
            LiquidGlass.drawGlassBackground(
                canvas = c, rect = clearAll, radius = 30f, alpha = a,
                blurBitmap = blur, dstRect = dst, inPaint = inPaint, darkOverlayAlpha = 25
            )
            pillT.alpha = a
            c.drawText("Clear all", clearAll.centerX(), clearAll.centerY() + 9f, pillT)
        }

        c.save()
        if (expand > 0f) c.clipRect(0f, 290f * expand, LockDesign.W, LockDesign.H)
        for (i in items.indices) {
            val it = items[i]; val r = rectFor(i)
            if (r.bottom < 0f || r.top > LockDesign.H) continue
            val al = alphaFor(i)
            if (al <= 0.01f) continue
            c.save(); c.translate(offX[i], 0f)
            val a = (al * 255).toInt()
            drawLiquidGlassCard(c, r, a, it, blur, entranceProgress[i])
            c.restore()
        }
        c.restore()
        c.restore()
    }
}

/** Two floating glass capsules at the top: signal bars + carrier (left), wifi + battery with percent (right). */
class LockBatteryView(ctx: Context) : View(ctx) {
    private var pct = 100; private var charging = false
    private var carrier = ""; private var sig = -1; private var wifi = -1
    private val h = android.os.Handler(android.os.Looper.getMainLooper())
    private var running = false
    private val poll = object : Runnable { override fun run() { if (!running) return; readNet(); invalidate(); h.postDelayed(this, 5000L) } }
    fun start() { if (running) return; running = true; h.post(poll) }
    fun stop() { running = false; h.removeCallbacks(poll) }
    private val rx = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context?, i: android.content.Intent?) { read(i); invalidate() }
    }
    private fun read(i: android.content.Intent?) {
        if (i == null) return
        val l = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1); val s = i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100)
        if (l >= 0 && s > 0) pct = l * 100 / s
        val st = i.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
        charging = st == android.os.BatteryManager.BATTERY_STATUS_CHARGING || st == android.os.BatteryManager.BATTERY_STATUS_FULL
    }
    private fun readNet() {
        try {
            val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as android.telephony.TelephonyManager
            carrier = tm.networkOperatorName ?: ""
            sig = if (tm.simState == android.telephony.TelephonyManager.SIM_STATE_READY) { try { tm.signalStrength?.level ?: 4 } catch (e: Throwable) { 4 } } else -1
        } catch (e: Throwable) { carrier = ""; sig = -1 }
        wifi = -1
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            if (caps != null && caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)) {
                val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
                @Suppress("DEPRECATION") val rssi = wm.connectionInfo?.rssi ?: -60
                wifi = android.net.wifi.WifiManager.calculateSignalLevel(rssi, 4)
            }
        } catch (e: Throwable) { wifi = -1 }
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        try { read(context.registerReceiver(rx, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))) } catch (e: Throwable) {}
        readNet()
    }
    override fun onDetachedFromWindow() { stop(); try { context.unregisterReceiver(rx) } catch (e: Throwable) {}; super.onDetachedFromWindow() }
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(80, 255, 255, 255) }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = Color.argb(150, 255, 255, 255) }
    private val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f; color = Color.WHITE }
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val dim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, 255, 255, 255) }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3.5f; strokeCap = Paint.Cap.ROUND }
    private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 24f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); setShadowLayer(4f, 0f, 1f, Color.argb(110, 0, 0, 0)) }
    private fun capsule(c: Canvas, r: RectF) { c.drawRoundRect(r, 24f, 24f, bg); c.drawRoundRect(r, 24f, 24f, edge) }
    override fun onDraw(c: Canvas) {
        c.save(); LockDesign.apply(c, width, height)
        val top = 52f; val bot = 100f; val cy = 76f
        // left capsule: bars + carrier
        val name = TextUtils.ellipsize(carrier.ifBlank { if (sig < 0) "No service" else "" }, tp, 190f, TextUtils.TruncateAt.END).toString()
        val tw = tp.measureText(name)
        val lw = 20f + 34f + (if (name.isNotEmpty()) 12f + tw else 0f) + 20f
        capsule(c, RectF(120f, top, 120f + lw, bot))
        for (k in 0..3) { val bh = 8f + k * 5f; val x = 140f + k * 9f
            c.drawRoundRect(RectF(x, cy + 10f - bh, x + 6f, cy + 10f), 2f, 2f, if (sig >= 0 && k <= Math.max(sig, 1) - 1 + (if (sig >= 4) 0 else 0)) white else dim) }
        if (name.isNotEmpty()) c.drawText(name, 140f + 34f + 12f, cy + 8f, tp)
        // right capsule: wifi + battery
        val pt = "$pct%"; val pw = tp.measureText(pt)
        val rw = 20f + (if (wifi >= 0) 34f + 14f else 0f) + 60f + 6f + 10f + pw + 18f
        val rl = 680f - rw
        capsule(c, RectF(rl, top, 680f, bot))
        var x = rl + 20f
        if (wifi >= 0) {
            val wx = x + 17f; val wy = cy + 9f
            for (k in 0..2) { val r = 7f + k * 7f; arc.color = if (k < wifi) Color.WHITE else Color.argb(90, 255, 255, 255); c.drawArc(RectF(wx - r, wy - r, wx + r, wy + r), 225f, 90f, false, arc) }
            c.drawCircle(wx, wy, 2.5f, white)
            x += 34f + 14f
        }
        c.drawRoundRect(RectF(x, cy - 11f, x + 60f, cy + 11f), 7f, 7f, body)
        c.drawRect(x + 62f, cy - 4f, x + 66f, cy + 4f, white)
        fillP.color = if (charging) Color.rgb(120, 230, 140) else if (pct <= 20) Color.rgb(255, 90, 80) else Color.rgb(120, 230, 140)
        c.drawRoundRect(RectF(x + 3f, cy - 8f, x + 3f + Math.max(4f, 54f * pct / 100f), cy + 8f), 5f, 5f, fillP)
        if (charging) { val b = Path(); b.moveTo(x + 36f, cy - 9f); b.lineTo(x + 25f, cy + 2f); b.lineTo(x + 32f, cy + 2f); b.lineTo(x + 28f, cy + 10f); b.lineTo(x + 41f, cy - 2f); b.lineTo(x + 34f, cy - 2f); b.close(); fillP.color = Color.WHITE; c.drawPath(b, fillP) }
        c.drawText(pt, x + 66f + 10f, cy + 8f, tp)
        c.restore()
    }
}
