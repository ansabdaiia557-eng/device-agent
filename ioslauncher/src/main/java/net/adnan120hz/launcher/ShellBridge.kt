package net.adnan120hz.launcher

/**
 * Bridge to a privileged shell (Shizuku), implemented by the host
 * app module which already bundles the Shizuku API. The launcher
 * library stays dependency-free: the app registers its bridge at
 * startup, and every privileged toggle checks the bridge at tap
 * time. When no bridge is registered (or Shizuku is stopped), the
 * Control Center falls back to in-place system panels — the
 * launcher works fully without Shizuku, it just cannot flip
 * Wi-Fi/data/airplane in one tap (Android forbids that for normal
 * apps).
 */
interface ShellBridge {
    /** Shizuku binder is alive (service running). */
    fun isRunning(): Boolean

    /** This app holds the Shizuku permission grant. */
    fun hasPermission(): Boolean

    /** Ask for the Shizuku grant (only ever from a tile tap). */
    fun requestPermission()

    /** Run a shell command off the main thread; [onResult] on main. */
    fun execAsync(command: String, onResult: (Boolean) -> Unit)
}

object ShellBridgeRegistry {
    @Volatile
    var bridge: ShellBridge? = null
}
