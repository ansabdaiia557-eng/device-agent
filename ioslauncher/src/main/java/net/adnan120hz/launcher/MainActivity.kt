package net.adnan120hz.launcher

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.compose.animation.togetherWith
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Privileged-toggle bridge: the host app implements it with
        // Shizuku; load reflectively so the library stays decoupled.
        // Absent bridge = tiles use their in-place panel fallbacks.
        try {
            val cls = Class.forName("com.anas.deviceagent.ShizukuShellBridge")
            val inst = cls.getField("INSTANCE").get(null) as ShellBridge
            ShellBridgeRegistry.bridge = inst
        } catch (e: Throwable) {
            // No host bridge in this build; fallbacks apply.
        }
        // Device Agent integration: show the system wallpaper behind
        // the launcher instead of a built-in gradient.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        setContent {
            // Cairo everywhere: Material3 type scale + default text
            // style, so every Text in the launcher typesets in
            // Cairo (falls back to the system font only if the
            // embedded font ever fails to decode).
            val cairoFamily = remember { CairoFont.family(this@MainActivity) }
            androidx.compose.material3.MaterialTheme(
                typography = remember {
                    CairoFont.typography(this@MainActivity)
                }
            ) {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.material3.LocalTextStyle provides
                        androidx.compose.ui.text.TextStyle(
                            fontFamily = cairoFamily
                        )
                ) {
                    LauncherApp()
                }
            }
        }
    }
}

// ---- Simple persistent flags (skeleton; moves to DataStore in a later phase) ----
private const val PREFS_NAME = "launcher_prefs"
private const val KEY_ONBOARDING_DONE = "onboarding_done"
private const val KEY_DYNAMIC_ISLAND_UNLOCKED = "dynamic_island_unlocked"

@Composable
fun LauncherApp() {
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    var onboarded by remember {
        mutableStateOf(prefs.getBoolean(KEY_ONBOARDING_DONE, false))
    }
    var dynamicIslandUnlocked by remember {
        // Device Agent integration: Dynamic Island unlocked by default
        // (no follow-gate).
        mutableStateOf(prefs.getBoolean(KEY_DYNAMIC_ISLAND_UNLOCKED, true))
    }

    if (!onboarded) {
        OnboardingFlow(
            onFinish = {
                prefs.edit().putBoolean(KEY_ONBOARDING_DONE, true).apply()
                onboarded = true
            },
            onConfirmFollowed = {
                prefs.edit().putBoolean(KEY_DYNAMIC_ISLAND_UNLOCKED, true).apply()
                dynamicIslandUnlocked = true
            }
        )
    } else {
        HomeScreen(
            dynamicIslandUnlocked = dynamicIslandUnlocked,
            onDynamicIslandUnlock = {
                prefs.edit().putBoolean(KEY_DYNAMIC_ISLAND_UNLOCKED, true).apply()
                dynamicIslandUnlocked = true
            }
        )
    }
}

internal const val TIKTOK_URL =
    "https://www.tiktok.com/@adnan.120hz?_r=1&_t=ZS-9AFVyGwfDCI"
// Multi-step onboarding skeleton: intro -> developer credit -> follow gate.
// Layout standard: consistent 24.dp page padding, 16.dp spacing everywhere.
@Composable
fun OnboardingFlow(
    onFinish: () -> Unit,
    onConfirmFollowed: () -> Unit
) {
    val context = LocalContext.current
    var step by remember { mutableIntStateOf(0) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF5EA9FF), Color(0xFFDCEEFF))
                )
            )
            .padding(24.dp)
    ) {
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            androidx.compose.animation.AnimatedContent(
                targetState = step,
                transitionSpec = {
                    val dir = if (targetState >= initialState) 1 else -1
                    (androidx.compose.animation.slideInHorizontally(
                        IosMotion.iosSpring<androidx.compose.ui.unit.IntOffset>(0.5f, 0.85f)
                    ) { it * dir / 3 } +
                        androidx.compose.animation.fadeIn(IosMotion.Snappy)) togetherWith
                        (androidx.compose.animation.slideOutHorizontally(
                            IosMotion.iosSpring<androidx.compose.ui.unit.IntOffset>(0.5f, 0.85f)
                        ) { -it * dir / 3 } +
                            androidx.compose.animation.fadeOut(IosMotion.Snappy))
                },
                label = "onboardingStep"
            ) { currentStep ->
            when (currentStep) {
                0 -> {
                    Text("لانشر آيفون", fontSize = 34.sp, color = Color.White)
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        "شاشة رئيسية بشكل الآيفون للأندرويد.\nمن غير إعلانات.",
                        fontSize = 16.sp,
                        color = Color.White,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(32.dp))
                    Button(onClick = { step = 1 }) {
                        Text("ابدأ")
                    }
                }
                1 -> {
                    Text("المطور الأصلي", fontSize = 26.sp, color = Color.White)
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        "من صنع",
                        fontSize = 15.sp,
                        color = Color.White,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "Adnan.120hz",
                        fontSize = 22.sp,
                        color = Color.White,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(32.dp))
                    Button(onClick = { step = 3 }) {
                        Text("التالي")
                    }
                }
                2 -> {
                    // Follow gate placeholder: the special feature
                    // "Dynamic Island iOS 26 UI" stays locked until the user
                    // confirms (self-declared) that they followed the TikTok
                    // account. Real follow state can NOT be verified
                    // automatically; this is an honor-system confirmation.
                    Text(
                        "ميزة خاصة مقفولة",
                        fontSize = 24.sp,
                        color = Color.White,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        "Dynamic Island iOS 26 UI",
                        fontSize = 18.sp,
                        color = Color.White,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        "تابع مطوّر تيك توك عشان تفتح الميزة دي.",
                        fontSize = 14.sp,
                        color = Color.White.copy(alpha = 0.9f),
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(24.dp))
                    Button(
                        onClick = {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(TIKTOK_URL))
                            context.startActivity(intent)
                        }
                    ) {
                        Text("افتح تيك توك وتابع")
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    OutlinedButton(
                        onClick = {
                            onConfirmFollowed()
                            step = 3
                        }
                    ) {
                        Text("تابعت خلاص", color = Color.White)
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        "تخطي",
                        fontSize = 14.sp,
                        color = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { step = 3 }
                            .padding(8.dp)
                    )
                }
                else -> {
                    PermissionsIntroStep(onDone = onFinish)
                }
            }
            }
        }
    }
}

/**
 * Final onboarding step (Phase 5): one short permissions page. Every
 * row shows the permission, what it powers, its live status, and a
 * button that opens the right system screen — nothing is forced and
 * everything can be changed later in Settings. Layout follows the
 * same standard as the rest of onboarding (24.dp page padding, neat
 * translucent cards).
 */
@Composable
private fun PermissionsIntroStep(onDone: () -> Unit) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }

    val overlayGranted = remember(tick) { Settings.canDrawOverlays(context) }
    val notifAccessGranted = remember(tick) {
        notificationListenerGranted(context)
    }
    val writeSettingsGranted = remember(tick) {
        Settings.System.canWrite(context)
    }
    val postNotifNeeded = Build.VERSION.SDK_INT >= 33
    val postNotifGranted = remember(tick) {
        !postNotifNeeded || ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }
    val postNotifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { tick++ }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
    ) {
        Text(
            "الأذونات المستخدمة",
            fontSize = 24.sp,
            color = Color.White,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            "دقيقة واحدة — عشان الـ Dynamic Island ومركز التحكم يشتغلوا. كل حاجة تقدر تغيرها بعدين من الإعدادات.",
            fontSize = 13.sp,
            color = Color.White.copy(alpha = 0.9f),
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(16.dp))

        PermissionIntroRow(
            title = "الظهور فوق التطبيقات",
            description = "عشان الـ Dynamic Island يظهر فوق أي تطبيق.",
            granted = overlayGranted,
            onManage = {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                tick++
            }
        )
        Spacer(modifier = Modifier.height(10.dp))
        PermissionIntroRow(
            title = "الوصول للإشعارات",
            description = "عشان الجزيرة تعرض الأغنية اللي شغالة.",
            granted = notifAccessGranted,
            onManage = {
                context.startActivity(
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                tick++
            }
        )
        Spacer(modifier = Modifier.height(10.dp))
        PermissionIntroRow(
            title = "تعديل إعدادات النظام",
            description = "عشان سلايدر الإضاءة في مركز التحكم.",
            granted = writeSettingsGranted,
            onManage = {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                tick++
            }
        )
        if (postNotifNeeded) {
            Spacer(modifier = Modifier.height(10.dp))
            PermissionIntroRow(
                title = "إشعارات التطبيق",
                description = "عشان خدمة الجزيرة تشتغل في الخلفية.",
                granted = postNotifGranted,
                onManage = {
                    postNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
        OutlinedButton(onClick = { tick++ }) {
            Text("تحديث الحالة", color = Color.White)
        }
        Spacer(modifier = Modifier.height(10.dp))
        Button(onClick = onDone) {
            Text("خلاص — ابدأ استخدام اللانشر")
        }
    }
}

@Composable
private fun PermissionIntroRow(
    title: String,
    description: String,
    granted: Boolean,
    onManage: () -> Unit
) {
    Box(modifier = Modifier.fillMaxWidth()) {
        ClockGlassSurface(
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.matchParentSize(),
            whiteTint = 0.20f,
            darkShade = 0.04f,
            shadowElevation = 6f
        )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp)
    ) {
        Text(
            text = title,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFF1C1C1E)
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = description,
            fontSize = 12.sp,
            color = Color(0xFF3A3A3C)
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (granted) "الحالة: مفعّل ✓" else "الحالة: لسه مش مفعّل",
            fontSize = 12.sp,
            color = if (granted) Color(0xFF1E7D32) else Color(0xFF8A6D00)
        )
        if (!granted) {
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(onClick = onManage) {
                Text("فعّل الإذن ده")
            }
        }
    }
    }
}
