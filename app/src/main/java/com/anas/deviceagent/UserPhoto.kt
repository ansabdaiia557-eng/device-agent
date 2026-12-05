package com.anas.deviceagent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.io.File

/**
 * The photo he picks for the lock screen, with the person cut out on the phone.
 *
 * Offline by design: the segmentation model is bundled inside the APK (ML Kit
 * selfie segmentation), so there is no download, no network and no account. The
 * image never leaves the device: it is written to this app's private filesDir,
 * nothing is bundled into the APK and nothing is uploaded.
 *
 * The picked photo is auto-fitted so the person lands at the same size and place
 * the lock screen was designed around, then the cut-out is made so the giant
 * clock passes behind him instead of over him.
 */
object UserPhoto {
    const val W = 720
    const val H = 1600
    private const val PHOTO = "user_photo.jpg"
    private const val CUT = "user_cut.webp"

    // the composition the lock screen is built around (design space, 720x1600)
    private const val PERSON_H = 881f
    private const val HEAD_TOP = 512f
    private const val CENTER_X = 356f
    private const val MAX_ZOOM = 3f

    fun photoFile(c: Context) = File(c.filesDir, PHOTO)
    fun cutFile(c: Context) = File(c.filesDir, CUT)
    fun exists(c: Context) = photoFile(c).length() > 0L && cutFile(c).length() > 0L

    fun photo(c: Context): Bitmap? = try {
        BitmapFactory.decodeFile(photoFile(c).absolutePath)
    } catch (e: Throwable) { null }

    fun cut(c: Context): Bitmap? = try {
        BitmapFactory.decodeFile(cutFile(c).absolutePath)
    } catch (e: Throwable) { null }

    fun state(c: Context): String =
        if (exists(c)) "صورتك الشخصية" else "مفيش صورة، شاشة القفل سودا"

    fun clear(c: Context): String {
        photoFile(c).delete()
        cutFile(c).delete()
        LockAssets.reset()
        return "ok: صورتك اتشالت من الموبايل، وشاشة القفل رجعت سودا زي الأول"
    }

    /**
     * Decodes the picked image, turns it upright, finds the person, fits him to the
     * lock composition and stores both the frame and his cut-out. Writes only after
     * the cut-out worked, so a failed cut never leaves a photo with no person layer.
     */
    fun set(c: Context, uri: Uri): String {
        val bytes = try { c.contentResolver.openInputStream(uri)!!.use { it.readBytes() } } catch (e: Throwable) {
            return "error: مقدرتش أقرا الصورة (${e.javaClass.simpleName})"
        }
        return process(c, bytes)
    }

    /** Same thing for a photo he attached in the agent chat: that file is already on the phone. */
    fun setPath(c: Context, path: String): String {
        val f = File(path)
        if (!f.exists() || f.length() == 0L) return "error: مفيش صورة على المسار ده"
        val bytes = try { f.readBytes() } catch (e: Throwable) {
            return "error: مقدرتش أقرا الصورة (${e.javaClass.simpleName})"
        }
        return process(c, bytes)
    }

    private fun process(c: Context, bytes: ByteArray): String {
        val src = try { upright(bytes) } catch (e: Throwable) {
            return "error: مقدرتش أقرا الصورة (${e.javaClass.simpleName})"
        }
        val cover = cover(src)
        val mask = try { segment(cover) } catch (e: Throwable) {
            return "error: القص محصلش (${e.javaClass.simpleName})"
        } ?: return "error: مالقيتش شخص في الصورة، جرّب صورة فيها شخص واضح"
        val box = personBox(mask)
        if (box == null) return "error: الشخص صغير أوي أو مش واضح في الصورة"
        val fitted = try { fit(cover, mask, box) } catch (e: Throwable) {
            return "error: التركيب فشل (${e.javaClass.simpleName})"
        }
        return try {
            photoFile(c).outputStream().use { fitted.first.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            cutFile(c).outputStream().use { fitted.second.compress(Bitmap.CompressFormat.WEBP, 95, it) }
            if (!exists(c)) return "error: الملفات مش موجودة بعد الحفظ"
            LockAssets.reset()
            "ok: صورتك بقت صورة القفل، والشخص اتقص وظبط مكانه على الموبايل · اقفل الشاشة وافتحها"
        } catch (e: Throwable) {
            "error: الحفظ فشل (${e.javaClass.simpleName})"
        }
    }

    /** Decodes with sampling and applies the EXIF rotation, so a gallery photo is never sideways. */
    private fun upright(bytes: ByteArray): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var ss = 1
        while (Math.max(bounds.outWidth, bounds.outHeight) / ss > 2400) ss *= 2
        var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = ss }) ?: throw IllegalStateException("decode")
        val rot = try {
            when (ExifInterface(java.io.ByteArrayInputStream(bytes))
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

    /** Centre cover crop to the lock frame, so the whole frame has photo pixels. */
    private fun cover(src: Bitmap): Bitmap {
        val s = Math.max(W.toFloat() / src.width, H.toFloat() / src.height)
        val sw = Math.max(W, Math.round(src.width * s))
        val sh = Math.max(H, Math.round(src.height * s))
        val scaled = if (sw == src.width && sh == src.height) src else Bitmap.createScaledBitmap(src, sw, sh, true)
        val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(out).drawBitmap(scaled, -((sw - W) / 2).toFloat(), -((sh - H) / 2).toFloat(),
            android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        if (scaled !== src) scaled.recycle()
        return out
    }

    /** Foreground confidence per pixel at full frame size, 0..255. */
    private fun segment(frame: Bitmap): IntArray? {
        val options = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .build()
        val seg = Segmentation.getClient(options)
        try {
            val m = Tasks.await(seg.process(InputImage.fromBitmap(frame, 0)))
            val buf = m.buffer.asFloatBuffer()
            val mw = m.width
            val mh = m.height
            if (mw <= 0 || mh <= 0) return null
            val out = IntArray(W * H)
            var kept = 0
            for (y in 0 until H) {
                val my = (y.toLong() * mh / H).toInt().coerceIn(0, mh - 1)
                for (x in 0 until W) {
                    val mx = (x.toLong() * mw / W).toInt().coerceIn(0, mw - 1)
                    val conf = buf.get(my * mw + mx)
                    // full inside, feathered across a narrow band so the edge is not a stair
                    val a = (((conf - 0.25f) / 0.35f).coerceIn(0f, 1f) * 255f).toInt()
                    out[y * W + x] = a
                    if (a > 8) kept++
                }
            }
            if (kept < W * H / 200) return null   // nothing person-sized in the frame
            return out
        } finally {
            try { seg.close() } catch (e: Throwable) {}
        }
    }

    private class Box(val top: Int, val bottom: Int, val left: Int, val right: Int)

    private fun personBox(mask: IntArray): Box? {
        var top = -1; var bottom = -1; var left = W; var right = -1
        for (y in 0 until H) for (x in 0 until W) {
            if (mask[y * W + x] <= 40) continue
            if (top < 0) top = y
            bottom = y
            if (x < left) left = x
            if (x > right) right = x
        }
        if (top < 0 || bottom - top < 120) return null
        return Box(top, bottom, left, right)
    }

    /**
     * Puts the person at the designed size and place without him touching anything:
     * scale so he is PERSON_H tall, head top at HEAD_TOP, centred at CENTER_X. The
     * photo is mirrored outwards where it no longer covers the frame, so the sky and
     * the ground continue instead of leaving black bands.
     */
    private fun fit(cover: Bitmap, mask: IntArray, box: Box): Pair<Bitmap, Bitmap> {
        val personH = (box.bottom - box.top + 1).toFloat()
        var k = PERSON_H / personH
        if (k > MAX_ZOOM) k = MAX_ZOOM
        val cx = (box.left + box.right) / 2f
        val dx = CENTER_X - k * cx
        val dy = HEAD_TOP - k * box.top
        val x0 = dx
        val x1 = dx + W * k
        val y0 = dy
        val y1 = dy + H * k
        val cp = IntArray(W * H)
        cover.getPixels(cp, 0, W, 0, 0, W, H)
        val px = IntArray(W * H)
        val alpha = IntArray(W * H)
        for (y in 0 until H) {
            var fy = y.toFloat()
            if (fy < y0) fy = 2f * y0 - fy else if (fy >= y1) fy = 2f * y1 - fy
            val cy = ((fy - dy) / k).toInt().coerceIn(0, H - 1)
            for (x in 0 until W) {
                var fx = x.toFloat()
                if (fx < x0) fx = 2f * x0 - fx else if (fx >= x1) fx = 2f * x1 - fx
                val cx2 = ((fx - dx) / k).toInt().coerceIn(0, W - 1)
                val i = y * W + x
                px[i] = cp[cy * W + cx2]
                alpha[i] = mask[cy * W + cx2]
            }
        }
        // 1px feather so the silhouette edge is smooth rather than stair-stepped
        val soft = IntArray(W * H)
        for (y in 0 until H) for (x in 0 until W) {
            var sum = 0
            var cnt = 0
            for (dyy in -1..1) {
                val yy = y + dyy
                if (yy < 0 || yy >= H) continue
                for (dxx in -1..1) {
                    val xx = x + dxx
                    if (xx < 0 || xx >= W) continue
                    sum += alpha[yy * W + xx]; cnt++
                }
            }
            soft[y * W + x] = sum / cnt
        }
        for (i in 0 until W * H) px[i] = (px[i] and 0x00FFFFFF) or (soft[i] shl 24)
        // frame: the fitted photo as it is shown behind the clock (fully opaque)
        val framePx = IntArray(W * H)
        for (i in 0 until W * H) framePx[i] = (px[i] and 0x00FFFFFF) or (0xFF shl 24)
        val frameBmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        frameBmp.setPixels(framePx, 0, W, 0, 0, W, H)
        val cutBmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        cutBmp.setPixels(px, 0, W, 0, 0, W, H)
        return Pair(frameBmp, cutBmp)
    }
}
