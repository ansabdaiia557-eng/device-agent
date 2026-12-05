package com.anas.deviceagent

import android.app.KeyguardManager
import android.content.Context

/**
 * Whether the lock screen is in front right now.
 *
 * Android gives a normal app no way to apply a live wallpaper to the home screen
 * only: the choice belongs to the system activation screen, and the API that
 * takes a target (home vs lock) needs a signature permission the app cannot
 * hold. So the app does the part it can own: while the lock is up the live
 * wallpaper draws nothing and stops animating, and it picks up again on unlock.
 */
object WpGate {
    /** Set by the app's own lock screen while it is showing. */
    @Volatile var appLockShowing = false

    private var lastCheck = 0L
    private var lastLocked = false

    fun locked(ctx: Context): Boolean {
        if (appLockShowing) return true
        val now = System.currentTimeMillis()
        if (now - lastCheck < 800L) return lastLocked
        lastCheck = now
        lastLocked = try {
            (ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked
        } catch (e: Throwable) { false }
        return lastLocked
    }
}
