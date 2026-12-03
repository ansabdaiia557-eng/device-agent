package net.adnan120hz.launcher

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SettingsScreen(
    apps: List<AppEntry>,
    iconStyle: IconStyle,
    rawIconStyle: IconStyle,
    glassEnabled: Boolean,
    perfTier: PerfTier,
    dockPackages: List<String>,
    ccStyle: CcStyle,
    hideSettingsInLibrary: Boolean,
    iconConfig: IconConfig,
    iconShape: IconShapeType,
    themeMode: ThemeMode,
    dockBlurDp: Float,
    dockBlurMax: Float,
    dockTintAlpha: Float,
    dockTintDark: Float,
    dynamicIslandUnlocked: Boolean,
    onIconStyleChange: (IconStyle) -> Unit,
    onIconShapeChange: (IconShapeType) -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    iconVariant: IconVariant = IconVariant.LIGHT,
    iconTintArgb: Int = 0xFF0A84FF.toInt(),
    onIconVariantChange: (IconVariant) -> Unit = {},
    onIconTintChange: (Int) -> Unit = {},
    onDockBlurChange: (Float) -> Unit,
    onDockTintAlphaChange: (Float) -> Unit,
    onDockTintDarkChange: (Float) -> Unit,
    onResetDockGlass: () -> Unit,
    onGlassChange: (Boolean) -> Unit,
    onTierChange: (PerfTier) -> Unit,
    onDockChange: (List<String>) -> Unit,
    onResetDock: () -> Unit,
    onCcStyleChange: (CcStyle) -> Unit,
    onHideSettingsChange: (Boolean) -> Unit,
    onDynamicIslandUnlock: () -> Unit,
    animStyle: AnimStyle,
    onAnimStyleChange: (AnimStyle) -> Unit,
    updateVersion: String?,
    updateReleaseUrl: String,
    appVersion: String,
    updateChecksEnabled: Boolean,
    lastUpdateCheckMs: Long,
    onUpdateChecksChange: (Boolean) -> Unit,
    onCheckUpdatesNow: () -> Unit,
    lockEnabled: Boolean,
    lockPrefs: LockPrefs,
    lockGlassStyleIs26: Boolean,
    onLockEnabledChange: (Boolean) -> Unit,
    onLockPrefsChange: (LockPrefs) -> Unit,
    onLockNow: () -> Unit,
    islandScale: Float,
    islandWidthFactor: Float,
    islandOffsetXDp: Float,
    islandOffsetYDp: Float,
    onIslandGeometryChange: (Float, Float, Float, Float) -> Unit,
    onResetIslandGeometry: () -> Unit,
    onOpenControlCenter: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var pickerSlot by remember { mutableStateOf<Int?>(null) }
    var permTick by remember { mutableIntStateOf(0) }
    val overlayGranted = remember(permTick) {
        Settings.canDrawOverlays(context)
    }
    val islandRunning = remember(permTick) { IslandState.running }

    // 0.7.0 app-UI surface rule: Liquid Glass ON -> frosted glass plates
    // over the wallpaper gradient; OFF -> flat solid iOS 18 settings.
    // Page entrance: content rises and fades in on a spring.
    val pageEnter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { pageEnter.animateTo(1f, IosMotion.Snappy) }
    Box(modifier = Modifier.fillMaxSize()) {
        if (glassEnabled) {
            WallpaperBackground(Modifier.fillMaxSize())
            // Light clock-glass wash: enough white for dark text to
            // read, with the clock's top-light sheen.
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.White.copy(alpha = 0.45f))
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
            .then(
                if (glassEnabled) Modifier
                else Modifier.background(Color(0xFFF2F2F7))
            )
            .padding(20.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "‹ رجوع",
                fontSize = 16.sp,
                color = Color(0xFF007AFF),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        if (pickerSlot != null) pickerSlot = null else onBack()
                    }
                    .padding(6.dp)
            )
            Spacer(modifier = Modifier.padding(horizontal = 6.dp))
            Text(
                text = if (pickerSlot != null) "اختر تطبيق الدوك"
                else "إعدادات اللانشر",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = Color.Black
            )
            if (updateVersion != null) {
                Spacer(modifier = Modifier.size(8.dp))
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xFFFF3B30))
                )
            }
        }
        Spacer(modifier = Modifier.height(16.dp))

        // 0.8.0: the Dynamic Island gets its own page now (it was buried in
        // this card before); the main list only carries the doorway row.
        var showIslandPage by remember { mutableStateOf(false) }

        val slot = pickerSlot
        if (showIslandPage) {
            DynamicIslandScreen(
                unlocked = dynamicIslandUnlocked,
                onUnlock = onDynamicIslandUnlock,
                islandEnabled = remember(permTick) {
                    LauncherStore(context).islandEnabled
                },
                onIslandEnabledChange = { enabled ->
                    val s = LauncherStore(context)
                    s.islandEnabled = enabled
                    if (enabled) {
                        IslandService.start(context)
                    } else {
                        IslandService.stop(context)
                    }
                    permTick++
                },
                islandScale = islandScale,
                islandWidthFactor = islandWidthFactor,
                islandOffsetXDp = islandOffsetXDp,
                islandOffsetYDp = islandOffsetYDp,
                onIslandGeometryChange = onIslandGeometryChange,
                onResetIslandGeometry = onResetIslandGeometry,
                glassEnabled = glassEnabled,
                onBack = { showIslandPage = false }
            )
        } else if (slot != null) {
            Text(
                text = "دوس على تطبيق عشان تملأ الخانة ${slot + 1}:",
                fontSize = 13.sp,
                color = Color(0xFF6E6E73)
            )
            Spacer(modifier = Modifier.height(8.dp))
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(apps) { app ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                val updated = dockPackages.toMutableList()
                                while (updated.size < 4) updated.add("")
                                updated[slot] = app.packageName
                                onDockChange(updated.filter { it.isNotBlank() })
                                pickerSlot = null
                            }
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AppIconImage(
                            app = app,
                            sizeDp = 40.dp,
                            cfg = iconConfig
                        )
                        Spacer(modifier = Modifier.padding(horizontal = 6.dp))
                        Text(text = app.label, fontSize = 15.sp, color = Color.Black)
                    }
                }
            }
        } else {
            LazyColumn(modifier = Modifier.weight(1f)) {
                if (updateVersion != null) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFF007AFF))
                                .clickable {
                                    context.startActivity(
                                        Intent(
                                            Intent.ACTION_VIEW,
                                            Uri.parse(updateReleaseUrl)
                                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                                .padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(Color.White)
                            )
                            Spacer(modifier = Modifier.size(10.dp))
                            Text(
                                text = "الإصدار $updateVersion متاح — " +
                                    "دوس للتحديث",
                                fontSize = 14.sp,
                                color = Color.White,
                                modifier = Modifier.weight(1f)
                            )
                            Text(text = "›", fontSize = 18.sp, color = Color.White)
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
                item {
                    SettingsCard(glassEnabled) {
                    SectionTitle("شكل الأيقونات")
                    IconStyle.entries.forEach { style ->
                        RadioRow(
                            label = style.label,
                            selected = rawIconStyle == style,
                            onClick = { onIconStyleChange(style) }
                        )
                    }
                    Text(
                        text = "أيقونات مرسومة يدويًا بأسلوب iOS 18 / iOS 26 للتطبيقات المعروفة (الهاتف، الكاميرا، المعرض...). باقي التطبيقات بتفضل بأيقونتها الأصلية محطوطة في إطار iOS عشان الشكل يبقى موحّد.",
                        fontSize = 12.sp,
                        color = Color(0xFF6E6E73)
                    )
                    if (!glassEnabled) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "ملاحظة: الزجاج السائل مقفول دلوقتي، فالأيقونات الظاهرة هي iOS 18 الصلبة (الزجاج ما بيظهرش في وضع iOS 18، ووضع iOS 26 دايمًا بالزجاج). شغّل الزجاج السائل من تحت عشان تفعّل شكل iOS 26.",
                            fontSize = 12.sp,
                            color = Color(0xFF6E6E73)
                        )
                    }
                    }
                    Spacer(modifier = Modifier.height(20.dp))

                    SettingsCard(glassEnabled) {
                    SectionTitle("شكل الأيقونة")
                    IconShapeType.entries.forEach { shapeType ->
                        RadioRow(
                            label = shapeType.label,
                            selected = iconShape == shapeType,
                            onClick = { onIconShapeChange(shapeType) }
                        )
                    }
                    Text(
                        text = "بيتطبق على كل الأيقونات: المرسومة، والأصلية المؤطرة، والمخصصة من صورك.",
                        fontSize = 12.sp,
                        color = Color(0xFF6E6E73)
                    )
                    Spacer(modifier = Modifier.height(20.dp))

                    }
                    SettingsCard(glassEnabled) {
                    SectionTitle("مظهر الأيقونات (iOS 26)")
                    IconVariant.entries.forEach { variant ->
                        RadioRow(
                            label = variant.label,
                            selected = iconVariant == variant,
                            onClick = { onIconVariantChange(variant) }
                        )
                    }
                    if (iconVariant == IconVariant.TINTED) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "لون التلوين:",
                            fontSize = 13.sp,
                            color = Color.Black
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row {
                            ICON_TINT_SWATCHES.forEach { argb ->
                                val swatchScale by animateFloatAsState(
                                    targetValue = if (iconTintArgb == argb) 1.18f else 1f,
                                    animationSpec = IosMotion.Snappy,
                                    label = "tintSwatch"
                                )
                                Box(
                                    modifier = Modifier
                                        .padding(end = 8.dp)
                                        .size(30.dp)
                                        .graphicsLayer {
                                            scaleX = swatchScale
                                            scaleY = swatchScale
                                        }
                                        .shadow(
                                            if (iconTintArgb == argb) 7.dp else 2.dp,
                                            RoundedCornerShape(50),
                                            clip = false
                                        )
                                        .clip(RoundedCornerShape(50))
                                        .background(Color(argb))
                                        .clickable { onIconTintChange(argb) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    Text(
                        text = "أربع مظاهر لأيقونات iOS 26 زي الآيفون بالظبط: فاتح (ألوان كاملة)، داكن (أيقونات غامقة)، شفاف (زجاج صافي بلون واحد)، مُلوّن (لون واحد من اختيارك). بيتطبق على الأيقونات المرسومة والأصلية؛ الأيقونات المخصصة من صورك بتفضل بألوانها الكاملة. و\"حسب النظام\" تحت بيتحكم في الوضع الداكن التلقائي لمظهر الفاتح.",
                        fontSize = 12.sp,
                        color = Color(0xFF6E6E73)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    ThemeMode.entries.forEach { mode ->
                        RadioRow(
                            label = mode.label,
                            selected = themeMode == mode,
                            onClick = { onThemeModeChange(mode) }
                        )
                    }
                    Text(
                        text = "\"حسب النظام\" بيتبع وضع الأندرويد الفاتح/الداكن. الوضع الداكن بيستخدم أيقونات iOS 26 الغامقة.",
                        fontSize = 12.sp,
                        color = Color(0xFF6E6E73)
                    )
                    Spacer(modifier = Modifier.height(20.dp))

                    }
                    SettingsCard(glassEnabled) {
                    SectionTitle("الزجاج السائل")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "تأثير الزجاج في الدوك والعناصر الزجاجية",
                            fontSize = 15.sp,
                            color = Color.Black,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = glassEnabled,
                            onCheckedChange = { onGlassChange(it) }
                        )
                    }
                    Text(
                        text = "المقفول = شكل iOS 18 الصلب، أوفر للبطارية.",
                        fontSize = 12.sp,
                        color = Color(0xFF6E6E73)
                    )
                    Spacer(modifier = Modifier.height(20.dp))

                    }
                    SettingsCard(glassEnabled) {
                    SectionTitle("حركة فتح التطبيقات")
                    AnimStyle.entries.forEach { style ->
                        RadioRow(
                            label = style.label,
                            selected = animStyle == style,
                            onClick = { onAnimStyleChange(style) }
                        )
                    }
                    Text(
                        text = "iOS 18 = تكبير كلاسيكي من الأيقونة للنافذة. iOS 26 (انسيابي) = نفس التكبير بس بحركة نوابض فيزيائية، والأيقونة المضغوطة بترتد بنعومة، والشاشة الرئيسية بتتضبب تدريجيًا ورا التطبيق اللي بيفتح (ضبابية حقيقية على أندرويد 12+). قوة الضبابية بتتبع مستوى الأداء عشان الحركة تفضل ناعمة — السلاسة دايمًا قبل التأثيرات.",
                        fontSize = 12.sp,
                        color = Color(0xFF6E6E73)
                    )
                    Spacer(modifier = Modifier.height(20.dp))

                    }
                    SettingsCard(glassEnabled) {
                    SectionTitle("زجاج الدوك")
                    Text(
                        text = "معاينة حية — حرّك المؤشرات وشوف الدوك بيتغير في نفس اللحظة:",
                        fontSize = 12.sp,
                        color = Color(0xFF6E6E73)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    DockGlassPreview(
                        glassEnabled = glassEnabled,
                        perfTier = perfTier,
                        iconStyle = iconStyle,
                        iconDark = iconConfig.dark,
                        iconShape = iconShape,
                        blurDp = dockBlurDp,
                        tintAlpha = dockTintAlpha,
                        tintDark = dockTintDark,
                        iconVariant = iconVariant,
                        iconTintArgb = iconTintArgb
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    SliderRow(
                        label = "ضبابية زجاج الدوك",
                        valueText = "${dockBlurDp.toInt()}dp (حد المستوى ده ${dockBlurMax.toInt()}dp)",
                        value = dockBlurDp,
                        valueRange = 0f..dockBlurMax,
                        enabled = glassEnabled,
                        onValueChange = { onDockBlurChange(it) }
                    )
                    SliderRow(
                        label = "قوة اللون الأبيض للزجاج",
                        valueText = "${(dockTintAlpha * 100).toInt()}%",
                        value = dockTintAlpha,
                        valueRange = 0f..0.6f,
                        enabled = glassEnabled,
                        onValueChange = { onDockTintAlphaChange(it) }
                    )
                    SliderRow(
                        label = "غمقان لون الدوك",
                        valueText = "${(dockTintDark * 100).toInt()}%",
                        value = dockTintDark,
                        valueRange = 0f..1f,
                        enabled = glassEnabled,
                        onValueChange = { onDockTintDarkChange(it) }
                    )
                    Text(
                        text = "مفيد بعد تغيير الخلفية: ظبط ضبابية ولون الدوك لحد ما يتناسقوا، وبيتطبق فورًا. حد الضبابية بيتبع مستوى الأداء (الاقتصادي محدود عشان يفضل خفيف وناعم).",
                        fontSize = 12.sp,
                        color = Color(0xFF6E6E73)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(onClick = { onResetDockGlass() }) {
                        Text("رجوع زجاج الدوك للافتراضي")
                    }
                    Spacer(modifier = Modifier.height(20.dp))

                    }
                    SettingsCard(glassEnabled) {
                    SectionTitle("الأداء")
                    PerfTier.entries.forEach { tier ->
                        RadioRow(
                            label = "${tier.label} — ضبابية ${tier.blurRadiusDp.toInt()}dp",
                            selected = perfTier == tier,
                            onClick = { onTierChange(tier) }
                        )
                    }
                    Text(
                        text = "المستوى الاقتصادي بيقلل الضبابية ويقفل ظلال الأيقونات عشان يفضل ناعم على الموبايلات الضعيفة.",
                        fontSize = 12.sp,
                        color = Color(0xFF6E6E73)
                    )
                    Spacer(modifier = Modifier.height(20.dp))

                    }
                    SettingsCard(glassEnabled) {
                    SectionTitle("تطبيقات الدوك")
                    }
                }
                items(4) { slotIndex ->
                    SettingsCard(glassEnabled) {
                    val pkg = dockPackages.getOrNull(slotIndex)
                    val entry = remember(pkg, apps) {
                        pkg?.let {
                            apps.firstOrNull { a -> a.packageName == it }
                                ?: loadAppEntry(context, it)
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { pickerSlot = slotIndex }
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (entry != null) {
                            AppIconImage(
                                app = entry,
                                sizeDp = 40.dp,
                                cfg = iconConfig
                            )
                            Spacer(modifier = Modifier.padding(horizontal = 6.dp))
                            Text(
                                text = "خانة ${slotIndex + 1}: ${entry.label}",
                                fontSize = 15.sp,
                                color = Color.Black,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            Text(
                                text = "خانة ${slotIndex + 1}: (فاضية — دوس للاختيار)",
                                fontSize = 15.sp,
                                color = Color(0xFF6E6E73),
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Text(text = "›", fontSize = 18.sp, color = Color(0xFF6E6E73))
                    }
                    }
                }
                item {
                    Spacer(modifier = Modifier.height(20.dp))

                    SettingsCard(glassEnabled) {
                    SectionTitle("مركز التحكم")
                    CcStyle.entries.forEach { style ->
                        RadioRow(
                            label = style.label,
                            selected = ccStyle == style,
                            onClick = { onCcStyleChange(style) }
                        )
                    }
                    Text(
                        text = if (!glassEnabled)
                            "الزجاج السائل مقفول، فمركز التحكم بيشتغل تلقائيًا بشكل iOS 18."
                        else
                            "افتحه بسحبة من أعلى الشاشة الرئيسية، أو بالزرار اللي تحت.",
                        fontSize = 12.sp,
                        color = Color(0xFF6E6E73)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(onClick = { onOpenControlCenter() }) {
                        Text("افتح مركز التحكم")
                    }
                    }
                    Spacer(modifier = Modifier.height(20.dp))

                    SettingsCard(glassEnabled) {
                    SectionTitle("مكتبة التطبيقات")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "إخفاء إعدادات النظام من مكتبة التطبيقات",
                            fontSize = 15.sp,
                            color = Color.Black,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = hideSettingsInLibrary,
                            onCheckedChange = { onHideSettingsChange(it) }
                        )
                    }
                    Text(
                        text = "بيخفي بس أيقونة إعدادات الموبايل الأصلية من قائمة مكتبة التطبيقات. تطبيق الإعدادات نفسه مش بيتلمس.",
                        fontSize = 12.sp,
                        color = Color(0xFF6E6E73)
                    )
                    }
                }
                item {
                    Spacer(modifier = Modifier.height(20.dp))

                    SettingsCard(glassEnabled) {
                    SectionTitle("الجزيرة الديناميكية")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showIslandPage = true }
                            .padding(vertical = 10.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "الجزيرة الديناميكية",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.Black
                            )
                            Text(
                                text = when {
                                    !dynamicIslandUnlocked ->
                                        "مقفولة — ميزة خاصة، افتح صفحتها"
                                    !islandRunning ->
                                        "مقفولة — دوس لصفحة الجزيرة"
                                    else -> "شغالة — دوس للضبط والتجربة"
                                },
                                fontSize = 12.sp,
                                color = Color(0xFF6E6E73)
                            )
                        }
                        Text(
                            text = "›",
                            fontSize = 22.sp,
                            color = Color(0xFF6E6E73)
                        )
                    }
                    }
                }
                item {
                    Spacer(modifier = Modifier.height(20.dp))

                    SettingsCard(glassEnabled) {
                    SectionTitle("تحديثات التطبيق")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "التحقق من التحديثات تلقائيًا",
                            fontSize = 15.sp,
                            color = Color.Black,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = updateChecksEnabled,
                            onCheckedChange = { onUpdateChecksChange(it) }
                        )
                    }
                    Text(
                        text = "مرة في اليوم بالكتير عند فتح اللانشر، بيتحقق بهدوء من أحدث إصدار على GitHub. لو فيه نسخة أجدد بيظهر تنبيه ونقطة علامة في الإعدادات دي. من غير إعلانات ولا تتبع.",
                        fontSize = 12.sp,
                        color = Color(0xFF6E6E73)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "الإصدار الحالي: $appVersion" +
                            if (updateVersion != null)
                                " — الإصدار $updateVersion متاح فوق"
                            else "",
                        fontSize = 13.sp,
                        color = Color.Black
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (lastUpdateCheckMs > 0L)
                            "آخر تحقق: " + java.text.SimpleDateFormat(
                                "dd MMM yyyy, HH:mm",
                                java.util.Locale.getDefault()
                            ).format(java.util.Date(lastUpdateCheckMs))
                        else
                            "آخر تحقق: لسه ماتحققش",
                        fontSize = 12.sp,
                        color = Color(0xFF6E6E73)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(onClick = { onCheckUpdatesNow() }) {
                        Text("تحقق دلوقتي")
                    }
                    }
                }
                item {
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(onClick = { onResetDock() }) {
                        Text("رجوع الدوك للافتراضي")
                    }
                    Spacer(modifier = Modifier.height(24.dp))
                    Text(
                        text = "iOS Launcher for Android — Developer: Adnan.120hz",
                        fontSize = 12.sp,
                        color = Color(0xFF6E6E73)
                    )
                }
            }
        }
    }
    }
}

/** Frosted-glass group card (0.7.0): Liquid Glass ON -> translucent
 *  white plate with bright rim over the wallpaper gradient; OFF -> the
 *  classic solid white iOS 18 settings group. Text inside stays dark,
 *  readable on both. */
@Composable
internal fun SettingsCard(
    glass: Boolean,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(18.dp)
    Box(modifier = Modifier.fillMaxWidth()) {
        if (glass) {
            ClockGlassLightSurface(
                shape = shape,
                modifier = Modifier.matchParentSize(),
                whiteTint = 0.82f,
                shadowElevation = 8f
            )
        } else {
            Box(
                Modifier
                    .matchParentSize()
                    .shadow(3.dp, shape, clip = false)
                    .clip(shape)
                    .background(Color.White)
            )
        }
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            content()
        }
    }
}

@Composable
internal fun SectionTitle(text: String) {
    Text(
        text = text,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        color = Color(0xFF6E6E73),
        modifier = Modifier.padding(bottom = 8.dp)
    )
}

@Composable
private fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    val (pressSource, pressScale) = rememberPressInteraction(0.98f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .clip(RoundedCornerShape(10.dp))
            .clickable(interactionSource = pressSource, indication = null) {
                onClick()
            }
            .padding(vertical = 4.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Spacer(modifier = Modifier.padding(horizontal = 4.dp))
        Text(text = label, fontSize = 15.sp, color = Color.Black)
    }
}

/** Phase 4 — Lock screen settings: enable, permissions, live preview,
 *  and the full clock/glass customization. All changes persist through
 *  Home (LauncherStore) and preview live as the controls move. */
@Composable
private fun LockSettingsBlock(
    lockEnabled: Boolean,
    lockPrefs: LockPrefs,
    lockGlassStyleIs26: Boolean,
    onLockEnabledChange: (Boolean) -> Unit,
    onLockPrefsChange: (LockPrefs) -> Unit,
    onLockNow: () -> Unit
) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val overlayGranted = remember(tick) { Settings.canDrawOverlays(context) }
    val serviceRunning = remember(tick) { LockScreenRuntime.serviceRunning }
    val notifGranted = remember(tick) {
        notificationListenerGranted(context)
    }
    val bioAvailable = remember(tick) { biometricAvailable(context) }

    SectionTitle("شاشة قفل iOS")
    Text(
        text = "حدود أندرويد بصراحة: التطبيقات الخارجية ما تقدرش " +
            "تستبدل قفل النظام. الشاشة دي طبقة عرض بشكل iOS " +
            "بتظهر بعد ما قفل الموبايل الأصلي (الرقم السري/النمط/البصمة) " +
            "يتفتح — قفل أمان الأندرويد بتاعك بيفضل هو الأساسي ومش بيضعف.",
        fontSize = 12.sp,
        color = Color(0xFF6E6E73)
    )
    Spacer(modifier = Modifier.height(12.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "تفعيل شاشة قفل iOS",
            fontSize = 15.sp,
            color = Color.Black,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = lockEnabled,
            onCheckedChange = { onLockEnabledChange(it); tick++ }
        )
    }
    Text(
        text = "الخدمة: " + if (serviceRunning) "شغالة" else "مقفولة" +
            " · إذن الظهور فوق التطبيقات: " +
            if (overlayGranted) "متاح ✓" else "مش متاح",
        fontSize = 12.sp,
        color = Color(0xFF6E6E73)
    )
    Spacer(modifier = Modifier.height(8.dp))
    Row {
        if (!overlayGranted) {
            OutlinedButton(onClick = {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                tick++
            }) {
                Text("اسمح بالظهور فوق التطبيقات")
            }
            Spacer(modifier = Modifier.padding(horizontal = 6.dp))
        }
        OutlinedButton(onClick = { onLockNow() }) {
            Text("اقفل دلوقتي")
        }
        Spacer(modifier = Modifier.padding(horizontal = 6.dp))
        OutlinedButton(onClick = { tick++ }) {
            Text("تحديث الحالة")
        }
    }
    Text(
        text = "من غير إذن الظهور فوق التطبيقات، شاشة القفل بتظهر كطبقة " +
            "داخل اللانشر (وبرده بتظهر بعد قفل الشاشة وفتحها).",
        fontSize = 12.sp,
        color = Color(0xFF6E6E73)
    )
    Spacer(modifier = Modifier.height(12.dp))

    Text(
        text = "إشعارات شاشة القفل: " +
            if (notifGranted) "إذن الوصول متاح ✓"
            else "إذن الوصول مش متاح",
        fontSize = 14.sp,
        color = Color.Black
    )
    if (!notifGranted) {
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(onClick = {
            context.startActivity(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            tick++
        }) {
            Text("اسمح بالوصول للإشعارات")
        }
    }
    Spacer(modifier = Modifier.height(16.dp))

    Text(
        text = "معاينة حية — كل المؤشرات اللي تحت بتغيرها في نفس اللحظة:",
        fontSize = 12.sp,
        color = Color(0xFF6E6E73)
    )
    Spacer(modifier = Modifier.height(8.dp))
    LockPreview(cfg = lockPrefs, glassStyleIs26 = lockGlassStyleIs26)
    Spacer(modifier = Modifier.height(16.dp))

    SliderRow(
        label = "حجم الساعة",
        valueText = "${(lockPrefs.clockScale * 100).toInt()}%",
        value = lockPrefs.clockScale,
        valueRange = 0.7f..1.4f,
        enabled = true,
        onValueChange = {
            onLockPrefsChange(lockPrefs.copy(clockScale = it))
        }
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "ساعة ممتدة (أكبر وأعرض)",
            fontSize = 14.sp,
            color = Color.Black,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = lockPrefs.clockExtended,
            onCheckedChange = {
                onLockPrefsChange(lockPrefs.copy(clockExtended = it))
            }
        )
    }
    Spacer(modifier = Modifier.height(8.dp))

    Text(
        text = "لون الساعة",
        fontSize = 14.sp,
        color = Color.Black
    )
    Spacer(modifier = Modifier.height(8.dp))
    LockColorEditor(
        colorArgb = lockPrefs.clockColorArgb,
        onColorChange = {
            onLockPrefsChange(lockPrefs.copy(clockColorArgb = it))
        }
    )
    Spacer(modifier = Modifier.height(8.dp))

    SliderRow(
        label = "سُمك خط الساعة",
        valueText = "${lockPrefs.clockWeight}",
        value = lockPrefs.clockWeight.toFloat(),
        valueRange = 200f..900f,
        enabled = true,
        onValueChange = {
            val snapped = (it / 100).toInt() * 100
            onLockPrefsChange(lockPrefs.copy(clockWeight = snapped))
        }
    )
    SliderRow(
        label = "ضبابية الخلفية ورا الساعة",
        valueText = "${lockPrefs.wallpaperBlurDp.toInt()}dp (محدود بمستوى الأداء)",
        value = lockPrefs.wallpaperBlurDp,
        valueRange = 0f..40f,
        enabled = true,
        onValueChange = {
            onLockPrefsChange(lockPrefs.copy(wallpaperBlurDp = it))
        }
    )
    SliderRow(
        label = "قوة الزجاج السائل لعناصر القفل",
        valueText = "${(lockPrefs.glassIntensity * 100).toInt()}%",
        value = lockPrefs.glassIntensity,
        valueRange = 0f..1f,
        enabled = lockGlassStyleIs26,
        onValueChange = {
            onLockPrefsChange(lockPrefs.copy(glassIntensity = it))
        }
    )
    Text(
        text = if (lockGlassStyleIs26) {
            "شكل عناصر القفل بيتبع الشكل العام (iOS 26 بالزجاج السائل)."
        } else {
            "شكل القفل دلوقتي صلب بأسلوب iOS 18 (الزجاج السائل مقفول أو شكل iOS 18 مختار) — مؤشر الزجاج واقف."
        },
        fontSize = 12.sp,
        color = Color(0xFF6E6E73)
    )
    Spacer(modifier = Modifier.height(8.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "الفتح بالبصمة/الوش",
            fontSize = 14.sp,
            color = Color.Black,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = lockPrefs.useBiometric,
            onCheckedChange = {
                onLockPrefsChange(lockPrefs.copy(useBiometric = it))
            }
        )
    }
    Text(
        text = if (bioAvailable) {
            "السحب لفوق على شاشة القفل هيطلب البصمة/الوش. البصمة دي بتفتح طبقة العرض بس، مش بديل عن قفل النظام."
        } else {
            "الموبايل ده لسه مفيهوش بصمة/وش متسجل — الفتح بيكفيه السحب لفوق."
        },
        fontSize = 12.sp,
        color = Color(0xFF6E6E73)
    )
}

/** Clock color picker: preset swatches + a simple HSV slider trio. */
@Composable
private fun LockColorEditor(
    colorArgb: Int,
    onColorChange: (Int) -> Unit
) {
    val swatches = listOf(
        "أبيض" to 0xFFFFFFFF.toInt(),
        "أسود" to 0xFF111111.toInt(),
        "أصفر" to 0xFFFFD60A.toInt(),
        "أزرق" to 0xFF0A84FF.toInt(),
        "أخضر" to 0xFF30D158.toInt(),
        "وردي" to 0xFFFF6482.toInt(),
        "بنفسجي" to 0xFFBF5AF2.toInt()
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        swatches.forEach { (_, argb) ->
            val swatchScale by animateFloatAsState(
                targetValue = if (argb == colorArgb) 1.2f else 1f,
                animationSpec = IosMotion.Snappy,
                label = "lockSwatch"
            )
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .graphicsLayer {
                        scaleX = swatchScale
                        scaleY = swatchScale
                    }
                    .shadow(
                        if (argb == colorArgb) 8.dp else 2.dp,
                        RoundedCornerShape(50),
                        clip = false
                    )
                    .clip(RoundedCornerShape(50))
                    .background(Color(argb))
                    .clickable { onColorChange(argb) }
            )
        }
    }
    Spacer(modifier = Modifier.height(10.dp))

    val baseHsv = remember(colorArgb) {
        FloatArray(3).also {
            android.graphics.Color.colorToHSV(colorArgb, it)
        }
    }
    var hue by remember(colorArgb) { mutableStateOf(baseHsv[0]) }
    var sat by remember(colorArgb) { mutableStateOf(baseHsv[1]) }
    var value by remember(colorArgb) { mutableStateOf(baseHsv[2]) }
    fun applyHsv() {
        onColorChange(
            android.graphics.Color.HSVToColor(
                floatArrayOf(hue, sat, value)
            )
        )
    }
    SliderRow(
        label = "درجة اللون",
        valueText = "${hue.toInt()}°",
        value = hue,
        valueRange = 0f..360f,
        enabled = true,
        onValueChange = { hue = it; applyHsv() }
    )
    SliderRow(
        label = "التشبع",
        valueText = "${(sat * 100).toInt()}%",
        value = sat,
        valueRange = 0f..1f,
        enabled = true,
        onValueChange = { sat = it; applyHsv() }
    )
    SliderRow(
        label = "الإضاءة",
        valueText = "${(value * 100).toInt()}%",
        value = value,
        valueRange = 0f..1f,
        enabled = true,
        onValueChange = { value = it; applyHsv() }
    )
}

@Composable
internal fun SliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    onValueChange: (Float) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            color = Color.Black,
            modifier = Modifier.weight(1f)
        )
        Text(text = valueText, fontSize = 12.sp, color = Color(0xFF6E6E73))
    }
    Slider(
        value = value,
        onValueChange = onValueChange,
        valueRange = valueRange,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth()
    )
}

/** Live dock preview: the real glass renderer driven by the slider
 *  values, so the user sees the dock change while dragging. */
@Composable
private fun DockGlassPreview(
    glassEnabled: Boolean,
    perfTier: PerfTier,
    iconStyle: IconStyle,
    iconDark: Boolean,
    iconShape: IconShapeType,
    blurDp: Float,
    tintAlpha: Float,
    tintDark: Float,
    iconVariant: IconVariant = IconVariant.LIGHT,
    iconTintArgb: Int = 0xFF0A84FF.toInt()
) {
    val shape = RoundedCornerShape(26.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(104.dp)
            .clip(shape)
    ) {
        GlassBackground(
            shape = shape,
            glassEnabled = glassEnabled,
            tier = perfTier,
            screenHeight = 300.dp,
            bottomInset = 0.dp,
            modifier = Modifier.matchParentSize(),
            blurRadiusDp = blurDp,
            tintAlpha = tintAlpha,
            tintDarkness = tintDark
        )
        Row(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .padding(horizontal = 30.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf(
                IconKind.PHONE,
                IconKind.MESSAGES,
                IconKind.CAMERA,
                IconKind.GALLERY
            ).forEach { kind ->
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .shadow(6.dp, iconShape.shape())
                        .clip(iconShape.shape())
                ) {
                    PackIcon(
                        kind = kind,
                        style = iconStyle,
                        dark = iconDark,
                        modifier = Modifier.matchParentSize(),
                        variant = iconVariant,
                        tintArgb = iconTintArgb
                    )
                }
            }
        }
    }
}
