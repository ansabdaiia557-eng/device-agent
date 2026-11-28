package com.anas.deviceagent

import android.content.ComponentName
import android.content.Context
import android.graphics.*
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.text.TextPaint
import android.text.TextUtils
import android.view.View

/** Small glass music pill between torch and camera; tap opens a full control card. Drawn in the 720x1600 design space. */
class LockMusicView(ctx: Context) : View(ctx) {
    companion object {
        val PILL = RectF(178f, 1428f, 542f, 1510f)
        val CARD = RectF(50f, 330f, 670f, 1330f)
        val ART = RectF(130f, 400f, 590f, 860f)
        const val SEEK_L = 130f; const val SEEK_R = 590f; const val SEEK_Y = 1033f
        const val VOL_L = 160f; const val VOL_R = 560f; const val VOL_Y = 1260f
        const val CY = 1160f
    }
    private val h = Handler(Looper.getMainLooper())
    private var ctrl: MediaController? = null
    private var title = ""; private var artist = ""
    private var playing = false
    private var durMs = 0L; private var posMs = 0L; private var posAt = 0L; private var speed = 1f
    private var artKey = ""; private var artPaint: Paint? = null
    @Volatile var fade = 1f          // 0 when the notification list is expanded
    @Volatile var open = 0f           // 0 pill only, 1 full card
    var seekDrag = -1f; var volDrag = -1f
    private var running = false

    val visible: Boolean get() = ctrl != null
    val isOpen: Boolean get() = open > 0.5f

    private val poll = object : Runnable { override fun run() { if (!running) return; refresh(); invalidate(); h.postDelayed(this, if (open > 0f) 500L else 1200L) } }
    fun start() { if (running) return; running = true; h.post(poll) }
    fun stop() { running = false; h.removeCallbacks(poll) }
    override fun onDetachedFromWindow() { stop(); super.onDetachedFromWindow() }

    private fun refresh() {
        try {
            val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            val list = msm.getActiveSessions(ComponentName(context, MediaListener::class.java)).filter { MusicGate.songPkg(it.packageName) && it.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty().isNotBlank() }
            val c = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
                ?: list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PAUSED }
            ctrl = c
            if (c == null) { if (open > 0f) open = 0f; return }
            val md = c.metadata
            title = md?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
            artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: ""
            durMs = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
            val ps = c.playbackState
            playing = ps?.state == PlaybackState.STATE_PLAYING
            posMs = ps?.position ?: 0L; posAt = ps?.lastPositionUpdateTime ?: 0L; speed = ps?.playbackSpeed ?: 1f
            val key = c.packageName + "|" + title + "|" + artist
            if (key != artKey) {
                artKey = key; artPaint = null
                val b = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
                if (b != null) {
                    val side = Math.min(b.width, b.height)
                    val sq = Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side)
                    val sc = Bitmap.createScaledBitmap(sq, 460, 460, true)
                    artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { shader = BitmapShader(sc, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
                }
            }
        } catch (e: Throwable) { ctrl = null }
    }

    private fun curPos(): Long {
        if (seekDrag >= 0f) return (seekDrag * durMs).toLong()
        var p = posMs
        if (playing && posAt > 0) p += ((android.os.SystemClock.elapsedRealtime() - posAt) * speed).toLong()
        return if (durMs > 0) p.coerceIn(0L, durMs) else Math.max(0L, p)
    }
    private fun fmt(ms: Long): String { val s = (ms / 1000).toInt(); return "${s / 60}:${(s % 60).toString().padStart(2, '0')}" }

    // ---- actions ----
    fun playPause() { try { if (playing) ctrl?.transportControls?.pause() else ctrl?.transportControls?.play(); playing = !playing; invalidate() } catch (e: Throwable) {} }
    fun next() { try { ctrl?.transportControls?.skipToNext() } catch (e: Throwable) {} }
    fun prev() { try { ctrl?.transportControls?.skipToPrevious() } catch (e: Throwable) {} }
    fun seekTo(f: Float) { try { if (durMs > 0) { ctrl?.transportControls?.seekTo((f * durMs).toLong()); posMs = (f * durMs).toLong(); posAt = android.os.SystemClock.elapsedRealtime() } } catch (e: Throwable) {}; seekDrag = -1f; invalidate() }
    private fun am() = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    fun volFrac(): Float = try { val a = am(); a.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / a.getStreamMaxVolume(AudioManager.STREAM_MUSIC) } catch (e: Throwable) { 0.5f }
    fun setVol(f: Float) { try { val a = am(); a.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(f.coerceIn(0f, 1f) * a.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), 0) } catch (e: Throwable) {}; invalidate() }

    // ---- coordinates ----
    fun toDesign(px: Float, py: Float): FloatArray {
        val s = LockDesign.scale(width, height)
        return floatArrayOf((px - (width - LockDesign.W * s) / 2f) / s, (py - (height - LockDesign.H * s) / 2f) / s)
    }
    /** 0 none, 1 pause, 2 next, 3 pill body. */
    fun pillHit(px: Float, py: Float): Int {
        if (!visible || fade < 0.5f || isOpen) return 0
        val p = toDesign(px, py)
        if (!PILL.contains(p[0], p[1])) return 0
        return if (p[0] > 466f) 2 else if (p[0] > 408f) 1 else 3
    }
    /** zones in the open card: 1 prev, 2 pause, 3 next, 4 seek, 5 volume, 6 card, 7 outside. */
    fun cardHit(px: Float, py: Float): Int {
        val p = toDesign(px, py); val x = p[0]; val y = p[1]
        if (!CARD.contains(x, y)) return 7
        if (Math.abs(y - CY) < 60f) { if (Math.abs(x - 211f) < 65f) return 1; if (Math.abs(x - 374f) < 65f) return 2; if (Math.abs(x - 509f) < 65f) return 3 }
        if (Math.abs(y - SEEK_Y) < 34f && x > SEEK_L - 20f && x < SEEK_R + 20f) return 4
        if (Math.abs(y - VOL_Y) < 34f && x > VOL_L - 20f && x < VOL_R + 20f) return 5
        return 6
    }
    fun fracX(px: Float, l: Float, r: Float): Float = ((toDesign(px, 0f)[0] - l) / (r - l)).coerceIn(0f, 1f)

    // ---- drawing ----
    private val glassFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(62, 255, 255, 255) }
    private val glassEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f; color = Color.argb(160, 255, 255, 255) }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val dimP = Paint().apply { color = Color.BLACK }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(110, 255, 255, 255) }
    private val tTitle = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); textSize = 20f }
    private val tSub = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(225, 255, 255, 255); typeface = Typeface.create("sans-serif", Typeface.NORMAL); textSize = 18f }
    private val tBig = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); textSize = 34f }
    private val tBigSub = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(225, 255, 255, 255); textSize = 26f }
    private val tTime = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(220, 255, 255, 255); textSize = 20f }
    private val tri = Path()

    private fun drawArt(c: Canvas, r: RectF, rad: Float) {
        val p = artPaint
        if (p != null) { c.save(); c.translate(r.left, r.top); c.scale(r.width() / 460f, r.height() / 460f); c.drawRoundRect(0f, 0f, 460f, 460f, rad * 460f / r.width(), rad * 460f / r.width(), p); c.restore() }
        else { c.drawRoundRect(r, rad, rad, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, 255, 255, 255) }); val t = Paint(tBig).apply { textSize = r.width() * 0.5f; textAlign = Paint.Align.CENTER }; c.drawText("\u266A", r.centerX(), r.centerY() + r.width() * 0.17f, t) }
    }
    private fun pause(c: Canvas, cx: Float, cy: Float, hh: Float, w: Float, gap: Float) { c.drawRoundRect(cx - gap - w, cy - hh, cx - gap, cy + hh, w / 2, w / 2, white); c.drawRoundRect(cx + gap, cy - hh, cx + gap + w, cy + hh, w / 2, w / 2, white) }
    private fun playIcon(c: Canvas, cx: Float, cy: Float, s: Float) { tri.reset(); tri.moveTo(cx - s * 0.8f, cy - s); tri.lineTo(cx - s * 0.8f, cy + s); tri.lineTo(cx + s, cy); tri.close(); c.drawPath(tri, white) }
    private fun skip(c: Canvas, cx: Float, cy: Float, s: Float, dir: Int) {
        for (k in 0..1) { val x = cx + (k - 0.5f) * s * 1.0f * dir
            tri.reset()
            if (dir > 0) { tri.moveTo(x - s * 0.5f, cy - s); tri.lineTo(x - s * 0.5f, cy + s); tri.lineTo(x + s * 0.5f, cy) } else { tri.moveTo(x + s * 0.5f, cy - s); tri.lineTo(x + s * 0.5f, cy + s); tri.lineTo(x - s * 0.5f, cy) }
            tri.close(); c.drawPath(tri, white) }
    }

    override fun onDraw(c: Canvas) {
        if (ctrl == null) return
        c.save(); LockDesign.apply(c, width, height)
        val pa = ((1f - open) * fade * 255).toInt()
        if (pa > 4) {
            val sc = c.saveLayerAlpha(PILL.left - 4, PILL.top - 4, PILL.right + 4, PILL.bottom + 4, pa)
            LockAssets.blurPC?.let { val cp = Path(); cp.addRoundRect(PILL, 41f, 41f, Path.Direction.CW); c.save(); c.clipPath(cp); c.drawBitmap(it, null, RectF(0f, 0f, LockDesign.W, LockDesign.H), null); c.restore() }
            c.drawRoundRect(PILL, 41f, 41f, glassFill); c.drawRoundRect(PILL, 41f, 41f, glassEdge)
            drawArt(c, RectF(PILL.left + 11f, PILL.top + 10f, PILL.left + 73f, PILL.top + 72f), 14f)
            val tx = PILL.left + 86f; val mw = 408f - tx - 6f
            c.drawText(TextUtils.ellipsize(title, tTitle, mw, TextUtils.TruncateAt.END).toString(), tx, PILL.centerY() - 4f, tTitle)
            c.drawText(TextUtils.ellipsize(artist, tSub, mw, TextUtils.TruncateAt.END).toString(), tx, PILL.centerY() + 20f, tSub)
            if (playing) pause(c, 438f, PILL.centerY(), 14f, 7f, 3f) else playIcon(c, 438f, PILL.centerY(), 13f)
            skip(c, 497f, PILL.centerY(), 13f, 1); c.drawRoundRect(509f, PILL.centerY() - 13f, 514f, PILL.centerY() + 13f, 2f, 2f, white)
            c.restoreToCount(sc)
        }
        if (open > 0.01f) {
            val a = (open * 255).toInt()
            dimP.alpha = (open * 150).toInt(); c.drawRect(0f, 0f, LockDesign.W, LockDesign.H, dimP)
            val sc = c.saveLayerAlpha(0f, 0f, LockDesign.W, LockDesign.H, a)
            val dy = (1f - open) * 60f; c.translate(0f, dy)
            LockAssets.blurPC?.let { val cp = Path(); cp.addRoundRect(CARD, 60f, 60f, Path.Direction.CW); c.save(); c.clipPath(cp); c.drawBitmap(it, null, RectF(0f, -dy, LockDesign.W, LockDesign.H - dy), null); c.restore() }
            c.drawRoundRect(CARD, 60f, 60f, glassFill); c.drawRoundRect(CARD, 60f, 60f, glassEdge)
            c.drawRoundRect(320f, 350f, 400f, 358f, 4f, 4f, white)
            drawArt(c, ART, 40f)
            val mw = 460f
            c.drawText(TextUtils.ellipsize(title, tBig, mw, TextUtils.TruncateAt.END).toString(), 130f, 935f, tBig)
            c.drawText(TextUtils.ellipsize(artist, tBigSub, mw, TextUtils.TruncateAt.END).toString(), 130f, 980f, tBigSub)
            val f = if (durMs > 0) (curPos().toFloat() / durMs).coerceIn(0f, 1f) else 0f
            c.drawRoundRect(SEEK_L, SEEK_Y - 3f, SEEK_R, SEEK_Y + 3f, 3f, 3f, track)
            c.drawRoundRect(SEEK_L, SEEK_Y - 3f, SEEK_L + (SEEK_R - SEEK_L) * f, SEEK_Y + 3f, 3f, 3f, white)
            c.drawCircle(SEEK_L + (SEEK_R - SEEK_L) * f, SEEK_Y, 9f, white)
            c.drawText(fmt(curPos()), 130f, 1072f, tTime)
            tTime.textAlign = Paint.Align.RIGHT; c.drawText(if (durMs > 0) "-" + fmt(durMs - curPos()) else "", 590f, 1072f, tTime); tTime.textAlign = Paint.Align.LEFT
            skip(c, 211f, CY, 26f, -1); skip(c, 509f, CY, 26f, 1)
            if (playing) pause(c, 374f, CY, 34f, 19f, 8f) else playIcon(c, 376f, CY, 34f)
            val v = if (volDrag >= 0f) volDrag else volFrac()
            c.drawText("-", 126f, VOL_Y + 9f, tBig); c.drawText("+", 574f, VOL_Y + 10f, tBig)
            c.drawRoundRect(VOL_L, VOL_Y - 3f, VOL_R, VOL_Y + 3f, 3f, 3f, track)
            c.drawRoundRect(VOL_L, VOL_Y - 3f, VOL_L + (VOL_R - VOL_L) * v, VOL_Y + 3f, 3f, 3f, white)
            c.restoreToCount(sc)
        }
        c.restore()
    }
}
