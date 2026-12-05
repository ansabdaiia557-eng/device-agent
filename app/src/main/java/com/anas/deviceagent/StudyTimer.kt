package com.anas.deviceagent

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.TextPaint
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Study timer state, shared by the lock-screen circle, the Always-On screen and
 * the settings. Everything lives in prefs, so any surface can read the truth and
 * nothing here schedules work: no alarm, no wakeup, no service.
 *
 * A session is stored as an end timestamp (epoch ms). It is "running" while
 * now < end, "done" after that until the circle is tapped, and gone after that.
 */
object StudyTimer {
    private const val P = "prefs"
    private const val K_END = "study_end"        // epoch ms the session ends, 0 = none
    private const val K_DUR = "study_dur"        // chosen duration for the next session
    private const val K_SESS = "study_sess_dur"  // duration the current session started with
    private const val K_LOCK = "study_lock"      // the capsule shows on the lock screen
    private const val K_AOD = "study_aod"        // the timer shows on the Always-On screen
    private const val K_CLEARED = "study_cleared"
    private const val K_PAUSED = "study_paused"
    private const val K_REMAIN = "study_remain"  // frozen remaining time while paused
    private const val K_ALERT = "study_alert"    // vibrate + notify when a session ends

    /**
     * One session, read from prefs. [running] and [done] are exclusive; [paused]
     * is a frozen session that is neither. The clock is derived from the stored
     * end-time, so nothing has to tick to keep it correct.
     */
    class Session(
        val running: Boolean,
        val done: Boolean,
        val paused: Boolean,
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
    private val lock = Any()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }
    private fun notifyChanged() { for (l in listeners) try { l() } catch (e: Throwable) {} }

    fun duration(c: Context) = p(c).getInt(K_DUR, 25)
    fun setDuration(c: Context, minutes: Int) { p(c).edit().putInt(K_DUR, minutes).apply() }
    fun onLock(c: Context) = p(c).getBoolean(K_LOCK, true)
    fun onAod(c: Context) = p(c).getBoolean(K_AOD, true)
    fun setOnLock(c: Context, on: Boolean) { p(c).edit().putBoolean(K_LOCK, on).apply() }
    fun setOnAod(c: Context, on: Boolean) { p(c).edit().putBoolean(K_AOD, on).apply() }
    fun alert(c: Context) = p(c).getBoolean(K_ALERT, true)
    fun setAlert(c: Context, on: Boolean) { p(c).edit().putBoolean(K_ALERT, on).apply() }

    fun start(c: Context, minutes: Int) {
        synchronized(lock) {
            val end = System.currentTimeMillis() + minutes * 60_000L
            p(c).edit()
                .putInt(K_DUR, minutes)
                .putInt(K_SESS, minutes)
                .putLong(K_END, end)
                .putBoolean(K_CLEARED, false)
                .putBoolean(K_PAUSED, false)
                .putLong(K_REMAIN, 0L)
                .apply()
            armAlarm(c, end)
        }
        notifyChanged()
    }

    /** Freeze the countdown. The alarm goes; nothing ticks while paused. */
    fun pause(c: Context) {
        synchronized(lock) {
            val s = session(c) ?: return
            if (!s.running) return
            if (s.remainingMs <= 0L) { onTimeReachedLocked(c); return }
            p(c).edit().putBoolean(K_PAUSED, true).putLong(K_REMAIN, s.remainingMs).apply()
            cancelAlarm(c)
        }
        notifyChanged()
    }

    /** Resume from the frozen remaining time; a fresh end-time is stored. */
    fun resume(c: Context) {
        synchronized(lock) {
            val s = session(c) ?: return
            if (!s.paused) return
            val end = System.currentTimeMillis() + s.remainingMs.coerceAtLeast(60_000L)
            p(c).edit().putBoolean(K_PAUSED, false).putLong(K_END, end).putLong(K_REMAIN, 0L).apply()
            armAlarm(c, end)
        }
        notifyChanged()
    }

    /** Cancel a running or paused session, or clear a finished one. */
    fun cancel(c: Context) {
        synchronized(lock) {
            p(c).edit().putLong(K_END, 0L).putBoolean(K_CLEARED, false)
                .putBoolean(K_PAUSED, false).putLong(K_REMAIN, 0L).apply()
            cancelAlarm(c)
            cancelNotification(c)
        }
        notifyChanged()
    }

    /** The user tapped the finished capsule. */
    fun dismissDone(c: Context) {
        synchronized(lock) {
            p(c).edit().putLong(K_END, 0L).putBoolean(K_CLEARED, true)
                .putBoolean(K_PAUSED, false).putLong(K_REMAIN, 0L).apply()
            cancelNotification(c)
        }
        notifyChanged()
    }

    fun session(c: Context, now: Long = System.currentTimeMillis()): Session? {
        val pr = p(c)
        val end = pr.getLong(K_END, 0L)
        if (end <= 0L) return null
        val minutes = pr.getInt(K_SESS, pr.getInt(K_DUR, 25))
        val total = minutes * 60_000L
        val paused = pr.getBoolean(K_PAUSED, false)
        if (paused) {
            val remain = pr.getLong(K_REMAIN, 0L).coerceIn(0L, total)
            return Session(running = false, done = false, paused = true, remainingMs = remain, totalMs = total, minutes = minutes)
        }
        return if (now >= end) {
            if (pr.getBoolean(K_CLEARED, false)) null
            else Session(running = false, done = true, paused = false, remainingMs = 0L, totalMs = total, minutes = minutes)
        } else {
            Session(running = true, done = false, paused = false, remainingMs = end - now, totalMs = total, minutes = minutes)
        }
    }

    /**
     * The end-time was reached. Flips to done exactly once, and only alerts when
     * neither the lock screen nor the Always-On content is there to show it.
     */
    fun onTimeReached(c: Context) {
        synchronized(lock) { onTimeReachedLocked(c) }
    }

    private fun onTimeReachedLocked(c: Context) {
        val pr = p(c)
        val end = pr.getLong(K_END, 0L)
        if (end <= 0L) return
        if (pr.getBoolean(K_PAUSED, false) || pr.getBoolean(K_CLEARED, false)) return
        if (System.currentTimeMillis() < end - 1000L) return  // early alarm, ignore
        // "done" is derived from the stored end-time, so nothing is written here:
        // only the alert is owed, and only when no screen is showing the capsule.
        cancelAlarm(c)
        val seen = LockActivity.alive || (AodState.showing && !AodState.waiting)
        if (alert(c) && !seen) { vibrate(c); postNotification(c) }
        notifyChanged()
    }

    /** Boot: re-arm a live session. A finish that passed while the phone was off just shows done. */
    fun onBoot(c: Context) {
        val s = session(c) ?: return
        if (s.running) armAlarm(c, p(c).getLong(K_END, 0L))
    }

    /** Service (re)start: same recovery as boot, cheap and idempotent. */
    fun ensureArmed(c: Context) = onBoot(c)

    // ----------------------------------------------------------------- alarm

    private fun alarmPending(c: Context): PendingIntent = PendingIntent.getBroadcast(
        c, 4711, Intent(c, StudyTimerAlarmReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    /** Inexact allow-while-idle alarm: fires from deep sleep, no exact-alarm permission. */
    private fun armAlarm(c: Context, endMs: Long) {
        try {
            val am = c.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endMs, alarmPending(c))
        } catch (e: Throwable) {}
    }

    private fun cancelAlarm(c: Context) {
        try {
            (c.getSystemService(Context.ALARM_SERVICE) as? AlarmManager)?.cancel(alarmPending(c))
        } catch (e: Throwable) {}
    }

    private fun vibrate(c: Context) {
        try {
            val v = c.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            @Suppress("DEPRECATION")
            v.vibrate(VibrationEffect.createOneShot(250L, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (e: Throwable) {}
    }

    private fun postNotification(c: Context) {
        try {
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(NotificationChannel("study", "مؤقت المذاكرة", NotificationManager.IMPORTANCE_DEFAULT))
            }
            val open = PendingIntent.getActivity(
                c, 4712, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val minutes = session(c)?.minutes ?: duration(c)
            @Suppress("DEPRECATION")
            val n = Notification.Builder(c, "study")
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("خلصت جلسة المذاكرة")
                .setContentText("أنجزت جلسة $minutes دقيقة")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            nm.notify(4712, n)
        } catch (e: Throwable) {}
    }

    private fun cancelNotification(c: Context) {
        try { (c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(4712) } catch (e: Throwable) {}
    }
}

/** The finish alarm: flips the session to done and alerts when nobody is looking. */
class StudyTimerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent?) = StudyTimer.onTimeReached(c)
}

/**
 * The Always-On timer: flat, dim, minutes only, drawn by the once-a-minute tick
 * that screen already runs. It is untouched by the lock-screen circle work.
 */
object StudyDraw {
    /** Always-On capsule: compact, under the widget icons, above the charging ring. */
    val AOD_RECT = RectF(150f, 790f, 570f, 886f)

    private val GREEN = Color.rgb(52, 199, 89)
    private val back = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val glyphP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tickPath = Path()

    private val titleP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif", Typeface.BOLD); textAlign = Paint.Align.RIGHT }
    private val subP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif", Typeface.NORMAL); textAlign = Paint.Align.RIGHT }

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
