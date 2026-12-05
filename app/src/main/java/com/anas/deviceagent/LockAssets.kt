package com.anas.deviceagent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint

/** Decoded once per process: the photo, the cut-out of him, a glow around his outline and two blurred copies for the glass. */
object LockAssets {
    @Volatile var photo: Bitmap? = null
    @Volatile var cut: Bitmap? = null
    @Volatile var glow: Bitmap? = null
    @Volatile var blurP: Bitmap? = null   // photo only, for the clock digits (they sit behind him)
    @Volatile var blurPC: Bitmap? = null  // photo plus him, for the notification cards (they sit in front)
    @Volatile var glassP: Bitmap? = null   // light-blur photo for the liquid-glass clock
    @Volatile var glassPC: Bitmap? = null  // light-blur photo+him for the liquid-glass cards

    /** Drops everything decoded so the next draw picks up a new or cleared photo. */
    fun reset() {
        photo = null; cut = null; glow = null; blurP = null; blurPC = null; glassP = null; glassPC = null
    }

    /** Cheap: just the photo, so the cover overlay and window background can show it right away. */
    @Synchronized fun quickPhoto(ctx: Context) {
        if (photo != null) return
        try {
            photo = if (UserPhoto.exists(ctx)) UserPhoto.photo(ctx) else null
        } catch (e: Throwable) {}
    }

    @Synchronized fun load(ctx: Context) {
        if (photo != null && blurPC != null) return
        try {
            // No photo is shipped: the only one there is is the one he picked, kept on his phone.
            if (!UserPhoto.exists(ctx)) { reset(); return }
            val p = photo ?: UserPhoto.photo(ctx) ?: return
            val c = UserPhoto.cut(ctx) ?: return
            // the two glass plates are made here instead of shipped
            blurP = glassBlur(p)
            val comp = Bitmap.createBitmap(p.width, p.height, Bitmap.Config.ARGB_8888)
            Canvas(comp).apply { drawBitmap(p, 0f, 0f, null); drawBitmap(c, 0f, 0f, null) }
            blurPC = glassBlur(comp)
            if (comp !== p && comp !== c) comp.recycle()
            // A cut-out that covers the frame is a bad mask. It must never be drawn over
            // the clock, and a photo stored from such a mask is thrown away entirely.
            val cov = alphaCoverage(c)
            if (cov < 0.02f || cov > 0.55f) {
                UserPhoto.photoFile(ctx).delete()
                UserPhoto.cutFile(ctx).delete()
                reset()
                return
            }
            glow = c.extractAlpha(Paint().apply { maskFilter = BlurMaskFilter(16f, BlurMaskFilter.Blur.NORMAL) }, null)
            cut = c
            photo = p
            try {
                glassP = glassBlur(p)
                val comp = Bitmap.createBitmap(p.width, p.height, Bitmap.Config.ARGB_8888)
                val cv = Canvas(comp); cv.drawBitmap(p, 0f, 0f, null); cv.drawBitmap(c, 0f, 0f, null)
                glassPC = glassBlur(comp)
                if (comp !== p && comp !== c) comp.recycle()
            } catch (e: Throwable) { glassP = blurP; glassPC = blurPC }
        } catch (e: Throwable) {}
    }

    /** Light (~10% visual) blur for the liquid glass: downscale to ~240 wide, box blur r5, kept small and drawn scaled. */
    /** How much of the frame the cut-out actually covers, sampled. */
    private fun alphaCoverage(b: Bitmap): Float {
        var hit = 0
        var n = 0
        var y = 0
        while (y < b.height) {
            var x = 0
            while (x < b.width) {
                if ((b.getPixel(x, y) ushr 24) > 40) hit++
                n++
                x += 4
            }
            y += 4
        }
        return if (n == 0) 0f else hit.toFloat() / n
    }

    private fun glassBlur(src: Bitmap): Bitmap {
        val scale = Math.max(1, src.width / 240)
        return blur(src, scale, 5)
    }

    private fun blur(src: Bitmap, scale: Int, r: Int): Bitmap {
        val w = src.width / scale; val h = src.height / scale
        val s = Bitmap.createScaledBitmap(src, w, h, true)
        var a = IntArray(w * h); s.getPixels(a, 0, w, 0, 0, w, h)
        var b = IntArray(w * h)
        for (i in 0 until 2) {
            pass(a, b, w, h, r, true); pass(b, a, w, h, r, false)
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(a, 0, w, 0, 0, w, h)
        if (s !== src) s.recycle()
        return out
    }

    private fun pass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horiz: Boolean) {
        val n = 2 * r + 1
        val lines = if (horiz) h else w
        val len = if (horiz) w else h
        for (l in 0 until lines) {
            for (i in 0 until len) {
                var sr = 0; var sg = 0; var sb = 0
                for (k in -r..r) {
                    val j = (i + k).coerceIn(0, len - 1)
                    val px = if (horiz) src[l * w + j] else src[j * w + l]
                    sr += (px shr 16) and 255; sg += (px shr 8) and 255; sb += px and 255
                }
                val o = (0xFF shl 24) or ((sr / n) shl 16) or ((sg / n) shl 8) or (sb / n)
                if (horiz) dst[l * w + i] = o else dst[i * w + l] = o
            }
        }
    }
}
