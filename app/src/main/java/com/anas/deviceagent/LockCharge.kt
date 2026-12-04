package com.anas.deviceagent

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextPaint
import android.view.Choreographer
import android.view.View

/** Charging animation on the lock screen: big glass ring on plug-in, then a capsule. */
object ChargePrefs {
    fun on(c: Context) = c.getSharedPreferences("prefs", Context.MODE_PRIVATE).getBoolean("charge_anim", true)
}

/** Shared charging-ring drawing (lock screen + Always-On), iOS green #34C759. */
object ChargeDraw {
    val GREEN: Int = Color.rgb(52, 199, 89)
    private val arcP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val boltP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val boltPath = Path()

    fun bolt(c: Canvas, cx: Float, cy: Float, halfH: Float, alpha: Int) {
        val a = alpha.coerceIn(0, 255); if (a <= 0) return
        val hw = halfH * 0.56f
        boltPath.reset()
        boltPath.moveTo(cx + hw * 0.43f, cy - halfH)
        boltPath.lineTo(cx - hw, cy + halfH * 0.16f)
        boltPath.lineTo(cx - hw * 0.07f, cy + halfH * 0.16f)
        boltPath.lineTo(cx - hw * 0.43f, cy + halfH)
        boltPath.lineTo(cx + hw, cy - halfH * 0.16f)
        boltPath.lineTo(cx + hw * 0.07f, cy - halfH * 0.16f)
        boltPath.close()
        boltP.color = GREEN; boltP.alpha = a
        c.drawPath(boltPath, boltP)
    }

    /**
     * Track + level arc + bolt. [sweepFrac] 0..1 animates the arc in;
     * [trackAlpha] is the white track's alpha before the master [alpha] scale.
     */
    fun ring(c: Canvas, cx: Float, cy: Float, r: Float, strokeW: Float, level: Int, sweepFrac: Float, alpha: Int, trackAlpha: Int, boltHalfH: Float = r * 0.57f, boltAlpha: Int = alpha) {
        val a = alpha.coerceIn(0, 255); if (a <= 0) return
        arcP.strokeWidth = strokeW
        arcP.color = Color.WHITE; arcP.alpha = (trackAlpha * a / 255f).toInt().coerceIn(0, 255)
        c.drawCircle(cx, cy, r, arcP)
        arcP.color = GREEN; arcP.alpha = a
        val sweep = 360f * level.coerceIn(0, 100) / 100f * sweepFrac.coerceIn(0f, 1f)
        if (sweep > 0f) c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), -90f, sweep, false, arcP)
        bolt(c, cx, cy, boltHalfH, boltAlpha)
    }
}

/**
 * Lock-screen charging animation, drawn in the 720x1600 design space.
 * Plug in while the lock screen is up: a big glass card pops in with a spring
 * (ring sweep + bolt + percent + time to full), holds ~2.5s, then springs
 * down into a small glass capsule under the clock that stays while charging.
 * Unplug dismisses it. Frames run only while a spring is moving; the settled
 * capsule redraws only on battery-level changes.
 */
class LockChargeView(ctx: Context) : View(ctx) {
    private enum class Phase { HIDDEN, BIG, SETTLE, CAPSULE, DISMISS }

    private var phase = Phase.HIDDEN
    private var shown = false          // lock screen entrance has run
    var expandFade = 1f                // 0 while the Notification Center is expanded
    private var level = 0
    private var charging = false
    private var eta: String? = null

    private val popScale = Spring(0.55f, 0.55f, stiffness = 200f, dampingRatio = 0.62f)
    private val fade = Spring(0f, 0f, stiffness = 170f, dampingRatio = 0.9f)
    private val sweep = Spring(0f, 0f, stiffness = 120f, dampingRatio = 1f)
    private val settle = Spring(0f, 0f, stiffness = 150f, dampingRatio = 0.85f)
    private var dismissT = 0f

    private val h = Handler(Looper.getMainLooper())
    private val settleRun = Runnable {
        if (phase == Phase.BIG) { phase = Phase.SETTLE; settle.setTarget(1f); kick() }
    }
    private var looping = false
    private var lastFrame = 0L
    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(t: Long) {
            if (!looping) return
            val now = SystemClock.uptimeMillis()
            val dt = if (lastFrame == 0L) 0.016f else (now - lastFrame) / 1000f
            lastFrame = now
            val moving = popScale.update(dt) or fade.update(dt) or sweep.update(dt) or settle.update(dt)
            if (phase == Phase.SETTLE && settle.settled) phase = Phase.CAPSULE
            if (phase == Phase.DISMISS && fade.settled) phase = Phase.HIDDEN
            invalidate()
            if (moving || phase == Phase.SETTLE || phase == Phase.DISMISS) Choreographer.getInstance().postFrameCallback(this)
            else looping = false
        }
    }
    private fun kick() {
        if (looping) return
        looping = true; lastFrame = 0L
        Choreographer.getInstance().postFrameCallback(frame)
    }
    private fun stopLoop() { looping = false; Choreographer.getInstance().removeFrameCallback(frame) }

    private val rx = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            when (i?.action) {
                Intent.ACTION_BATTERY_CHANGED -> readBattery(i)
                Intent.ACTION_POWER_CONNECTED -> readBattery(null)
                Intent.ACTION_POWER_DISCONNECTED -> { charging = false; onUnplug() }
            }
        }
    }

    private fun readBattery(i: Intent?) {
        val intent = i ?: try { context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) } catch (e: Throwable) { null } ?: return
        val l = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val s = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (l >= 0 && s > 0) level = l * 100 / s
        val st = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val now = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL || plugged != 0
        val was = charging
        charging = now
        eta = if (now) etaText() else null
        if (!shown) return
        when {
            now && !was -> onPlug()
            !now && was -> onUnplug()
            phase != Phase.HIDDEN -> invalidate()   // level tick: redraw settled capsule / ring
        }
    }

    private fun etaText(): String? {
        if (Build.VERSION.SDK_INT < 28) return null
        val ms = try {
            (context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager).computeChargeTimeRemaining()
        } catch (e: Throwable) { -1L }
        if (ms <= 0) return null
        val mins = (ms / 60000L).toInt()
        return when {
            mins < 1 -> "Full in ~1 min"
            mins < 60 -> "Full in ~$mins min"
            else -> "Full in ~${mins / 60} h ${mins % 60} min"
        }
    }

    private fun onPlug() {
        if (!ChargePrefs.on(context)) return
        if (expandFade < 0.5f) { phase = Phase.CAPSULE; settle.snap(1f); fade.snap(1f); popScale.snap(1f); invalidate(); return }
        phase = Phase.BIG
        popScale.snap(0.55f); popScale.setTarget(1f)
        fade.snap(0f); fade.setTarget(1f)
        sweep.snap(0f); sweep.setTarget(1f)
        settle.snap(0f)
        h.removeCallbacks(settleRun); h.postDelayed(settleRun, 2500)
        kick()
    }

    private fun onUnplug() {
        h.removeCallbacks(settleRun)
        if (phase == Phase.HIDDEN || phase == Phase.DISMISS) return
        dismissT = settle.value
        phase = Phase.DISMISS
        popScale.setTarget(0.92f)
        fade.setTarget(0f)
        kick()
    }

    /** Lock screen entrance ran: show the capsule straight away if already charging (no pop). */
    fun onShow() {
        shown = true
        readBattery(null)
        if (charging && ChargePrefs.on(context)) {
            phase = Phase.CAPSULE; settle.snap(1f); fade.snap(1f); popScale.snap(1f); sweep.snap(1f)
        } else phase = Phase.HIDDEN
        invalidate()
    }

    /**
     * Who owns the timer slot under the clock right now: 0 nobody, 1 the settled
     * charging capsule, 2 the charging pop (big card / settle / dismiss) that
     * shows first and then folds away.
     */
    fun slotMode(): Int {
        if (!shown || phase == Phase.HIDDEN || fade.value <= 0.05f) return 0
        return when (phase) {
            Phase.BIG, Phase.SETTLE, Phase.DISMISS -> 2
            Phase.CAPSULE -> 1
            else -> 0
        }
    }

    /** Lock screen hidden (screen off / unlocking): stop everything, draw nothing. */
    fun onHide() {
        shown = false
        h.removeCallbacks(settleRun)
        stopLoop()
        phase = Phase.HIDDEN
        popScale.snap(0.55f); fade.snap(0f); sweep.snap(0f); settle.snap(0f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        try {
            context.registerReceiver(rx, IntentFilter(Intent.ACTION_BATTERY_CHANGED).also {
                it.addAction(Intent.ACTION_POWER_CONNECTED); it.addAction(Intent.ACTION_POWER_DISCONNECTED)
            })
        } catch (e: Throwable) {}
        readBattery(null)
    }

    override fun onDetachedFromWindow() {
        h.removeCallbacks(settleRun); stopLoop()
        try { context.unregisterReceiver(rx) } catch (e: Throwable) {}
        super.onDetachedFromWindow()
    }

    // ---- drawing (720x1600 design space, values from the approved previews) ----
    private val bigR = RectF(110f, 620f, 610f, 1037f)
    private val ringCx = 360f; private val ringCy = 795f; private val ringR = 108f
    private val capCy = 887f; private val capH = 60f
    private val pctPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 80f; typeface = Typeface.create("sans-serif", Typeface.BOLD)
        textAlign = Paint.Align.CENTER; setShadowLayer(9f, 0f, 2f, Color.argb(160, 0, 0, 0))
    }
    private val linePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 30f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER; setShadowLayer(7f, 0f, 2f, Color.argb(160, 0, 0, 0))
    }
    private val capPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 31f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setShadowLayer(6f, 0f, 1.5f, Color.argb(160, 0, 0, 0))
    }

    private fun capsuleText() = "$level% • " + if (level >= 100) "Full" else "Charging"
    private fun bigLine() = when {
        level >= 100 -> "Fully charged"
        eta != null -> "Charging • $eta"
        else -> "Charging"
    }
    /** The settled charge state is the same 96px circle the other states use. */
    private fun capsuleRect(): RectF = RectF(Slot.RECT)
    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun smooth(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3f - 2f * t)
    }

    override fun onDraw(c: Canvas) {
        if (phase == Phase.HIDDEN || !shown) return
        val master = (fade.value * expandFade).coerceIn(0f, 1f)
        if (master <= 0.01f) return
        c.save(); LockDesign.apply(c, width, height)
        val t = if (phase == Phase.DISMISS) dismissT else settle.value
        val cap = capsuleRect()
        val card = RectF(lerp(bigR.left, cap.left, t), lerp(bigR.top, cap.top, t), lerp(bigR.right, cap.right, t), lerp(bigR.bottom, cap.bottom, t))
        val rad = lerp(44f, cap.width() / 2f, t)
        // pop / dismiss scale about the card centre
        c.save()
        c.scale(popScale.value, popScale.value, card.centerX(), card.centerY())
        // Clear frosted glass, not a dark plate: the contrast lives in the text shadows.
        LockGlass.draw(c, card, rad, (255f * master).toInt(), LockAssets.glassPC ?: LockAssets.blurPC, 10, 22, border = false)
        // the big ring shrinks into the circle's ring; the bolt fades as the
        // percentage takes its place inside the disc
        val rcx = lerp(ringCx, cap.centerX(), t)
        val rcy = lerp(ringCy, cap.centerY(), t)
        val rr = lerp(ringR, cap.width() / 2f - 5f, t)
        ChargeDraw.ring(c, rcx, rcy, rr, lerp(9.5f, 4.5f, t), level, sweep.value,
            (255f * master).toInt(), 170, boltHalfH = lerp(62f, 16f, t),
            boltAlpha = (255f * master * (1f - smooth(0.2f, 0.75f, t))).toInt().coerceIn(0, 255))
        // big texts fade out as the card shrinks
        val bigA = (master * (1f - smooth(0f, 0.55f, t))).coerceIn(0f, 1f)
        if (bigA > 0.01f) {
            pctPaint.alpha = (255f * bigA).toInt()
            c.drawText("$level%", 360f, 977f, pctPaint)
            linePaint.alpha = (225f * bigA).toInt()
            c.drawText(bigLine(), 360f, 1013f, linePaint)
        }
        // the percentage fades in inside the circle as the bolt goes
        val capA = (master * smooth(0.45f, 1f, t)).coerceIn(0f, 1f)
        if (capA > 0.01f) {
            capPaint.textAlign = Paint.Align.CENTER
            capPaint.textSize = 22f
            capPaint.alpha = (255f * capA).toInt()
            c.drawText("$level%", cap.centerX(), cap.centerY() + 8f, capPaint)
        }
        c.restore()
        c.restore()
    }
}
