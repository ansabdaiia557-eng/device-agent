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
    @Volatile private var src: String? = null   // which photo the loaded layers belong to

    /** Drops everything decoded so the next draw picks up a new or cleared photo. */
    fun reset() {
        photo = null; cut = null; glow = null; blurP = null; blurPC = null; glassP = null; glassPC = null; src = null
    }

    /** The background is a blurred, darkened copy of his own photo; without one, the dark surface. */
    @Synchronized fun quickPhoto(ctx: Context) {
        if (photo != null) return
        try {
            photo = if (UserPhoto.orig(ctx)) Img.coverAsset(ctx, ORIG_BG, LockDesign.W.toInt(), LockDesign.H.toInt(), opaque = true) else UserPhoto.bg(ctx)
        } catch (e: Throwable) {}
    }

    // The photo that shipped with the app, with its own cutout and its own glass plates.
    private const val ORIG_BG = "lock_photo.jpg"
    private const val ORIG_CUT = "lock_cut.webp"
    private const val ORIG_P = "lock_blur_p.png"
    private const val ORIG_PC = "lock_blur_pc.png"

    /** Decodes the baked layers. Nothing is cut, nothing is blurred, nothing is made. */
    private fun loadOrig(ctx: Context): Boolean = try {
        val a = ctx.assets
        // the baked background is opaque: RGB_565 at the lock's own size, half the bytes
        val bg = Img.coverAsset(ctx, ORIG_BG, LockDesign.W.toInt(), LockDesign.H.toInt(), opaque = true) ?: return false
        val cu = BitmapFactory.decodeStream(a.open(ORIG_CUT)) ?: return false
        val p = BitmapFactory.decodeStream(a.open(ORIG_P)) ?: return false
        val pc = BitmapFactory.decodeStream(a.open(ORIG_PC)) ?: return false
        photo = bg; cut = cu; glow = null
        glassP = p; blurP = p; glassPC = pc; blurPC = pc
        true
    } catch (e: Throwable) { false }

    @Synchronized fun load(ctx: Context) {
        val want = if (UserPhoto.orig(ctx)) "orig" else "mine"
        if (src == want && cut != null && glassPC != null) return
        if (src != want) reset()
        try {
            if (want == "orig" && loadOrig(ctx)) { src = "orig"; return }
            // Nothing is shipped: the only person layer there is is the one cut from his photo on his phone.
            // the old build's background photo is gone for good: only the person layer is kept
            try { java.io.File(ctx.filesDir, "user_photo.jpg").delete() } catch (e: Throwable) {}
            if (!UserPhoto.exists(ctx)) {
                reset()
                // no photo: the glass still refracts the app's own dark surface
                val dark = small(darkPlate())
                glassP = dark; blurP = dark; glassPC = dark; blurPC = dark
                src = want
                return
            }
            val c = UserPhoto.cut(ctx) ?: return
            // A layer that covers the frame came from a bad mask. It must never be drawn
            // over the clock, so it is thrown away and the lock stays dark.
            val cov = alphaCoverage(c)
            if (cov < 0.02f || cov > 0.55f) {
                UserPhoto.cutFile(ctx).delete()
                UserPhoto.bgFile(ctx).delete()   // a refused cut takes its background with it
                reset()
                return
            }
            glow = c.extractAlpha(Paint().apply { maskFilter = BlurMaskFilter(16f, BlurMaskFilter.Blur.NORMAL) }, null)
            cut = c
            val pl = UserPhoto.bg(ctx)
            photo = pl
            // The liquid glass refracts a pre-blurred copy of what is behind it. The plates are
            // made from his photo when he sets it; if an older install has none, they are made
            // here from what is on the phone, and on the dark surface from the dark surface.
            val behind = pl ?: darkPlate()
            glassP = UserPhoto.glass(ctx) ?: small(behind)
            val front = UserPhoto.glassc(ctx) ?: run {
                val comp = Bitmap.createBitmap(behind.width, behind.height, Bitmap.Config.ARGB_8888)
                Canvas(comp).apply { drawBitmap(behind, 0f, 0f, null); drawBitmap(c, 0f, 0f, null) }
                small(comp)
            }
            glassPC = front
            blurP = glassP
            blurPC = glassPC
            src = want
        } catch (e: Throwable) {}
    }

    /** The app's own dark surface, as a bitmap, so the glass has something to refract without a photo. */
    private fun darkPlate(): Bitmap {
        val b = Bitmap.createBitmap(UserPhoto.W, UserPhoto.H, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        cv.drawRect(0f, 0f, UserPhoto.W.toFloat(), UserPhoto.H.toFloat(),
            Paint().apply { shader = android.graphics.LinearGradient(0f, 0f, 0f, UserPhoto.H.toFloat(),
                android.graphics.Color.rgb(13, 15, 19), android.graphics.Color.BLACK,
                android.graphics.Shader.TileMode.CLAMP) })
        return b
    }

    /** 240 wide, box blur radius 5, two passes: the recipe the glass was designed around. */
    private fun small(src: Bitmap): Bitmap = blur(src, Math.max(1, src.width / 240), 5)

    /** How much of the frame the person layer actually covers, sampled. */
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
