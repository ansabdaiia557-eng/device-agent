package com.anas.deviceagent

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.text.TextUtils
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.Interpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast

/** One thing the island can show. kind: 0 notification, 1 incoming call, 2 ongoing call, 3 timer. */
class IslandItem(val sbn: StatusBarNotification?, val kind: Int, val title: String, val text: String,
                 val big: Drawable?, val badge: Drawable?, val color: Int, val appName: String) {
    val key: String get() = sbn?.key ?: ""
    val n: Notification? get() = sbn?.notification
}

class IslandState(val title: String, val sub: String, val value: String?, val color: Int, val icon: Int)

/** Small vector-style icons drawn by hand (no assets, no fonts). */
class IslandIcon(c: Context, var kind: Int, var col: Int = Color.WHITE) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.color = col; p.style = Paint.Style.FILL
        when (kind) {
            0 -> { tri(cv, w * .55f, h * .5f, w * .95f, h * .2f, w * .95f, h * .8f); tri(cv, w * .2f, h * .5f, w * .6f, h * .2f, w * .6f, h * .8f); cv.drawRect(w * .05f, h * .2f, w * .14f, h * .8f, p) }
            1 -> tri(cv, w * .22f, h * .12f, w * .22f, h * .88f, w * .88f, h * .5f)
            2 -> { cv.drawRoundRect(w * .2f, h * .12f, w * .4f, h * .88f, 3f, 3f, p); cv.drawRoundRect(w * .6f, h * .12f, w * .8f, h * .88f, 3f, 3f, p) }
            3 -> { tri(cv, w * .45f, h * .5f, w * .05f, h * .2f, w * .05f, h * .8f); tri(cv, w * .8f, h * .5f, w * .4f, h * .2f, w * .4f, h * .8f); cv.drawRect(w * .86f, h * .2f, w * .95f, h * .8f, p) }
            4, 5 -> {
                cv.save(); cv.rotate(if (kind == 4) -45f else 135f, w / 2, h / 2)
                p.style = Paint.Style.STROKE; p.strokeWidth = w * .2f; p.strokeCap = Paint.Cap.ROUND
                cv.drawArc(w * .12f, h * .02f, w * .88f, h * .98f, 205f, 130f, false, p)
                p.style = Paint.Style.FILL
                cv.drawCircle(w * .17f, h * .62f, w * .13f, p); cv.drawCircle(w * .83f, h * .62f, w * .13f, p)
                cv.restore()
            }
            6 -> { tri(cv, w * .2f, h * .12f, w * .2f, h * .88f, w * .9f, h * .5f) }
            7 -> { val pa = Path(); pa.moveTo(w * .58f, 0f); pa.lineTo(w * .15f, h * .56f); pa.lineTo(w * .46f, h * .56f); pa.lineTo(w * .38f, h); pa.lineTo(w * .85f, h * .4f); pa.lineTo(w * .54f, h * .4f); pa.close(); cv.drawPath(pa, p) }
            9 -> { p.style = Paint.Style.STROKE; p.strokeWidth = w * .1f; cv.drawRoundRect(w * .1f, h * .25f, w * .82f, h * .75f, w * .12f, w * .12f, p); p.style = Paint.Style.FILL; cv.drawRoundRect(w * .84f, h * .42f, w * .94f, h * .58f, 3f, 3f, p); cv.drawRoundRect(w * .2f, h * .35f, w * .55f, h * .65f, w * .05f, w * .05f, p) }
            10 -> { p.style = Paint.Style.STROKE; p.strokeWidth = w * .1f; p.strokeCap = Paint.Cap.ROUND; cv.drawArc(w * .15f, h * .1f, w * .85f, h * .85f, 180f, 180f, false, p); p.style = Paint.Style.FILL; cv.drawRoundRect(w * .1f, h * .5f, w * .3f, h * .88f, w * .08f, w * .08f, p); cv.drawRoundRect(w * .7f, h * .5f, w * .9f, h * .88f, w * .08f, w * .08f, p) }
            11 -> { p.style = Paint.Style.STROKE; p.strokeWidth = w * .1f; p.strokeCap = Paint.Cap.ROUND; val b = Path(); b.moveTo(w * .22f, h * .72f); b.lineTo(w * .78f, h * .72f); b.lineTo(w * .7f, h * .6f); b.lineTo(w * .7f, h * .42f); b.quadTo(w * .5f, h * .08f, w * .3f, h * .42f); b.lineTo(w * .3f, h * .6f); b.close(); cv.drawPath(b, p); cv.drawLine(w * .12f, h * .12f, w * .88f, h * .92f, p) }
            12 -> { p.style = Paint.Style.STROKE; p.strokeWidth = w * .1f; p.strokeCap = Paint.Cap.ROUND; cv.drawRoundRect(w * .3f, h * .15f, w * .7f, h * .85f, w * .1f, w * .1f, p); cv.drawLine(w * .12f, h * .3f, w * .12f, h * .7f, p); cv.drawLine(w * .88f, h * .3f, w * .88f, h * .7f, p) }
            13 -> { p.style = Paint.Style.STROKE; p.strokeWidth = w * .13f; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND; val c = Path(); c.moveTo(w * .22f, h * .52f); c.lineTo(w * .42f, h * .72f); c.lineTo(w * .8f, h * .3f); cv.drawPath(c, p) }
            8 -> { p.style = Paint.Style.STROKE; p.strokeWidth = w * .12f; p.strokeCap = Paint.Cap.ROUND; cv.drawCircle(w * .5f, h * .56f, w * .34f, p); cv.drawLine(w * .5f, h * .56f, w * .5f, h * .36f, p); cv.drawLine(w * .4f, h * .1f, w * .6f, h * .1f, p) }
        }
    }
    private fun tri(cv: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
        val pa = Path(); pa.moveTo(x1, y1); pa.lineTo(x2, y2); pa.lineTo(x3, y3); pa.close(); cv.drawPath(pa, p)
    }
}

/** Four bars that bounce while it is attached and active. ~30 fps, only while visible. */
class IslandEq(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(120, 230, 140) }
    @Volatile var active = true
    private var last = 0L
    private val sp = floatArrayOf(5.1f, 7.3f, 4.2f, 6.1f)
    private val ph = floatArrayOf(0f, 1.7f, 3.1f, 4.6f)
    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val t = SystemClock.uptimeMillis() / 1000f
        val bw = w / 7f
        for (i in 0 until 4) {
            val a = if (active) 0.25f + 0.75f * (0.5f + 0.5f * Math.sin((t * sp[i] + ph[i]).toDouble()).toFloat()) else 0.3f
            val bh = h * a
            val x = i * bw * 2f
            cv.drawRoundRect(x, (h - bh) / 2, x + bw, (h + bh) / 2, bw / 2, bw / 2, p)
        }
        if (active && isAttachedToWindow) {
            val now = SystemClock.uptimeMillis()
            postDelayed({ invalidate() }, Math.max(1L, 33L - (now - last).coerceAtMost(33L)))
            last = now
        }
    }
}

/** Thin progress bar you can tap or drag. */
class IslandSeek(c: Context, val onSeek: (Float) -> Unit) : View(c) {
    var frac = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(cv: Canvas) {
        val h = height.toFloat(); val w = width.toFloat(); val y = h / 2; val t = h * .22f
        p.color = Color.rgb(70, 70, 74); cv.drawRoundRect(0f, y - t, w, y + t, t, t, p)
        p.color = Color.WHITE; cv.drawRoundRect(0f, y - t, w * frac.coerceIn(0f, 1f), y + t, t, t, p)
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        if (e.action == MotionEvent.ACTION_UP) onSeek((e.x / width).coerceIn(0f, 1f))
        if (e.action == MotionEvent.ACTION_MOVE || e.action == MotionEvent.ACTION_DOWN) { frac = (e.x / width).coerceIn(0f, 1f); invalidate() }
        return true
    }
}

/** Damped spring curve on 0..1 (same idea as the open-source islands: real spring physics, not a canned overshoot). */
class IslandSpring(private val zeta: Float) : android.animation.TimeInterpolator {
    private val sett = 5.0
    override fun getInterpolation(t: Float): Float {
        val x = t.toDouble()
        if (zeta >= 0.999f) return (1.0 - Math.exp(-sett * x) * (1.0 + sett * x)).toFloat()
        val w = sett / zeta; val wd = w * Math.sqrt(1.0 - zeta * zeta)
        return (1.0 - Math.exp(-sett * x) * (Math.cos(wd * x) + (zeta / Math.sqrt(1.0 - zeta * zeta)) * Math.sin(wd * x))).toFloat()
    }
}

/** Ring (unread) or static arc (music) around the camera hole. */
class IslandRingView(c: Context, private val col: Int, private val arc: Boolean, private val hh: Float) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = col }
    override fun onDraw(cv: Canvas) {
        val w = hh * 0.09f; p.strokeWidth = w
        val cx = width / 2f; val cy = height / 2f
        val r = Math.min(width, height) / 2f - hh * 0.14f
        val rc = RectF(cx - r, cy - r, cx + r, cy + r)
        if (arc) cv.drawArc(rc, 210f, 290f, false, p) else cv.drawCircle(cx, cy, r, p)
    }
}

/** Draws the black rounded shape itself and clips its children to it. The window and the content are laid out ONCE;
 *  the animation only moves this rectangle and repaints (no measure/layout per frame). */
class IslandBox(c: Context) : FrameLayout(c) {
    val shape = RectF(); var rad = 0f; var strokeW = 0f; var strokeCol = 0
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()
    override fun dispatchDraw(cv: Canvas) {
        if (shape.width() < 1f || shape.height() < 1f) return
        val r = Math.min(rad, Math.min(shape.width(), shape.height()) / 2f)
        path.rewind(); path.addRoundRect(shape, r, r, Path.Direction.CW)
        cv.drawPath(path, fill)
        cv.save(); cv.clipPath(path); super.dispatchDraw(cv); cv.restore()
        if (strokeW > 0f) { line.strokeWidth = strokeW; line.color = strokeCol; val i = strokeW / 2f; val ps = Path(); ps.addRoundRect(RectF(shape.left + i, shape.top + i, shape.right - i, shape.bottom - i), r, r, Path.Direction.CW); cv.drawPath(ps, line) }
    }
}

/** The Dynamic Island: a black pill around the punch hole, drawn in a small overlay window that exists only while there is something to show. */
class IslandHost(private val svc: MediaListener) {
    private val ctx: Context = svc
    private val h = Handler(Looper.getMainLooper())
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val dm = ctx.resources.displayMetrics
    private val W = Math.min(dm.widthPixels, dm.heightPixels)
    private val s = W / 1080f
    private val pr = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)
    private val cairoM: Typeface = tf("island_cairo_m.ttf", false)
    private val cairoB: Typeface = tf("island_cairo_b.ttf", true)
    private fun tf(n: String, bold: Boolean): Typeface = try { Typeface.createFromAsset(ctx.assets, n) } catch (e: Throwable) { if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT }

    // what is going on
    private var mode = 0           // 0 nothing, 1 compact pill, 2 banner, 3 card
    private var cardKind = 0       // 0 notification, 1 music, 2 call
    private var subject: IslandItem? = null
    private var callItem: IslandItem? = null
    private var timerItem: IslandItem? = null
    private var dotItem: IslandItem? = null
    private var stateItem: IslandState? = null
    private var armedAt = 0L
    private var lastRinger = -1
    private var lastStateAt = 0L
    private var audioCb: android.media.AudioDeviceCallback? = null
    private var music: MediaController? = null
    private var callStart = 0L
    private var lastSig = ""
    private val lastText = HashMap<String, String>()
    private val lastAtMap = HashMap<String, Long>()
    private var recentSig = ""
    private var recentAt = 0L
    private val ctrlCb = HashMap<MediaController, MediaController.Callback>()

    // window
    private var root: FrameLayout? = null
    private var box: FrameLayout? = null
    private var lp: WindowManager.LayoutParams? = null
    private var winL = 0; private var winT = 0
    private val cur = RectF(); private var curR = 0f
    private var anim: ValueAnimator? = null
    private var attached = false
    private var focusable = false
    private var timeTv: TextView? = null
    private var seekV: IslandSeek? = null
    private var posTv: TextView? = null
    private var playIc: IslandIcon? = null
    private var replyEt: EditText? = null

    private fun batteryPct(): Int {
        val b = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val l = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1; val sc = b?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        return if (l >= 0 && sc > 0) l * 100 / sc else 0
    }

    private val green = Color.rgb(60, 220, 130)
    private val amber = Color.rgb(255, 170, 50)
    private val redC = Color.rgb(235, 70, 60)

    private fun showState(st: IslandState) {
        if (!canShow()) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastStateAt < 1500) return
        if (mode == 3 || mode == 2) return                 // a card or a banner is already on screen
        lastStateAt = now
        stateItem = st; mode = 4; render()
        h.removeCallbacks(stateFold); h.postDelayed(stateFold, 3400)
    }
    private val stateFold = Runnable { if (mode == 4) { mode = 1; render() } }

    private val screenRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            when (i?.action) {
                Intent.ACTION_SCREEN_OFF -> { cancelAnim(); removeNow(); mode = 0 }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> h.postDelayed({ if (mode == 0 && compactKind() != 0) { mode = 1 }; render() }, 400)
                Intent.ACTION_POWER_CONNECTED -> showState(IslandState("الشحن شغال", "الشاحن متوصل", batteryPct().toString() + "%", green, 7))
                Intent.ACTION_POWER_DISCONNECTED -> showState(IslandState("الشاحن اتفصل", "البطارية", batteryPct().toString() + "%", amber, 9))
                Intent.ACTION_BATTERY_LOW -> showState(IslandState("البطارية ضعيفة", "وصّل الشاحن", batteryPct().toString() + "%", redC, 9))
                android.media.AudioManager.RINGER_MODE_CHANGED_ACTION -> {
                    if (SystemClock.elapsedRealtime() - armedAt < 2000) { lastRinger = (ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager).ringerMode; return }
                    val m = (ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager).ringerMode
                    if (m == lastRinger) return
                    lastRinger = m
                    when (m) {
                        android.media.AudioManager.RINGER_MODE_SILENT -> showState(IslandState("صامت", "الرنين مقفول", null, amber, 11))
                        android.media.AudioManager.RINGER_MODE_VIBRATE -> showState(IslandState("اهتزاز", "الرنين بالاهتزاز", null, amber, 12))
                        else -> showState(IslandState("الرنين شغال", "الصوت مفتوح", null, green, 11))
                    }
                }
            }
        }
    }
    private val sessCb = MediaSessionManager.OnActiveSessionsChangedListener { list -> h.post { hookSessions(list ?: emptyList()) } }

    fun start() {
        try {
            val f = IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED); addAction(Intent.ACTION_BATTERY_LOW); addAction(android.media.AudioManager.RINGER_MODE_CHANGED_ACTION) }
            ctx.registerReceiver(screenRx, f)
        } catch (e: Throwable) {}
        armedAt = SystemClock.elapsedRealtime()
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            lastRinger = am.ringerMode
            val cb = object : android.media.AudioDeviceCallback() {
                override fun onAudioDevicesAdded(added: Array<android.media.AudioDeviceInfo>?) {
                    if (SystemClock.elapsedRealtime() - armedAt < 2500) return
                    val d = added?.firstOrNull { it.isSink && (it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET || (Build.VERSION.SDK_INT >= 31 && it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET)) } ?: return
                    val nm = d.productName?.toString().orEmpty().ifBlank { "سماعة" }
                    showState(IslandState("اتوصلت", nm, null, Color.rgb(80, 150, 255), 10))
                }
            }
            am.registerAudioDeviceCallback(cb, h); audioCb = cb
        } catch (e: Throwable) {}
        try {
            val msm = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            val cn = ComponentName(ctx, MediaListener::class.java)
            msm.addOnActiveSessionsChangedListener(sessCb, cn)
            hookSessions(msm.getActiveSessions(cn))
        } catch (e: Throwable) {}
        try {
            for (sbn in svc.activeNotifications ?: emptyArray()) {
                val it = build(sbn) ?: continue
                if (it.kind == 2 || it.kind == 1) { callItem = it; if (it.kind == 2) callStart = startOf(it) }
                if (it.kind == 3) timerItem = it
            }
        } catch (e: Throwable) {}
        if (compactKind() != 0) { mode = 1; render() }
    }

    fun stop() {
        cancelAnim(); removeNow(); mode = 0
        try { ctx.unregisterReceiver(screenRx) } catch (e: Throwable) {}
        try { audioCb?.let { (ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager).unregisterAudioDeviceCallback(it) } } catch (e: Throwable) {}
        try { (ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager).removeOnActiveSessionsChangedListener(sessCb) } catch (e: Throwable) {}
        for ((c, cb) in ctrlCb) try { c.unregisterCallback(cb) } catch (e: Throwable) {}
        ctrlCb.clear()
    }

    fun enabled(): Boolean = pr.getBoolean("island_on", true)

    // ---------------------------------------------------------------- events
    private fun hookSessions(list: List<MediaController>) {
        for ((c, cb) in ctrlCb.toList()) if (list.none { it.sessionToken == c.sessionToken }) { try { c.unregisterCallback(cb) } catch (e: Throwable) {}; ctrlCb.remove(c) }
        for (c in list) if (ctrlCb.keys.none { it.sessionToken == c.sessionToken }) {
            val cb = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) { h.post { musicChanged() } }
                override fun onMetadataChanged(metadata: MediaMetadata?) { h.post { if (mode == 3 && cardKind == 1) render() } }
            }
            try { c.registerCallback(cb, h); ctrlCb[c] = cb } catch (e: Throwable) {}
        }
        musicChanged()
    }

    private fun pickMusic(): MediaController? {
        return try {
            val msm = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            val l = msm.getActiveSessions(ComponentName(ctx, MediaListener::class.java)).filter { MusicGate.songPkg(it.packageName) && it.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty().isNotBlank() }
            l.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: l.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PAUSED }
        } catch (e: Throwable) { null }
    }

    private fun musicPlaying() = music?.playbackState?.state == PlaybackState.STATE_PLAYING

    private fun musicChanged() {
        music = pickMusic()
        if (!enabled()) return
        if (mode == 3 && cardKind == 1) { if (music == null) { mode = 1; render() } else render(); return }
        if (mode == 0 && compactKind() != 0) { mode = 1; render() }
        else if (mode == 1) render()
    }

    fun posted(sbn: StatusBarNotification) {
        if (!enabled()) return
        val it = build(sbn) ?: return
        when (it.kind) {
            1, 2 -> {
                val wasIncoming = callItem?.kind == 1
                callItem = it
                if (it.kind == 2 && (wasIncoming || callStart == 0L)) callStart = startOf(it)
                if (it.kind == 1) { subject = it; mode = 2; render(); scheduleTick() }
                else { if (mode == 2 && subject?.kind == 1) { mode = 1 }; if (mode == 0) mode = 1; render(); scheduleTick() }
            }
            3 -> { timerItem = it; if (mode == 0) mode = 1; render(); scheduleTick() }
            else -> {
                val now = SystemClock.elapsedRealtime()
                val body = it.text.trim().removePrefix(it.title.trim() + ":").trim().lowercase()
                val sig = body
                if (lastText[it.key] == sig) return                       // same message re-posted (delivery / read state)
                val lastAt = lastAtMap[it.key] ?: 0L
                if (now - lastAt < 2500) { lastText[it.key] = sig; lastAtMap[it.key] = now; return }   // burst of re-posts of the same notification
                if (recentSig == sig && now - recentAt < 8000) { lastText[it.key] = sig; return }       // same text under another key (summary / duplicate)
                lastText[it.key] = sig; lastAtMap[it.key] = now; recentSig = sig; recentAt = now
                if (lastText.size > 80) { lastText.clear(); lastAtMap.clear() }
                if (mode == 2 && subject?.key == it.key && subject?.text == it.text) return
                dotItem = it
                if (callItem?.kind == 1) return
                if (mode == 3) { if (cardKind == 0 && subject?.key == it.key) { subject = it; render() }; return }
                subject = it; mode = 2; render()
                h.removeCallbacks(foldRun); h.postDelayed(foldRun, if (replyAction(it.n) != null) 8000 else 5500)
            }
        }
    }

    fun removed(sbn: StatusBarNotification) {
        if (callItem?.key == sbn.key) { callItem = null; callStart = 0L; if (mode == 3 && cardKind == 2) mode = 1; if (mode == 2 && subject?.kind == 1) mode = 1 }
        if (timerItem?.key == sbn.key) timerItem = null
        if (dotItem?.key == sbn.key) dotItem = null
        lastText.remove(sbn.key)
        if (mode == 3 && cardKind == 0 && subject?.key == sbn.key) mode = 1
        if (mode == 2 && subject?.key == sbn.key && subject?.kind == 0) mode = 1
        if (mode != 0) render()
    }

    private val foldRun = Runnable { if (mode == 2 && subject?.kind != 1 && !focusable) { mode = 1; render() } }

    private fun startOf(it: IslandItem): Long {
        val n = it.n ?: return SystemClock.elapsedRealtime()
        val w = n.`when`
        val chrono = n.extras?.getBoolean("android.showChronometer", false) == true
        return if (chrono && w > 0) SystemClock.elapsedRealtime() - (System.currentTimeMillis() - w) else SystemClock.elapsedRealtime()
    }

    // ------------------------------------------------------------ parsing
    private val answerRx = Regex("answer|accept|pick|reply with|إجابة|رد|قبول|اجابة", RegexOption.IGNORE_CASE)
    private val declineRx = Regex("decline|reject|dismiss|refuse|رفض", RegexOption.IGNORE_CASE)
    private val hangRx = Regex("hang|end call|end|disconnect|إنهاء|انهاء|قفل", RegexOption.IGNORE_CASE)

    private fun cs(b: android.os.Bundle?, k: String): String = try { b?.getCharSequence(k)?.toString().orEmpty().trim() } catch (e: Throwable) { "" }

    private fun build(sbn: StatusBarNotification): IslandItem? {
        try {
            if (sbn.packageName == ctx.packageName) return null
            val n = sbn.notification ?: return null
            val ex = n.extras ?: return null
            val isCall = n.category == Notification.CATEGORY_CALL
            val title = cs(ex, Notification.EXTRA_TITLE).ifBlank { cs(ex, Notification.EXTRA_CONVERSATION_TITLE) }
            val textBig = cs(ex, Notification.EXTRA_BIG_TEXT)
            val text = if (textBig.isNotBlank()) textBig else cs(ex, Notification.EXTRA_TEXT).ifBlank { cs(ex, Notification.EXTRA_SUB_TEXT) }
            val pkg = sbn.packageName.lowercase()
            val app = try { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(sbn.packageName, 0)).toString() } catch (e: Throwable) { sbn.packageName }
            val color = if (n.color != 0 && n.color != Notification.COLOR_DEFAULT) n.color or (0xFF shl 24) else Color.rgb(90, 110, 160)
            val big = try { n.getLargeIcon()?.loadDrawable(ctx) } catch (e: Throwable) { null }
            val badge = try { n.smallIcon?.loadDrawable(ctx) } catch (e: Throwable) { null }
            if (isCall) {
                val ctype = ex.getInt("android.callType", 0)
                val hasAnswer = hasActionOrIntent(n, "android.answerIntent", answerRx)
                val incoming = if (ctype != 0) ctype == 1 else hasAnswer
                return IslandItem(sbn, if (incoming) 1 else 2, title.ifBlank { app }, text, big, badge, color, app)
            }
            val chrono = ex.getBoolean("android.showChronometer", false)
            if (chrono && n.`when` > 0 && (pkg.contains("clock") || pkg.contains("alarm")) && n.category != Notification.CATEGORY_CALL)
                return IslandItem(sbn, 3, title.ifBlank { app }, text, big, badge, color, app)
            // everything else: only real, alerting, non-group-summary, non-service notifications
            if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return null
            if ((n.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0 || (n.flags and Notification.FLAG_ONGOING_EVENT) != 0) return null
            if (n.category == Notification.CATEGORY_TRANSPORT || ex.containsKey("android.mediaSession")) return null
            if (n.category == Notification.CATEGORY_PROGRESS || ex.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0) return null
            if (title.isBlank() && text.isBlank()) return null
            try {
                val rm = NotificationListenerService.RankingMap::class.java
                val r = NotificationListenerService.Ranking()
                if (svc.currentRanking.getRanking(sbn.key, r) && r.importance < 3) return null
            } catch (e: Throwable) {}
            return IslandItem(sbn, 0, title.ifBlank { app }, text, big, badge, color, app)
        } catch (e: Throwable) { return null }
    }

    @Suppress("DEPRECATION")
    private fun pi(n: Notification, key: String): PendingIntent? = try { n.extras?.getParcelable<PendingIntent>(key) } catch (e: Throwable) { null }

    private fun hasActionOrIntent(n: Notification, key: String, rx: Regex): Boolean = pi(n, key) != null || findAction(n, rx) != null
    private fun findAction(n: Notification, rx: Regex): Notification.Action? = n.actions?.firstOrNull { it.actionIntent != null && rx.containsMatchIn(it.title?.toString().orEmpty()) }
    private fun replyAction(n: Notification?): Notification.Action? = n?.actions?.firstOrNull { a -> a.actionIntent != null && a.remoteInputs?.any { it.allowFreeFormInput } == true }
    private fun markAction(n: Notification?): Notification.Action? = n?.actions?.firstOrNull { it.actionIntent != null && (it.semanticAction == Notification.Action.SEMANTIC_ACTION_MARK_AS_READ || Regex("mark as read|mark read|مقروء|قراءة", RegexOption.IGNORE_CASE).containsMatchIn(it.title?.toString().orEmpty())) }

    private fun fire(p: PendingIntent?, intent: Intent? = null): Boolean = try { if (p == null) false else { if (intent != null) p.send(ctx, 0, intent) else p.send(); true } } catch (e: Throwable) { false }

    // ------------------------------------------------------------ actions
    private fun doOpen(it: IslandItem?) {
        val n = it?.n
        val ok = fire(n?.contentIntent)
        if (ok && n != null && (n.flags and Notification.FLAG_AUTO_CANCEL) != 0) try { svc.cancelNotification(it.key) } catch (e: Throwable) {}
        if (it?.kind == 0) { if (dotItem?.key == it.key) dotItem = null }
        closeToCompact()
    }
    private fun doDismiss(it: IslandItem?) {
        if (it != null) try { svc.cancelNotification(it.key) } catch (e: Throwable) {}
        if (dotItem?.key == it?.key) dotItem = null
        closeToCompact()
    }
    private fun doMark(it: IslandItem?) {
        val a = markAction(it?.n)
        fire(a?.actionIntent)
        if (dotItem?.key == it?.key) dotItem = null
        closeToCompact()
    }
    private fun doReply(it: IslandItem?, text: String) {
        val a = replyAction(it?.n)
        if (a == null || text.isBlank()) return
        try {
            val ri = a.remoteInputs; val i = Intent(); val b = android.os.Bundle()
            for (r in ri) b.putCharSequence(r.resultKey, text)
            RemoteInput.addResultsToIntent(ri, i, b)
            a.actionIntent.send(ctx, 0, i)
            Toast.makeText(ctx, "اتبعتت", Toast.LENGTH_SHORT).show()
            if (dotItem?.key == it?.key) dotItem = null
            closeToCompact()
        } catch (e: Throwable) { Toast.makeText(ctx, "الرد فشل", Toast.LENGTH_SHORT).show() }
    }
    private fun doAnswer(it: IslandItem?) { val n = it?.n ?: return; val p = pi(n, "android.answerIntent") ?: findAction(n, answerRx)?.actionIntent; if (!fire(p)) doOpen(it) }
    private fun doDecline(it: IslandItem?) { val n = it?.n ?: return; val p = pi(n, "android.declineIntent") ?: findAction(n, declineRx)?.actionIntent; if (!fire(p)) doOpen(it) else { callItem = null; closeToCompact() } }
    private fun doHang(it: IslandItem?) { val n = it?.n ?: return; val p = pi(n, "android.hangUpIntent") ?: findAction(n, hangRx)?.actionIntent; if (!fire(p)) doOpen(it) }

    private fun closeToCompact() { hideKeyboard(); mode = 1; render() }

    // ------------------------------------------------------------- compact
    /** 0 none, 1 call, 2 timer, 3 charging, 4 music, 5 unread dot */
    private fun compactKind(): Int {
        if (callItem != null) return 1
        if (timerItem != null) return 2
        if (musicPlaying()) return 4
        if (dotItem != null) return 5
        return 0
    }

    private fun canShow(): Boolean {
        if (!enabled()) return false
        try { if (!android.provider.Settings.canDrawOverlays(ctx)) return false } catch (e: Throwable) { return false }
        try { if (!(ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive) return false } catch (e: Throwable) {}
        if (NotifState.locked(ctx)) return false
        try { val d = (ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY); if (d != null && d.rotation != 0) return false } catch (e: Throwable) {}
        return true
    }

    private fun hole(): RectF {
        val calR = pr.getInt("cam_r", 0)
        val r: RectF
        if (calR > 0) {
            val cx = pr.getInt("cam_cx", 0).toFloat(); val cy = pr.getInt("cam_cy", 0).toFloat()
            r = RectF(cx - calR, cy - calR, cx + calR, cy + calR)
        } else {
            var b: RectF? = null
            if (Build.VERSION.SDK_INT >= 30) try {
                val d = (ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)
                val c = d?.cutout?.boundingRects?.firstOrNull { it.top < 320 }
                if (c != null) b = RectF(c)
            } catch (e: Throwable) {}
            // realme reports a box about as tall as the status bar, twice the real hole: keep its centre, shrink to ~55%
            val cx = (b?.centerX() ?: (99f * s)) + 20f * s; val cy = (b?.centerY() ?: (54f * s)) + 15f * s   // measured from a photo: island sat ~20 px left and ~15 px above the lens
            val dia = if (b != null) Math.min(b.width(), b.height()) * 0.55f else 58f * s
            r = RectF(cx - dia / 2, cy - dia / 2, cx + dia / 2, cy + dia / 2)
        }
        val dx = pr.getInt("island_dx", 0).toFloat(); val dy = pr.getInt("island_dy", 0).toFloat()
        r.offset(dx, dy)
        return r
    }
    /** One-time calibration: drag the green ring onto the camera hole, size it with + and -, save. */
    fun calibrate() {
        h.post {
            try {
                val hr = hole(); var cx = hr.centerX(); var cy = hr.centerY(); var rad = hr.width() / 2f
                val v = object : FrameLayout(ctx) {
                    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f * s; color = Color.rgb(60, 255, 120) }
                    val bgp = Paint().apply { color = Color.argb(235, 0, 0, 0) }
                    var lx = 0f; var ly = 0f
                    override fun dispatchDraw(cv: Canvas) { cv.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgp); cv.drawCircle(cx, cy, rad, p); super.dispatchDraw(cv) }
                    override fun onTouchEvent(e: MotionEvent): Boolean {
                        when (e.action) { MotionEvent.ACTION_DOWN -> { lx = e.x; ly = e.y }
                            MotionEvent.ACTION_MOVE -> { cx += e.x - lx; cy += e.y - ly; lx = e.x; ly = e.y; invalidate() } }
                        return true
                    }
                }
                v.setWillNotDraw(false)
                fun btn(t: String, x: Float, y: Float, w: Float, act: () -> Unit) {
                    val b = android.widget.Button(ctx).apply { text = t; setOnClickListener { act() }; isAllCaps = false }
                    v.addView(b, FrameLayout.LayoutParams((w * s).toInt(), (120 * s).toInt()).apply { leftMargin = (x * s).toInt(); topMargin = (y * s).toInt() })
                }
                val lpp = WindowManager.LayoutParams(-1, (620 * s).toInt(), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
                lpp.gravity = Gravity.TOP or Gravity.START
                if (Build.VERSION.SDK_INT >= 30) lpp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                lpp.title = "IslandCalib"
                btn("−", 40f, 330f, 220f) { rad = Math.max(6f * s, rad - 1.5f * s); v.invalidate() }
                btn("+", 300f, 330f, 220f) { rad += 1.5f * s; v.invalidate() }
                btn("حفظ", 560f, 330f, 220f) { pr.edit().putInt("cam_cx", cx.toInt()).putInt("cam_cy", cy.toInt()).putInt("cam_r", rad.toInt()).putInt("island_dx", 0).putInt("island_dy", 0).apply(); try { wm.removeView(v) } catch (e: Throwable) {}; demo() }
                btn("إلغاء", 820f, 330f, 220f) { try { wm.removeView(v) } catch (e: Throwable) {} }
                btn("رجوع للتلقائي", 40f, 470f, 500f) { pr.edit().remove("cam_r").apply(); try { wm.removeView(v) } catch (e: Throwable) {}; demo() }
                wm.addView(v, lpp)
            } catch (e: Throwable) {}
        }
    }

    private fun sc() = pr.getInt("island_sc", 100) / 100f

    private fun textW(t: String, size: Float, bold: Boolean): Float { val p = Paint(Paint.ANTI_ALIAS_FLAG); p.typeface = if (bold) cairoB else cairoM; p.textSize = size; return p.measureText(t) }

    private fun fmt(ms: Long): String { val t = Math.max(0L, ms) / 1000; val hh = t / 3600; val m = (t % 3600) / 60; val ss = t % 60; return if (hh > 0) String.format("%d:%02d:%02d", hh, m, ss) else String.format("%02d:%02d", m, ss) }

    private fun callText(): String = if (callItem?.kind == 1) "..." else fmt(SystemClock.elapsedRealtime() - callStart)
    private fun timerText(): String {
        val n = timerItem?.n ?: return ""
        val down = n.extras?.getBoolean("android.chronometerCountDown", false) == true
        val d = if (down) n.`when` - System.currentTimeMillis() else System.currentTimeMillis() - n.`when`
        return fmt(d)
    }

    private fun compactRect(kind: Int): RectF {
        val ho = hole(); val hh = ho.height(); val k = sc()
        if (kind == 4 || kind == 5) { val rad = hh / 2 + hh * 0.38f * k; return RectF(ho.centerX() - rad, ho.centerY() - rad, ho.centerX() + rad, ho.centerY() + rad) }
        val padV = hh * 0.34f * k; val padL = hh * 0.55f * k; val padR = hh * 0.5f * k
        var extra = 0f
        val ts = hh * 0.6f
        when (kind) {
            1 -> extra = hh * 0.95f * k + textW(callText(), ts, true) * k
            2 -> extra = hh * 0.95f * k + textW(timerText(), ts, true) * k
            4 -> extra = hh * 0.95f * k
            5 -> extra = hh * 0.7f * k
        }
        return RectF(ho.left - padL, ho.top - padV, ho.right + padR + extra, ho.bottom + padV)
    }

    private fun compactContent(kind: Int, r: RectF): View {
        val ho = hole(); val hh = ho.height(); val k = sc()
        val f = FrameLayout(ctx)
        val rowL = (ho.right + hh * 0.22f * k - r.left).toInt()
        val ic = (hh * 0.62f * k).toInt()
        fun add(v: View, w: Int, hgt: Int, x: Int) { f.addView(v, FrameLayout.LayoutParams(w, hgt).apply { leftMargin = x; gravity = Gravity.CENTER_VERTICAL or Gravity.START }) }
        fun label(t: String, x: Int): TextView = TextView(ctx).apply { text = t; setTextColor(Color.WHITE); typeface = cairoB; setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, hh * 0.6f * k); includeFontPadding = false; gravity = Gravity.CENTER_VERTICAL; setSingleLine() }
        when (kind) {
            1 -> { add(IslandIcon(ctx, 4, Color.rgb(60, 220, 110)), ic, ic, rowL); val t = label(callText(), 0); timeTv = t; f.addView(t, FrameLayout.LayoutParams(-2, -2).apply { leftMargin = rowL + ic + (hh * 0.18f).toInt(); gravity = Gravity.CENTER_VERTICAL or Gravity.START }) }
            2 -> { add(IslandIcon(ctx, 8, Color.rgb(255, 190, 70)), ic, ic, rowL); val t = label(timerText(), 0); timeTv = t; f.addView(t, FrameLayout.LayoutParams(-2, -2).apply { leftMargin = rowL + ic + (hh * 0.18f).toInt(); gravity = Gravity.CENTER_VERTICAL or Gravity.START }) }
            4 -> f.addView(IslandRingView(ctx, Color.rgb(60, 220, 110), true, hh), FrameLayout.LayoutParams(-1, -1))
            5 -> f.addView(IslandRingView(ctx, dotItem?.color ?: Color.rgb(37, 211, 102), false, hh), FrameLayout.LayoutParams(-1, -1))
        }
        return f
    }

    // -------------------------------------------------------------- banner/card
    private fun notifH(it: IslandItem?): Float = if (replyAction(it?.n) != null) 358f else 272f
    private fun bannerRect(it: IslandItem): RectF {
        val ho = hole(); val top = ho.bottom + ho.height() * 0.34f * sc() + 12f * s
        val hgt = (if (it.kind == 1) 176f else notifH(it)) * s
        return RectF(20f * s, top, 1060f * s, top + hgt)
    }
    private fun stateRect(): RectF {
        val ho = hole(); val top = ho.bottom + ho.height() * 0.34f * sc() + 12f * s
        return RectF(90f * s, top, 990f * s, top + 150f * s)
    }
    private fun cardRect(): RectF {
        val ho = hole(); val top = ho.bottom + ho.height() * 0.34f * sc() + 12f * s
        val hgt = when (cardKind) {
            1 -> 380f
            2 -> 270f
            else -> notifH(subject) + 40f
        } * s
        return RectF(20f * s, top, 1060f * s, top + hgt)
    }

    private fun P(x: Float, y: Float, w: Float, hh: Float) = FrameLayout.LayoutParams((w * s).toInt(), (hh * s).toInt()).apply { leftMargin = (x * s).toInt(); topMargin = (y * s).toInt() }
    private fun T(t: String, px: Float, bold: Boolean, col: Int, lines: Int = 1): TextView = TextView(ctx).apply {
        text = t; setTextColor(col); typeface = if (bold) cairoB else cairoM; setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px * s)
        includeFontPadding = false; maxLines = lines; ellipsize = TextUtils.TruncateAt.END
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG; textAlignment = View.TEXT_ALIGNMENT_TEXT_START
        setLineSpacing(0f, 1.05f)
    }
    private fun circle(c: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c) }
    private fun roundBg(c: Int, r: Float) = GradientDrawable().apply { cornerRadius = r * s; setColor(c) }

    private fun avatar(it: IslandItem, size: Float, square: Boolean = false): FrameLayout {
        val f = FrameLayout(ctx)
        val d = it.big
        if (d != null) {
            val iv = ImageView(ctx).apply { setImageDrawable(d); scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true; outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { if (square) o.setRoundRect(0, 0, v.width, v.height, v.width * 0.29f) else o.setOval(0, 0, v.width, v.height) } } }
            f.addView(iv, FrameLayout.LayoutParams((size * s).toInt(), (size * s).toInt()))
        } else {
            val tv = T(it.title.trim().take(1).uppercase().ifBlank { "•" }, size * 0.46f, true, Color.WHITE).apply { background = if (square) roundBg(it.color, size * 0.29f) else circle(it.color); gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_GRAVITY }
            f.addView(tv, FrameLayout.LayoutParams((size * s).toInt(), (size * s).toInt()))
            if (it.badge != null) {
                val bs = size * 0.42f
                val b = ImageView(ctx).apply { setImageDrawable(it.badge); setColorFilter(Color.WHITE); setPadding((bs * 0.2f * s).toInt(), (bs * 0.2f * s).toInt(), (bs * 0.2f * s).toInt(), (bs * 0.2f * s).toInt()); background = circle(it.color) }
                f.addView(b, FrameLayout.LayoutParams((bs * s).toInt(), (bs * s).toInt(), Gravity.BOTTOM or Gravity.END))
            }
            return f
        }
        if (it.badge != null) {
            val bs = size * 0.42f
            val b = ImageView(ctx).apply { setImageDrawable(it.badge); setColorFilter(Color.WHITE); setPadding((bs * 0.2f * s).toInt(), (bs * 0.2f * s).toInt(), (bs * 0.2f * s).toInt(), (bs * 0.2f * s).toInt()); background = circle(it.color) }
            f.addView(b, FrameLayout.LayoutParams((bs * s).toInt(), (bs * s).toInt(), Gravity.BOTTOM or Gravity.END))
        }
        return f
    }

    private fun btn(f: FrameLayout, label: String, x: Float, y: Float, w: Float, hgt: Float, bgc: Int, tc: Int, onClick: () -> Unit) {
        val t = T(label, 30f, true, tc).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_GRAVITY; background = roundBg(bgc, hgt / 2); isClickable = true; setOnClickListener { onClick() } }
        f.addView(t, P(x, y, w, hgt))
    }
    private fun roundIcon(f: FrameLayout, kind: Int, x: Float, y: Float, d: Float, bgc: Int, onClick: () -> Unit) {
        val c = FrameLayout(ctx).apply { background = circle(bgc); isClickable = true; setOnClickListener { onClick() } }
        val ic = IslandIcon(ctx, kind)
        c.addView(ic, FrameLayout.LayoutParams((d * 0.5f * s).toInt(), (d * 0.5f * s).toInt(), Gravity.CENTER))
        f.addView(c, P(x, y, d, d))
    }

    private fun bannerContent(it: IslandItem): View {
        if (it.kind == 0) return notifCard(it, false)
        val f = FrameLayout(ctx)
        f.addView(avatar(it, 92f), P(30f, if (it.kind == 1) 42f else 29f, 92f, 92f))
        val rightRes = if (it.kind == 1) 230f else 130f
        f.addView(T(it.title, 37f, true, Color.WHITE), P(146f, if (it.kind == 1) 40f else 28f, 1040f - 146f - rightRes, 52f))
        if (it.kind == 1) {
            f.addView(T("مكالمة واردة", 30f, false, Color.rgb(190, 190, 195)), P(146f, 94f, 1040f - 146f - 230f, 44f))
            roundIcon(f, 5, 1040f - 218f, 46f, 84f, Color.rgb(235, 60, 55)) { doDecline(it) }
            roundIcon(f, 4, 1040f - 112f, 46f, 84f, Color.rgb(50, 200, 100)) { doAnswer(it) }
        } else {
            f.addView(T(it.text.ifBlank { it.appName }, 31f, false, Color.rgb(200, 200, 205)), P(146f, 82f, 1040f - 146f - 40f, 48f))
            f.addView(T(it.appName, 24f, false, Color.rgb(140, 140, 145)).apply { gravity = Gravity.END; textAlignment = View.TEXT_ALIGNMENT_GRAVITY }, P(1040f - 330f, 32f, 300f, 36f))
        }
        return f
    }

    private fun notifCard(it: IslandItem, diag: Boolean): View {
        val f = FrameLayout(ctx)
        f.addView(avatar(it, 106f, true), P(28f, 28f, 106f, 106f))
        f.addView(T(it.title, 40f, true, Color.WHITE), P(156f, 26f, 560f, 52f))
        f.addView(T(it.appName + " · الآن", 24f, false, Color.rgb(150, 150, 155)).apply { gravity = Gravity.END; textAlignment = View.TEXT_ALIGNMENT_GRAVITY }, P(700f, 34f, 312f, 36f))
        f.addView(T(it.text.ifBlank { it.appName }, 32f, false, Color.rgb(222, 222, 228), if (diag) 3 else 2), P(156f, 80f, 856f, if (diag) 96f else 84f))
        val ra = replyAction(it.n)
        var y = 176f
        if (ra != null) {
            val et = EditText(ctx).apply {
                hint = "اكتب رد..."; setHintTextColor(Color.rgb(135, 135, 140)); setTextColor(Color.WHITE); typeface = cairoM
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 30f * s); background = roundBg(Color.rgb(34, 34, 38), 33f)
                setPadding((30f * s).toInt(), 0, (86f * s).toInt(), 0); setSingleLine(); imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
                textDirection = View.TEXT_DIRECTION_FIRST_STRONG; textAlignment = View.TEXT_ALIGNMENT_TEXT_START
                setOnTouchListener { v, e -> if (e.action == MotionEvent.ACTION_DOWN) makeFocusable(v as EditText); false }
                setOnEditorActionListener { v, _, _ -> doReply(it, v.text.toString()); true }
            }
            replyEt = et
            f.addView(et, P(28f, y, 984f, 66f))
            roundIcon(f, 6, 950f, y + 5f, 56f, Color.rgb(50, 200, 100)) { doReply(it, et.text.toString()) }
            y += 88f
        }
        val hasMark = markAction(it.n) != null
        val n = if (hasMark) 3 else 2
        val bw = (984f - (n - 1) * 16f) / n
        var x = 28f
        if (hasMark) { btn(f, "تحديد كمقروء", x, y, bw, 62f, Color.rgb(34, 34, 38), Color.WHITE) { doMark(it) }; x += bw + 16f }
        btn(f, "فتح", x, y, bw, 62f, Color.rgb(34, 34, 38), Color.WHITE) { doOpen(it) }; x += bw + 16f
        btn(f, "مسح", x, y, bw, 62f, Color.rgb(34, 34, 38), Color.rgb(255, 110, 110)) { doDismiss(it) }
        if (diag && ra == null) {
            val acts = it.n?.actions?.joinToString(", ") { a -> a.title?.toString().orEmpty() + (if (a.remoteInputs?.isNotEmpty() == true) "(input)" else "") }.orEmpty()
            f.addView(T("مفيش رد سريع في إشعار التطبيق ده. الأزرار: " + acts.ifBlank { "لا شيء" }, 22f, false, Color.rgb(120, 120, 125), 2), P(28f, y + 70f, 984f, 60f))
        }
        return f
    }

    private fun stateContent(st: IslandState): View {
        val f = FrameLayout(ctx)
        val ring = FrameLayout(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(18, 18, 20)); setStroke((5 * s).toInt(), st.color) } }
        ring.addView(IslandIcon(ctx, st.icon, st.color), FrameLayout.LayoutParams((50 * s).toInt(), (50 * s).toInt(), Gravity.CENTER))
        f.addView(ring, P(28f, 26f, 98f, 98f))
        f.addView(T(st.title, 42f, true, Color.WHITE), P(150f, 24f, 480f, 58f))
        f.addView(T(st.sub, 30f, false, Color.rgb(200, 200, 205)), P(150f, 82f, 480f, 44f))
        if (st.value != null) f.addView(T(st.value, 46f, true, st.color).apply { gravity = Gravity.END; textAlignment = View.TEXT_ALIGNMENT_GRAVITY }, P(600f, 38f, 270f, 72f))
        else { val c = FrameLayout(ctx).apply { background = circle(st.color) }; c.addView(IslandIcon(ctx, 13, Color.BLACK), FrameLayout.LayoutParams((36 * s).toInt(), (36 * s).toInt(), Gravity.CENTER)); f.addView(c, P(796f, 40f, 70f, 70f)) }
        return f
    }

    private fun callCard(it: IslandItem): View {
        val f = FrameLayout(ctx)
        f.addView(avatar(it, 100f), P(30f, 28f, 100f, 100f))
        f.addView(T(it.title, 38f, true, Color.WHITE), P(154f, 30f, 800f, 54f))
        val t = T(callText(), 34f, false, Color.rgb(60, 220, 110)); timeTv = t
        f.addView(t, P(154f, 86f, 400f, 44f))
        btn(f, "إنهاء المكالمة", 30f, 160f, 980f, 76f, Color.rgb(235, 60, 55), Color.WHITE) { doHang(it) }
        return f
    }

    private fun musicCard(c: MediaController): View {
        val f = FrameLayout(ctx)
        val md = c.metadata
        val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: ""
        val bmp = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val art = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = roundBg(Color.rgb(40, 40, 44), 28f); clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, 28f * s) } }
            if (bmp != null) setImageBitmap(bmp) }
        f.addView(art, P(36f, 36f, 150f, 150f))
        f.addView(T(title, 38f, true, Color.WHITE), P(210f, 52f, 640f, 54f))
        f.addView(T(artist, 30f, false, Color.rgb(180, 180, 185)), P(210f, 108f, 640f, 44f))
        f.addView(IslandEq(ctx).apply { active = musicPlaying() }, P(900f, 66f, 90f, 70f))
        val sk = IslandSeek(ctx) { fr -> val d = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L; if (d > 0) try { c.transportControls.seekTo((fr * d).toLong()) } catch (e: Throwable) {} }
        seekV = sk; f.addView(sk, P(36f, 212f, 968f, 36f))
        val p0 = T(fmt(c.playbackState?.position ?: 0L), 24f, false, Color.rgb(150, 150, 155)); posTv = p0
        f.addView(p0, P(36f, 254f, 200f, 32f))
        f.addView(T(fmt(md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L), 24f, false, Color.rgb(150, 150, 155)).apply { gravity = Gravity.END; textAlignment = View.TEXT_ALIGNMENT_GRAVITY }, P(804f, 254f, 200f, 32f))
        fun ctl(kind: Int, x: Float, big: Boolean, act: () -> Unit): IslandIcon {
            val ic = IslandIcon(ctx, kind).apply { setOnClickListener { act(); h.postDelayed({ if (mode == 3 && cardKind == 1) render() }, 250) } }
            val sz = if (big) 76f else 62f
            f.addView(ic, P(x - sz / 2, 316f - sz / 2 + 12f, sz, sz)); return ic
        }
        ctl(0, 360f, false) { try { c.transportControls.skipToPrevious() } catch (e: Throwable) {} }
        playIc = ctl(if (musicPlaying()) 2 else 1, 520f, true) { try { if (musicPlaying()) c.transportControls.pause() else c.transportControls.play() } catch (e: Throwable) {} }
        ctl(3, 680f, false) { try { c.transportControls.skipToNext() } catch (e: Throwable) {} }
        return f
    }

    // ------------------------------------------------------------------ render
    private fun render() {
        if (!canShow()) { cancelAnim(); removeNow(); if (mode != 0 && !enabled()) mode = 0; return }
        if (mode == 1) {
            val k0 = compactKind()
            if (k0 != 0) {
                val r0 = compactRect(k0)
                val sig = "$k0|${r0.left.toInt()}|${r0.top.toInt()}|${r0.right.toInt()}|${r0.bottom.toInt()}|${if (k0 == 5) dotItem?.color else 0}"
                if (sig == lastSig && attached && root != null) return   // nothing changed: do not rebuild or restart the animation
                lastSig = sig
            } else lastSig = ""
        } else lastSig = ""
        h.removeCallbacks(tick)
        timeTv = null; seekV = null; posTv = null; playIc = null; replyEt = null
        when (mode) {
            1 -> {
                val k = compactKind()
                if (k == 0) { mode = 0; shrinkAway(); return }
                val r = compactRect(k)
                present(r, r.height() / 2, compactContent(k, r), 420, 0.5f, false, 0)
                if (k == 1 || k == 2) scheduleTick()
            }
            2 -> {
                val it = subject ?: run { mode = 1; render(); return }
                val r = bannerRect(it)
                present(r, 56f * s, bannerContent(it), 420, 0.65f, false, 0x26FFFFFF)
            }
            4 -> {
                val st = stateItem ?: run { mode = 1; render(); return }
                present(stateRect(), 75f * s, stateContent(st), 420, 0.6f, false, st.color and 0x00FFFFFF or (0xCC shl 24))
            }
            3 -> {
                val r = cardRect()
                val v: View = when (cardKind) {
                    1 -> { val c = music; if (c == null) { mode = 1; render(); return } else musicCard(c) }
                    2 -> { val it = callItem ?: run { mode = 1; render(); return }; callCard(it) }
                    else -> { val it = subject ?: run { mode = 1; render(); return }; notifCard(it, true) }
                }
                present(r, 60f * s, v, 440, 0.7f, true, 0x26FFFFFF)
                scheduleTick()
            }
            else -> { shrinkAway() }
        }
    }

    private val tick = Runnable {
        try {
            if (mode == 1 || (mode == 3 && cardKind == 2)) {
                if (callItem != null) timeTv?.text = callText()
                else if (timerItem != null) timeTv?.text = timerText()
                if (mode == 1) { val k = compactKind(); if (k == 1 || k == 2) { val nr = compactRect(k); if (Math.abs(nr.width() - cur.width()) > 3f * s) render() } }
            }
            if (mode == 3 && cardKind == 1) {
                val c = music; val md = c?.metadata; val d = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
                val ps = c?.playbackState
                if (c != null && ps != null) {
                    var pos = ps.position
                    if (ps.state == PlaybackState.STATE_PLAYING) pos += ((SystemClock.elapsedRealtime() - ps.lastPositionUpdateTime) * ps.playbackSpeed).toLong()
                    if (d > 0) seekV?.apply { frac = pos.toFloat() / d; invalidate() }
                    posTv?.text = fmt(pos)
                    playIc?.let { ic -> val want = if (ps.state == PlaybackState.STATE_PLAYING) 2 else 1; if (ic.kind != want) { ic.kind = want; ic.invalidate() } }
                }
            }
        } catch (e: Throwable) {}
        scheduleTick()
    }
    private fun scheduleTick() {
        h.removeCallbacks(tick)
        val need = (mode == 1 && (callItem != null || timerItem != null)) || (mode == 3 && (cardKind == 1 || cardKind == 2)) || (mode == 2 && callItem?.kind == 1 && false)
        if (need && root != null) h.postDelayed(tick, 1000)
    }

    // --------------------------------------------------------------- window
    private fun cancelAnim() { anim?.let { it.removeAllListeners(); it.cancel() }; anim = null }

    private fun setWindow(r: RectF, slack: Float, canFocus: Boolean) {
        val l = (r.left - slack).toInt(); val t = (r.top - slack).toInt()
        val w = (r.width() + 2 * slack).toInt(); val hh = (r.height() + 2 * slack).toInt()
        var p = lp
        if (p == null) {
            p = WindowManager.LayoutParams(w, hh, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT)
            p.gravity = Gravity.TOP or Gravity.START
            p.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            p.layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            p.title = "Island"
            lp = p
        }
        p.x = l; p.y = t; p.width = w; p.height = hh
        winL = l; winT = t
        if (!canFocus && focusable) { p.flags = p.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE; focusable = false }
        if (root == null) buildRoot()
        try { if (attached) wm.updateViewLayout(root, p) else { wm.addView(root, p); attached = true } } catch (e: Throwable) { attached = false; root = null; box = null }
    }

    private fun buildRoot() {
        val rt = object : FrameLayout(ctx) {
            override fun dispatchTouchEvent(e: MotionEvent): Boolean {
                if (e.action == MotionEvent.ACTION_OUTSIDE) { if ((mode == 3 || (mode == 2 && subject?.kind == 0)) && !this@IslandHost.focusable) { h.post { closeToCompact() } }; return false }
                return super.dispatchTouchEvent(e)
            }
        }
        val bx = IslandBox(ctx)
        bx.setOnTouchListener(gesture)
        rt.addView(bx, FrameLayout.LayoutParams(-1, -1))
        root = rt; box = bx
    }

    private fun applyCur() {
        val bx = box as? IslandBox ?: return
        bx.shape.set(cur.left - winL, cur.top - winT, cur.right - winL, cur.bottom - winT)
        bx.rad = curR
        bx.invalidate()
    }

    private fun placeContent(content: View, t: RectF) {
        val p = (content.layoutParams as? FrameLayout.LayoutParams) ?: FrameLayout.LayoutParams(t.width().toInt(), t.height().toInt())
        p.width = t.width().toInt(); p.height = t.height().toInt(); p.gravity = Gravity.TOP or Gravity.START
        p.leftMargin = (t.left - winL).toInt(); p.topMargin = (t.top - winT).toInt()
        content.layoutParams = p
    }

    private fun present(t: RectF, r: Float, content: View, dur: Long, zeta: Float, canFocus: Boolean, stroke: Int) {
        cancelAnim()
        val first = root == null || !attached
        val from = RectF(cur); var fromR = curR
        if (first) {
            val ho = hole(); val cx = ho.centerX(); val cy = ho.centerY()
            from.set(cx - ho.width() * 0.5f, cy - ho.height() * 0.5f, cx + ho.width() * 0.5f, cy + ho.height() * 0.5f); fromR = ho.height() / 2
            cur.set(from); curR = fromR
        }
        val union = RectF(from); union.union(t)
        setWindow(union, 44f * s, canFocus)
        val bx = box as? IslandBox ?: return
        bx.strokeW = if (stroke == 0) 0f else Math.max(2f, 2.5f * s); bx.strokeCol = stroke
        bx.removeAllViews(); bx.addView(content); placeContent(content, t)
        applyCur()
        content.alpha = 0f
        content.animate().alpha(1f).setStartDelay(if (first) 110 else 70).setDuration(180).start()
        val a = ValueAnimator.ofFloat(0f, 1f); a.duration = dur; a.interpolator = IslandSpring(zeta)
        val fr = RectF(from); val tr = RectF(t)
        var cancelled = false
        a.addUpdateListener { va ->
            val f = va.animatedValue as Float
            cur.set(fr.left + (tr.left - fr.left) * f, fr.top + (tr.top - fr.top) * f, fr.right + (tr.right - fr.right) * f, fr.bottom + (tr.bottom - fr.bottom) * f)
            curR = fromR + (r - fromR) * f.coerceIn(0f, 1f)
            applyCur()
        }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationCancel(an: Animator) { cancelled = true }
            override fun onAnimationEnd(an: Animator) {
                if (cancelled) return
                cur.set(tr); curR = r
                setWindow(tr, 8f * s, canFocus)
                (box as? IslandBox)?.let { b -> if (b.childCount > 0) placeContent(b.getChildAt(0), tr) }
                applyCur()
            }
        })
        anim = a
        // start on the next frame so the freshly built content has been laid out and drawn once
        bx.post { if (anim === a) a.start() }
    }

    private fun shrinkAway() {
        if (root == null || !attached) return
        cancelAnim()
        val ho = hole(); val cx = ho.centerX(); val cy = ho.centerY()
        val to = RectF(cx - ho.width() * 0.45f, cy - ho.height() * 0.45f, cx + ho.width() * 0.45f, cy + ho.height() * 0.45f)
        val from = RectF(cur); val fromR = curR
        val a = ValueAnimator.ofFloat(0f, 1f); a.duration = 240; a.interpolator = IslandSpring(1f)
        (box as? IslandBox)?.getChildAt(0)?.animate()?.alpha(0f)?.setDuration(90)?.start()
        var cancelled = false
        a.addUpdateListener { va ->
            val f = va.animatedValue as Float
            cur.set(from.left + (to.left - from.left) * f, from.top + (to.top - from.top) * f, from.right + (to.right - from.right) * f, from.bottom + (to.bottom - from.bottom) * f)
            curR = fromR + (to.height() / 2 - fromR) * f
            applyCur()
        }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationCancel(an: Animator) { cancelled = true }
            override fun onAnimationEnd(an: Animator) { if (!cancelled) removeNow() }
        })
        anim = a; a.start()
    }

    private fun removeNow() {
        h.removeCallbacks(tick)
        hideKeyboard()
        try { if (attached) wm.removeView(root) } catch (e: Throwable) {}
        lastSig = ""; attached = false; root = null; box = null; lp = null; focusable = false; cur.setEmpty()
    }

    private fun makeFocusable(et: EditText) {
        val p = lp ?: return
        h.removeCallbacks(foldRun)
        if (!focusable) { p.flags = p.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv(); focusable = true; try { wm.updateViewLayout(root, p) } catch (e: Throwable) {} }
        h.postDelayed({ et.requestFocus(); try { (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(et, InputMethodManager.SHOW_IMPLICIT) } catch (e: Throwable) {} }, 80)
    }
    private fun hideKeyboard() {
        try { replyEt?.let { (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(it.windowToken, 0) } } catch (e: Throwable) {}
    }

    // ---------------------------------------------------------------- gestures
    private var dX = 0f; private var dY = 0f; private var dT = 0L; private var longFired = false
    private val longRun = Runnable { longFired = true; onLong() }
    private val gesture = View.OnTouchListener { _, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { dX = e.rawX; dY = e.rawY; dT = SystemClock.uptimeMillis(); longFired = false; h.removeCallbacks(foldRun); h.postDelayed(longRun, 420); true }
            MotionEvent.ACTION_MOVE -> { if (Math.abs(e.rawX - dX) > 24 * s || Math.abs(e.rawY - dY) > 24 * s) h.removeCallbacks(longRun); true }
            MotionEvent.ACTION_UP -> {
                h.removeCallbacks(longRun)
                if (!longFired) {
                    val dx = e.rawX - dX; val dy = e.rawY - dY
                    if (dy < -50 * s || dx < -90 * s) onSwipe()
                    else if (Math.abs(dx) < 30 * s && Math.abs(dy) < 30 * s) onTap()
                }
                if (mode == 2 && subject?.kind != 1) { h.removeCallbacks(foldRun); h.postDelayed(foldRun, 3000) }
                true
            }
            MotionEvent.ACTION_CANCEL -> { h.removeCallbacks(longRun); true }
            else -> true
        }
    }

    private fun onTap() {
        when (mode) {
            4 -> { mode = 1; render() }
            1 -> when (compactKind()) {
                1 -> if (callItem?.kind == 1) { subject = callItem; mode = 2; render() } else doOpen(callItem)
                2 -> doOpen(timerItem)
                4 -> { try { val c = music; if (c?.sessionActivity != null) c.sessionActivity!!.send() else c?.packageName?.let { p -> ctx.packageManager.getLaunchIntentForPackage(p)?.let { i -> i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); ctx.startActivity(i) } } } catch (e: Throwable) {} }
                5 -> doOpen(dotItem)
            }
            2 -> { val it = subject; if (it?.kind == 1) {} else doOpen(it) }
            3 -> if (cardKind == 1) { try { val c = music; c?.sessionActivity?.send() } catch (e: Throwable) {} }
        }
    }
    private fun onLong() {
        when (mode) {
            1 -> when (compactKind()) {
                1 -> if (callItem?.kind == 2) { cardKind = 2; mode = 3; render() } else { subject = callItem; mode = 2; render() }
                4 -> { cardKind = 1; mode = 3; render() }
                5 -> { subject = dotItem; cardKind = 0; mode = 3; render() }
                2 -> doOpen(timerItem)
            }
        }
    }
    private fun onSwipe() {
        when (mode) {
            4 -> { mode = 1; render() }
            2 -> { if (subject?.kind == 1) { mode = 1 } else mode = 1; render() }
            3 -> closeToCompact()
        }
    }

    /** For the settings screen: shows a sample banner so he can line it up with the camera. */
    fun demo() {
        val it = IslandItem(null, 0, "أحمد", "وينك يا معلم؟ كلمني ضروري", null, null, Color.rgb(37, 211, 102), "WhatsApp")
        subject = it; mode = 2; render()
        h.removeCallbacks(foldRun); h.postDelayed({ if (mode == 2) { mode = 1; render() } }, 4500)
    }
}
