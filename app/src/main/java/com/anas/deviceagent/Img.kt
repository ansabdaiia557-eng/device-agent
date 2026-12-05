package com.anas.deviceagent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect

/**
 * Bitmaps at the size they are actually drawn, and nothing bigger.
 *
 * A full-screen frame at 1080x2400 costs 10.4 MB as ARGB_8888 and 5.2 MB as RGB_565,
 * and a 12 MP photo decoded whole costs 48 MB before anything is drawn. Everything
 * here samples on the way in and drops the intermediate, so the only thing that stays
 * in memory is the one bitmap the screen needs.
 */
object Img {
    private fun sampleFor(srcW: Int, srcH: Int, w: Int, h: Int): Int {
        if (srcW <= 0 || srcH <= 0) return 1
        val targetMax = Math.max(w, h).toFloat()
        var ss = 1
        val big = Math.max(srcW, srcH).toFloat()
        // never sample below ~70% of the size we draw at, so nothing turns to mush
        while (big / (ss * 2) >= targetMax * 0.7f) ss *= 2
        return ss
    }

    private fun fit(src: Bitmap, w: Int, h: Int, opaque: Boolean): Bitmap {
        val out = Bitmap.createBitmap(w, h, if (opaque) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val sc = Math.max(w.toFloat() / src.width, h.toFloat() / src.height)
        val bw = src.width * sc
        val bh = src.height * sc
        val r = Rect(((w - bw) / 2).toInt(), ((h - bh) / 2).toInt(), ((w + bw) / 2).toInt(), ((h + bh) / 2).toInt())
        cv.drawBitmap(src, null, r, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    /** A file, cover-fitted to w x h. The decoded source is recycled on the way out. */
    fun coverFile(path: String, w: Int, h: Int, opaque: Boolean = true): Bitmap? {
        if (w <= 0 || h <= 0) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            val ss = sampleFor(bounds.outWidth, bounds.outHeight, w, h)
            val src = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
                inSampleSize = ss
                inPreferredConfig = if (opaque) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
            }) ?: return null
            val out = fit(src, w, h, opaque)
            if (out !== src) try { src.recycle() } catch (e: Throwable) {}
            out
        } catch (e: Throwable) {
            null
        }
    }

    /** An asset, cover-fitted to w x h. */
    fun coverAsset(c: Context, name: String, w: Int, h: Int, opaque: Boolean = true): Bitmap? {
        if (w <= 0 || h <= 0) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            c.assets.open(name).use { BitmapFactory.decodeStream(it, null, bounds) }
            val ss = sampleFor(bounds.outWidth, bounds.outHeight, w, h)
            val src = c.assets.open(name).use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
                    inSampleSize = ss
                    inPreferredConfig = if (opaque) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
                })
            } ?: return null
            val out = fit(src, w, h, opaque)
            if (out !== src) try { src.recycle() } catch (e: Throwable) {}
            out
        } catch (e: Throwable) {
            null
        }
    }

    fun mb(bytes: Long): String = String.format(java.util.Locale.US, "%.1f", bytes / 1048576.0)
}
