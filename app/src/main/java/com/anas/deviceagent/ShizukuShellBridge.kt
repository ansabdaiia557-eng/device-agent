package com.anas.deviceagent

import android.os.Handler
import android.os.Looper
import net.adnan120hz.launcher.ShellBridge

/**
 * Shizuku implementation of the launcher's [ShellBridge], backed by
 * the app's existing [Sh] shell runner. Registered once from
 * MainActivity; the launcher checks binder + permission at tile-tap
 * time, so a stopped Shizuku simply routes tiles to their panel
 * fallbacks.
 */
object ShizukuShellBridge : ShellBridge {

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun isRunning(): Boolean = Sh.binderReady()

    override fun hasPermission(): Boolean = Sh.granted()

    override fun requestPermission() {
        Sh.request(REQUEST_CODE)
    }

    override fun execAsync(command: String, onResult: (Boolean) -> Unit) {
        Thread {
            val ok = try {
                val out = Sh.exec(listOf("sh", "-c", command), timeoutSec = 10)
                out.startsWith("exit=0")
            } catch (e: Throwable) {
                false
            }
            mainHandler.post { onResult(ok) }
        }.start()
    }

    private const val REQUEST_CODE = 7311
}
