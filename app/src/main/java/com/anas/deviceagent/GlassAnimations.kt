package com.anas.deviceagent

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Shader
import android.view.Choreographer
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow

/**
 * GlassAnimations — the animation library for Device Agent (current standard).
 *
 * Everything runs on the existing hand-written spring integrator in
 * LockSprings.kt (semi-implicit Euler, dt clamped to 1/30 s). There is no
 * continuous frame loop: every helper's update() returns true only while it
 * still needs frames, and false the moment it settles — callers stop
 * requesting frames then (see [SpringFrameLoop]). All draw methods are
 * allocation-free after construction.
 *
 * Battery rules baked into this library: springs settle and stop; time-based
 * helpers (shimmer, edge lap, brightness) end on their own; nothing here
 * holds a wakelock or keeps drawing while the screen is off — hosts must
 * stop their loop on hide/screen-off exactly like LockCardsView does.
 */

/** Named spring presets. Values match the springs already proven in the app. */
object GlassSprings {
    /** Stiff, critically damped: press feedback, icon morphs. (320, 1.0) */
    fun snap() = Spring(0f, 0f, 320f, 1f, 0.02f, 0.002f)

    /** The app default feel: entrances, fades. (170, 0.9) */
    fun standard() = Spring(0f, 0f, 170f, 0.9f, 0.05f, 0.001f)

    /** Slow, no overshoot: gentle drifts, page slides. (120, 1.0) */
    fun gentle() = Spring(0f, 0f, 120f, 1f, 0.02f, 0.001f)

    /** Underdamped pop with a visible overshoot: capsule appear, done-pop. (200, 0.62) */
    fun pop() = Spring(0f, 0f, 200f, 0.62f, 0.02f, 0.002f)

    /** Notification-Center expansion feel. (150, 0.92) */
    fun expand() = Spring(0f, 0f, 150f, 0.92f, 0.005f, 0.0005f)

    /** Morph settle (charging card big→capsule). (150, 0.85) */
    fun settle() = Spring(0f, 0f, 150f, 0.85f, 0.02f, 0.002f)

    /** Ring arc sweep-in. (120, 1.0) */
    fun sweep() = Spring(0f, 0f, 120f, 1f, 0.01f, 0.001f)
}

/** Easing helpers (formulas, no Android interpolator objects needed). */
object GlassEase {
    fun clamp01(x: Float): Float = x.coerceIn(0f, 1f)

    /** Smoothstep between edges a..b (same curve the charging morph uses). */
    fun smoothstep(a: Float, b: Float, x: Float): Float {
        val t = clamp01((x - a) / (b - a))
        return t * t * (3f - 2f * t)
    }

    fun easeOutCubic(t: Float): Float {
        val u = 1f - clamp01(t)
        return 1f - u * u * u
    }

    /** Same curve as android DecelerateInterpolator(factor): 1-(1-t)^(2*factor). */
    fun decelerate(t: Float, factor: Float = 2f): Float =
        1f - (1f - clamp01(t)).pow(2f * factor)

    fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}

/**
 * Choreographer frame loop that stops by itself: [onFrame] receives dt in
 * seconds and returns true while more frames are needed. Call [kick] when
 * something starts moving; the loop reposts only while [onFrame] says so.
 * Call [stop] from onDetachedFromWindow / onHide.
 */
class SpringFrameLoop(private val onFrame: (dt: Float) -> Boolean) : Choreographer.FrameCallback {
    private var lastNanos = 0L
    var running: Boolean = false
        private set

    fun kick() {
        if (running) return
        running = true
        lastNanos = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    fun stop() {
        if (!running) return
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        val dt = if (lastNanos == 0L) 1f / 60f else (frameTimeNanos - lastNanos) / 1e9f
        lastNanos = frameTimeNanos
        if (onFrame(dt)) Choreographer.getInstance().postFrameCallback(this) else running = false
    }
}

/**
 * Staggered entrance: item i starts [delayMs] after item i-1, rising from
 * [risePx] design px below its place while fading in — the lock-screen card
 * entrance (45 ms stagger, 140 px rise). Springs are allocated once.
 */
class StaggeredEntrance(
    val count: Int,
    private val delayMs: Long = 45L,
    private val risePx: Float = 140f
) {
    private val dy = Array(count) { Spring(0f, 0f, 170f, 0.9f, 1.5f, 0.2f) }
    private val fade = Array(count) { Spring(0f, 0f, 170f, 0.95f, 0.01f, 0.001f) }
    private val startAt = LongArray(count)

    fun start(nowMs: Long) {
        for (i in 0 until count) {
            dy[i].snap(risePx); dy[i].setTarget(0f)
            fade[i].snap(0f); fade[i].setTarget(1f)
            startAt[i] = nowMs + i * delayMs
        }
    }

    /** True while any item still needs frames. */
    fun update(dt: Float, nowMs: Long): Boolean {
        var moving = false
        for (i in 0 until count) {
            if (nowMs >= startAt[i]) {
                if (dy[i].update(dt)) moving = true
                if (fade[i].update(dt)) moving = true
            } else moving = true
        }
        return moving
    }

    fun offsetY(i: Int): Float = dy[i].value

    /** Entrance alpha: fade-in combined with the rise factor (1 - dy/170*0.85). */
    fun alpha(i: Int): Float =
        (fade[i].value * (1f - (dy[i].value / 170f).coerceIn(0f, 1f) * 0.85f)).coerceIn(0f, 1f)
}

/**
 * Capsule pop-in/out (charging capsule, study-timer capsule): a visibility
 * spring plus a pop spring. scale = (0.92 + 0.08*vis) * pop, alpha = vis.
 * [donePop] replays the small 0.92→1 overshoot used when a timer finishes.
 */
class CapsulePop {
    private val vis = GlassSprings.pop()
    private val popS = GlassSprings.pop().apply { snap(1f) }

    fun show() = vis.setTarget(1f)
    fun hide() = vis.setTarget(0f)
    fun snapShown() { vis.snap(1f); popS.snap(1f) }
    fun snapHidden() { vis.snap(0f); popS.snap(1f) }
    fun donePop() { popS.snap(0.92f); popS.setTarget(1f) }

    fun update(dt: Float): Boolean {
        val a = vis.update(dt); val b = popS.update(dt)
        return a || b
    }

    val visible: Boolean get() = vis.value > 0.001f || !vis.settled
    fun scale(): Float = (0.92f + 0.08f * vis.value) * popS.value
    fun alpha(): Float = vis.value.coerceIn(0f, 1f)
}

/** Ring sweep-in: spring-driven arc sweep 0→1, drawn through GlassIcons.ring. */
class RingSweep {
    private val sweepS = GlassSprings.sweep()

    fun start() { sweepS.snap(0f); sweepS.setTarget(1f) }
    fun snapDone() = sweepS.snap(1f)
    fun update(dt: Float): Boolean = sweepS.update(dt)
    val value: Float get() = sweepS.value

    fun draw(
        c: Canvas, cx: Float, cy: Float, r: Float, strokeW: Float, frac: Float,
        color: Int = GlassIcons.GREEN, alpha: Int = 255, trackAlpha: Int = 170
    ) = GlassIcons.ring(c, cx, cy, r, strokeW, frac, color, alpha, trackAlpha, sweepS.value)
}

/**
 * Shimmer sweep: a diagonal light band crossing a glass rect once over
 * [durationMs]. Time-based (not a spring); update() returns false when the
 * pass is over so the host stops requesting frames.
 */
class ShimmerSweep(private val durationMs: Long = 900L, private val bandFrac: Float = 0.35f) {
    private var startMs = -1L
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val matrix = Matrix()
    private val clipPath = Path()
    private var gradient: LinearGradient? = null

    fun start(nowMs: Long) { startMs = nowMs }

    fun update(nowMs: Long): Boolean =
        startMs >= 0 && nowMs - startMs < durationMs

    fun progress(nowMs: Long): Float =
        if (startMs < 0) 1f else GlassEase.clamp01((nowMs - startMs).toFloat() / durationMs)

    /** Draws the band clipped to the rounded [rect]. Call after the glass body. */
    fun draw(c: Canvas, rect: RectF, radius: Float, nowMs: Long, strength: Int = 70) {
        val p = progress(nowMs)
        if (p >= 1f) return
        val bandW = rect.width() * bandFrac
        val cx = rect.left - bandW + p * (rect.width() + 2f * bandW)
        if (gradient == null) {
            gradient = LinearGradient(
                0f, 0f, 1f, 0f,
                intArrayOf(Color.TRANSPARENT, Color.argb(255, 255, 255, 255), Color.TRANSPARENT),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
            )
        }
        matrix.reset()
        matrix.postScale(bandW * 2f, 1f)
        matrix.postRotate(-18f)
        matrix.postTranslate(cx, rect.centerY())
        gradient!!.setLocalMatrix(matrix)
        paint.shader = gradient
        paint.alpha = (strength * kotlin.math.sin(p * Math.PI)).toInt().coerceIn(0, 255)
        clipPath.reset()
        clipPath.addRoundRect(rect, radius, radius, Path.Direction.CW)
        c.save()
        c.clipPath(clipPath)
        c.drawRect(rect, paint)
        c.restore()
        paint.shader = null
    }
}

/**
 * Page switch for multiple lock screens: a fractional page position on a
 * spring; neighbouring pages slide, scale down slightly and fade as they
 * leave. [goTo] accepts a fling velocity in pages/second.
 */
class PageSwitch(val pageCount: Int) {
    private val pos = GlassSprings.gentle()

    val position: Float get() = pos.value
    val currentPage: Int get() = pos.target.toInt().coerceIn(0, pageCount - 1)

    fun goTo(page: Int, velocityPagesPerSec: Float = 0f) =
        pos.setTarget(page.coerceIn(0, pageCount - 1).toFloat(), velocityPagesPerSec)

    fun snapTo(page: Int) = pos.snap(page.coerceIn(0, pageCount - 1).toFloat())

    fun update(dt: Float): Boolean = pos.update(dt)

    /** Horizontal offset of [page] in design px for a page width of [pageWidthPx]. */
    fun offsetX(page: Int, pageWidthPx: Float): Float = (page - pos.value) * pageWidthPx

    fun scaleFor(page: Int): Float = 1f - 0.06f * min(1f, abs(page - pos.value))
    fun alphaFor(page: Int): Float = 1f - 0.35f * min(1f, abs(page - pos.value))

    /** Applies this page's slide+scale about (centerX, centerY). Caller restores. */
    fun applyTransform(c: Canvas, page: Int, pageWidthPx: Float, centerX: Float, centerY: Float) {
        val s = scaleFor(page)
        c.translate(offsetX(page, pageWidthPx), 0f)
        c.scale(s, s, centerX, centerY)
    }
}

/**
 * Focus crossfade (Focus modes): springs a 0..1 focus factor; drawing dims
 * the surface and shifts it toward a tint colour (e.g. warm for sleep,
 * cool for study). Dim strength at full focus is 0.45 alpha.
 */
class FocusCrossfade(private val dimStrength: Float = 0.45f) {
    private val f = GlassSprings.expand()
    private val paint = Paint()

    val factor: Float get() = f.value
    fun setFocus(on: Boolean) = f.setTarget(if (on) 1f else 0f)
    fun snap(on: Boolean) = f.snap(if (on) 1f else 0f)
    fun update(dt: Float): Boolean = f.update(dt)

    /** Draws the dim+tint overlay over [rect]. Call after the content. */
    fun draw(c: Canvas, rect: RectF, tintColor: Int) {
        val a = (dimStrength * f.value * 255f).toInt().coerceIn(0, 255)
        if (a <= 0) return
        paint.color = Color.argb(a, Color.red(tintColor), Color.green(tintColor), Color.blue(tintColor))
        c.drawRect(rect, paint)
    }
}

/**
 * Play↔pause icon morph: 0 = play triangle, 1 = pause bars. The triangle
 * fades/shrinks while the bars grow apart — a geometry morph, not a swap.
 */
class PlayPauseMorph {
    private val m = GlassSprings.snap()

    fun setPlaying(playing: Boolean) = m.setTarget(if (playing) 1f else 0f)
    fun snap(playing: Boolean) = m.snap(if (playing) 1f else 0f)
    fun update(dt: Float): Boolean = m.update(dt)
    val value: Float get() = m.value

    fun draw(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = GlassIcons.COLOR, alpha: Int = 255) {
        val t = m.value.coerceIn(0f, 1f)
        if (t < 0.999f) {
            c.save()
            val s = 1f - 0.15f * t
            c.scale(s, s, cx, cy)
            GlassIcons.play(c, cx, cy, size, color, (alpha * (1f - t)).toInt())
            c.restore()
        }
        if (t > 0.001f) {
            c.save()
            val s = 0.7f + 0.3f * t
            c.scale(s, s, cx, cy)
            GlassIcons.pause(c, cx, cy, size, color, (alpha * t).toInt())
            c.restore()
        }
    }
}

/**
 * Press feedback (cards, buttons): spring scale 1 - 0.01*press plus a white
 * overlay of alpha 22*press — the exact values the lock screen already uses.
 */
class PressFeedback {
    private val press = GlassSprings.snap()

    fun down() = press.setTarget(1f)
    fun up() = press.setTarget(0f)
    fun update(dt: Float): Boolean = press.update(dt)
    val value: Float get() = press.value

    fun scale(): Float = 1f - 0.01f * press.value
    fun overlayAlpha(): Int = (22f * press.value).toInt().coerceIn(0, 255)

    /** Scales about (cx,cy). Caller restores the canvas. */
    fun applyScale(c: Canvas, cx: Float, cy: Float) {
        val s = scale()
        if (s != 1f) c.scale(s, s, cx, cy)
    }
}

/**
 * Notification-card enter/exit: rise+fade in, slide-left+fade out, with the
 * same spring values and alpha factors as LockCardsView (rise 140 px, exit
 * to -760 px, dismiss fires at -700 px). [exit] accepts a fling velocity in
 * design px/second.
 */
class CardEnterExit(private val risePx: Float = 140f, private val exitPx: Float = -760f) {
    private val dy = Spring(0f, 0f, 170f, 0.9f, 1.5f, 0.2f)
    private val dx = Spring(0f, 0f, 190f, 0.92f, 2f, 0.3f)
    private val fade = Spring(0f, 0f, 170f, 0.95f, 0.01f, 0.001f)

    fun enter() {
        dx.snap(0f)
        dy.snap(risePx); dy.setTarget(0f)
        fade.snap(0f); fade.setTarget(1f)
    }

    fun exit(velocityPxPerSec: Float = 0f) {
        dx.setTarget(exitPx, velocityPxPerSec)
        fade.setTarget(0f)
    }

    fun update(dt: Float): Boolean {
        val a = dy.update(dt); val b = dx.update(dt); val d = fade.update(dt)
        return a || b || d
    }

    val offsetX: Float get() = dx.value
    val offsetY: Float get() = dy.value

    fun alpha(): Float {
        val riseF = 1f - (dy.value / 170f).coerceIn(0f, 1f) * 0.85f
        val exitF = (1f + dx.value / 760f).coerceIn(0f, 1f)
        return (fade.value * riseF * exitF).coerceIn(0f, 1f)
    }

    /** True once the card has slid far enough to fire its dismiss (dx <= -700). */
    val exited: Boolean get() = dx.value <= -700f
}

/**
 * Green edge lap (AOD new-message signal): a bright head with a fading trail
 * runs [laps] times around a rounded rect over [durationMs] — defaults match
 * the shipped AOD runner (2 laps, 2200 ms, trail 38% of the perimeter,
 * 64 segments, halo rgb(120,255,170), core rgb(175,255,210)).
 */
class EdgeLap(
    private val laps: Int = 2,
    private val durationMs: Long = 2200L,
    private val trailFrac: Float = 0.38f,
    private val segments: Int = 64
) {
    private var startMs = -1L
    private val path = Path()
    private val measure = PathMeasure()
    private val pos = FloatArray(2)
    private val tan = FloatArray(2)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private var cachedL = Float.NaN; private var cachedT = Float.NaN
    private var cachedR = Float.NaN; private var cachedB = Float.NaN
    private var cachedRad = Float.NaN
    private var total = 0f

    fun start(nowMs: Long) { startMs = nowMs }

    fun update(nowMs: Long): Boolean = startMs >= 0 && nowMs - startMs < durationMs

    fun progress(nowMs: Long): Float =
        if (startMs < 0) 1f else GlassEase.clamp01((nowMs - startMs).toFloat() / durationMs)

    private fun ensurePath(rect: RectF, radius: Float) {
        if (rect.left == cachedL && rect.top == cachedT && rect.right == cachedR &&
            rect.bottom == cachedB && radius == cachedRad
        ) return
        cachedL = rect.left; cachedT = rect.top; cachedR = rect.right; cachedB = rect.bottom
        cachedRad = radius
        path.reset()
        path.addRoundRect(rect, radius, radius, Path.Direction.CW)
        measure.setPath(path, false)
        total = measure.length
    }

    /** Draws the lap inside [rect]. Call while [update] is true. */
    fun draw(c: Canvas, rect: RectF, radius: Float, nowMs: Long) {
        val p = progress(nowMs)
        if (p >= 1f) return
        ensurePath(rect, radius)
        if (total <= 0f) return
        val head = (p * laps * total) % total
        val trail = trailFrac * total
        val segLen = trail / segments
        for (i in 0 until segments) {
            val f = 1f - i.toFloat() / segments // 1 at head → 0 at tail
            val d0 = head - i * segLen
            val d1 = head - (i + 1) * segLen
            paint.color = Color.rgb(120, 255, 170)
            paint.alpha = (120f * f * f).toInt().coerceIn(0, 255)
            paint.strokeWidth = 11f * (0.35f + 0.65f * f)
            drawSeg(c, d0, d1)
            paint.color = Color.rgb(175, 255, 210)
            paint.alpha = (50f + 205f * f * f).toInt().coerceIn(0, 255)
            paint.strokeWidth = 5f * (0.4f + 0.6f * f)
            drawSeg(c, d0, d1)
        }
        measure.getPosTan(head, pos, tan)
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(225, 255, 238)
        paint.alpha = 255
        c.drawCircle(pos[0], pos[1], 7f, paint)
        paint.style = Paint.Style.STROKE
    }

    private fun drawSeg(c: Canvas, d0: Float, d1: Float) {
        var a = d0 % total; if (a < 0) a += total
        var b = d1 % total; if (b < 0) b += total
        measure.getPosTan(a, pos, tan)
        val x0 = pos[0]; val y0 = pos[1]
        measure.getPosTan(b, pos, tan)
        c.drawLine(x0, y0, pos[0], pos[1], paint)
    }
}

/**
 * Brightness ease: eases a 0..1 brightness value from [from] to [to] over a
 * duration with an ease-out-cubic curve (AOD boost 0.02→0.35 over ~6 s is
 * start(0.02f, 0.35f, 6000) then start(0.35f, 0.02f, 1500) to dim back).
 */
class BrightnessEase {
    private var from = 0f
    private var to = 0f
    private var startMs = -1L
    private var durationMs = 1L

    fun start(from: Float, to: Float, durationMs: Long, nowMs: Long) {
        this.from = from; this.to = to
        this.durationMs = durationMs.coerceAtLeast(1L)
        startMs = nowMs
    }

    fun snap(value: Float) { from = value; to = value; startMs = -1L }

    fun update(nowMs: Long): Boolean = startMs >= 0 && nowMs - startMs < durationMs

    fun value(nowMs: Long): Float {
        if (startMs < 0) return to
        val p = GlassEase.clamp01((nowMs - startMs).toFloat() / durationMs)
        return GlassEase.lerp(from, to, GlassEase.easeOutCubic(p))
    }
}
