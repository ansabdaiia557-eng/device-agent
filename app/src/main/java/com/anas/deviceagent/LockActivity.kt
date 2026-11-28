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
        return "قارئ الإشعارات: ${yn(MediaListener.inst != null)}\nShizuku: ${yn(Sh.granted())}\nالظهور فوق التطبيقات: ${yn(ov)}\nخدمة القفل شغالة: ${yn(LockService.running)}\nنافذة القفل الدايمة: ${yn(LockService.host != null)}\nالتفعيل: ${yn(p.getBoolean("lock_on", false))}\nآخر إطفاء شاشة: ${p.getString("lock_last", "لسه محصلش")}"
    }
    fun startService(c: Context) {
        try { val i = Intent(c, LockService::class.java); if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i) } catch (e: Throwable) { log(c, "service start failed: ${e.javaClass.simpleName}") }
    }
    /** Grants everything it can through Shizuku. Returns a short report. */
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

/** Owns the persistent lock overlay. Alive and idle while the screen is off; reacts only to SCREEN_OFF and SCREEN_ON. */
class LockService : android.app.Service() {
    companion object {
        @Volatile var running = false
        @Volatile var host: LockHost? = null
        fun lockNow() { host?.lockNow() }
    }
    private var reg = false
    private var wm: android.view.WindowManager? = null
    private val rx = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (!LockSetup.enabled(this@LockService)) return
            when (i?.action) {
                Intent.ACTION_SCREEN_OFF -> { LockSetup.log(this@LockService, "screen off, lock up"); host?.sleep() }
                Intent.ACTION_SCREEN_ON -> host?.wake()
            }
        }
    }
    private fun attach() {
        if (host != null) return
        if (!android.provider.Settings.canDrawOverlays(this)) { LockSetup.log(this, "no overlay permission"); return }
        try {
            val h = LockHost(applicationContext)
            val lp = android.view.WindowManager.LayoutParams(-1, -1, android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                android.graphics.PixelFormat.OPAQUE)
            if (Build.VERSION.SDK_INT >= 28) lp.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            wm = applicationContext.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
            wm!!.addView(h.root, lp)
            host = h
            LockSetup.log(this, "overlay attached")
        } catch (e: Throwable) { LockSetup.log(this, "overlay failed: ${e.javaClass.simpleName} ${e.message?.take(60)}") }
    }
    override fun onBind(i: Intent?): android.os.IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(android.app.NotificationChannel("lock", "Lock screen", android.app.NotificationManager.IMPORTANCE_MIN))
            val n = android.app.Notification.Builder(this, "lock").setSmallIcon(android.R.drawable.ic_lock_idle_lock).setContentTitle("Lock screen active").setOngoing(true).build()
            startForeground(77, n)
        } catch (e: Throwable) { LockSetup.log(this, "startForeground failed: ${e.javaClass.simpleName}") }
        attach()
        if (!reg) { try { registerReceiver(rx, IntentFilter(Intent.ACTION_SCREEN_OFF).also { it.addAction(Intent.ACTION_SCREEN_ON) }); reg = true } catch (e: Throwable) {} }
        if (Sh.granted()) Thread { try { LockSetup.log(this, "keyguard off: " + Sh.exec(listOf("locksettings", "set-disabled", "true"), 5, 100).replace("\n", " ").take(60)) } catch (e: Throwable) {} }.start()
        running = true
        return START_STICKY
    }
    override fun onDestroy() {
        running = false
        if (reg) try { unregisterReceiver(rx) } catch (e: Throwable) {}
        try { host?.let { wm?.removeViewImmediate(it.root) } } catch (e: Throwable) {}
        host = null
        MediaListener.onChange = null
        if (Sh.granted()) Thread { try { Sh.exec(listOf("locksettings", "set-disabled", "false"), 5, 100) } catch (e: Throwable) {} }.start()
        super.onDestroy()
    }
}

class LockBoot : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent?) { if (LockSetup.enabled(c)) LockSetup.startService(c) }
}
