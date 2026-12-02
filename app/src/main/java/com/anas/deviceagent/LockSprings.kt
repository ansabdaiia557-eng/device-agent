package com.anas.deviceagent

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Small manual spring integrator (semi-implicit Euler), used for all lock-screen
 * motion so no animation library is needed. [update] returns true while the
 * spring is still moving; callers run a frame loop only until it settles.
 */
class Spring(
    var value: Float = 0f,
    var target: Float = 0f,
    var stiffness: Float = 170f,
    var dampingRatio: Float = 0.9f,
    var epsV: Float = 0.05f,
    var epsX: Float = 0.001f
) {
    var velocity: Float = 0f

    val settled: Boolean get() = abs(velocity) <= epsV && abs(value - target) <= epsX

    /** Retarget the spring, optionally seeding the velocity (e.g. from a fling). */
    fun setTarget(t: Float, v: Float? = null) {
        target = t
        if (v != null) velocity = v
    }

    /** Jump straight to [v] at rest. */
    fun snap(v: Float) {
        value = v; target = v; velocity = 0f
    }

    /** Advance by [dt] seconds (clamped to 1/30). Returns true while still moving. */
    fun update(dt: Float): Boolean {
        val d = dt.coerceIn(0f, 1f / 30f)
        if (d <= 0f) return !settled
        val c = 2f * dampingRatio * sqrt(stiffness)
        val a = -stiffness * (value - target) - c * velocity
        velocity += a * d
        value += velocity * d
        if (abs(velocity) <= epsV && abs(value - target) <= epsX) {
            value = target; velocity = 0f
            return false
        }
        return true
    }
}
