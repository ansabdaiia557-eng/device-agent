package com.anas.deviceagent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * First-run setup: what the app needs, what it already has, and what is still missing.
 * Every state here is read live from the phone - nothing is remembered and shown back
 * as if it were true. He can skip it and come back from settings at any time.
 */

internal enum class PState { OK, MISSING, OFF }

internal class PItem(
    val title: String,
    val why: String,
    val state: PState,
    val essential: Boolean,
    val action: (() -> Unit)?
)

internal fun MainActivity.overlayOk(): Boolean = try { Settings.canDrawOverlays(this) } catch (e: Throwable) { false }

internal fun MainActivity.listenerOk(): Boolean =
    (Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: "").contains(packageName)

internal fun MainActivity.audioOk(): Boolean =
    checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

internal fun MainActivity.postNotifOk(): Boolean =
    if (Build.VERSION.SDK_INT >= 33)
        checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED
    else true

internal fun MainActivity.batteryOk(): Boolean = try {
    val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
    pm.isIgnoringBatteryOptimizations(packageName)
} catch (e: Throwable) { false }

/** Everything the app asks for, with the real state of each one right now. */
internal fun MainActivity.permItems(): List<PItem> {
    val shizuku = Sh.granted()
    val items = ArrayList<PItem>()
    items.add(PItem(
        "Shizuku",
        if (shizuku) "متصل — التطبيق يقدر ينفّذ أوامر النظام"
        else if (Sh.binderReady()) "شغال بس مش مصرّح — دوس ووافق"
        else "واقف — شغّله من تطبيق Shizuku-Next الأول",
        if (shizuku) PState.OK else PState.MISSING,
        true
    ) { requestShizuku() })
    items.add(PItem(
        "العرض فوق التطبيقات",
        if (overlayOk()) "متاح — شاشة القفل والكبسولة بيظهروا"
        else "ناقص — من غيره شاشة القفل مش هتظهر",
        if (overlayOk()) PState.OK else PState.MISSING,
        true
    ) {
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } catch (e: Throwable) {
            try { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) } catch (e2: Throwable) {}
        }
    })
    items.add(PItem(
        "قراءة الإشعارات",
        if (listenerOk()) "متاح — الغلاف وعدم الإزعاج بيتقروا"
        else "اختياري — بيشغّل الغلاف الاحتياطي وقراءة عدم الإزعاج",
        if (listenerOk()) PState.OK else PState.OFF,
        false
    ) {
        Thread {
            var done = false
            if (Sh.granted()) {
                val r = Sh.exec(listOf("cmd", "notification", "allow_listener", "$packageName/$packageName.MediaListener"))
                done = r.startsWith("exit=0")
            }
            runOnUiThread {
                if (!done) try { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (e: Throwable) {}
                rebuild()
            }
        }.start()
    })
    items.add(PItem(
        "الميكروفون",
        if (audioOk()) "متاح — مؤثرات الاستيريو مع الإيقاع"
        else "اختياري — للاستيريو الحقيقي بس",
        if (audioOk()) PState.OK else PState.OFF,
        false
    ) { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 11) })
    items.add(PItem(
        "الإشعارات",
        when {
            Build.VERSION.SDK_INT < 33 -> "مش مطلوب على أندرويد 12"
            postNotifOk() -> "متاح — التطبيق يقدر ينبهك"
            else -> "ناقص — تنبيه نهاية الجلسة مش هيوصلك"
        },
        when {
            Build.VERSION.SDK_INT < 33 -> PState.OK
            postNotifOk() -> PState.OK
            else -> PState.OFF
        },
        false
    ) {
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 12)
    })
    items.add(PItem(
        "البطارية",
        if (batteryOk()) "مستثنى من تحسين البطارية"
        else "اختياري — من غيره النظام ممكن يقفل الشاشة الدائمة",
        if (batteryOk()) PState.OK else PState.OFF,
        false
    ) {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (e: Throwable) {
            try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (e2: Throwable) {}
        }
    })
    items.add(PItem(
        "شاشة القفل",
        if (prefs.getBoolean("lock_on", false)) "مفعّلة" else "مقفولة — تقدر تفعّلها من هنا",
        if (prefs.getBoolean("lock_on", false)) PState.OK else PState.OFF,
        false
    ) {
        prefs.edit().putBoolean("lock_on", true).apply()
        LockSetup.startService(this)
        toast("تم، اقفل الشاشة وافتحها")
        rebuild()
    })
    items.add(PItem(
        "الشاشة الدائمة",
        if (prefs.getBoolean("aod_on", true)) "مفعّلة" else "مقفولة",
        if (prefs.getBoolean("aod_on", true)) PState.OK else PState.OFF,
        false
    ) {
        prefs.edit().putBoolean("aod_on", true).apply()
        toast("تم، اقفل الشاشة وافتحها")
        rebuild()
    })
    return items
}

internal fun MainActivity.missingEssentials(): List<String> = permItems().filter { it.essential && it.state != PState.OK }.map { it.title }

internal fun MainActivity.permRow(p: PItem): View {
    val c = this
    val row = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(13), dp(14), dp(13))
        background = Ui.shape(20f, Ui.A_CARD, Ui.A_STROKE, 1f, c)
    }
    val mark = when (p.state) {
        PState.OK -> "✓"
        PState.MISSING -> "!"
        PState.OFF -> "○"
    }
    val markColor = when (p.state) {
        PState.OK -> Ui.GREEN
        PState.MISSING -> Ui.AMBER
        PState.OFF -> Ui.FAINT
    }
    val markBg = when (p.state) {
        PState.OK -> Ui.GREEN_BG
        PState.MISSING -> 0xFF2A2413.toInt()
        PState.OFF -> Ui.A_TRACK
    }
    row.addView(Ui.txt(c, mark, 14f, markColor, true).apply {
        gravity = Gravity.CENTER
        background = Ui.shape(999f, markBg, 0, 0f, c)
    }, LinearLayout.LayoutParams(dp(30), dp(30)))
    val texts = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), 0, dp(8), 0)
    }
    texts.addView(Ui.txt(c, p.title, 15f, Ui.TEXT, true))
    texts.addView(Ui.space(c, 3))
    texts.addView(Ui.txt(c, p.why, 12f, Ui.DIM))
    row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    if (p.action != null && p.state != PState.OK) {
        val act = p.action
        val go = Ui.txt(c, if (p.state == PState.MISSING) "فعّل" else "اختياري", 12f, if (p.state == PState.MISSING) Ui.TEXT else Ui.FAINT, true).apply {
            setPadding(dp(12), dp(7), dp(12), dp(7))
            Ui.surface(this, c, 999f, Ui.A_CARD2, Ui.A_STROKE)
            isClickable = true
            setOnClickListener { act?.invoke() }
            Ui.press(this)
        }
        row.addView(go)
    } else if (p.state == PState.OK) {
        row.addView(Ui.badge(c, "تم", Ui.GREEN, Ui.GREEN_BG))
    }
    row.setOnClickListener { if (p.state != PState.OK) p.action?.invoke() }
    Ui.press(row, 0.99f)
    return row
}

internal fun MainActivity.screenSetup(): View {
    val c = this
    val root = pageRoot()
    val scroll = ScrollView(c).apply { overScrollMode = View.OVER_SCROLL_NEVER }
    val body = body()
    scroll.addView(body)
    root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

    body.addView(Ui.header(c, "قبل ما تبدأ", "التطبيق محتاج كام صلاحية عشان يشتغل صح. كل واحدة هنا بتتقري من الموبايل نفسه."))

    val items = permItems()
    val missing = items.filter { it.essential && it.state != PState.OK }
    val okCount = items.count { it.state == PState.OK }

    val summary = Ui.card(c, 18)
    summary.addView(Ui.txt(c, if (missing.isEmpty()) "كل حاجة جاهزة" else "ناقص ${missing.size} من الأساسيات", 18f,
        if (missing.isEmpty()) Ui.GREEN else Ui.AMBER, true))
    summary.addView(Ui.space(c, 6))
    summary.addView(Ui.txt(c,
        if (missing.isEmpty()) "$okCount من ${items.size} صلاحية تمام. تقدر تبدأ."
        else "ناقص: " + missing.joinToString("، ") { it.title },
        12.5f, Ui.DIM))
    body.addView(summary)

    body.addView(Ui.section(c, "الصلاحيات"))
    items.forEach { it2 ->
        body.addView(permRow(it2), lpTop(c, 8))
    }

    body.addView(Ui.section(c, "التحقق"))
    val verifyLine = Ui.txt(c,
        lastVerify ?: "دوس تحقق عشان يقرا الحالة من الموبايل تاني ويقولك بالظبط إيه اللي ناقص.",
        12.5f, Ui.DIM).apply {
        setPadding(dp(16), dp(13), dp(16), dp(13))
        background = Ui.shape(20f, Ui.A_CARD, Ui.A_STROKE_SOFT, 1f, c)
    }
    body.addView(verifyLine)
    body.addView(Ui.ghost(c, "تحقق") {
        val now = permItems()
        val miss = now.filter { it.essential && it.state != PState.OK }
        val oks = now.count { it.state == PState.OK }
        lastVerify = if (miss.isEmpty()) "تمام ✅ كل الأساسيات موجودة ($oks من ${now.size})."
        else "ناقص: " + miss.joinToString("، ") { it.title } + " — الباقي ($oks) تمام."
        rebuild()
    }, lpTop(c, 10))

    body.addView(Ui.space(c, 16))
    if (missing.isEmpty()) {
        body.addView(Ui.primary(c, "ابدأ") {
            prefs.edit().putBoolean("setup_done", true).apply()
            lastVerify = null
            screenKey = "chat"
            backStack.clear()
            render(true)
        })
    } else {
        val locked = Ui.primary(c, "كمّل الصلاحيات الأول", {})
        Ui.enabled(locked, false)
        body.addView(locked)
    }
    body.addView(Ui.ghost(c, "تخطى دلوقتي — وتقدر ترجع من الإعدادات") {
        prefs.edit().putBoolean("setup_done", true).apply()
        lastVerify = null
        screenKey = "chat"
        backStack.clear()
        render(true)
    }, lpTop(c, 10))
    body.addView(Ui.txt(c, "الصفحة دي مش بتقفل عليك حاجة: هي بتفتح لوحدها أول مرة بس، وبعدها تلاقيها في الإعدادات ← التهيئة والصلاحيات.",
        11.5f, Ui.FAINT).apply { setPadding(dp(4), dp(14), dp(4), 0) }, Ui.lpFull(c))
    return root
}
