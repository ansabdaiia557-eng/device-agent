package com.anas.deviceagent

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout

/** The lock screen as one persistent overlay view. It stays attached; while the screen is off it does nothing (no animation, no sensors, no timers). */
class LockHost(private val ctx: Context) : SensorEventListener {
    val root: FrameLayout = object : FrameLayout(ctx) {
        override fun dispatchTouchEvent(ev: MotionEvent): Boolean { onTouch(ev); return true }
    }
    private lateinit var stage: FrameLayout
    private lateinit var clock: LockClockView
    private lateinit var dateV: LockClockView
    private lateinit var photoV: LockPhotoView
    private var entOff = 0f
    private lateinit var figure: LockFigureView
    private lateinit var dim: View
    private lateinit var cards: LockCardsView
    private val h = Handler(Looper.getMainLooper())
    private var hidden = false
    private var unlockPending = false
    private var torch = false
    private var unlocking = false
    private val dismissed = HashSet<String>()

    private fun visibleItems() = NotifState.items.filter { it.key !in dismissed }

    private fun resetStage() {
        for (v in listOf<View>(photoV, clock, dateV, figure, cards)) { v.animate().cancel(); v.animate().setStartDelay(0) }; entOff = 0f; dateV.translationY = 0f; photoV.alpha = 1f; figure.alpha = 1f; stage.animate().cancel(); stage.translationY = 0f; stage.alpha = 1f; stage.scaleX = 1f; stage.scaleY = 1f
        cards.expand = 0f; cards.scroll = 0f; applyExpand(0f); unlocking = false
    }

    private val startRun = Runnable {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (hidden && pm.isInteractive && root.visibility == View.VISIBLE && root.isAttachedToWindow) playEntrance()
    }
    /** Starts the sequence only when the screen is on AND this window has focus and has been drawn, plus a short settle delay. */
    private fun scheduleEntrance() {
        h.removeCallbacks(startRun)
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isInteractive || root.visibility != View.VISIBLE) return
        stage.postOnAnimation { h.postDelayed(startRun, 350) }
    }

    private fun setHidden() {
        h.removeCallbacks(startRun)
        hidden = true; resetStage()
        cards.alpha = 0f; clock.alpha = 0f; dateV.alpha = 0f; photoV.alpha = 1f; figure.alpha = 1f
    }

    private fun layers(on: Boolean) {
        val t = if (on) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE
        for (v in listOf<View>(photoV, clock, dateV, figure, cards)) v.setLayerType(t, null)
    }

    /** iPhone-style sequence: photo, then clock, then date, then the cards rise as one drawer. All on the GPU (alpha and translation only). */
    private fun playEntrance() {
        hidden = false; resetStage()
        val dp = ctx.resources.displayMetrics.density
        val H = stage.height.toFloat().let { if (it <= 0f) ctx.resources.displayMetrics.heightPixels.toFloat() else it }
        layers(true)
        photoV.alpha = 1f; figure.alpha = 1f; clock.alpha = 0f; dateV.alpha = 0f; cards.alpha = 0f
        entOff = 36f * dp; clock.translationY = py + entOff
        dateV.translationY = 16f * dp; cards.translationY = H * 0.18f
        val ease = DecelerateInterpolator(2f)
        clock.animate().alpha(1f).setStartDelay(115).setDuration(375).setInterpolator(ease).start()
        ValueAnimator.ofFloat(36f * dp, 0f).apply { startDelay = 115; duration = 375; interpolator = ease
            addUpdateListener { entOff = it.animatedValue as Float; clock.translationY = py + entOff }; start() }
        dateV.animate().alpha(1f).translationY(0f).setStartDelay(250).setDuration(300).setInterpolator(ease).start()
        cards.animate().alpha(1f).translationY(0f).setStartDelay(390).setDuration(525).setInterpolator(ease)
            .withEndAction { layers(false) }.start()
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    override fun onSensorChanged(e: SensorEvent) {
        val dp = ctx.resources.displayMetrics.density
        val tx = (-e.values[0] / 9.8f).coerceIn(-0.6f, 0.6f) * 14f * dp
        val ty = ((e.values[1] / 9.8f) - 0.75f).coerceIn(-0.5f, 0.5f) * 10f * dp
        px += (tx - px) * 0.12f; py += (ty - py) * 0.12f
        if (cards.expand < 0.05f) { clock.translationX = px; clock.translationY = py + entOff }
    }

    // ---- expand ----
    private fun applyExpand(e: Float) {
        cards.expand = e
        dim.alpha = e * 0.6f
        val dp = ctx.resources.displayMetrics.density
        clock.pivotX = clock.width / 2f; clock.pivotY = clock.height * 0.15f
        clock.scaleX = 1f - 0.5f * e; clock.scaleY = clock.scaleX
        clock.alpha = 1f - 0.2f * e
        dateV.alpha = 1f - e
        if (e > 0.05f) { clock.translationX = 0f; clock.translationY = -40f * dp * e }
    }
    private fun animExpand(to: Boolean) {
        val from = cards.expand
        ValueAnimator.ofFloat(from, if (to) 1f else 0f).apply {
            duration = 320; interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { applyExpand(it.animatedValue as Float) }
            start()
        }
    }

    // ---- touch ----
    private var downX = 0f; private var downY = 0f
    private var mode = 0 // 0 undecided, 1 card drag, 2 unlock drag, 3 expand drag, 4 scroll, 5 collapse drag, 9 ignore
    private var hitCard = -1; private var hitBtn = -1; private var hitClear = false
    private var scroll0 = 0f
    private var vt: VelocityTracker? = null

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean { onTouch(ev); return true }

    private fun onTouch(ev: MotionEvent) {
        if (unlocking) return
        val slop = ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()
        val H = stage.height.toFloat().let { if (it <= 0f) ctx.resources.displayMetrics.heightPixels.toFloat() else it }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x; downY = ev.y; mode = 0
                hitCard = cards.cardAt(ev.x, ev.y); hitBtn = cards.buttonAt(ev.x, ev.y); hitClear = cards.clearAllAt(ev.x, ev.y)
                scroll0 = cards.scroll
                vt?.recycle(); vt = VelocityTracker.obtain(); vt?.addMovement(ev)
                stage.animate().cancel()
            }
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(ev)
                val dx = ev.x - downX; val dy = ev.y - downY
                if (mode == 0 && (Math.abs(dx) > slop || Math.abs(dy) > slop)) {
                    val e = cards.expand > 0.5f
                    mode = if (Math.abs(dx) > Math.abs(dy)) { if (hitCard >= 0 && dx > 0) 1 else 9 }
                    else if (dy < 0) {
                        if (e) { if (downY > H * 0.93f) 2 else 4 }
                        else if (hitCard >= 0 && cards.canExpand()) 3 else 2
                    } else { if (e && cards.scroll <= 1f) 5 else if (e) 4 else 9 }
                }
                when (mode) {
                    1 -> cards.setDrag(hitCard, dx)
                    2 -> { val d = Math.max(0f, -dy); val p = (d / (H * 0.7f)).coerceAtMost(1f); stage.translationY = -d; stage.alpha = 1f - p * 0.85f; stage.scaleX = 1f - 0.08f * p; stage.scaleY = stage.scaleX }
                    3 -> applyExpand((-dy / (H * 0.3f)).coerceIn(0f, 1f))
                    4 -> cards.scroll = scroll0 - dy / cards.designScale()
                    5 -> applyExpand((1f - dy / (H * 0.3f)).coerceIn(0f, 1f))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                vt?.addMovement(ev); vt?.computeCurrentVelocity(1000)
                val vy = vt?.yVelocity ?: 0f
                val dx = ev.x - downX; val dy = ev.y - downY
                val up = ev.actionMasked == MotionEvent.ACTION_UP
                when (mode) {
                    0 -> if (up) tap(ev.x, ev.y)
                    1 -> { val k = hitCard; val key = cards.keyAt(k); val go = dx > ev.x.let { stage.width * 0.3f } || (vt?.xVelocity ?: 0f) > 1400f
                        cards.release(k, go) { if (key != null) { dismissed.add(key); MediaListener.dismiss(key); cards.items = visibleItems(); if (cards.items.size < 2 && cards.expand > 0.5f) animExpand(false) } } }
                    2 -> { val d = -dy; if (d > H * 0.22f || vy < -1500f) unlock(null) else {
                        stage.animate().translationY(0f).alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(DecelerateInterpolator()).start() } }
                    3 -> animExpand(cards.expand > 0.4f || vy < -1200f)
                    5 -> animExpand(!(cards.expand < 0.6f || vy > 1200f))
                    4 -> fling(vy)
                }
                vt?.recycle(); vt = null
            }
        }
    }

    private fun fling(vy: Float) {
        val dist = vy * 0.25f / cards.designScale()
        val s0 = cards.scroll
        ValueAnimator.ofFloat(0f, 1f).apply { duration = 450; interpolator = DecelerateInterpolator(2f)
            addUpdateListener { cards.scroll = s0 - dist * (it.animatedValue as Float) }; start() }
    }

    private fun tap(x: Float, y: Float) {
        if (hitClear) { val keys = cards.items.map { it.key }; for (k in keys) { dismissed.add(k); MediaListener.dismiss(k) }; cards.items = visibleItems(); animExpand(false); return }
        if (hitBtn == 0) { toggleTorch(); return }
        if (hitBtn == 1) { unlock { try { ctx.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Throwable) {} }; return }
        if (hitCard >= 0) {
            val it = cards.itemAt(hitCard) ?: return
            unlock {
                try { if (it.pi != null) it.pi.send() else ctx.packageManager.getLaunchIntentForPackage(it.pkg)?.let { li -> ctx.startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
                catch (e: Throwable) { try { ctx.packageManager.getLaunchIntentForPackage(it.pkg)?.let { li -> ctx.startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } } catch (e2: Throwable) {} }
            }
            return
        }
        if (cards.expand > 0.5f) animExpand(false)
    }

    private fun toggleTorch() {
        try {
            val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true } ?: return
            torch = !torch; cm.setTorchMode(id, torch); cards.torchOn = torch
        } catch (e: Throwable) { torch = false; cards.torchOn = false }
    }


    private var px = 0f; private var py = 0f
    private var sensorsOn = false
    private var sm: SensorManager? = null
    private fun startSensors() {
        if (sensorsOn) return
        try { sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager; sm?.registerListener(this, sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER), SensorManager.SENSOR_DELAY_UI); sensorsOn = true } catch (e: Throwable) {}
    }
    private fun stopSensors() { try { sm?.unregisterListener(this) } catch (e: Throwable) {}; sensorsOn = false }

    init {
        LockAssets.quickPhoto(ctx)
        root.background = object : android.graphics.drawable.Drawable() {
            private val p = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
            override fun draw(c: android.graphics.Canvas) {
                val b = LockAssets.photo ?: return
                c.save(); LockDesign.apply(c, bounds.width(), bounds.height()); c.drawBitmap(b, 0f, 0f, p); c.restore()
            }
            override fun setAlpha(a: Int) {}
            override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
            @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
        }
        LockAssets.load(ctx)
        stage = FrameLayout(ctx)
        photoV = LockPhotoView(ctx); stage.addView(photoV)
        clock = LockClockView(ctx).also { stage.addView(it) }
        dateV = LockClockView(ctx, true)
        figure = LockFigureView(ctx).also { stage.addView(it) }
        stage.addView(dateV)
        dim = View(ctx).apply { setBackgroundColor(Color.BLACK); alpha = 0f }
        stage.addView(dim)
        cards = LockCardsView(ctx).also { stage.addView(it) }
        root.addView(stage, FrameLayout.LayoutParams(-1, -1))
        @Suppress("DEPRECATION")
        root.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        cards.items = visibleItems()
        root.visibility = View.GONE
        MediaListener.onChange = { h.post { if (root.visibility == View.VISIBLE) cards.items = visibleItems() } }
    }

    /** Screen went off: put the lock screen up, in its hidden pose, and go fully idle. */
    fun sleep() {
        h.removeCallbacks(startRun)
        try { if (torch) { torch = false; toggleTorchOffQuiet() } } catch (e: Throwable) {}
        unlocking = false
        setHidden(); cards.items = visibleItems()
        root.visibility = View.VISIBLE
        stopSensors()
    }
    /** Screen came on: sensors and the entrance start now. */
    fun wake() {
        if (root.visibility != View.VISIBLE) return
        startSensors()
        if (hidden) scheduleEntrance()
    }
    /** Test button: behaves like a screen off then on. */
    fun lockNow() { sleep(); wake() }
    fun isUp() = root.visibility == View.VISIBLE

    /** Slide the whole lock screen up and away, then remove it and (if needed) dismiss the system lock. */
    private fun unlock(after: (() -> Unit)?) {
        if (unlocking) return
        unlocking = true
        val H = stage.height.toFloat().let { if (it <= 0f) ctx.resources.displayMetrics.heightPixels.toFloat() else it }
        stage.animate().translationY(-H * 0.55f).alpha(0f).scaleX(0.9f).scaleY(0.9f).setDuration(190).setInterpolator(DecelerateInterpolator(1.4f))
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) {
                    stage.animate().setListener(null)
                    closeAll()
                    try { val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
                        if (km.isKeyguardLocked && Sh.granted()) Thread { try { Sh.exec(listOf("wm", "dismiss-keyguard"), 5, 100) } catch (e: Throwable) {} }.start() } catch (e: Throwable) {}
                    try { after?.invoke() } catch (e: Throwable) {}
                }
            }).start()
    }
    private fun closeAll() {
        h.removeCallbacks(startRun)
        try { if (torch) { torch = false; toggleTorchOffQuiet() } } catch (e: Throwable) {}
        stage.animate().cancel()
        root.visibility = View.GONE
        stopSensors()
        unlocking = false
    }
    private fun toggleTorchOffQuiet() { try { val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager; for (id in cm.cameraIdList) try { cm.setTorchMode(id, false) } catch (e: Throwable) {} } catch (e: Throwable) {} }
}
