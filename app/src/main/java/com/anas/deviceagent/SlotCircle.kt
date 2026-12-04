package com.anas.deviceagent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.text.TextPaint
import android.view.View
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.FloatPropertyCompat
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import java.util.Calendar

/** What the one glass circle under the clock is showing. */
enum class SlotState { NONE, STUDY_RUNNING, STUDY_DONE, DND, SLEEP, EXAM }

/**
 * The circle's state: one place that decides what is on screen, in the agreed
 * priority. Charging is not here - the charging view owns the slot while it is
 * visible, so the circle hides and the charging ring draws in the same place.
 *
 * Everything is read when the lock screen draws. No polling, no service, no
 * alarm: the only live signal is the interruption filter, which the app already
 * receives through its notification listener.
 */
object Slot {
    /** Right under the clock, the slot the capsule used. 96 x 96 design px. */
    val RECT = RectF(522f, 852f, 618f, 948f)

    private fun p(c: Context) = c.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    fun dndOn(c: Context): Boolean = try {
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        when (nm.currentInterruptionFilter) {
            android.app.NotificationManager.INTERRUPTION_FILTER_NONE,
            android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY,
            android.app.NotificationManager.INTERRUPTION_FILTER_ALARMS -> true
            else -> am.ringerMode == AudioManager.RINGER_MODE_SILENT
        }
    } catch (e: Throwable) {
        try {
            (c.getSystemService(Context.AUDIO_SERVICE) as AudioManager).ringerMode == AudioManager.RINGER_MODE_SILENT
        } catch (e2: Throwable) { false }
    }

    /** Bedtime window from settings, minutes after local midnight; may wrap past midnight. */
    fun sleepWindow(c: Context, now: Calendar = Calendar.getInstance()): Boolean {
        val pr = p(c)
        if (!pr.getBoolean("sleep_on", false)) return false
        val from = pr.getInt("sleep_from", 22 * 60)
        val to = pr.getInt("sleep_to", 7 * 60)
        val mins = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        return if (from <= to) mins >= from && mins < to else mins >= from || mins < to
    }

    fun state(c: Context): SlotState {
        if (!StudyTimer.onLock(c)) return SlotState.NONE
        val s = StudyTimer.session(c)
        if (s != null) return if (s.running) SlotState.STUDY_RUNNING else SlotState.STUDY_DONE
        if (dndOn(c)) return SlotState.DND
        if (sleepWindow(c)) return SlotState.SLEEP
        if (Exams.next(c) != null) return SlotState.EXAM
        return SlotState.NONE
    }
}

/**
 * The 3D glass disc and its glyphs. Same material language as the rest of the
 * lock screen (blurred backdrop, sheen, rim light) but built as an object with
 * depth: highlight top-left, dark inner shade bottom-right, a specular blob and
 * a soft shadow under it.
 */
object SlotDraw {
    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spec = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shadowP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyphStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val ringP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val clip = Path()
    private val moonA = Path()
    private val moonB = Path()
    private val moon = Path()
    private val tmp = RectF()

    private val timeP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.BOLD); textAlign = Paint.Align.CENTER
        color = Color.WHITE; setShadowLayer(5f, 0f, 1.5f, Color.argb(190, 0, 20, 40))
    }
    private val numP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.BOLD); textAlign = Paint.Align.CENTER
        color = Color.WHITE; setShadowLayer(5f, 0f, 1.5f, Color.argb(190, 0, 20, 40))
    }
    private val unitP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.NORMAL); textAlign = Paint.Align.CENTER
        color = Color.WHITE; setShadowLayer(4f, 0f, 1f, Color.argb(180, 0, 20, 40))
    }

    private fun alphaOf(base: Int, a: Int) = (base * a / 255f).toInt().coerceIn(0, 255)

    fun disc(c: Canvas, alpha: Int) {
        val r = Slot.RECT
        val cx = r.centerX()
        val cy = r.centerY()
        val rad = r.width() / 2f
        // soft shadow so the disc sits above the wallpaper (a gradient, not a
        // mask filter: blur masks are ignored on a hardware canvas)
        shadowP.shader = RadialGradient(
            cx, cy + rad * 0.18f, rad * 1.24f,
            intArrayOf(Color.argb(alphaOf(130, alpha), 0, 8, 20), Color.argb(0, 0, 8, 20)),
            floatArrayOf(0.52f, 1f), Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy + rad * 0.18f, rad * 1.24f, shadowP)
        shadowP.shader = null

        clip.reset()
        clip.addCircle(cx, cy, rad, Path.Direction.CW)
        val sc = c.saveLayerAlpha(r.left - 6f, r.top - 6f, r.right + 6f, r.bottom + 6f, alpha)
        c.save()
        c.clipPath(clip)
        // glass body: bright top-left falling to a cool tint bottom-right
        body.shader = RadialGradient(
            cx - rad * 0.36f, cy - rad * 0.42f, rad * 1.55f,
            intArrayOf(
                Color.argb(238, 255, 255, 255),
                Color.argb(140, 255, 255, 255),
                Color.argb(56, 226, 238, 255),
                Color.argb(120, 132, 166, 208)
            ),
            floatArrayOf(0f, 0.16f, 0.52f, 1f), Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, rad, body)
        // darker inner shade at the bottom, the depth of the object
        shade.shader = LinearGradient(0f, cy - rad * 0.15f, 0f, cy + rad,
            intArrayOf(Color.argb(0, 10, 30, 60), Color.argb(96, 10, 30, 60)), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, rad, shade)
        // specular blob, top-left
        spec.shader = RadialGradient(cx - rad * 0.34f, cy - rad * 0.48f, rad * 0.62f,
            intArrayOf(Color.argb(240, 255, 255, 255), Color.argb(0, 255, 255, 255)), Shader.TileMode.CLAMP)
        tmp.set(cx - rad * 0.74f, cy - rad * 0.88f, cx + rad * 0.14f, cy - rad * 0.14f)
        c.drawOval(tmp, spec)
        c.restore()
        // rim light, on top of the body
        rim.color = Color.argb(alphaOf(160, alpha), 255, 255, 255)
        rim.strokeWidth = 1.3f
        c.drawCircle(cx, cy, rad - 0.7f, rim)
        c.restoreToCount(sc)
    }

    private fun check(c: Canvas, cx: Float, cy: Float, s: Float, a: Int) {
        glyphStroke.color = Color.WHITE
        glyphStroke.alpha = a
        glyphStroke.strokeWidth = s * 0.15f
        val p = Path()
        p.moveTo(cx - s * 0.34f, cy + s * 0.02f)
        p.lineTo(cx - s * 0.08f, cy + s * 0.28f)
        p.lineTo(cx + s * 0.36f, cy - s * 0.26f)
        c.drawPath(p, glyphStroke)
    }

    private fun dnd(c: Canvas, cx: Float, cy: Float, s: Float, a: Int) {
        glyphStroke.color = Color.WHITE
        glyphStroke.alpha = a
        glyphStroke.strokeWidth = s * 0.14f
        c.drawCircle(cx, cy, s * 0.42f, glyphStroke)
        c.drawLine(cx - s * 0.30f, cy, cx + s * 0.30f, cy, glyphStroke)
    }

    private fun crescent(c: Canvas, cx: Float, cy: Float, s: Float, a: Int) {
        moonA.reset(); moonA.addCircle(cx, cy, s * 0.46f, Path.Direction.CW)
        moonB.reset(); moonB.addCircle(cx + s * 0.27f, cy - s * 0.17f, s * 0.40f, Path.Direction.CW)
        moon.reset()
        moon.op(moonA, moonB, Path.Op.DIFFERENCE)
        glyph.color = Color.WHITE
        glyph.alpha = a
        c.drawPath(moon, glyph)
        glyph.alpha = (a * 0.8f).toInt()
        c.drawCircle(cx + s * 0.30f, cy - s * 0.44f, s * 0.045f, glyph)
        c.drawCircle(cx + s * 0.42f, cy - s * 0.24f, s * 0.032f, glyph)
    }

    private fun bolt(c: Canvas, cx: Float, cy: Float, s: Float, a: Int) {
        val p = Path()
        p.moveTo(cx + s * 0.08f, cy - s * 0.48f)
        p.lineTo(cx - s * 0.26f, cy + s * 0.08f)
        p.lineTo(cx - s * 0.02f, cy + s * 0.08f)
        p.lineTo(cx - s * 0.10f, cy + s * 0.48f)
        p.lineTo(cx + s * 0.26f, cy - s * 0.10f)
        p.lineTo(cx + s * 0.02f, cy - s * 0.10f)
        p.close()
        glyph.color = Color.WHITE
        glyph.alpha = a
        c.drawPath(p, glyph)
    }

    fun content(c: Canvas, st: SlotState, s: StudyTimer.Session?, cd: Exams.Countdown?, ringFrac: Float, a: Int) {
        val r = Slot.RECT
        val cx = r.centerX()
        val cy = r.centerY()
        val rad = r.width() / 2f
        when (st) {
            SlotState.STUDY_RUNNING -> {
                ringP.strokeWidth = 4.5f
                ringP.color = Color.WHITE
                ringP.alpha = (a * 0.26f).toInt()
                c.drawCircle(cx, cy, rad - 5f, ringP)
                ringP.color = Color.rgb(52, 199, 89)
                ringP.alpha = a
                val sweep = 360f * ringFrac.coerceIn(0f, 1f)
                if (sweep > 0f) c.drawArc(RectF(cx - rad + 5f, cy - rad + 5f, cx + rad - 5f, cy + rad - 5f), -90f, sweep, false, ringP)
                timeP.textSize = 20f
                timeP.alpha = a
                c.drawText(s?.clock() ?: "25:00", cx, cy + 7f, timeP)
            }
            SlotState.STUDY_DONE -> {
                ringP.strokeWidth = 4.5f
                ringP.color = Color.rgb(52, 199, 89)
                ringP.alpha = a
                c.drawCircle(cx, cy, rad - 5f, ringP)
                check(c, cx, cy, rad * 0.92f, a)
            }
            SlotState.DND -> dnd(c, cx, cy, rad * 1.05f, a)
            SlotState.SLEEP -> crescent(c, cx, cy, rad * 1.02f, a)
            SlotState.EXAM -> {
                if (cd != null) {
                    numP.textSize = 30f
                    numP.alpha = a
                    c.drawText(Exams.arabic(cd.days), cx, cy + 4f, numP)
                    unitP.textSize = 11f
                    unitP.alpha = (a * 0.92f).toInt()
                    c.drawText(if (cd.today) "امتحان" else "يوم", cx, cy + 20f, unitP)
                }
            }
            else -> {}
        }
    }
}

/**
 * The lock-screen circle. One glass disc, six states, spring-driven motion from
 * androidx.dynamicanimation. It wakes once a second only while a countdown is on
 * screen, once every five seconds otherwise, and not at all while hidden.
 */
class CircleSlotView(ctx: Context) : View(ctx) {
    /** Charging owns the slot while it is visible: it shows first and folds away. */
    var chargingOwnsSlot: (() -> Boolean)? = null

    private var ringFrac = 0f
    private var pop = 1f
    private var mix = 1f
    private var state = SlotState.NONE

    private val h = Handler(Looper.getMainLooper())
    private var ticking = false
    private var lastKey = ""
    private var entrance: SpringAnimation? = null
    private var entranceY: SpringAnimation? = null
    private val ringSpring: SpringAnimation
    private val popSpring: SpringAnimation
    private val mixSpring: SpringAnimation

    private val RING = object : FloatPropertyCompat<CircleSlotView>("ringFrac") {
        override fun getValue(v: CircleSlotView) = v.ringFrac
        override fun setValue(v: CircleSlotView, value: Float) {
            v.ringFrac = value.coerceIn(0f, 1f)
            v.invalidate(v.dirtyRect())
        }
    }
    private val POP = object : FloatPropertyCompat<CircleSlotView>("pop") {
        override fun getValue(v: CircleSlotView) = v.pop
        override fun setValue(v: CircleSlotView, value: Float) {
            v.pop = value
            v.invalidate(v.dirtyRect())
        }
    }
    private val MIX = object : FloatPropertyCompat<CircleSlotView>("mix") {
        override fun getValue(v: CircleSlotView) = v.mix
        override fun setValue(v: CircleSlotView, value: Float) {
            v.mix = value
            v.invalidate(v.dirtyRect())
        }
    }

    init {
        ringSpring = SpringAnimation(this, RING).apply {
            spring.stiffness = SpringForce.STIFFNESS_LOW
            spring.dampingRatio = 0.9f
        }
        popSpring = SpringAnimation(this, POP).apply {
            spring.stiffness = SpringForce.STIFFNESS_HIGH
            spring.dampingRatio = 0.55f
        }
        mixSpring = SpringAnimation(this, MIX).apply {
            spring.stiffness = SpringForce.STIFFNESS_HIGH
            spring.dampingRatio = 0.8f
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!ticking) return
            val now = System.currentTimeMillis()
            val s = StudyTimer.session(context)
            val key = key()
            if (key != lastKey) {
                lastKey = key
                onStateMaybeChanged()
            }
            if (s != null && s.running) {
                ringSpring.animateToFinalPosition(s.progress)
                h.postDelayed(this, 1000L - now % 1000L + 12L)
            } else {
                h.postDelayed(this, 5000L)
            }
        }
    }

    /** Entrance: the disc springs up from 0.6 like a physical object landing. */
    fun start() {
        if (ticking) return
        ticking = true
        lastKey = key()
        state = Slot.state(context)
        scaleX = 0.6f
        scaleY = 0.6f
        entrance?.cancel()
        entranceY?.cancel()
        entrance = SpringAnimation(this, DynamicAnimation.SCALE_X, 1f).apply {
            spring.stiffness = SpringForce.STIFFNESS_MEDIUM
            spring.dampingRatio = 0.8f
            start()
        }
        entranceY = SpringAnimation(this, DynamicAnimation.SCALE_Y, 1f).apply {
            spring.stiffness = SpringForce.STIFFNESS_MEDIUM
            spring.dampingRatio = 0.8f
            start()
        }
        h.post(tick)
    }

    fun stop() {
        ticking = false
        h.removeCallbacks(tick)
        entrance?.cancel()
        entranceY?.cancel()
        ringSpring.cancel()
        popSpring.cancel()
        mixSpring.cancel()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    /** Everything the circle's content depends on. */
    private fun key(): String {
        if (chargingOwnsSlot?.invoke() == true) return "charging"
        return when (val st = Slot.state(context)) {
            SlotState.STUDY_RUNNING -> "run"
            SlotState.STUDY_DONE -> "done"
            SlotState.EXAM -> {
                val cd = Exams.next(context)
                "exam|${cd?.days}|${cd?.name}"
            }
            else -> st.name
        }
    }

    private fun onStateMaybeChanged() {
        val st = Slot.state(context)
        if (st == state) return
        state = st
        mix = 0f
        mixSpring.animateToFinalPosition(1f)
        if (st == SlotState.STUDY_DONE) {
            pop = 1.16f
            popSpring.animateToFinalPosition(1f)
        }
        invalidate()
    }

    /** Only the disc's own pixels, never the whole screen. */
    fun dirtyRect(): android.graphics.Rect {
        val sc = LockDesign.scale(width, height)
        val ox = (width - LockDesign.W * sc) / 2f
        val oy = (height - LockDesign.H * sc) / 2f
        val r = Slot.RECT
        val pad = 16f
        return android.graphics.Rect(
            (ox + (r.left - pad) * sc).toInt(),
            (oy + (r.top - pad) * sc).toInt(),
            (ox + (r.right + pad) * sc).toInt(),
            (oy + (r.bottom + pad) * sc).toInt()
        )
    }

    private fun visible(): Boolean {
        if (chargingOwnsSlot?.invoke() == true) return false
        return Slot.state(context) != SlotState.NONE
    }

    override fun onDraw(c: Canvas) {
        if (!visible()) return
        val st = Slot.state(context)
        val s = StudyTimer.session(context)
        val cd = if (st == SlotState.EXAM) Exams.next(context) else null
        val r = Slot.RECT
        c.save()
        LockDesign.apply(c, width, height)
        c.scale(pop, pop, r.centerX(), r.centerY())
        SlotDraw.disc(c, 255)
        val m = mix.coerceIn(0f, 1f)
        val cs = 0.88f + 0.12f * m
        c.scale(cs, cs, r.centerX(), r.centerY())
        SlotDraw.content(c, st, s, cd, ringFrac, (255 * m).toInt().coerceIn(0, 255))
        c.restore()
    }

    /** True when a tap lands on a finished session's circle. */
    fun closeHit(px: Float, py: Float): Boolean {
        if (Slot.state(context) != SlotState.STUDY_DONE) return false
        val sc = LockDesign.scale(width, height)
        val dx = (px - (width - LockDesign.W * sc) / 2f) / sc
        val dy = (py - (height - LockDesign.H * sc) / 2f) / sc
        return Slot.RECT.contains(dx, dy)
    }

    /** Press feedback, the iOS way: a spring down and back. */
    fun press(down: Boolean) {
        popSpring.animateToFinalPosition(if (down) 0.94f else 1f)
    }

    /** DND or the bedtime window changed while the lock screen is up. */
    fun refresh() {
        lastKey = ""
        onStateMaybeChanged()
        invalidate()
    }
}
