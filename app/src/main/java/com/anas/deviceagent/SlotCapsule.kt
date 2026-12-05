package com.anas.deviceagent

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.text.TextPaint
import android.view.Choreographer
import android.view.View
import java.util.Calendar

/** What the one capsule under the clock is showing. */
enum class SlotState { NONE, STUDY_RUNNING, STUDY_PAUSED, STUDY_DONE, DND, SLEEP, EXAM }

/**
 * The capsule's state: one place that decides what is on screen, in the agreed
 * priority. Charging is not here: the charging view owns the slot while it is
 * visible, so the capsule hides and the charging pill draws in the same place.
 *
 * Everything is read when the lock screen draws. No polling, no service: the
 * only live signal is the interruption filter, which the app already receives
 * through its notification listener.
 */
object Slot {
    /** The live-activity slot under the clock, centred on the 720-wide design. 420 x 92 design px. */
    val RECT = RectF(150f, 844f, 570f, 936f)
    const val RAD = 46f

    /**
     * Capsule geometry anchor: [CX] is the horizontal centre of the
     * 720-wide design (360), so the left and right screen margins are
     * equal. Each state gets a width suitable for its own content,
     * resized symmetrically around [CX], with the content block centred
     * inside (see CapsuleDraw.layout). The vertical span never moves.
     */
    const val CX = 360f
    const val CY = 890f
    const val TOP = 844f
    const val BOT = 936f
    const val PAD = 24f          // symmetric inner padding around the content block
    const val GAP = 16.5f        // ring -> text gap
    const val VAL_GAP = 12f      // text -> value gap
    const val HINT_GAP = 14f     // text -> hint gap (done state)
    const val RING_R = 30f
    const val RING_SW = 7f
    const val RING_OUT = RING_R + RING_SW / 2f   // 33.5, outer radius incl. stroke
    const val RING_D = RING_OUT * 2f             // 67
    const val MAXW = 584f        // screen-safe width cap (never binding for current texts)

    /** Widest capsule footprint (done state, popped): the invalidation cover. */
    val MAXRECT = RectF(CX - 254f, TOP, CX + 254f, BOT)

    private fun p(c: Context) = c.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    fun dndOn(c: Context): Boolean = try {
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        when (nm.currentInterruptionFilter) {
            android.app.NotificationManager.INTERRUPTION_FILTER_NONE,
            android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY,
            android.app.NotificationManager.INTERRUPTION_FILTER_ALARMS -> true
            else -> am.ringerMode == AudioManager.RINGER_MODE_SILENT
        }
    } catch (e: Throwable) {
        try {
            (c.getSystemService(Context.AUDIO_SERVICE) as AudioManager).ringerMode == AudioManager.RINGER_MODE_SILENT
        } catch (e2: Throwable) { false }
    }

    /** Bedtime window from settings, minutes after local midnight; may wrap past midnight. */
    fun sleepWindow(c: Context, now: Calendar = Calendar.getInstance()): Boolean {
        val pr = p(c)
        if (!pr.getBoolean("sleep_on", false)) return false
        val from = pr.getInt("sleep_from", 22 * 60)
        val to = pr.getInt("sleep_to", 7 * 60)
        val mins = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        return if (from <= to) mins >= from && mins < to else mins >= from || mins < to
    }

    /** "١٠:٠٠ م حتى ٧:٠٠ ص" for the sleep capsule. */
    fun sleepLine(c: Context): String {
        val pr = p(c)
        return clock(pr.getInt("sleep_from", 22 * 60)) + " حتى " + clock(pr.getInt("sleep_to", 7 * 60))
    }

    private fun clock(mins: Int): String {
        val h = ((mins / 60) % 24 + 24) % 24
        val m = mins % 60
        val h12 = if (h % 12 == 0) 12 else h % 12
        val half = if (h < 12) "ص" else "م"
        return "${Exams.arabic(h12.toLong())}:${Exams.arabic((m / 10).toLong())}${Exams.arabic((m % 10).toLong())} $half"
    }

    /**
     * The same decision as [state], said in words, so the app can report why the
     * slot under the clock is empty instead of leaving him to guess.
     */
    fun why(c: Context): String {
        if (!StudyTimer.onLock(c)) return "مقفولة على شاشة القفل (من الإعدادات)"
        val s = StudyTimer.session(c)
        if (s != null) return when {
            s.running -> "جلسة مذاكرة شغالة، وباقي ${s.clock()}"
            s.paused -> "جلسة موقوفة، وباقي ${s.clock()}"
            else -> "جلسة خلصت ومستنية تتشال (دوس عليها)"
        }
        if (dndOn(c)) return "عدم الإزعاج شغال"
        if (sleepWindow(c)) return "داخل وقت النوم"
        val cd = Exams.next(c)
        if (cd != null) return "عدّاد امتحان: ${cd.small()} · ${cd.big()}"
        val n = Exams.all(c).size
        return if (n == 0) "فاضية: مفيش ولا امتحان في الليستة، فمفيش عدّاد"
        else "فاضية: كل الامتحانات اللي في الليستة تاريخها فات ($n)"
    }

    fun state(c: Context): SlotState {
        if (!StudyTimer.onLock(c)) return SlotState.NONE
        val s = StudyTimer.session(c)
        if (s != null) return when {
            s.running -> SlotState.STUDY_RUNNING
            s.paused -> SlotState.STUDY_PAUSED
            else -> SlotState.STUDY_DONE
        }
        if (dndOn(c)) return SlotState.DND
        if (sleepWindow(c)) return SlotState.SLEEP
        if (Exams.next(c) != null) return SlotState.EXAM
        return SlotState.NONE
    }
}

/**
 * The capsule and its glyphs: the lock screen's liquid glass (blurred wallpaper
 * behind it, sheen, diagonal reflection) with a real edge: the backdrop bends
 * inside the rim, a soft shade gives the glass thickness at the bottom, and the
 * rim itself is two tones, bright on top and dim below.
 */
object CapsuleDraw {
    val BLUE = Color.rgb(88, 166, 255)
    val GREEN = Color.rgb(52, 199, 89)
    val AMBER = Color.rgb(255, 159, 10)
    val COOL = Color.rgb(150, 180, 225)
    val GREY = Color.rgb(190, 198, 210)

    private val rimP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f }
    private val shadeP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val refrP = Paint(Paint.FILTER_BITMAP_FLAG)
    private val clipPath = Path()
    private val m = Matrix()
    private val srcR = RectF()
    private val dstR = RectF(0f, 0f, LockDesign.W, LockDesign.H)

    private val titleP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Cairo.bold; textAlign = Paint.Align.LEFT; color = Color.WHITE
        setShadowLayer(4f, 0f, 1f, Color.argb(110, 0, 0, 0))
    }
    private val subP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Cairo.medium; textAlign = Paint.Align.LEFT; color = Color.WHITE
        setShadowLayer(4f, 0f, 1f, Color.argb(110, 0, 0, 0))
    }
    private val valueP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Cairo.bold; textAlign = Paint.Align.RIGHT; color = Color.WHITE
        setShadowLayer(4f, 0f, 1f, Color.argb(110, 0, 0, 0))
    }
    private val hintP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Cairo.medium; textAlign = Paint.Align.RIGHT; color = Color.WHITE
        setShadowLayer(4f, 0f, 1f, Color.argb(110, 0, 0, 0))
    }

    private fun shape(r: RectF, rad: Float) {
        clipPath.reset()
        clipPath.addRoundRect(r, rad, rad, Path.Direction.CW)
    }

    /** The glass body with the three edge passes that make it read as glass. */
    fun body(c: Canvas, r: RectF, rad: Float, alpha: Int) {
        val a = alpha.coerceIn(0, 255)
        if (a <= 0) return
        val blur = LockAssets.glassPC ?: LockAssets.blurPC
        // clear liquid glass: light tint, a touch of white, rim drawn by hand below
        LockGlass.draw(c, r, rad, a, blur, 10, 22, border = false)
        shape(r, rad)
        // 1) refraction: the backdrop sampled 3% larger about the capsule centre
        if (blur != null) {
            c.save(); c.clipPath(clipPath)
            srcR.set(0f, 0f, blur.width.toFloat(), blur.height.toFloat())
            m.setRectToRect(srcR, dstR, Matrix.ScaleToFit.FILL)
            m.postScale(1.03f, 1.03f, r.centerX(), r.centerY())
            refrP.alpha = (70 * a / 255)
            c.drawBitmap(blur, m, refrP)
            c.restore()
        }
        // 2) thickness: a soft shade in the lower third
        c.save(); c.clipPath(clipPath)
        shadeP.shader = LinearGradient(0f, r.top + r.height() * 0.42f, 0f, r.bottom,
            Color.argb(0, 10, 30, 60), Color.argb(90 * a / 255, 10, 30, 60), Shader.TileMode.CLAMP)
        c.drawRect(r, shadeP)
        shadeP.shader = null
        c.restore()
        // 3) two-tone rim: bright on top, dim below
        c.save(); c.clipPath(clipPath)
        rimP.color = Color.argb(190 * a / 255, 255, 255, 255)
        c.save(); c.clipRect(r.left, r.top, r.right, r.centerY()); c.drawRoundRect(r, rad, rad, rimP); c.restore()
        rimP.color = Color.argb(70 * a / 255, 255, 255, 255)
        c.save(); c.clipRect(r.left, r.centerY(), r.right, r.bottom); c.drawRoundRect(r, rad, rad, rimP); c.restore()
        c.restore()
    }

    /** One state's laid-out capsule: rect, content anchors and fitted text. */
    class Layout(
        val rect: RectF,
        val rx: Float,          // ring centre x
        val tx: Float,          // title/sub left x
        val vx: Float,          // value/hint right x
        val title: String, val titleSize: Float,
        val sub: String, val subSize: Float,
        val value: String,      // "" when the state has no value column
        val hint: String,       // "" when the state has no hint
        val ringFrac: Float, val ringColor: Int,
        val ringDim: Float,     // ring alpha scale (paused)
        val valueDim: Float     // value alpha scale (paused)
    )

    private fun ensureFonts() {
        if (titleP.typeface !== Cairo.bold) { titleP.typeface = Cairo.bold; valueP.typeface = Cairo.bold }
        if (subP.typeface !== Cairo.medium) { subP.typeface = Cairo.medium; hintP.typeface = Cairo.medium }
    }

    /** Shrinks [p] until [text] fits [maxWidth], never below [min]. Returns the fitted size. */
    private fun fit(p: TextPaint, text: String, size: Float, min: Float, maxWidth: Float): Float {
        p.textSize = size
        while (p.textSize > min && p.measureText(text) > maxWidth) p.textSize -= 0.5f
        return p.textSize
    }

    /**
     * Per-state layout. The content block (ring + gap + texts + gap + value)
     * is measured, the capsule width is the block plus symmetric padding,
     * and the rect is centred on Slot.CX (the screen centre): the vertical
     * span never moves, the width suits the state's content, and the block
     * sits centred inside with equal margins on both sides.
     */
    fun layout(ctx: Context, st: SlotState, s: StudyTimer.Session?, cd: Exams.Countdown?): Layout {
        ensureFonts()
        var title = ""; var titleSize0 = 31f; var titleMin = 21f
        var sub = ""; var subSize0 = 20f; var subMin = 14f
        var value = ""; var hint = ""; var hintSize = 19f
        var frac = 1f; var color = BLUE; var ringDim = 1f; var valueDim = 1f
        var rightGap = Slot.VAL_GAP
        when (st) {
            SlotState.STUDY_RUNNING, SlotState.STUDY_PAUSED -> {
                val paused = st == SlotState.STUDY_PAUSED
                frac = s?.progress ?: 0f; color = BLUE
                if (paused) { ringDim = 0.55f; valueDim = 0.75f }
                title = if (paused) "موقوف" else "مذاكرة"
                sub = if (paused) "من الإعدادات" else "جلسة ${s?.minutes ?: StudyTimer.duration(ctx)} دقيقة"
                value = s?.clock() ?: "${StudyTimer.duration(ctx)}:00"; hint = "متبقي"
            }
            SlotState.STUDY_DONE -> {
                frac = 1f; color = GREEN
                title = "خلصت! أحسنت"; titleSize0 = 32f; titleMin = 20f
                sub = "أنجزت جلسة ${s?.minutes ?: StudyTimer.duration(ctx)} دقيقة"; subMin = 13f
                hint = "اضغط للإغلاق"; hintSize = 17f; rightGap = Slot.HINT_GAP
            }
            SlotState.EXAM -> {
                frac = 1f; color = AMBER
                if (cd != null) {
                    title = "امتحان"
                    sub = "${cd.name} • ${dayLine(ctx, cd)}"; subSize0 = 19f; subMin = 13f
                    value = Exams.arabic(cd.days); hint = if (cd.today) "النهاردة" else "يوم"
                }
            }
            SlotState.SLEEP -> {
                frac = 1f; color = COOL
                title = "وقت النوم"; sub = Slot.sleepLine(ctx); subSize0 = 19f; subMin = 13f
            }
            SlotState.DND -> {
                frac = 1f; color = GREY
                title = "عدم الإزعاج"; sub = "الإشعارات متوقفة"; subSize0 = 19f; subMin = 13f
            }
            else -> {}
        }
        valueP.textSize = 46f
        val valueW = if (value.isEmpty()) 0f else valueP.measureText(value)
        hintP.textSize = hintSize
        val hintW = if (hint.isEmpty()) 0f else hintP.measureText(hint)
        val rightW = maxOf(valueW, hintW)
        val right = if (rightW > 0f) rightGap + rightW else 0f
        val availText = Slot.MAXW - 2f * Slot.PAD - Slot.RING_D - Slot.GAP - right
        val titleSize = fit(titleP, title, titleSize0, titleMin, availText)
        val subSize = fit(subP, sub, subSize0, subMin, availText)
        val textW = maxOf(titleP.measureText(title), subP.measureText(sub))
        val blockW = Slot.RING_D + Slot.GAP + textW + right
        val w = blockW + 2f * Slot.PAD
        val rect = RectF(Slot.CX - w / 2f, Slot.TOP, Slot.CX + w / 2f, Slot.BOT)
        val blockLeft = Slot.CX - blockW / 2f
        return Layout(rect, blockLeft + Slot.RING_OUT, blockLeft + Slot.RING_D + Slot.GAP,
            blockLeft + blockW, title, titleSize, sub, subSize, value, hint,
            frac, color, ringDim, valueDim)
    }

    fun content(c: Canvas, st: SlotState, lay: Layout, cd: Exams.Countdown?, alpha: Int, master: Float) {
        val a = alpha.coerceIn(0, 255)
        if (a <= 0) return
        val cy = Slot.CY
        val rx = lay.rx; val tx = lay.tx; val vx = lay.vx
        GlassIcons.ring(c, rx, cy, Slot.RING_R, Slot.RING_SW, lay.ringFrac, lay.ringColor,
            (a * lay.ringDim).toInt().coerceIn(0, 255), 70)
        when (st) {
            SlotState.STUDY_RUNNING -> GlassIcons.book(c, rx, cy, 32f, Color.WHITE, a)
            SlotState.STUDY_PAUSED -> GlassIcons.pause(c, rx, cy, 33f, Color.WHITE, a)
            SlotState.STUDY_DONE -> GlassIcons.check(c, rx, cy, 34.5f, Color.WHITE, a, 3.8f)
            SlotState.EXAM -> if (cd != null) {
                valueP.textSize = 24f
                valueP.textAlign = Paint.Align.CENTER
                valueP.alpha = a
                c.drawText(Exams.arabic(cd.days), rx, cy + 9f, valueP)
                valueP.textAlign = Paint.Align.RIGHT
            }
            SlotState.SLEEP -> GlassIcons.moon(c, rx, cy, 35f, Color.WHITE, a)
            SlotState.DND -> GlassIcons.bellOff(c, rx, cy, 35f, Color.WHITE, a)
            else -> {}
        }
        if (lay.title.isNotEmpty()) {
            titleP.textSize = lay.titleSize
            titleP.alpha = a
            c.drawText(lay.title, tx, cy - 2f, titleP)
        }
        if (lay.sub.isNotEmpty()) {
            subP.textSize = lay.subSize
            subP.alpha = ((if (st == SlotState.STUDY_DONE) 190 else 185) * master).toInt().coerceIn(0, 255)
            c.drawText(lay.sub, tx, cy + 27f, subP)
        }
        if (lay.value.isNotEmpty()) {
            valueP.textSize = 46f
            valueP.alpha = (a * lay.valueDim).toInt().coerceIn(0, 255)
            c.drawText(lay.value, vx, cy + 2f, valueP)
        }
        if (lay.hint.isNotEmpty()) {
            hintP.textSize = if (st == SlotState.STUDY_DONE) 17f else 19f
            hintP.alpha = ((if (st == SlotState.STUDY_DONE) 160 else 180) * master).toInt().coerceIn(0, 255)
            c.drawText(lay.hint, vx, cy + if (st == SlotState.STUDY_DONE) 2f else 29f, hintP)
        }
    }

    /** "٥ ديسمبر" from the countdown's exam date, using the exam list. */
    private fun dayLine(ctx: Context, cd: Exams.Countdown): String {
        val e = Exams.all(ctx).firstOrNull { it.name == cd.name } ?: return ""
        return "${Exams.arabic(e.day.toLong())} ${MONTHS[(e.month - 1).coerceIn(0, 11)]}"
    }

    private val MONTHS = arrayOf("يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو",
        "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر")
}

/** Cairo for the capsule text, the system sans if the font asset is missing. */
object Cairo {
    val bold: Typeface by lazy { load("island_cairo_b.ttf", Typeface.BOLD) }
    val medium: Typeface by lazy { load("island_cairo_m.ttf", Typeface.NORMAL) }
    private var ctx: Context? = null
    fun init(c: Context) { ctx = c.applicationContext }
    private fun load(name: String, style: Int): Typeface = try {
        Typeface.createFromAsset(ctx!!.assets, name)
    } catch (e: Throwable) {
        Typeface.create("sans-serif", style)
    }
}

/**
 * The lock-screen capsule. One glass pill, six states, spring motion from the
 * app's own [Spring]. It redraws once per displayed second only while a
 * session is running and the lock screen is up, and not at all while hidden.
 */
class SlotCapsuleView(ctx: Context) : View(ctx) {
    /** Charging owns the slot while it is visible: it shows first and folds away. */
    var chargingOwnsSlot: (() -> Boolean)? = null

    private var pop = 1f
    private var mix = 1f
    private var state = SlotState.NONE
    private var expandFade = 1f

    private val h = Handler(Looper.getMainLooper())
    private var ticking = false
    private var lastKey = ""
    private var looping = false
    private var lastFrame = 0L

    private val vis = Spring(0f, 0f, stiffness = 200f, dampingRatio = 0.62f)
    private val popS = Spring(1f, 1f, stiffness = 200f, dampingRatio = 0.62f)
    private val mixS = Spring(1f, 1f, stiffness = 200f, dampingRatio = 0.8f)

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(t: Long) {
            if (!looping) return
            val now = android.os.SystemClock.uptimeMillis()
            val dt = if (lastFrame == 0L) 0.016f else (now - lastFrame) / 1000f
            lastFrame = now
            val moving = vis.update(dt) or popS.update(dt) or mixS.update(dt)
            invalidate(dirtyRect())
            if (moving) Choreographer.getInstance().postFrameCallback(this) else looping = false
        }
    }

    private fun kick() {
        if (looping) return
        looping = true; lastFrame = 0L
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!ticking) return
            val key = key()
            if (key != lastKey) { lastKey = key; onStateMaybeChanged() }
            val s = StudyTimer.session(context)
            if (s != null && s.running) {
                // wake exactly when the displayed second changes
                val rem = s.remainingMs % 1000L
                h.postDelayed(this, ((if (rem == 0L) 1000L else rem) + 20L).coerceIn(20L, 1100L))
            } else h.postDelayed(this, 5000L)
        }
    }

    private val listener: () -> Unit = { h.post { if (ticking) { lastKey = ""; onStateMaybeChanged() } } }

    /** Entrance: the pill springs up from 0.92 like a physical object landing. */
    fun start() {
        if (ticking) return
        ticking = true
        Cairo.init(context)
        StudyTimer.addListener(listener)
        lastKey = key()
        state = Slot.state(context)
        vis.snap(if (state != SlotState.NONE) 1f else 0f)
        mixS.snap(1f)
        h.post(tick)
    }

    fun stop() {
        ticking = false
        h.removeCallbacks(tick)
        StudyTimer.removeListener(listener)
        vis.snap(0f)
        popS.snap(1f)
        mixS.snap(1f)
        looping = false
    }

    override fun onDetachedFromWindow() { stop(); super.onDetachedFromWindow() }

    /** Everything the capsule's content depends on. */
    private fun key(): String {
        if (chargingOwnsSlot?.invoke() == true) return "charging"
        return when (val st = Slot.state(context)) {
            SlotState.STUDY_RUNNING -> "run"
            SlotState.STUDY_PAUSED -> "pause"
            SlotState.STUDY_DONE -> "done"
            SlotState.EXAM -> { val cd = Exams.next(context); "exam|${cd?.days}|${cd?.name}" }
            else -> st.name
        }
    }

    private fun onStateMaybeChanged() {
        val st = Slot.state(context)
        if (st != state) {
            val was = state
            state = st
            mixS.snap(0f)
            mixS.setTarget(1f)
            if (st == SlotState.STUDY_DONE && was != SlotState.STUDY_DONE) {
                StudyTimer.onTimeReached(context)   // cancels the alarm, alerts only if unseen
                popS.snap(1.06f)
                popS.setTarget(1f)
            }
            vis.setTarget(if (st == SlotState.NONE) 0f else 1f)
            kick()
        }
        if (!vis.settled || !popS.settled || !mixS.settled) kick()
        invalidate(dirtyRect())
    }

    /** Only the capsule's own pixels, never the whole screen. */
    fun dirtyRect(): android.graphics.Rect {
        val sc = LockDesign.scale(width, height)
        val ox = (width - LockDesign.W * sc) / 2f
        val oy = (height - LockDesign.H * sc) / 2f
        val r = Slot.MAXRECT
        val pad = 18f
        return android.graphics.Rect(
            (ox + (r.left - pad) * sc).toInt(),
            (oy + (r.top - pad) * sc).toInt(),
            (ox + (r.right + pad) * sc).toInt(),
            (oy + (r.bottom + pad) * sc).toInt()
        )
    }

    private fun visible(): Boolean {
        if (chargingOwnsSlot?.invoke() == true) return false
        if (expandFade <= 0.01f) return false
        return Slot.state(context) != SlotState.NONE || vis.value > 0.01f
    }

    override fun onDraw(c: Canvas) {
        if (!visible()) return
        val st = if (state != SlotState.NONE) state else Slot.state(context)
        val master = (expandFade * vis.value).coerceIn(0f, 1f)
        if (master <= 0.01f || st == SlotState.NONE) return
        val s = StudyTimer.session(context)
        val cd = if (st == SlotState.EXAM) Exams.next(context) else null
        val lay = CapsuleDraw.layout(context, st, s, cd)
        val r = lay.rect
        c.save()
        LockDesign.apply(c, width, height)
        c.scale((0.92f + 0.08f * vis.value) * popS.value, (0.92f + 0.08f * vis.value) * popS.value, r.centerX(), r.centerY())
        CapsuleDraw.body(c, r, Slot.RAD, (255f * master).toInt())
        val m = mixS.value.coerceIn(0f, 1f)
        CapsuleDraw.content(c, st, lay, cd, (255f * master * m).toInt().coerceIn(0, 255), master * m)
        c.restore()
    }

    /** True when a tap lands on the finished session's capsule. */
    fun closeHit(px: Float, py: Float): Boolean {
        if (Slot.state(context) != SlotState.STUDY_DONE) return false
        val sc = LockDesign.scale(width, height)
        val dx = (px - (width - LockDesign.W * sc) / 2f) / sc
        val dy = (py - (height - LockDesign.H * sc) / 2f) / sc
        val lay = CapsuleDraw.layout(context, SlotState.STUDY_DONE, StudyTimer.session(context), null)
        return lay.rect.contains(dx, dy)
    }

    /** Press feedback, the iOS way: a spring down and back. */
    fun press(down: Boolean) {
        popS.setTarget(if (down) 0.97f else 1f)
        kick()
    }

    /** DND or the bedtime window changed while the lock screen is up. */
    fun refresh() {
        lastKey = ""
        onStateMaybeChanged()
        invalidate(dirtyRect())
    }

    /** The notification centre expands: the capsule fades with the rest. */
    fun setExpandFade(f: Float) {
        expandFade = f.coerceIn(0f, 1f)
        invalidate()
    }
}
