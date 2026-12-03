package net.adnan120hz.launcher

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.media.MediaMetadata
import android.os.BatteryManager
import android.os.IBinder
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.draw.blur
import kotlinx.coroutines.delay
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Presence of this listener (once the user grants notification
 *  access) lets MediaSessionManager expose now-playing info. Phase 4:
 *  it also mirrors posted notifications into [LockNotificationStore] so
 *  the iOS-style lock screen can show a real notification stack. */
class MusicListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        try {
            activeNotifications
                ?.sortedByDescending { it.postTime }
                ?.forEach { LockNotificationCapture.onPosted(this, it) }
            IslandState.refreshUnread(this, activeNotifications?.toList().orEmpty())
        } catch (e: Exception) {
            // best-effort initial snapshot
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        LockNotificationCapture.onPosted(this, sbn)
        IslandState.onPosted(this, sbn, activeNotifications?.toList().orEmpty())
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        LockNotificationCapture.onRemoved(sbn)
        IslandState.onRemoved(sbn, activeNotifications?.toList().orEmpty())
    }
}

/**
 * Corner-island states (Device Agent redesign): REST is the small
 * top-left pill (clock + unread-notification slice); NOTIF is the
 * spring-expanded message island; CHARGING/TIMER/MUSIC are the live
 * states that keep working inside the expanded island.
 */
enum class IslandMode { REST, NOTIF, CHARGING, TIMER, MUSIC }

/** One real notification, shaped for the expanded island. */
data class IslandNotif(
    val key: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val postedAt: Long,
    val contentIntent: android.app.PendingIntent?
)

/** Unread count for one app, for the rest pill's slice. */
data class IslandUnread(
    val packageName: String,
    val count: Int
)

/** Shared, observable island state (single process, service-owned). */
object IslandState {
    var chargingPct by mutableStateOf(-1) // -1 = not charging
    var timerLeftSec by mutableStateOf(0)
    var timerEndAt: Long = 0L

    @Volatile
    var running: Boolean = false

    /** 0.8.0 status mirrors for the settings page: the plain `running`
     *  flag alone could not explain *why* the island is off. These are
     *  process-local honesty, refreshed by the service on every start. */
    @Volatile
    var windowAttached: Boolean = false

    /** Short machine code: OK / NO_OVERLAY / START_REFUSED / STOPPED. */
    @Volatile
    var lastError: String = "STOPPED"

    /** When > 0, the overlay pill is forced visible (test mode) until
     *  this epoch millis, regardless of the live state priority. */
    @Volatile
    var testUntilMs: Long = 0L

    fun startTimer(seconds: Int) {
        timerEndAt = System.currentTimeMillis() + seconds * 1000L
        timerLeftSec = seconds
    }

    // ---- Corner island: notification slice + expansion ---------------
    /** Per-app unread counts (newest first), driving the rest pill. */
    var unreadApps by mutableStateOf<List<IslandUnread>>(emptyList())
        private set

    /** Most recent expandable notification, if any. */
    var latestNotif by mutableStateOf<IslandNotif?>(null)
        private set

    /** The notification currently expanded in the island, if any. */
    var expandedNotif by mutableStateOf<IslandNotif?>(null)
        private set

    @Volatile
    var expandedUntilMs: Long = 0L

    /** Charging expands briefly on plug-in, then settles to the pill. */
    @Volatile
    var chargingExpandedUntilMs: Long = 0L

    val unreadTotal: Int get() = unreadApps.sumOf { it.count }

    fun onPosted(
        context: Context,
        sbn: StatusBarNotification?,
        active: List<StatusBarNotification>
    ) {
        val n = sbn ?: return
        refreshUnread(context, active)
        if (n.packageName == context.packageName) return
        if (n.isOngoing) return
        if (n.notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY != 0) return
        try {
            val extras = n.notification.extras
            val title = extras.getCharSequence(android.app.Notification.EXTRA_TITLE)
                ?.toString().orEmpty()
            val text = extras.getCharSequence(android.app.Notification.EXTRA_TEXT)
                ?.toString()
                ?: extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT)
                    ?.toString().orEmpty()
            if (title.isBlank() && text.isBlank()) return
            val label = try {
                context.packageManager.getApplicationLabel(
                    context.packageManager.getApplicationInfo(n.packageName, 0)
                ).toString()
            } catch (e: Exception) {
                n.packageName
            }
            val notif = IslandNotif(
                key = n.key,
                packageName = n.packageName,
                appLabel = label,
                title = title,
                text = text,
                postedAt = n.postTime,
                contentIntent = n.notification.contentIntent
            )
            latestNotif = notif
            expandedNotif = notif
            expandedUntilMs = System.currentTimeMillis() + EXPAND_MS
        } catch (e: Exception) {
            // Notification shaping is best-effort; the pill stays calm.
        }
    }

    fun onRemoved(
        sbn: StatusBarNotification?,
        active: List<StatusBarNotification>
    ) {
        val key = sbn?.key ?: return
        if (expandedNotif?.key == key) collapseExpansion()
        if (latestNotif?.key == key) latestNotif = null
        refreshUnread(null, active)
    }

    fun refreshUnread(context: Context?, active: List<StatusBarNotification>) {
        val own = context?.packageName
        val counts = LinkedHashMap<String, Int>()
        val newest = HashMap<String, Long>()
        for (n in active) {
            if (n.packageName == own) continue
            if (n.isOngoing) continue
            if (n.notification.flags and
                android.app.Notification.FLAG_GROUP_SUMMARY != 0
            ) continue
            val extras = n.notification.extras
            val hasText = !extras.getCharSequence(
                android.app.Notification.EXTRA_TITLE
            ).isNullOrBlank() || !extras.getCharSequence(
                android.app.Notification.EXTRA_TEXT
            ).isNullOrBlank()
            if (!hasText) continue
            counts[n.packageName] = (counts[n.packageName] ?: 0) + 1
            newest[n.packageName] = maxOf(newest[n.packageName] ?: 0L, n.postTime)
        }
        unreadApps = counts.entries
            .sortedByDescending { newest[it.key] ?: 0L }
            .map { IslandUnread(it.key, it.value) }
    }

    /** Tap on the rest pill: re-expand the latest notification. */
    fun expandLatest() {
        val n = latestNotif ?: return
        expandedNotif = n
        expandedUntilMs = System.currentTimeMillis() + EXPAND_MS
    }

    fun collapseExpansion() {
        expandedUntilMs = 0L
        expandedNotif = null
    }

    const val EXPAND_MS = 5000L

    // Battery exemption state for the island settings page (0.8.0):
    // whether the system is ignoring battery optimizations for us.
    fun isBatteryOptimizationIgnored(context: Context): Boolean {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE)
                as android.os.PowerManager
            pm.isIgnoringBatteryOptimizations(context.packageName)
        } catch (e: Exception) {
            false
        }
    }
}

/**
 * Dynamic Island overlay: a black pill pinned to the top-center of the
 * screen in a TYPE_APPLICATION_OVERLAY window. Requires the overlay
 * permission (Settings.ACTION_MANAGE_OVERLAY_PERMISSION). Content states:
 * clock (idle), charging, a simple countdown timer, now playing.
 */
class IslandService : Service() {

    private var windowManager: WindowManager? = null
    private var composeView: ComposeView? = null
    private var owner: OverlayLifecycleOwner? = null
    private var batteryReceiver: BroadcastReceiver? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TIMER -> IslandState.startTimer(60)
            ACTION_REFRESH -> applyGeometry()
            ACTION_SHOW_NOW -> {
                // Explicit user test from the settings page: keep the
                // pill forced visible for a few seconds so they can see
                // it even with no live activity, then it returns to the
                // normal state priority. Still real data (clock).
                IslandState.testUntilMs = System.currentTimeMillis() + 12_000L
            }
        }
        return START_STICKY
    }

    /** Status bar height in px (the island anchors just below it). */
    private fun statusBarHeightPx(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else 0
    }

    /**
     * Corner-island anchoring: physical top-left (around the
     * punch-hole camera), 10dp in from the left edge, just below the
     * status bar. The user offsets shift from that anchor.
     */
    private fun anchorParams(params: WindowManager.LayoutParams) {
        val store = LauncherStore(this)
        val density = resources.displayMetrics.density
        params.x = ((10f + store.islandOffsetXDp) * density).toInt()
        params.y = statusBarHeightPx() + (store.islandOffsetYDp * density).toInt()
    }

    /** Re-apply the user-tuned geometry (0.7.0) to the live window so
     *  Settings sliders move the island while it is on screen. */
    private fun applyGeometry() {
        val view = composeView ?: return
        val wm = windowManager ?: return
        val params = layoutParams ?: return
        anchorParams(params)
        try {
            wm.updateViewLayout(view, params)
        } catch (e: Exception) {
            // view detached; next onCreate applies the stored values
        }
    }

    override fun onCreate() {
        super.onCreate()
        IslandState.running = true

        // 0.8.0: this is a FOREGROUND service now. 0.7.0 ran it as a
        // plain background service started with startService(), so the
        // process died silently whenever the user left the launcher and
        // the island "never worked" on the real phone. Promote first,
        // attach the window after.
        startIslandForeground()

        batteryReceiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                val plugged = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
                val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                val wasCharging = IslandState.chargingPct >= 0
                IslandState.chargingPct =
                    if (plugged && level >= 0) level * 100 / scale else -1
                // Plug-in moment: expand briefly, then settle back.
                if (plugged && !wasCharging) {
                    IslandState.chargingExpandedUntilMs =
                        System.currentTimeMillis() + 6000L
                }
            }
        }
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

        if (!Settings.canDrawOverlays(this)) {
            // Permission revoked since start; nothing we can draw.
            IslandState.lastError = "NO_OVERLAY"
            IslandState.windowAttached = false
            stopSelf()
            return
        }

        val lifecycleOwner = OverlayLifecycleOwner()
        lifecycleOwner.performRestore()
        owner = lifecycleOwner

        val view = ComposeView(this).apply {
            setViewTreeLifecycleOwner(lifecycleOwner)
            setViewTreeViewModelStoreOwner(lifecycleOwner)
            setViewTreeSavedStateRegistryOwner(lifecycleOwner)
            setContent {
                androidx.compose.material3.MaterialTheme(
                    typography = CairoFont.typography(this@IslandService)
                ) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        androidx.compose.material3.LocalTextStyle provides
                            androidx.compose.ui.text.TextStyle(
                                fontFamily = CairoFont.family(this@IslandService)
                            )
                    ) {
                        IslandPill()
                    }
                }
            }
        }
        composeView = view

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // The pill accepts taps (music play/pause, open the app);
            // it must NOT steal focus from the app underneath, hence
            // NOT_FOCUSABLE only (0.7.0: no more NOT_TOUCHABLE).
            // LAYOUT_IN_SCREEN: y is measured from the physical top
            // edge so the anchor math can place us just under the
            // status bar on any device.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            // Physical LEFT (not START): the corner island hugs the
            // punch-hole side even in RTL locales.
            gravity = Gravity.TOP or Gravity.LEFT
        }
        anchorParams(params)
        layoutParams = params
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm
        try {
            wm.addView(view, params)
            IslandState.windowAttached = true
            IslandState.lastError = "OK"
            lifecycleOwner.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            lifecycleOwner.handleLifecycleEvent(Lifecycle.Event.ON_START)
            lifecycleOwner.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        } catch (e: Exception) {
            IslandState.windowAttached = false
            IslandState.lastError = "START_REFUSED"
            stopSelf()
        }
    }

    /** Foreground promotion — same proven pattern as LockScreenService:
     *  low-importance channel, ongoing notification that opens the app,
     *  specialUse type on API 34+. If the platform refuses, the error
     *  code lands in IslandState so Settings can explain it honestly. */
    private fun startIslandForeground() {
        val channelId = "dynamic_island"
        val nm = getSystemService(Context.NOTIFICATION_SERVICE)
            as android.app.NotificationManager
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                android.app.NotificationChannel(
                    channelId,
                    "Dynamic Island",
                    android.app.NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        val contentIntent = android.app.PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                android.app.PendingIntent.FLAG_IMMUTABLE
        )
        val notification = androidx.core.app.NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("الجزيرة الديناميكية شغالة")
            .setContentText("بتعرض الساعة والشحن والمؤقّت والأغاني والإشعارات (بيانات حقيقية).")
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .build()
        try {
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                startForeground(
                    NOTIF_ID,
                    notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (e: Exception) {
            // Platform refused the FGS start; keep the process alive as
            // long as it lasts and report the refusal on the page.
            IslandState.lastError = "START_REFUSED"
        }
    }

    override fun onDestroy() {
        IslandState.running = false
        IslandState.windowAttached = false
        if (IslandState.lastError == "OK") IslandState.lastError = "STOPPED"
        IslandState.testUntilMs = 0L
        batteryReceiver?.let {
            try {
                unregisterReceiver(it)
            } catch (e: Exception) {
                // already unregistered
            }
        }
        batteryReceiver = null
        composeView?.let { view ->
            try {
                windowManager?.removeView(view)
            } catch (e: Exception) {
                // view already gone
            }
        }
        composeView = null
        owner?.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        owner?.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        owner?.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        owner = null
        super.onDestroy()
    }

    /** Minimal owners so a ComposeView can live inside a Service window. */
    private class OverlayLifecycleOwner :
        LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {

        private val lifecycleRegistry = LifecycleRegistry(this)
        private val savedStateController = SavedStateRegistryController.create(this)
        private val store = ViewModelStore()

        fun performRestore() {
            savedStateController.performRestore(null)
        }

        fun handleLifecycleEvent(event: Lifecycle.Event) {
            lifecycleRegistry.handleLifecycleEvent(event)
        }

        override val lifecycle: Lifecycle get() = lifecycleRegistry
        override val viewModelStore: ViewModelStore get() = store
        override val savedStateRegistry: SavedStateRegistry
            get() = savedStateController.savedStateRegistry
    }

    companion object {
        const val ACTION_TIMER = "net.adnan120hz.launcher.action.ISLAND_TIMER"
        const val ACTION_REFRESH = "net.adnan120hz.launcher.action.ISLAND_REFRESH"
        const val ACTION_SHOW_NOW = "net.adnan120hz.launcher.action.ISLAND_SHOW_NOW"
        private const val NOTIF_ID = 2001

        /** Whether the island is supposed to run right now: user toggle
         *  on (0.8.0 pref) AND overlay granted. The follow-gate is
         *  checked by the callers that know the unlock state; the
         *  service itself only ever starts when a caller passes this
         *  gate, and the settings page reads the same state so page
         *  and service never disagree. */
        fun shouldBeRunning(context: Context): Boolean {
            val store = LauncherStore(context)
            return store.islandEnabled && Settings.canDrawOverlays(context)
        }

        /** Start (or nudge) the island foreground service. Uses
         *  startForegroundService — the ONLY start API that survives
         *  background restrictions on modern Android. Wrapped: a refused
         *  start is recorded, never thrown at the UI. */
        fun start(context: Context, action: String? = null): Boolean {
            return try {
                val intent = Intent(context, IslandService::class.java)
                if (action != null) intent.action = action
                if (android.os.Build.VERSION.SDK_INT >= 26) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                true
            } catch (e: Exception) {
                IslandState.lastError = "START_REFUSED"
                false
            }
        }

        /** Restart-if-needed: called from Home when it comes to the
         *  foreground, so a killed island revives itself without the
         *  user hunting for a toggle. Only acts when [shouldBeRunning]
         *  AND the follow-gate unlock flag is set. */
        fun ensureRunning(context: Context, unlocked: Boolean) {
            if (!unlocked) return
            if (!shouldBeRunning(context)) return
            if (!IslandState.running) start(context)
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, IslandService::class.java))
            } catch (e: Exception) {
                // already stopped
            }
        }
    }
}

/** The pill itself (corner island). Rest state: a compact glass
 *  pill at the top-left with the clock and an unread-notification
 *  slice. A new notification spring-expands it into the message
 *  island; music/charging/timer live in the same expanded morph.
 *  Width, height and corner radius all ride the iOS island spring
 *  (response 0.38, damping 0.78) and settle to a stop. */
@Composable
fun IslandPill() {
    val context = LocalContext.current
    val store = remember { LauncherStore(context) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(500)
            tick++
        }
    }

    // User-tuned geometry (0.7.0), re-read every tick so Settings
    // sliders reshape the island LIVE while it is on screen.
    val geoScale = store.islandScale
    val geoWidthFactor = store.islandWidthFactor
    // GLOBAL GLASS RULE: island is glass ONLY when the iOS 26 style is
    // effectively picked AND the global Liquid Glass switch is on;
    // otherwise it renders solid iOS 18. Never glass-off "iOS 26".
    val glassIsland = store.islandGlassStyleIs26()

    // Countdown is computed locally from the shared end-time each tick.
    val timerLeft = if (IslandState.timerEndAt > 0L) {
        ((IslandState.timerEndAt - System.currentTimeMillis()) / 1000L)
            .toInt().coerceAtLeast(0)
    } else {
        0
    }

    val controller = remember(tick) { activeMediaController(context) }
    val musicTitle = controller?.metadata
        ?.getString(MediaMetadata.METADATA_KEY_TITLE)
        ?: controller?.metadata
            ?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
    val musicArtist = controller?.metadata
        ?.getString(MediaMetadata.METADATA_KEY_ARTIST)
    val musicPlaying = controller?.playbackState?.state ==
        android.media.session.PlaybackState.STATE_PLAYING
    val musicArt = remember(controller?.metadata) {
        controller?.metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: controller?.metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
    }

    val charging = IslandState.chargingPct
    val nowMs = System.currentTimeMillis()
    // Test window (settings "show island now"): the pill stays
    // visibly pinned while it runs; the state below is still real data.
    val testActive = IslandState.testUntilMs > nowMs
    val expanded = IslandState.expandedNotif
    val mode = when {
        expanded != null && nowMs < IslandState.expandedUntilMs ->
            IslandMode.NOTIF
        timerLeft > 0 -> IslandMode.TIMER
        // MUSIC shows ONLY with a real title — no data, no state.
        !musicTitle.isNullOrBlank() -> IslandMode.MUSIC
        charging >= 0 && nowMs < IslandState.chargingExpandedUntilMs ->
            IslandMode.CHARGING
        else -> IslandMode.REST
    }

    // Auto-collapse the expansion when its window ends (tick-driven,
    // so the morph back to rest starts on time).
    LaunchedEffect(mode, IslandState.expandedUntilMs) {
        if (mode == IslandMode.NOTIF) {
            val wait = IslandState.expandedUntilMs - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            IslandState.collapseExpansion()
        }
    }

    val timeText = remember(tick) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
    }

    // Unread slice icons (real app icons, cached bitmaps).
    val unread = IslandState.unreadApps
    val unreadIcons = remember(unread) {
        unread.take(3).mapNotNull { u ->
            val bmp = IconBitmapCache.get(u.packageName) ?: try {
                context.packageManager
                    .getApplicationIcon(u.packageName)
                    .toBitmapSafe(96)
                    .also { IconBitmapCache.put(u.packageName, it) }
            } catch (e: Exception) {
                null
            }
            bmp?.let { u.packageName to it }
        }.toMap()
    }
    val notifIcon = remember(expanded?.packageName) {
        expanded?.let { n ->
            IconBitmapCache.get(n.packageName) ?: try {
                context.packageManager
                    .getApplicationIcon(n.packageName)
                    .toBitmapSafe(144)
                    .also { IconBitmapCache.put(n.packageName, it) }
            } catch (e: Exception) {
                null
            }
        }
    }

    IslandPillContent(
        mode = mode,
        scale = geoScale,
        widthFactor = geoWidthFactor,
        glass = glassIsland,
        timeText = timeText,
        chargingPct = charging,
        timerLeftSec = timerLeft,
        musicTitle = musicTitle,
        musicArtist = musicArtist,
        musicPlaying = musicPlaying,
        musicArt = musicArt,
        unread = unread,
        unreadIcons = unreadIcons,
        notif = if (mode == IslandMode.NOTIF) expanded else null,
        notifIcon = notifIcon,
        testActive = testActive,
        onTap = {
            when (mode) {
                IslandMode.NOTIF -> {
                    val n = expanded
                    IslandState.collapseExpansion()
                    if (n != null) {
                        val sent = try {
                            n.contentIntent?.send()
                            n.contentIntent != null
                        } catch (e: Exception) {
                            false
                        }
                        if (!sent) {
                            launchApp(context, n.packageName, null, null)
                        }
                    }
                }
                IslandMode.REST -> {
                    if (IslandState.latestNotif != null &&
                        IslandState.unreadTotal > 0
                    ) {
                        IslandState.expandLatest()
                    } else {
                        openLauncher(context)
                    }
                }
                IslandMode.MUSIC -> {
                    if (controller != null) {
                        if (musicPlaying) controller.transportControls.pause()
                        else controller.transportControls.play()
                    } else {
                        openLauncher(context)
                    }
                }
                else -> openLauncher(context)
            }
        },
        onDismissExpand = { IslandState.collapseExpansion() }
    )
}

private fun openLauncher(context: Context) {
    try {
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (e: Exception) {
        // launcher entry refused; nothing else to do
    }
}

/** "الآن" / "منذ ٣ دقائق" style relative time for the island. */
internal fun islandRelativeTime(postedAt: Long, nowMs: Long): String {
    val diffSec = ((nowMs - postedAt) / 1000L).coerceAtLeast(0)
    return when {
        diffSec < 60 -> "الآن"
        diffSec < 120 -> "منذ دقيقة"
        diffSec < 3600 -> "منذ ${diffSec / 60} دقيقة"
        diffSec < 7200 -> "منذ ساعة"
        else -> "منذ ${diffSec / 3600} ساعة"
    }
}

/**
 * The pill body, parameterised so the Dynamic Island settings page can
 * preview every state with the EXACT renderer the overlay uses. Real
 * overlay data flows in through [IslandPill]; the preview passes its
 * own values, so what the user tunes here is what appears on screen.
 *
 * Morph: width, height and corner radius spring together on the iOS
 * island spring; content crossfades with a scale settle. The pill is
 * anchored top-left by its window, so growth runs rightward and
 * downward out of the corner, like the approved storyboard.
 */
@Composable
fun IslandPillContent(
    mode: IslandMode,
    scale: Float,
    widthFactor: Float,
    glass: Boolean,
    timeText: String,
    chargingPct: Int,
    timerLeftSec: Int,
    musicTitle: String?,
    musicArtist: String?,
    musicPlaying: Boolean,
    musicArt: android.graphics.Bitmap? = null,
    unread: List<IslandUnread> = emptyList(),
    unreadIcons: Map<String, android.graphics.Bitmap> = emptyMap(),
    notif: IslandNotif? = null,
    notifIcon: android.graphics.Bitmap? = null,
    testActive: Boolean = false,
    onTap: () -> Unit = {},
    onDismissExpand: () -> Unit = {}
) {
    val screenWidthDp = androidx.compose.ui.platform.LocalConfiguration
        .current.screenWidthDp.toFloat()
    val unreadTotal = unread.sumOf { it.count }
    val sliceIcons = unread.take(3).size
    val restWidth = when {
        unreadTotal > 0 ->
            104f + 24f + (sliceIcons - 1).coerceAtLeast(0) * 13f +
                unreadTotal.toString().length * 7f
        chargingPct >= 0 -> 132f
        else -> 104f
    }
    val baseWidth = when (mode) {
        IslandMode.REST -> restWidth
        IslandMode.NOTIF -> minOf(308f, screenWidthDp - 20f)
        IslandMode.CHARGING -> 214f
        IslandMode.TIMER -> 196f
        IslandMode.MUSIC -> minOf(300f, screenWidthDp - 20f)
    }
    val baseHeight = when (mode) {
        IslandMode.REST -> 36f
        IslandMode.NOTIF -> 86f
        IslandMode.MUSIC -> 66f
        IslandMode.CHARGING, IslandMode.TIMER -> 52f
    }
    val baseRadius = when (mode) {
        IslandMode.REST -> 18f
        IslandMode.NOTIF -> 28f
        else -> 26f
    }
    // Measured iPhone island springs: expand soft with a gentle
    // overshoot (width 0.517/0.824, height 0.497/0.825), shrink
    // calm (0.479/0.894). Spec follows direction of travel;
    // Compose carries value + velocity across the switch.
    val expanding = mode != IslandMode.REST
    val morphW = if (expanding) {
        IosMotion.iosSpring<androidx.compose.ui.unit.Dp>(0.517f, 0.824f)
    } else {
        IosMotion.iosSpring<androidx.compose.ui.unit.Dp>(0.479f, 0.894f)
    }
    val morphH = if (expanding) {
        IosMotion.iosSpring<androidx.compose.ui.unit.Dp>(0.497f, 0.825f)
    } else {
        IosMotion.iosSpring<androidx.compose.ui.unit.Dp>(0.479f, 0.894f)
    }
    val width by animateDpAsState(
        (baseWidth * widthFactor * scale).dp, morphW, label = "islandWidth"
    )
    val height by animateDpAsState(
        (baseHeight * scale).dp, morphH, label = "islandHeight"
    )
    // Merge-drops morph (UI Moments "Merge Drops", MIT): during
    // expansion the corner radius springs past its target toward
    // a full pill (gooey bridge feel), then settles — spring-only
    // approximation, no shader cost.
    val radius by animateDpAsState(
        (baseRadius * scale).dp,
        if (expanding) {
            IosMotion.iosSpring<androidx.compose.ui.unit.Dp>(0.483f, 0.62f)
        } else {
            IosMotion.iosSpring<androidx.compose.ui.unit.Dp>(0.479f, 0.894f)
        },
        label = "islandRadius"
    )
    val stretchY = remember { Animatable(1f) }
    LaunchedEffect(mode) {
        if (mode != IslandMode.REST) {
            stretchY.animateTo(1.05f, IosMotion.iosSpring<Float>(0.16f, 0.9f))
            stretchY.animateTo(1f, IosMotion.IslandSqueeze)
        }
    }
    // Shrink squeeze: compress to ~0.94 of width on the way down,
    // then settle (measured 0.46/0.555).
    val squeeze = remember { Animatable(1f) }
    var wasExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(mode) {
        if (mode != IslandMode.REST) {
            wasExpanded = true
        } else if (wasExpanded) {
            wasExpanded = false
            squeeze.animateTo(0.94f, IosMotion.iosSpring<Float>(0.18f, 0.9f))
            squeeze.animateTo(1f, IosMotion.IslandSqueeze)
        }
    }

    val fontK = scale.coerceIn(0.8f, 1.3f)
    val shape = RoundedCornerShape(radius)

    val (interaction, pressScale) = rememberPressInteraction(0.95f)
    var dragAccum by remember { mutableStateOf(0f) }

    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .graphicsLayer {
                scaleX = pressScale * squeeze.value
                scaleY = pressScale * stretchY.value
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
            }
            .shadow(
                elevation = 14.dp,
                shape = shape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = 0.25f),
                spotColor = Color.Black.copy(alpha = 0.40f)
            )
            .clip(shape)
            .then(
                if (glass) {
                    // Clock-glass, island flavour: translucent dark
                    // glass with the clock's top-light gradient and
                    // sheen. No border, no rim — shadow does the lift.
                    Modifier.background(
                        Brush.verticalGradient(
                            listOf(
                                Color(0xFF1A1D24).copy(alpha = 0.88f),
                                Color.Black.copy(alpha = 0.93f)
                            )
                        )
                    )
                } else {
                    Modifier.background(Color.Black)
                }
            )
            .clickable(
                interactionSource = interaction,
                indication = null
            ) { onTap() }
            .pointerInput(mode) {
                detectVerticalDragGestures(
                    onDragStart = { dragAccum = 0f },
                    onDragEnd = {
                        if (dragAccum < -28f) onDismissExpand()
                        dragAccum = 0f
                    },
                    onDragCancel = { dragAccum = 0f }
                ) { _, dragAmount -> dragAccum += dragAmount }
            }
    ) {
        if (glass) {
            // Clock top-light gradient (white 44->0 over the top half).
            Box(
                Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.White.copy(alpha = 0.17f),
                            0.5f to Color.White.copy(alpha = 0f),
                            1f to Color(0xFF0A0C10).copy(alpha = 0.11f)
                        )
                    )
            )
            // Sheen.
            Box(
                Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.10f),
                                Color.White.copy(alpha = 0.02f)
                            )
                        )
                    )
            )
        }
        androidx.compose.animation.AnimatedContent(
            targetState = mode,
            transitionSpec = {
                // Content blooms in ~80ms after the shape starts
                // moving (measured iPhone behaviour); the shape
                // itself never cross-fades.
                (androidx.compose.animation.fadeIn(IosMotion.IslandAppear) +
                    androidx.compose.animation.scaleIn(
                        initialScale = 0.92f,
                        animationSpec = IosMotion.IslandAppear,
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
                    )) togetherWith
                    (androidx.compose.animation.fadeOut(
                        androidx.compose.animation.core.tween(110)
                    ) + androidx.compose.animation.scaleOut(
                        targetScale = 0.92f,
                        animationSpec = androidx.compose.animation.core.tween(110),
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
                    ))
            },
            contentAlignment = Alignment.CenterStart,
            label = "islandContent",
            modifier = Modifier.matchParentSize()
        ) { targetMode ->
            IslandContentEnter(modeKey = targetMode) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .padding(horizontal = (14 * fontK).dp),
                contentAlignment = Alignment.CenterStart
            ) {
                when (targetMode) {
                    IslandMode.REST -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = timeText,
                                fontSize = (15 * fontK).sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                            when {
                                unreadTotal > 0 -> {
                                    Spacer(modifier = Modifier.width(9.dp))
                                    // Overlapping unread app icons.
                                    Box {
                                        unread.take(3).forEachIndexed { i, u ->
                                            val bmp = unreadIcons[u.packageName]
                                            Box(
                                                modifier = Modifier
                                                    .padding(start = (i * 13).dp)
                                                    .size((20 * fontK).dp)
                                                    .clip(RoundedCornerShape(50))
                                                    .background(
                                                        Color.White.copy(alpha = 0.18f)
                                                    ),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                if (bmp != null) {
                                                    androidx.compose.foundation.Image(
                                                        bitmap = bmp.asImageBitmap(),
                                                        contentDescription = null,
                                                        modifier = Modifier.matchParentSize()
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = unreadTotal.toString(),
                                        fontSize = (13 * fontK).sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White
                                    )
                                }
                                chargingPct >= 0 -> {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    CcGlyphIcon(
                                        CcGlyph.BATTERY,
                                        Color(0xFF30D158),
                                        Modifier.size((20 * fontK).dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "$chargingPct%",
                                        fontSize = (13 * fontK).sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White
                                    )
                                }
                            }
                        }
                    }
                    IslandMode.NOTIF -> {
                        val n = notif
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size((42 * fontK).dp)
                                    .clip(RoundedCornerShape((11 * fontK).dp))
                                    .background(Color.White.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (notifIcon != null) {
                                    androidx.compose.foundation.Image(
                                        bitmap = notifIcon.asImageBitmap(),
                                        contentDescription = null,
                                        modifier = Modifier.matchParentSize()
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(11.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = n?.appLabel ?: "",
                                    fontSize = (15 * fontK).sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val line = when {
                                    n == null -> ""
                                    n.title.isNotBlank() && n.text.isNotBlank() &&
                                        n.title != n.appLabel ->
                                        "${n.title}: ${n.text}"
                                    n.text.isNotBlank() -> n.text
                                    else -> n.title
                                }
                                Text(
                                    text = line,
                                    fontSize = (13 * fontK).sp,
                                    color = Color.White.copy(alpha = 0.88f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = n?.let {
                                        islandRelativeTime(
                                            it.postedAt,
                                            System.currentTimeMillis()
                                        )
                                    } ?: "",
                                    fontSize = (11 * fontK).sp,
                                    color = Color.White.copy(alpha = 0.60f)
                                )
                            }
                        }
                    }
                    IslandMode.CHARGING -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CcGlyphIcon(
                                CcGlyph.BATTERY,
                                Color(0xFF30D158),
                                Modifier.size((26 * fontK).dp)
                            )
                            Spacer(modifier = Modifier.width(9.dp))
                            Text(
                                text = "جارٍ الشحن · $chargingPct%",
                                fontSize = (14 * fontK).sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                        }
                    }
                    IslandMode.TIMER -> {
                        val mm = timerLeftSec / 60
                        val ss = timerLeftSec % 60
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CcGlyphIcon(
                                CcGlyph.TIMER,
                                Color(0xFFFF9F0A),
                                Modifier.size((24 * fontK).dp)
                            )
                            Spacer(modifier = Modifier.width(9.dp))
                            Text(
                                text = "المؤقّت %d:%02d".format(mm, ss),
                                fontSize = (14 * fontK).sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                        }
                    }
                    IslandMode.MUSIC -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (musicArt != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = musicArt.asImageBitmap(),
                                    contentDescription = null,
                                    modifier = Modifier
                                        .size((42 * fontK).dp)
                                        .clip(RoundedCornerShape((10 * fontK).dp))
                                )
                            } else {
                                CcGlyphIcon(
                                    CcGlyph.MUSIC_NOTE,
                                    Color(0xFF30D158),
                                    Modifier.size((26 * fontK).dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = musicTitle ?: "",
                                    fontSize = (14 * fontK).sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (!musicArtist.isNullOrBlank()) {
                                    Text(
                                        text = musicArtist,
                                        fontSize = (12 * fontK).sp,
                                        color = Color.White.copy(alpha = 0.75f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            CcGlyphIcon(
                                if (musicPlaying) CcGlyph.PAUSE else CcGlyph.PLAY,
                                Color.White,
                                Modifier.size((24 * fontK).dp)
                            )
                        }
                    }
                }
            }
            }
        }
    }
}

/** Island content entrance: waits ~80ms, then blooms from blur +
 *  0.92 scale on the measured appear spring (0.483/0.62). */
@Composable
private fun IslandContentEnter(
    modeKey: IslandMode,
    content: @Composable () -> Unit
) {
    val progress = remember(modeKey) { Animatable(0f) }
    LaunchedEffect(modeKey) {
        delay(80)
        progress.animateTo(1f, IosMotion.IslandAppear)
    }
    Box(
        modifier = Modifier
            .graphicsLayer {
                alpha = progress.value
                val s = 0.92f + 0.08f * progress.value
                scaleX = s
                scaleY = s
                transformOrigin = TransformOrigin(0f, 0.5f)
            }
            .blur(((1f - progress.value) * 8f).dp)
    ) {
        content()
    }
}
