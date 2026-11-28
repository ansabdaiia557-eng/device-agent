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
    fun status(c: Context): String {
        val p = c.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        fun yn(b: Boolean) = if (b) "✅" else "❌"
        val ov = try { android.provider.Settings.canDrawOverlays(c) } catch (e: Throwable) { false }
        return "قارئ الإشعارات: ${yn(MediaListener.inst != null)}\nShizuku: ${yn(Sh.granted())}\nالظهور فوق التطبيقات: ${yn(ov)}\nخدمة القفل شغالة: ${yn(LockService.running)}\nنافذة القفل الدايمة: ${yn(LockService.host != null)}\nخدمة إمكانية الوصول: ${yn(LockA11y.inst != null)}\nالتفعيل: ${yn(p.getBoolean("lock_on", false))}\nآخر إطفاء شاشة: ${p.getString("lock_last", "لسه محصلش")}"
    }
    fun startService(c: Context) {
        try { val i = Intent(c, LockService::class.java); if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i) } catch (e: Throwable) { log(c, "service start failed: ${e.javaClass.simpleName}") }
    }
    /** Grants everything it can through Shizuku. Returns a short report. */
    /** Turns on the accessibility service through Shizuku (needed for a window above the system lock). */
    fun enableA11y(c: Context): String {
        if (!Sh.granted()) return "no shizuku"
        val me = "${c.packageName}/${c.packageName}.LockA11y"
        val cur = Sh.exec(listOf("settings", "get", "secure", "enabled_accessibility_services"), 5, 100).lineSequence().firstOrNull()?.trim() ?: ""
        val list = if (cur.isEmpty() || cur == "null") emptyList() else cur.split(":")
        if (list.contains(me)) return "already on"
        val nw = (list + me).joinToString(":")
        Sh.exec(listOf("settings", "put", "secure", "enabled_accessibility_services", nw), 5, 100)
        Sh.exec(listOf("settings", "put", "secure", "accessibility_enabled", "1"), 5, 100)
        return "enabled"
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

/** Keeps the process alive and makes sure the accessibility service (which owns the lock window) is on. Does nothing else. */
class LockService : android.app.Service() {
    companion object {
        @Volatile var running = false
        @Volatile var host: LockHost? = null
        fun lockNow() { host?.lockNow() }
    }
    override fun onBind(i: Intent?): android.os.IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(android.app.NotificationChannel("lock", "Lock screen", android.app.NotificationManager.IMPORTANCE_MIN))
            val n = android.app.Notification.Builder(this, "lock").setSmallIcon(android.R.drawable.ic_lock_idle_lock).setContentTitle("Lock screen active").setOngoing(true).build()
            startForeground(77, n)
        } catch (e: Throwable) { LockSetup.log(this, "startForeground failed: ${e.javaClass.simpleName}") }
        running = true
        LockA11y.inst?.attach()
        val app = applicationContext
        Thread { try { LockSetup.log(app, "a11y: " + LockSetup.enableA11y(app)); Sh.exec(listOf("locksettings", "set-disabled", "false"), 5, 100) } catch (e: Throwable) {} }.start()
        return START_STICKY
    }
    override fun onDestroy() {
        running = false
        LockA11y.inst?.detach()
        super.onDestroy()
    }
}

/** The lock window lives in an accessibility service so it can sit above the system lock. Idle while the screen is off. */
class LockA11y : android.accessibilityservice.AccessibilityService() {
    companion object { @Volatile var inst: LockA11y? = null }
    private var wm: android.view.WindowManager? = null
    private var reg = false
    private val rx = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (!LockSetup.enabled(this@LockA11y)) return
            when (i?.action) {
                Intent.ACTION_SCREEN_OFF -> { LockSetup.log(this@LockA11y, "screen off, lock up"); LockService.host?.sleep() }
                Intent.ACTION_SCREEN_ON -> LockService.host?.wake()
            }
        }
    }
    fun attach() {
        if (LockService.host != null || !LockSetup.enabled(this)) return
        try {
            val h = LockHost(this)
            val lp = android.view.WindowManager.LayoutParams(-1, -1, android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                android.graphics.PixelFormat.OPAQUE)
            if (Build.VERSION.SDK_INT >= 28) lp.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            wm = getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
            wm!!.addView(h.root, lp)
            LockService.host = h
            LockSetup.log(this, "overlay attached (a11y)")
        } catch (e: Throwable) { LockSetup.log(this, "overlay failed: ${e.javaClass.simpleName} ${e.message?.take(60)}") }
    }
    fun detach() {
        try { LockService.host?.let { wm?.removeViewImmediate(it.root) } } catch (e: Throwable) {}
        LockService.host = null
        MediaListener.onChange = null
    }
    override fun onServiceConnected() {
        inst = this
        if (!reg) { try { registerReceiver(rx, IntentFilter(Intent.ACTION_SCREEN_OFF).also { it.addAction(Intent.ACTION_SCREEN_ON) }); reg = true } catch (e: Throwable) {} }
        attach()
    }
    override fun onAccessibilityEvent(e: android.view.accessibility.AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onUnbind(i: Intent?): Boolean {
        detach(); inst = null
        if (reg) try { unregisterReceiver(rx) } catch (e: Throwable) {}
        reg = false
        return super.onUnbind(i)
    }
}

class LockBoot : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent?) { if (LockSetup.enabled(c)) LockSetup.startService(c) }
}
