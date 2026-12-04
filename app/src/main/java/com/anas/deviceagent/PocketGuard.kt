package com.anas.deviceagent

/**
 * Pure pocket-guard state machine for the Always-On screen. No Android types:
 * LockService feeds it sensor readings and monotonic timestamps
 * (SystemClock.elapsedRealtime ms) and it decides when the phone is in a
 * pocket. Keeping it pure lets the decision logic be unit-tested on the JVM.
 *
 * Why two sensors: the proximity sensor sits behind the screen glass. After a
 * screen replacement it can read "far" forever or flicker, so proximity alone
 * cannot be trusted. The light sensor is the second witness: a pocket is dark.
 *
 * Pocket entry (any of):
 *  - proximity near sustained 1200ms (healthy sensor, the classic path)
 *  - darkness (<3 lux) sustained 1500ms AND proximity near seen within 10s
 *    (flickery proximity + dark = pocket)
 *  - darkness sustained 5000ms while the black-waiting screen is up
 *    (proximity fully dead; finishes to deep sleep — wake still works via
 *    power/double-tap, and a clean tap inside the 5s window still reveals,
 *    so a dark room keeps working)
 *  - darkness sustained 20000ms while AOD content shows with no touch
 *    (content left glowing in a dark pocket or bag)
 *
 * Pocket exit: proximity far sustained 2000ms AND (light > 10 lux OR no light
 * sensor). Darkness therefore never lets the guard exit while the phone is
 * still in a dark pocket; a user wake (power / double-tap / raise) clears
 * pocket explicitly via userWake().
 *
 * rawNear is the unfiltered proximity reading: touches are blocked the moment
 * it is true, before the 1200ms hysteresis completes. Light alone never
 * blocks touches — it only finishes the AOD (deep sleep), after which no
 * waiting screen exists to tap.
 */
class PocketGuard {
    enum class Stage { NONE, WAITING, CONTENT }
    enum class Event { ENTER_POCKET, EXIT_POCKET }

    companion object {
        const val NEAR_SUSTAIN_MS = 1200L
        const val FAR_SUSTAIN_MS = 2000L
        const val DARK_LUX = 3f
        const val BRIGHT_LUX = 10f
        const val DARK_SUSTAIN_MS = 1500L
        const val PROX_RECENT_MS = 10000L
        const val DARK_LONG_MS = 5000L
        const val DARK_CONTENT_MS = 20000L
    }

    var pocket = false
        private set
    var rawNear = false
        private set

    /** Touches must be ignored while true. */
    val touchBlocked: Boolean get() = rawNear || pocket

    private var proxNear = false
    private var proxNearSince = -1L
    private var proxFarSince = -1L
    private var lastProxNearAt = -1L
    private var lux: Float? = null
    private var darkSince = -1L
    private var stage = Stage.NONE
    private var stageSince = 0L
    private var lastTouchAt = -1L

    @Synchronized
    fun onProximity(near: Boolean, now: Long): Event? {
        rawNear = near
        if (near) {
            if (!proxNear) proxNearSince = now
            proxNear = true
            lastProxNearAt = now
            proxFarSince = -1L
        } else {
            if (proxNear) proxFarSince = now
            proxNear = false
            proxNearSince = -1L
        }
        return evaluate(now)
    }

    @Synchronized
    fun onLight(l: Float, now: Long): Event? {
        lux = l
        if (l < DARK_LUX) {
            if (darkSince < 0) darkSince = now
        } else darkSince = -1L
        return evaluate(now)
    }

    @Synchronized
    fun setStage(s: Stage, now: Long): Event? {
        if (s != stage) {
            stage = s
            stageSince = now
        }
        return evaluate(now)
    }

    /** An accepted (non-blocked) touch: the user is present and interacting. */
    @Synchronized
    fun onTouch(now: Long) {
        lastTouchAt = now
    }

    @Synchronized
    fun onTick(now: Long): Event? = evaluate(now)

    /** The user woke the phone (power / double-tap / raise): they are present.
     *  Clears pocket and restarts the sustained timers from now, so a phone
     *  put straight back in a pocket re-enters pocket normally. */
    @Synchronized
    fun userWake(now: Long) {
        pocket = false
        proxNearSince = if (proxNear) now else -1L
        proxFarSince = if (!proxNear) now else -1L
        darkSince = if (lux != null && lux!! < DARK_LUX) now else -1L
        lastTouchAt = now
    }

    @Synchronized
    fun reset() {
        pocket = false
        rawNear = false
        proxNear = false
        proxNearSince = -1L
        proxFarSince = -1L
        lastProxNearAt = -1L
        lux = null
        darkSince = -1L
        stage = Stage.NONE
        stageSince = 0L
        lastTouchAt = -1L
    }

    /** Next timestamp at which a time-based transition may fire, or null when
     *  no timer is pending (the caller then schedules no wakeups at all, so
     *  the guard costs nothing while the device sleeps). */
    @Synchronized
    fun nextDeadline(now: Long): Long? {
        var best: Long? = null
        fun cand(t: Long) {
            if (t > now && (best == null || t < best!!)) best = t
        }
        if (!pocket) {
            if (proxNear && proxNearSince >= 0) cand(proxNearSince + NEAR_SUSTAIN_MS)
            val dark = lux != null && lux!! < DARK_LUX && darkSince >= 0
            if (dark) {
                val proxRecent = proxNear || (lastProxNearAt >= 0 && now - lastProxNearAt <= PROX_RECENT_MS)
                if (proxRecent) cand(darkSince + DARK_SUSTAIN_MS)
                if (stage == Stage.WAITING) cand(maxOf(darkSince, stageSince) + DARK_LONG_MS)
                if (stage == Stage.CONTENT) cand(maxOf(darkSince, stageSince, lastTouchAt) + DARK_CONTENT_MS)
            }
        } else {
            if (!proxNear && proxFarSince >= 0) cand(proxFarSince + FAR_SUSTAIN_MS)
        }
        return best
    }

    private fun evaluate(now: Long): Event? {
        if (!pocket) {
            val proxSustained = proxNear && proxNearSince >= 0 && now - proxNearSince >= NEAR_SUSTAIN_MS
            val dark = lux != null && lux!! < DARK_LUX && darkSince >= 0
            val proxRecent = proxNear || (lastProxNearAt >= 0 && now - lastProxNearAt <= PROX_RECENT_MS)
            val darkPocket = dark && now - darkSince >= DARK_SUSTAIN_MS && proxRecent
            val darkLong = dark && stage == Stage.WAITING && now - maxOf(darkSince, stageSince) >= DARK_LONG_MS
            val darkContent = dark && stage == Stage.CONTENT && now - maxOf(darkSince, stageSince, lastTouchAt) >= DARK_CONTENT_MS
            if (proxSustained || darkPocket || darkLong || darkContent) {
                pocket = true
                // Darkness-only entries happen with proximity already far (no
                // near->far edge ever fired). Start the far-sustain clock at
                // entry so a later light rise can still exit the pocket.
                if (!proxNear && proxFarSince < 0) proxFarSince = now
                return Event.ENTER_POCKET
            }
        } else {
            val farSustained = !proxNear && proxFarSince >= 0 && now - proxFarSince >= FAR_SUSTAIN_MS
            val brightOk = lux == null || lux!! > BRIGHT_LUX
            if (farSustained && brightOk) {
                pocket = false
                return Event.EXIT_POCKET
            }
        }
        return null
    }
}

/**
 * Touch contact-size filter. A fingertip's contact ellipse major axis is
 * roughly 8-12mm; fabric through a pocket and palm contacts are far larger.
 * MotionEvent.getTouchMajor() reports the major axis in pixels; convert with
 * the panel's physical xdpi (mm = px * 25.4 / xdpi). Returns -1 when the size
 * cannot be judged (missing/implausible xdpi or a zero reading), in which
 * case no filtering is applied.
 */
object TouchFilter {
    const val MAX_FINGERTIP_MM = 18f

    fun majorMm(touchMajorPx: Float, xdpi: Float): Float {
        if (touchMajorPx <= 0f || xdpi < 50f || xdpi > 1000f) return -1f
        return touchMajorPx * 25.4f / xdpi
    }

    fun isFabric(touchMajorPx: Float, xdpi: Float): Boolean {
        val mm = majorMm(touchMajorPx, xdpi)
        return mm > MAX_FINGERTIP_MM
    }
}
