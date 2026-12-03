package net.adnan120hz.launcher

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Dedicated Dynamic Island page (0.8.0). Until now the island controls
 * were buried inside a long settings card, the service was a plain
 * background service the system killed, and the user had no idea why
 * "dynamic island belum berfungsi". This page is the island's home:
 * live preview drawn by the exact overlay renderer, honest status with
 * reasons, permission shortcuts, a visible test button, and the
 * user-tunable geometry sliders (kept, per user decision).
 *
 * The follow-gate is untouched: locked until the user confirms the
 * TikTok follow (honor system — a real follow cannot be verified).
 * Everything the island displays stays real-data-only.
 */
@Composable
fun DynamicIslandScreen(
    unlocked: Boolean,
    onUnlock: () -> Unit,
    islandEnabled: Boolean,
    onIslandEnabledChange: (Boolean) -> Unit,
    islandScale: Float,
    islandWidthFactor: Float,
    islandOffsetXDp: Float,
    islandOffsetYDp: Float,
    onIslandGeometryChange: (Float, Float, Float, Float) -> Unit,
    onResetIslandGeometry: () -> Unit,
    glassEnabled: Boolean,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val store = remember { LauncherStore(context) }
    var tick by remember { mutableIntStateOf(0) }
    var countdown by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(500)
            tick++
        }
    }
    val key = tick
    val overlayGranted = remember(key) { Settings.canDrawOverlays(context) }
    val batteryIgnored = remember(key) {
        IslandState.isBatteryOptimizationIgnored(context)
    }
    val notifListenerGranted = remember(key) {
        notificationListenerGranted(context)
    }
    val serviceRunning = IslandState.running
    val windowAttached = IslandState.windowAttached
    val lastError = IslandState.lastError
    val glassStyle = remember(key) { store.islandGlassStyleIs26() }
    val nowText = remember(key) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
    }
    val previewCharging = IslandState.chargingPct

    val statusText = when {
        !unlocked -> "مقفولة — ميزة خاصة (شوف تحت)"
        !islandEnabled -> "مقفولة (مفتاح الجزيرة في الصفحة دي)"
        !overlayGranted -> "إذن الظهور فوق التطبيقات مش متاح — الجزيرة مش هتقدر تترسم"
        serviceRunning && windowAttached ->
            "شغالة ✓ — الجزيرة ظاهرة فوق الشاشة"
        serviceRunning && lastError == "START_REFUSED" ->
            "الخدمة شغالة بس النظام رفض النافذة (START_REFUSED) — جرّب تقفلها وتشغلها تاني"
        serviceRunning ->
            "الخدمة شغالة — النافذة لسه ما ظهرتش (استنى شوية / جرّب تحت)"
        lastError == "START_REFUSED" ->
            "النظام رفض البدء (START_REFUSED) — افتح الصفحة دي ودوس \"اعرض الجزيرة دلوقتي\""
        lastError == "NO_OVERLAY" ->
            "إذن الظهور اتلغى — اديه تاني من الزرار اللي تحت"
        else -> "لسه مش شغالة — دوس \"اعرض الجزيرة دلوقتي\""
    }

    val pageEnter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { pageEnter.animateTo(1f, IosMotion.Snappy) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (glassEnabled) Modifier
                else Modifier.background(Color(0xFFF2F2F7))
            )
    ) {
        if (glassEnabled) {
            WallpaperBackground(Modifier.fillMaxSize())
            Box(
                Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.45f))
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.22f),
                                Color.White.copy(alpha = 0f),
                                Color.Black.copy(alpha = 0.05f)
                            )
                        )
                    )
            )
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = pageEnter.value
                    translationY = (1f - pageEnter.value) * 48f
                }
                .padding(20.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "‹ رجوع",
                    fontSize = 16.sp,
                    color = Color(0xFF007AFF),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onBack() }
                        .padding(6.dp)
                )
                Spacer(modifier = Modifier.padding(horizontal = 6.dp))
                Text(
                    text = "الجزيرة الديناميكية",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.Black
                )
            }
            Spacer(modifier = Modifier.height(16.dp))

            SettingsCard(glassEnabled) {
                SectionTitle("معاينة حية")
                // The exact overlay pill renderer, fed live data. The
                // strip below previews every state with the same
                // renderer at the tuned geometry — what you see here is
                // literally what the overlay draws.
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    IslandPill()
                }
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "كل أشكال الجزيرة (نفس الرسم اللي بيظهر على الشاشة بالظبط):",
                    fontSize = 12.sp,
                    color = Color(0xFF6E6E73)
                )
                Spacer(modifier = Modifier.height(10.dp))
                IslandPillContent(
                    mode = IslandMode.REST, scale = islandScale,
                    widthFactor = islandWidthFactor, glass = glassStyle,
                    timeText = nowText, chargingPct = previewCharging,
                    timerLeftSec = 0,
                    musicTitle = null, musicArtist = null,
                    musicPlaying = false,
                    unread = IslandState.unreadApps
                )
                Spacer(modifier = Modifier.height(10.dp))
                IslandPillContent(
                    mode = IslandMode.NOTIF, scale = islandScale,
                    widthFactor = islandWidthFactor, glass = glassStyle,
                    timeText = nowText, chargingPct = previewCharging,
                    timerLeftSec = 0,
                    musicTitle = null, musicArtist = null,
                    musicPlaying = false,
                    notif = IslandNotif(
                        key = "preview",
                        packageName = "com.whatsapp",
                        appLabel = "WhatsApp",
                        title = "أحمد",
                        text = "وصلت البيت؟",
                        postedAt = System.currentTimeMillis(),
                        contentIntent = null
                    )
                )
                Spacer(modifier = Modifier.height(10.dp))
                IslandPillContent(
                    mode = IslandMode.CHARGING, scale = islandScale,
                    widthFactor = islandWidthFactor, glass = glassStyle,
                    timeText = nowText,
                    chargingPct = if (previewCharging >= 0) previewCharging else 82,
                    timerLeftSec = 0,
                    musicTitle = null, musicArtist = null,
                    musicPlaying = false
                )
                Spacer(modifier = Modifier.height(10.dp))
                IslandPillContent(
                    mode = IslandMode.TIMER, scale = islandScale,
                    widthFactor = islandWidthFactor, glass = glassStyle,
                    timeText = nowText, chargingPct = previewCharging,
                    timerLeftSec = 60,
                    musicTitle = null, musicArtist = null,
                    musicPlaying = false
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "دي معاينة للشكل بس — أرقام الشحن والمؤقّت هنا أمثلة للعرض، ورسالة الإشعار مثال. الجزيرة الحقيقية على الشاشة بتستخدم بيانات موبايلك الحقيقية بس.",
                    fontSize = 11.sp,
                    color = Color(0xFF6E6E73)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            SettingsCard(glassEnabled) {
                SectionTitle("الحالة")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "الجزيرة شغالة",
                        fontSize = 15.sp,
                        color = Color.Black,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = islandEnabled && unlocked,
                        enabled = unlocked,
                        onCheckedChange = { onIslandEnabledChange(it) }
                    )
                }
                Text(
                    text = "الحالة: $statusText",
                    fontSize = 14.sp,
                    color = Color.Black
                )
                Spacer(modifier = Modifier.height(10.dp))
                StatusRow(
                    label = "إذن الظهور فوق التطبيقات",
                    ok = overlayGranted,
                    okText = "متاح",
                    badText = "مش متاح"
                )
                StatusRow(
                    label = "استثناء البطارية (ضد إيقاف النظام)",
                    ok = batteryIgnored,
                    okText = "مستثناة",
                    badText = "لسه — الموبايل ممكن يقفل الجزيرة وقت توفير الطاقة"
                )
                StatusRow(
                    label = "الوصول للإشعارات (لبيانات الإشعارات والموسيقى)",
                    ok = notifListenerGranted,
                    okText = "متاح",
                    badText = "مش متاح — بيانات الإشعارات والموسيقى مش هتظهر"
                )

                if (!unlocked) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "🔒 مقفولة — ميزة خاصة للجزيرة الديناميكية iOS 26.",
                        fontSize = 15.sp,
                        color = Color.Black
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(onClick = {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(TIKTOK_URL))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }) {
                        Text("افتح تيك توك وتابع")
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(onClick = { onUnlock() }) {
                        Text("تابعت خلاص — افتح الميزة")
                    }
                    Text(
                        text = "المتابعة مش بتتأكد تلقائيًا؛ دي تأكيد منك بنفسك (نظام ثقة)، زي شاشة الترحيب.",
                        fontSize = 12.sp,
                        color = Color(0xFF6E6E73)
                    )
                } else {
                    Spacer(modifier = Modifier.height(12.dp))
                    Row {
                        OutlinedButton(
                            enabled = islandEnabled,
                            onClick = {
                                if (!overlayGranted) {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:${context.packageName}")
                                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                } else {
                                    val ok = IslandService.start(
                                        context,
                                        IslandService.ACTION_SHOW_NOW
                                    )
                                    if (ok) countdown = 12
                                }
                                tick++
                            }
                        ) {
                            Text(
                                if (countdown > 0) "الجزيرة ظاهرة… ${countdown}ث"
                                else "اعرض الجزيرة دلوقتي"
                            )
                        }
                    }
                    LaunchedEffect(countdown) {
                        if (countdown > 0) {
                            delay(1000)
                            countdown--
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row {
                        OutlinedButton(onClick = {
                            val ok = IslandService.start(
                                context,
                                IslandService.ACTION_TIMER
                            )
                            if (ok) countdown = 12
                            tick++
                        }) {
                            Text("جرّب مؤقّت دقيقة")
                        }
                        Spacer(modifier = Modifier.padding(horizontal = 6.dp))
                        OutlinedButton(onClick = {
                            IslandService.stop(context)
                            tick++
                        }) {
                            Text("اقفل الجزيرة")
                        }
                    }
                    if (!overlayGranted) {
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(onClick = {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }) {
                            Text("اسمح بالظهور فوق التطبيقات")
                        }
                    }
                    if (!batteryIgnored) {
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(onClick = {
                            try {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                        Uri.parse("package:${context.packageName}")
                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            } catch (e: Exception) {
                                try {
                                    context.startActivity(
                                        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                } catch (e2: Exception) {
                                    // no battery settings screen on this device
                                }
                            }
                            tick++
                        }) {
                            Text("استثناء من توفير البطارية")
                        }
                        Text(
                            text = "بصراحة: من غير الاستثناء ده، بعض الموبايلات (خصوصًا اللي بتوفر طاقة بعنف) ممكن تقفل الجزيرة بعد كام دقيقة. بالاستثناء، الجزيرة بتشتغل كخدمة أمامية وبتعيش أطول بكتير — بس مفيش ضمان 100% على كل الماركات.",
                            fontSize = 12.sp,
                            color = Color(0xFF6E6E73)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(onClick = { tick++ }) {
                        Text("تحديث الحالة")
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            SettingsCard(glassEnabled) {
                SectionTitle("ضبط الجزيرة الديناميكية (بيتطبق فورًا)")
                SliderRow(
                    label = "حجم الجزيرة",
                    valueText = "${(islandScale * 100).toInt()}%",
                    value = islandScale,
                    valueRange = 0.8f..1.3f,
                    enabled = unlocked,
                    onValueChange = {
                        onIslandGeometryChange(
                            it, islandWidthFactor,
                            islandOffsetXDp, islandOffsetYDp
                        )
                    }
                )
                SliderRow(
                    label = "عرض الجزيرة",
                    valueText = "${(islandWidthFactor * 100).toInt()}%",
                    value = islandWidthFactor,
                    valueRange = 0.7f..1.6f,
                    enabled = unlocked,
                    onValueChange = {
                        onIslandGeometryChange(
                            islandScale, it,
                            islandOffsetXDp, islandOffsetYDp
                        )
                    }
                )
                SliderRow(
                    label = "إزاحة يمين–شمال",
                    valueText = "${islandOffsetXDp.toInt()}dp",
                    value = islandOffsetXDp,
                    valueRange = -140f..140f,
                    enabled = unlocked,
                    onValueChange = {
                        onIslandGeometryChange(
                            islandScale, islandWidthFactor,
                            it, islandOffsetYDp
                        )
                    }
                )
                SliderRow(
                    label = "إزاحة فوق–تحت",
                    valueText = "${islandOffsetYDp.toInt()}dp",
                    value = islandOffsetYDp,
                    valueRange = 0f..96f,
                    enabled = unlocked,
                    onValueChange = {
                        onIslandGeometryChange(
                            islandScale, islandWidthFactor,
                            islandOffsetXDp, it
                        )
                    }
                )
                OutlinedButton(onClick = { onResetIslandGeometry() }) {
                    Text("رجوع الجزيرة لمكانها (الشمال فوق)")
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "الجزيرة قاعدة في الركن الشمال فوق جنب الكاميرا، تحت شريط الحالة. في الراحة بتعرض الساعة وعدد الإشعارات غير المقروءة، ولما توصل رسالة بتكبر وتعرضها وبعدين ترجع. شكلها بيتبع الشكل العام: iOS 26 مع الزجاج السائل = جزيرة زجاجية، وغير كده صلبة بأسلوب iOS 18. وبتعرض بيانات حقيقية بس: الساعة، الإشعارات، الشحن ونسبة البطارية، المؤقّت، والأغنية اللي شغالة (دوس عليها للتشغيل/الإيقاف).",
                    fontSize = 12.sp,
                    color = Color(0xFF6E6E73)
                )
            }
        }
    }
}

@Composable
private fun StatusRow(label: String, ok: Boolean, okText: String, badText: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = if (ok) "✓" else "•",
            fontSize = 14.sp,
            color = if (ok) Color(0xFF1E7D32) else Color(0xFFB8860B),
            modifier = Modifier.padding(end = 8.dp)
        )
        Text(
            text = "$label: " + if (ok) okText else badText,
            fontSize = 13.sp,
            color = Color.Black,
            modifier = Modifier.weight(1f)
        )
    }
}
