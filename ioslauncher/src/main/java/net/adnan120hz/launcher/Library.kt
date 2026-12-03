package net.adnan120hz.launcher

import android.graphics.Rect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * App Library (Device Agent pass): the page sits on a borderless
 * clock-glass wash, rows spring in with a stagger when the page
 * becomes active, every row answers the finger with a press
 * spring, and the search field breathes on focus. The keyboard
 * still opens only when the field itself is tapped.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppLibraryScreen(
    apps: List<AppEntry>,
    cfg: IconConfig,
    dynamicIslandUnlocked: Boolean,
    updateAvailable: Boolean = false,
    active: Boolean = true,
    onOpenSettings: () -> Unit,
    onIconLongPress: (AppEntry) -> Unit
) {
    val context = LocalContext.current
    val rootView = LocalView.current
    var query by remember { mutableStateOf("") }
    var searchFocused by remember { mutableStateOf(false) }
    val focusRequester = remember { androidx.compose.ui.focus.FocusRequester() }

    val filtered = remember(apps, query) {
        if (query.isBlank()) apps
        else apps.filter { it.label.contains(query, ignoreCase = true) }
    }
    val groups = remember(filtered) {
        filtered
            .groupBy { app ->
                app.label.firstOrNull()?.uppercaseChar()?.toString() ?: "#"
            }
            .toSortedMap()
    }
    // Flat index per app for the entry stagger.
    val flatIndex = remember(groups) {
        val map = HashMap<String, Int>()
        var i = 0
        groups.values.forEach { list ->
            list.forEach { app -> map[app.packageName] = i++ }
        }
        map
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Clock-glass wash over the wallpaper: dark shade for
        // legibility + white tint + top light + sheen. No border.
        ClockGlassLayers(Modifier.matchParentSize(), whiteTint = 0.08f, darkShade = 0.30f)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 16.dp, end = 16.dp, top = 48.dp)
        ) {
            Text(
                text = "مكتبة التطبيقات",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Spacer(modifier = Modifier.height(12.dp))

            // Launcher settings entry — borderless glass chip.
            val (settingsSource, settingsScale) = rememberPressInteraction(0.98f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        scaleX = settingsScale
                        scaleY = settingsScale
                    }
            ) {
                ClockGlassSurface(
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.matchParentSize(),
                    whiteTint = 0.14f,
                    darkShade = 0.12f,
                    shadowElevation = 8f
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = settingsSource,
                            indication = null
                        ) { onOpenSettings() }
                        .padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "إعدادات اللانشر",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        modifier = Modifier.weight(1f)
                    )
                    if (updateAvailable) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xFFFF3B30))
                        )
                        Spacer(modifier = Modifier.size(10.dp))
                    }
                    Text(text = "›", fontSize = 18.sp, color = Color.White)
                }
            }

            if (!dynamicIslandUnlocked) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "الجزيرة الديناميكية لسه مقفولة — افتحها من شاشة الترحيب.",
                    fontSize = 11.sp,
                    color = Color.White.copy(alpha = 0.85f)
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Search field: light glass, springs up a touch on focus.
            val searchScale by animateFloatAsState(
                targetValue = if (searchFocused) 1.015f else 1f,
                animationSpec = IosMotion.Snappy,
                label = "searchFocus"
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        scaleX = searchScale
                        scaleY = searchScale
                    }
            ) {
                ClockGlassLightSurface(
                    shape = RoundedCornerShape(13.dp),
                    modifier = Modifier.matchParentSize(),
                    whiteTint = 0.55f,
                    shadowElevation = 8f
                )
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("ابحث عن تطبيق") },
                    singleLine = true,
                    enabled = searchFocused,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        disabledContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedTextColor = Color(0xFF1C1C1E),
                        unfocusedTextColor = Color(0xFF1C1C1E),
                        disabledTextColor = Color(0xFF1C1C1E),
                        disabledPlaceholderColor = Color(0xFF6E6E73),
                        focusedPlaceholderColor = Color(0xFF6E6E73),
                        unfocusedPlaceholderColor = Color(0xFF6E6E73)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (searchFocused) {
                                Modifier.focusRequester(focusRequester)
                            } else {
                                Modifier.pointerInput(Unit) {
                                    detectTapGestures {
                                        searchFocused = true
                                    }
                                }
                            }
                        )
                )
                if (searchFocused) {
                    LaunchedEffect(Unit) {
                        try {
                            focusRequester.requestFocus()
                        } catch (e: Exception) {
                            // focus already moved; editor still works
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            LazyColumn(modifier = Modifier.weight(1f)) {
                when {
                    apps.isEmpty() -> item {
                        Text(
                            text = "جارٍ تحميل التطبيقات…",
                            fontSize = 14.sp,
                            color = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.padding(vertical = 12.dp)
                        )
                    }
                    filtered.isEmpty() -> item {
                        Text(
                            text = "لا توجد تطبيقات مطابقة.",
                            fontSize = 14.sp,
                            color = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.padding(vertical = 12.dp)
                        )
                    }
                    else -> groups.forEach { (letter, groupApps) ->
                        stickyHeader {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .shadow(
                                        4.dp,
                                        RoundedCornerShape(9.dp),
                                        clip = false
                                    )
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(Color.White.copy(alpha = 0.14f))
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = letter,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                        }
                        items(groupApps, key = { it.packageName }) { app ->
                            LibraryRow(
                                app = app,
                                cfg = cfg,
                                index = flatIndex[app.packageName] ?: 0,
                                active = active,
                                isSelfApp = app.packageName == context.packageName,
                                onOpenSettings = onOpenSettings,
                                onLaunch = { rect ->
                                    launchApp(
                                        context, app.packageName, rootView, rect
                                    )
                                },
                                onLongPress = { onIconLongPress(app) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryRow(
    app: AppEntry,
    cfg: IconConfig,
    index: Int,
    active: Boolean,
    isSelfApp: Boolean,
    onOpenSettings: () -> Unit,
    onLaunch: (Rect?) -> Unit,
    onLongPress: () -> Unit
) {
    var rect by remember(app.packageName) { mutableStateOf<Rect?>(null) }
    val (pressSource, pressScale) = rememberPressInteraction(0.97f)
    // Entry stagger: rows cascade in when the page becomes active,
    // then settle and stop.
    val enter = remember { Animatable(0f) }
    LaunchedEffect(active) {
        if (active) {
            delay(minOf(index, 14) * 22L)
            enter.animateTo(1f, IosMotion.ListEnter)
        } else {
            enter.snapTo(0f)
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = enter.value
                translationY = (1f - enter.value) * 36f
                scaleX = pressScale
                scaleY = pressScale
            }
            .clip(RoundedCornerShape(13.dp))
            .combinedClickable(
                interactionSource = pressSource,
                indication = null,
                onClick = {
                    if (isSelfApp) onOpenSettings() else onLaunch(rect)
                },
                onLongClick = onLongPress
            )
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppIconImage(
            app = app,
            sizeDp = 44.dp,
            cfg = cfg,
            onBounds = { rect = it }
        )
        Spacer(modifier = Modifier.padding(horizontal = 6.dp))
        Text(
            text = app.label,
            fontSize = 15.sp,
            color = Color.White
        )
    }
}
