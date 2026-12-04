package com.anas.deviceagent

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** Always-On Display: dim clock + widget rings + notification icons over the user's black-hole
 *  artwork while the phone is locked with the screen off. A new notification lights the edges
 *  soft green and shows its card for a few seconds. Tap wakes the full lock screen. */

object AodPrefs {
    private fun p(c: Context) = c.getSharedPreferences("prefs", Context.MODE_PRIVATE)
    fun on(c: Context) = p(c).getBoolean("aod_on", true)
    fun pocket(c: Context) = p(c).getBoolean("aod_pocket", true)
    fun pulse(c: Context) = p(c).getBoolean("aod_pulse", true)
    /** Opt-in: a phone whose proximity sensor is dead may treat darkness as a
     *  pocket. Off by default, so a dark room never sleeps the screen. */
    fun darkFallback(c: Context) = p(c).getBoolean("aod_dark_fallback", false)
    /** Manual mode: the screen stays black and still until a clean tap shows the
     *  Always-On content; messages never light it. Default on. */
    fun manual(c: Context) = p(c).getBoolean("aod_manual", true)
    /** Deep sleep: after the timeout in black-waiting the AOD activity finishes
     *  and releases keep-screen-on, so the display truly turns off and the
     *  device can suspend. Wake is then power / double-tap / raise (system
     *  gestures), which show the AOD content first. Default on. */
    fun deepSleep(c: Context) = p(c).getBoolean("aod_deepsleep", true)
    fun deepSleepMin(c: Context) = p(c).getInt("aod_deepsleep_min", 5)
    fun inSchedule(c: Context): Boolean {
        val start = p(c).getInt("aod_start", 7)
        val endRaw = p(c).getInt("aod_end", 0)
        val end = if (endRaw == 0) 24 else endRaw
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return if (start < end) h >= start && h < end else h >= start || h < end
    }
    /** Milliseconds until the schedule window ends (schedule is hour-granular). */
    fun msUntilScheduleEnd(c: Context): Long {
        val endRaw = p(c).getInt("aod_end", 0)
        val end = if (endRaw == 0) 24 else endRaw
        val now = Calendar.getInstance()
        val endCal = (now.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, end % 24); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        if (endCal.timeInMillis <= now.timeInMillis) endCal.add(Calendar.DAY_OF_YEAR, 1)
        return endCal.timeInMillis - now.timeInMillis
    }
}

object AodState {
    @Volatile var active = false        // AOD owns the screen (launching or showing)
    @Volatile var showing = false
    @Volatile var cycleActive = false   // inside a screen-off cycle where AOD may show
    @Volatile var userOff = false       // user pressed power while AOD was showing
    @Volatile var pocketNear = false    // mirror of guard.pocket for canShow checks
    @Volatile var waiting = false       // manual mode: black-waiting screen is up (content hidden)
    /** Manual mode: the AOD finished itself (deep-sleep timeout or pocket) and
     *  the display is truly off. The next SCREEN_ON (power / double-tap /
     *  raise) shows the AOD content first instead of the lock screen. */
    @Volatile var deepSleeping = false

    /** Dual-sensor pocket guard (proximity + light). LockService feeds it
     *  sensor readings and handles its events through [guardHook]. */
    val guard = PocketGuard()
    @Volatile var guardHook: ((PocketGuard.Event?) -> Unit)? = null

    private fun stage(s: PocketGuard.Stage) {
        val ev = guard.setStage(s, SystemClock.elapsedRealtime())
        guardHook?.invoke(ev)
    }

    /** A clean tap revealed the content. */
    fun onRevealed() = stage(PocketGuard.Stage.CONTENT)

    /** Content returned to black-waiting (power press or idle timeout). */
    fun stageWaiting() = stage(PocketGuard.Stage.WAITING)

    /** The AOD activity is gone (any finish path): no stage is up. */
    fun onAodGone() = stage(PocketGuard.Stage.NONE)

    /** An accepted touch on the AOD (user present): extends the content
     *  darkness timer and lets LockService reschedule guard ticks. */
    fun onTouchAccepted() {
        guard.onTouch(SystemClock.elapsedRealtime())
        guardHook?.invoke(null)
    }

    /** Black-waiting timed out: finish so the display truly sleeps. The
     *  SCREEN_OFF this causes is recognised by LockService via deepSleeping. */
    fun onDeepSleepTimeout() {
        deepSleeping = true
        waiting = false
        active = false
        stage(PocketGuard.Stage.NONE)
    }

    fun canShow(c: Context): Boolean =
        LockSetup.enabled(c) && AodPrefs.on(c) && AodPrefs.inSchedule(c) && !userOff &&
            !(AodPrefs.pocket(c) && pocketNear)

    /** Manual mode has no userOff state: black-waiting is the off state. */
    fun canShowManual(c: Context): Boolean =
        LockSetup.enabled(c) && AodPrefs.on(c) && AodPrefs.inSchedule(c) &&
            !(AodPrefs.pocket(c) && pocketNear)

    private val launchTimes = ArrayList<Long>()
    @Volatile private var lastPulseKey: String? = null
    @Volatile private var lastPulseAt = 0L
    @Volatile private var lastWaitingKey: String? = null
    @Volatile private var lastWaitingPostAt = 0L

    fun launch(c: Context, pulse: Boolean, waiting: Boolean = false) {
        // Safety breaker only: at most 8 launches per minute (a launch happens only
        // while the Always-On screen is not already showing, so this never blocks
        // a real new message in practice).
        val now = System.currentTimeMillis()
        launchTimes.removeAll { now - it > 60_000 }
        if (launchTimes.size >= 8) { userOff = true; active = false; this.waiting = false; return }
        launchTimes.add(now)
        try {
            active = true
            this.waiting = waiting
            stage(if (waiting) PocketGuard.Stage.WAITING else PocketGuard.Stage.CONTENT)
            c.startActivity(
                Intent(c, AodActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    .putExtra("pulse", pulse)
                    .putExtra("waiting", waiting)
            )
        } catch (e: Throwable) { active = false; this.waiting = false; stage(PocketGuard.Stage.NONE) }
    }

    fun finishIfShowing() {
        stage(PocketGuard.Stage.NONE)
        try { AodActivity.inst?.finish() } catch (e: Throwable) {}
    }

    /** Called by the notification listener when a notification is removed/read. */
    fun onChanged() { if (showing && !waiting) AodActivity.inst?.pulseFromService() }

    /** True (once) if a genuinely new message arrived during black-waiting in the
     *  last 10 seconds, so revealing the content can run the runner for it. */
    fun recentWaitingPost(): Boolean {
        val recent = lastWaitingPostAt > 0 && System.currentTimeMillis() - lastWaitingPostAt <= 10_000
        lastWaitingPostAt = 0L
        return recent
    }

    /** Called by the notification listener for every posted notification. */
    fun onPosted(c: Context, pkg: String, isMedia: Boolean, key: String) {
        if (pkg == c.packageName || isMedia) return
        if (AodPrefs.manual(c)) {
            // Manual mode: a message never lights the screen. While the content is
            // showing it pulses as before; during black-waiting it is only noted,
            // so a tap a moment later can still run the runner for it.
            if (showing && !waiting) { AodActivity.inst?.pulseFromService(); return }
            if (waiting || deepSleeping) {
                // Noted only: the wake tap / wake gesture that reveals the
                // content within 10s still runs the runner for it.
                val now = System.currentTimeMillis()
                if (key == lastWaitingKey && now - lastWaitingPostAt < 60_000) return
                lastWaitingKey = key; lastWaitingPostAt = now
            }
            return
        }
        if (showing) { AodActivity.inst?.pulseFromService(); return }
        // Every new message makes the Always-On screen appear the moment it arrives,
        // even if the user had pressed power to turn it off. The same notification
        // merely updating itself (same key within a minute) is not a new message.
        val now = System.currentTimeMillis()
        if (key == lastPulseKey && now - lastPulseAt < 60_000) return
        val pm = c.getSystemService(android.os.PowerManager::class.java)
        val screenOff = pm == null || !pm.isInteractive
        if (screenOff && AodPrefs.pulse(c) && canShow(c)) {
            lastPulseKey = key; lastPulseAt = now
            userOff = false; cycleActive = true
            launch(c, true)
        }
    }
}

/** Prayer times for Cairo (Egyptian General Authority: Fajr 19.5°, Isha 17.5°, Asr Shafi'i),
 *  computed locally from the sun's position — no internet or location permission needed. */
object PrayerCalc {
    private const val LAT = 30.0444
    private const val LNG = 31.2357

    /** Returns (next prayer name, minutes-of-day of it, fraction elapsed since the previous prayer). */
    fun next(now: Calendar): Triple<String, Int, Float> {
        val today = times(now)
        val mins = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val names = listOf("Fajr", "Dhuhr", "Asr", "Maghrib", "Isha")
        for (i in names.indices) {
            if (mins < today[i]) {
                val prev = if (i == 0) {
                    val y = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
                    times(y)[4] - 24 * 60
                } else today[i - 1]
                val frac = if (today[i] > prev) (mins - prev).toFloat() / (today[i] - prev) else 0f
                return Triple(names[i], today[i], frac.coerceIn(0f, 1f))
            }
        }
        val t = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
        val fajr = times(t)[0] + 24 * 60
        val frac = (mins - today[4]).toFloat() / (fajr - today[4])
        return Triple("Fajr", fajr - 24 * 60, frac.coerceIn(0f, 1f))
    }

    /** Minutes of day for Fajr, Dhuhr, Asr, Maghrib, Isha. */
    private fun times(cal: Calendar): IntArray {
        var y = cal.get(Calendar.YEAR); var m = cal.get(Calendar.MONTH) + 1
        val d = cal.get(Calendar.DAY_OF_MONTH)
        if (m <= 2) { y -= 1; m += 12 }
        val a = y / 100; val b = 2 - a + a / 4
        val jd = (365.25 * (y + 4716)).toInt() + (30.6001 * (m + 1)).toInt() + d + b - 1524.5
        val dd = jd - 2451545.0
        val g = Math.toRadians((357.529 + 0.98560028 * dd) % 360)
        val q = (280.459 + 0.98564736 * dd) % 360
        val l = Math.toRadians((q + 1.915 * sin(g) + 0.020 * sin(2 * g)) % 360)
        val e = Math.toRadians(23.439 - 0.00000036 * dd)
        var ra = Math.toDegrees(atan2(cos(e) * sin(l), cos(l))) / 15.0 % 24
        if (ra < 0) ra += 24
        val decl = asin(sin(e) * sin(l))
        var eqt = q / 15.0 - ra
        if (eqt > 12) eqt -= 24
        val tz = TimeZone.getDefault().getOffset(cal.timeInMillis) / 3600000.0
        val dhuhr = 12 + tz - LNG / 15.0 - eqt
        val latR = Math.toRadians(LAT)
        fun hourAngle(altDeg: Double): Double {
            val alt = Math.toRadians(altDeg)
            val cosH = ((sin(alt) - sin(latR) * sin(decl)) / (cos(latR) * cos(decl))).coerceIn(-1.0, 1.0)
            return Math.toDegrees(acos(cosH)) / 15.0
        }
        val fajr = dhuhr - hourAngle(-19.5)
        val sunset = dhuhr + hourAngle(-0.833)
        val isha = dhuhr + hourAngle(-17.5)
        val asrAlt = Math.toDegrees(atan(1.0 / (1.0 + tan(abs(latR - decl)))))
        val asr = dhuhr + hourAngle(asrAlt)
        fun mins(t: Double): Int { val v = ((t % 24) + 24) % 24; return (v * 60).toInt() }
        return intArrayOf(mins(fajr), mins(dhuhr), mins(asr), mins(sunset), mins(isha))
    }
}

class AodActivity : Activity() {
    companion object { @Volatile var inst: AodActivity? = null }
    private lateinit var view: AodView
    private val h = Handler(Looper.getMainLooper())
    private var downX = 0f; private var downY = 0f; private var downT = 0L
    private var manual = false
    private var revealedAt = 0L
    private var ignoreGesture = false
    private var maxDisp = 0f
    private var maxTouchMajorPx = 0f   // largest contact size seen in this gesture
    private val offRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { if (i?.action == Intent.ACTION_SCREEN_OFF) finish() }
    }
    /** Manual mode only: one timer that ends the cycle when the schedule window
     *  closes, so outside the schedule the screen sleeps for real. */
    private val scheduleEnd = Runnable {
        if (manual && !AodPrefs.inSchedule(this)) {
            AodState.active = false; AodState.waiting = false; AodState.cycleActive = false; AodState.deepSleeping = false
            finish()
        }
    }
    /** Deep sleep: black-waiting keeps the display technically on (brightness
     *  0, black pixels), which still costs scanout power and blocks suspend.
     *  After the timeout the activity finishes and releases keep-screen-on so
     *  the display truly turns off. Trade-off: a single tap only works during
     *  black-waiting; in deep sleep the wake gesture is double-tap (system
     *  screen-off gesture, if enabled) or the power button, and it shows the
     *  AOD content first. */
    private val deepSleepRun = Runnable {
        if (manual && view.waiting && AodPrefs.deepSleep(this)) {
            AodState.onDeepSleepTimeout()
            finish()
        }
    }
    private fun armDeepSleep() {
        h.removeCallbacks(deepSleepRun)
        if (!manual || !view.waiting || !AodPrefs.deepSleep(this)) return
        h.postDelayed(deepSleepRun, AodPrefs.deepSleepMin(this) * 60_000L)
    }
    /** Content idle: the AOD content is a glance stage, not a persistent
     *  display. After 60s without a touch it returns to black-waiting (and
     *  then deep-sleeps), so a wake the user did not ask for — e.g. the
     *  system's charging animation turning the screen on — cannot leave the
     *  content glowing. Any accepted touch restarts the minute. */
    private val contentIdleRun = Runnable {
        if (manual && !view.waiting) backToWaiting()
    }
    private fun armContentIdle() {
        h.removeCallbacks(contentIdleRun)
        if (!manual || view.waiting) return
        h.postDelayed(contentIdleRun, 60_000L)
    }
    /** Back to black-waiting from the content (power press or idle timeout). */
    private fun backToWaiting() {
        h.removeCallbacks(contentIdleRun)
        h.removeCallbacks(dimBack)
        view.enterWaiting()
        AodState.waiting = true
        AodState.stageWaiting()
        revealedAt = 0L
        window.attributes = window.attributes.also { it.screenBrightness = 0f }
        armDeepSleep()
        applyWaitingRefreshRate()
    }
    /** While black-waiting, ask for the panel's lowest refresh mode at the
     *  current resolution. On a 60Hz-only panel (realme 7 Pro) this is a
     *  harmless no-op; on multi-rate panels it cuts scanout cost. Restored
     *  when the content shows. */
    private fun applyWaitingRefreshRate() {
        try {
            val dm = getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager
            val disp = dm.getDisplay(android.view.Display.DEFAULT_DISPLAY) ?: return
            val cur = disp.mode
            val min = disp.supportedModes
                .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
                .minByOrNull { it.refreshRate }
            val lp = window.attributes
            lp.preferredDisplayModeId = if (min != null && min.refreshRate < cur.refreshRate - 0.1f) min.modeId else 0
            window.attributes = lp
        } catch (e: Throwable) {}
    }
    private fun restoreRefreshRate() {
        try {
            val lp = window.attributes
            if (lp.preferredDisplayModeId != 0) {
                lp.preferredDisplayModeId = 0
                window.attributes = lp
            }
        } catch (e: Throwable) {}
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        inst = this
        manual = AodPrefs.manual(this)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        )
        val waiting = intent?.getBooleanExtra("waiting", false) == true
        window.attributes = window.attributes.also { it.screenBrightness = if (waiting) 0f else 0.02f }
        window.statusBarColor = Color.BLACK; window.navigationBarColor = Color.BLACK
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.also { it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        view = AodView(this)
        view.waiting = waiting
        setContentView(view)
        immersive()
        try { registerReceiver(offRx, IntentFilter(Intent.ACTION_SCREEN_OFF)) } catch (e: Throwable) {}
        if (manual) h.postDelayed(scheduleEnd, AodPrefs.msUntilScheduleEnd(this) + 1000)
        if (manual && waiting) { armDeepSleep(); applyWaitingRefreshRate() }
        // Content shown straight from a deep-sleep wake: the chain guard runs
        // from the moment the content appears, exactly as after a tap reveal.
        if (manual && !waiting) { revealedAt = System.currentTimeMillis(); armContentIdle() }
        if (!waiting && intent?.getBooleanExtra("pulse", false) == true) h.postDelayed({ view.pulse() }, 250)
    }

    override fun onNewIntent(i: Intent?) {
        super.onNewIntent(i); setIntent(i)
        if (i?.getBooleanExtra("waiting", false) == true) {
            // Relaunched into black-waiting (power pressed on the content).
            backToWaiting()
        } else if (i?.getBooleanExtra("pulse", false) == true) view.pulse()
    }

    override fun onResume() { super.onResume(); AodState.showing = true; view.start() }
    override fun onPause() {
        AodState.showing = false; view.stop()
        if (!manual) {
            // If the display is going off while the Always-On screen owns it, the user pressed
            // power (or the system turned it off): end the cycle so it cannot relaunch itself.
            // In manual mode LockService's SCREEN_OFF handler owns these transitions instead.
            val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            if (!pm.isInteractive) { AodState.userOff = true; AodState.active = false; AodState.cycleActive = false }
        }
        super.onPause()
    }
    override fun onDestroy() {
        if (inst === this) { inst = null; AodState.onAodGone() }
        AodState.showing = false
        h.removeCallbacks(scheduleEnd)
        h.removeCallbacks(deepSleepRun)
        h.removeCallbacks(contentIdleRun)
        try { unregisterReceiver(offRx) } catch (e: Throwable) {}
        super.onDestroy()
    }

    fun pulseFromService() { h.post { view.pulse() } }

    private val dimBack: Runnable = object : Runnable {
        override fun run() {
            // Ease brightness back down to the dim Always-On level over ~1s.
            val lp = window.attributes
            if (lp.screenBrightness > 0.03f) {
                lp.screenBrightness = (lp.screenBrightness - 0.05f).coerceAtLeast(0.02f)
                window.attributes = lp
                h.postDelayed(this, 120)
            }
        }
    }

    /** On a new message the screen brightens for a few seconds so the runner and
     *  icons are easy to see, then settles back to the dim Always-On level. */
    fun boostBrightness() {
        if (view.waiting) return   // black-waiting must never light up
        h.removeCallbacks(dimBack)
        window.attributes = window.attributes.also { it.screenBrightness = 0.35f }
        h.postDelayed(dimBack, 6000)
    }

    /** Manual black-waiting only: lift brightness just enough for the faint
     *  charging ring to be visible for its few seconds, then back to true 0. */
    fun chargeGlowBrightness(on: Boolean) {
        if (!view.waiting) return
        window.attributes = window.attributes.also { it.screenBrightness = if (on) 0.02f else 0f }
    }

    /** Manual mode: a clean tap on the black screen shows the Always-On content. */
    private fun reveal() {
        h.removeCallbacks(deepSleepRun)
        restoreRefreshRate()
        view.reveal()
        AodState.waiting = false
        AodState.onRevealed()
        armContentIdle()
        revealedAt = System.currentTimeMillis()
        window.attributes = window.attributes.also { it.screenBrightness = 0.02f }
        if (AodState.recentWaitingPost()) view.pulse()
    }

    private fun immersive() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    }
    override fun onWindowFocusChanged(f: Boolean) { super.onWindowFocusChanged(f); if (f) immersive() }
    @Deprecated("no back") override fun onBackPressed() {}

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val slop = ViewConfiguration.get(this).scaledTouchSlop.toFloat()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; downT = System.currentTimeMillis(); maxDisp = 0f
                maxTouchMajorPx = e.touchMajor
                // Real contact with the screen is proof the phone is not in a
                // pocket: release the pocket state before any blocking check,
                // so a dark-room sleep can always be undone by a touch.
                AodState.guard.presenceTouch(SystemClock.elapsedRealtime())
                ignoreGesture = if (manual) {
                    // Pocket guard: the moment proximity reads near (or pocket
                    // is active) touches are dead, before any hysteresis ends.
                    // Touch-size filter: fabric and palm contacts are far
                    // larger than a fingertip and never count.
                    // Chain guard: a touch starting within 700ms of the content
                    // appearing can never carry through to the lock screen.
                    AodState.guard.touchBlocked ||
                        TouchFilter.isFabric(e.touchMajor, resources.displayMetrics.xdpi) ||
                        (!view.waiting && revealedAt > 0 && downT < revealedAt + 700)
                } else TouchFilter.isFabric(e.touchMajor, resources.displayMetrics.xdpi)
                if (!ignoreGesture) { AodState.onTouchAccepted(); armContentIdle() }
            }
            MotionEvent.ACTION_POINTER_DOWN -> ignoreGesture = true   // multi-touch never counts
            MotionEvent.ACTION_MOVE -> {
                if (e.touchMajor > maxTouchMajorPx) maxTouchMajorPx = e.touchMajor
                if (TouchFilter.isFabric(e.touchMajor, resources.displayMetrics.xdpi)) ignoreGesture = true
                val d = hypot(e.x - downX, e.y - downY)
                if (d > maxDisp) maxDisp = d
            }
            MotionEvent.ACTION_UP -> {
                if (e.touchMajor > maxTouchMajorPx) maxTouchMajorPx = e.touchMajor
                // Proximity may have gone near mid-gesture (phone pocketed
                // while fabric was already touching): drop the gesture too.
                // The size verdict uses the largest contact seen in the whole
                // gesture, including this final event.
                if (AodState.guard.touchBlocked ||
                    TouchFilter.isFabric(maxTouchMajorPx, resources.displayMetrics.xdpi)) ignoreGesture = true
                if (!ignoreGesture) {
                    val dx = e.x - downX; val dy = e.y - downY
                    val dur = System.currentTimeMillis() - downT
                    val disp = maxOf(maxDisp, hypot(dx, dy))
                    if (manual) {
                        // Only a clean short tap counts: single pointer,
                        // <=200ms, near-zero movement, fingertip-sized
                        // contact. Brushes, swipes, long presses and fabric
                        // contacts on the black screen are ignored, so an
                        // accidental touch cannot open the phone.
                        val cleanTap = dur <= 200 && disp <= slop * 1.2f
                        if (view.waiting) { if (cleanTap) reveal() }
                        else if (cleanTap || dy < -140f) wakeToLock()
                    } else {
                        if (dur < 400 && dx * dx + dy * dy < 120f * 120f) wakeToLock()
                        else if (dy < -140f) wakeToLock()
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> ignoreGesture = true
        }
        return true
    }

    private fun wakeToLock() {
        AodState.active = false
        LockSetup.show(this, true)
        finish()
    }
}

class AodView(ctx: Context) : View(ctx) {
    /** Manual mode black-waiting: draw pure black only — no tickers, no receivers,
     *  no animation — until a clean tap reveals the content. */
    var waiting = false
    private val h = Handler(Looper.getMainLooper())
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bmpP = Paint(Paint.FILTER_BITMAP_FLAG)
    private var hole: Bitmap? = null
    private var battLevel = 0
    private var charging = false
    // Notification light: unread apps' icons stay lit steady; on each new message a
    // neon green runner laps the screen edges twice, then stops.
    private var runT = -1f           // 0..1 over the two laps, -1 idle
    private var runPath: android.graphics.Path? = null
    private var runMeasure: android.graphics.PathMeasure? = null
    private var running = false
    private val shifts = listOf(0f to 0f, 3f to 2f, -3f to 3f, 2f to -3f, -2f to -2f)

    private val battRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { readBattery(i); invalidate() }
    }
    // Manual black-waiting only: on plug-in, a faint charging ring shows for ~4s
    // to confirm charging started, then the screen returns to pure black. It
    // never reveals the content and never interferes with the clean-tap logic.
    private var glowUntil = 0L
    private val glowEnd = Runnable {
        glowUntil = 0L
        AodActivity.inst?.chargeGlowBrightness(false)
        invalidate()
    }
    private val powerRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (!waiting) return
            when (i?.action) {
                Intent.ACTION_POWER_CONNECTED -> {
                    if (!ChargePrefs.on(context)) return
                    readBattery(null)
                    glowUntil = SystemClock.uptimeMillis() + 4000
                    AodActivity.inst?.chargeGlowBrightness(true)
                    h.removeCallbacks(glowEnd); h.postDelayed(glowEnd, 4000)
                    invalidate()
                }
                Intent.ACTION_POWER_DISCONNECTED -> {
                    if (glowUntil > 0L) { h.removeCallbacks(glowEnd); glowEnd.run() }
                }
            }
        }
    }
    private fun registerPower() {
        try {
            context.registerReceiver(powerRx, IntentFilter(Intent.ACTION_POWER_CONNECTED).also { it.addAction(Intent.ACTION_POWER_DISCONNECTED) })
        } catch (e: Throwable) {}
    }
    private fun unregisterPower() {
        h.removeCallbacks(glowEnd); glowUntil = 0L
        try { context.unregisterReceiver(powerRx) } catch (e: Throwable) {}
    }
    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            invalidate()
            val now = System.currentTimeMillis()
            h.postDelayed(this, 60000 - (now % 60000) + 60)
        }
    }
    private val anim = object : Runnable {
        override fun run() {
            if (!running) return
            if (runT >= 0f) {
                runT += 0.016f / 2.2f   // two fast laps
                if (runT >= 1f || NotifState.items.isEmpty()) runT = -1f
                invalidate()
                if (runT >= 0f) h.postDelayed(this, 16)
            } else invalidate()
        }
    }

    init {
        try {
            val bytes = Base64.decode(AodAssets.BLACKHOLE_B64, Base64.DEFAULT)
            hole = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (e: Throwable) {}
    }

    fun start() {
        running = true
        if (waiting) registerPower() else startContent()
    }
    private fun startContent() {
        try { context.registerReceiver(battRx, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) } catch (e: Throwable) {}
        h.removeCallbacks(tick); h.post(tick)
    }
    /** Leave black-waiting: start the clock ticker and battery updates. */
    fun reveal() {
        if (!waiting) return
        waiting = false
        unregisterPower()
        if (running) startContent()
        invalidate()
    }
    /** Back to black-waiting: stop every timer and receiver so the black frame
     *  costs nothing beyond the panel staying on for touch. */
    fun enterWaiting() {
        waiting = true
        runT = -1f
        h.removeCallbacks(tick); h.removeCallbacks(anim)
        try { context.unregisterReceiver(battRx) } catch (e: Throwable) {}
        if (running) registerPower()
        invalidate()
    }
    fun stop() {
        running = false
        h.removeCallbacks(tick); h.removeCallbacks(anim)
        unregisterPower()
        try { context.unregisterReceiver(battRx) } catch (e: Throwable) {}
    }

    /** A new message arrived: start the two-lap neon runner (restarts if already
     *  running) and ask the activity to brighten the screen for a few seconds.
     *  The message itself never shows on the Always-On screen. */
    fun pulse() {
        if (waiting) return   // black-waiting never lights up for a message
        if (NotifState.items.isNotEmpty()) runT = 0f
        AodActivity.inst?.boostBrightness()
        h.removeCallbacks(anim); h.post(anim)
    }

    private fun readBattery(i: Intent?) {
        val intent = i ?: context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level >= 0 && scale > 0) battLevel = level * 100 / scale
        val st = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
    }

    override fun onDraw(c: Canvas) {
        c.drawColor(Color.BLACK)
        if (waiting) {
            // Pure black, except the faint charging ring for ~4s after plug-in.
            if (glowUntil > SystemClock.uptimeMillis()) {
                c.save(); LockDesign.apply(c, width, height)
                ChargeDraw.ring(c, 360f, 780f, 120f, 8f, battLevel, 1f, 115, 110)
                txt.typeface = Typeface.DEFAULT_BOLD; txt.textAlign = Paint.Align.CENTER; txt.textSize = 44f; txt.color = Color.WHITE; txt.alpha = 97
                c.drawText("$battLevel%", 360f, 958f, txt)
                c.restore()
            }
            return
        }
        c.save(); LockDesign.apply(c, width, height)
        val cal = Calendar.getInstance()
        val sh = shifts[cal.get(Calendar.MINUTE) % shifts.size]
        c.translate(sh.first, sh.second)
        drawHole(c)
        drawClock(c, cal)
        drawRings(c, cal)
        drawIcons(c)
        // Study timer: drawn from the once-a-minute tick that already drives this
        // screen, so it costs nothing extra and never holds the display awake.
        if (StudyTimer.onAod(context)) StudyTimer.session(context)?.let { StudyDraw.aodCapsule(c, it, 205) }
        if (charging) drawCharging(c) else drawBatteryLine(c)
        if (runT >= 0f) drawRunner(c)
        c.restore()
    }

    private fun drawHole(c: Canvas) {
        val b = hole ?: return
        val scale = maxOf(720f / b.width, 1600f / b.height)
        val w = b.width * scale; val hh = b.height * scale
        val x = (720f - w) / 2f; val y = (1600f - hh) / 2f
        c.drawBitmap(b, null, RectF(x, y, x + w, y + hh), bmpP)
        fill.color = Color.BLACK; fill.alpha = 118
        c.drawRect(0f, 0f, 720f, 1600f, fill)
    }

    private fun drawClock(c: Canvas, cal: Calendar) {
        val days = arrayOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        val months = arrayOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        val date = "${days[cal.get(Calendar.DAY_OF_WEEK) - 1]} ${cal.get(Calendar.DAY_OF_MONTH)} ${months[cal.get(Calendar.MONTH)]}"
        txt.typeface = Typeface.DEFAULT; txt.textAlign = Paint.Align.CENTER
        txt.textSize = 30f; txt.color = Color.WHITE; txt.alpha = 130
        c.drawText(date, 360f, 330f, txt)
        val hh = cal.get(Calendar.HOUR); val h12 = if (hh == 0) 12 else hh
        val time = "$h12:${cal.get(Calendar.MINUTE).toString().padStart(2, '0')}"
        txt.typeface = Typeface.DEFAULT_BOLD; txt.textSize = 140f; txt.alpha = 168
        c.drawText(time, 360f, 470f, txt)
    }

    private fun ring(c: Canvas, cx: Float, cy: Float, frac: Float, main: String, sub: String) {
        val r = 36f
        stroke.strokeWidth = 4f; stroke.color = Color.WHITE; stroke.alpha = 55
        c.drawCircle(cx, cy, r, stroke)
        stroke.alpha = 150
        c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), -90f, 360f * frac.coerceIn(0f, 1f), false, stroke)
        txt.typeface = Typeface.DEFAULT_BOLD; txt.textAlign = Paint.Align.CENTER; txt.textSize = 23f; txt.alpha = 185
        c.drawText(main, cx, cy + 8f, txt)
        txt.typeface = Typeface.DEFAULT; txt.textSize = 15f; txt.alpha = 110
        c.drawText(sub, cx, cy + r + 22f, txt)
    }

    private fun drawRings(c: Canvas, cal: Calendar) {
        val (pName, pMins, pFrac) = PrayerCalc.next(cal)
        val pTime = "${pMins / 60}:${(pMins % 60).toString().padStart(2, '0')}"
        val notifCount = NotifState.items.size
        ring(c, 150f, 570f, pFrac, pTime, pName)
        ring(c, 290f, 570f, battLevel / 100f, "$battLevel", "battery")
        ring(c, 430f, 570f, cal.get(Calendar.DAY_OF_MONTH) / 31f, "${cal.get(Calendar.DAY_OF_MONTH)}", "date")
        ring(c, 570f, 570f, minOf(notifCount, 10) / 10f, "$notifCount", "notifs")
    }

    private fun drawIcons(c: Canvas) {
        val pkgs = LinkedHashMap<String, NItem>()
        for (it in NotifState.items.sortedByDescending { it.time }) if (!pkgs.containsKey(it.pkg)) pkgs[it.pkg] = it
        val list = pkgs.values.take(5)
        if (list.isEmpty()) return
        val size = 52f; val gap = 20f
        var x = 360f - (list.size * size + (list.size - 1) * gap) / 2f
        val y = 690f
        for (it in list) {
            // Every app with an unread notification stays lit: full-bright icon with a
            // light-green outline, steady until the notification is read.
            val hot = AodPrefs.pulse(context)
            val bx = x; val by = y; val bs = size
            stroke.strokeWidth = 2.5f
            if (hot) { stroke.color = Color.rgb(140, 255, 185); stroke.alpha = 255 }
            else { stroke.color = Color.WHITE; stroke.alpha = 150 }
            c.drawRoundRect(RectF(bx, by, bx + bs, by + bs), 14f, 14f, stroke)
            val ic = it.icon
            if (ic != null) {
                bmpP.alpha = if (hot) 255 else 170
                c.drawBitmap(ic, null, RectF(bx + 9f, by + 9f, bx + bs - 9f, by + bs - 9f), bmpP)
                bmpP.alpha = 255
            } else {
                txt.typeface = Typeface.DEFAULT_BOLD; txt.textSize = 19f; txt.alpha = if (hot) 255 else 150
                c.drawText(it.app.take(2).uppercase(), bx + bs / 2f, by + bs / 2f + 7f, txt)
            }
            x += size + gap
        }
    }

    private fun drawBatteryLine(c: Canvas) {
        txt.typeface = Typeface.DEFAULT; txt.textAlign = Paint.Align.CENTER; txt.textSize = 24f; txt.alpha = 115
        c.drawText("$battLevel%", 360f, 1480f, txt)
    }

    private fun drawCharging(c: Canvas) {
        val cx = 360f; val cy = 1180f; val r = 80f
        // Same ring/bolt drawing as the lock screen (ChargeDraw), same geometry
        // and alphas as the v112 ring it replaces.
        ChargeDraw.ring(c, cx, cy, r, 8f, battLevel, 1f, 180, 64, boltHalfH = 50f)
        txt.typeface = Typeface.DEFAULT; txt.textAlign = Paint.Align.CENTER; txt.textSize = 24f; txt.color = Color.WHITE; txt.alpha = 150
        c.drawText("$battLevel% • Charging", cx, cy + 125f, txt)
    }

    /** Neon green runner: a bright head with a fading trail laps the screen edges
     *  twice (3.6s), then stops. Drawn in design space along the rounded border. */
    private fun drawRunner(c: Canvas) {
        if (runPath == null) {
            runPath = android.graphics.Path().apply {
                addRoundRect(RectF(6f, 6f, 714f, 1594f), 60f, 60f, android.graphics.Path.Direction.CW)
            }
            runMeasure = android.graphics.PathMeasure(runPath, false)
        }
        val pm = runMeasure ?: return
        val total = pm.length
        if (total <= 0f) return
        val head = (runT * 2f * total) % total
        val trail = total * 0.38f
        val segs = 64
        val pos = FloatArray(2); val tan = FloatArray(2)
        // Halo pass, then bright core pass.
        for (pass in 0..1) {
            var px = 0f; var py = 0f; var first = true
            for (k in segs downTo 0) {
                val d = ((head - trail * k / segs) % total + total) % total
                pm.getPosTan(d, pos, tan)
                if (!first) {
                    val f = 1f - k.toFloat() / segs   // 0 tail -> 1 head
                    if (pass == 0) {
                        stroke.strokeWidth = 11f * (0.35f + 0.65f * f)
                        stroke.color = Color.rgb(120, 255, 170)
                        stroke.alpha = (120 * f * f).toInt().coerceIn(0, 130)
                    } else {
                        stroke.strokeWidth = 5f * (0.4f + 0.6f * f)
                        stroke.color = Color.rgb(175, 255, 210)
                        stroke.alpha = (50 + 205 * f * f).toInt().coerceIn(0, 255)
                    }
                    stroke.strokeCap = Paint.Cap.ROUND
                    c.drawLine(px, py, pos[0], pos[1], stroke)
                }
                px = pos[0]; py = pos[1]; first = false
            }
        }
        pm.getPosTan(head, pos, tan)
        fill.color = Color.rgb(225, 255, 238); fill.alpha = 255
        c.drawCircle(pos[0], pos[1], 7f, fill)
    }
}
