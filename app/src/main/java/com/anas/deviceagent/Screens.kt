package com.anas.deviceagent

import android.app.AlertDialog
import android.content.Intent
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView

/**
 * The agent tab, the terminal and the wallpaper screen. Each one is built from the
 * design system in Ui.kt so the whole app reads as one thing.
 */

internal fun MainActivity.pageRoot(): LinearLayout = Ui.col(this).apply {
    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
}

/** A pushed screen: back arrow on the right of the title, like the rest of the app. */
internal fun MainActivity.subBar(title: String, sub: String?): LinearLayout {
    val c = this
    val bar = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(10), dp(18), dp(12))
        clipChildren = false
        clipToPadding = false
    }
    val backBtn = Ui.txt(c, "‹", 26f, Ui.TEXT).apply {
        gravity = Gravity.CENTER
        Ui.surface(this, c, 999f, Ui.A_CARD, Ui.A_STROKE)
        isClickable = true
        setOnClickListener { back() }
        Ui.press(this, 0.92f)
    }
    bar.addView(backBtn, LinearLayout.LayoutParams(dp(40), dp(40)))
    val texts = Ui.col(c).apply { setPadding(dp(12), 0, 0, 0) }
    texts.addView(Ui.txt(c, title, 21f, Ui.TEXT, true))
    if (!sub.isNullOrEmpty()) {
        texts.addView(Ui.space(c, 2))
        // A wrapped subtitle used to lose its last line: the Arabic descenders sit
        // below the line box when font padding is off, and the card under the bar
        // covered them. Font padding back on, plus room under the last line.
        val line = Ui.txt(c, sub, 12.5f, Ui.DIM).apply {
            includeFontPadding = true
            setLineSpacing(dp(3).toFloat(), 1f)
            maxLines = 3
            setPadding(0, 0, 0, dp(2))
        }
        texts.addView(line)
    }
    bar.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    return bar
}

internal fun MainActivity.body(): LinearLayout = Ui.Column(this).apply {
    setPadding(dp(18), dp(4), dp(18), dp(28))
}

// ------------------------------------------------------------------ chat

internal fun MainActivity.screenChat(): View {
    val c = this
    val root = pageRoot()

    // One slim row, and the conversation gets the rest of the screen. The gear in the
    // corner is the only way into settings, and it is a button, not a bar: there is no
    // tab strip anywhere in the app now.
    val top = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), dp(8), dp(14), dp(2))
    }
    val titles = Ui.col(c)
    titles.addView(Ui.txt(c, "الوكيل", 17f, Ui.TEXT, true))
    titles.addView(Ui.space(c, 2))
    statusView = Ui.txt(c, shizukuLine(), 11f, Ui.FAINT).apply {
        isClickable = true
        setOnClickListener { requestShizuku() }
    }
    titles.addView(statusView)
    top.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

    val newChat = Ui.txt(c, "＋", 17f, Ui.TEXT).apply {
        gravity = Gravity.CENTER
        Ui.surface(this, c, 999f, Ui.A_CARD, Ui.A_STROKE)
        isClickable = true
        setOnClickListener {
            AlertDialog.Builder(c).setTitle("محادثة جديدة")
                .setMessage("هيمسح المحادثة اللي على الشاشة. المهام اللي عملتها مش بتتأثر.")
                .setPositiveButton("امسح") { _, _ -> Chat.clear(c); refreshChat() }
                .setNegativeButton("إلغاء", null).show()
        }
        Ui.press(this, 0.92f)
    }
    top.addView(newChat, LinearLayout.LayoutParams(dp(36), dp(36)).apply { leftMargin = dp(8) })

    // Game mode has its own door on the main screen: it is a thing of its own, not a
    // settings row, and it will grow.
    val gameBtn = Ui.txt(c, "الألعاب", 11.5f, if (GameMode.active) Ui.GREEN else Ui.DIM, GameMode.active).apply {
        gravity = Gravity.CENTER
        setPadding(dp(10), 0, dp(10), 0)
        Ui.surface(this, c, 999f, Ui.A_CARD, Ui.A_STROKE_SOFT)
        isClickable = true
        setOnClickListener { go("game") }
        Ui.press(this, 0.92f)
    }
    top.addView(gameBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)).apply { leftMargin = dp(8) })

    val gear = Ui.txt(c, "⚙", 16f, Ui.DIM).apply {
        gravity = Gravity.CENTER
        Ui.surface(this, c, 999f, Ui.A_CARD, Ui.A_STROKE_SOFT)
        isClickable = true
        setOnClickListener { go("settings") }
        Ui.press(this, 0.92f)
    }
    top.addView(gear, LinearLayout.LayoutParams(dp(36), dp(36)).apply { leftMargin = dp(8) })
    root.addView(top)

    chatBox = Ui.col(c).apply { setPadding(dp(4), dp(6), dp(4), dp(6)) }
    chatScroll = ScrollView(c).apply {
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(chatBox)
    }
    root.addView(chatScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

    resHost = Ui.col(c).apply { setPadding(dp(16), 0, dp(16), dp(6)) }
    root.addView(resHost)

    // working state: a real indicator, only while a run is going
    chatWorking = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(24), dp(2), dp(24), dp(6))
        visibility = if (Agent.running) View.VISIBLE else View.GONE
        addView(ProgressBar(c).apply {
            indeterminateDrawable?.setTint(Ui.TEXT)
            layoutParams = LinearLayout.LayoutParams(dp(14), dp(14))
        })
        addView(Ui.txt(c, "بيشتغل…", 12.5f, Ui.DIM).apply { setPadding(dp(8), 0, 0, 0) })
        addView(Ui.txt(c, "إيقاف", 12.5f, Ui.RED, true).apply {
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = Ui.shape(999f, Ui.RED_BG, 0, 0f, c)
            isClickable = true
            setOnClickListener { stopAgent() }
            Ui.press(this)
        }.also { (it.layoutParams as? LinearLayout.LayoutParams)?.setMargins(dp(10), 0, 0, 0) })
    }
    root.addView(chatWorking)

    // composer
    val composer = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.BOTTOM
        setPadding(dp(14), dp(8), dp(14), dp(14))
    }
    val attach = Ui.txt(c, if (hasAttachment()) "🖼" else "＋", 18f, Ui.TEXT).apply {
        gravity = Gravity.CENTER
        Ui.surface(this, c, 999f, Ui.A_CARD2, Ui.A_STROKE)
        isClickable = true
        setOnClickListener { attachImage() }
        Ui.press(this, 0.92f)
    }
    composer.addView(attach, LinearLayout.LayoutParams(dp(44), dp(44)))

    chatInput = EditText(c).apply {
        hint = "اكتبله…"
        setHintTextColor(Ui.FAINT)
        setTextColor(Ui.TEXT)
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14.5f)
        typeface = Ui.tf(c, false)
        background = Ui.shape(999f, Ui.A_CARD, Ui.A_STROKE, 1f, c)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        maxLines = 4
        imeOptions = EditorInfo.IME_ACTION_SEND
        setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendGoal(text.toString()); true
            } else false
        }
    }
    composer.addView(chatInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
        leftMargin = dp(8); rightMargin = dp(8)
    })

    chatSend = Ui.txt(c, "↑", 18f, 0xFF0A0C10.toInt(), true).apply {
        gravity = Gravity.CENTER
        background = Ui.shape(999f, Ui.TEXT, 0, 0f, c)
        isClickable = true
        setOnClickListener { sendGoal(chatInput?.text?.toString() ?: "") }
        Ui.press(this, 0.92f)
    }
    composer.addView(chatSend, LinearLayout.LayoutParams(dp(44), dp(44)))
    root.addView(composer)

    chatStop = Ui.txt(c, "x", 1f, Ui.TEXT).apply { visibility = View.GONE; layoutParams = LinearLayout.LayoutParams(1, 1) }
    root.addView(chatStop)

    refreshChat()
    refreshComposer()
    return root
}

// ------------------------------------------------------------------ terminal

internal fun MainActivity.screenTerminal(): View {
    val c = this
    val root = pageRoot()
    root.addView(subBar("التيرمنال", "أوامر شل مباشرة على الجهاز، بنفس صلاحية Shizuku · Terminal"))

    val quick = HorizontalScrollView(c).apply {
        isHorizontalScrollBarEnabled = false
        setPadding(dp(20), 0, dp(20), dp(6))
    }
    val chips = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
    listOf(
        "بطارية" to "dumpsys battery",
        "ذاكرة" to "cat /proc/meminfo",
        "المعالج" to "top -b -n 1",
        "تخزين" to "df",
        "تطبيقات" to "pm list packages -3"
    ).forEach { (label, cmd) ->
        val chip = Ui.txt(c, label, 12.5f, Ui.TEXT).apply {
            setPadding(dp(13), dp(8), dp(13), dp(8))
            Ui.surface(this, c, 999f, Ui.A_CARD, Ui.A_STROKE)
            isClickable = true
            setOnClickListener { runTerm(cmd) }
            Ui.press(this, 0.95f)
        }
        chips.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(6)
        })
    }
    quick.addView(chips)
    root.addView(quick)

    termOut = TextView(c).apply {
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11.5f)
        typeface = android.graphics.Typeface.MONOSPACE
        setTextColor(0xFFD7E0EE.toInt())
        setTextIsSelectable(true)
        textDirection = View.TEXT_DIRECTION_LTR
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        gravity = Gravity.START
        setPadding(dp(16), dp(12), dp(16), dp(12))
        background = Ui.shape(20f, 0xFF07090E.toInt(), Ui.A_STROKE_SOFT, 1f, c)
    }
    termEmpty = Ui.stateBox(c, "$", "مفيش أوامر لسه", "اضغط أي أمر سريع فوق، أو اكتب أمر تحت وشوف نتيجته هنا.")
    val stage = android.widget.FrameLayout(c)
    termScroll = ScrollView(c).apply {
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(termOut)
    }
    stage.addView(termScroll, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    stage.addView(termEmpty, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    root.addView(stage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
        leftMargin = dp(20); rightMargin = dp(20); bottomMargin = dp(8)
    })

    val composer = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(20), dp(4), dp(20), dp(14))
    }
    val input = Ui.field(c, "ls /sdcard/Download", "").apply {
        imeOptions = EditorInfo.IME_ACTION_GO
    }
    val run = Ui.txt(c, "نفّذ", 14f, 0xFF0A0C10.toInt(), true).apply {
        gravity = Gravity.CENTER
        setPadding(dp(18), dp(13), dp(18), dp(13))
        background = Ui.shape(999f, Ui.TEXT, 0, 0f, c)
        isClickable = true
        setOnClickListener {
            runTerm(input.text.toString())
            input.setText("")
        }
        Ui.press(this)
    }
    input.setOnEditorActionListener { _, actionId, _ ->
        if (actionId == EditorInfo.IME_ACTION_GO) { runTerm(input.text.toString()); input.setText(""); true } else false
    }
    composer.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = 0 })
    composer.addView(run, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        rightMargin = 0; leftMargin = dp(8)
    })
    root.addView(composer)

    if (Agent.log.isNotEmpty()) {
        val sb = StringBuilder()
        synchronized(Agent.log) { Agent.log.forEach { sb.append(it).append("\n\n") } }
        termOut?.setText(sb.toString())
    }
    refreshTerminalEmpty()
    return root
}

// ------------------------------------------------------------------ wallpaper

internal fun MainActivity.screenWallpaper(): View {
    val c = this
    val root = pageRoot()
    root.addView(subBar("الخلفية", "المشاهد والستايل والصورة الأساسية"))
    val scroll = ScrollView(c).apply { overScrollMode = View.OVER_SCROLL_NEVER }
    val body = body()
    scroll.addView(body)
    root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

    val audioOk = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED
    val listenerOk = (Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: "").contains(packageName)

    // current state card
    val state = Ui.card(c)
    state.addView(Ui.txt(c, "الحالة الآن", 13f, Ui.FAINT))
    state.addView(Ui.space(c, 8))
    state.addView(Ui.keyValue(c, "المشهد", MusicState.mode.ifBlank { "—" }))
    state.addView(Ui.keyValue(c, "الأغنية", MusicState.title.ifBlank { "مفيش حاجة شغالة" }))
    state.addView(Ui.keyValue(c, "إذن الصوت", if (audioOk) "متاح" else "ناقص"))
    state.addView(Ui.keyValue(c, "إذن الميديا", if (listenerOk) "متاح" else "مش مفعّل"))
    body.addView(state)

    body.addView(Ui.section(c, "المشاهد"))
    val scenes = listOf("صورتي" to "image", "القمر 🌙" to "moon", "الأكواد" to "code", "الحلقة الزجاجية" to "ring", "الزجاج السائل" to "liquid")
    val cur = prefs.getString("wp_scene", "image") ?: "image"
    val sceneWrap = Ui.col(c)
    scenes.chunked(3).forEach { group ->
        val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        group.forEach { (label, v) ->
            val sel = v == cur
            val chip = Ui.txt(c, label, 12.5f, if (sel) Ui.TEXT else Ui.DIM, sel).apply {
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(11), dp(8), dp(11))
                Ui.surface(this, c, 18f, if (sel) Ui.A_SEL else Ui.A_CARD, Ui.A_STROKE_SOFT)
                isClickable = true
                setOnClickListener {
                    prefs.edit().putString("wp_scene", v).apply()
                    if (v == "ring") {
                        pickLive(RingWallpaper::class.java)
                    } else if (v == "liquid") {
                        pickLive(LiquidWallpaper::class.java)
                    } else {
                        val running = try { android.app.WallpaperManager.getInstance(this@screenWallpaper).wallpaperInfo?.serviceInfo?.name } catch (e: Exception) { null }
                        if (running != null && (running.endsWith("RingWallpaper") || running.endsWith("LiquidWallpaper")))
                            pickLive(MusicWallpaper::class.java)
                        else toast("تم، اقفل الشاشة وافتحها")
                        rebuild()
                    }
                }
                Ui.press(this, 0.95f)
            }
            row.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(6) })
        }
        repeat(3 - group.size) { row.addView(View(c), LinearLayout.LayoutParams(0, 1, 1f)) }
        sceneWrap.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(6)
        })
    }
    body.addView(sceneWrap)

    body.addView(Ui.section(c, "التفعيل"))
    body.addView(Ui.row(c, "فعّل خلفية الموسيقى", "يفتح شاشة التفعيل") {
        try {
            startActivity(Intent(android.app.WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                .putExtra(android.app.WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    android.content.ComponentName(this, MusicWallpaper::class.java)))
        } catch (e: Exception) {
            try { startActivity(Intent(android.app.WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)) } catch (e2: Exception) {}
        }
    }, lpTop(c))
    body.addView(Ui.row(c, "إذن الصوت", if (audioOk) "متاح" else "ناقص — للمؤثرات مع الإيقاع") {
        requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 11)
    }, lpTop(c))
    body.addView(Ui.row(c, "الغلاف الاحتياطي", if (listenerOk) "متاح" else "مش مفعّل — اقرأ الميديا") {
        Thread {
            var done = false
            if (Sh.granted()) {
                val r = Sh.exec(listOf("cmd", "notification", "allow_listener", "$packageName/$packageName.MediaListener"))
                done = r.startsWith("exit=0")
            }
            runOnUiThread {
                if (!done) try { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (e: Exception) {}
                rebuild()
            }
        }.start()
    }, lpTop(c))
    body.addView(Ui.row(c, "الصورة الأساسية", if (hasAttachment()) "صورة مرفقة جاهزة" else "ارفق صورة الأول") {
        val p = pendingLocal
        if (p == null) {
            toast("ارفق صورة بزرار ＋ في الوكيل الأول")
        } else {
            try {
                java.io.File(p).copyTo(java.io.File(filesDir, "wp_base.jpg"), true)
                toast("تم")
            } catch (e: Exception) { toast("فشل") }
        }
    }, lpTop(c))

    body.addView(Ui.section(c, "الستايل"))
    val st0 = WStyle.load(prefs)
    body.addView(Ui.slider(c, "مكان الموجات والأضواء: أفقي", 0, 100, (st0.ax * 100).toInt(), { "$it%" }) { v ->
        val st = WStyle.load(prefs); st.ax = v / 100f; st.save(prefs)
    }, lpTop(c))
    body.addView(Ui.slider(c, "مكان الموجات والأضواء: رأسي", 0, 100, (st0.ay * 100).toInt(), { "$it%" }) { v ->
        val st = WStyle.load(prefs); st.ay = v / 100f; st.save(prefs)
    }, lpTop(c))
    body.addView(Ui.slider(c, "شدة التأثير", 0, 100, ((st0.intensity - 0.3f) / 1.3f * 100).toInt(), { "$it%" }) { v ->
        val st = WStyle.load(prefs); st.intensity = 0.3f + (v / 100f) * 1.3f; st.save(prefs)
    }, lpTop(c))
    body.addView(Ui.ghost(c, "رجّع الستايل الافتراضي (سينمائي)") {
        WStyle.reset(prefs); toast("تم، اقفل الشاشة وافتحها")
    }, lpTop(c, 10))

    body.addView(Ui.section(c, "تفاصيل الخلفية"))
    body.addView(Ui.switchRow(c, "حركة الخلفية", "مقفولة = الخلفية بتقف على آخر فريم ومفيش فريمات", Motion.on(this)) { on ->
        Motion.set(this, on)
        toast(if (on) "الحركة رجعت" else "الحركة اتقفلت")
        rebuild()
    }, lpTop(c))
    body.addView(Ui.switchRow(c, "خلفية سودا لما مفيش حاجة شغالة", null, prefs.getBoolean("wp_black_idle", true)) { on ->
        prefs.edit().putBoolean("wp_black_idle", on).apply(); toast("تم، اقفل الشاشة وافتحها")
    }, lpTop(c))
    body.addView(Ui.switchRow(c, "زرّين التالي والسابق", "في مشهد الأكواد", prefs.getBoolean("wp_skip", true)) { on ->
        prefs.edit().putBoolean("wp_skip", on).apply(); toast("تم، اقفل الشاشة وافتحها")
    }, lpTop(c))
    body.addView(Ui.switchRow(c, "إشعارات على شاشة القفل", "بدل إشعارات النظام", prefs.getBoolean("wp_lock_notifs", true)) { on ->
        prefs.edit().putBoolean("wp_lock_notifs", on).apply(); toast("تم، اقفل الشاشة وافتحها")
    }, lpTop(c))
    body.addView(Ui.switchRow(c, "إخفاء كارت الموسيقى بتاع النظام", "يظهر كارت الخلفية بس", prefs.getBoolean("wp_hide_stock_media", true)) { on ->
        prefs.edit().putBoolean("wp_hide_stock_media", on).apply(); toast("تم، اقفل الشاشة وشغل موسيقى")
    }, lpTop(c))
    body.addView(Ui.switchRow(c, "وضع البطارية الذكي", "يخفف الحركة تحت 20%", prefs.getBoolean("wp_batt_saver", true)) { on ->
        prefs.edit().putBoolean("wp_batt_saver", on).apply()
    }, lpTop(c))
    body.addView(Ui.switchRow(c, "الحافة البيضا السايحة", "في الزجاج السائل", prefs.getBoolean("wp_liquid_rim", true)) { on ->
        prefs.edit().putBoolean("wp_liquid_rim", on).apply(); toast("تم، اقفل الشاشة وافتحها")
    }, lpTop(c))
    body.addView(Ui.switchRow(c, "حروف العنوان تطير وتتجمع", "في مشهد الأكواد", prefs.getBoolean("wp_fly", true)) { on ->
        prefs.edit().putBoolean("wp_fly", on).apply(); toast("تم، اقفل الشاشة وافتحها")
    }, lpTop(c))

    body.addView(Ui.section(c, "الاستيريو"))
    body.addView(Ui.row(c, "الاستيريو الحقيقي", "إذن تسجيل الصوت الداخلي") {
        startActivity(Intent(this, StereoActivity::class.java))
    }, lpTop(c))
    body.addView(Ui.row(c, "إيقاف الاستيريو", null) {
        try { startService(Intent(this, StereoService::class.java).setAction("stop")) } catch (e: Throwable) {}
        toast("اتوقف")
    }, lpTop(c))
    return root
}

internal fun MainActivity.lpTop(c: android.content.Context, top: Int = 8): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = Ui.dpi(c, top)
    }
