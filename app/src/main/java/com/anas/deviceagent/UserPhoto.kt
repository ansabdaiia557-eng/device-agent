package com.anas.deviceagent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import java.io.File

/**
 * The photo he picks for the lock screen, with the person cut out on the phone.
 *
 * The image never leaves the device: it is written to this app's private
 * filesDir, nothing is bundled into the APK and nothing is uploaded. The
 * cut-out is made with ML Kit subject segmentation, so the giant clock can
 * pass behind him instead of over him.
 */
object UserPhoto {
    const val W = 720
    const val H = 1600
    private const val PHOTO = "user_photo.jpg"
    private const val CUT = "user_cut.webp"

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
        if (exists(c)) "صورتك الشخصية" else "الصورة الأصلية اللي جوه التطبيق"

    fun clear(c: Context): String {
        photoFile(c).delete()
        cutFile(c).delete()
        LockAssets.reset()
        return "ok: رجعت الصورة الأصلية، وصورتك اتشالت من الموبايل"
    }

    /**
     * Turns the picked image upright, crops it to the lock frame, cuts the person
     * out and stores both parts. Writes only after the cut-out worked, so a failed
     * cut never leaves a photo with no person layer behind it.
     */
    fun set(c: Context, uri: Uri): String {
        val frame = try { frame(c, uri) } catch (e: Throwable) {
            return "error: مقدرتش أقرا الصورة (${e.javaClass.simpleName})"
        }
        val cut = try { cutout(frame) } catch (e: Throwable) {
            val m = (e.message ?: "").lowercase()
            return if (m.contains("module") || m.contains("download"))
                "error: موديل القص لسه بينزّل من خدمات جوجل بلاي، خلّي النت شغال وجرّب تاني بعد شوية"
            else "error: القص محصلش (${e.javaClass.simpleName})"
        } ?: return "error: مالقيتش شخص واضح في الصورة، جرّب صورة فيها شخص في النص"
        return try {
            photoFile(c).outputStream().use { frame.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            cutFile(c).outputStream().use { cut.compress(Bitmap.CompressFormat.WEBP, 95, it) }
            if (!exists(c)) return "error: الملفات مش موجودة بعد الحفظ"
            LockAssets.reset()
            "ok: صورتك بقت صورة القفل، والشخص اتقص على الموبايل · اقفل الشاشة وافتحها"
        } catch (e: Throwable) {
            "error: الحفظ فشل (${e.javaClass.simpleName})"
        }
    }

    /** Decodes, uprights and cover-crops to exactly 720x1600, the lock design frame. */
    private fun frame(c: Context, uri: Uri): Bitmap {
        val bytes = c.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var ss = 1
        while (Math.max(bounds.outWidth, bounds.outHeight) / ss > 2400) ss *= 2
        var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = ss }) ?: throw IllegalStateException("decode")
        val rot = try {
            c.contentResolver.openInputStream(uri)!!.use { ins ->
                when (ExifInterface(ins).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            }
        } catch (e: Throwable) { 0 }
        if (rot != 0) {
            val m = Matrix().apply { postRotate(rot.toFloat()) }
            val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (r !== bmp) bmp.recycle()
            bmp = r
        }
        val s = Math.max(W.toFloat() / bmp.width, H.toFloat() / bmp.height)
        val sw = Math.max(W, Math.round(bmp.width * s))
        val sh = Math.max(H, Math.round(bmp.height * s))
        val scaled = if (sw == bmp.width && sh == bmp.height) bmp else Bitmap.createScaledBitmap(bmp, sw, sh, true)
        val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(scaled, -((sw - W) / 2).toFloat(), -((sh - H) / 2).toFloat(),
            Paint(Paint.FILTER_BITMAP_FLAG))
        if (scaled !== bmp) scaled.recycle()
        if (bmp !== out) bmp.recycle()
        return out
    }

    /** The person layer: his own pixels with the segmentation confidence as alpha. */
    private fun cutout(frame: Bitmap): Bitmap? {
        val options = SubjectSegmenterOptions.Builder()
            .enableForegroundConfidenceMask()
            .build()
        val seg = SubjectSegmentation.getClient(options)
        try {
            val res = Tasks.await(seg.process(InputImage.fromBitmap(frame, 0)))
            val mask = res.foregroundConfidenceMask ?: return null
            val n = W * H
            val px = IntArray(n)
            frame.getPixels(px, 0, W, 0, 0, W, H)
            val alpha = IntArray(n)
            var kept = 0
            for (i in 0 until n) {
                // full inside, feathered across a narrow band so the edge is not a stair
                val a = (((mask.get(i) - 0.25f) / 0.35f).coerceIn(0f, 1f) * 255f).toInt()
                alpha[i] = a
                if (a > 8) kept++
            }
            if (kept < n / 200) return null   // nothing person-sized in the frame
            val soft = IntArray(n)
            for (y in 0 until H) for (x in 0 until W) {
                var sum = 0
                var cnt = 0
                for (dy in -1..1) {
                    val yy = y + dy
                    if (yy < 0 || yy >= H) continue
                    for (dx in -1..1) {
                        val xx = x + dx
                        if (xx < 0 || xx >= W) continue
                        sum += alpha[yy * W + xx]; cnt++
                    }
                }
                soft[y * W + x] = sum / cnt
            }
            for (i in 0 until n) px[i] = (px[i] and 0x00FFFFFF) or (soft[i] shl 24)
            return Bitmap.createBitmap(px, W, H, Bitmap.Config.ARGB_8888)
        } finally {
            try { seg.close() } catch (e: Throwable) {}
        }
    }
}
