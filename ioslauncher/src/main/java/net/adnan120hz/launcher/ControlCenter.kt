package net.adnan120hz.launcher

import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Control Center (Device Agent redesign): a floating borderless
 * clock-glass panel over a blurred, slightly darkened home screen.
 * One progress scalar (owned by Home) drives panel travel, scale,
 * scrim and the home blur behind it; the panel is finger-tracked
 * both ways and released with velocity projection.
 *
 * Every control is real:
 *  - Connectivity cluster ALWAYS shows airplane / mobile data /
 *    Wi-Fi / Bluetooth with live states (broadcast receivers +
 *    content observer, never stale). Toggles run through the
 *    Shizuku shell bridge when live — one tap, optimistic state
 *    confirmed by the receivers — else fall back to in-place
 *    system panels / dialogs, never a dump into Settings.
 *  - Flashlight = CameraManager torch. Brightness/volume = glass
 *    sliders wired to the real system values. Rotation lock =
 *    Settings.System. DND = NotificationManager policy. Location
 *    = shell toggle or location settings. Shortcuts open real apps.
 */
@Composable
fun ControlCenterPanel(
    style: CcStyle,
    glassEnabled: Boolean,
    tier: PerfTier,
    screenHeight: Dp,
    progress: Float,
    onProgressDrag: (Float) -> Unit,
    onRelease: (Float) -> Unit,
    onClose: () -> Unit,
    onLockNow: () -> Unit
) {
    val glass = style == CcStyle.IOS26
    val density = LocalDensity.current
    var panelHeightPx by remember { mutableIntStateOf(1) }
    val statusTopDp = with(density) {
        androidx.compose.foundation.layout.WindowInsets.statusBars
            .getTop(this).toDp()
    }
    val topMarginPx = with(density) { (statusTopDp + 54.dp).toPx() }
    val entered = progress > 0.05f

    Box(modifier = Modifier.fillMaxSize()) {
        // Scrim over the (caller-blurred) home screen.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.22f * progress))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onClose() }
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .offset {
                    IntOffset(
                        0,
                        (topMarginPx - (1f - progress) *
                            (panelHeightPx + topMarginPx)).roundToInt()
                    )
                }
                .graphicsLayer {
                    val s = 0.97f + 0.03f * progress
                    scaleX = s
                    scaleY = s
                    transformOrigin = TransformOrigin(0.5f, 0f)
                    alpha = (progress * 1.6f).coerceIn(0f, 1f)
                }
                .onSizeChanged { panelHeightPx = it.height.coerceAtLeast(1) }
        ) {
            val shape = RoundedCornerShape(40.dp)
            if (glass) {
                ClockGlassSurface(
                    shape = shape,
                    modifier = Modifier.matchParentSize(),
                    whiteTint = 0.10f,
                    darkShade = 0.30f,
                    shadowElevation = 22f
                )
            } else {
                Box(
                    Modifier
                        .matchParentSize()
                        .shadow(16.dp, shape, clip = false)
                        .clip(shape)
                        .background(Color(0xFF17171A))
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(panelHeightPx) {
                        val tracker = VelocityTracker()
                        detectVerticalDragGestures(
                            onDragStart = { tracker.resetTracking() },
                            onDragEnd = {
                                val v = tracker.calculateVelocity().y
                                onRelease(v / panelHeightPx.toFloat())
                            },
                            onDragCancel = { onRelease(0f) }
                        ) { change, dragAmount ->
                            change.consume()
                            tracker.addPosition(
                                change.uptimeMillis, change.position
                            )
                            onProgressDrag(
                                dragAmount / panelHeightPx.toFloat()
                            )
                        }
                    }
                    .padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 18.dp)
            ) {
                ModuleEnter(index = 0, entered = entered) {
                    CcTopRow(glass = glass)
                }
                Spacer(modifier = Modifier.height(14.dp))
                ModuleEnter(index = 1, entered = entered) {
                    CcMiddleRow(glass = glass)
                }
                Spacer(modifier = Modifier.height(14.dp))
                ModuleEnter(index = 2, entered = entered) {
                    CcShortcutsRow(glass = glass, onLockNow = onLockNow)
                }
            }
        }
    }
}

/** Staggered spring entrance for panel modules; settles and stops. */
@Composable
private fun ModuleEnter(
    index: Int,
    entered: Boolean,
    content: @Composable () -> Unit
) {
    val anim = remember { Animatable(0f) }
    LaunchedEffect(entered) {
        if (entered) {
            delay(index * 40L)
            anim.animateTo(1f, IosMotion.Snappy)
        } else {
            anim.snapTo(0f)
        }
    }
    Box(
        modifier = Modifier.graphicsLayer {
            alpha = anim.value
            translationY = (1f - anim.value) * 26f
            val s = 0.96f + 0.04f * anim.value
            scaleX = s
            scaleY = s
        }
    ) {
        content()
    }
}

// ---------------------------------------------------------------- top row

@Composable
private fun CcTopRow(glass: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ConnectivityModule(glass = glass, modifier = Modifier.weight(1f))
        MusicModule(glass = glass, modifier = Modifier.weight(1f))
    }
}

/** Clock-glass module plate (borderless, soft shadow). */
@Composable
private fun ModulePlate(
    glass: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(if (glass) 30.dp else 22.dp)
    Box(modifier = modifier) {
        if (glass) {
            ClockGlassSurface(
                shape = shape,
                modifier = Modifier.matchParentSize(),
                whiteTint = 0.13f,
                darkShade = 0.16f,
                shadowElevation = 10f
            )
        } else {
            Box(
                Modifier
                    .matchParentSize()
                    .shadow(6.dp, shape, clip = false)
                    .clip(shape)
                    .background(Color(0xFF2C2C2E))
            )
        }
        Box(modifier = Modifier.padding(12.dp)) { content() }
    }
}

/**
 * Round glass toggle: lit solid colour when on, dim glass when off.
 * Press answers on pointer-down; colour crossfades on a spring.
 */
@Composable
private fun RoundToggle(
    glyph: CcGlyph,
    glass: Boolean,
    active: Boolean,
    activeColor: Color,
    glyphColor: Color = Color.White,
    inactiveGlyphColor: Color = Color.White,
    size: Dp = 56.dp,
    glyphSize: Dp = 27.dp,
    onClick: () -> Unit
) {
    val (pressSource, jellyX, jellyY) = rememberJellyPress(0.9f)
    val bg by animateColorAsState(
        targetValue = when {
            active -> activeColor
            glass -> Color.White.copy(alpha = 0.16f)
            else -> Color(0xFF48484A)
        },
        animationSpec = IosMotion.iosSpring<Color>(0.344f, 1f),
        label = "toggleBg"
    )
    val glyphTint by animateColorAsState(
        targetValue = if (active) glyphColor else inactiveGlyphColor,
        animationSpec = IosMotion.iosSpring<Color>(0.344f, 1f),
        label = "toggleGlyph"
    )
    Box(
        modifier = Modifier
            .size(size)
            .graphicsLayer {
                scaleX = jellyX
                scaleY = jellyY
            }
            .shadow(
                elevation = if (active) 10.dp else 5.dp,
                shape = RoundedCornerShape(50),
                clip = false,
                ambientColor = Color.Black.copy(alpha = 0.18f),
                spotColor = Color.Black.copy(alpha = 0.30f)
            )
            .clip(RoundedCornerShape(50))
            .background(bg)
            .clickable(
                interactionSource = pressSource,
                indication = null
            ) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        CcGlyphIcon(glyph = glyph, color = glyphTint, modifier = Modifier.size(glyphSize))
    }
}

/**
 * Live connectivity states. Broadcast receivers + a content
 * observer keep every tile truthful; a slow tick re-reads as a
 * safety net. Optimistic overrides make taps feel instant while
 * the system catches up (cleared on the next confirmed read).
 */
@Composable
private fun ConnectivityModule(glass: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    var wifiOverride by remember { mutableStateOf<Boolean?>(null) }
    var dataOverride by remember { mutableStateOf<Boolean?>(null) }
    var btOverride by remember { mutableStateOf<Boolean?>(null) }
    var airplaneOverride by remember { mutableStateOf<Boolean?>(null) }
    var hint by remember { mutableStateOf<String?>(null) }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                tick++
            }
        }
        val filter = IntentFilter().apply {
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
        }
        try {
            context.registerReceiver(receiver, filter)
        } catch (e: Exception) {
            // receivers are a freshness aid; the tick still covers us
        }
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                tick++
            }
        }
        try {
            context.contentResolver.registerContentObserver(
                Settings.Global.getUriFor("mobile_data"), false, observer
            )
        } catch (e: Exception) {
            // observer optional
        }
        onDispose {
            try {
                context.unregisterReceiver(receiver)
            } catch (e: Exception) {
                // already gone
            }
            try {
                context.contentResolver.unregisterContentObserver(observer)
            } catch (e: Exception) {
                // already gone
            }
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2000)
            tick++
        }
    }
    LaunchedEffect(hint) {
        if (hint != null) {
            delay(3500)
            hint = null
        }
    }

    val wifiOn = wifiOverride ?: remember(tick) { isWifiEnabled(context) }
    val dataOn = dataOverride ?: remember(tick) { isMobileDataEnabled(context) }
    val btOn = btOverride ?: remember(tick) { isBluetoothEnabled(context) }
    val airplaneOn = airplaneOverride ?: remember(tick) { isAirplaneOn(context) }

    // Confirmed reads clear the optimistic overrides.
    LaunchedEffect(tick) {
        wifiOverride = null
        dataOverride = null
        btOverride = null
        airplaneOverride = null
    }

    fun handleOutcome(outcome: ToggleOutcome, revert: () -> Unit) {
        when (outcome) {
            ToggleOutcome.NEEDS_SHIZUKU_PERMISSION -> {
                revert()
                hint = "وافق على إذن Shizuku وبعدين دوس تاني"
            }
            ToggleOutcome.FALLBACK -> revert()
            ToggleOutcome.SHELL -> Unit
        }
    }

    ModulePlate(glass = glass, modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RoundToggle(
                    glyph = CcGlyph.PLANE,
                    glass = glass,
                    active = airplaneOn,
                    activeColor = Color(0xFFFF9F0A),
                    onClick = {
                        val target = !airplaneOn
                        airplaneOverride = target
                        handleOutcome(
                            toggleAirplane(context, target) { ok ->
                                if (!ok) airplaneOverride = null
                                tick++
                            }
                        ) { airplaneOverride = null }
                    }
                )
                RoundToggle(
                    glyph = CcGlyph.DATA,
                    glass = glass,
                    active = dataOn,
                    activeColor = Color(0xFF30D158),
                    onClick = {
                        val target = !dataOn
                        dataOverride = target
                        handleOutcome(
                            toggleMobileData(context, target) { ok ->
                                if (!ok) dataOverride = null
                                tick++
                            }
                        ) { dataOverride = null }
                    }
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RoundToggle(
                    glyph = CcGlyph.WIFI,
                    glass = glass,
                    active = wifiOn,
                    activeColor = Color(0xFF0A84FF),
                    onClick = {
                        val target = !wifiOn
                        wifiOverride = target
                        handleOutcome(
                            toggleWifi(context, target) { ok ->
                                if (!ok) wifiOverride = null
                                tick++
                            }
                        ) { wifiOverride = null }
                    }
                )
                RoundToggle(
                    glyph = CcGlyph.BLUETOOTH,
                    glass = glass,
                    active = btOn,
                    activeColor = Color(0xFF0A84FF),
                    onClick = {
                        val target = !btOn
                        btOverride = target
                        handleOutcome(
                            toggleBluetooth(context, target) { ok ->
                                if (!ok) btOverride = null
                                tick++
                            }
                        ) { btOverride = null }
                    }
                )
            }
            if (hint != null) {
                Text(
                    text = hint ?: "",
                    fontSize = 11.sp,
                    color = Color.White.copy(alpha = 0.9f)
                )
            }
        }
    }
}

@Composable
private fun MusicModule(glass: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2000)
            tick++
        }
    }
    val controller = remember(tick) { activeMediaController(context) }
    val granted = remember(tick) { notificationListenerGranted(context) }
    val ink = Color.White
    val subInk = Color.White.copy(alpha = 0.72f)

    ModulePlate(glass = glass, modifier = modifier) {
        Column {
            when {
                !granted -> {
                    CcGlyphIcon(CcGlyph.MUSIC_NOTE, ink, Modifier.size(22.dp))
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "الموسيقى",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ink
                    )
                    Text(
                        text = "محتاج إذن الوصول للإشعارات عشان أعرض الأغنية وأتحكم فيها.",
                        fontSize = 11.sp,
                        color = subInk
                    )
                    TextButton(onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }) {
                        Text("اسمح", fontSize = 12.sp)
                    }
                }
                controller == null -> {
                    CcGlyphIcon(CcGlyph.MUSIC_NOTE, ink, Modifier.size(22.dp))
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "مفيش موسيقى شغالة",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ink
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    MusicTransportRow(
                        playing = false,
                        enabled = false,
                        onPrev = {},
                        onPlayPause = {},
                        onNext = {}
                    )
                }
                else -> {
                    val metadata = controller.metadata
                    val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
                        ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
                        ?: "غير معروف"
                    val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
                    val art = remember(metadata) {
                        metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    }
                    val playing = controller.playbackState?.state ==
                        android.media.session.PlaybackState.STATE_PLAYING
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (art != null) {
                            Image(
                                bitmap = art.asImageBitmap(),
                                contentDescription = null,
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(9.dp))
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(Color.White.copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center
                            ) {
                                CcGlyphIcon(
                                    CcGlyph.MUSIC_NOTE, ink, Modifier.size(20.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (artist.isNotBlank()) {
                                Text(
                                    text = artist,
                                    fontSize = 11.sp,
                                    color = subInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    MusicTransportRow(
                        playing = playing,
                        enabled = true,
                        onPrev = { controller.transportControls.skipToPrevious() },
                        onPlayPause = {
                            if (playing) controller.transportControls.pause()
                            else controller.transportControls.play()
                            tick++
                        },
                        onNext = { controller.transportControls.skipToNext() }
                    )
                }
            }
        }
    }
}

@Composable
private fun MusicTransportRow(
    playing: Boolean,
    enabled: Boolean,
    onPrev: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit
) {
    val alpha = if (enabled) 1f else 0.4f
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        TransportButton(CcGlyph.PREV, 20.dp, alpha, enabled, onPrev)
        TransportButton(
            if (playing) CcGlyph.PAUSE else CcGlyph.PLAY,
            28.dp, alpha, enabled, onPlayPause
        )
        TransportButton(CcGlyph.NEXT, 20.dp, alpha, enabled, onNext)
    }
}

@Composable
private fun TransportButton(
    glyph: CcGlyph,
    glyphSize: Dp,
    alpha: Float,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val (pressSource, pressScale) = rememberPressInteraction(0.88f)
    Box(
        modifier = Modifier
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
                this.alpha = alpha
            }
            .clip(RoundedCornerShape(50))
            .clickable(
                interactionSource = pressSource,
                indication = null,
                enabled = enabled
            ) { onClick() }
            .padding(6.dp)
    ) {
        CcGlyphIcon(glyph, Color.White, Modifier.size(glyphSize))
    }
}

// ------------------------------------------------------------- middle row

@Composable
private fun CcMiddleRow(glass: Boolean) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2000)
            tick++
        }
    }
    val canWrite = remember(tick) { canWriteSystemSettings(context) }
    val rotationLocked = remember(tick, canWrite) {
        if (canWrite) {
            try {
                Settings.System.getInt(
                    context.contentResolver,
                    Settings.System.ACCELEROMETER_ROTATION, 1
                ) == 0
            } catch (e: Exception) {
                false
            }
        } else {
            false
        }
    }
    val nm = remember {
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }
    val dndAccess = remember(tick) { nm.isNotificationPolicyAccessGranted }
    val dndOn = remember(tick, dndAccess) {
        dndAccess && nm.currentInterruptionFilter !=
            NotificationManager.INTERRUPTION_FILTER_ALL
    }
    val locationOn = remember(tick) { isLocationEnabled(context) }

    var torchOn by remember { mutableStateOf(false) }
    val cm = remember {
        context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    }
    DisposableEffect(cm) {
        val callback = object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                if (cameraId == torchCameraId(context)) torchOn = enabled
            }
        }
        cm.registerTorchCallback(callback, Handler(Looper.getMainLooper()))
        onDispose { cm.unregisterTorchCallback(callback) }
    }

    fun openWriteSettingsGrant() {
        context.startActivity(
            Intent(
                Settings.ACTION_MANAGE_WRITE_SETTINGS,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Two vertical glass sliders (left, iOS arrangement).
        BrightnessCapsule(glass = glass, canWrite = canWrite, onNeedGrant = {
            openWriteSettingsGrant()
        })
        VolumeCapsule(glass = glass)
        // 2x2 toggles (right): rotation, DND, flashlight, location.
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RoundToggle(
                    glyph = CcGlyph.ROTATION_LOCK,
                    glass = glass,
                    active = rotationLocked,
                    activeColor = Color.White,
                    glyphColor = Color(0xFFFF453A),
                    size = 62.dp,
                    glyphSize = 30.dp,
                    onClick = {
                        if (canWrite) {
                            try {
                                Settings.System.putInt(
                                    context.contentResolver,
                                    Settings.System.ACCELEROMETER_ROTATION,
                                    if (rotationLocked) 1 else 0
                                )
                            } catch (e: Exception) {
                                // write refused; state re-reads next tick
                            }
                            tick++
                        } else {
                            openWriteSettingsGrant()
                        }
                    }
                )
                RoundToggle(
                    glyph = CcGlyph.MOON,
                    glass = glass,
                    active = dndOn,
                    activeColor = Color(0xFF5E5CE6),
                    size = 62.dp,
                    glyphSize = 30.dp,
                    onClick = {
                        if (dndAccess) {
                            nm.setInterruptionFilter(
                                if (dndOn) {
                                    NotificationManager.INTERRUPTION_FILTER_ALL
                                } else {
                                    NotificationManager.INTERRUPTION_FILTER_PRIORITY
                                }
                            )
                            tick++
                        } else {
                            context.startActivity(
                                Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RoundToggle(
                    glyph = CcGlyph.FLASHLIGHT,
                    glass = glass,
                    active = torchOn,
                    activeColor = Color.White,
                    glyphColor = Color(0xFF1C1C1E),
                    size = 62.dp,
                    glyphSize = 30.dp,
                    onClick = {
                        val target = !torchOn
                        if (setTorch(context, target)) torchOn = target
                    }
                )
                RoundToggle(
                    glyph = CcGlyph.LOCATION,
                    glass = glass,
                    active = locationOn,
                    activeColor = Color(0xFF0A84FF),
                    size = 62.dp,
                    glyphSize = 30.dp,
                    onClick = {
                        openLocationPanel(context)
                        tick++
                    }
                )
            }
        }
    }
}

/**
 * Vertical glass slider: clock-glass track, white fill rising from
 * the bottom with a rounded top, 3D glyph anchored at the foot.
 * Dragging jumps to the finger (iOS behaviour); the fill springs
 * when the value changes externally and the capsule pops slightly
 * while held.
 */
@Composable
private fun CapsuleSlider(
    glass: Boolean,
    glyph: CcGlyph,
    fraction: Float,
    onFractionChange: (Float) -> Unit,
    onTap: () -> Unit
) {
    val shape = RoundedCornerShape(28.dp)
    val heightDp = 140.dp
    var dragging by remember { mutableStateOf(false) }
    val animatedFraction by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = if (dragging) {
            androidx.compose.animation.core.snap()
        } else {
            IosMotion.Precise
        },
        label = "capsuleFill"
    )
    // Detent feel (UI Moments "Detent Dial", MIT): the value
    // settles into 16 detents with a haptic tick per step, and
    // the capsule stretches elastically while held.
    val detentFraction = (kotlin.math.round(fraction * 16f) / 16f)
        .coerceIn(0f, 1f)
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    var lastDetent by remember { mutableStateOf(detentFraction) }
    LaunchedEffect(detentFraction) {
        if (dragging && detentFraction != lastDetent) {
            haptics.performHapticFeedback(
                androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove
            )
        }
        lastDetent = detentFraction
    }
    val popScaleX by animateFloatAsState(
        targetValue = if (dragging) 1.03f else 1f,
        animationSpec = IosMotion.PressRelease,
        label = "capsulePopX"
    )
    val popScaleY by animateFloatAsState(
        targetValue = if (dragging) 1.06f else 1f,
        animationSpec = IosMotion.PressRelease,
        label = "capsulePopY"
    )
    val density = LocalDensity.current
    val heightPx = with(density) { heightDp.toPx() }
    Box(
        modifier = Modifier
            .width(62.dp)
            .height(heightDp)
            .graphicsLayer {
                scaleX = popScaleX
                scaleY = popScaleY
            }
    ) {
        if (glass) {
            ClockGlassSurface(
                shape = shape,
                modifier = Modifier.matchParentSize(),
                whiteTint = 0.13f,
                darkShade = 0.22f,
                shadowElevation = 10f
            )
        } else {
            Box(
                Modifier
                    .matchParentSize()
                    .shadow(6.dp, shape, clip = false)
                    .clip(shape)
                    .background(Color(0xFF2C2C2E))
            )
        }
        // White fill from the bottom, rounded top edge.
        if (animatedFraction > 0.004f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height((heightDp.value * animatedFraction).dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(Color.White.copy(alpha = 0.95f))
            )
        }
        Box(
            modifier = Modifier
                .matchParentSize()
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            dragging = true
                            onFractionChange(
                                (1f - offset.y / heightPx).coerceIn(0f, 1f)
                            )
                        },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false }
                    ) { change, _ ->
                        change.consume()
                        onFractionChange(
                            (1f - change.position.y / heightPx)
                                .coerceIn(0f, 1f)
                        )
                    }
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onTap() },
            contentAlignment = Alignment.BottomCenter
        ) {
            CcGlyphIcon(
                glyph = glyph,
                color = if (animatedFraction > 0.18f) {
                    Color(0xFF3A3A3C)
                } else {
                    Color.White
                },
                modifier = Modifier
                    .padding(bottom = 13.dp)
                    .size(25.dp)
            )
        }
    }
}

@Composable
private fun BrightnessCapsule(
    glass: Boolean,
    canWrite: Boolean,
    onNeedGrant: () -> Unit
) {
    val context = LocalContext.current
    var fraction by remember { mutableFloatStateOf(systemBrightness01(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2500)
            fraction = systemBrightness01(context)
        }
    }
    CapsuleSlider(
        glass = glass,
        glyph = CcGlyph.SUN,
        fraction = if (canWrite) fraction else 0.0f,
        onFractionChange = { f ->
            if (canWrite) {
                fraction = f.coerceIn(0.02f, 1f)
                setSystemBrightness01(context, fraction)
            }
        },
        onTap = {
            if (!canWrite) onNeedGrant()
        }
    )
}

@Composable
private fun VolumeCapsule(glass: Boolean) {
    val context = LocalContext.current
    val am = remember {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    var fraction by remember {
        mutableFloatStateOf(
            am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() /
                am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    .coerceAtLeast(1)
        )
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2000)
            fraction = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                .toFloat() /
                am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    .coerceAtLeast(1)
        }
    }
    CapsuleSlider(
        glass = glass,
        glyph = CcGlyph.SPEAKER,
        fraction = fraction,
        onFractionChange = { f ->
            fraction = f.coerceIn(0f, 1f)
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            am.setStreamVolume(
                AudioManager.STREAM_MUSIC,
                (fraction * max).roundToInt(),
                0
            )
        },
        onTap = {
            context.startActivity(
                Intent(Settings.Panel.ACTION_VOLUME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    )
}

// -------------------------------------------------------------- shortcuts

private data class CcShortcut(
    val glyph: CcGlyph,
    val label: String,
    val intent: Intent
)

@Composable
private fun CcShortcutsRow(glass: Boolean, onLockNow: () -> Unit) {
    val context = LocalContext.current
    val shortcuts = remember { buildCcShortcuts(context) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        shortcuts.forEach { item ->
            ShortcutCircle(
                glyph = item.glyph,
                label = item.label,
                glass = glass,
                onClick = {
                    context.startActivity(
                        item.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            )
        }
        ShortcutCircle(
            glyph = CcGlyph.LOCK,
            label = "قفل",
            glass = glass,
            onClick = {
                // Real lock: power key through the shell bridge
                // (Device Agent's lock screen takes over). Without
                // the bridge there is no honest lock from a
                // launcher, so just close the panel.
                val outcome = shellToggle("input keyevent 26") { }
                if (outcome != ToggleOutcome.SHELL) onLockNow()
            }
        )
        ShortcutCircle(
            glyph = CcGlyph.GEAR,
            label = "الإعدادات",
            glass = glass,
            onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        )
    }
}

@Composable
private fun ShortcutCircle(
    glyph: CcGlyph,
    label: String,
    glass: Boolean,
    onClick: () -> Unit
) {
    val (pressSource, jellyX, jellyY) = rememberJellyPress(0.9f)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .graphicsLayer {
                    scaleX = jellyX
                    scaleY = jellyY
                }
                .shadow(
                    elevation = 7.dp,
                    shape = RoundedCornerShape(50),
                    clip = false,
                    ambientColor = Color.Black.copy(alpha = 0.16f),
                    spotColor = Color.Black.copy(alpha = 0.28f)
                )
                .clip(RoundedCornerShape(50))
                .background(
                    if (glass) Color.White.copy(alpha = 0.16f)
                    else Color(0xFF2C2C2E)
                )
                .clickable(
                    interactionSource = pressSource,
                    indication = null
                ) { onClick() },
            contentAlignment = Alignment.Center
        ) {
            CcGlyphIcon(glyph = glyph, color = Color.White, modifier = Modifier.size(25.dp))
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            fontSize = 9.sp,
            color = Color.White.copy(alpha = 0.85f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Real shortcuts: entries appear only when the target app exists. */
private fun buildCcShortcuts(context: Context): List<CcShortcut> {
    val pm = context.packageManager
    fun launchIntentFor(pkg: String?): Intent? {
        if (pkg == null) return null
        return pm.getLaunchIntentForPackage(pkg)
    }
    fun resolve(intent: Intent): String? = try {
        pm.resolveActivity(intent, 0)?.activityInfo?.packageName
            ?.takeIf { it != "android" }
    } catch (e: Exception) {
        null
    }

    val result = mutableListOf<CcShortcut>()

    val cameraPkg = if (isPackageInstalled(context, IconMap.CAMERA26_PACKAGE)) {
        IconMap.CAMERA26_PACKAGE
    } else {
        resolve(Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
    }
    launchIntentFor(cameraPkg)?.let {
        result.add(CcShortcut(CcGlyph.CAMERA, "الكاميرا", it))
    }

    val calcPkg = resolve(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALCULATOR)
    )
    launchIntentFor(calcPkg)?.let {
        result.add(CcShortcut(CcGlyph.CALCULATOR, "الحاسبة", it))
    }

    val clockPkg = resolve(
        Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)
    )
    clockPkg?.let { pkg ->
        launchIntentFor(pkg)?.let {
            result.add(CcShortcut(CcGlyph.TIMER, "الساعة", it))
        }
    }

    return result
}
