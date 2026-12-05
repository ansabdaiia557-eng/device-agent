package com.anas.deviceagent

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
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.Choreographer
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
    private val night = Paint().apply {
        shader = LinearGradient(0f, 0f, 0f, LockDesign.H,
            Color.rgb(13, 15, 19), Color.rgb(0, 0, 0), Shader.TileMode.CLAMP)
    }
    override fun onDraw(c: Canvas) {
        c.save(); LockDesign.apply(c, width, height)
        val b = LockAssets.photo
        if (b != null) c.drawBitmap(b, 0f, 0f, p) else c.drawRect(0f, 0f, LockDesign.W, LockDesign.H, night)
        c.restore()
    }
}

/**
 * How big the person is drawn and how far down he sits. 1.0 is the cut exactly as it was made,
 * which is the size he has in the photo. Stored as text so a hand-set value can never crash.
 */
object Fig {
    const val DEF = 1.0f   // the size he has in the photo: the lock looks as it always did
    private fun p(c: Context) = c.getSharedPreferences("prefs", Context.MODE_PRIVATE)
    fun scale(c: Context): Float = try { p(c).getString("fig_scale", null)?.toFloat() ?: DEF } catch (e: Throwable) { DEF }
    fun dy(c: Context): Float = try { p(c).getString("fig_dy", null)?.toFloat() ?: 0f } catch (e: Throwable) { 0f }
    fun setScale(c: Context, v: Float) { p(c).edit().putString("fig_scale", v.coerceIn(0.25f, 1.6f).toString()).apply() }
    fun setDy(c: Context, v: Float) { p(c).edit().putString("fig_dy", v.coerceIn(-0.3f, 0.3f).toString()).apply() }
    fun pct(c: Context) = Math.round(scale(c) * 100)
    fun dyPct(c: Context) = Math.round(dy(c) * 100)
}

/** His outline glow and the cut-out, drawn at the size and height he chose. */
class LockFigureView(private val ctx: Context) : View(ctx) {
    private val p = Paint(Paint.FILTER_BITMAP_FLAG)
    private val gp = Paint(Paint.FILTER_BITMAP_FLAG).apply { color = Color.argb(70, 225, 232, 245) }
    override fun onDraw(c: Canvas) {
        val cut = LockAssets.cut ?: return
        c.save(); LockDesign.apply(c, width, height)
        // About the bottom centre: his feet stay on the bottom edge and the clock clears his head.
        c.translate(LockDesign.W / 2f, LockDesign.H + Fig.dy(ctx) * LockDesign.H)
        c.scale(Fig.scale(ctx), Fig.scale(ctx))
        c.translate(-LockDesign.W / 2f, -LockDesign.H)
        if (LockAssets.photo == null) LockAssets.glow?.let { c.drawBitmap(it, 0f, 0f, gp) }
        c.drawBitmap(cut, 0f, 0f, p)
        c.restore()
    }
}

/**
 * Shared liquid-glass material: soft shadow, light-blur backdrop, gentle dark
 * tint, sheen, a diagonal reflection, a top inner highlight and a fine bright
 * border. [blur] is a pre-blurred full-screen bitmap (design-space aligned).
 * With [border] = false the border stroke and the top inner highlight are
 * skipped (notification surfaces); shadow, blur fill, tint, sheen and the
 * diagonal reflection stay.
 */
object LockGlass {
    private val dst = RectF(0f, 0f, LockDesign.W, LockDesign.H)
    private val inP = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN) }
    private val atop = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
    private val shadowP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; setShadowLayer(14f, 0f, 5f, Color.argb(80, 0, 0, 0)) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val dark = Paint().apply { xfermode = atop }
    private val whiteAtop = Paint().apply { xfermode = atop }
    private val sheen = Paint().apply { xfermode = atop }
    private val refl = Paint().apply { xfermode = atop }
    private val topHi = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f; color = Color.argb(90, 255, 255, 255) }
    private val borderP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f; color = Color.argb(150, 255, 255, 255) }
    private val inset = RectF()

    fun draw(c: Canvas, r: RectF, rad: Float, alpha: Int, blur: Bitmap?, darkA: Int = 46, extraWhite: Int = 0, border: Boolean = true) {
        val a = alpha.coerceIn(0, 255)
        if (a <= 0) return
        // soft shadow underlay (covered by the glass body, only the fringe shows)
        shadowP.alpha = a
        c.drawRoundRect(r, rad, rad, shadowP)
        val sc = c.saveLayerAlpha(r.left - 4, r.top - 4, r.right + 4, r.bottom + 4, a)
        c.drawRoundRect(r, rad, rad, fill)
        if (blur != null) c.drawBitmap(blur, null, dst, inP)
        dark.color = Color.argb(darkA, 12, 14, 18)
        c.drawRect(r, dark)
        if (extraWhite > 0) { whiteAtop.color = Color.argb(extraWhite, 255, 255, 255); c.drawRect(r, whiteAtop) }
        sheen.shader = LinearGradient(0f, r.top, 0f, r.bottom, Color.argb(66, 255, 255, 255), Color.argb(10, 255, 255, 255), Shader.TileMode.CLAMP)
        c.drawRect(r, sheen)
        refl.shader = LinearGradient(r.left, r.bottom, r.right, r.top, Color.argb(26, 255, 255, 255), Color.argb(0, 255, 255, 255), Shader.TileMode.CLAMP)
        c.drawRect(r, refl)
        if (border) {
            c.save()
            c.clipRect(r.left, r.top, r.right, r.top + r.height() * 0.5f)
            inset.set(r.left + 1.2f, r.top + 1.2f, r.right - 1.2f, r.bottom - 1.2f)
            c.drawRoundRect(inset, Math.max(0f, rad - 1.2f), Math.max(0f, rad - 1.2f), topHi)
            c.restore()
            c.drawRoundRect(r, rad, rad, borderP)
        }
        c.restoreToCount(sc)
    }
}

/**
 * The giant clock with translucent liquid-glass digits, and the date above it.
 * Static, so it is drawn once a minute. Clean glass fill only — no edge
 * effects (no rim, hairline, crescents, glow or bevel): the glyphs are the
 * light-blurred photo seen through glass, with a soft shadow beneath.
 */
class LockClockView(ctx: Context, private val dateOnly: Boolean = false) : View(ctx) {
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = try { Typeface.createFromAsset(ctx.assets, "clock_font.otf") } catch (e: Throwable) { Typeface.create("sans-serif-condensed", Typeface.NORMAL) }; textSize = 400f }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val inP = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN) }
    private val atop = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
    private val tint = Paint().apply { color = Color.argb(14, 255, 255, 255); xfermode = atop }
    private val grad = Paint().apply { xfermode = atop }
    private val shadowP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(85, 0, 0, 0); maskFilter = BlurMaskFilter(Math.max(1f, 16f), BlurMaskFilter.Blur.NORMAL) }
    private val datePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 255, 255, 255); textSize = 36f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); textAlign = Paint.Align.CENTER
        setShadowLayer(8f, 0f, 2f, Color.argb(110, 0, 0, 0))
    }
    private var path = Path(); private var pathFor = ""
    private val glyphBounds = RectF()
    private val dst = RectF(0f, 0f, LockDesign.W, LockDesign.H)
    private val target = RectF(40f, 232f, 680f, 812f)

    private fun timeText(): String = SimpleDateFormat("h:mm", Locale.US).format(Date())

    /**
     * Composes hour + round colon dots + minute. Hour/minute paths are laid
     * out at natural proportions (glyph height = target height, colon gap =
     * dot diameter + 2x26 padding), stretched FILL-style into the target,
     * then the two colon dots are added as true circles at the preserved
     * colon-center fraction.
     */
    private fun buildPath(txt: String) {
        if (txt == pathFor) return
        val pth = Path()
        val parts = txt.split(":")
        if (parts.size == 2) {
            val hp = Path(); tp.getTextPath(parts[0], 0, parts[0].length, 0f, 0f, hp)
            val mp = Path(); tp.getTextPath(parts[1], 0, parts[1].length, 0f, 0f, mp)
            val hb = RectF(); hp.computeBounds(hb, true)
            val mb = RectF(); mp.computeBounds(mb, true)
            val commonH = Math.max(hb.height(), mb.height())
            val s0 = target.height() / commonH
            val hw = hb.width() * s0; val mw = mb.width() * s0
            val dotD = 0.155f * target.height()
            val colonW = dotD + 2f * 26f
            val totalW = hw + colonW + mw
            val mh = Matrix(); mh.setTranslate(-hb.left, -hb.top); mh.postScale(s0, s0); hp.transform(mh)
            val mm = Matrix(); mm.setTranslate(-mb.left, -mb.top); mm.postScale(s0, s0); mm.postTranslate(hw + colonW, 0f); mp.transform(mm)
            pth.addPath(hp); pth.addPath(mp)
            val composed = RectF(0f, 0f, totalW, target.height())
            val colonFrac = (hw + colonW / 2f) / totalW
            val m = Matrix(); m.setRectToRect(composed, target, Matrix.ScaleToFit.FILL); pth.transform(m)
            val cx = target.left + colonFrac * target.width()
            val r = dotD / 2f
            pth.addCircle(cx, target.top + 0.355f * target.height(), r, Path.Direction.CW)
            pth.addCircle(cx, target.top + 0.645f * target.height(), r, Path.Direction.CW)
        } else {
            tp.getTextPath(txt, 0, txt.length, 0f, 0f, pth)
            val b = RectF(); pth.computeBounds(b, true)
            val m = Matrix(); m.setRectToRect(b, target, Matrix.ScaleToFit.FILL); pth.transform(m)
        }
        path = pth; pathFor = txt
        path.computeBounds(glyphBounds, true)
        grad.shader = LinearGradient(0f, target.top, 0f, target.bottom,
            intArrayOf(Color.argb(44, 255, 255, 255), Color.argb(0, 255, 255, 255), Color.argb(0, 10, 12, 16), Color.argb(28, 10, 12, 16)),
            floatArrayOf(0f, 0.5f, 0.5f, 1f), Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        c.save(); LockDesign.apply(c, width, height)
        if (dateOnly) {
            val d = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date())
            c.drawText(d, LockDesign.W / 2f, 178f, datePaint)
        } else {
            buildPath(timeText())
            val blur = LockAssets.glassP ?: LockAssets.blurP
            c.save(); c.translate(0f, 9f); c.drawPath(path, shadowP); c.restore()
            val sc = c.saveLayer(0f, 0f, LockDesign.W, LockDesign.H, null)
            c.drawPath(path, fill)
            if (blur != null) {
                // refraction: sample the glass backdrop scaled 1.05 about the glyph centre
                c.save()
                val rm = Matrix(); rm.setScale(1.05f, 1.05f, glyphBounds.centerX(), glyphBounds.centerY()); c.concat(rm)
                c.drawBitmap(blur, null, dst, inP)
                c.restore()
            }
            c.drawRect(dst, tint)
            c.drawRect(target, grad)
            c.restoreToCount(sc)
        }
        c.restore()
    }
}

/**
 * Liquid-glass notification groups with spring motion, plus the torch/camera
 * buttons. Collapsed: a staircase stack (front card + peeking groups).
 * Expanded: a scrollable grouped list. All motion runs on manual springs via
 * a Choreographer loop that stops as soon as everything settles.
 */
class LockCardsView(ctx: Context) : View(ctx) {

    sealed class Hit {
        object None : Hit()
        object Torch : Hit()
        object Camera : Hit()
        object X : Hit()
        object ClearAll : Hit()
        class Stack(val pkg: String) : Hit()
        class Header(val pkg: String) : Hit()
        class Row(val key: String, val pkg: String) : Hit()
        class Action(val key: String, val idx: Int) : Hit()
    }

    private class Group(val pkg: String, val app: String, val icon: Bitmap?, val items: List<NItem>) {
        val latest: NItem get() = items[0]
        val count: Int get() = items.size
    }

    private class GState {
        val dy = Spring(0f, 0f, 170f, 0.9f, 1.5f, 0.2f)
        val dx = Spring(0f, 0f, 190f, 0.92f, 2f, 0.3f)
        val press = Spring(0f, 0f, 320f, 1f, 0.02f, 0.002f)
        val heightF = Spring(1f, 1f, 170f, 0.92f, 0.02f, 0.002f)
        val topS = Spring(0f, 0f, 260f, 1f, 1.5f, 0.2f)
        var entranceAt = 0L
        var leaving = false
        var latestOnly = false
        var dismissFired = false
        var lastLatestKey = ""
        var stackIdx = 0
        var collapsedTop = 1112f
        var expandedTop = 330f
        var expandedH = 66f
        var rowsH = 0f
        var alpha = 1f
        val rect = RectF()
        val headerRect = RectF()
    }

    private class IState {
        val dx = Spring(0f, 0f, 190f, 0.92f, 2f, 0.3f)
        val hS = Spring(1f, 1f, 190f, 0.95f, 0.02f, 0.002f)
        val actF = Spring(0f, 0f, 210f, 0.92f, 0.02f, 0.002f)
        val press = Spring(0f, 0f, 320f, 1f, 0.02f, 0.002f)
        var leaving = false
        var dismissFired = false
        val rect = RectF()
        val actRects = ArrayList<RectF>()
    }

    // ---- callbacks to the activity ----
    var onDismissItem: ((String) -> Unit)? = null
    var onDismissGroup: ((String) -> Unit)? = null
    var onExpandFrame: ((Float) -> Unit)? = null
    var onSettled: (() -> Unit)? = null

    var items: List<NItem> = emptyList()
        set(v) {
            field = v.take(12)
            rebuildGroups()
            clampScroll()
            invalidate()
            kick()
        }
    var scroll = 0f
        set(v) { field = v; clampScroll(); invalidate(); kick() }
    var torchOn = false
        set(v) { field = v; invalidate() }

    private var groups: List<Group> = emptyList()
    private val gStates = HashMap<String, GState>()
    private val iStates = HashMap<String, IState>()
    private val expandSpring = Spring(0f, 0f, 150f, 0.92f, 0.005f, 0.0005f)
    private val fadeIn = Spring(0f, 0f, 170f, 0.95f, 0.01f, 0.001f)
    private val btnPressL = Spring(0f, 0f, 320f, 1f, 0.02f, 0.002f)
    private val btnPressR = Spring(0f, 0f, 320f, 1f, 0.02f, 0.002f)
    private var warmed = false
    private var dragPkg: String? = null
    private var dragKey: String? = null
    private var pressedActionKey: String? = null
    private var pressedActionIdx = -1
    private var contentH = 0f

    private val cw = 648f; private val cardH = 116f; private val gap = 14f
    private val frontTop = 1112f
    private val listTop = 330f; private val viewBottom = 1400f
    private val headerH = 66f; private val rowH = 78f; private val actH = 64f; private val padB = 14f
    private val btnL = RectF(46f, 1420f, 146f, 1520f)
    private val btnR = RectF(574f, 1420f, 674f, 1520f)
    private val morePill = RectF(280f, 1352f, 440f, 1394f)
    private val clearAll = RectF(428f, 217f, 596f, 273f)
    private val xRect = RectF(616f, 217f, 672f, 273f)

    private val ip = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val barP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(130, 255, 255, 255) }
    private val icoP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(240, 245, 247, 250) }
    private val pressP = Paint().apply { color = Color.WHITE }
    private val divP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f; color = Color.argb(40, 255, 255, 255) }
    private val badgeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 59, 48) }
    private val xP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f; strokeCap = Paint.Cap.ROUND; color = Color.WHITE }
    private val titleP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 29f; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) }
    private val bodyP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(225, 255, 255, 255); textSize = 25f }
    private val metaP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 255, 255, 255); textSize = 21f; textAlign = Paint.Align.RIGHT }
    private val peekSenderP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(235, 255, 255, 255); textSize = 23f; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) }
    private val peekTextP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(210, 255, 255, 255); textSize = 22f }
    private val headP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 44f; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) }
    private val pillT = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 24f; textAlign = Paint.Align.CENTER }
    private val appHeadP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 27f; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) }
    private val subP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 255, 255, 255); textSize = 21f }
    private val senderP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 26f; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) }
    private val rowTextP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(225, 255, 255, 255); textSize = 24f }
    private val rowTimeP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 255, 255, 255); textSize = 20f; textAlign = Paint.Align.RIGHT }
    private val actionT = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 22f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); textAlign = Paint.Align.CENTER }
    private val badgeT = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 16f; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); textAlign = Paint.Align.CENTER }
    private val hintP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 255, 255, 255); textSize = 24f; textAlign = Paint.Align.CENTER }
    private val clipPath = Path()
    private val tmpR = RectF()

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun ago(t: Long): String {
        val m = ((System.currentTimeMillis() - t) / 60000L).toInt()
        return if (m < 1) "now" else if (m < 60) "${m}m" else if (m < 1440) "${m / 60}h" else "${m / 1440}d"
    }
    private fun toDesign(px: Float, py: Float): FloatArray {
        val s = LockDesign.scale(width, height)
        return floatArrayOf((px - (width - LockDesign.W * s) / 2f) / s, (py - translationY - (height - LockDesign.H * s) / 2f) / s)
    }
    fun designScale() = LockDesign.scale(width, height)
    fun expandValue() = expandSpring.value
    fun canExpand() = items.size > 1
    fun itemByKey(key: String): NItem? = items.firstOrNull { it.key == key }
    fun groupLatest(pkg: String): NItem? = groups.firstOrNull { it.pkg == pkg }?.latest

    // ---- groups / states ----

    private fun rebuildGroups() {
        val byPkg = LinkedHashMap<String, MutableList<NItem>>()
        for (it in items) byPkg.getOrPut(it.pkg) { ArrayList() }.add(it)
        val gs = ArrayList<Group>()
        for ((pkg, list) in byPkg) {
            list.sortByDescending { it.time }
            gs.add(Group(pkg, list[0].app, list[0].icon, list))
        }
        gs.sortByDescending { it.latest.time }
        groups = gs
        val now = SystemClock.uptimeMillis()
        val pkgs = HashSet<String>(); val keys = HashSet<String>()
        val newPkgs = ArrayList<String>()
        for (g in gs) {
            pkgs.add(g.pkg)
            val isNew = !gStates.containsKey(g.pkg)
            val st = gStates.getOrPut(g.pkg) { GState() }
            if (isNew) {
                newPkgs.add(g.pkg)
                if (warmed) { st.dy.snap(-170f); st.dy.setTarget(0f); st.entranceAt = now }
            } else if (st.lastLatestKey != g.latest.key && warmed) {
                st.leaving = false; st.dismissFired = false; st.dx.snap(0f)
                st.dy.snap(-170f); st.dy.setTarget(0f); st.entranceAt = now
            }
            st.lastLatestKey = g.latest.key
            for (it in g.items) {
                keys.add(it.key)
                val iNew = !iStates.containsKey(it.key)
                val ist = iStates.getOrPut(it.key) { IState() }
                if (iNew && warmed) { ist.hS.snap(0f); ist.hS.setTarget(1f) }
            }
        }
        gStates.keys.retainAll(pkgs)
        iStates.keys.retainAll(keys)
        computeLayout()
        val e = expandSpring.value
        for (pkg in newPkgs) {
            val st = gStates[pkg] ?: continue
            st.topS.snap(lerp(st.collapsedTop, st.expandedTop, e))
        }
    }

    private fun computeLayout() {
        var idx = 0
        for (g in groups) {
            val st = gStates[g.pkg] ?: continue
            st.stackIdx = idx
            if (!st.leaving) idx++
            st.collapsedTop = frontTop + 36f * Math.min(st.stackIdx, 2)
        }
        var y = listTop - scroll
        var total = 0f
        for (g in groups) {
            val st = gStates[g.pkg] ?: continue
            var rows = 0f
            for (it in g.items) {
                val ist = iStates[it.key]
                rows += rowH * (ist?.hS?.value ?: 1f) + actH * (ist?.actF?.value ?: 0f)
            }
            st.rowsH = rows
            st.expandedH = headerH + st.heightF.value * rows + padB * st.heightF.value
            st.expandedTop = y
            y += st.expandedH + gap
            total += st.expandedH + gap
        }
        contentH = if (groups.isEmpty()) 0f else total - gap
    }

    private fun maxScroll() = Math.max(0f, listTop + contentH - viewBottom)
    private fun clampScroll() { if (scroll > maxScroll()) scroll = maxScroll(); if (scroll < 0f) scroll = 0f }
    fun maxScrollPx() = maxScroll() * LockDesign.scale(width, height)

    // ---- spring frame loop ----

    private val choreo = Choreographer.getInstance()
    private var frameRunning = false
    private var lastFrameNs = 0L
    private val frameCb = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            val dt = if (lastFrameNs == 0L) 1f / 60f else (frameTimeNanos - lastFrameNs) / 1e9f
            lastFrameNs = frameTimeNanos
            val moving = stepSprings(dt)
            invalidate()
            if (moving) choreo.postFrameCallback(this)
            else { frameRunning = false; lastFrameNs = 0L; onSettled?.invoke() }
        }
    }

    fun kick() {
        if (!frameRunning) { frameRunning = true; lastFrameNs = 0L; choreo.postFrameCallback(frameCb) }
    }

    override fun onDetachedFromWindow() {
        choreo.removeFrameCallback(frameCb); frameRunning = false
        super.onDetachedFromWindow()
    }

    private fun stepSprings(dt: Float): Boolean {
        var moving = false
        val e0 = expandSpring.value
        if (expandSpring.update(dt)) moving = true
        if (expandSpring.value != e0) onExpandFrame?.invoke(expandSpring.value)
        if (fadeIn.update(dt)) moving = true
        if (btnPressL.update(dt)) moving = true
        if (btnPressR.update(dt)) moving = true
        computeLayout()
        val now = SystemClock.uptimeMillis()
        val e = expandSpring.value
        val pending = ArrayList<() -> Unit>()
        for (g in groups) {
            val st = gStates[g.pkg] ?: continue
            st.topS.setTarget(lerp(st.collapsedTop, st.expandedTop, e))
            if (st.topS.update(dt)) moving = true
            if (now >= st.entranceAt) { if (st.dy.update(dt)) moving = true } else moving = true
            if (st.dx.update(dt)) moving = true
            if (st.press.update(dt)) moving = true
            if (st.heightF.update(dt)) moving = true
            if (st.leaving && !st.dismissFired && (st.dx.value <= -700f || (st.dx.settled && st.dx.target <= -700f))) {
                st.dismissFired = true
                val pkg = g.pkg; val latestOnly = st.latestOnly; val lk = g.latest.key
                pending.add { if (latestOnly) onDismissItem?.invoke(lk) else onDismissGroup?.invoke(pkg) }
            }
            for (it in g.items) {
                val ist = iStates[it.key] ?: continue
                if (ist.dx.update(dt)) moving = true
                if (ist.hS.update(dt)) moving = true
                if (ist.actF.update(dt)) moving = true
                if (ist.press.update(dt)) moving = true
                if (ist.leaving && !ist.dismissFired && ist.hS.settled && ist.hS.target == 0f && ist.dx.value <= -500f) {
                    ist.dismissFired = true
                    val k = it.key
                    pending.add { onDismissItem?.invoke(k) }
                }
            }
        }
        for (p in pending) p()
        clampScroll()
        return moving
    }

    // ---- public control ----

    fun playEntrance() {
        warmed = true
        expandSpring.snap(0f)
        fadeIn.snap(0f); fadeIn.setTarget(1f)
        val now = SystemClock.uptimeMillis()
        var i = 0
        for (g in groups) {
            val st = gStates[g.pkg] ?: continue
            st.dy.snap(140f); st.dy.setTarget(0f)
            st.entranceAt = now + i * 45L
            st.dx.snap(0f); st.leaving = false; st.dismissFired = false
            i++
        }
        computeLayout()
        for (g in groups) { val st = gStates[g.pkg] ?: continue; st.topS.snap(st.collapsedTop) }
        kick()
    }

    fun resetStates() {
        expandSpring.snap(0f)
        fadeIn.snap(0f)
        scroll = 0f
        dragPkg = null; dragKey = null
        clearPressedTargets()
        for (s in gStates.values) { s.dy.snap(0f); s.dx.snap(0f); s.press.snap(0f); s.heightF.snap(1f); s.leaving = false; s.dismissFired = false; s.entranceAt = 0L }
        for (s in iStates.values) { s.dx.snap(0f); s.hS.snap(1f); s.actF.snap(0f); s.press.snap(0f); s.leaving = false; s.dismissFired = false }
        computeLayout()
        for (g in groups) { val st = gStates[g.pkg] ?: continue; st.topS.snap(st.collapsedTop) }
        invalidate()
    }

    fun setExpandTarget(to: Boolean, velocity: Float = 0f) {
        expandSpring.setTarget(if (to) 1f else 0f, velocity)
        kick()
    }

    fun setExpandValue(v: Float) {
        expandSpring.snap(v.coerceIn(0f, 1f))
        onExpandFrame?.invoke(expandSpring.value)
        kick()
        invalidate()
    }

    fun toggleGroup(pkg: String) {
        val st = gStates[pkg] ?: return
        st.heightF.setTarget(if (st.heightF.target > 0.5f) 0f else 1f)
        kick()
    }

    private fun openActions(key: String) {
        for ((k, s) in iStates) s.actF.setTarget(if (k == key) 1f else 0f)
        kick()
    }

    fun longPress(hit: Hit) {
        when (hit) {
            is Hit.Row -> openActions(hit.key)
            is Hit.Header -> toggleGroup(hit.pkg)
            is Hit.Stack -> {
                setExpandTarget(true)
                groups.firstOrNull { it.pkg == hit.pkg }?.let { openActions(it.latest.key) }
            }
            else -> {}
        }
    }

    // ---- press / drag ----

    fun setPressed(hit: Hit) {
        clearPressedTargets()
        when (hit) {
            is Hit.Torch -> btnPressL.setTarget(1f)
            is Hit.Camera -> btnPressR.setTarget(1f)
            is Hit.Stack -> gStates[hit.pkg]?.press?.setTarget(1f)
            is Hit.Header -> gStates[hit.pkg]?.press?.setTarget(1f)
            is Hit.Row -> iStates[hit.key]?.press?.setTarget(1f)
            is Hit.Action -> { iStates[hit.key]?.press?.setTarget(1f); pressedActionKey = hit.key; pressedActionIdx = hit.idx }
            else -> {}
        }
        kick()
    }

    fun clearPressed() { clearPressedTargets(); kick() }

    private fun clearPressedTargets() {
        btnPressL.setTarget(0f); btnPressR.setTarget(0f)
        for (s in gStates.values) s.press.setTarget(0f)
        for (s in iStates.values) s.press.setTarget(0f)
        pressedActionKey = null; pressedActionIdx = -1
    }

    fun startDrag(hit: Hit) {
        dragPkg = null; dragKey = null
        when (hit) {
            is Hit.Stack -> dragPkg = hit.pkg
            is Hit.Header -> dragPkg = hit.pkg
            is Hit.Row -> dragKey = hit.key
            else -> {}
        }
    }

    fun dragBy(dxDesign: Float) {
        val v = if (dxDesign < 0f) dxDesign else dxDesign * 0.25f
        dragPkg?.let { gStates[it]?.dx?.snap(v) }
        dragKey?.let { iStates[it]?.dx?.snap(v) }
        invalidate()
    }

    fun endDrag(velocity: Float, dismiss: Boolean) {
        dragPkg?.let { pkg ->
            val st = gStates[pkg]
            if (st != null) {
                if (dismiss) {
                    st.leaving = true
                    st.latestOnly = expandSpring.value < 0.5f
                    st.dx.setTarget(-760f, velocity)
                } else st.dx.setTarget(0f, velocity)
            }
        }
        dragKey?.let { key ->
            val ist = iStates[key]
            if (ist != null) {
                if (dismiss) { ist.leaving = true; ist.dx.setTarget(-760f, velocity); ist.hS.setTarget(0f); ist.actF.setTarget(0f) }
                else ist.dx.setTarget(0f, velocity)
            }
        }
        dragPkg = null; dragKey = null
        kick()
    }

    // ---- hit testing ----

    fun hitTest(px: Float, py: Float): Hit {
        val p = toDesign(px, py); val x = p[0]; val y = p[1]
        val e = expandSpring.value
        if (e > 0.5f) {
            if (xRect.contains(x, y)) return Hit.X
            if (clearAll.contains(x, y)) return Hit.ClearAll
            for (g in groups) {
                val st = gStates[g.pkg] ?: continue
                if (st.alpha < 0.3f) continue
                if (st.heightF.value > 0.5f) {
                    for (it in g.items) {
                        val ist = iStates[it.key] ?: continue
                        if (ist.actF.value > 0.5f) for ((ai, ar) in ist.actRects.withIndex()) if (ar.contains(x, y)) return Hit.Action(it.key, ai)
                    }
                    for (it in g.items) {
                        val ist = iStates[it.key] ?: continue
                        if (ist.hS.value > 0.5f && ist.rect.contains(x, y)) return Hit.Row(it.key, g.pkg)
                    }
                }
                if (st.headerRect.contains(x, y)) return Hit.Header(g.pkg)
            }
            return Hit.None
        }
        if (btnL.contains(x, y)) return Hit.Torch
        if (btnR.contains(x, y)) return Hit.Camera
        for (g in groups) {
            val st = gStates[g.pkg] ?: continue
            if (st.alpha < 0.3f) continue
            if (st.rect.contains(x, y)) return Hit.Stack(g.pkg)
        }
        return Hit.None
    }

    // ---- drawing ----

    private fun groupAlpha(st: GState, e: Float): Float {
        val cA = when (st.stackIdx) { 0 -> 1f; 1 -> 0.97f; 2 -> 0.94f; else -> 0f }
        val base = lerp(cA, 1f, e)
        val ent = 1f - (Math.abs(st.dy.value) / 170f).coerceIn(0f, 1f) * 0.85f
        val dis = if (st.dx.value < 0f) (1f + st.dx.value / 760f).coerceIn(0f, 1f) else 1f
        return (base * ent * dis).coerceIn(0f, 1f)
    }

    private fun groupRect(st: GState, e: Float): RectF {
        val si = Math.min(st.stackIdx, 2)
        val sc = 1f - 0.04f * si
        val w = lerp(cw * sc, cw, e)
        val h = lerp(cardH * sc, st.expandedH, e)
        val top = st.topS.value + st.dy.value
        val x = (LockDesign.W - w) / 2f + st.dx.value
        st.rect.set(x, top, x + w, top + h)
        return st.rect
    }

    private fun drawIcon(c: Canvas, bmp: Bitmap?, r: RectF, rad: Float) {
        if (bmp != null) {
            c.save()
            clipPath.reset(); clipPath.addRoundRect(r, rad, rad, Path.Direction.CW); c.clipPath(clipPath)
            c.drawBitmap(bmp, null, r, ip)
            c.restore()
        } else c.drawRoundRect(r, rad, rad, barP)
    }

    private fun drawBadge(c: Canvas, cx: Float, cy: Float, count: Int) {
        val txt = if (count > 99) "99+" else count.toString()
        val w = Math.max(22f, badgeT.measureText(txt) + 12f)
        c.drawRoundRect(cx - w / 2f, cy - 11f, cx + w / 2f, cy + 11f, 11f, 11f, badgeP)
        c.drawText(txt, cx, cy + 5.5f, badgeT)
    }

    override fun onDraw(c: Canvas) {
        c.save(); LockDesign.apply(c, width, height)
        val glass = LockAssets.glassPC ?: LockAssets.blurPC
        val e = expandSpring.value.coerceIn(0f, 1f)
        computeLayout()
        drawChrome(c, glass, e)
        drawHeader(c, glass, e)
        c.save()
        c.clipRect(0f, 290f * e, LockDesign.W, viewBottom + 200f * (1f - e))
        for (gi in groups.indices.reversed()) drawGroup(c, groups[gi], glass, e)
        c.restore()
        c.restore()
    }

    private fun drawChrome(c: Canvas, glass: Bitmap?, e: Float) {
        val cf = (1f - e) * fadeIn.value
        if (cf <= 0.01f) return
        val a = (cf * 255).toInt()
        // buttons with press feedback
        c.save()
        val psL = 1f - 0.01f * btnPressL.value
        if (psL != 1f) c.scale(psL, psL, btnL.centerX(), btnL.centerY())
        LockGlass.draw(c, btnL, 50f, a, glass, 46, if (torchOn) 120 else 0)
        if (btnPressL.value > 0.01f) { pressP.alpha = (22 * btnPressL.value * cf).toInt(); c.drawRoundRect(btnL, 50f, 50f, pressP) }
        c.restore()
        c.save()
        val psR = 1f - 0.01f * btnPressR.value
        if (psR != 1f) c.scale(psR, psR, btnR.centerX(), btnR.centerY())
        LockGlass.draw(c, btnR, 50f, a, glass)
        if (btnPressR.value > 0.01f) { pressP.alpha = (22 * btnPressR.value * cf).toInt(); c.drawRoundRect(btnR, 50f, 50f, pressP) }
        c.restore()
        icoP.color = if (torchOn) Color.argb(a, 30, 34, 40) else Color.argb(a, 245, 247, 250)
        val cx = btnL.centerX(); val cy = btnL.centerY()
        c.drawRoundRect(RectF(cx - 11, cy - 28, cx + 11, cy - 10), 5f, 5f, icoP)
        val tp = Path(); tp.moveTo(cx - 11, cy - 10); tp.lineTo(cx + 11, cy - 10); tp.lineTo(cx + 7, cy + 4); tp.lineTo(cx - 7, cy + 4); tp.close(); c.drawPath(tp, icoP)
        c.drawRoundRect(RectF(cx - 7, cy + 4, cx + 7, cy + 30), 4f, 4f, icoP)
        icoP.color = Color.argb(a, 245, 247, 250)
        val rx = btnR.centerX(); val ry = btnR.centerY()
        c.drawRoundRect(RectF(rx - 28, ry - 18, rx + 28, ry + 22), 10f, 10f, icoP)
        icoP.color = Color.argb(a, 40, 44, 52); c.drawCircle(rx, ry + 2, 13f, icoP)
        icoP.color = Color.argb(a, 245, 247, 250); c.drawCircle(rx, ry + 2, 8f, icoP)
        hintP.alpha = (cf * 0.7f * 255).toInt()
        c.drawText("Swipe up to unlock", LockDesign.W / 2f, 1548f, hintP)
        barP.alpha = (130 * cf).toInt()
        c.drawRoundRect(RectF(LockDesign.W / 2f - 70f, 1566f, LockDesign.W / 2f + 70f, 1572f), 3f, 3f, barP)
        barP.alpha = 130
        if (groups.size > 3) {
            LockGlass.draw(c, morePill, 21f, a, glass, border = false)
            pillT.alpha = a
            c.drawText("+${groups.size - 3} more", LockDesign.W / 2f, 1382f, pillT)
        }
    }

    private fun drawHeader(c: Canvas, glass: Bitmap?, e: Float) {
        if (e <= 0.02f) return
        val a = (e * 255).toInt()
        headP.alpha = a
        c.drawText("Notifications", 40f, 255f, headP)
        LockGlass.draw(c, clearAll, 28f, a, glass, border = false)
        pillT.alpha = a
        c.drawText("Clear all", clearAll.centerX(), clearAll.centerY() + 9f, pillT)
        LockGlass.draw(c, xRect, 28f, a, glass, border = false)
        xP.alpha = a
        val cx = xRect.centerX(); val cy = xRect.centerY()
        c.drawLine(cx - 9f, cy - 9f, cx + 9f, cy + 9f, xP)
        c.drawLine(cx + 9f, cy - 9f, cx - 9f, cy + 9f, xP)
    }

    private fun drawGroup(c: Canvas, g: Group, glass: Bitmap?, e: Float) {
        val st = gStates[g.pkg] ?: return
        val r = groupRect(st, e)
        val alpha = groupAlpha(st, e)
        st.alpha = if (r.bottom < 0f || r.top > LockDesign.H) 0f else alpha
        if (r.bottom < 0f || r.top > LockDesign.H) return
        if (alpha <= 0.01f) return
        val rad = lerp(42f, 36f, e)
        c.save()
        val ps = 1f - 0.01f * st.press.value
        if (ps != 1f) c.scale(ps, ps, r.centerX(), r.centerY())
        LockGlass.draw(c, r, rad, (alpha * 255).toInt(), glass, border = false)
        val ca = alpha * (1f - e)
        if (ca > 0.01f) drawCollapsedContent(c, g, st, r, ca)
        val ea = alpha * e
        if (ea > 0.01f) drawExpandedContent(c, g, st, r, ea, glass)
        if (st.press.value > 0.01f) {
            pressP.alpha = (22 * st.press.value * alpha).toInt()
            c.drawRoundRect(r, rad, rad, pressP)
        }
        c.restore()
    }

    private fun drawCollapsedContent(c: Canvas, g: Group, st: GState, r: RectF, alpha: Float) {
        val sc = c.saveLayerAlpha(r.left - 4, r.top - 4, r.right + 4, r.bottom + 4, (alpha * 255).toInt())
        c.save()
        clipPath.reset(); clipPath.addRoundRect(r, 42f, 42f, Path.Direction.CW); c.clipPath(clipPath)
        val latest = g.latest
        if (st.stackIdx == 0) {
            val ir = RectF(r.left + 24, r.top + 27, r.left + 86, r.top + 89)
            drawIcon(c, g.icon, ir, 16f)
            if (g.count > 1) drawBadge(c, ir.right - 4, ir.top + 4, g.count)
            val tx = ir.right + 20f
            val maxW = r.right - 24f - tx - 130f
            val ttl = if (latest.title.isNotBlank()) latest.title else g.app
            c.drawText(TextUtils.ellipsize(ttl, titleP, maxW, TextUtils.TruncateAt.END).toString(), tx, r.top + 48f, titleP)
            val bw = r.right - 24f - tx
            c.drawText(TextUtils.ellipsize(if (latest.text.isNotBlank()) latest.text else g.app, bodyP, bw, TextUtils.TruncateAt.END).toString(), tx, r.top + 88f, bodyP)
            c.drawText(ago(latest.time), r.right - 26f, r.top + 40f, metaP)
        } else {
            // peeks hang below the front card: only part of the text shows in
            // the strip — one line, sender bold + text, no icon/app/time
            val base = r.bottom - 8f
            val x = r.left + 26f
            val budget = r.width() - 52f
            val senderRaw = (if (latest.title.isNotBlank()) latest.title else g.app) + ": "
            val sender = TextUtils.ellipsize(senderRaw, peekSenderP, budget * 0.6f, TextUtils.TruncateAt.END).toString()
            c.drawText(sender, x, base, peekSenderP)
            val tw = budget - peekSenderP.measureText(sender)
            if (tw > 30f) c.drawText(TextUtils.ellipsize(latest.text, peekTextP, tw, TextUtils.TruncateAt.END).toString(), x + peekSenderP.measureText(sender), base, peekTextP)
        }
        c.restore()
        c.restoreToCount(sc)
    }

    private fun drawExpandedContent(c: Canvas, g: Group, st: GState, r: RectF, alpha: Float, glass: Bitmap?) {
        val sc = c.saveLayerAlpha(r.left - 4, r.top - 4, r.right + 4, r.bottom + 4, (alpha * 255).toInt())
        c.save()
        clipPath.reset(); clipPath.addRoundRect(r, 36f, 36f, Path.Direction.CW); c.clipPath(clipPath)
        // header
        st.headerRect.set(r.left, r.top, r.right, r.top + headerH)
        val hir = RectF(r.left + 20, r.top + 11, r.left + 64, r.top + 55)
        drawIcon(c, g.icon, hir, 12f)
        c.drawText(TextUtils.ellipsize(g.app, appHeadP, r.width() - 100f, TextUtils.TruncateAt.END).toString(), r.left + 76f, r.top + 32f, appHeadP)
        val sub = if (g.count > 1) "${g.count} Notifications" else ago(g.latest.time)
        c.drawText(sub, r.left + 76f, r.top + 54f, subP)
        // rows
        val rowsTop = r.top + headerH
        val rowsClipH = st.heightF.value * st.rowsH
        if (rowsClipH > 0.5f) {
            c.save()
            c.clipRect(r.left, rowsTop, r.right, rowsTop + rowsClipH)
            c.drawLine(r.left + 24f, rowsTop, r.right - 24f, rowsTop, divP)
            var y = rowsTop
            for ((ri, it) in g.items.withIndex()) {
                val ist = iStates[it.key] ?: continue
                val hs = ist.hS.value.coerceIn(0f, 1f)
                val rh = rowH * hs
                val dx = ist.dx.value
                ist.rect.set(r.left + dx, y, r.right + dx, y + rh)
                if (rh > 0.5f) {
                    c.save()
                    c.clipRect(r.left + dx, y, r.right + dx, y + rh)
                    val ra = (hs * 255).toInt()
                    senderP.alpha = ra; rowTextP.alpha = (225 * hs).toInt(); rowTimeP.alpha = (170 * hs).toInt(); ip.alpha = ra
                    val sender = if (it.title.isNotBlank()) it.title else g.app
                    val textW = r.width() - 48f - (if (it.bigPic != null) 70f else 0f)
                    c.drawText(TextUtils.ellipsize(sender, senderP, textW, TextUtils.TruncateAt.END).toString(), r.left + 24f + dx, y + 32f, senderP)
                    c.drawText(TextUtils.ellipsize(it.text, rowTextP, textW, TextUtils.TruncateAt.END).toString(), r.left + 24f + dx, y + 60f, rowTextP)
                    val timeRight = if (it.bigPic != null) r.right - 88f else r.right - 24f
                    c.drawText(ago(it.time), timeRight + dx, y + 30f, rowTimeP)
                    val bp = it.bigPic
                    if (bp != null) {
                        tmpR.set(r.right - 78f + dx, y + 12f, r.right - 24f + dx, y + 66f)
                        c.save()
                        clipPath.reset(); clipPath.addRoundRect(tmpR, 12f, 12f, Path.Direction.CW); c.clipPath(clipPath)
                        val side = Math.min(bp.width, bp.height)
                        val src = Rect((bp.width - side) / 2, (bp.height - side) / 2, (bp.width + side) / 2, (bp.height + side) / 2)
                        c.drawBitmap(bp, src, tmpR, ip)
                        c.restore()
                    }
                    if (ist.press.value > 0.01f) {
                        pressP.alpha = (22 * ist.press.value * hs).toInt()
                        c.drawRect(r.left + dx, y, r.right + dx, y + rh, pressP)
                    }
                    senderP.alpha = 255; rowTextP.alpha = 225; rowTimeP.alpha = 170; ip.alpha = 255
                    c.restore()
                }
                y += rh
                // actions row
                val ah = actH * ist.actF.value
                ist.actRects.clear()
                if (ah > 0.5f && it.actions.isNotEmpty()) {
                    c.save()
                    c.clipRect(r.left + dx, y, r.right + dx, y + ah)
                    c.drawLine(r.left + 24f + dx, y, r.right - 24f + dx, y, divP)
                    var px = r.left + 24f + dx
                    for ((ai, act) in it.actions.withIndex()) {
                        val pw = Math.min(actionT.measureText(act.title) + 36f, 220f)
                        val pr = RectF(px, y + 10f, px + pw, y + 54f)
                        ist.actRects.add(RectF(pr))
                        LockGlass.draw(c, pr, 22f, 255, glass, 30, border = false)
                        if (pressedActionKey == it.key && pressedActionIdx == ai && ist.press.value > 0.01f) {
                            pressP.alpha = (22 * ist.press.value).toInt()
                            c.drawRoundRect(pr, 22f, 22f, pressP)
                        }
                        val label = TextUtils.ellipsize(act.title, actionT, pw - 24f, TextUtils.TruncateAt.END).toString()
                        c.drawText(label, pr.centerX(), pr.centerY() + 8f, actionT)
                        px += pw + 10f
                    }
                    c.restore()
                }
                y += ah
                if (ri < g.items.size - 1) c.drawLine(r.left + 24f, y, r.right - 24f, y, divP)
            }
            c.restore()
        }
        c.restore()
        c.restoreToCount(sc)
    }
}

/** Two floating glass capsules at the top: signal bars + carrier (left), wifi + battery with percent (right). */
class LockBatteryView(ctx: Context) : View(ctx) {
    private var pct = 100; private var charging = false
    private var carrier = ""; private var sig = -1; private var wifi = -1
    private val h = android.os.Handler(android.os.Looper.getMainLooper())
    private var running = false
    // Only redraw when something actually changed: the read is cheap, the draw is not.
    private val poll = object : Runnable { override fun run() { if (!running) return; if (readNet()) invalidate(); h.postDelayed(this, 10000L) } }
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
    private fun readNet(): Boolean {
        val wasCarrier = carrier; val wasSig = sig; val wasWifi = wifi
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
        return carrier != wasCarrier || sig != wasSig || wifi != wasWifi
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        try { read(context.registerReceiver(rx, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))) } catch (e: Throwable) {}
        readNet()
    }
    override fun onDetachedFromWindow() { stop(); try { context.unregisterReceiver(rx) } catch (e: Throwable) {}; super.onDetachedFromWindow() }
    private val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f; color = Color.WHITE }
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val dim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, 255, 255, 255) }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3.5f; strokeCap = Paint.Cap.ROUND }
    private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 24f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); setShadowLayer(4f, 0f, 1f, Color.argb(110, 0, 0, 0)) }
    private fun capsule(c: Canvas, r: RectF) { LockGlass.draw(c, r, 24f, 255, LockAssets.glassPC ?: LockAssets.blurPC, 40) }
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
