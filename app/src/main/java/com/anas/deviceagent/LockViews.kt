package com.anas.deviceagent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

/** iOS-style spring, critically damped: snappy, no overshoot, ~99% settled by the end
 *  of a 350-400ms run. x(t) = 1 - (1 + w*t) * e^(-w*t). */
object IosSpring {
    private const val W = 9f
    fun ease(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        if (x <= 0f) return 0f
        if (x >= 1f) return 1f
        val wt = W * x
        return 1f - (1f + wt) * Math.exp(-wt.toDouble()).toFloat()
    }
    fun easeOutCubic(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        val r = 1f - x
        return 1f - r * r * r
    }
}

/** TimeInterpolator backed by the iOS spring curve, for ValueAnimators. */
class IosSpringInterpolator : android.animation.TimeInterpolator {
    override fun getInterpolation(input: Float): Float = IosSpring.ease(input)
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

/** Glass notification cards, torch and camera buttons. The drawer motion moves the whole view, so it costs nothing per frame.
 *  expand 0 = stack at the bottom, 1 = scrollable list.
 *  The stack fans out / folds back iOS-style: top card first, each card below follows with
 *  a small stagger on an overshoot-free spring, with a slight scale lift mid-flight; a new
 *  card slides in from the top while the stack pushes down, and after a dismiss the cards
 *  below slide up to fill the gap. Rest layout, colours and sizes are unchanged. */
class LockCardsView(ctx: Context) : View(ctx) {
    var items: List<NItem> = emptyList()
        set(v) {
            val old = field
            val oldTops = HashMap<String, Float>()
            val oldAlphas = HashMap<String, Float>()
            for (i in old.indices) {
                oldTops[old[i].key] = rectFor(i).top + (settleDy[old[i].key] ?: 0f)
                oldAlphas[old[i].key] = alphaFor(i) * (settleAl[old[i].key] ?: 1f)
            }
            field = v.take(12); offX = FloatArray(12); alp = FloatArray(12) { 1f }; clampScroll()
            startSettle(oldTops, oldAlphas)
            invalidate()
        }
    var expand = 0f
        set(v) { field = v.coerceIn(0f, 1f); cancelSettle(); invalidate() }
    var scroll = 0f
        set(v) { field = v; clampScroll(); cancelSettle(); invalidate() }
    var torchOn = false
        set(v) { field = v; invalidate() }
    private var offX = FloatArray(12)
    private var alp = FloatArray(12) { 1f }
    private val cw = 648f; private val ch = 116f; private val gap = 14f; private val baseBottom = 1336f
    private val listTop = 330f
    private val inP = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN) }
    private val atop = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val dark = Paint().apply { color = Color.argb(92, 12, 14, 18); xfermode = atop }
    private val sheen = Paint().apply { xfermode = atop }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.8f; color = Color.argb(110, 255, 255, 255) }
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
    private val btnL = RectF(46f, 1420f, 146f, 1520f)
    private val btnR = RectF(574f, 1420f, 674f, 1520f)
    private val clearAll = RectF(500f, 215f, 680f, 275f)

    // ---- iOS stack animation state ----
    // Settle offsets: added to a card's drawn position/alpha while it glides from where it
    // was to where it is now (new card arriving, neighbours filling a dismissed card's gap).
    private var settleAnim: ValueAnimator? = null
    private val settleFromDy = HashMap<String, Float>()
    private val settleFromAl = HashMap<String, Float>()
    private val settleToAl = HashMap<String, Float>()
    private val settleDy = HashMap<String, Float>()
    private val settleAl = HashMap<String, Float>()

    private fun cancelSettle() {
        settleAnim?.cancel(); settleAnim = null
        settleDy.clear(); settleAl.clear(); settleFromDy.clear(); settleFromAl.clear(); settleToAl.clear()
    }

    /** Smoothly moves every card from where it was to where it is now: a new card slides
     *  in from one slot above while the cards below push down, and after a dismiss the
     *  cards below slide up to fill the gap. Each card follows the one above with a small
     *  stagger, on the iOS spring. End positions are unchanged. */
    private fun startSettle(oldTops: Map<String, Float>, oldAlphas: Map<String, Float>) {
        cancelSettle()
        if (oldTops.isEmpty() || items.isEmpty()) return
        var any = false
        for (i in items.indices) {
            val key = items[i].key
            val newTop = rectFor(i).top
            val newAl = alphaFor(i)
            val oldTop = oldTops[key]
            if (oldTop == null) {
                settleFromDy[key] = -(ch + gap)
                settleFromAl[key] = 0f
                settleToAl[key] = newAl
                any = true
            } else {
                val dy = oldTop - newTop
                val oa = oldAlphas[key] ?: 1f
                if (Math.abs(dy) > 0.5f || Math.abs(oa - newAl) > 0.01f) {
                    settleFromDy[key] = dy
                    settleFromAl[key] = oa
                    settleToAl[key] = newAl
                    any = true
                }
            }
        }
        if (!any) return
        for ((k, v) in settleFromDy) settleDy[k] = v
        for ((k, v) in settleFromAl) settleAl[k] = v
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 380L
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener {
                val f = it.animatedValue as Float
                for (i in items.indices) {
                    val key = items[i].key
                    val fromDy = settleFromDy[key] ?: continue
                    // Stagger takes 35% of the run, so even the deepest card is fully
                    // settled when the animator ends (no snap at the end).
                    val step = if (items.size > 1) 0.35f / (items.size - 1) else 0f
                    val pi = ((f - i * step) / 0.65f).coerceIn(0f, 1f)
                    val e = IosSpring.ease(pi)
                    settleDy[key] = fromDy * (1f - e)
                    val fromAl = settleFromAl[key] ?: 1f
                    val toAl = settleToAl[key] ?: 1f
                    settleAl[key] = fromAl + (toAl - fromAl) * e
                }
                invalidate()
            }
        }
        anim.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(a: android.animation.Animator) {
                if (settleAnim === anim) {
                    settleAnim = null
                    settleDy.clear(); settleAl.clear(); settleFromDy.clear(); settleFromAl.clear(); settleToAl.clear()
                    invalidate()
                }
            }
        })
        settleAnim = anim
        anim.start()
    }

    /** Per-card fan-out progress: the top card moves first, each card below follows with a
     *  small stagger, eased like iOS. 0 and 1 give exactly the old collapsed/expanded layout. */
    private fun fe(i: Int): Float {
        val n = items.size
        if (n <= 1) return expand
        // Total stagger takes 45% of the expand range, so every card still reaches 1.0
        // at full expand no matter how many cards are in the stack.
        val step = 0.45f / (n - 1)
        val span = 1f - step * (n - 1)
        return IosSpring.easeOutCubic(((expand - i * step) / span).coerceIn(0f, 1f))
    }

    /** Transient scale only: 1.0 at both rest states. The top card lifts slightly
     *  mid-flight; cards fanning in from behind the stack grow from 0.94 to full size. */
    private fun scaleFor(i: Int): Float {
        val f = fe(i)
        val bump = 4f * f * (1f - f)
        return if (i == 0) 1f + 0.02f * bump
        else if (i >= 3) (0.94f + 0.06f * f) * (1f + 0.015f * bump)
        else 1f + 0.015f * bump
    }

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
        val t = ct + (et - ct) * fe(i)
        return RectF(x, t, x + cw, t + ch)
    }
    private fun alphaFor(i: Int): Float {
        val vis = Math.min(items.size, 3)
        val base = if (i >= vis) fe(i) else 1f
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
            duration = 300L
            interpolator = IosSpringInterpolator()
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

    private fun glassRR(c: Canvas, r: RectF, rad: Float, a: Int, blur: Bitmap?, extraDark: Int = 0) {
        val sc = c.saveLayerAlpha(r.left - 4, r.top - 4, r.right + 4, r.bottom + 4, a)
        c.drawRoundRect(r, rad, rad, fill)
        if (blur != null) c.drawBitmap(blur, null, dst, inP)
        c.drawRect(r, dark)
        if (extraDark > 0) { val p = Paint().apply { color = Color.argb(extraDark, 255, 255, 255); xfermode = atop }; c.drawRect(r, p) }
        sheen.shader = LinearGradient(0f, r.top, 0f, r.bottom, Color.argb(58, 255, 255, 255), Color.argb(10, 255, 255, 255), Shader.TileMode.CLAMP)
        c.drawRect(r, sheen)
        c.drawRoundRect(r, rad, rad, border)
        c.restoreToCount(sc)
    }

    override fun onDraw(c: Canvas) {
        c.save(); LockDesign.apply(c, width, height)
        val blur = LockAssets.blurPC
        // buttons
        val bl = ((1f - expand) * 255).toInt()
        if (bl > 4) {
            glassRR(c, btnL, 50f, bl, blur, if (torchOn) 120 else 0)
            glassRR(c, btnR, 50f, bl, blur)
            ico.alpha = bl
            ico.color = if (torchOn) Color.argb(bl, 30, 34, 40) else Color.argb(bl, 245, 247, 250)
            val cx = btnL.centerX(); val cy = btnL.centerY()
            c.drawRoundRect(RectF(cx - 11, cy - 28, cx + 11, cy - 10), 5f, 5f, ico)
            val tp = Path(); tp.moveTo(cx - 11, cy - 10); tp.lineTo(cx + 11, cy - 10); tp.lineTo(cx + 7, cy + 4); tp.lineTo(cx - 7, cy + 4); tp.close(); c.drawPath(tp, ico)
            c.drawRoundRect(RectF(cx - 7, cy + 4, cx + 7, cy + 30), 4f, 4f, ico)
            ico.color = Color.argb(bl, 245, 247, 250)
            val rx = btnR.centerX(); val ry = btnR.centerY()
            c.drawRoundRect(RectF(rx - 28, ry - 18, rx + 28, ry + 22), 10f, 10f, ico)
            ico.color = Color.argb(bl, 40, 44, 52); c.drawCircle(rx, ry + 2, 13f, ico)
            ico.color = Color.argb(bl, 245, 247, 250); c.drawCircle(rx, ry + 2, 8f, ico)
            hint.alpha = (bl * 0.7f).toInt()
            c.drawText("Swipe up to unlock", LockDesign.W / 2f, 1548f, hint)
            c.drawRoundRect(RectF(LockDesign.W / 2f - 70f, 1566f, LockDesign.W / 2f + 70f, 1572f), 3f, 3f, bar)
            if (items.size > 3) {
                val pr = RectF(LockDesign.W / 2f - 80f, 1352f, LockDesign.W / 2f + 80f, 1394f)
                glassRR(c, pr, 21f, bl, blur)
                pillT.alpha = bl
                c.drawText("+${items.size - 3} more", LockDesign.W / 2f, 1382f, pillT)
            }
        }
        // header of the expanded list
        if (expand > 0.05f) {
            val a = (expand * 255).toInt()
            head.alpha = a
            c.drawText("Notifications", 40f, 255f, head)
            glassRR(c, clearAll, 30f, a, blur)
            pillT.alpha = a
            c.drawText("Clear all", clearAll.centerX(), clearAll.centerY() + 9f, pillT)
        }
        c.save()
        if (expand > 0f) c.clipRect(0f, 290f * expand, LockDesign.W, LockDesign.H)
        for (i in items.indices) {
            val it = items[i]; val r = rectFor(i)
            r.offset(0f, settleDy[it.key] ?: 0f)
            if (r.bottom < 0f || r.top > LockDesign.H) continue
            // While settling, the card's alpha is the settle value itself (it already
            // carries the old -> new fade); otherwise it is the plain expand/drag alpha.
            val al = settleAl[it.key] ?: alphaFor(i)
            if (al <= 0.01f) continue
            c.save(); c.translate(offX[i], 0f)
            val sc = scaleFor(i)
            if (sc != 1f) { c.translate(r.centerX(), r.centerY()); c.scale(sc, sc); c.translate(-r.centerX(), -r.centerY()) }
            val a = (al * 255).toInt()
            glassRR(c, r, 42f, a, blur)
            val sc2 = c.saveLayerAlpha(r.left - 4, r.top - 4, r.right + 4, r.bottom + 4, a)
            val ic = it.icon
            val ir = RectF(r.left + 24, r.top + (ch - 62) / 2f, r.left + 24 + 62, r.top + (ch - 62) / 2f + 62)
            if (ic != null) c.drawBitmap(ic, null, ir, ip) else c.drawRoundRect(ir, 16f, 16f, bar)
            val tx = ir.right + 20f
            val maxW = r.right - 24f - tx - 130f
            val ttl = (if (it.title.isNotBlank()) it.title else it.app)
            c.drawText(TextUtils.ellipsize(ttl, title, maxW, TextUtils.TruncateAt.END).toString(), tx, r.top + 48f, title)
            val bw = r.right - 24f - tx
            c.drawText(TextUtils.ellipsize(if (it.text.isNotBlank()) it.text else it.app, body, bw, TextUtils.TruncateAt.END).toString(), tx, r.top + 88f, body)
            c.drawText(ago(it.time), r.right - 26f, r.top + 40f, meta)
            c.restoreToCount(sc2)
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
