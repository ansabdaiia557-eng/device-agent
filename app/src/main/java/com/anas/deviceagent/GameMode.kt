package com.anas.deviceagent

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager

/**
 * Game mode: while one of his games is in front, the app's own layers step aside.
 *
 * Nothing is uninstalled and no setting is touched, so leaving the game puts every
 * layer back exactly where it was. The whole thing is one flag that the lock
 * screen, the Always-On screen, the capsule, the wallpapers and the study
 * notification each check before they draw or post anything.
 */
object GameMode {
    const val KEY_ON = "game_mode"
    const val KEY_PKGS = "game_pkgs"
    const val ACTION = "com.anas.deviceagent.GAME_MODE"

    /** The PUBG packages, on by default. */
    val DEFAULT = listOf(
        "com.tencent.ig",           // PUBG Mobile, global
        "com.pubg.krmobile",        // PUBG Mobile, Korea
        "com.rekoo.pubgm",          // PUBG Mobile, Taiwan
        "com.vng.pubgmobile",       // PUBG Mobile, Vietnam
        "com.pubg.imobile",         // BGMI
        "com.tencent.tmgp.pubgmhd"  // PUBG Mobile, China
    )

    /** True while a game is in front. Read from the wallpapers and the lock screens. */
    @Volatile var active = false
        private set

    /** The package that turned it on, for the status line. */
    @Volatile var foreground = ""
        private set

    /** Whatever is in front right now, game or not: what the game screen shows. */
    @Volatile var lastFront = ""
        private set

    fun enabled(c: Context): Boolean = try {
        prefs(c).getBoolean(KEY_ON, true)
    } catch (e: Throwable) { true }

    fun setEnabled(c: Context, v: Boolean) {
        prefs(c).edit().putBoolean(KEY_ON, v).apply()
        if (!v) apply(c, false, "")
    }

    fun list(c: Context): ArrayList<String> {
        val s = prefs(c).getString(KEY_PKGS, null) ?: return ArrayList(DEFAULT)
        return ArrayList(s.split(",").map { it.trim() }.filter { it.isNotEmpty() })
    }

    fun save(c: Context, l: List<String>) {
        prefs(c).edit().putString(KEY_PKGS, l.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(",")).apply()
    }

    fun add(c: Context, pkg: String) { val l = list(c); if (pkg.isNotBlank() && !l.contains(pkg)) { l.add(pkg); save(c, l) } }

    fun remove(c: Context, pkg: String) { val l = list(c); l.remove(pkg); save(c, l) }

    private fun prefs(c: Context) = c.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    /** Whether Android lets us read which app is in front. */
    fun hasAccess(c: Context): Boolean = try {
        val ops = c.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED
    } catch (e: Throwable) { false }

    /**
     * The package in front, read from the system's own usage events. This is the
     * cheapest reliable way without Accessibility: one binder call per look, no
     * shell process, no polling of dumpsys.
     */
    private fun front(c: Context): String {
        return try {
            val usm = c.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return ""
            val now = System.currentTimeMillis()
            val ev = usm.queryEvents(now - 10000L, now) ?: return ""
            var pkg = ""
            val e = UsageEvents.Event()
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e)
                if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED || e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) pkg = e.packageName ?: pkg
            }
            pkg
        } catch (e: Throwable) { "" }
    }

    private fun apply(c: Context, on: Boolean, pkg: String) {
        lastFront = pkg
        if (on == active && pkg == foreground) return
        active = on
        foreground = if (on) pkg else ""
        try {
            c.sendBroadcast(Intent(ACTION).setPackage(c.packageName).putExtra("on", on).putExtra("pkg", pkg))
        } catch (e: Throwable) {}
        try {
            if (on && Booster.isOn(c, "auto")) {
                BoosterService.start(c)
                // His switches, applied before the match, off the main thread.
                Thread { try { Booster.applyDesired(c) } catch (e: Throwable) {} }.start()
            } else if (!on) BoosterService.stop(c)
        } catch (e: Throwable) {}
    }

    // ------------------------------------------------------------------ watcher

    private val h = Handler(Looper.getMainLooper())
    private var watching = false
    private val tick = object : Runnable {
        override fun run() {
            if (!watching) return
            val c = App.c ?: run { h.postDelayed(this, 6000L); return }
            try {
                if (!enabled(c)) { apply(c, false, ""); h.postDelayed(this, 6000L); return }
                val pm = c.getSystemService(Context.POWER_SERVICE) as? PowerManager
                if (pm?.isInteractive == false) { h.postDelayed(this, 6000L); return }
                val pkg = if (hasAccess(c)) front(c) else ""
                val isGame = pkg.isNotEmpty() && list(c).contains(pkg) && pkg != c.packageName
                apply(c, isGame, pkg)
            } catch (e: Throwable) {}
            h.postDelayed(this, 6000L)
        }
    }

    /**
     * One immediate look, for a screen that wants to show the truth without waiting
     * for the watcher. Same code path, one binder call.
     */
    fun checkNow(c: Context) {
        try {
            if (!enabled(c)) { apply(c, false, ""); return }
            val pkg = if (hasAccess(c)) front(c) else ""
            val isGame = pkg.isNotEmpty() && list(c).contains(pkg) && pkg != c.packageName
            apply(c, isGame, pkg)
        } catch (e: Throwable) {}
    }

    /** Start looking, once, while the screen is on. Called by the lock service at boot and start. */
    fun watch(c: Context) {
        App.c = c.applicationContext
        if (watching) return
        watching = true
        h.postDelayed(tick, 3000L)
    }

    fun unwatch() {
        watching = false
        h.removeCallbacks(tick)
        active = false
        foreground = ""
    }

    fun stateLine(c: Context): String = when {
        !enabled(c) -> "مقفول"
        !hasAccess(c) -> "محتاج إذن الاستخدام"
        active -> "شغال — ${foreground.substringAfterLast('.')} في المقدمة"
        else -> "شغال — ${list(c).size} لعبة مراقبة"
    }
}

/** The application context, held only for the watcher. */
object App {
    @Volatile var c: Context? = null
}
