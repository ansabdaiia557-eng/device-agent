package net.adnan120hz.launcher

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.net.wifi.WifiManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat

/** Package of the device's OEM Settings app ("Settings bawaan"), used to
 *  optionally hide its entry from this launcher's App Library. */
fun resolveSystemSettingsPackage(context: Context): String? = try {
    context.packageManager
        .resolveActivity(Intent(Settings.ACTION_SETTINGS), 0)
        ?.activityInfo?.packageName
        ?.takeIf { it != "android" && it != context.packageName }
} catch (e: Exception) {
    null
}

// ---------- Connectivity states + toggles -------------------------------
// Direct one-tap toggling runs through the Shizuku shell bridge when
// it is live (the user keeps Shizuku connected to Device Agent):
// svc wifi/data, settings+ broadcast for airplane, cmd
// bluetooth_manager. Without the bridge, tiles fall back to in-place
// system panels (Internet panel covers Wi-Fi + mobile data) — never
// a dump into the full Settings app.

fun isWifiEnabled(context: Context): Boolean = try {
    val wm = context.applicationContext
        .getSystemService(Context.WIFI_SERVICE) as WifiManager
    @Suppress("DEPRECATION")
    wm.isWifiEnabled
} catch (e: Exception) {
    false
}

fun isBluetoothEnabled(context: Context): Boolean = try {
    val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    bm.adapter?.isEnabled == true
} catch (e: Exception) {
    false
}

fun isAirplaneOn(context: Context): Boolean = try {
    Settings.Global.getInt(
        context.contentResolver,
        Settings.Global.AIRPLANE_MODE_ON,
        0
    ) != 0
} catch (e: Exception) {
    false
}

// ---------- Torch (flashlight) — real toggle via CameraManager. ----------

fun torchCameraId(context: Context): String? = try {
    val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    cm.cameraIdList.firstOrNull { id ->
        cm.getCameraCharacteristics(id)
            .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
    }
} catch (e: Exception) {
    null
}

fun setTorch(context: Context, on: Boolean): Boolean = try {
    val id = torchCameraId(context) ?: return false
    val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    cm.setTorchMode(id, on)
    true
} catch (e: Exception) {
    false
}

// ---------- Screen brightness (system) — writing needs WRITE_SETTINGS. ---

fun canWriteSystemSettings(context: Context): Boolean =
    Settings.System.canWrite(context)

fun systemBrightness01(context: Context): Float = try {
    val raw = Settings.System.getInt(
        context.contentResolver,
        Settings.System.SCREEN_BRIGHTNESS
    )
    (raw / 255f).coerceIn(0f, 1f)
} catch (e: Exception) {
    0.5f
}

fun setSystemBrightness01(context: Context, value: Float): Boolean {
    if (!canWriteSystemSettings(context)) return false
    return try {
        val cr = context.contentResolver
        Settings.System.putInt(
            cr,
            Settings.System.SCREEN_BRIGHTNESS_MODE,
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
        )
        Settings.System.putInt(
            cr,
            Settings.System.SCREEN_BRIGHTNESS,
            (value.coerceIn(0.02f, 1f) * 255).toInt()
        )
        true
    } catch (e: Exception) {
        false
    }
}

// ---------- Now playing (media session) — needs the notification-listener
// access the user grants to MusicListenerService in system settings. ------

fun notificationListenerGranted(context: Context): Boolean =
    NotificationManagerCompat.getEnabledListenerPackages(context)
        .contains(context.packageName)

fun activeMediaController(context: Context): MediaController? {
    if (!notificationListenerGranted(context)) return null
    return try {
        val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE)
            as MediaSessionManager
        val component = ComponentName(context, MusicListenerService::class.java)
        msm.getActiveSessions(component).firstOrNull()
    } catch (e: Exception) {
        null
    }
}

/** Mobile data user toggle state. Settings.Global "mobile_data" is
 *  readable without any permission and mirrors the system toggle;
 *  TelephonyManager.isDataEnabled is the cross-check. */
fun isMobileDataEnabled(context: Context): Boolean {
    try {
        val v = Settings.Global.getInt(
            context.contentResolver, "mobile_data", -1
        )
        if (v >= 0) return v != 0
    } catch (e: Exception) {
        // fall through to telephony
    }
    return try {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE)
            as android.telephony.TelephonyManager
        tm.isDataEnabled
    } catch (e: Exception) {
        false
    }
}

fun isLocationEnabled(context: Context): Boolean = try {
    val lm = context.getSystemService(Context.LOCATION_SERVICE)
        as android.location.LocationManager
    lm.isLocationEnabled
} catch (e: Exception) {
    false
}

/** Outcome of a tile toggle attempt, for honest UI feedback. */
enum class ToggleOutcome { SHELL, NEEDS_SHIZUKU_PERMISSION, FALLBACK }

/**
 * Run [command] through the Shizuku bridge when it is live.
 * Returns SHELL when the command was dispatched, NEEDS_SHIZUKU_
 * PERMISSION when Shizuku runs but the grant is missing (the grant
 * request is fired), FALLBACK when Shizuku is stopped/absent — the
 * caller then runs its panel/API fallback.
 */
fun shellToggle(
    command: String,
    onResult: (Boolean) -> Unit
): ToggleOutcome {
    val bridge = ShellBridgeRegistry.bridge ?: return ToggleOutcome.FALLBACK
    if (!bridge.isRunning()) return ToggleOutcome.FALLBACK
    if (!bridge.hasPermission()) {
        bridge.requestPermission()
        return ToggleOutcome.NEEDS_SHIZUKU_PERMISSION
    }
    bridge.execAsync(command, onResult)
    return ToggleOutcome.SHELL
}

fun toggleWifi(
    context: Context,
    targetOn: Boolean,
    onResult: (Boolean) -> Unit
): ToggleOutcome = shellToggle(
    if (targetOn) "svc wifi enable" else "svc wifi disable",
    onResult
).also { outcome ->
    if (outcome == ToggleOutcome.FALLBACK) {
        // In-place Wi-Fi panel (bottom sheet), not the Settings app.
        try {
            context.startActivity(
                Intent(Settings.Panel.ACTION_WIFI)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            openInternetPanel(context)
        }
    }
}

fun toggleMobileData(
    context: Context,
    targetOn: Boolean,
    onResult: (Boolean) -> Unit
): ToggleOutcome = shellToggle(
    if (targetOn) "svc data enable" else "svc data disable",
    onResult
).also { outcome ->
    if (outcome == ToggleOutcome.FALLBACK) openInternetPanel(context)
}

fun toggleAirplane(
    context: Context,
    targetOn: Boolean,
    onResult: (Boolean) -> Unit
): ToggleOutcome = shellToggle(
    "settings put global airplane_mode_on ${if (targetOn) 1 else 0}; " +
        "am broadcast -a android.intent.action.AIRPLANE_MODE " +
        "--ez state $targetOn",
    onResult
).also { outcome ->
    if (outcome == ToggleOutcome.FALLBACK) {
        // No airplane panel exists; wireless settings is the last resort.
        try {
            context.startActivity(
                Intent(Settings.ACTION_WIRELESS_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            // no wireless settings screen on this device
        }
    }
}

/**
 * Bluetooth: `svc bluetooth` through the shell bridge. The classic
 * BluetoothAdapter.enable()/disable() APIs fail for any app with
 * targetSdk 33+ even on Android 12, so they are NOT used. Fallback
 * without Shizuku: the system enable dialog (turn on) or the
 * Bluetooth settings screen (turn off).
 */
fun toggleBluetooth(
    context: Context,
    targetOn: Boolean,
    onResult: (Boolean) -> Unit
): ToggleOutcome {
    val outcome = shellToggle(
        if (targetOn) "svc bluetooth enable" else "svc bluetooth disable",
        onResult
    )
    if (outcome != ToggleOutcome.FALLBACK) return outcome
    try {
        if (targetOn) {
            context.startActivity(
                Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } else {
            context.startActivity(
                Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    } catch (e: Exception) {
        // no bluetooth UI on this device
    }
    return ToggleOutcome.FALLBACK
}

/** In-place Internet panel: Wi-Fi + mobile data toggles as a sheet. */
fun openInternetPanel(context: Context) {
    try {
        context.startActivity(
            Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (e: Exception) {
        try {
            context.startActivity(
                Intent(Settings.ACTION_WIFI_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e2: Exception) {
            // no panel on this device
        }
    }
}

fun openLocationPanel(context: Context) {
    // Android has no location quick panel; the location settings
    // screen is the honest destination (location cannot be flipped
    // by third-party apps without privileged shell access either —
    // shell path: "settings put secure location_mode 3|0").
    val outcome = shellToggle(
        "cmd location set-location-enabled " +
            if (isLocationEnabled(context)) "false" else "true"
    ) { }
    if (outcome == ToggleOutcome.FALLBACK) {
        try {
            context.startActivity(
                Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            // no location settings on this device
        }
    }
}

fun hasBluetoothConnectPermission(context: Context): Boolean =
    android.os.Build.VERSION.SDK_INT < 31 ||
        androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.BLUETOOTH_CONNECT
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
