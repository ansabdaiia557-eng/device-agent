package com.anas.deviceagent

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import android.view.Choreographer
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout

/** The custom lock screen. Sits above the system lock (system lock must be None, so swipe-up unlocks cleanly). */
object LockSetup {
    fun enabled(c: Context) = c.getSharedPreferences("prefs", Context.MODE_PRIVATE).getBoolean("lock_on", false)
    fun log(c: Context, msg: String) {
        val t = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        c.getSharedPreferences("prefs", Context.MODE_PRIVATE).edit().putString("lock_last", "$t $msg").apply()
    }
    fun buildId(c: Context): String = try {
        val pi = c.packageManager.getPackageInfo(c.packageName, 0)
        @Suppress("DEPRECATION")
        val vc = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
        "${pi.versionName} · بنية $vc"
    } catch (e: Throwable) { "?" }
    fun status(c: Context): String {
        val p = c.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        fun yn(b: Boolean) = if (b) "✅" else "❌"
        val ov = try { android.provider.Settings.canDrawOverlays(c) } catch (e: Throwable) { false }
        return "الإصدار: ${buildId(c)}\nقارئ الإشعارات: ${yn(MediaListener.inst != null)}\nShizuku: ${yn(Sh.granted())}\nالظهور فوق التطبيقات: ${yn(ov)}\nخدمة القفل شغالة: ${yn(LockService.running)}\nالتفعيل: ${yn(p.getBoolean("lock_on", false))}\nآخر إطفاء شاشة: ${p.getString("lock_last", "لسه محصلش")}"
    }
    fun startService(c: Context) {
        try { val i = Intent(c, LockService::class.java); if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i) } catch (e: Throwable) { log(c, "service start failed: ${e.javaClass.simpleName}") }
    }
    private fun viaApp(c: Context, wake: Boolean = false): Boolean = try {
        c.startActivity(Intent(c, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION).putExtra("sleep", true).putExtra("wake", wake))
        true
    } catch (e: Throwable) { log(c, "startActivity failed: ${e.javaClass.simpleName} ${e.message?.take(70)}"); false }

    /** Tries the in-app start first (works with the overlay permission), then Shizuku "am start" as a second path.
     *  [wake] makes the lock activity turn the display on (power pressed on the manual black screen). */
    fun show(c: Context, viaShizuku: Boolean, wake: Boolean = false) {
        val ov = try { android.provider.Settings.canDrawOverlays(c) } catch (e: Throwable) { false }
        if (ov && viaApp(c, wake)) { log(c, "launched via app (overlay permission)"); return }
        if (viaShizuku && Sh.granted()) {
            Thread {
                try {
                    val cmd = mutableListOf("am", "start", "-n", "com.anas.deviceagent/.LockActivity", "--ez", "sleep", "true")
                    if (wake) { cmd.add("--ez"); cmd.add("wake"); cmd.add("true") }
                    val r = Sh.exec(cmd, 8, 300)
                    val bad = !r.startsWith("exit=0") || r.contains("Exception") || r.contains("Error:")
                    if (bad && viaApp(c, wake)) log(c, "shizuku failed, app start sent: " + r.replace("\n", " ").take(60))
                    else log(c, "shizuku: " + r.replace("\n", " ").take(80))
                } catch (e: Throwable) { viaApp(c, wake); log(c, "shizuku error ${e.javaClass.simpleName}, app start sent") }
            }.start()
            return
        }
        if (viaApp(c, wake)) log(c, "launched via app (no overlay, no shizuku)")
    }
    /** Power pressed on the manual black screen: bring the lock screen up and turn the display on. */
    fun showWake(c: Context) = show(c, true, true)
    /**
     * The photo is never a background any more, so an earlier build's lock wallpaper is
     * removed once (the home wallpaper is never touched). The person layer is drawn by
     * this app over its own dark surface instead.
     */
    fun applyLockWallpaper(c: Context) {
        val pr = c.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        if (pr.getInt("lockwp_v", 0) >= 2) return
        Thread {
            try {
                android.app.WallpaperManager.getInstance(c).clear(android.app.WallpaperManager.FLAG_LOCK)
                pr.edit().putInt("lockwp_v", 2).apply()
                log(c, "old lock wallpaper cleared")
            } catch (e: Throwable) { log(c, "lock wallpaper clear failed: ${e.javaClass.simpleName} ${e.message?.take(60)}") }
        }.start()
    }
    /** Grants everything it can through Shizuku. Returns a short report. */
    /** One-time cleanup after the experimental builds: removes our accessibility entry and re-enables the system lock setting. */
    fun cleanupOnce(c: Context) {
        val pr = c.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        if (pr.getBoolean("cleanup76", false) || !Sh.granted()) return
        Thread {
            try {
                val cur = Sh.exec(listOf("settings", "get", "secure", "enabled_accessibility_services"), 5, 100).lineSequence().firstOrNull()?.trim() ?: ""
                val list = if (cur.isEmpty() || cur == "null") emptyList() else cur.split(":")
                val keep = list.filter { !it.startsWith(c.packageName + "/") || !it.endsWith("LockA11y") }
                var a = "a11y untouched"
                if (keep.size != list.size) {
                    if (keep.isEmpty()) { Sh.exec(listOf("settings", "delete", "secure", "enabled_accessibility_services"), 5, 100); Sh.exec(listOf("settings", "put", "secure", "accessibility_enabled", "0"), 5, 100) }
                    else Sh.exec(listOf("settings", "put", "secure", "enabled_accessibility_services", keep.joinToString(":")), 5, 100)
                    a = "a11y entry removed"
                }
                val k = Sh.exec(listOf("locksettings", "set-disabled", "false"), 5, 100).replace("\n", " ").take(40)
                log(c, "cleanup: $a, keyguard: $k")
                pr.edit().putBoolean("cleanup76", true).apply()
            } catch (e: Throwable) {}
        }.start()
    }
    fun grant(c: Context): String {
        if (!Sh.granted()) return "Shizuku مش مفعّل"
        val p = c.packageName
        val cmds = listOf(
            listOf("appops", "set", p, "SYSTEM_ALERT_WINDOW", "allow"),
            listOf("pm", "grant", p, "android.permission.POST_NOTIFICATIONS"),
            listOf("cmd", "notification", "allow_listener", "$p/$p.MediaListener"),
            listOf("dumpsys", "deviceidle", "whitelist", "+$p"),
            listOf("appops", "set", p, "START_FOREGROUND", "allow"),
            listOf("appops", "set", p, "RUN_IN_BACKGROUND", "allow"),
            listOf("appops", "set", p, "RUN_ANY_IN_BACKGROUND", "allow")
        )
        val sb = StringBuilder()
        for (cmd in cmds) sb.append(cmd.take(3).joinToString(" ")).append(": ").append(try { Sh.exec(cmd, 8, 80).lineSequence().first() } catch (e: Throwable) { "err" }).append("\n")
        return sb.toString().trim()
    }
}

class LockActivity : Activity(), SensorEventListener {
    companion object { @Volatile var alive = false }
    private lateinit var stage: FrameLayout
    private lateinit var clock: LockClockView
    private lateinit var dateV: LockClockView
    private lateinit var batV: LockBatteryView
    private lateinit var chargeV: LockChargeView
    private lateinit var slotV: SlotCapsuleView
    private lateinit var musicV: LockMusicView
    private var hitMusic = 0
    private var musicMode = 0
    private lateinit var photoV: LockPhotoView
    private var entOff = 0f
    private lateinit var figure: LockFigureView
    private lateinit var dim: View
    private lateinit var cards: LockCardsView
    private val h = Handler(Looper.getMainLooper())
    private var hidden = false
    private var torch = false
    private var unlocking = false
    private val dismissed = HashSet<String>()

    private val rx = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            when (i?.action) {
                Intent.ACTION_SCREEN_ON -> { if (hidden && !AodState.active) scheduleEntrance() }
                Intent.ACTION_SCREEN_OFF -> { setHidden() }
            }
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        alive = true
        WpGate.appLockShowing = true
        Cairo.init(this)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true) } else {
            @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        }
        applyWake(intent)
        window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.also { it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        LockAssets.quickPhoto(this)
        window.setBackgroundDrawable(object : android.graphics.drawable.Drawable() {
            private val p = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
            override fun draw(c: android.graphics.Canvas) {
                val b = LockAssets.photo ?: return
                c.save(); LockDesign.apply(c, bounds.width(), bounds.height()); c.drawBitmap(b, 0f, 0f, p); c.restore()
            }
            override fun setAlpha(a: Int) {}
            override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
            @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
        })
        LockAssets.load(this)
        stage = FrameLayout(this)
        photoV = LockPhotoView(this); stage.addView(photoV)
        clock = LockClockView(this).also { stage.addView(it) }
        dateV = LockClockView(this, true)
        figure = LockFigureView(this).also { stage.addView(it) }
        stage.addView(dateV)
        batV = LockBatteryView(this).also { stage.addView(it) }
        slotV = SlotCapsuleView(this).also { stage.addView(it); it.chargingOwnsSlot = { if (this::chargeV.isInitialized) chargeV.slotMode() != 0 else false } }
        dim = View(this).apply { setBackgroundColor(Color.BLACK); alpha = 0f }
        stage.addView(dim)
        cards = LockCardsView(this).also { stage.addView(it) }
        musicV = LockMusicView(this).also { stage.addView(it) }
        chargeV = LockChargeView(this).also { stage.addView(it) }
        val root = FrameLayout(this); root.addView(stage, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        immersive()
        cards.onExpandFrame = { e -> applyExpand(e) }
        cards.onDismissItem = { key ->
            dismissed.add(key); MediaListener.dismiss(key); cards.items = visibleItems()
            if (visibleItems().size < 2 && cards.expandValue() > 0.5f) cards.setExpandTarget(false)
        }
        cards.onDismissGroup = { pkg ->
            val keys = visibleItems().filter { it.pkg == pkg }.map { it.key }
            for (k in keys) { dismissed.add(k); MediaListener.dismiss(k) }
            cards.items = visibleItems()
            if (visibleItems().size < 2 && cards.expandValue() > 0.5f) cards.setExpandTarget(false)
        }
        cards.onSettled = { if (!hidden) layers(false) }
        cards.items = visibleItems()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        registerReceiver(rx, IntentFilter(Intent.ACTION_SCREEN_ON).also { it.addAction(Intent.ACTION_SCREEN_OFF) })
        if (!pm.isInteractive || AodState.active) setHidden() else { setHidden(); scheduleEntrance() }
        MediaListener.onChange = { h.post { cards.items = visibleItems() } }
        MediaListener.onZen = { h.post { if (!hidden) slotV.refresh() } }
    }

    private fun visibleItems() = NotifState.items.filter { it.key !in dismissed }

    private fun immersive() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    }
    override fun onWindowFocusChanged(f: Boolean) { super.onWindowFocusChanged(f); if (f) { immersive(); if (hidden && !AodState.active) scheduleEntrance() } }
    override fun onNewIntent(i: Intent?) { super.onNewIntent(i); setIntent(i); applyWake(i); cards.items = visibleItems(); val pm = getSystemService(Context.POWER_SERVICE) as PowerManager; if (pm.isInteractive && hidden && !AodState.active) scheduleEntrance() }

    /** Only the manual-mode power wake may turn the display on; every sleep launch
     *  clears it again so the lock screen can never light the screen by itself. */
    private fun applyWake(i: Intent?) {
        val wake = i?.getBooleanExtra("wake", false) == true
        if (Build.VERSION.SDK_INT >= 27) setTurnScreenOn(wake)
        if (wake) window.addFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
    }
    @Deprecated("no back") override fun onBackPressed() {}

    private fun resetStage() {
        for (v in listOf<View>(photoV, clock, dateV, batV, figure, cards, musicV, chargeV, slotV)) { v.animate().cancel(); v.animate().setStartDelay(0) }; entOff = 0f; dateV.translationY = 0f; photoV.alpha = 1f; figure.alpha = 1f; stage.animate().cancel(); stage.translationY = 0f; stage.alpha = 1f; stage.scaleX = 1f; stage.scaleY = 1f
        unlockSpring.snap(0f)
        cards.resetStates(); applyExpand(0f); unlocking = false
    }

    private val startRun = Runnable {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        // Re-check AodState.active at run time: a deep-sleep wake may have
        // launched the AOD content after this entrance was scheduled.
        if (hidden && !AodState.active && pm.isInteractive && hasWindowFocus() && stage.isAttachedToWindow) playEntrance()
    }
    /** Starts the sequence only when the screen is on AND this window has focus and has been drawn, plus a short settle delay. */
    private fun scheduleEntrance() {
        h.removeCallbacks(startRun)
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isInteractive || !hasWindowFocus() || AodState.active) return
        stage.postOnAnimation { h.post(startRun) }
    }

    private fun setHidden() {
        h.removeCallbacks(startRun)
        hidden = true; resetStage()
        cards.alpha = 0f; musicV.alpha = 0f; musicV.open = 0f; musicV.stop(); batV.stop(); chargeV.onHide(); chargeV.alpha = 0f; clock.alpha = 0f; dateV.alpha = 0f; batV.alpha = 0f; photoV.alpha = 1f; figure.alpha = 1f; slotV.alpha = 0f; slotV.stop()
    }

    private fun layers(on: Boolean) {
        val t = if (on) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE
        for (v in listOf<View>(photoV, clock, dateV, batV, figure, cards, musicV, chargeV)) v.setLayerType(t, null)
    }

    /** iPhone-style sequence: photo, then clock, then date, then the cards rise as one drawer. All on the GPU (alpha and translation only). */
    private fun playEntrance() {
        hidden = false; resetStage()
        val dp = resources.displayMetrics.density
        layers(true)
        photoV.alpha = 1f; figure.alpha = 1f; clock.alpha = 0f; dateV.alpha = 0f; batV.alpha = 0f; cards.alpha = 0f; musicV.alpha = 0f; chargeV.alpha = 0f; slotV.alpha = 0f
        musicV.start(); batV.start(); chargeV.onShow(); slotV.start()
        LockService.hideShield(40)
        entOff = 36f * dp; clock.translationY = py + entOff
        dateV.translationY = 16f * dp
        val ease = DecelerateInterpolator(2f)
        clock.pivotX = clock.width / 2f; clock.pivotY = clock.height * 0.15f
        clock.scaleX = 0.98f; clock.scaleY = 0.98f
        clock.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(375).setInterpolator(ease).start()
        ValueAnimator.ofFloat(36f * dp, 0f).apply { startDelay = 0; duration = 375; interpolator = ease
            addUpdateListener { entOff = it.animatedValue as Float; clock.translationY = py + entOff }; start() }
        dateV.animate().alpha(1f).translationY(0f).setStartDelay(135).setDuration(300).setInterpolator(ease).start()
        batV.animate().alpha(1f).setStartDelay(135).setDuration(300).setInterpolator(ease).start()
        chargeV.animate().alpha(1f).setStartDelay(135).setDuration(300).setInterpolator(ease).start()
        slotV.animate().alpha(1f).setStartDelay(135).setDuration(300).setInterpolator(ease).start()
        musicV.animate().alpha(1f).setStartDelay(330).setDuration(300).setInterpolator(ease).start()
        cards.alpha = 1f
        cards.playEntrance()
    }

    // ---- clock parallax ----
    private var px = 0f; private var py = 0f
    private var sm: SensorManager? = null
    override fun onResume() {
        super.onResume()
        if (hidden) scheduleEntrance() else slotV.start()
        try { sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager; sm?.registerListener(this, sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER), SensorManager.SENSOR_DELAY_UI) } catch (e: Throwable) {}
    }
    override fun onPause() { super.onPause(); musicV.stop(); batV.stop(); slotV.stop(); try { sm?.unregisterListener(this) } catch (e: Throwable) {} }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    override fun onSensorChanged(e: SensorEvent) {
        val dp = resources.displayMetrics.density
        val tx = (-e.values[0] / 9.8f).coerceIn(-0.8f, 0.8f) * 34f * dp
        val ty = ((e.values[1] / 9.8f) - 0.75f).coerceIn(-0.6f, 0.6f) * 24f * dp
        px += (tx - px) * 0.18f; py += (ty - py) * 0.18f
        if (cards.expandValue() < 0.05f) { clock.translationX = px; clock.translationY = py + entOff }
    }

    override fun onDestroy() {
        super.onDestroy()
        alive = false
        WpGate.appLockShowing = false
        LockService.hideShield(0)
        try { unregisterReceiver(rx) } catch (e: Throwable) {}
        if (MediaListener.onChange != null) MediaListener.onChange = null
    }

    // ---- expand ----
    /** Driven by the cards view's expand spring (onExpandFrame) or directly while dragging. */
    private fun applyExpand(e: Float) {
        dim.alpha = e * 0.6f
        val dp = resources.displayMetrics.density
        clock.pivotX = clock.width / 2f; clock.pivotY = clock.height * 0.15f
        clock.scaleX = 1f - 0.5f * e; clock.scaleY = clock.scaleX
        clock.alpha = 1f - 0.2f * e
        dateV.alpha = 1f - e
        batV.alpha = 1f - e
        chargeV.expandFade = 1f - e; chargeV.invalidate()
        slotV.setExpandFade(1f - e)
        musicV.fade = 1f - e; musicV.invalidate()
        if (e > 0.05f) { clock.translationX = 0f; clock.translationY = -40f * dp * e }
    }

    // ---- touch ----
    private var downX = 0f; private var downY = 0f
    private var mode = 0 // 0 undecided, 1 card drag, 2 unlock drag, 3 expand drag, 4 scroll, 5 collapse drag, 9 ignore
    private var hit: LockCardsView.Hit = LockCardsView.Hit.None
    private var longFired = false
    private var lpHit: LockCardsView.Hit = LockCardsView.Hit.None
    private val lpRun = Runnable {
        if (mode == 0 && !longFired) { longFired = true; cards.clearPressed(); cards.longPress(lpHit) }
    }
    private var scroll0 = 0f
    private var vt: VelocityTracker? = null

    // ---- unlock spring-back ----
    private val unlockSpring = Spring(0f, 0f, 170f, 0.9f, 8f, 0.5f)
    private var unlockFrameRunning = false
    private var unlockLastNs = 0L
    private val unlockCb = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            val dt = if (unlockLastNs == 0L) 1f / 60f else (frameTimeNanos - unlockLastNs) / 1e9f
            unlockLastNs = frameTimeNanos
            val moving = unlockSpring.update(dt)
            applyUnlockSpring()
            if (moving) Choreographer.getInstance().postFrameCallback(this)
            else { unlockFrameRunning = false; unlockLastNs = 0L }
        }
    }
    private fun applyUnlockSpring() {
        val H = stage.height.toFloat().let { if (it <= 0f) resources.displayMetrics.heightPixels.toFloat() else it }
        val ty = unlockSpring.value
        val p = (-ty / (H * 0.7f)).coerceIn(0f, 1f)
        stage.translationY = ty; stage.alpha = 1f - p * 0.85f; stage.scaleX = 1f - 0.08f * p; stage.scaleY = stage.scaleX
    }
    private fun springBackUnlock(vy: Float) {
        unlockSpring.value = stage.translationY
        unlockSpring.setTarget(0f, vy)
        if (!unlockFrameRunning) { unlockFrameRunning = true; unlockLastNs = 0L; Choreographer.getInstance().postFrameCallback(unlockCb) }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean { onTouch(ev); return true }

    private fun animMusic(to: Boolean) {
        val from = musicV.open
        ValueAnimator.ofFloat(from, if (to) 1f else 0f).apply { duration = 260; interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { musicV.open = it.animatedValue as Float; musicV.invalidate() }; start() }
    }
    /** Touches while the full music card is open. */
    private fun musicTouch(ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = ev.x; downY = ev.y; musicMode = musicV.cardHit(ev.x, ev.y)
                if (musicMode == 4) { musicV.seekDrag = musicV.fracX(ev.x, LockMusicView.SEEK_L, LockMusicView.SEEK_R); musicV.invalidate() }
                if (musicMode == 5) { musicV.volDrag = musicV.fracX(ev.x, LockMusicView.VOL_L, LockMusicView.VOL_R); musicV.setVol(musicV.volDrag) } }
            MotionEvent.ACTION_MOVE -> {
                if (musicMode == 4) { musicV.seekDrag = musicV.fracX(ev.x, LockMusicView.SEEK_L, LockMusicView.SEEK_R); musicV.invalidate() }
                if (musicMode == 5) { musicV.volDrag = musicV.fracX(ev.x, LockMusicView.VOL_L, LockMusicView.VOL_R); musicV.setVol(musicV.volDrag) }
                if ((musicMode == 6 || musicMode == 7) && ev.y - downY > 140f) { animMusic(false); musicMode = 0 }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val moved = Math.hypot((ev.x - downX).toDouble(), (ev.y - downY).toDouble()) > ViewConfiguration.get(this).scaledTouchSlop
                val up = ev.actionMasked == MotionEvent.ACTION_UP
                when (musicMode) {
                    4 -> if (up) musicV.seekTo(musicV.fracX(ev.x, LockMusicView.SEEK_L, LockMusicView.SEEK_R)) else musicV.seekDrag = -1f
                    5 -> musicV.volDrag = -1f
                    1 -> if (up && !moved) musicV.prev()
                    2 -> if (up && !moved) musicV.playPause()
                    3 -> if (up && !moved) musicV.next()
                    7 -> if (up && !moved) animMusic(false)
                }
                musicMode = 0
            }
        }
    }

    private fun onTouch(ev: MotionEvent) {
        if (unlocking) return
        if (musicV.isOpen || (musicV.open > 0f && musicMode != 0)) { musicTouch(ev); return }
        val slop = ViewConfiguration.get(this).scaledTouchSlop.toFloat()
        val H = stage.height.toFloat().let { if (it <= 0f) resources.displayMetrics.heightPixels.toFloat() else it }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x; downY = ev.y; mode = 0; longFired = false
                hit = cards.hitTest(ev.x, ev.y)
                scroll0 = cards.scroll
                hitMusic = musicV.pillHit(ev.x, ev.y)
                cards.setPressed(hit)
                if (hit is LockCardsView.Hit.Row || hit is LockCardsView.Hit.Header || hit is LockCardsView.Hit.Stack) {
                    lpHit = hit; h.postDelayed(lpRun, 420)
                }
                vt?.recycle(); vt = VelocityTracker.obtain(); vt?.addMovement(ev)
                unlockSpring.snap(stage.translationY)
                stage.animate().cancel()
                if (slotV.closeHit(ev.x, ev.y)) slotV.press(true)
            }
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(ev)
                val dx = ev.x - downX; val dy = ev.y - downY
                if (mode == 0 && (Math.abs(dx) > slop || Math.abs(dy) > slop)) {
                    h.removeCallbacks(lpRun)
                    cards.clearPressed()
                    val e = cards.expandValue() > 0.5f
                    if (hitMusic != 0) hitMusic = 0
                    mode = if (Math.abs(dx) > Math.abs(dy)) {
                        if (hit is LockCardsView.Hit.Stack || hit is LockCardsView.Hit.Row || hit is LockCardsView.Hit.Header) { cards.startDrag(hit); 1 } else 9
                    } else if (dy < 0) {
                        if (e) { if (downY > H * 0.93f) 2 else 4 }
                        else if (hit is LockCardsView.Hit.Stack && cards.canExpand()) 3 else 2
                    } else { if (e && cards.scroll <= 1f) 5 else if (e) 4 else 9 }
                }
                when (mode) {
                    1 -> cards.dragBy(dx / cards.designScale())
                    2 -> { val d = Math.max(0f, -dy); val p = (d / (H * 0.7f)).coerceAtMost(1f); stage.translationY = -d; stage.alpha = 1f - p * 0.85f; stage.scaleX = 1f - 0.08f * p; stage.scaleY = stage.scaleX }
                    3 -> cards.setExpandValue((-dy / (H * 0.3f)).coerceIn(0f, 1f))
                    4 -> cards.scroll = scroll0 - dy / cards.designScale()
                    5 -> cards.setExpandValue((1f - dy / (H * 0.3f)).coerceIn(0f, 1f))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                vt?.addMovement(ev); vt?.computeCurrentVelocity(1000)
                val vx = vt?.xVelocity ?: 0f; val vy = vt?.yVelocity ?: 0f
                val dx = ev.x - downX; val dy = ev.y - downY
                val up = ev.actionMasked == MotionEvent.ACTION_UP
                h.removeCallbacks(lpRun)
                cards.clearPressed()
                val ds = cards.designScale()
                when (mode) {
                    0 -> if (up && !longFired) tap()
                    1 -> {
                        val dxD = dx / ds; val vxD = vx / ds
                        cards.endDrag(vxD, up && (dxD < -227f || vxD < -800f))
                    }
                    2 -> { val d = -dy; if (up && (d > H * 0.22f || vy < -1500f)) unlock(null) else springBackUnlock(if (up) vy else 0f) }
                    3 -> cards.setExpandTarget(if (up) (cards.expandValue() > 0.4f || vy < -1200f) else cards.expandValue() > 0.5f, if (up) -vy / (H * 0.3f) else 0f)
                    5 -> cards.setExpandTarget(if (up) !(cards.expandValue() < 0.6f || vy > 1200f) else cards.expandValue() > 0.5f, if (up) -vy / (H * 0.3f) else 0f)
                    4 -> if (up) fling(vy)
                }
                slotV.press(false)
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

    private fun openItem(it: NItem) {
        try { if (it.pi != null) it.pi.send() else packageManager.getLaunchIntentForPackage(it.pkg)?.let { li -> startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
        catch (e: Throwable) { try { packageManager.getLaunchIntentForPackage(it.pkg)?.let { li -> startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } } catch (e2: Throwable) {} }
    }

    private fun tap() {
        // إغلاق on a finished session: closes the capsule, nothing else on the lock screen moves.
        if (cards.expandValue() <= 0.5f && slotV.closeHit(downX, downY)) { StudyTimer.dismissDone(this); slotV.refresh(); return }
        if (hitMusic != 0) { when (hitMusic) { 1 -> musicV.playPause(); 2 -> musicV.next(); else -> animMusic(true) }; hitMusic = 0; return }
        when (val ht = hit) {
            is LockCardsView.Hit.Torch -> toggleTorch()
            is LockCardsView.Hit.Camera -> unlock { try { startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Throwable) {} }
            is LockCardsView.Hit.ClearAll -> {
                val keys = visibleItems().map { it.key }
                for (k in keys) { dismissed.add(k); MediaListener.dismiss(k) }
                cards.items = visibleItems(); cards.setExpandTarget(false)
            }
            is LockCardsView.Hit.X -> cards.setExpandTarget(false)
            is LockCardsView.Hit.Action -> {
                val it = cards.itemByKey(ht.key) ?: return
                val act = it.actions.getOrNull(ht.idx)
                unlock {
                    try { if (act?.pi != null) act.pi.send() else openItem(it) }
                    catch (e: Throwable) { openItem(it) }
                }
            }
            is LockCardsView.Hit.Row -> {
                val it = cards.itemByKey(ht.key) ?: return
                unlock { openItem(it) }
            }
            is LockCardsView.Hit.Header -> cards.toggleGroup(ht.pkg)
            is LockCardsView.Hit.Stack -> {
                if (cards.canExpand()) cards.setExpandTarget(true)
                else cards.groupLatest(ht.pkg)?.let { it2 -> unlock { openItem(it2) } }
            }
            else -> if (cards.expandValue() > 0.5f) cards.setExpandTarget(false)
        }
    }

    private fun toggleTorch() {
        try {
            val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true } ?: return
            torch = !torch; cm.setTorchMode(id, torch); cards.torchOn = torch
        } catch (e: Throwable) { torch = false; cards.torchOn = false }
    }

    /** Slide the whole lock screen up and away, dismiss the system lock, run [after], close. */
    private fun unlock(after: (() -> Unit)?) {
        if (unlocking) return
        unlocking = true
        val H = stage.height.toFloat().let { if (it <= 0f) resources.displayMetrics.heightPixels.toFloat() else it }
        val fin = Runnable { try { if (torch) { torch = false; toggleTorchOffQuiet() } } catch (e: Throwable) {}; after?.invoke(); closeAll() }
        stage.animate().translationY(-H * 0.55f).alpha(0f).scaleX(0.9f).scaleY(0.9f).setDuration(190).setInterpolator(DecelerateInterpolator(1.4f))
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) {
                    stage.animate().setListener(null)
                    val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
                    if (!km.isKeyguardLocked) { fin.run(); return }
                    var done = false
                    km.requestDismissKeyguard(this@LockActivity, object : KeyguardManager.KeyguardDismissCallback() {
                        override fun onDismissSucceeded() { if (!done) { done = true; fin.run() } }
                        override fun onDismissCancelled() { if (!done) { done = true; unlocking = false; resetStage() } }
                        override fun onDismissError() { if (!done) { done = true; unlocking = false; resetStage() } }
                    })
                }
            }).start()
    }
    /** Removes every lock window: the cover overlay and this activity, with no leftover frame. */
    private fun closeAll() {
        try { stage.visibility = View.INVISIBLE; stage.animate().cancel() } catch (e: Throwable) {}
        LockService.hideShield(0)
        try { finishAndRemoveTask() } catch (e: Throwable) { finish() }
        overridePendingTransition(0, 0)
        h.postDelayed({ if (!isDestroyed) { try { finishAndRemoveTask() } catch (e: Throwable) {} } }, 500)
    }
    override fun onStop() {
        super.onStop()
        if (unlocking) { LockService.hideShield(0); try { finishAndRemoveTask() } catch (e: Throwable) {} }
    }
    private fun toggleTorchOffQuiet() { try { val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager; for (id in cm.cameraIdList) try { cm.setTorchMode(id, false) } catch (e: Throwable) {} } catch (e: Throwable) {} }
}


/** Keeps the process alive and owns the SCREEN_OFF receiver. */
class LockService : android.app.Service() {
    companion object {
        @Volatile var running = false
        private var shield: View? = null
        private val mh = Handler(Looper.getMainLooper())
        private val autoOff = Runnable { hideShield(0) }
        /** An opaque overlay (his photo and cutout) that covers the screen from the moment it turns on, until the lock activity is up. */
        fun showShield(c: Context) {
            try {
                if (shield != null || !android.provider.Settings.canDrawOverlays(c)) return
                if (!UserPhoto.exists(c) && !UserPhoto.orig(c)) return
                LockAssets.quickPhoto(c)
                val wm = c.applicationContext.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
                val v = FrameLayout(c.applicationContext).apply { setBackgroundColor(Color.BLACK); addView(LockPhotoView(c.applicationContext)); addView(LockFigureView(c.applicationContext)) }
                val lp = WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    android.graphics.PixelFormat.OPAQUE)
                if (Build.VERSION.SDK_INT >= 28) lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                wm.addView(v, lp); shield = v
                mh.removeCallbacks(autoOff)
            } catch (e: Throwable) { LockSetup.log(c, "shield failed: ${e.javaClass.simpleName}") }
        }
        fun armAutoOff() { mh.removeCallbacks(autoOff); mh.postDelayed(autoOff, 6000) }
        fun hideShield(delay: Long) {
            mh.postDelayed({
                try { val v = shield; if (v != null) { (v.context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).removeViewImmediate(v) } } catch (e: Throwable) {}
                shield = null
            }, delay)
        }
    }
    private var reg = false
    // Dual-sensor pocket guard (proximity + light, see PocketGuard). The
    // proximity sensor sits behind the screen glass and can read "far" forever
    // or flicker after a screen replacement; darkness is the second witness.
    // Listeners run only during a screen-off cycle and are unregistered
    // symmetrically. Both sensors report on change, and guard ticks are
    // scheduled only at real deadlines, so the guard adds no periodic wakeups.
    private var guardOn = false
    private val guardH = Handler(Looper.getMainLooper())
    private val guardTick = Runnable {
        onGuardEvent(AodState.guard.onTick(android.os.SystemClock.elapsedRealtime()))
    }
    private fun scheduleGuardTick() {
        guardH.removeCallbacks(guardTick)
        if (!guardOn) return
        val now = android.os.SystemClock.elapsedRealtime()
        val d = AodState.guard.nextDeadline(now) ?: return
        guardH.postDelayed(guardTick, (d - now).coerceAtLeast(1))
    }
    private fun onGuardEvent(ev: PocketGuard.Event?) {
        when (ev) {
            PocketGuard.Event.ENTER_POCKET -> {
                // In the pocket the Always-On activity finishes, which
                // releases keep-screen-on so the display sleeps for real.
                AodState.pocketNear = true
                AodState.waiting = false
                if (AodPrefs.manual(this)) AodState.deepSleeping = true
                AodState.finishIfShowing()
            }
            PocketGuard.Event.EXIT_POCKET -> {
                AodState.pocketNear = false
                AodState.deepSleeping = false
                if (AodState.cycleActive && !AodState.showing) {
                    // Manual mode returns to the black screen, never straight to content.
                    if (AodPrefs.manual(this)) {
                        if (AodState.canShowManual(this)) AodState.launch(this, false, true)
                    } else if (AodState.canShow(this)) AodState.launch(this, false)
                }
            }
            null -> {}
        }
        scheduleGuardTick()
    }
    private val proxListener = object : android.hardware.SensorEventListener {
        override fun onSensorChanged(e: android.hardware.SensorEvent?) {
            val v = e?.values?.firstOrNull() ?: return
            val near = v < (e.sensor?.maximumRange ?: 5f)
            onGuardEvent(AodState.guard.onProximity(near, android.os.SystemClock.elapsedRealtime()))
        }
        override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
    }
    private val lightListener = object : android.hardware.SensorEventListener {
        override fun onSensorChanged(e: android.hardware.SensorEvent?) {
            val v = e?.values?.firstOrNull() ?: return
            onGuardEvent(AodState.guard.onLight(v, android.os.SystemClock.elapsedRealtime()))
        }
        override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
    }
    private fun startGuard() {
        // Opt-in darkness fallback (off by default): applied on every screen-off
        // so a change in settings takes effect on the next lock.
        AodState.guard.darknessFallback = AodPrefs.darkFallback(this)
        if (guardOn || !AodPrefs.pocket(this)) return
        try {
            val sm = getSystemService(Context.SENSOR_SERVICE) as android.hardware.SensorManager
            sm.getDefaultSensor(android.hardware.Sensor.TYPE_PROXIMITY)?.let {
                sm.registerListener(proxListener, it, android.hardware.SensorManager.SENSOR_DELAY_NORMAL)
            }
            sm.getDefaultSensor(android.hardware.Sensor.TYPE_LIGHT)?.let {
                sm.registerListener(lightListener, it, android.hardware.SensorManager.SENSOR_DELAY_NORMAL)
            }
            guardOn = true
            scheduleGuardTick()
        } catch (e: Throwable) {}
    }
    private fun stopGuard() {
        if (!guardOn) return
        guardH.removeCallbacks(guardTick)
        try {
            val sm = getSystemService(Context.SENSOR_SERVICE) as android.hardware.SensorManager
            sm.unregisterListener(proxListener)
            sm.unregisterListener(lightListener)
        } catch (e: Throwable) {}
        guardOn = false
        AodState.guard.reset()
        AodState.pocketNear = false
    }
    private val rx = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            // Game mode: nothing of ours is drawn while a game is in front.
            if (i?.action == GameMode.ACTION) {
                if (i.getBooleanExtra("on", false)) { LockService.hideShield(0); AodState.finishIfShowing() }
                return
            }
            if (GameMode.active) { LockService.hideShield(0); return }
            if (i?.action == Intent.ACTION_SCREEN_ON) {
                if (AodState.active) return // the Always-On screen turned the display on itself
                // A real user wake (power / double-tap / raise) always releases the
                // pocket state, whatever the sensors say, so a pocket entered in a
                // dark room can never leave the Always-On screen stuck asleep.
                AodState.guard.userWake(android.os.SystemClock.elapsedRealtime())
                // Deep-sleep wake: the display was truly off and the user woke
                // it (power / double-tap / raise all land here). The wake
                // gesture replaces the first tap: show the AOD content first,
                // a second clean tap goes to the lock screen.
                if (AodPrefs.manual(this@LockService) && AodState.deepSleeping && AodState.cycleActive && LockSetup.enabled(this@LockService)) {
                    AodState.deepSleeping = false
                    AodState.guard.userWake(android.os.SystemClock.elapsedRealtime())
                    AodState.pocketNear = false
                    if (AodState.canShowManual(this@LockService)) {
                        LockService.hideShield(0)
                        AodState.launch(this@LockService, AodState.recentWaitingPost(), false)
                        return
                    }
                }
                AodState.deepSleeping = false
                AodState.cycleActive = false; AodState.userOff = false
                stopGuard()
                if (!LockSetup.enabled(this@LockService)) return
                LockService.showShield(this@LockService)
                LockService.armAutoOff()
                if (!LockActivity.alive) LockSetup.show(this@LockService, true)
                return
            }
            if (i?.action == Intent.ACTION_SCREEN_OFF) {
                if (!LockSetup.enabled(this@LockService)) { LockSetup.log(this@LockService, "screen off, lock_on is off"); return }
                LockSetup.log(this@LockService, "screen off, launching")
                Thread { LockAssets.load(this@LockService) }.start()
                if (AodPrefs.manual(this@LockService)) {
                    // Manual mode state machine. AodState still reflects the pre-off
                    // state here: activity lifecycle callbacks run after this dispatch.
                    val wasWaiting = AodState.waiting
                    val aodUp = AodState.showing || AodState.active
                    when {
                        AodState.deepSleeping -> {
                            // The AOD finished itself (deep-sleep timeout or
                            // pocket): the display is going truly off. Stay in
                            // the cycle; the next SCREEN_ON is a user wake.
                            AodState.active = false; AodState.waiting = false; AodState.cycleActive = true
                            startGuard()
                            LockService.hideShield(0)
                            LockSetup.show(this@LockService, true)
                        }
                        AodState.pocketNear && !AodState.showing -> {
                            // The display slept after the pocket finish: stay in the
                            // cycle and wait for the pocket exit.
                            AodState.active = false; AodState.waiting = false; AodState.cycleActive = true
                            startGuard()
                            LockSetup.show(this@LockService, true)
                        }
                        wasWaiting && aodUp -> {
                            // Power pressed on the black screen: wake to the lock screen.
                            AodState.waiting = false; AodState.active = false; AodState.cycleActive = false; AodState.userOff = false; AodState.deepSleeping = false
                            AodState.finishIfShowing()
                            LockService.showShield(this@LockService); LockService.armAutoOff()
                            LockSetup.showWake(this@LockService)
                        }
                        aodUp -> {
                            // Power pressed on the Always-On content: back to black-waiting.
                            AodState.finishIfShowing()
                            AodState.cycleActive = true; AodState.userOff = false; AodState.deepSleeping = false
                            startGuard()
                            LockSetup.show(this@LockService, true)
                            if (AodState.canShowManual(this@LockService)) AodState.launch(this@LockService, false, true)
                            else { AodState.active = false; LockService.showShield(this@LockService) }
                        }
                        else -> {
                            // Fresh screen-off: enter black-waiting when allowed.
                            AodState.cycleActive = true; AodState.userOff = false; AodState.deepSleeping = false; startGuard()
                            val willWait = AodState.canShowManual(this@LockService)
                            if (!willWait) LockService.showShield(this@LockService) else LockService.hideShield(0)
                            LockSetup.show(this@LockService, true)
                            if (willWait) AodState.launch(this@LockService, false, true)
                        }
                    }
                    return
                }
                val aodWasShowing = AodState.active || AodState.showing
                if (aodWasShowing) { AodState.userOff = true; AodState.active = false; AodState.cycleActive = false } // power pressed on the Always-On screen: stay truly off
                else { AodState.cycleActive = true; AodState.userOff = false; startGuard() }
                val aodWillShow = !aodWasShowing && AodState.canShow(this@LockService)
                if (!aodWillShow) LockService.showShield(this@LockService) else LockService.hideShield(0)
                LockSetup.show(this@LockService, true)
                if (aodWillShow) AodState.launch(this@LockService, false)
            }
        }
    }
    override fun onBind(i: Intent?): android.os.IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(android.app.NotificationChannel("lock", "Lock screen", android.app.NotificationManager.IMPORTANCE_MIN))
            val n = android.app.Notification.Builder(this, "lock").setSmallIcon(android.R.drawable.ic_lock_idle_lock).setContentTitle("Lock screen active").setOngoing(true).build()
            startForeground(77, n)
        } catch (e: Throwable) { LockSetup.log(this, "startForeground failed: ${e.javaClass.simpleName}") }
        if (!reg) { try { registerReceiver(rx, IntentFilter(Intent.ACTION_SCREEN_OFF).also { it.addAction(Intent.ACTION_SCREEN_ON); it.addAction(GameMode.ACTION) }); reg = true } catch (e: Throwable) {} }
        GameMode.watch(this)
        AodState.guardHook = { ev -> onGuardEvent(ev) }
        AodState.guard.darknessFallback = AodPrefs.darkFallback(this@LockService)
        running = true
        StudyTimer.ensureArmed(this)
        Thread { LockAssets.load(this@LockService) }.start()
        LockSetup.applyLockWallpaper(this)
        if (Sh.granted()) Thread { try { Sh.exec(listOf("pm", "grant", packageName, "android.permission.READ_PHONE_STATE"), 6, 80) } catch (e: Throwable) {} }.start()
        return START_STICKY
    }
    override fun onDestroy() { running = false; stopGuard(); AodState.guardHook = null; if (reg) try { unregisterReceiver(rx) } catch (e: Throwable) {}; super.onDestroy() }
}

class LockBoot : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent?) {
        StudyTimer.onBoot(c)   // re-arm a live session, or surface a finish that passed while off
        if (LockSetup.enabled(c)) LockSetup.startService(c)
    }
}
