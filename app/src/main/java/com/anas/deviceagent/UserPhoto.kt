package com.anas.deviceagent

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.FloatBuffer

/**
 * The photo he picks for the lock screen, cut out on the phone.
 *
 * Only the person is kept. There is no background plate and no photo behind him: the
 * lock screen is the app's own dark surface, and he stands on it at the size and place
 * the lock screen was designed around, so the clock passes behind him. Nothing is
 * mirrored, tiled or repeated.
 *
 * Offline by design: two models ship inside the APK as assets and run through ONNX
 * Runtime on the device, in a chain. u2netp (Apache-2.0) gives the rough whole-body
 * mask, MODNet (Apache-2.0, portrait matting) refines the edges, hair and thin parts,
 * and a cleanup pass keeps only the biggest connected piece and fills holes. No
 * network, no account, no Play services download. The image never leaves the phone and
 * nothing about it is bundled into the APK.
 */
object UserPhoto {
    const val W = 720
    const val H = 1600
    private const val CUT = "user_cut.webp"
    private const val BG = "user_bg.webp"
    private const val GLASS = "user_glass.webp"      // light-blur of the background, for the clock
    private const val GLASSC = "user_glassc.webp"    // light-blur of background + him, for what sits in front
    // stage 1: rough person, stage 2: edges and hair, stage 3: cleanup. All on the phone.
    private const val MODEL_ROUGH = "u2netp.onnx"     // 4.6 MB, whole-body salient object
    private const val MODEL_EDGE = "modnet.onnx"      // 25.9 MB, portrait matting
    private const val S1 = 320
    private const val S2 = 512

    private const val BAD_CUT =
        "error: مقدرتش أقص الشخص من الصورة دي نضيف، فمش هحطها. شاشة القفل زي ما هي · " +
            "جرّب صورة فيها شخص واحد واضح والخلفية فاضية وراه"
    private const val REJECT_WHOLE =
        "مقدرتش أفصل شخص عن الخلفية في الصورة دي (القص طلع الصورة كلها) فمش هحطها. " +
            "شاشة القفل زي ما هي · جرّب صورة فيها شخص والخلفية باينة حواليه"

    /** Which photo the lock screen shows: the original baked one, or the one he picked. */
    private const val SRC = "photo_src"

    /**
     * True when the lock screen shows the photo that shipped with the app. Its cutout and its
     * glass plates are already made, so nothing runs: it is decoded and drawn as it was.
     */
    fun orig(c: Context): Boolean {
        val v = c.getSharedPreferences("prefs", Context.MODE_PRIVATE).getString(SRC, "")
        return if (v.isNullOrEmpty()) !exists(c) else v == "orig"
    }

    fun setOrig(c: Context, on: Boolean) {
        c.getSharedPreferences("prefs", Context.MODE_PRIVATE).edit()
            .putString(SRC, if (on) "orig" else "mine").apply()
        LockAssets.reset()
    }

    fun cutFile(c: Context) = File(c.filesDir, CUT)
    fun bgFile(c: Context) = File(c.filesDir, BG)

    fun glassFile(c: Context) = File(c.filesDir, GLASS)
    fun glasscFile(c: Context) = File(c.filesDir, GLASSC)

    fun glass(c: Context): Bitmap? = load(glassFile(c))
    fun glassc(c: Context): Bitmap? = load(glasscFile(c))
    private fun load(f: File): Bitmap? = try {
        if (f.length() > 0L) BitmapFactory.decodeFile(f.absolutePath) else null
    } catch (e: Throwable) { null }

    /** The blurred, darkened copy of the same photo that sits behind him. */
    fun bg(c: Context): Bitmap? = try {
        val f = bgFile(c)
        if (f.length() > 0L) BitmapFactory.decodeFile(f.absolutePath) else null
    } catch (e: Throwable) { null }
    fun exists(c: Context) = cutFile(c).length() > 0L

    fun cut(c: Context): Bitmap? = try {
        BitmapFactory.decodeFile(cutFile(c).absolutePath)
    } catch (e: Throwable) { null }

    fun state(c: Context): String = when {
        orig(c) -> "الصورة الأصلية، زي أول نسخة، من غير أي معالجة"
        exists(c) -> "الصورة اللي اخترتها، الشخص مقصوص ومتوسّط"
        else -> "مفيش صورة، شاشة القفل سودا"
    }

    /** Back to the original photo; the one he picked is forgotten. */
    fun clear(c: Context): String {
        cutFile(c).delete()
        bgFile(c).delete()
        glassFile(c).delete()
        glasscFile(c).delete()
        setOrig(c, true)
        return "ok: رجعت للصورة الأصلية اللي كانت في التطبيق، وصورتك اللي اخترتها اتشالت"
    }

    /** A photo picked from the gallery. */
    fun set(c: Context, uri: Uri): String {
        val bytes = try { c.contentResolver.openInputStream(uri)!!.use { it.readBytes() } } catch (e: Throwable) {
            return "error: مقدرتش أقرا الصورة (${e.javaClass.simpleName})"
        }
        return done(c, process(c, bytes))
    }

    /** A photo he attached in the agent chat: that file is already on the phone. */
    fun setPath(c: Context, path: String): String {
        val f = File(path)
        if (!f.exists() || f.length() == 0L) return "error: مفيش صورة على المسار ده"
        val bytes = try { f.readBytes() } catch (e: Throwable) {
            return "error: مقدرتش أقرا الصورة (${e.javaClass.simpleName})"
        }
        return done(c, process(c, bytes))
    }

    /** A picked photo that went through is the one on the lock screen from now on. */
    private fun done(c: Context, r: String): String {
        if (r.startsWith("ok")) setOrig(c, false)
        return r
    }

    private fun process(c: Context, bytes: ByteArray): String {
        val work = try { upright(bytes) } catch (e: Throwable) {
            return "error: مقدرتش أقرا الصورة (${e.javaClass.simpleName})"
        }
        val cut = try { chain(c, work) } catch (e: Throwable) {
            return "error: القص محصلش (${e.javaClass.simpleName}: ${e.message?.take(60)})"
        } ?: return BAD_CUT
        val mask = cut.alpha
        // Stage three found something that was not him attached to the mask.
        if (cut.junk > 0.03f)
            return "error: القص لقط حتت مش من الشخص (${(cut.junk * 100).toInt()}% من القص) فمش هحطها. " +
                "شاشة القفل زي ما هي · جرّب صورة الخلفية فيها فاضية وراه"

        // A mask that came out as the whole picture is not a person: refuse it rather
        // than pasting the entire photo over the clock.
        var covered = 0
        for (v in mask) if (v > 0.5f) covered++
        val cov = covered.toFloat() / (S2 * S2)
        var mx0 = S2; var my0 = S2; var mx1 = -1; var my1 = -1
        for (my in 0 until S2) for (mx in 0 until S2) {
            if (mask[my * S2 + mx] <= 0.5f) continue
            if (mx < mx0) mx0 = mx
            if (mx > mx1) mx1 = mx
            if (my < my0) my0 = my
            if (my > my1) my1 = my
        }
        if (mx1 < 0) return "error: مقدرتش ألاقي شخص في الصورة، جرّب صورة حقيقية فيها شخص واضح"
        val boxW = (mx1 - mx0 + 1).toFloat() / S2
        val boxH = (my1 - my0 + 1).toFloat() / S2
        if (cov > 0.55f || (boxW > 0.9f && boxH > 0.9f) || boxH > 0.95f)
            return "error: مقدرتش أفصل شخص عن الخلفية في الصورة دي (القص طلع الصورة كلها) فمش هحطها. " +
                "جرّب صورة حقيقية فيها شخص والخلفية باينة حواليه، وشاشة القفل زي ما هي"

        val pl = try { place(work, mx0, mx1) } catch (e: Throwable) { Place(1f, 0f, 0f) }
        val layer = try { fit(work, mask, pl) } catch (e: Throwable) {
            return "error: التركيب فشل (${e.javaClass.simpleName})"
        }
        // Final checker: the finished layer is measured before anything is applied.
        verify(layer)?.let { return it }
        return try {
            cutFile(c).outputStream().use { layer.compress(Bitmap.CompressFormat.WEBP, 95, it) }
            if (!exists(c)) return "error: الملف مش موجود بعد الحفظ"
            try {
                val bgp = plate(work, pl)
                bgFile(c).outputStream().use { o -> bgp.compress(Bitmap.CompressFormat.WEBP, 90, o) }
                // the liquid glass samples a pre-blurred copy of what is behind it, so the
                // plates are made here, from this photo, and kept next to it
                glassFile(c).outputStream().use { o -> small(bgp).compress(Bitmap.CompressFormat.WEBP, 88, o) }
                val comp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
                Canvas(comp).apply { drawBitmap(bgp, 0f, 0f, null); drawBitmap(layer, 0f, 0f, null) }
                glasscFile(c).outputStream().use { o -> small(comp).compress(Bitmap.CompressFormat.WEBP, 88, o) }
                if (comp !== bgp && comp !== layer) comp.recycle()
            } catch (e: Throwable) { bgFile(c).delete(); glassFile(c).delete(); glasscFile(c).delete() }
            LockAssets.reset()
            "ok: صورتك بقت صورة القفل، والشخص اتقص على الموبايل · اقفل الشاشة وافتحها"
        } catch (e: Throwable) {
            "error: الحفظ فشل (${e.javaClass.simpleName})"
        }
    }

    /** One transform shared by the background and the person layer, so they always line up. */
    private class Place(val s: Float, val dx: Float, val dy: Float)

    /**
     * Where the photo sits in the frame: scaled just enough to cover it, then shifted so the
     * person's own centre lands on the middle of the screen. The shift never leaves the photo,
     * so the frame is filled by the photo alone: no filler, no stretching, nothing repeated.
     * Vertically it stays centred.
     */
    private fun place(work: Bitmap, mx0: Int, mx1: Int): Place {
        val ww = work.width.toFloat()
        val wh = work.height.toFloat()
        val s = Math.max(W / ww, H / wh)          // cover the frame, nothing more
        val cx = (((mx0 + mx1) / 2f) + 0.5f) * (ww / S2)
        // the offset that puts his own centre in the middle of the screen, kept inside the
        // photo so the frame is only ever filled with the photo itself
        var dx = W / 2f - s * cx
        val lo = W - ww * s
        if (lo > 0f) dx = 0f else dx = dx.coerceIn(lo, 0f)
        return Place(s, dx, (H - wh * s) / 2f)
    }

    /**
     * The background: the same photo, sharp, cropped to cover the frame the natural way
     * (centred, no tiling, no mirroring), dimmed only in this layer so the white clock
     * and the capsule stay readable. The person layer is cut with the very same mapping,
     * so he lands exactly where he already is in the background: one sharp picture, with
     * the clock passing behind him.
     */
    private fun plate(work: Bitmap, pl: Place): Bitmap {
        val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val s = pl.s
        val dw = work.width * s
        val dh = work.height * s
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        cv.drawBitmap(work, null, RectF(pl.dx, pl.dy, pl.dx + dw, pl.dy + dh), p)
        // darken this layer only, never what is drawn above it
        p.colorFilter = PorterDuffColorFilter(Color.rgb(150, 154, 162), PorterDuff.Mode.MULTIPLY)
        p.shader = LinearGradient(0f, 0f, 0f, H * 0.62f,
            Color.argb(120, 0, 0, 0), Color.argb(0, 0, 0, 0), Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, W.toFloat(), H.toFloat(), p)
        p.colorFilter = null
        p.shader = null
        return out
    }

    /**
     * The glass plates: a small downsample (240 wide, the design's full frame), then a box
     * blur of radius 5 twice. Drawn scaled back up by the glass, so it is aligned with the
     * design space and costs one bitmap draw per surface.
     */
    private fun small(src: Bitmap): Bitmap {
        val sc = Math.max(1, src.width / 240)
        val w = Math.max(8, src.width / sc)
        val h = Math.max(8, src.height / sc)
        var a = IntArray(w * h)
        Bitmap.createScaledBitmap(src, w, h, true).getPixels(a, 0, w, 0, 0, w, h)
        var b = IntArray(w * h)
        val r = 5
        repeat(2) {
            for (y in 0 until h) for (x in 0 until w) {
                var sr = 0; var sg = 0; var sb = 0; var n = 0
                for (k in -r..r) {
                    val q = a[y * w + (x + k).coerceIn(0, w - 1)]
                    sr += (q shr 16) and 255; sg += (q shr 8) and 255; sb += q and 255; n++
                }
                b[y * w + x] = (0xFF shl 24) or ((sr / n) shl 16) or ((sg / n) shl 8) or (sb / n)
            }
            val t = a; a = b; b = t
            for (y in 0 until h) for (x in 0 until w) {
                var sr = 0; var sg = 0; var sb = 0; var n = 0
                for (k in -r..r) {
                    val q = a[(y + k).coerceIn(0, h - 1) * w + x]
                    sr += (q shr 16) and 255; sg += (q shr 8) and 255; sb += q and 255; n++
                }
                b[y * w + x] = (0xFF shl 24) or ((sr / n) shl 16) or ((sg / n) shl 8) or (sb / n)
            }
            val t2 = a; a = b; b = t2
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(a, 0, w, 0, 0, w, h)
        return out
    }

    /** Decodes, applies the EXIF rotation and keeps it small enough to work on. */
    private fun upright(bytes: ByteArray): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var ss = 1
        while (Math.max(bounds.outWidth, bounds.outHeight) / ss > 1600) ss *= 2
        var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = ss }) ?: throw IllegalStateException("decode")
        val rot = try {
            when (ExifInterface(ByteArrayInputStream(bytes))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } catch (e: Throwable) { 0 }
        if (rot != 0) {
            val m = Matrix().apply { postRotate(rot.toFloat()) }
            val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (r !== bmp) bmp.recycle()
            bmp = r
        }
        return bmp
    }

    /** Runs one model on one square input and returns its single output channel. */
    private fun infer(c: Context, asset: String, size: Int, src: Bitmap,
                      mean: FloatArray, std: FloatArray, minMax: Boolean): FloatArray {
        val small = Bitmap.createScaledBitmap(src, size, size, true)
        val px = IntArray(size * size)
        small.getPixels(px, 0, size, 0, 0, size, size)
        if (small !== src) small.recycle()
        val n = size * size
        val input = FloatArray(3 * n)
        for (i in 0 until n) {
            val p = px[i]
            input[i] = (((p shr 16) and 255) / 255f - mean[0]) / std[0]
            input[n + i] = (((p shr 8) and 255) / 255f - mean[1]) / std[1]
            input[2 * n + i] = ((p and 255) / 255f - mean[2]) / std[2]
        }
        val env = OrtEnvironment.getEnvironment()
        var session: OrtSession? = null
        var tensor: OnnxTensor? = null
        var result: OrtSession.Result? = null
        try {
            val modelBytes = c.assets.open(asset).use { it.readBytes() }
            session = env.createSession(modelBytes, OrtSession.SessionOptions())
            tensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, size.toLong(), size.toLong()))
            result = session.run(mapOf(session.inputNames.iterator().next() to tensor))
            val raw = FloatArray(n)
            (result.get(0) as OnnxTensor).floatBuffer.get(raw)
            if (minMax) {
                var mi = Float.MAX_VALUE
                var ma = -Float.MAX_VALUE
                for (v in raw) { if (v < mi) mi = v; if (v > ma) ma = v }
                val span = if (ma - mi < 1e-6f) 1f else ma - mi
                for (i in raw.indices) raw[i] = ((raw[i] - mi) / span).coerceIn(0f, 1f)
            } else {
                for (i in raw.indices) raw[i] = raw[i].coerceIn(0f, 1f)
            }
            return raw
        } finally {
            try { result?.close() } catch (e: Throwable) {}
            try { tensor?.close() } catch (e: Throwable) {}
            try { session?.close() } catch (e: Throwable) {}
        }
    }

    /**
     * The chain, all offline on the phone:
     *  1. u2netp (320) gives the rough whole-body mask and the region the subject lives in;
     *  2. MODNet (512) gives a soft matte for the edges, hair and thin parts;
     *  3. the two are combined, then a cleanup pass keeps only the biggest connected
     *     piece (this is what throws away a bright roof line or a drain grate that a
     *     single model grabbed), fills holes inside the person and drops stray specks.
     */
    private class Cut(val alpha: FloatArray, val junk: Float)

    private fun chain(c: Context, src: Bitmap): Cut? {
        val rough = infer(c, MODEL_ROUGH, S1, src,
            floatArrayOf(0.485f, 0.456f, 0.406f), floatArrayOf(0.229f, 0.224f, 0.225f), true)
        // the rough mask, at the finer resolution, used only to say where the subject is
        val gate = BooleanArray(S2 * S2)
        for (y in 0 until S2) {
            val sy = y * S1 / S2
            for (x in 0 until S2) {
                if (rough[sy * S1 + x * S1 / S2] > 0.4f) gate[y * S2 + x] = true
            }
        }
        for (pass in 0 until 3) {                       // a few pixels of slack so edges are not clipped
            val prev = gate.copyOf()
            for (y in 0 until S2) for (x in 0 until S2) {
                if (prev[y * S2 + x]) continue
                var hit = false
                if (x > 0 && prev[y * S2 + x - 1]) hit = true
                if (!hit && x < S2 - 1 && prev[y * S2 + x + 1]) hit = true
                if (!hit && y > 0 && prev[(y - 1) * S2 + x]) hit = true
                if (!hit && y < S2 - 1 && prev[(y + 1) * S2 + x]) hit = true
                if (hit) gate[y * S2 + x] = true
            }
        }
        val fine = infer(c, MODEL_EDGE, S2, src,
            floatArrayOf(0.5f, 0.5f, 0.5f), floatArrayOf(0.5f, 0.5f, 0.5f), false)
        val a = FloatArray(S2 * S2)
        for (i in a.indices) a[i] = if (gate[i]) fine[i] else 0f
        return clean(a, S2)
    }

    /** Keeps the biggest connected piece, fills the holes inside it, drops the rest. */
    private fun clean(a: FloatArray, size: Int): Cut {
        val n = size * size
        val solid = BooleanArray(n)
        for (i in 0 until n) solid[i] = a[i] > 0.5f
        val label = IntArray(n)
        val stack = IntArray(n)
        var best = 0
        var bestCount = 0
        var cur = 0
        for (start in 0 until n) {
            if (!solid[start] || label[start] != 0) continue
            cur++
            var sp = 0
            stack[sp++] = start
            label[start] = cur
            var count = 0
            while (sp > 0) {
                val p = stack[--sp]
                count++
                val x = p % size
                val y = p / size
                if (x > 0 && solid[p - 1] && label[p - 1] == 0) { label[p - 1] = cur; stack[sp++] = p - 1 }
                if (x < size - 1 && solid[p + 1] && label[p + 1] == 0) { label[p + 1] = cur; stack[sp++] = p + 1 }
                if (y > 0 && solid[p - size] && label[p - size] == 0) { label[p - size] = cur; stack[sp++] = p - size }
                if (y < size - 1 && solid[p + size] && label[p + size] == 0) { label[p + size] = cur; stack[sp++] = p + size }
            }
            if (count > bestCount) { bestCount = count; best = cur }
        }
        if (best == 0) return Cut(FloatArray(n), 1f)
        val keep = BooleanArray(n)
        for (i in 0 until n) keep[i] = label[i] == best
        // holes: everything not reachable from the border without crossing the person
        val outside = BooleanArray(n)
        var sp = 0
        for (x in 0 until size) {
            if (!keep[x] && !outside[x]) { outside[x] = true; stack[sp++] = x }
            val b = (size - 1) * size + x
            if (!keep[b] && !outside[b]) { outside[b] = true; stack[sp++] = b }
        }
        for (y in 0 until size) {
            if (!keep[y * size] && !outside[y * size]) { outside[y * size] = true; stack[sp++] = y * size }
            val b = y * size + size - 1
            if (!keep[b] && !outside[b]) { outside[b] = true; stack[sp++] = b }
        }
        while (sp > 0) {
            val p = stack[--sp]
            val x = p % size
            val y = p / size
            if (x > 0 && !keep[p - 1] && !outside[p - 1]) { outside[p - 1] = true; stack[sp++] = p - 1 }
            if (x < size - 1 && !keep[p + 1] && !outside[p + 1]) { outside[p + 1] = true; stack[sp++] = p + 1 }
            if (y > 0 && !keep[p - size] && !outside[p - size]) { outside[p - size] = true; stack[sp++] = p - size }
            if (y < size - 1 && !keep[p + size] && !outside[p + size]) { outside[p + size] = true; stack[sp++] = p + size }
        }
        val out = FloatArray(n)
        var solidCount = 0
        var keptCount = 0
        var filled = 0
        for (i in 0 until n) {
            if (solid[i]) solidCount++
            if (keep[i]) { out[i] = a[i]; keptCount++ }
            else if (!outside[i]) { out[i] = 0.9f; filled++ }   // a hole inside him is him
        }
        val junk = if (solidCount == 0) 1f else (solidCount - keptCount - filled).toFloat() / solidCount
        return Cut(out, junk)
    }

    /**
     * Final checker. It is not another model: it measures the finished person layer with
     * plain arithmetic on the alpha channel, on the device, before the photo is applied.
     * It catches an empty cut, a cut that is nearly the whole frame, a cut that cannot be
     * one standing person, and leftover pieces that are not part of him.
     * Returns null when the layer is fine, or the message to show instead of applying it.
     */
    private fun verify(layer: Bitmap): String? {
        val px = IntArray(W * H)
        layer.getPixels(px, 0, W, 0, 0, W, H)
        val solid = BooleanArray(W * H)
        var kept = 0
        var x0 = W; var y0 = H; var x1 = -1; var y1 = -1
        for (y in 0 until H) for (x in 0 until W) {
            if ((px[y * W + x] ushr 24) <= 40) continue
            solid[y * W + x] = true
            kept++
            if (x < x0) x0 = x
            if (x > x1) x1 = x
            if (y < y0) y0 = y
            if (y > y1) y1 = y
        }
        val cov = kept.toFloat() / (W * H)
        if (kept < 2000 || cov < 0.01f) return BAD_CUT
        if (cov > 0.55f) return "error: " + REJECT_WHOLE
        val bw = (x1 - x0 + 1).toFloat()
        val bh = (y1 - y0 + 1).toFloat()
        if (bw / W > 0.9f && bh / H > 0.9f) return "error: " + REJECT_WHOLE
        // a standing person is clearly taller than wide, and does not fill his box like a slab
        if (bh / bw < 1.1f || bh / bw > 9f) return "error: " + REJECT_WHOLE
        val solidity = kept / (bw * bh)
        if (solidity > 0.92f) return "error: " + REJECT_WHOLE
        // more than one big piece means several things were cut, not one person
        val label = IntArray(W * H)
        val stack = IntArray(W * H)
        var pieces = 0
        for (start in 0 until W * H) {
            if (!solid[start] || label[start] != 0) continue
            var sp = 0
            stack[sp++] = start
            label[start] = 1
            var count = 0
            while (sp > 0) {
                val p = stack[--sp]
                count++
                val x = p % W
                val y = p / W
                if (x > 0 && solid[p - 1] && label[p - 1] == 0) { label[p - 1] = 1; stack[sp++] = p - 1 }
                if (x < W - 1 && solid[p + 1] && label[p + 1] == 0) { label[p + 1] = 1; stack[sp++] = p + 1 }
                if (y > 0 && solid[p - W] && label[p - W] == 0) { label[p - W] = 1; stack[sp++] = p - W }
                if (y < H - 1 && solid[p + W] && label[p + W] == 0) { label[p + W] = 1; stack[sp++] = p + W }
            }
            if (count > kept * 0.02f) pieces++
        }
        if (pieces > 1)
            return "error: القص طلع أكتر من حتة واحدة، يعني مش شخص واحد نضيف، فمش هحطه. " +
                "شاشة القفل زي ما هي · جرّب صورة فيها شخص واحد والخلفية فاضية"
        return null
    }

    private fun sampleMask(mask: FloatArray, mx: Float, my: Float): Float {
        val x = mx.coerceIn(0f, S2 - 1.001f)
        val y = my.coerceIn(0f, S2 - 1.001f)
        val x0 = x.toInt(); val y0 = y.toInt()
        val fx = x - x0; val fy = y - y0
        val x1 = Math.min(S2 - 1, x0 + 1); val y1 = Math.min(S2 - 1, y0 + 1)
        val a = mask[y0 * S2 + x0] * (1 - fx) + mask[y0 * S2 + x1] * fx
        val b = mask[y1 * S2 + x0] * (1 - fx) + mask[y1 * S2 + x1] * fx
        return a * (1 - fy) + b * fy
    }

    /**
     * Builds the person layer with exactly the mapping the background uses (cover, centred),
     * so the sharp person sits precisely over himself in the background.
     */
    private fun fit(work: Bitmap, mask: FloatArray, pl: Place): Bitmap {
        val ww = work.width
        val wh = work.height
        val s = pl.s
        val dx = pl.dx
        val dy = pl.dy
        val src = IntArray(ww * wh)
        work.getPixels(src, 0, ww, 0, 0, ww, wh)
        val out = IntArray(W * H)
        val mxs = S2.toFloat() / ww
        val mys = S2.toFloat() / wh
        for (y in 0 until H) {
            val wy = (y - dy) / s
            for (x in 0 until W) {
                val wx = (x - dx) / s
                val i = y * W + x
                if (wx < 0f || wy < 0f || wx >= ww || wy >= wh) { out[i] = 0; continue }
                val a = (sampleMask(mask, wx * mxs, wy * mys) * 255f).toInt().coerceIn(0, 255)
                if (a < 6) { out[i] = 0; continue }
                val rgb = src[wy.toInt() * ww + wx.toInt()]
                out[i] = (a shl 24) or (rgb and 0x00FFFFFF)
            }
        }
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        bmp.setPixels(out, 0, W, 0, 0, W, H)
        return bmp
    }
}
