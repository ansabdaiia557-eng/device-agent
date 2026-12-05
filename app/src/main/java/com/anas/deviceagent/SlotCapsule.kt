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
    /** The live-activity slot under the clock, on the right. 420 x 92 design px. */
    val RECT = RectF(198f, 844f, 618f, 936f)
    const val RAD = 46f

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
    private val ringP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val arcR = RectF()
    private val glyphP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyphStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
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

    fun ring(c: Canvas, cx: Float, cy: Float, rad: Float, sw: Float, frac: Float, color: Int, alpha: Int, trackAlpha: Int) {
        val a = alpha.coerceIn(0, 255)
        if (a <= 0) return
        ringP.strokeWidth = sw
        ringP.color = Color.WHITE
        ringP.alpha = (trackAlpha * a / 255f).toInt().coerceIn(0, 255)
        c.drawCircle(cx, cy, rad, ringP)
        val sweep = 360f * frac.coerceIn(0f, 1f)
        if (sweep > 0f) {
            ringP.color = color
            ringP.alpha = a
            arcR.set(cx - rad, cy - rad, cx + rad, cy + rad)
            c.drawArc(arcR, -90f, sweep, false, ringP)
        }
    }

    /** Open book: two page polygons with a text line on each. */
    fun book(c: Canvas, cx: Float, cy: Float, hw: Float = 13f, hh: Float = 10f, alpha: Int = 255) {
        val a = alpha.coerceIn(0, 255)
        if (a <= 0) return
        val g = 1.6f
        glyphP.style = Paint.Style.FILL
        glyphP.color = Color.WHITE
        glyphP.alpha = a
        path.reset()
        path.moveTo(cx - hw, cy - hh * 0.72f); path.lineTo(cx - g, cy - hh * 0.34f)
        path.lineTo(cx - g, cy + hh * 0.78f); path.lineTo(cx - hw, cy + hh * 0.42f); path.close()
        c.drawPath(path, glyphP)
        path.reset()
        path.moveTo(cx + hw, cy - hh * 0.72f); path.lineTo(cx + g, cy - hh * 0.34f)
        path.lineTo(cx + g, cy + hh * 0.78f); path.lineTo(cx + hw, cy + hh * 0.42f); path.close()
        c.drawPath(path, glyphP)
        glyphP.style = Paint.Style.STROKE
        glyphP.strokeWidth = 1.6f
        glyphP.color = Color.rgb(40, 44, 52)
        glyphP.alpha = (150 * a / 255f).toInt()
        c.drawLine(cx - hw + 3f, cy - hh * 0.28f, cx - g - 2.5f, cy - hh * 0.02f, glyphP)
        c.drawLine(cx + g + 2.5f, cy - hh * 0.02f, cx + hw - 3f, cy - hh * 0.28f, glyphP)
        glyphP.style = Paint.Style.FILL
    }

    fun check(c: Canvas, cx: Float, cy: Float, alpha: Int = 255) {
        val a = alpha.coerceIn(0, 255)
        if (a <= 0) return
        glyphStroke.color = Color.WHITE
        glyphStroke.alpha = a
        glyphStroke.strokeWidth = 5.5f
        path.reset()
        path.moveTo(cx - 11f, cy + 0.5f); path.lineTo(cx - 3.5f, cy + 8f); path.lineTo(cx + 12f, cy - 9f)
        c.drawPath(path, glyphStroke)
    }

    fun pauseBars(c: Canvas, cx: Float, cy: Float, alpha: Int = 255) {
        val a = alpha.coerceIn(0, 255)
        if (a <= 0) return
        glyphP.color = Color.WHITE
        glyphP.alpha = a
        c.drawRoundRect(cx - 10f, cy - 11f, cx - 3.5f, cy + 11f, 3f, 3f, glyphP)
        c.drawRoundRect(cx + 3.5f, cy - 11f, cx + 10f, cy + 11f, 3f, 3f, glyphP)
    }

    fun noEntry(c: Canvas, cx: Float, cy: Float, s: Float, alpha: Int = 255) {
        val a = alpha.coerceIn(0, 255)
        if (a <= 0) return
        glyphStroke.color = Color.WHITE
        glyphStroke.alpha = a
        glyphStroke.strokeWidth = s * 0.14f
        c.drawCircle(cx, cy, s * 0.42f, glyphStroke)
        c.drawLine(cx - s * 0.30f, cy, cx + s * 0.30f, cy, glyphStroke)
    }

    fun moon(c: Canvas, cx: Float, cy: Float, s: Float, alpha: Int = 255) {
        val a = alpha.coerceIn(0, 255)
        if (a <= 0) return
        path.reset()
        path.addCircle(cx, cy, s * 0.46f, Path.Direction.CW)
        path.op(path, Path().apply { addCircle(cx + s * 0.27f, cy - s * 0.17f, s * 0.40f, Path.Direction.CW) }, Path.Op.DIFFERENCE)
        glyphP.color = Color.WHITE
        glyphP.alpha = a
        c.drawPath(path, glyphP)
        glyphP.alpha = (a * 0.85f).toInt()
        c.drawCircle(cx + s * 0.30f, cy - s * 0.44f, s * 0.045f, glyphP)
        c.drawCircle(cx + s * 0.42f, cy - s * 0.24f, s * 0.032f, glyphP)
    }

    /** Shrinks [p] until [text] fits [maxWidth], never below [min]. */
    private fun fit(p: TextPaint, text: String, size: Float, min: Float, maxWidth: Float) {
        p.textSize = size
        while (p.textSize > min && p.measureText(text) > maxWidth) p.textSize -= 0.5f
    }

    fun content(c: Canvas, ctx: Context, st: SlotState, s: StudyTimer.Session?, cd: Exams.Countdown?, alpha: Int, master: Float) {
        val r = Slot.RECT
        val rx = r.left + 54f
        val cy = r.centerY()
        val tx = r.left + 104f
        val vx = r.right - 24f
        val a = alpha.coerceIn(0, 255)
        if (a <= 0) return
        if (titleP.typeface !== Cairo.bold) { titleP.typeface = Cairo.bold; valueP.typeface = Cairo.bold }
        if (subP.typeface !== Cairo.medium) { subP.typeface = Cairo.medium; hintP.typeface = Cairo.medium }
        when (st) {
            SlotState.STUDY_RUNNING, SlotState.STUDY_PAUSED -> {
                val paused = st == SlotState.STUDY_PAUSED
                ring(c, rx, cy, 30f, 7f, s?.progress ?: 0f, BLUE, if (paused) (a * 0.55f).toInt() else a, 70)
                if (paused) pauseBars(c, rx, cy, a) else book(c, rx, cy, 13f, 10f, a)
                val value = s?.clock() ?: "25:00"
                valueP.textSize = 46f
                val valW = valueP.measureText(value)
                val title = if (paused) "موقوف" else "مذاكرة"
                val sub = if (paused) "من الإعدادات" else "جلسة ${s?.minutes ?: 25} دقيقة"
                fit(titleP, title, 31f, 21f, vx - valW - 12f - tx)
                titleP.alpha = a
                c.drawText(title, tx, cy - 2f, titleP)
                fit(subP, sub, 20f, 14f, vx - valW - 12f - tx)
                subP.alpha = (185 * master).toInt().coerceIn(0, 255)
                c.drawText(sub, tx, cy + 27f, subP)
                valueP.alpha = if (paused) (a * 0.75f).toInt() else a
                c.drawText(value, vx, cy + 2f, valueP)
                hintP.textSize = 19f
                hintP.alpha = (180 * master).toInt().coerceIn(0, 255)
                c.drawText("متبقي", vx, cy + 29f, hintP)
            }
            SlotState.STUDY_DONE -> {
                ring(c, rx, cy, 30f, 7f, 1f, GREEN, a, 70)
                check(c, rx, cy, a)
                val hint = "اضغط للإغلاق"
                hintP.textSize = 17f
                val hintW = hintP.measureText(hint)
                fit(titleP, "خلصت! أحسنت", 32f, 20f, vx - hintW - 14f - tx)
                titleP.alpha = a
                c.drawText("خلصت! أحسنت", tx, cy - 2f, titleP)
                fit(subP, "أنجزت جلسة ${s?.minutes ?: 25} دقيقة", 20f, 13f, vx - hintW - 14f - tx)
                subP.alpha = (190 * master).toInt().coerceIn(0, 255)
                c.drawText("أنجزت جلسة ${s?.minutes ?: 25} دقيقة", tx, cy + 27f, subP)
                hintP.alpha = (160 * master).toInt().coerceIn(0, 255)
                c.drawText(hint, vx, cy + 2f, hintP)
            }
            SlotState.EXAM -> {
                ring(c, rx, cy, 30f, 7f, 1f, AMBER, a, 70)
                if (cd != null) {
                    valueP.textSize = 24f
                    valueP.textAlign = Paint.Align.CENTER
                    valueP.alpha = a
                    c.drawText(Exams.arabic(cd.days), rx, cy + 9f, valueP)
                    valueP.textAlign = Paint.Align.RIGHT
                    valueP.textSize = 46f
                    val valW = valueP.measureText(Exams.arabic(cd.days))
                    fit(titleP, "امتحان", 31f, 21f, vx - valW - 12f - tx)
                    titleP.alpha = a
                    c.drawText("امتحان", tx, cy - 2f, titleP)
                    fit(subP, "${cd.name} • ${dayLine(ctx, cd)}", 19f, 13f, vx - valW - 12f - tx)
                    subP.alpha = (185 * master).toInt().coerceIn(0, 255)
                    c.drawText("${cd.name} • ${dayLine(ctx, cd)}", tx, cy + 27f, subP)
                    valueP.alpha = a
                    c.drawText(Exams.arabic(cd.days), vx, cy + 2f, valueP)
                    hintP.textSize = 19f
                    hintP.alpha = (180 * master).toInt().coerceIn(0, 255)
                    c.drawText(if (cd.today) "النهاردة" else "يوم", vx, cy + 29f, hintP)
                }
            }
            SlotState.SLEEP -> {
                ring(c, rx, cy, 30f, 7f, 1f, COOL, a, 70)
                moon(c, rx, cy, 30f, a)
                fit(titleP, "وقت النوم", 31f, 21f, vx - tx)
                titleP.alpha = a
                c.drawText("وقت النوم", tx, cy - 2f, titleP)
                val line = Slot.sleepLine(ctx)
                fit(subP, line, 19f, 13f, vx - tx)
                subP.alpha = (185 * master).toInt().coerceIn(0, 255)
                c.drawText(line, tx, cy + 27f, subP)
            }
            SlotState.DND -> {
                ring(c, rx, cy, 30f, 7f, 1f, GREY, a, 70)
                noEntry(c, rx, cy, 31f, a)
                fit(titleP, "عدم الإزعاج", 31f, 21f, vx - tx)
                titleP.alpha = a
                c.drawText("عدم الإزعاج", tx, cy - 2f, titleP)
                fit(subP, "الإشعارات متوقفة", 19f, 13f, vx - tx)
                subP.alpha = (185 * master).toInt().coerceIn(0, 255)
                c.drawText("الإشعارات متوقفة", tx, cy + 27f, subP)
            }
            else -> {}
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
        val r = Slot.RECT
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
        val r = Slot.RECT
        c.save()
        LockDesign.apply(c, width, height)
        c.scale((0.92f + 0.08f * vis.value) * popS.value, (0.92f + 0.08f * vis.value) * popS.value, r.centerX(), r.centerY())
        CapsuleDraw.body(c, r, Slot.RAD, (255f * master).toInt())
        val m = mixS.value.coerceIn(0f, 1f)
        CapsuleDraw.content(c, context, st, s, cd, (255f * master * m).toInt().coerceIn(0, 255), master * m)
        c.restore()
    }

    /** True when a tap lands on the finished session's capsule. */
    fun closeHit(px: Float, py: Float): Boolean {
        if (Slot.state(context) != SlotState.STUDY_DONE) return false
        val sc = LockDesign.scale(width, height)
        val dx = (px - (width - LockDesign.W * sc) / 2f) / sc
        val dy = (py - (height - LockDesign.H * sc) / 2f) / sc
        return Slot.RECT.contains(dx, dy)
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
