package com.anas.deviceagent

import android.content.Context

/**
 * How much the live wallpapers are allowed to move.
 *
 * The wallpapers used to redraw every frame whether or not anything on screen had
 * changed: a full-screen pass, 30 times a second, on a phone that was already
 * struggling. Nothing in here is cosmetic. It decides whether a frame is drawn at
 * all, and how often.
 */
object Motion {
    const val KEY = "wp_motion"

    /** Ambient motion is on unless he turned it off. */
    fun on(c: Context): Boolean = try {
        prefs(c).getBoolean(KEY, true)
    } catch (e: Throwable) { true }

    fun set(c: Context, v: Boolean) {
        try { prefs(c).edit().putBoolean(KEY, v).apply() } catch (e: Throwable) {}
    }

    private fun prefs(c: Context) = c.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    /** Music-reactive frames: 30 fps, 15 on a low battery. */
    fun musicMs(c: Context): Long = if (WpExtras.lowBattery(c)) 66L else 33L

    /** Scene motion and the settle after a touch: 25 fps. */
    fun settleMs(c: Context): Long = if (WpExtras.lowBattery(c)) 80L else 40L

    /**
     * No frames at all. This is only how often the wallpaper looks for a reason to
     * draw one again (music started, the minute changed, a touch arrived); the
     * scene itself is not redrawn while this is the delay in use.
     */
    fun pollMs(c: Context): Long = if (WpExtras.lowBattery(c)) 4000L else 2500L

    /** How long a scene keeps moving after a touch before it parks on the last frame. */
    const val SETTLE_WINDOW = 1200L
}
