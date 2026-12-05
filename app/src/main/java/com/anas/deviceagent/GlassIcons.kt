package com.anas.deviceagent

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.cos
import kotlin.math.sin

/**
 * GlassIcons — the single icon library for Device Agent (current standard).
 *
 * Every glyph is hand-drawn Canvas vector geometry: no icon assets, no emoji.
 * All glyphs are designed on a 24-unit grid (coordinates -12..12, origin at the
 * glyph centre) and scaled to the requested [size] in design pixels, so the
 * stroke width stays proportional at any size. Default stroke = 2 grid units
 * (about 8.3% of the glyph size), round caps and joins everywhere, matching
 * the approved glass style: near-white rgb(245,247,250) glyphs on LockGlass.
 *
 * All draw functions are allocation-free: they reuse the paints, path and rect
 * held by this object. Call them from any onDraw; do not call concurrently
 * from two threads (the app draws on the UI thread only).
 *
 * Usage: GlassIcons.flashlight(canvas, cx, cy, 58f) — or by name:
 * GlassIcons.draw("flashlight", canvas, cx, cy, 58f).
 */
object GlassIcons {

    /** Default glyph colour on glass (matches the current lock-screen glyphs). */
    val COLOR: Int = Color.rgb(245, 247, 250)

    /** Dark ink used for details drawn over a filled light shape. */
    val INK: Int = Color.rgb(40, 44, 52)

    /** Green used by charging / success glyphs (matches ChargeDraw). */
    val GREEN: Int = Color.rgb(52, 199, 89)

    /** Red used by alert / confirm glyphs. */
    val RED: Int = Color.rgb(255, 69, 58)

    /** Blue used by study / info glyphs. */
    val BLUE: Int = Color.rgb(88, 166, 255)

    /** Default stroke width in grid units (grid is 24 units wide). */
    const val STROKE: Float = 2f

    private val path = Path()
    private val tmp = RectF()
    private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    // ------------------------------------------------------------------ setup

    private fun stroke(color: Int, alpha: Int, w: Float): Paint {
        strokeP.color = color
        strokeP.alpha = alpha.coerceIn(0, 255)
        strokeP.strokeWidth = w
        return strokeP
    }

    private fun fill(color: Int, alpha: Int): Paint {
        fillP.color = color
        fillP.alpha = alpha.coerceIn(0, 255)
        return fillP
    }

    /** Runs [block] with the canvas translated to (cx,cy) and scaled to the 24 grid. */
    private inline fun onGrid(c: Canvas, cx: Float, cy: Float, size: Float, block: () -> Unit) {
        val s = size / 24f
        c.save()
        c.translate(cx, cy)
        c.scale(s, s)
        block()
        c.restore()
    }

    private fun dim(alpha: Int, f: Float): Int = (alpha * f).toInt().coerceIn(0, 255)

    // ------------------------------------------------------------- dispatcher

    /** All glyph names understood by [draw], in sheet order. */
    val NAMES: Array<String> = arrayOf(
        "flashlight", "camera", "bolt", "book", "moon", "check", "close",
        "pause", "play", "next", "previous", "stopwatch", "bell", "bellOff",
        "clock", "calendar", "battery", "signal", "wifi", "airplane",
        "bluetooth", "sun", "volume", "gear", "lock", "layers", "ripple",
        "crescent", "target", "flame", "heart", "chevronDown", "plus",
        "musicNote"
    )

    /** Draws a glyph by name with default parameters. Returns false if unknown. */
    fun draw(
        name: String, c: Canvas, cx: Float, cy: Float, size: Float,
        color: Int = COLOR, alpha: Int = 255
    ): Boolean {
        when (name) {
            "flashlight" -> flashlight(c, cx, cy, size, color, alpha)
            "camera" -> camera(c, cx, cy, size, color, alpha)
            "bolt" -> bolt(c, cx, cy, size, color, alpha)
            "book" -> book(c, cx, cy, size, color, alpha)
            "moon" -> moon(c, cx, cy, size, color, alpha)
            "check" -> check(c, cx, cy, size, color, alpha)
            "close" -> close(c, cx, cy, size, color, alpha)
            "pause" -> pause(c, cx, cy, size, color, alpha)
            "play" -> play(c, cx, cy, size, color, alpha)
            "next" -> next(c, cx, cy, size, color, alpha)
            "previous" -> previous(c, cx, cy, size, color, alpha)
            "stopwatch" -> stopwatch(c, cx, cy, size, color, alpha)
            "bell" -> bell(c, cx, cy, size, color, alpha)
            "bellOff" -> bellOff(c, cx, cy, size, color, alpha)
            "clock" -> clock(c, cx, cy, size, color, alpha)
            "calendar" -> calendar(c, cx, cy, size, color, alpha)
            "battery" -> battery(c, cx, cy, size, 1f, false, color, alpha)
            "signal" -> signal(c, cx, cy, size, 4, color, alpha)
            "wifi" -> wifi(c, cx, cy, size, 3, color, alpha)
            "airplane" -> airplane(c, cx, cy, size, color, alpha)
            "bluetooth" -> bluetooth(c, cx, cy, size, color, alpha)
            "sun" -> sun(c, cx, cy, size, color, alpha)
            "volume" -> volume(c, cx, cy, size, 2, color, alpha)
            "gear" -> gear(c, cx, cy, size, color, alpha)
            "lock" -> lock(c, cx, cy, size, color, alpha)
            "layers" -> layers(c, cx, cy, size, color, alpha)
            "ripple" -> ripple(c, cx, cy, size, color, alpha)
            "crescent" -> crescent(c, cx, cy, size, color, alpha)
            "target" -> target(c, cx, cy, size, color, alpha)
            "flame" -> flame(c, cx, cy, size, color, alpha)
            "heart" -> heart(c, cx, cy, size, color, alpha)
            "chevronDown" -> chevronDown(c, cx, cy, size, color, alpha)
            "plus" -> plus(c, cx, cy, size, color, alpha)
            "musicNote" -> musicNote(c, cx, cy, size, color, alpha)
            else -> return false
        }
        return true
    }

    // ---------------------------------------------------------------- glyphs

    /** Flashlight: outlined head + neck + body, filled switch. Lock-screen torch button. */
    fun flashlight(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255, w: Float = STROKE) {
        onGrid(c, cx, cy, size) {
            val p = stroke(color, alpha, w)
            tmp.set(-4.5f, -10.5f, 4.5f, -5f)
            c.drawRoundRect(tmp, 1.5f, 1.5f, p)
            path.reset()
            path.moveTo(-4.5f, -5f); path.lineTo(4.5f, -5f)
            path.lineTo(2.6f, -1.5f); path.lineTo(-2.6f, -1.5f); path.close()
            c.drawPath(path, p)
            tmp.set(-2.6f, -1.5f, 2.6f, 10.5f)
            c.drawRoundRect(tmp, 1.8f, 1.8f, p)
            tmp.set(-1.1f, 2.5f, 1.1f, 5.5f)
            c.drawRoundRect(tmp, 0.8f, 0.8f, fill(color, alpha))
        }
    }

    /** Camera: outlined body + top bump, lens ring with centre dot, flash dot. */
    fun camera(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255, w: Float = STROKE) {
        onGrid(c, cx, cy, size) {
            val p = stroke(color, alpha, w)
            tmp.set(-10f, -5.5f, 10f, 8f)
            c.drawRoundRect(tmp, 2.5f, 2.5f, p)
            path.reset()
            path.moveTo(-4f, -5.5f); path.lineTo(-3f, -8.5f)
            path.lineTo(3f, -8.5f); path.lineTo(4f, -5.5f)
            c.drawPath(path, p)
            c.drawCircle(0f, 1.2f, 4.6f, p)
            c.drawCircle(0f, 1.2f, 1.6f, fill(color, alpha))
            c.drawCircle(6.8f, -2.6f, 1.1f, fill(color, alpha))
        }
    }

    /** Charging bolt: filled polygon, same proportions as ChargeDraw.bolt. */
    fun bolt(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = GREEN, alpha: Int = 255) {
        onGrid(c, cx, cy, size) {
            path.reset()
            path.moveTo(2.53f, -10.5f); path.lineTo(-5.88f, 1.68f); path.lineTo(-0.41f, 1.68f)
            path.lineTo(-2.53f, 10.5f); path.lineTo(5.88f, -1.68f); path.lineTo(0.41f, -1.68f)
            path.close()
            c.drawPath(path, fill(color, alpha))
        }
    }

    /** Open book (study): two filled pages, ink text lines. */
    fun book(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255) {
        onGrid(c, cx, cy, size) {
            val f = fill(color, alpha)
            path.reset()
            path.moveTo(-9.8f, -5.5f); path.lineTo(-1.2f, -2.6f)
            path.lineTo(-1.2f, 5.9f); path.lineTo(-9.8f, 3.2f); path.close()
            c.drawPath(path, f)
            path.reset()
            path.moveTo(9.8f, -5.5f); path.lineTo(1.2f, -2.6f)
            path.lineTo(1.2f, 5.9f); path.lineTo(9.8f, 3.2f); path.close()
            c.drawPath(path, f)
            val lp = stroke(INK, dim(alpha, 0.6f), 1.2f)
            for (y in floatArrayOf(-2.2f, 0.2f, 2.6f)) {
                c.drawLine(-7.6f, y, -3.2f, y, lp)
                c.drawLine(3.2f, y, 7.6f, y, lp)
            }
        }
    }

    /** Moon (sleep / night mode): thick filled crescent (even-odd two circles). */
    fun moon(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255) {
        onGrid(c, cx, cy, size) {
            path.reset()
            path.fillType = Path.FillType.EVEN_ODD
            path.addCircle(-1f, 0f, 9.5f, Path.Direction.CW)
            path.addCircle(3f, 0f, 8f, Path.Direction.CW)
            c.drawPath(path, fill(color, alpha))
            path.fillType = Path.FillType.WINDING
        }
    }

    /** Check mark: single round polyline, stroke 2.6. */
    fun check(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255, w: Float = 2.6f) {
        onGrid(c, cx, cy, size) {
            path.reset()
            path.moveTo(-8f, 0.5f); path.lineTo(-2.8f, 6.2f); path.lineTo(8f, -6.8f)
            c.drawPath(path, stroke(color, alpha, w))
        }
    }

    /** Close (X): two crossing round lines, stroke 2.4. */
    fun close(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255, w: Float = 2.4f) {
        onGrid(c, cx, cy, size) {
            val p = stroke(color, alpha, w)
            c.drawLine(-6.5f, -6.5f, 6.5f, 6.5f, p)
            c.drawLine(6.5f, -6.5f, -6.5f, 6.5f, p)
        }
    }

    /** Pause: two filled rounded bars. */
    fun pause(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255) {
        onGrid(c, cx, cy, size) {
            val f = fill(color, alpha)
            tmp.set(-6.8f, -8f, -2.2f, 8f)
            c.drawRoundRect(tmp, 1.6f, 1.6f, f)
            tmp.set(2.2f, -8f, 6.8f, 8f)
            c.drawRoundRect(tmp, 1.6f, 1.6f, f)
        }
    }

    /** Play: filled triangle with rounded corners (fill + same-colour stroke). */
    fun play(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255) {
        onGrid(c, cx, cy, size) {
            path.reset()
            path.moveTo(-5.5f, -8f); path.lineTo(-5.5f, 8f); path.lineTo(7.5f, 0f); path.close()
            c.drawPath(path, fill(color, alpha))
            c.drawPath(path, stroke(color, alpha, 1.5f))
        }
    }

    /** Next track: two filled triangles + end bar. */
    fun next(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255) {
        onGrid(c, cx, cy, size) {
            val f = fill(color, alpha)
            path.reset()
            path.moveTo(-9.5f, -7.5f); path.lineTo(-9.5f, 7.5f); path.lineTo(-2f, 0f); path.close()
            path.moveTo(-2.5f, -7.5f); path.lineTo(-2.5f, 7.5f); path.lineTo(5f, 0f); path.close()
            c.drawPath(path, f)
            tmp.set(6.5f, -7.5f, 9.5f, 7.5f)
            c.drawRoundRect(tmp, 1.2f, 1.2f, f)
        }
    }

    /** Previous track: mirror of [next]. */
    fun previous(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255) {
        onGrid(c, cx, cy, size) {
            c.scale(-1f, 1f)
            val f = fill(color, alpha)
            path.reset()
            path.moveTo(-9.5f, -7.5f); path.lineTo(-9.5f, 7.5f); path.lineTo(-2f, 0f); path.close()
            path.moveTo(-2.5f, -7.5f); path.lineTo(-2.5f, 7.5f); path.lineTo(5f, 0f); path.close()
            c.drawPath(path, f)
            tmp.set(6.5f, -7.5f, 9.5f, 7.5f)
            c.drawRoundRect(tmp, 1.2f, 1.2f, f)
        }
    }

    /** Stopwatch (study timer): ring + top button + hand. */
    fun stopwatch(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255, w: Float = STROKE) {
        onGrid(c, cx, cy, size) {
            val p = stroke(color, alpha, w)
            c.drawCircle(0f, 2f, 8f, p)
            c.drawLine(0f, -6f, 0f, -8.6f, p)
            tmp.set(-3.4f, -10.8f, 3.4f, -8.4f)
            c.drawRoundRect(tmp, 1f, 1f, fill(color, alpha))
            c.drawLine(0f, 2f, 3.6f, -2.4f, stroke(color, alpha, 2f))
            c.drawCircle(0f, 2f, 1.3f, fill(color, alpha))
        }
    }

    private fun bellOutline(c: Canvas, p: Paint) {
        path.reset()
        tmp.set(-6.8f, -7.5f, 6.8f, 6.5f)
        path.arcTo(tmp, 180f, 180f)
        path.lineTo(7.8f, 6.5f)
        path.lineTo(-7.8f, 6.5f)
        path.close()
        c.drawPath(path, p)
    }

    /** Bell (notifications on): outlined dome + clapper + top knob. */
    fun bell(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255, w: Float = STROKE) {
        onGrid(c, cx, cy, size) {
            bellOutline(c, stroke(color, alpha, w))
            c.drawCircle(0f, -8.6f, 1.4f, fill(color, alpha))
            c.drawCircle(0f, 8.8f, 1.7f, fill(color, alpha))
        }
    }

    /** Bell off (silenced / Focus): bell outline + diagonal slash. */
    fun bellOff(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255, w: Float = STROKE) {
        onGrid(c, cx, cy, size) {
            bellOutline(c, stroke(color, alpha, w))
            c.drawCircle(0f, 8.8f, 1.7f, fill(color, alpha))
            c.drawLine(-9f, 9f, 9f, -9f, stroke(color, alpha, 2.4f))
        }
    }

    /** Clock: ring + two hands + centre dot. */
    fun clock(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255, w: Float = STROKE) {
        onGrid(c, cx, cy, size) {
            c.drawCircle(0f, 0f, 9.5f, stroke(color, alpha, w))
            val hp = stroke(color, alpha, 2.2f)
            c.drawLine(0f, 0f, 0f, -5.8f, hp)
            c.drawLine(0f, 0f, 4.2f, 1.6f, hp)
            c.drawCircle(0f, 0f, 1.4f, fill(color, alpha))
        }
    }

    /** Calendar: outlined page + header line + binder tabs + day dots. */
    fun calendar(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255, w: Float = STROKE) {
        onGrid(c, cx, cy, size) {
            val p = stroke(color, alpha, w)
            tmp.set(-9.5f, -7.5f, 9.5f, 9.5f)
            c.drawRoundRect(tmp, 2.2f, 2.2f, p)
            c.drawLine(-9.5f, -3.2f, 9.5f, -3.2f, p)
            val tp = stroke(color, alpha, 2.4f)
            c.drawLine(-5.5f, -10f, -5.5f, -6f, tp)
            c.drawLine(5.5f, -10f, 5.5f, -6f, tp)
            val f = fill(color, alpha)
            for (y in floatArrayOf(1.2f, 5.6f)) {
                for (x in floatArrayOf(-4.8f, 0f, 4.8f)) c.drawCircle(x, y, 1.15f, f)
            }
        }
    }

    /**
     * Battery: outlined body + cap + level fill. [level] 0..1. When [charging],
     * a mini bolt is drawn over the fill (dark ink on a high fill, glyph colour
     * on a low fill).
     */
    fun battery(
        c: Canvas, cx: Float, cy: Float, size: Float, level: Float, charging: Boolean,
        color: Int = COLOR, alpha: Int = 255, w: Float = STROKE
    ) {
        onGrid(c, cx, cy, size) {
            val lv = level.coerceIn(0f, 1f)
            tmp.set(-11f, -5.5f, 7.5f, 5.5f)
            c.drawRoundRect(tmp, 2f, 2f, stroke(color, alpha, w))
            tmp.set(9.3f, -2.6f, 11.2f, 2.6f)
            c.drawRoundRect(tmp, 1f, 1f, fill(color, alpha))
            if (lv > 0.02f) {
                tmp.set(-9f, -3.5f, -9f + 14.5f * lv, 3.5f)
                c.drawRoundRect(tmp, 1.2f, 1.2f, fill(color, alpha))
            }
            if (charging) {
                path.reset()
                path.moveTo(0.7f, -4.4f); path.lineTo(-2.2f, 0.7f); path.lineTo(-0.2f, 0.7f)
                path.lineTo(-0.7f, 4.4f); path.lineTo(2.2f, -0.7f); path.lineTo(0.2f, -0.7f)
                path.close()
                c.drawPath(path, fill(if (lv >= 0.25f) INK else color, alpha))
            }
        }
    }

    /** Signal bars: 4 filled bars, bars above [level] (0..4) dimmed to 28%. Also serves as the mobile-data glyph. */
    fun signal(c: Canvas, cx: Float, cy: Float, size: Float, level: Int, color: Int = COLOR, alpha: Int = 255) {
        onGrid(c, cx, cy, size) {
            val heights = floatArrayOf(5f, 8.5f, 12f, 15.5f)
            for (i in 0..3) {
                val x = -9.5f + i * 5.2f
                tmp.set(x, 8f - heights[i], x + 3.4f, 8f)
                c.drawRoundRect(tmp, 1.2f, 1.2f, fill(color, if (i < level) alpha else dim(alpha, 0.28f)))
            }
        }
    }

    /** Wi-Fi: 3 arcs (225° sweep 90°) + dot; arcs above [level] (0..3) dimmed to 28%. */
    fun wifi(c: Canvas, cx: Float, cy: Float, size: Float, level: Int, color: Int = COLOR, alpha: Int = 255, w: Float = 2.2f) {
        onGrid(c, cx, cy, size) {
            val radii = floatArrayOf(4.2f, 7.8f, 11.4f)
            for (i in 0..2) {
                tmp.set(-radii[i], 7.5f - radii[i], radii[i], 7.5f + radii[i])
                c.drawArc(tmp, 225f, 90f, false, stroke(color, if (i < level) alpha else dim(alpha, 0.28f), w))
            }
            c.drawCircle(0f, 7.5f, 1.7f, fill(color, if (level > 0) alpha else dim(alpha, 0.28f)))
        }
    }

    /** Airplane mode: filled plane silhouette, nose up. */
    fun airplane(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255) {
        onGrid(c, cx, cy, size) {
            path.reset()
            path.moveTo(0f, -10.5f)
            path.quadTo(2.2f, -6f, 2.4f, -2f)
            path.lineTo(9.8f, 3.4f)
            path.quadTo(10.4f, 4.6f, 9.2f, 4.4f)
            path.lineTo(2.6f, 2.2f)
            path.lineTo(2.6f, 6.2f)
            path.lineTo(5.6f, 9.6f)
            path.quadTo(5.9f, 10.6f, 4.8f, 10.4f)
            path.lineTo(0f, 9.2f)
            path.lineTo(-4.8f, 10.4f)
            path.quadTo(-5.9f, 10.6f, -5.6f, 9.6f)
            path.lineTo(-2.6f, 6.2f)
            path.lineTo(-2.6f, 2.2f)
            path.lineTo(-9.2f, 4.4f)
            path.quadTo(-10.4f, 4.6f, -9.8f, 3.4f)
            path.lineTo(-2.4f, -2f)
            path.quadTo(-2.2f, -6f, 0f, -10.5f)
            path.close()
            c.drawPath(path, fill(color, alpha))
        }
    }

    /** Bluetooth: stroked rune (spine + two triangles). */
    fun bluetooth(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255, w: Float = 2.2f) {
        onGrid(c, cx, cy, size) {
            path.reset()
            path.moveTo(-4.5f, -10f); path.lineTo(5.5f, -4.5f); path.lineTo(-4.5f, 1f)
            path.lineTo(5.5f, 6.5f); path.lineTo(-4.5f, 10f)
            path.moveTo(-4.5f, -10f); path.lineTo(-4.5f, 10f)
            c.drawPath(path, stroke(color, alpha, w))
        }
    }

    /** Sun / brightness: ring + 8 rays. */
    fun sun(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255, w: Float = STROKE) {
        onGrid(c, cx, cy, size) {
            c.drawCircle(0f, 0f, 4.6f, stroke(color, alpha, w))
            val rp = stroke(color, alpha, 2.2f)
            for (i in 0..7) {
                val a = Math.toRadians(i * 45.0)
                val ca = cos(a).toFloat(); val sa = sin(a).toFloat()
                c.drawLine(ca * 6.8f, sa * 6.8f, ca * 9.8f, sa * 9.8f, rp)
            }
        }
    }

    /** Volume: filled speaker + 0..2 sound arcs ([level] 0 draws a small x). */
    fun volume(c: Canvas, cx: Float, cy: Float, size: Float, level: Int, color: Int = COLOR, alpha: Int = 255, w: Float = STROKE) {
        onGrid(c, cx, cy, size) {
            path.reset()
            path.moveTo(-9f, -3f); path.lineTo(-5.5f, -3f); path.lineTo(-1.5f, -7.5f)
            path.lineTo(-1.5f, 7.5f); path.lineTo(-5.5f, 3f); path.lineTo(-9f, 3f); path.close()
            c.drawPath(path, fill(color, alpha))
            val p = stroke(color, alpha, w)
            if (level >= 1) {
                tmp.set(1.5f - 5f, -5f, 1.5f + 5f, 5f)
                c.drawArc(tmp, -55f, 110f, false, p)
            }
            if (level >= 2) {
                tmp.set(1.5f - 8.5f, -8.5f, 1.5f + 8.5f, 8.5f)
                c.drawArc(tmp, -55f, 110f, false, p)
            }
            if (level <= 0) {
                c.drawLine(3.3f, -2.2f, 7.7f, 2.2f, p)
                c.drawLine(7.7f, -2.2f, 3.3f, 2.2f, p)
            }
        }
    }

    /** Gear / settings: ring + 8 teeth + centre hole ring. */
    fun gear(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255, w: Float = 2.2f) {
        onGrid(c, cx, cy, size) {
            c.drawCircle(0f, 0f, 6.4f, stroke(color, alpha, w))
            val tp = stroke(color, alpha, 3.2f)
            for (i in 0..7) {
                val a = Math.toRadians(i * 45.0 + 22.5)
                val ca = cos(a).toFloat(); val sa = sin(a).toFloat()
                c.drawLine(ca * 7.2f, sa * 7.2f, ca * 10f, sa * 10f, tp)
            }
            c.drawCircle(0f, 0f, 2.6f, stroke(color, alpha, w))
        }
    }

    /** Lock: outlined body + shackle arc + keyhole. */
    fun lock(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255, w: Float = STROKE) {
        onGrid(c, cx, cy, size) {
            val p = stroke(color, alpha, w)
            tmp.set(-7.5f, -1f, 7.5f, 10f)
            c.drawRoundRect(tmp, 2.2f, 2.2f, p)
            tmp.set(-5f, -10f, 5f, 2f)
            c.drawArc(tmp, 180f, 180f, false, p)
            c.drawCircle(0f, 3.4f, 1.7f, fill(color, alpha))
            c.drawLine(0f, 4.6f, 0f, 7.2f, stroke(color, alpha, 2.2f))
        }
    }

    /** Layers / pages: stacked diamonds (lock-screen switcher). */
    fun layers(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255, w: Float = 2.2f) {
        onGrid(c, cx, cy, size) {
            val p = stroke(color, alpha, w)
            path.reset()
            path.moveTo(0f, -9.5f); path.lineTo(10f, -4.5f); path.lineTo(0f, 0.5f); path.lineTo(-10f, -4.5f); path.close()
            c.drawPath(path, p)
            path.reset()
            path.moveTo(-10f, 0.5f); path.lineTo(0f, 5.5f); path.lineTo(10f, 0.5f)
            c.drawPath(path, p)
            path.reset()
            path.moveTo(-10f, 5.5f); path.lineTo(0f, 10.5f); path.lineTo(10f, 5.5f)
            c.drawPath(path, p)
        }
    }

    /** Ripple rings (touch wallpaper): centre dot + 3 fading rings. */
    fun ripple(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255, w: Float = STROKE) {
        onGrid(c, cx, cy, size) {
            c.drawCircle(0f, 0f, 1.8f, fill(color, alpha))
            c.drawCircle(0f, 0f, 4.6f, stroke(color, alpha, w))
            c.drawCircle(0f, 0f, 8.2f, stroke(color, dim(alpha, 0.55f), w))
            c.drawCircle(0f, 0f, 11f, stroke(color, dim(alpha, 0.28f), w))
        }
    }

    /** Crescent + star (prayer): thin filled crescent with a 4-point star. */
    fun crescent(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255) {
        onGrid(c, cx, cy, size) {
            path.reset()
            path.fillType = Path.FillType.EVEN_ODD
            path.addCircle(-2f, 0f, 9f, Path.Direction.CW)
            path.addCircle(1.2f, 0f, 7.8f, Path.Direction.CW)
            c.drawPath(path, fill(color, alpha))
            path.fillType = Path.FillType.WINDING
            path.reset()
            val sx = 6.5f; val sy = -5.5f
            path.moveTo(sx, sy - 3.2f); path.lineTo(sx + 0.9f, sy - 0.9f); path.lineTo(sx + 3.2f, sy)
            path.lineTo(sx + 0.9f, sy + 0.9f); path.lineTo(sx, sy + 3.2f); path.lineTo(sx - 0.9f, sy + 0.9f)
            path.lineTo(sx - 3.2f, sy); path.lineTo(sx - 0.9f, sy - 0.9f); path.close()
            c.drawPath(path, fill(color, alpha))
        }
    }

    /** Target (goal): three rings + centre dot. */
    fun target(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255, w: Float = 2.2f) {
        onGrid(c, cx, cy, size) {
            val p = stroke(color, alpha, w)
            c.drawCircle(0f, 0f, 9.5f, p)
            c.drawCircle(0f, 0f, 6f, p)
            c.drawCircle(0f, 0f, 2.6f, p)
            c.drawCircle(0f, 0f, 1.1f, fill(color, alpha))
        }
    }

    /** Flame (streak): filled flame with an ink inner-flame stroke. */
    fun flame(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255) {
        onGrid(c, cx, cy, size) {
            path.reset()
            path.moveTo(0f, -10.5f)
            path.cubicTo(1.5f, -6f, 6.5f, -3.5f, 6.5f, 2f)
            path.cubicTo(6.5f, 7f, 3.5f, 10f, 0f, 10f)
            path.cubicTo(-3.5f, 10f, -6.5f, 7f, -6.5f, 2f)
            path.cubicTo(-6.5f, -2f, -4f, -4.5f, -2.5f, -6.5f)
            path.cubicTo(-2f, -4.8f, -1f, -4f, 0f, -3.2f)
            path.cubicTo(0.8f, -5.5f, 0.5f, -8f, 0f, -10.5f)
            path.close()
            c.drawPath(path, fill(color, alpha))
            path.reset()
            path.moveTo(0f, 7.5f)
            path.cubicTo(-2.6f, 7.5f, -3.4f, 5f, -3.4f, 3f)
            path.cubicTo(-3.4f, 0.6f, -1.6f, -0.6f, 0f, -2.2f)
            path.cubicTo(1.6f, -0.6f, 3.4f, 0.6f, 3.4f, 3f)
            path.cubicTo(3.4f, 5f, 2.6f, 7.5f, 0f, 7.5f)
            path.close()
            c.drawPath(path, stroke(INK, dim(alpha, 0.5f), 1.4f))
        }
    }

    /** Heart: bezier outline (family / favourites). */
    fun heart(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255, w: Float = 2.2f, filled: Boolean = false) {
        onGrid(c, cx, cy, size) {
            path.reset()
            path.moveTo(0f, 8.5f)
            path.cubicTo(-9f, 2.5f, -10.5f, -2.5f, -7.5f, -6f)
            path.cubicTo(-5f, -9f, -1.5f, -8.6f, 0f, -5.2f)
            path.cubicTo(1.5f, -8.6f, 5f, -9f, 7.5f, -6f)
            path.cubicTo(10.5f, -2.5f, 9f, 2.5f, 0f, 8.5f)
            path.close()
            if (filled) c.drawPath(path, fill(color, alpha)) else c.drawPath(path, stroke(color, alpha, w))
        }
    }

    /** Chevron down: single round polyline, stroke 2.6. */
    fun chevronDown(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255, w: Float = 2.6f) {
        onGrid(c, cx, cy, size) {
            path.reset()
            path.moveTo(-7.5f, -3.5f); path.lineTo(0f, 4f); path.lineTo(7.5f, -3.5f)
            c.drawPath(path, stroke(color, alpha, w))
        }
    }

    /** Plus: two round lines, stroke 2.6. */
    fun plus(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255, w: Float = 2.6f) {
        onGrid(c, cx, cy, size) {
            val p = stroke(color, alpha, w)
            c.drawLine(0f, -7.5f, 0f, 7.5f, p)
            c.drawLine(-7.5f, 0f, 7.5f, 0f, p)
        }
    }

    /** Music note: double eighth note (two heads, stems, beam). */
    fun musicNote(c: Canvas, cx: Float, cy: Float, size: Float, color: Int = COLOR, alpha: Int = 255, w: Float = STROKE) {
        onGrid(c, cx, cy, size) {
            val f = fill(color, alpha)
            c.save(); c.translate(-5.5f, 6.5f); c.rotate(-20f)
            tmp.set(-3.4f, -2.6f, 3.4f, 2.6f); c.drawOval(tmp, f); c.restore()
            c.save(); c.translate(5.5f, 4.5f); c.rotate(-20f)
            tmp.set(-3.4f, -2.6f, 3.4f, 2.6f); c.drawOval(tmp, f); c.restore()
            val p = stroke(color, alpha, w)
            c.drawLine(-2.3f, 6.2f, -2.3f, -7.5f, p)
            c.drawLine(8.7f, 4.2f, 8.7f, -9.5f, p)
            path.reset()
            path.moveTo(-2.3f, -7.5f); path.lineTo(8.7f, -9.5f)
            path.lineTo(8.7f, -6f); path.lineTo(-2.3f, -4f); path.close()
            c.drawPath(path, f)
        }
    }

    // ------------------------------------------------------------------ rings

    /**
     * The app-wide ring pattern: white track circle + coloured arc starting at
     * -90° (top) with round caps. [frac] is the value 0..1; [sweepFrac] is the
     * entrance sweep multiplier 0..1 (animate it with GlassAnimations.RingSweep).
     * [trackAlpha] is the track opacity at full [alpha] (lock 170, AOD 55-64).
     */
    fun ring(
        c: Canvas, cx: Float, cy: Float, r: Float, strokeW: Float, frac: Float,
        color: Int = GREEN, alpha: Int = 255, trackAlpha: Int = 170, sweepFrac: Float = 1f
    ) {
        tmp.set(cx - r, cy - r, cx + r, cy + r)
        c.drawCircle(cx, cy, r, stroke(Color.WHITE, dim(alpha, trackAlpha / 255f), strokeW))
        val sweep = 360f * frac.coerceIn(0f, 1f) * sweepFrac.coerceIn(0f, 1f)
        if (sweep > 0f) c.drawArc(tmp, -90f, sweep, false, stroke(color, alpha, strokeW))
    }
}
