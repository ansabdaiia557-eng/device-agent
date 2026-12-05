package com.anas.deviceagent

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
 * Offline by design: u2netp (Apache-2.0, whole-body salient-object segmentation) ships
 * inside the APK as an asset and runs through ONNX Runtime on the device. No network,
 * no account, no Play services download. The image never leaves the phone and nothing
 * about it is bundled into the APK.
 */
object UserPhoto {
    const val W = 720
    const val H = 1600
    private const val CUT = "user_cut.webp"
    private const val MODEL = "u2netp.onnx"
    private const val S = 320            // model input size

    // the composition the lock screen is built around (design space, 720x1600)
    private const val PERSON_H = 881f
    private const val HEAD_TOP = 512f
    private const val CENTER_X = 356f
    private const val MAX_ZOOM = 3f

    fun cutFile(c: Context) = File(c.filesDir, CUT)
    fun exists(c: Context) = cutFile(c).length() > 0L

    fun cut(c: Context): Bitmap? = try {
        BitmapFactory.decodeFile(cutFile(c).absolutePath)
    } catch (e: Throwable) { null }

    fun state(c: Context): String =
        if (exists(c)) "صورتك الشخصية على خلفية سودا" else "مفيش صورة، شاشة القفل سودا"

    fun clear(c: Context): String {
        cutFile(c).delete()
        LockAssets.reset()
        return "ok: صورتك اتشالت من الموبايل، وشاشة القفل رجعت سودا زي الأول"
    }

    /** A photo picked from the gallery. */
    fun set(c: Context, uri: Uri): String {
        val bytes = try { c.contentResolver.openInputStream(uri)!!.use { it.readBytes() } } catch (e: Throwable) {
            return "error: مقدرتش أقرا الصورة (${e.javaClass.simpleName})"
        }
        return process(c, bytes)
    }

    /** A photo he attached in the agent chat: that file is already on the phone. */
    fun setPath(c: Context, path: String): String {
        val f = File(path)
        if (!f.exists() || f.length() == 0L) return "error: مفيش صورة على المسار ده"
        val bytes = try { f.readBytes() } catch (e: Throwable) {
            return "error: مقدرتش أقرا الصورة (${e.javaClass.simpleName})"
        }
        return process(c, bytes)
    }

    private fun process(c: Context, bytes: ByteArray): String {
        val work = try { upright(bytes) } catch (e: Throwable) {
            return "error: مقدرتش أقرا الصورة (${e.javaClass.simpleName})"
        }
        val mask = try { segment(c, work) } catch (e: Throwable) {
            return "error: القص محصلش (${e.javaClass.simpleName}: ${e.message?.take(60)})"
        } ?: return "error: مالقيتش شخص في الصورة، جرّب صورة حقيقية فيها شخص واضح"

        // A mask that came out as the whole picture is not a person: refuse it rather
        // than pasting the entire photo over the clock.
        var covered = 0
        for (v in mask) if (v > 0.5f) covered++
        val cov = covered.toFloat() / (S * S)
        var mx0 = S; var my0 = S; var mx1 = -1; var my1 = -1
        for (my in 0 until S) for (mx in 0 until S) {
            if (mask[my * S + mx] <= 0.5f) continue
            if (mx < mx0) mx0 = mx
            if (mx > mx1) mx1 = mx
            if (my < my0) my0 = my
            if (my > my1) my1 = my
        }
        if (mx1 < 0) return "error: مقدرتش ألاقي شخص في الصورة، جرّب صورة حقيقية فيها شخص واضح"
        val boxW = (mx1 - mx0 + 1).toFloat() / S
        val boxH = (my1 - my0 + 1).toFloat() / S
        if (cov > 0.55f || (boxW > 0.9f && boxH > 0.9f) || boxH > 0.95f)
            return "error: مقدرتش أفصل شخص عن الخلفية في الصورة دي (القص طلع الصورة كلها) فمش هحطها. " +
                "جرّب صورة حقيقية فيها شخص والخلفية باينة حواليه، وشاشة القفل زي ما هي"

        val layer = try { fit(work, mask, mx0, my0, mx1, my1) } catch (e: Throwable) {
            return "error: التركيب فشل (${e.javaClass.simpleName})"
        }
        return try {
            cutFile(c).outputStream().use { layer.compress(Bitmap.CompressFormat.WEBP, 95, it) }
            if (!exists(c)) return "error: الملف مش موجود بعد الحفظ"
            LockAssets.reset()
            "ok: صورتك بقت صورة القفل، والشخص اتقص على الموبايل · اقفل الشاشة وافتحها"
        } catch (e: Throwable) {
            "error: الحفظ فشل (${e.javaClass.simpleName})"
        }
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

    /** u2netp on the device: 320x320 RGB, ImageNet normalisation, min-max normalised single-channel output. */
    private fun segment(c: Context, src: Bitmap): FloatArray? {
        val small = Bitmap.createScaledBitmap(src, S, S, true)
        val px = IntArray(S * S)
        small.getPixels(px, 0, S, 0, 0, S, S)
        if (small !== src) small.recycle()
        val mean = floatArrayOf(0.485f, 0.456f, 0.406f)
        val std = floatArrayOf(0.229f, 0.224f, 0.225f)
        val input = FloatArray(3 * S * S)
        for (i in 0 until S * S) {
            val p = px[i]
            input[i] = (((p shr 16) and 255) / 255f - mean[0]) / std[0]
            input[S * S + i] = (((p shr 8) and 255) / 255f - mean[1]) / std[1]
            input[2 * S * S + i] = ((p and 255) / 255f - mean[2]) / std[2]
        }
        val env = OrtEnvironment.getEnvironment()
        var session: OrtSession? = null
        var tensor: OnnxTensor? = null
        var result: OrtSession.Result? = null
        try {
            val modelBytes = c.assets.open(MODEL).use { it.readBytes() }
            session = env.createSession(modelBytes, OrtSession.SessionOptions())
            tensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, S.toLong(), S.toLong()))
            result = session.run(mapOf(session.inputNames.iterator().next() to tensor))
            val out = (result.get(0) as OnnxTensor).floatBuffer
            val raw = FloatArray(S * S)
            out.get(raw)
            var mi = Float.MAX_VALUE
            var ma = -Float.MAX_VALUE
            for (v in raw) { if (v < mi) mi = v; if (v > ma) ma = v }
            val span = if (ma - mi < 1e-6f) 1f else ma - mi
            for (i in raw.indices) raw[i] = ((raw[i] - mi) / span).coerceIn(0f, 1f)
            return raw
        } finally {
            try { result?.close() } catch (e: Throwable) {}
            try { tensor?.close() } catch (e: Throwable) {}
            try { session?.close() } catch (e: Throwable) {}
        }
    }

    private fun sampleMask(mask: FloatArray, mx: Float, my: Float): Float {
        val x = mx.coerceIn(0f, S - 1.001f)
        val y = my.coerceIn(0f, S - 1.001f)
        val x0 = x.toInt(); val y0 = y.toInt()
        val fx = x - x0; val fy = y - y0
        val x1 = Math.min(S - 1, x0 + 1); val y1 = Math.min(S - 1, y0 + 1)
        val a = mask[y0 * S + x0] * (1 - fx) + mask[y0 * S + x1] * fx
        val b = mask[y1 * S + x0] * (1 - fx) + mask[y1 * S + x1] * fx
        return a * (1 - fy) + b * fy
    }

    /**
     * Builds the person layer: his own pixels at the designed size and place, the mask as
     * alpha, everything else fully transparent. No background, nothing repeated.
     */
    private fun fit(work: Bitmap, mask: FloatArray, mx0: Int, my0: Int, mx1: Int, my1: Int): Bitmap {
        val ww = work.width
        val wh = work.height
        val sx = ww.toFloat() / S
        val sy = wh.toFloat() / S
        val personH = (my1 - my0 + 1) * sy
        var k = PERSON_H / personH
        if (k > MAX_ZOOM) k = MAX_ZOOM
        val cx = ((mx0 + mx1) / 2f + 0.5f) * sx
        val top = my0 * sy
        val dx = CENTER_X - k * cx
        val dy = HEAD_TOP - k * top
        val src = IntArray(ww * wh)
        work.getPixels(src, 0, ww, 0, 0, ww, wh)
        val out = IntArray(W * H)
        for (y in 0 until H) {
            val wy = (y - dy) / k
            val myf = wy / sy
            for (x in 0 until W) {
                val wx = (x - dx) / k
                val i = y * W + x
                if (wx < 0f || wy < 0f || wx >= ww || wy >= wh) { out[i] = 0; continue }
                val a = (sampleMask(mask, wx / sx, myf) * 255f).toInt().coerceIn(0, 255)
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
