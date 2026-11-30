package com.anas.deviceagent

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
 *  iOS grouped stack, researched iPhone model (replica-measured, Apple never published
 *  the numbers): collapsed = front card + 2 peeking (9 px per depth, scale 1.00/0.94/0.88,
 *  shade 0/0.35/0.60, only the first 3 visible); expand/collapse moves every card
 *  SIMULTANEOUSLY on one spring per property (x k=380 z=0.92, y/scale k=300 z=0.9,
 *  shade/alpha k=300 z=1.0) — no per-card stagger; deeper cards only look later
 *  because they travel further. A new card springs in from y+18 / alpha 0 while the
 *  rest push down one slot; a swiped card exits left while the cards below close up
 *  under it; clear-all sinks every card 10 px, scales x0.92 and fades, bottom-up
 *  40 ms apart. Clock and wallpaper stay still. Card size, colours and text are unchanged. */
class LockCardsView(ctx: Context) : View(ctx) {
    var items: List<NItem> = emptyList()
        set(v) {
            val hadItems = field.isNotEmpty()
            val newList = v.take(12)
            val newKeys = newList.map { it.key }.toSet()
            anims.keys.retainAll(newKeys)
            field = newList
            for (i in newList.indices) {
                val key = newList[i].key
                if (key !in anims) {
                    val ty = targetTop(i); val ts = targetScale(i)
                    val tsh = targetShade(i); val ta = targetAlpha(i)
                    anims[key] = if (hadItems) {
                        // New card arrives: mounts 18 px below its slot, fully
                        // transparent, and springs in; the rest push down one slot.
                        CardAnim(Spring1(ty + 18f), Spring1(ts), Spring1(tsh), Spring1(0f), Spring1(0f))
                    } else {
                        // First layout: appear exactly at rest, no intro animation.
                        CardAnim(Spring1(ty), Spring1(ts), Spring1(tsh), Spring1(ta), Spring1(0f))
                    }
                }
            }
            clampScroll()
            postFrame()
            invalidate()
        }
    var expand = 0f
        set(v) { field = v.coerceIn(0f, 1f); postFrame(); invalidate() }
    var scroll = 0f
        set(v) { field = v; clampScroll(); snapYToTargets(); invalidate() }
    var torchOn = false
        set(v) { field = v; invalidate() }
    private val cw = 648f; private val ch = 116f; private val gap = 8f; private val baseBottom = 1336f
    private val listTop = 330f
    private val peek = 9f
    private val collapsedScale = floatArrayOf(1f, 0.94f, 0.88f)
    private val collapsedShade = floatArrayOf(0f, 0.35f, 0.60f)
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

    // ---- iOS stack animation: one spring per property per card ----
    // Sanyam replica model: explicit integration a = k*(target-x) - 2*z*sqrt(k)*v,
    // 4 substeps per frame; springs stop when within epsilon and velocity is ~0.
    // x: k=380 z=0.92; y/scale: k=300 z=0.9; shade/alpha: k=300 z=1.0 (no overshoot).
    private class Spring1(var x: Float, var v: Float = 0f) {
        fun step(target: Float, k: Float, zeta: Float, dt: Float) {
            val h = dt / 4f
            val c = 2f * zeta * Math.sqrt(k.toDouble()).toFloat()
            repeat(4) {
                val a = k * (target - x) - c * v
                v += a * h
                x += v * h
            }
        }
        fun settled(target: Float, eps: Float, vEps: Float) =
            Math.abs(target - x) < eps && Math.abs(v) < vEps
    }

    private class CardAnim(
        val y: Spring1, val scale: Spring1, val shade: Spring1, val alpha: Spring1, val x: Spring1
    ) {
        var dragging = false
        val dragAl = Spring1(1f)
        fun settled(i: Int, view: LockCardsView): Boolean {
            if (dragging) return false
            return x.settled(0f, 0.5f, 20f)
                && y.settled(view.targetTop(i), 0.5f, 20f)
                && scale.settled(view.targetScale(i), 0.002f, 0.05f)
                && shade.settled(view.targetShade(i), 0.005f, 0.05f)
                && alpha.settled(view.targetAlpha(i), 0.005f, 0.05f)
                && dragAl.settled(1f, 0.005f, 0.05f)
        }
    }

    /** A card that left the list but is still animating out (swipe dismiss / clear-all). */
    private class Ghost(
        val item: NItem,
        val y: Spring1, val scale: Spring1, val shade: Spring1, val alpha: Spring1, val x: Spring1,
        val exitX: Float, val exitY: Float, val exitScale: Float,
        val kx: Float, val ky: Float, val kScale: Float, val kAlpha: Float,
        val startAt: Long
    )

    private val anims = HashMap<String, CardAnim>()
    private val ghosts = ArrayList<Ghost>()
    private var clearAllDone: (() -> Unit)? = null

    private val choreographer = android.view.Choreographer.getInstance()
    private var frameRunning = false
    private var lastNs = 0L
    private val frameCb = android.view.Choreographer.FrameCallback { now ->
        frameRunning = false
        val dt = if (lastNs == 0L) 0.016f else ((now - lastNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        lastNs = now
        stepAll(dt)
        invalidate()
        if (needsFrames()) postFrame()
    }
    private fun postFrame() {
        if (!frameRunning) { frameRunning = true; choreographer.postFrameCallback(frameCb) }
    }
    private fun needsFrames(): Boolean {
        if (ghosts.isNotEmpty()) return true
        for (i in items.indices) {
            val a = anims[items[i].key] ?: return true
            if (!a.settled(i, this)) return true
        }
        return false
    }

    private fun stepAll(dt: Float) {
        val now = android.os.SystemClock.uptimeMillis()
        for (i in items.indices) {
            val a = anims[items[i].key] ?: continue
            if (!a.dragging) a.x.step(0f, 380f, 0.92f, dt)
            if (!a.dragging) a.dragAl.step(1f, 300f, 1f, dt)
            a.y.step(targetTop(i), 300f, 0.9f, dt)
            a.scale.step(targetScale(i), 300f, 0.9f, dt)
            a.shade.step(targetShade(i), 300f, 1f, dt)
            a.alpha.step(targetAlpha(i), 300f, 1f, dt)
        }
        val git = ghosts.iterator()
        while (git.hasNext()) {
            val g = git.next()
            if (now < g.startAt) continue
            g.x.step(g.exitX, g.kx, 1f, dt)
            g.y.step(g.exitY, g.ky, 1f, dt)
            g.scale.step(g.exitScale, g.kScale, 1f, dt)
            g.shade.step(0f, 300f, 1f, dt)
            g.alpha.step(0f, g.kAlpha, 1f, dt)
            if (g.alpha.x <= 0.02f) git.remove()
        }
        if (ghosts.isEmpty()) {
            val cb = clearAllDone
            if (cb != null) { clearAllDone = null; cb() }
        }
    }

    override fun onDetachedFromWindow() {
        if (frameRunning) { choreographer.removeFrameCallback(frameCb); frameRunning = false }
        super.onDetachedFromWindow()
    }

    /** Scrolling must track the finger 1:1, so the y springs snap to the new slots. */
    private fun snapYToTargets() {
        for (i in items.indices) {
            val a = anims[items[i].key] ?: continue
            a.y.x = targetTop(i); a.y.v = 0f
        }
    }

    /** iOS stack targets. Collapsed: front card + 2 peeking, 9 px per depth, scale
     *  1.00/0.94/0.88, shade 0/0.35/0.60, only the first 3 visible. Expanded: full-size
     *  list, 8 px gap, fixed top. Every card springs to its target at the same time —
     *  NO per-card stagger; the apparent stagger is emergent because deeper cards
     *  travel further. */
    private fun collapsedTop(i: Int): Float = baseBottom - ch + Math.min(i, 2) * peek
    private fun expandedTop(i: Int): Float = listTop + i * (ch + gap) - scroll
    fun targetTop(i: Int): Float {
        val ct = collapsedTop(i); val et = expandedTop(i)
        return ct + (et - ct) * expand
    }
    fun targetScale(i: Int): Float {
        val cs = collapsedScale[Math.min(i, 2)]
        return cs + (1f - cs) * expand
    }
    fun targetShade(i: Int): Float = collapsedShade[Math.min(i, 2)] * (1f - expand)
    fun targetAlpha(i: Int): Float {
        val ca = if (i < 3) 1f else 0f
        return ca + (1f - ca) * expand
    }

    private fun maxScroll() = Math.max(0f, listTop + items.size * (ch + gap) - 1400f)
    private fun clampScroll() { if (scroll > maxScroll()) scroll = maxScroll(); if (scroll < 0f) scroll = 0f }
    fun maxScrollPx() = maxScroll() * LockDesign.scale(width, height)
    fun canExpand() = items.size > 1

    private fun rectFor(i: Int): RectF {
        val x = (LockDesign.W - cw) / 2f
        val t = anims[items[i].key]?.y?.x ?: targetTop(i)
        return RectF(x, t, x + cw, t + ch)
    }
    private fun alphaFor(i: Int): Float {
        val a = anims[items[i].key] ?: return targetAlpha(i)
        return (a.alpha.x * a.dragAl.x).coerceIn(0f, 1f)
    }
    private fun toDesign(px: Float, py: Float): FloatArray {
        val s = LockDesign.scale(width, height)
        return floatArrayOf((px - (width - LockDesign.W * s) / 2f) / s, (py - translationY - (height - LockDesign.H * s) / 2f) / s)
    }
    fun cardAt(px: Float, py: Float): Int {
        val p = toDesign(px, py)
        if (expand > 0.5f && p[1] < 290f) return -1
        if (expand < 0.5f) {
            // Collapsed iOS stack: the whole visible stack (front card + peeks) is one
            // tap target — it acts as the front card (swipe up expands, swipe left
            // dismisses the top notification, tap opens it).
            for (i in 0 until Math.min(items.size, 3)) {
                if (alphaFor(i) >= 0.3f && rectFor(i).contains(p[0], p[1])) return 0
            }
            return -1
        }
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

    /** iOS swipe: drag tracks the finger 1:1 to the left; a right pull is resisted
     *  x0.2 and does not fade. While pulled left the card fades 1 -> 0.25. */
    fun setDrag(i: Int, dxScreen: Float) {
        if (i !in items.indices) return
        val a = anims[items[i].key] ?: return
        val s = LockDesign.scale(width, height)
        val dx = dxScreen / s
        a.dragging = true
        if (dx < 0f) {
            a.x.x = dx; a.x.v = 0f
            a.dragAl.x = 1f - 0.75f * (-dx / (cw * 0.8f)).coerceIn(0f, 1f); a.dragAl.v = 0f
        } else {
            a.x.x = dx * 0.2f; a.x.v = 0f
            a.dragAl.x = 1f; a.dragAl.v = 0f
        }
        invalidate()
    }

    /** Design-px horizontal offset of a dragged card (negative = pulled left). */
    fun dragDx(i: Int): Float {
        if (i !in items.indices) return 0f
        return anims[items[i].key]?.x?.x ?: 0f
    }
    fun cardWidth() = cw

    fun release(i: Int, dismiss: Boolean, vxDesign: Float, onGone: () -> Unit) {
        if (i !in items.indices) return
        val item = items[i]
        val a = anims[item.key] ?: return
        a.dragging = false
        if (!dismiss) {
            // Spring back: x -> 0 and the fade reverses with it (dragAl spring).
            postFrame()
            invalidate()
            return
        }
        // iOS dismiss: the card leaves the layout NOW, so the cards below close up
        // while it is still fading out. Exit velocity is the release velocity, at
        // least -600 px/s leftwards (default -900); it travels 140 px further left,
        // fading to 0 on exit springs (x k=260, y/scale k=200, alpha k=300, z=1.0).
        val exitVel = if (vxDesign < -600f) vxDesign else -900f
        ghosts.add(Ghost(
            item = item,
            y = Spring1(a.y.x), scale = Spring1(a.scale.x), shade = Spring1(a.shade.x),
            alpha = Spring1(a.alpha.x * a.dragAl.x), x = Spring1(a.x.x, exitVel),
            exitX = a.x.x - 140f, exitY = a.y.x, exitScale = a.scale.x,
            kx = 260f, ky = 200f, kScale = 200f, kAlpha = 300f,
            startAt = android.os.SystemClock.uptimeMillis()
        ))
        anims.remove(item.key)
        items = items.filterIndexed { idx, _ -> idx != i }
        clampScroll()
        onGone()
        postFrame()
        invalidate()
    }

    /** iOS clear-all: every card sinks 10 px, scales x0.92 and fades, staggered
     *  bottom-up 40 ms per card; the group only closes once the last card is gone. */
    fun clearAll(onDone: () -> Unit) {
        val n = items.size
        if (n == 0) { onDone(); return }
        val now = android.os.SystemClock.uptimeMillis()
        for (i in items.indices) {
            val it = items[i]
            val a = anims[it.key] ?: continue
            ghosts.add(Ghost(
                item = it,
                y = Spring1(a.y.x), scale = Spring1(a.scale.x), shade = Spring1(a.shade.x),
                alpha = Spring1(a.alpha.x * a.dragAl.x), x = Spring1(a.x.x),
                exitX = a.x.x, exitY = a.y.x - 10f, exitScale = a.scale.x * 0.92f,
                kx = 200f, ky = 200f, kScale = 200f, kAlpha = 160f,
                startAt = now + (n - 1 - i) * 40L
            ))
        }
        anims.clear()
        clearAllDone = onDone
        items = emptyList()
        clampScroll()
        postFrame()
        invalidate()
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
        // header of the expanded list: fades in from opacity 0, rising from +12 px
        // below its final position, on a critically damped spring (via expand).
        if (expand > 0.05f) {
            val a = (expand * 255).toInt()
            val hy = 12f * (1f - expand)
            head.alpha = a
            c.drawText("Notifications", 40f, 255f + hy, head)
            val cr = RectF(clearAll); cr.offset(0f, hy)
            glassRR(c, cr, 30f, a, blur)
            pillT.alpha = a
            c.drawText("Clear all", cr.centerX(), cr.centerY() + 9f, pillT)
        }
        c.save()
        if (expand > 0f) c.clipRect(0f, 290f * expand, LockDesign.W, LockDesign.H)
        val cx = (LockDesign.W - cw) / 2f
        for (i in items.indices) {
            val it = items[i]
            val a = anims[it.key] ?: continue
            val r = RectF(cx, a.y.x, cx + cw, a.y.x + ch)
            if (r.bottom < 0f || r.top > LockDesign.H) continue
            val al = (a.alpha.x * a.dragAl.x).coerceIn(0f, 1f)
            if (al <= 0.01f) continue
            drawCard(c, it, r, a.scale.x, al, a.shade.x, a.x.x, blur)
        }
        val nowMs = android.os.SystemClock.uptimeMillis()
        for (g in ghosts) {
            if (nowMs < g.startAt) continue
            val r = RectF(cx, g.y.x, cx + cw, g.y.x + ch)
            val al = g.alpha.x.coerceIn(0f, 1f)
            if (al <= 0.01f) continue
            drawCard(c, g.item, r, g.scale.x, al, g.shade.x, g.x.x, blur)
        }
        c.restore()
        c.restore()
    }

    private val shadeP = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Draws one notification card at its animated rect/scale/alpha, with the iOS
     *  depth shade (a black overlay on the cards peeking under the front one). */
    private fun drawCard(c: Canvas, it: NItem, r: RectF, sc: Float, al: Float, shade: Float, offX: Float, blur: Bitmap?) {
        c.save(); c.translate(offX, 0f)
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
        if (shade > 0.005f) {
            shadeP.color = Color.argb((shade * al * 255).toInt().coerceIn(0, 255), 0, 0, 0)
            c.drawRoundRect(r, 42f, 42f, shadeP)
        }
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
