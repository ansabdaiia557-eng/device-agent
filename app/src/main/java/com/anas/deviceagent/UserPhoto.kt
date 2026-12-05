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
        if (box == null) return "error: مقدرتش ألاقي شخص في الصورة، جرّب صورة حقيقية فيها شخص واضح"
        // A mask that came out as the whole picture is not a person. Applying it would
        // paste the entire photo over the clock, so it is refused instead.
        var covered = 0
        for (a in mask) if (a > 40) covered++
        val cov = covered.toFloat() / (W * H)
        val boxW = (box.right - box.left + 1).toFloat() / W
        val boxH = (box.bottom - box.top + 1).toFloat() / H
        if (cov > 0.55f || (boxW > 0.9f && boxH > 0.9f) || boxH > 0.95f)
            return "error: مقدرتش أفصل شخص عن الخلفية في الصورة دي (القص طلع الصورة كلها) فمش هحطها. " +
                "جرّب صورة حقيقية فيها شخص والخلفية باينة حواليه، وشاشة القفل زي ما هي"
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
        val inside = BooleanArray(W * H)
        for (y in 0 until H) {
            val inY = y >= y0 && y < y1
            val cy = ((y - dy) / k).toInt().coerceIn(0, H - 1)
            for (x in 0 until W) {
                val inX = x >= x0 && x < x1
                val cxx = ((x - dx) / k).toInt().coerceIn(0, W - 1)
                val i = y * W + x
                px[i] = cp[cy * W + cxx]
                alpha[i] = mask[cy * W + cxx]
                inside[i] = inX && inY
            }
        }
        // Whatever the photo no longer covers is filled from its own edge colour and
        // darkened outwards: no mirroring, no tiling, and never a repeat of the subject.
        fillBands(px, x0, x1, y0, y1)
        for (i in 0 until W * H) if (!inside[i]) alpha[i] = 0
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
            val i = y * W + x
            soft[i] = if (inside[i]) sum / cnt else 0
        }
        for (i in 0 until W * H) px[i] = (px[i] and 0x00FFFFFF) or (soft[i] shl 24)
        val framePx = IntArray(W * H)
        for (i in 0 until W * H) framePx[i] = (px[i] and 0x00FFFFFF) or (0xFF shl 24)
        val frameBmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        frameBmp.setPixels(framePx, 0, W, 0, 0, W, H)
        val cutBmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        cutBmp.setPixels(px, 0, W, 0, 0, W, H)
        return Pair(frameBmp, cutBmp)
    }

    private fun shade(c: Int, f: Float): Int {
        val r = (((c shr 16) and 255) * f).toInt().coerceIn(0, 255)
        val g = (((c shr 8) and 255) * f).toInt().coerceIn(0, 255)
        val b = ((c and 255) * f).toInt().coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or b
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        val r = (((a shr 16) and 255) * (1f - t) + ((b shr 16) and 255) * t).toInt().coerceIn(0, 255)
        val g = (((a shr 8) and 255) * (1f - t) + ((b shr 8) and 255) * t).toInt().coerceIn(0, 255)
        val bl = ((a and 255) * (1f - t) + (b and 255) * t).toInt().coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or bl
    }

    /** Average colour of the rows from r0 to r1, so a band never repeats the subject. */
    private fun stripColor(px: IntArray, r0: Int, r1: Int): Int {
        val a = Math.min(r0, r1).coerceIn(0, H - 1)
        val b = Math.max(r0, r1).coerceIn(0, H - 1)
        var r = 0L; var g = 0L; var bl = 0L; var n = 0L
        for (y in a..b) for (x in 0 until W) {
            val p = px[y * W + x]
            r += (p shr 16) and 255; g += (p shr 8) and 255; bl += p and 255; n++
        }
        if (n == 0L) return 0
        return (((r / n).toInt()) shl 16) or (((g / n).toInt()) shl 8) or ((bl / n).toInt())
    }

    /**
     * Fills the bands the photo does not reach with the average colour of its own edge,
     * darkened outwards and cross-faded into the photo. Nothing is mirrored or tiled, so
     * the subject can never be repeated.
     */
    private fun fillBands(px: IntArray, x0: Float, x1: Float, y0: Float, y1: Float) {
        val topEnd = y0.toInt().coerceIn(0, H)
        val botStart = y1.toInt().coerceIn(0, H)
        if (topEnd > 0) {
            val c = stripColor(px, topEnd, Math.min(H - 1, topEnd + 23))
            for (y in 0 until topEnd) {
                val col = shade(c, 0.35f + 0.65f * (y.toFloat() / topEnd))
                for (x in 0 until W) px[y * W + x] = col
            }
            for (i in 0 until 32) {
                val y = topEnd + i
                if (y >= H) break
                val t = 1f - i / 32f
                for (x in 0 until W) px[y * W + x] = mix(px[y * W + x], c, t)
            }
        }
        if (botStart < H) {
            val c = stripColor(px, Math.max(0, botStart - 24), botStart - 1)
            val span = Math.max(1, H - botStart)
            for (y in botStart until H) {
                val col = shade(c, 0.35f + 0.65f * ((H - 1 - y).toFloat() / span))
                for (x in 0 until W) px[y * W + x] = col
            }
            for (i in 0 until 32) {
                val y = botStart - 1 - i
                if (y < 0) break
                val t = 1f - i / 32f
                for (x in 0 until W) px[y * W + x] = mix(px[y * W + x], c, t)
            }
        }
        val leftEnd = x0.toInt().coerceIn(0, W)
        val rightStart = x1.toInt().coerceIn(0, W)
        if (leftEnd > 0 || rightStart < W) {
            for (y in 0 until H) {
                if (leftEnd > 0) {
                    var r = 0L; var g = 0L; var bl = 0L; var n = 0L
                    for (x in leftEnd until Math.min(W, leftEnd + 24)) {
                        val p = px[y * W + x]; r += (p shr 16) and 255; g += (p shr 8) and 255; bl += p and 255; n++
                    }
                    val c = if (n == 0L) 0 else (((r / n).toInt()) shl 16) or (((g / n).toInt()) shl 8) or ((bl / n).toInt())
                    for (x in 0 until leftEnd) px[y * W + x] = shade(c, 0.35f + 0.65f * (x.toFloat() / leftEnd))
                }
                if (rightStart < W) {
                    var r = 0L; var g = 0L; var bl = 0L; var n = 0L
                    for (x in Math.max(0, rightStart - 24) until rightStart) {
                        val p = px[y * W + x]; r += (p shr 16) and 255; g += (p shr 8) and 255; bl += p and 255; n++
                    }
                    val c = if (n == 0L) 0 else (((r / n).toInt()) shl 16) or (((g / n).toInt()) shl 8) or ((bl / n).toInt())
                    val span = Math.max(1, W - rightStart)
                    for (x in rightStart until W) px[y * W + x] = shade(c, 0.35f + 0.65f * ((W - 1 - x).toFloat() / span))
                }
            }
        }
    }

}
