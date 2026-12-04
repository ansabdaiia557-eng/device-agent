package com.anas.deviceagent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.TextPaint
import android.view.View
import android.view.animation.DecelerateInterpolator

/**
 * Study timer state, shared by the lock screen, the Always-On screen and the
 * settings. Everything lives in prefs, so any surface can read the truth and
 * nothing here schedules work: no alarm, no wakeup, no service.
 *
 * A session is stored as an end timestamp (epoch ms). It is "running" while
 * now < end, "done" after that until the capsule is closed, and gone after
 * that. Closing a finished session clears the timestamp, so the done state
 * can never come back on its own.
 */
object StudyTimer {
    private const val P = "prefs"
    private const val K_END = "study_end"        // epoch ms the session ends, 0 = none
    private const val K_DUR = "study_dur"        // chosen duration for the next session
    private const val K_SESS = "study_sess_dur"  // duration the current session started with
    private const val K_LOCK = "study_lock"      // show the capsule on the lock screen
    private const val K_AOD = "study_aod"        // show it on the Always-On screen
    private const val K_CLEARED = "study_cleared"

    class Session(
        val running: Boolean,
        val done: Boolean,
        val remainingMs: Long,
        val totalMs: Long,
        val minutes: Int
    ) {
        val progress: Float
            get() = if (totalMs <= 0L) 0f else (1f - remainingMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)

        /** mm:ss, rounded up so a fresh 25-minute session reads 25:00, not 24:59. */
        fun clock(): String {
            val s = ((remainingMs + 999L) / 1000L).toInt().coerceAtLeast(0)
            return "%02d:%02d".format(s / 60, s % 60)
        }

        /** Whole minutes left, rounded up: what the Always-On screen shows once a minute. */
        fun minutesLeft(): Int = ((remainingMs + 59_999L) / 60_000L).toInt().coerceAtLeast(0)
    }

    private fun p(c: Context) = c.getSharedPreferences(P, Context.MODE_PRIVATE)

    fun duration(c: Context) = p(c).getInt(K_DUR, 25)
    fun setDuration(c: Context, minutes: Int) { p(c).edit().putInt(K_DUR, minutes).apply() }
    fun onLock(c: Context) = p(c).getBoolean(K_LOCK, true)
    fun onAod(c: Context) = p(c).getBoolean(K_AOD, true)
    fun setOnLock(c: Context, on: Boolean) { p(c).edit().putBoolean(K_LOCK, on).apply() }
    fun setOnAod(c: Context, on: Boolean) { p(c).edit().putBoolean(K_AOD, on).apply() }

    fun start(c: Context, minutes: Int) {
        p(c).edit()
            .putInt(K_DUR, minutes)
            .putInt(K_SESS, minutes)
            .putLong(K_END, System.currentTimeMillis() + minutes * 60_000L)
            .putBoolean(K_CLEARED, false)
            .apply()
    }

    /** Cancel a running session, or clear a finished one. */
    fun cancel(c: Context) {
        p(c).edit().putLong(K_END, 0L).putBoolean(K_CLEARED, false).apply()
    }

    /** The user closed the finished capsule. */
    fun dismissDone(c: Context) {
        p(c).edit().putLong(K_END, 0L).putBoolean(K_CLEARED, true).apply()
    }

    fun session(c: Context, now: Long = System.currentTimeMillis()): Session? {
        val pr = p(c)
        val end = pr.getLong(K_END, 0L)
        if (end <= 0L) return null
        val minutes = pr.getInt(K_SESS, pr.getInt(K_DUR, 25))
        val total = minutes * 60_000L
        return if (now >= end) {
            if (pr.getBoolean(K_CLEARED, false)) null
            else Session(running = false, done = true, remainingMs = 0L, totalMs = total, minutes = minutes)
        } else {
            Session(running = true, done = false, remainingMs = end - now, totalMs = total, minutes = minutes)
        }
    }
}

/**
 * Drawing for both surfaces, in the 720x1600 design space.
 *
 * Slot order under the clock: the timer capsule sits in the same slot the
 * charging capsule uses (its top edge just under the clock), the notification
 * stack starts lower at y=1112, so the two never overlap. Charging is
 * transient and takes the slot first; the lock screen hides the capsule while
 * the charging view is in it and brings it back when charging folds away.
 */
object StudyDraw {
    /** Lock screen capsule: 552x120 centred under the clock. */
    val LOCK_RECT = RectF(84f, 840f, 636f, 960f)

    /** Always-On capsule: compact, under the widget icons, above the charging ring. */
    val AOD_RECT = RectF(150f, 790f, 570f, 886f)

    /** How far the capsule slides down when the charging capsule settles into the slot. */
    const val CHARGE_SHIFT = 108f

    /** "إغلاق" target inside the finished capsule. */
    val CLOSE_RECT = RectF(108f, 872f, 236f, 928f)

    private val GREEN = Color.rgb(52, 199, 89)

    private val back = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val glyphP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyphS = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val tickPath = Path()

    private val titleP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif", Typeface.BOLD); textAlign = Paint.Align.RIGHT }
    private val subP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif", Typeface.NORMAL); textAlign = Paint.Align.RIGHT }
    private val timeP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif", Typeface.BOLD); textAlign = Paint.Align.LEFT }
    private val leftP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); textAlign = Paint.Align.LEFT }
    private val centerP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif", Typeface.BOLD); textAlign = Paint.Align.CENTER }

    private fun book(c: Canvas, cx: Float, cy: Float, s: Float, p: Paint) {
        val w = s * 0.60f
        val h = s * 0.46f
        c.drawRoundRect(RectF(cx - w, cy - h, cx - 1.6f, cy + h), 2.4f, 2.4f, p)
        c.drawRoundRect(RectF(cx + 1.6f, cy - h, cx + w, cy + h), 2.4f, 2.4f, p)
    }

    private fun check(c: Canvas, cx: Float, cy: Float, s: Float, p: Paint) {
        tickPath.reset()
        tickPath.moveTo(cx - s * 0.34f, cy + s * 0.02f)
        tickPath.lineTo(cx - s * 0.08f, cy + s * 0.28f)
        tickPath.lineTo(cx + s * 0.36f, cy - s * 0.26f)
        p.style = Paint.Style.STROKE
        p.strokeWidth = s * 0.16f
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        c.drawPath(tickPath, p)
        p.style = Paint.Style.FILL
    }

    /** Ring around the icon: track + progress, full green with a tick when done. */
    private fun iconRing(c: Canvas, cx: Float, cy: Float, r: Float, s: StudyTimer.Session, alpha: Int) {
        trackP.strokeWidth = r * 0.14f
        trackP.color = Color.WHITE
        trackP.alpha = (alpha * 0.22f).toInt()
        c.drawCircle(cx, cy, r, trackP)
        if (s.done) {
            glyphP.color = GREEN
            glyphP.alpha = alpha
            c.drawCircle(cx, cy, r, glyphP)
            glyphP.color = Color.WHITE
            glyphP.alpha = alpha
            check(c, cx, cy, r * 0.9f, glyphP)
            return
        }
        trackP.color = GREEN
        trackP.alpha = alpha
        val sweep = 360f * s.progress
        if (sweep > 0f) c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), -90f, sweep, false, trackP)
        glyphP.color = Color.WHITE
        glyphP.alpha = (alpha * 0.92f).toInt()
        book(c, cx, cy, r * 0.92f, glyphP)
    }

    /** Lock screen capsule: glass, with an extra dark backing so the time stays
     *  readable over a bright wallpaper. */
    fun lockCapsule(c: Canvas, s: StudyTimer.Session, alpha: Int, blur: Bitmap?) {
        val r = LOCK_RECT
        val rad = 34f
        LockGlass.draw(c, r, rad, alpha, blur, darkA = 120, border = true)
        // Legibility: a touch more darkness inside the glass, never flat paint.
        back.color = Color.argb((alpha * 0.30f).toInt().coerceIn(0, 255), 0, 0, 0)
        c.drawRoundRect(r, rad, rad, back)

        val cy = r.centerY()
        val ringR = 30f
        val ringCx = r.right - 64f
        iconRing(c, ringCx, cy, ringR, s, alpha)

        titleP.textSize = 27f
        titleP.color = Color.WHITE
        titleP.alpha = (alpha * 0.96f).toInt()
        subP.textSize = 19f
        subP.color = Color.WHITE
        subP.alpha = (alpha * 0.70f).toInt()
        val textRight = r.right - 112f

        if (s.done) {
            c.drawText("خلصت", textRight, cy - 4f, titleP)
            subP.textAlign = Paint.Align.RIGHT
            c.drawText("أنجزت جلسة ${s.minutes} دقيقة", textRight, cy + 26f, subP)
            // إغلاق button
            val b = CLOSE_RECT
            back.color = Color.argb((alpha * 0.16f).toInt(), 255, 255, 255)
            c.drawRoundRect(b, 26f, 26f, back)
            trackP.strokeWidth = 1.6f
            trackP.color = Color.WHITE
            trackP.alpha = (alpha * 0.34f).toInt()
            c.drawRoundRect(b, 26f, 26f, trackP)
            centerP.textSize = 24f
            centerP.color = Color.WHITE
            centerP.alpha = (alpha * 0.95f).toInt()
            c.drawText("إغلاق", b.centerX(), b.centerY() + 9f, centerP)
            return
        }

        c.drawText("مذاكرة", textRight, cy - 4f, titleP)
        subP.textAlign = Paint.Align.RIGHT
        c.drawText("جلسة ${s.minutes} دقيقة", textRight, cy + 26f, subP)

        val timeX = r.left + 28f
        timeP.textSize = 44f
        timeP.color = Color.WHITE
        timeP.alpha = alpha
        c.drawText(s.clock(), timeX, cy + 4f, timeP)
        leftP.textSize = 16f
        leftP.color = Color.WHITE
        leftP.alpha = (alpha * 0.66f).toInt()
        c.drawText("متبقي", timeX + 1f, cy + 30f, leftP)
    }

    /** Always-On capsule: flat and dim, minutes only, redrawn by the minute tick. */
    fun aodCapsule(c: Canvas, s: StudyTimer.Session, alpha: Int) {
        val r = AOD_RECT
        val rad = 48f
        back.color = Color.argb((alpha * 0.55f).toInt(), 8, 10, 12)
        c.drawRoundRect(r, rad, rad, back)
        trackP.strokeWidth = 2f
        trackP.color = Color.WHITE
        trackP.alpha = (alpha * 0.20f).toInt()
        c.drawRoundRect(r, rad, rad, trackP)

        val cy = r.centerY()
        iconRing(c, r.right - 52f, cy, 24f, s, alpha)

        titleP.textSize = 22f
        titleP.color = Color.WHITE
        titleP.alpha = (alpha * 0.92f).toInt()
        subP.textSize = 16f
        subP.color = Color.WHITE
        subP.alpha = (alpha * 0.62f).toInt()
        subP.textAlign = Paint.Align.RIGHT
        val textRight = r.right - 92f
        if (s.done) {
            c.drawText("خلصت", textRight, cy - 2f, titleP)
            c.drawText("أنجزت جلسة ${s.minutes} دقيقة", textRight, cy + 22f, subP)
        } else {
            c.drawText("مذاكرة", textRight, cy - 2f, titleP)
            c.drawText("باقي ${s.minutesLeft()} دقيقة", textRight, cy + 22f, subP)
        }
    }
}

/**
 * The lock screen capsule. It owns one wakeup per visible second while the
 * lock screen is on and nothing at all when it is hidden, so the countdown
 * never costs anything on a dark screen.
 */
class StudyCapsuleView(ctx: Context) : View(ctx) {
    /**
     * Slot state from the charging view: 0 free, 1 the settled charging capsule is
     * in the slot (the timer slides under it), 2 a charging pop is using it (the
     * timer hides for that moment and comes straight back).
     */
    var slotMode: (() -> Int)? = null

    private val h = Handler(Looper.getMainLooper())
    private var ticking = false
    private var shift = 0f
    private var shiftAnim: ValueAnimator? = null
    private val tick = object : Runnable {
        override fun run() {
            if (!ticking) return
            slideTo(if ((slotMode?.invoke() ?: 0) == 1) StudyDraw.CHARGE_SHIFT else 0f)
            invalidate(capsuleDirty())
            val now = System.currentTimeMillis()
            h.postDelayed(this, 1000L - now % 1000L + 12L)
        }
    }

    fun start() {
        if (ticking) return
        ticking = true
        h.post(tick)
    }

    fun stop() {
        ticking = false
        h.removeCallbacks(tick)
        shiftAnim?.cancel()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    /** Short slide when the charging capsule takes or leaves the slot; no animator runs otherwise. */
    private fun slideTo(target: Float) {
        if (Math.abs(shift - target) < 0.5f) return
        shiftAnim?.cancel()
        shiftAnim = ValueAnimator.ofFloat(shift, target).apply {
            duration = 260
            interpolator = DecelerateInterpolator(2f)
            addUpdateListener { shift = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    /** Only the capsule's own pixels are redrawn each second, never the whole screen. */
    private fun capsuleDirty(): Rect {
        val sc = LockDesign.scale(width, height)
        val ox = (width - LockDesign.W * sc) / 2f
        val oy = (height - LockDesign.H * sc) / 2f
        val r = StudyDraw.LOCK_RECT
        val pad = 10f
        return Rect(
            (ox + (r.left - pad) * sc).toInt(),
            (oy + (r.top - pad + shift) * sc).toInt(),
            (ox + (r.right + pad) * sc).toInt(),
            (oy + (r.bottom + pad + shift) * sc).toInt()
        )
    }

    private fun visibleSession(): StudyTimer.Session? {
        if ((slotMode?.invoke() ?: 0) == 2) return null
        if (!StudyTimer.onLock(context)) return null
        return StudyTimer.session(context)
    }

    override fun onDraw(c: Canvas) {
        val s = visibleSession() ?: return
        c.save()
        LockDesign.apply(c, width, height)
        c.translate(0f, shift)
        StudyDraw.lockCapsule(c, s, 255, LockAssets.glassPC ?: LockAssets.blurPC)
        c.restore()
    }

    /** True when a tap at view coordinates lands on the finished capsule's إغلاق. */
    fun closeHit(px: Float, py: Float): Boolean {
        val s = visibleSession() ?: return false
        if (!s.done) return false
        val sc = LockDesign.scale(width, height)
        val dx = (px - (width - LockDesign.W * sc) / 2f) / sc
        val dy = (py - (height - LockDesign.H * sc) / 2f) / sc - shift
        return StudyDraw.CLOSE_RECT.contains(dx, dy)
    }
}
