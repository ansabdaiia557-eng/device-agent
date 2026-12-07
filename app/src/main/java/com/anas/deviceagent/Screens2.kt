package com.anas.deviceagent

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Settings: the provider block first (it is the thing that decides whether the agent
 * works at all), then the grouped sections that lead to each part of the app.
 */

private class Preset(val id: String, val label: String, val base: String, val model: String)

private val PRESETS = listOf(
    Preset("auto", "تلقائي", "", ""),
    Preset("groq", "Groq", "https://api.groq.com/openai/v1", "openai/gpt-oss-120b"),
    Preset("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", ""),
    Preset("gemini", "Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", ""),
    Preset("custom", "مخصص", "", "")
)

/** Reads the model list from whatever OpenAI-compatible endpoint he is pointed at. */
private fun fetchModels(base: String, key: String): List<String> {
    val url = base.trim().trimEnd('/') + "/models"
    val conn = URL(url).openConnection() as HttpURLConnection
    conn.requestMethod = "GET"
    conn.connectTimeout = 15000
    conn.readTimeout = 25000
    conn.setRequestProperty("Authorization", "Bearer $key")
    val code = conn.responseCode
    val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
    if (code !in 200..299) throw RuntimeException("HTTP $code: ${text.take(180)}")
    val arr = JSONObject(text).optJSONArray("data") ?: throw RuntimeException("الرد مش فيه قائمة موديلات")
    val out = ArrayList<String>()
    for (i in 0 until arr.length()) {
        val id = arr.optJSONObject(i)?.optString("id", "") ?: ""
        if (id.isNotBlank()) out.add(id)
    }
    return out.sorted()
}

/** One real round trip, timed, so "متصل" is never a guess. */
private fun testProvider(base: String, key: String, model: String): String {
    if (base.isBlank() || key.isBlank() || model.isBlank()) return "error|املا الـ Base URL والموديل والمفتاح الأول"
    val started = System.currentTimeMillis()
    return try {
        val url = base.trim().trimEnd('/') + "/chat/completions"
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 1)
            .put("messages", org.json.JSONArray().put(JSONObject().put("role", "user").put("content", "ping")))
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Authorization", "Bearer $key")
        conn.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        val ms = System.currentTimeMillis() - started
        if (code in 200..299) "ok|متصل · $ms ملي" else "error|فشل HTTP $code · ${text.take(120)}"
    } catch (e: Throwable) {
        "error|فشل: ${e.javaClass.simpleName} ${e.message?.take(90) ?: ""}"
    }
}

internal fun MainActivity.screenProvider(): View {
    val c = this
    val root = pageRoot()
    root.addView(subBar("مزوّد الخدمة", "المزوّد والمفتاح والموديل — أول حاجة محتاجة تضبطها"))
    val scroll = ScrollView(c).apply { overScrollMode = View.OVER_SCROLL_NEVER }
    val body = body()
    scroll.addView(body)
    root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

    // ------------------------------------------------ provider block (the centrepiece)
    val key2 = (prefs.getString("key2", "") ?: "")
    val card = Ui.card(c, 18)
    val titleRow = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    titleRow.addView(Ui.txt(c, "مزوّد الخدمة", 17f, Ui.TEXT, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    titleRow.addView(Ui.badge(c,
        if (key2.isNotBlank()) "محفوظ" else "ناقص",
        if (key2.isNotBlank()) Ui.GREEN else Ui.AMBER,
        if (key2.isNotBlank()) Ui.GREEN_BG else 0xFF2A2413.toInt()))
    card.addView(titleRow)
    card.addView(Ui.space(c, 12))

    // preset chips
    val presetScroll = HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false }
    val presetRow = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
    val curPreset = prefs.getString("prov_preset", "auto") ?: "auto"
    PRESETS.forEach { p ->
        val sel = p.id == curPreset
        val chip = Ui.txt(c, p.label, 13f, if (sel) Ui.TEXT else Ui.DIM, sel).apply {
            setPadding(dp(14), dp(9), dp(14), dp(9))
            Ui.surface(this, c, 999f, if (sel) Ui.A_SEL else Ui.A_TRACK, Ui.A_STROKE_SOFT)
            isClickable = true
            setOnClickListener {
                prefs.edit().putString("prov_preset", p.id).apply()
                if (p.base.isNotBlank()) prefs.edit().putString("base2", p.base).apply()
                if (p.model.isNotBlank()) prefs.edit().putString("model2", p.model).apply()
                rebuild()
            }
            Ui.press(this, 0.95f)
        }
        presetRow.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(6)
        })
    }
    presetScroll.addView(presetRow)
    card.addView(presetScroll)
    card.addView(Ui.space(c, 10))

    // straight to that provider's key page, in the browser, without leaving the flow
    val keyPage = when (curPreset) {
        "groq" -> "https://console.groq.com/keys"
        "openrouter" -> "https://openrouter.ai/keys"
        "gemini" -> "https://aistudio.google.com/app/apikey"
        else -> ""
    }
    if (keyPage.isNotBlank()) {
        val link = Ui.txt(c, "هات مفتاحك من هنا ↗", 13f, Ui.BLUE, true).apply {
            setPadding(dp(2), dp(8), dp(2), dp(8))
            isClickable = true
            setOnClickListener {
                try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(keyPage))) }
                catch (e: Throwable) { toast("مفيش متصفح") }
            }
            Ui.press(this, 0.97f)
        }
        card.addView(link, Ui.lpFull(c))
    }
    card.addView(Ui.space(c, 12))

    val baseField = Ui.field(c, "عنوان المزود (Base URL)", prefs.getString("base2", "") ?: "")
    val keyField = Ui.field(c, "مفتاح API", key2, secret = true)
    card.addView(baseField, Ui.lpFull(c))
    card.addView(Ui.space(c, 8))

    // current model + fetched list
    val modelNow = prefs.getString("model2", "") ?: ""
    val modelHost = Ui.col(c)
    fun modelRow(id: String, selected: Boolean): View {
        val row = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = Ui.shape(16f, if (selected) Ui.A_CARD2 else Ui.A_TRACK, if (selected) Ui.A_STROKE else Ui.A_STROKE_SOFT, 1f, c)
            isClickable = true
            setOnClickListener {
                prefs.edit().putString("model2", id).apply()
                toast("الموديل اتظبط: $id")
                rebuild()
            }
            Ui.press(this, 0.99f)
        }
        row.addView(Ui.txt(c, if (selected) "●" else "○", 13f, if (selected) Ui.GREEN else Ui.FAINT))
        row.addView(Ui.txt(c, id, 12.5f, if (selected) Ui.TEXT else Ui.DIM, selected).apply {
            setPadding(dp(10), 0, dp(10), 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (selected) row.addView(Ui.badge(c, "الحالي", Ui.GREEN, Ui.GREEN_BG))
        return row
    }
    modelHost.addView(Ui.txt(c, "الموديل", 12.5f, Ui.FAINT).apply { setPadding(dp(2), 0, dp(2), dp(6)) })
    modelHost.addView(modelRow(modelNow.ifBlank { "لسه مختارش موديل" }, modelNow.isNotBlank()))
    card.addView(modelHost, Ui.lpFull(c))
    card.addView(Ui.space(c, 8))

    val fetchedHost = Ui.col(c)
    card.addView(fetchedHost, Ui.lpFull(c))
    val modelHandler = android.os.Handler(android.os.Looper.getMainLooper())
    var pending: Runnable? = null
    fun loadModels(fromTyping: Boolean) {
        val keyNow = keyField.text.toString().trim()
        val baseNow = baseField.text.toString().trim()
        fetchedHost.removeAllViews()
        if (baseNow.isBlank() || keyNow.isBlank()) {
            if (!fromTyping) fetchedHost.addView(Ui.txt(c, "حط الـ Base URL والمفتاح الأول", 12.5f, Ui.AMBER).apply { setPadding(dp(2), dp(6), dp(2), dp(6)) })
            return
        }
        fetchedHost.addView(Ui.txt(c, "بجيب قائمة الموديلات…", 12.5f, Ui.DIM).apply { setPadding(dp(2), dp(6), dp(2), dp(6)) })
        Thread {
            val r = try { "ok|" + fetchModels(baseNow, keyNow).joinToString("\n") }
                    catch (e: Throwable) { "error|${e.message?.take(160) ?: "فشل"}" }
            runOnUiThread {
                fetchedHost.removeAllViews()
                if (r.startsWith("ok|")) {
                    val list = r.removePrefix("ok|").split("\n").filter { it.isNotBlank() }
                    if (list.isEmpty()) {
                        fetchedHost.addView(Ui.txt(c, "المزود رجّع قائمة فاضية — يمكن المفتاح مش مفعّل للموديلات", 12.5f, Ui.AMBER).apply { setPadding(dp(2), dp(6), dp(2), dp(6)) })
                    } else {
                        fetchedHost.addView(Ui.txt(c, "${list.size} موديل متاح — اختار واحد", 11.5f, Ui.FAINT).apply { setPadding(dp(2), dp(4), dp(2), dp(6)) })
                        list.take(40).forEach { id -> fetchedHost.addView(modelRow(id, id == prefs.getString("model2", ""))) }
                    }
                } else {
                    val msg = r.removePrefix("error|")
                    val why = when {
                        msg.contains("401") || msg.contains("403") -> "المفتاح مرفوض ($msg)"
                        msg.contains("404") -> "العنوان مش فيه /models — اتأكد من الـ Base URL ($msg)"
                        msg.contains("UnknownHost") || msg.contains("timeout") || msg.contains("Timeout") -> "مفيش اتصال ($msg)"
                        else -> "فشل جلب القائمة: $msg"
                    }
                    fetchedHost.addView(Ui.txt(c, why, 12.5f, Ui.RED).apply { setPadding(dp(2), dp(6), dp(2), dp(6)) })
                }
            }
        }.start()
    }
    // typing or pasting a key fetches the list by itself; no extra button to find
    val watcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, cc: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, cc: Int) {}
        override fun afterTextChanged(s: Editable?) {
            pending?.let { modelHandler.removeCallbacks(it) }
            val r = Runnable { loadModels(true) }
            pending = r
            modelHandler.postDelayed(r, 700)
        }
    }
    keyField.addTextChangedListener(watcher)
    baseField.addTextChangedListener(watcher)
    card.addView(Ui.ghost(c, "تحديث القائمة") { loadModels(false) }, Ui.lpFull(c))
    card.addView(Ui.space(c, 12))

    // key with show/hide
    val keyRow = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    keyRow.addView(keyField, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    var shown = false
    val eye = Ui.txt(c, "عرض", 12f, Ui.DIM, true).apply {
        setPadding(dp(10), dp(8), dp(10), dp(8))
        Ui.surface(this, c, 999f, Ui.A_TRACK, Ui.A_STROKE_SOFT)
        isClickable = true
        setOnClickListener {
            shown = !shown
            keyField.inputType = if (shown) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                                 else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            keyField.setSelection(keyField.text.length)
            text = if (shown) "إخفاء" else "عرض"
        }
        Ui.press(this)
    }
    keyRow.addView(eye, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(8) })
    card.addView(keyRow, Ui.lpFull(c))
    card.addView(Ui.space(c, 12))

    // save + test
    val resultLine = Ui.txt(c, "لسه مجرّبناش الاتصال", 12.5f, Ui.FAINT).apply { setPadding(dp(2), dp(4), dp(2), dp(6)) }
    val actions = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
    val save = Ui.primary(c, "حفظ") {
        prefs.edit()
            .putString("base2", baseField.text.toString().trim())
            .putString("key2", keyField.text.toString().trim())
            .apply()
        Chat.closeRun()
        toast("تم الحفظ")
        rebuild()
    }
    val test = Ui.ghost(c, "اختبار الاتصال") {
        resultLine.text = "بجرّب…"
        resultLine.setTextColor(Ui.DIM)
        Thread {
            val r = testProvider(baseField.text.toString(), keyField.text.toString(), prefs.getString("model2", "") ?: "")
            runOnUiThread {
                val ok = r.startsWith("ok|")
                resultLine.text = r.substringAfter("|")
                resultLine.setTextColor(if (ok) Ui.GREEN else Ui.RED)
            }
        }.start()
    }
    actions.addView(save, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    actions.addView(test, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(8) })
    card.addView(actions, Ui.lpFull(c))
    card.addView(resultLine, Ui.lpFull(c))
    card.addView(Ui.txt(c, "التلقائي بيجرّب المزود الأول، ولو وقع بيروح للتاني لوحده.", 11.5f, Ui.FAINT))
    body.addView(card)

    // ------------------------------------------------ the backup provider
    body.addView(Ui.section(c, "المزوّد الاحتياطي"))
    val alt = Ui.card(c, 16)
    val base3 = Ui.field(c, "عنوان المزود — اختياري (Base URL)", prefs.getString("base3", "") ?: "")
    val model3 = Ui.field(c, "الموديل (Model)", prefs.getString("model3", "") ?: "")
    val key3 = Ui.field(c, "مفتاح API", prefs.getString("key3", "") ?: "", secret = true)
    alt.addView(base3, Ui.lpFull(c)); alt.addView(Ui.space(c, 8))
    alt.addView(model3, Ui.lpFull(c)); alt.addView(Ui.space(c, 8))
    alt.addView(key3, Ui.lpFull(c)); alt.addView(Ui.space(c, 10))
    alt.addView(Ui.ghost(c, "حفظ الاحتياطي") {
        prefs.edit()
            .putString("base3", base3.text.toString().trim())
            .putString("model3", model3.text.toString().trim())
            .putString("key3", key3.text.toString().trim())
            .apply()
        toast("تم")
        rebuild()
    }, Ui.lpFull(c))
    body.addView(alt, lpTop(c))
    return root
}

internal fun MainActivity.sleepRange(): String {
    fun f(m: Int): String {
        val hh = m / 60; val mm = m % 60
        val ap = if (hh < 12) "ص" else "م"
        val h12 = when { hh == 0 -> 12; hh > 12 -> hh - 12; else -> hh }
        return "%d:%02d %s".format(h12, mm, ap)
    }
    return f(prefs.getInt("sleep_from", 22 * 60)) + " – " + f(prefs.getInt("sleep_to", 7 * 60))
}

// ------------------------------------------------------------------ lock screen

internal fun MainActivity.screenLock(): View {
    val c = this
    val root = pageRoot()
    root.addView(subBar("شاشة القفل", "زي ما هي بالظبط — التحديث ده مش بيلمسها"))
    val scroll = ScrollView(c).apply { overScrollMode = View.OVER_SCROLL_NEVER }
    val body = body()
    scroll.addView(body)
    root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

    val statusCard = Ui.card(c)
    statusCard.addView(Ui.txt(c, "الحالة", 12.5f, Ui.FAINT))
    statusCard.addView(Ui.space(c, 8))
    statusCard.addView(Ui.txt(c, LockSetup.status(this), 13.5f, Ui.TEXT))
    body.addView(statusCard)

    body.addView(Ui.switchRow(c, "شاشة القفل الجديدة", "هي نفسها من غير أي تغيير", prefs.getBoolean("lock_on", false)) { on ->
        prefs.edit().putBoolean("lock_on", on).apply()
        if (on) LockSetup.startService(this) else stopService(Intent(this, LockService::class.java))
        toast(if (on) "تم، اقفل الشاشة وافتحها" else "اتقفلت")
        rebuild()
    }, lpTop(c, 12))

    body.addView(Ui.primary(c, "تفعيل وكل الأذونات") {
        prefs.edit().putBoolean("lock_on", true).apply()
        LockSetup.startService(this)
        Thread {
            val r = LockSetup.grant(this)
            runOnUiThread {
                toast(r)
                if (!android.provider.Settings.canDrawOverlays(this)) {
                    try {
                        startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            android.net.Uri.parse("package:$packageName")))
                    } catch (e: Throwable) {}
                }
                rebuild()
            }
        }.start()
    }, lpTop(c, 12))
    body.addView(Ui.ghost(c, "جرّب شاشة القفل دلوقتي") {
        startActivity(Intent(this, LockActivity::class.java))
    }, lpTop(c, 8))
    body.addView(Ui.txt(c, "الصورة وحجم الشخص ومكانه بقوا في شاشة «الصورة»، والكبسولة في شاشتها. القفل والألوان والزجاج زي v240 بالحرف.",
        11.5f, Ui.FAINT).apply { setPadding(dp(4), dp(12), dp(4), 0) }, Ui.lpFull(c))
    return root
}

// ------------------------------------------------------------------ always-on

internal fun MainActivity.screenAod(): View {
    val c = this
    val root = pageRoot()
    root.addView(subBar("الشاشة الدائمة", "الشاشة السودا اللي بتفضل شغالة وهي مقفولة · Always-On"))
    val scroll = ScrollView(c).apply { overScrollMode = View.OVER_SCROLL_NEVER }
    val body = body()
    scroll.addView(body)
    root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

    body.addView(Ui.switchRow(c, "الشاشة الدائمة مفعّلة", null, prefs.getBoolean("aod_on", true)) { on ->
        prefs.edit().putBoolean("aod_on", on).apply(); toast("تم، اقفل الشاشة وافتحها")
    })
    body.addView(Ui.switchRow(c, "الشاشة الدائمة اليدوية", "لمسة تعرضها، ولمسة تفتح القفل", prefs.getBoolean("aod_manual", true)) { on ->
        prefs.edit().putBoolean("aod_manual", on).apply(); toast("تم، اقفل الشاشة وافتحها")
    }, lpTop(c))
    body.addView(Ui.switchRow(c, "إطفاء تلقائي في الجيب", "من حساس القرب، والإضاءة بتأكد", prefs.getBoolean("aod_pocket", true)) { on ->
        prefs.edit().putBoolean("aod_pocket", on).apply()
    }, lpTop(c))
    body.addView(Ui.switchRow(c, "اعتبر الظلمة جيب", "لو حساس القرب بايظ", prefs.getBoolean("aod_dark_fallback", false)) { on ->
        prefs.edit().putBoolean("aod_dark_fallback", on).apply(); toast("تم، يشتغل مع أول قفل")
    }, lpTop(c))
    body.addView(Ui.switchRow(c, "نوم عميق للشاشة السودا", "تطفي بجد لتوفير البطارية", prefs.getBoolean("aod_deepsleep", true)) { on ->
        prefs.edit().putBoolean("aod_deepsleep", on).apply(); toast("تم، اقفل الشاشة وافتحها")
    }, lpTop(c))
    body.addView(Ui.row(c, "مدة النوم العميق", "${prefs.getInt("aod_deepsleep_min", 5)} دقائق") {
        val next = when (prefs.getInt("aod_deepsleep_min", 5)) { 1 -> 5; 5 -> 10; else -> 1 }
        prefs.edit().putInt("aod_deepsleep_min", next).apply()
        rebuild()
    }, lpTop(c))
    body.addView(Ui.switchRow(c, "تنبيه أخضر عند وصول إشعار", null, prefs.getBoolean("aod_pulse", true)) { on ->
        prefs.edit().putBoolean("aod_pulse", on).apply()
    }, lpTop(c))
    body.addView(Ui.switchRow(c, "أنميشن الشحن", null, prefs.getBoolean("charge_anim", true)) { on ->
        prefs.edit().putBoolean("charge_anim", on).apply(); toast("تم، اقفل الشاشة وافتحها")
    }, lpTop(c))

    body.addView(Ui.section(c, "مواعيد الشاشة الدائمة"))
    body.addView(Ui.slider(c, "تبدأ الساعة", 0, 23, prefs.getInt("aod_start", 7), { "$it" }) { v ->
        prefs.edit().putInt("aod_start", v).apply()
    }, lpTop(c))
    body.addView(Ui.slider(c, "تنتهي الساعة (0 = نص الليل)", 0, 23, prefs.getInt("aod_end", 0), { "$it" }) { v ->
        prefs.edit().putInt("aod_end", v).apply()
    }, lpTop(c))

    body.addView(Ui.txt(c, "الصحيان بالنقر المزدوج (فعّله من إعدادات النظام: أدوات الراحة ← الإيماءات والحركة ← إيماءات إيقاف الشاشة) أو زرار الباور. الشاشة السودا مش بتنوّر مع الرسايل، والكبسولة بتتحدث مرة في الدقيقة.",
        11.5f, Ui.FAINT).apply { setPadding(dp(4), dp(14), dp(4), 0) }, Ui.lpFull(c))
    return root
}


// ------------------------------------------------------------------ settings, one list

/** What the provider row says without opening it. */
internal fun MainActivity.providerLine(): String {
    val k = prefs.getString("key2", "") ?: ""
    val m = prefs.getString("model2", "") ?: ""
    return when {
        k.isBlank() -> "ناقص — حط المفتاح والموديل"
        m.isBlank() -> "المفتاح محفوظ · اختار موديل"
        else -> m
    }
}

/**
 * One flat list, four sections, every row showing its current value. No tabs inside
 * settings: the whole point is that he never has to ask where he is or how to get back.
 */
internal fun MainActivity.screenSettings(): View {
    val c = this
    val root = pageRoot()
    root.addView(subBar("الإعدادات", "كل حاجة من هنا، والقيمة ظاهرة على السطر"))
    val scroll = ScrollView(c).apply { overScrollMode = View.OVER_SCROLL_NEVER }
    val body = body()
    scroll.addView(body)
    root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

    body.addView(Ui.section(c, "الأساسيات"))
    body.addView(Ui.row(c, "مزوّد الخدمة", providerLine()) { go("provider") }, lpTop(c, 2))
    body.addView(Ui.row(c, "التهيئة والصلاحيات", run {
        val miss = missingEssentials().size
        if (miss == 0) "كل الأساسيات موجودة" else "ناقص $miss من الأساسيات"
    }) { go("setup") }, lpTop(c))

    body.addView(Ui.section(c, "الشاشة الرئيسية"))
    body.addView(Ui.row(c, "المذاكرة", "مدة الجلسة ${StudyTimer.duration(this)} دقيقة") { go("study") }, lpTop(c, 2))
    body.addView(Ui.row(c, "الامتحانات", run {
        val n = Exams.all(this).size
        if (n == 0) "مفيش امتحانات" else "$n امتحان"
    }) { go("exams") }, lpTop(c))
    body.addView(Ui.row(c, "الإشعارات", "الإشعارات العائمة وعدم الإزعاج") { go("notif") }, lpTop(c))
    body.addView(Ui.row(c, "التيرمنال", "أوامر شل على الجهاز · Terminal") { go("terminal") }, lpTop(c))
    body.addView(Ui.row(c, "الخلفية", "المشهد: " + (MusicState.mode.ifBlank { "—" })) { go("wallpaper") }, lpTop(c))

    body.addView(Ui.section(c, "شاشة القفل"))
    body.addView(Ui.row(c, "شاشة القفل", if (prefs.getBoolean("lock_on", false)) "مفعّلة" else "مقفولة") { go("lock") }, lpTop(c, 2))
    body.addView(Ui.row(c, "الكبسولة", "اللي بيتعرض تحت الساعة") { go("capsule") }, lpTop(c))
    body.addView(Ui.row(c, "الصورة", UserPhoto.state(this)) { go("photo") }, lpTop(c))
    body.addView(Ui.row(c, "الشاشة الدائمة", (if (prefs.getBoolean("aod_on", true)) "مفعّلة" else "مقفولة") + " · Always-On") { go("aod") }, lpTop(c))
    body.addView(Ui.row(c, "وقت النوم", sleepRange()) { go("sleep") }, lpTop(c))

    body.addView(Ui.section(c, "عن التطبيق"))
    val about = Ui.card(c, 16)
    about.addView(Ui.keyValue(c, "الإصدار", buildId()))
    about.addView(Ui.keyValue(c, "Shizuku", shizukuLine()))
    about.addView(Ui.space(c, 10))
    about.addView(Ui.ghost(c, "ربط Shizuku") { requestShizuku() }, Ui.lpFull(c))
    body.addView(about, lpTop(c, 2))
    return root
}

// ------------------------------------------------------------------ game mode

/** The name Android shows for a package, so the list reads like his phone, not like code. */
internal fun MainActivity.appLabel(pkg: String): String = try {
    val pm = packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
} catch (e: Throwable) { pkg }

internal fun MainActivity.screenGame(): View {
    val c = this
    val root = pageRoot()
    root.addView(subBar("وضع الألعاب", "شاشة لوحدها — وكل حاجة جديدة في اللعب هتنزل هنا"))
    val scroll = ScrollView(c).apply { overScrollMode = View.OVER_SCROLL_NEVER }
    val body = body()
    scroll.addView(body)
    root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

    // one look right now, so the screen never shows yesterday's answer
    GameMode.checkNow(this)
    val frontNow = GameMode.lastFront
    val frontLabel = when {
        !GameMode.hasAccess(this) -> "مش معروف — إذن الاستخدام ناقص"
        frontNow.isBlank() -> "مفيش تطبيق معروف"
        frontNow == packageName -> "التطبيق نفسه"
        else -> appLabel(frontNow)
    }
    val on = GameMode.enabled(this)

    val state = Ui.card(c, 18)
    state.addView(Ui.txt(c, "الوضع", 12.5f, Ui.FAINT))
    state.addView(Ui.space(c, 6))
    state.addView(Ui.txt(c, if (!on) "مقفول" else if (GameMode.active) "شغال دلوقتي" else "جاهز", 22f,
        if (!on) Ui.DIM else if (GameMode.active) Ui.GREEN else Ui.TEXT, true))
    state.addView(Ui.space(c, 10))
    state.addView(Ui.keyValue(c, "في المقدمة دلوقتي", frontLabel))
    state.addView(Ui.keyValue(c, "الألعاب المراقبة", "${GameMode.list(this).size}"))
    if (!GameMode.hasAccess(this)) {
        state.addView(Ui.space(c, 10))
        state.addView(Ui.ghost(c, "خد إذن الاستخدام") {
            Thread {
                var ok = false
                if (Sh.granted()) {
                    val r = Sh.exec(listOf("appops", "set", packageName, "GET_USAGE_STATS", "allow"))
                    ok = r.startsWith("exit=0")
                }
                runOnUiThread {
                    if (!ok) try { startActivity(Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)) } catch (e: Exception) {}
                    toast(if (ok) "الإذن اتاخد" else "محتاج تاخده من إعدادات النظام")
                    rebuild()
                }
            }.start()
        }, Ui.lpFull(c))
    }
    body.addView(state)

    body.addView(Ui.switchRow(c, "وضع الألعاب", "يشتغل أول ما لعبة من الليستة تفتح", on) { v ->
        GameMode.setEnabled(this, v)
        toast(if (v) "وضع الألعاب شغال" else "وضع الألعاب مقفول")
        rebuild()
    }, lpTop(c, 12))

    body.addView(Ui.section(c, "اللي بيقف وهو بيلعب"))
    val stops = Ui.card(c)
    listOf("شاشة القفل", "Always-On", "الكبسولة", "حركة الخلفية", "إشعارات التطبيق").forEach { name ->
        val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(7), 0, dp(7)) }
        row.addView(Ui.txt(c, "✓", 13f, Ui.GREEN, true))
        row.addView(Ui.txt(c, name, 14f, Ui.TEXT).apply { setPadding(dp(10), 0, 0, 0) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(Ui.txt(c, "واقف", 12.5f, Ui.DIM))
        stops.addView(row)
    }
    body.addView(stops, lpTop(c, 2))

    val act = this
    body.addView(Ui.section(c, "البابل"))
    body.addView(Ui.switchRow(c, "البابل على الشاشة", "دايرة صغيرة على جنب الشاشة وقت اللعب", Booster.bubbleOn(act)) { v ->
        Booster.setBubbleOn(act, v)
        if (v) BoosterService.start(act) else BoosterService.stop(act)
        toast(if (v) "البابل ظاهر" else "البابل اتقفل")
        rebuild()
    }, lpTop(c, 2))
    body.addView(Ui.switchRow(c, "يفتح لوحده مع اللعبة", "أول ما لعبة من الليستة تفتح", Booster.isOn(act, "auto")) { v ->
        prefs.edit().putBoolean("booster_auto", v).apply()
        toast(if (v) "هيفتح لوحده" else "مش هيفتح لوحده")
        rebuild()
    }, lpTop(c))

    body.addView(Ui.row(c, "المفاتيح اللي في البابل", Booster.bubbleIds(act).size.toString() + " مختار") {
        val ready = Booster.rows().filter { it.ready && it.kind == Booster.KIND_SWITCH }
        val labels = ready.map { it.label }.toTypedArray()
        val chosen = Booster.bubbleIds(act).toMutableList()
        val checked = ready.map { chosen.contains(it.id) }.toBooleanArray()
        AlertDialog.Builder(c).setTitle("اللي يظهر في البابل")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                val id = ready[which].id
                if (isChecked) { if (!chosen.contains(id)) chosen.add(id) } else chosen.remove(id)
                Booster.setBubbleIds(act, chosen)
            }
            .setPositiveButton("تم") { _, _ -> rebuild() }
            .show()
    }, lpTop(c, 2))

    Booster.groups().forEach { g ->
        body.addView(Ui.section(c, g))
        val card = Ui.card(c)
        Booster.rows().filter { it.group == g }.forEach { r -> card.addView(boosterRow(c, r)) }
        body.addView(card, lpTop(c, 2))
    }
    body.addView(Ui.row(c, "شغّل كل حاجة", "يفتح كل المفاتيح مرة واحدة") {
        toast(Booster.allOn(act))
        rebuild()
    }, lpTop(c, 6))
    body.addView(Ui.row(c, "طبّق اللي مختاره دلوقتي", "ينفّذ كل مفتاح مفتوح عندك") {
        toast(Booster.applyDesired(act))
        rebuild()
    }, lpTop(c))
    body.addView(Ui.row(c, "دولبي أتوموس — وضع Game", "Dolby Atmos · أول ما تفتح، اختار Game") {
        toast(Booster.openDolby(act))
    }, lpTop(c, 6))
    body.addView(Ui.row(c, "إيقاف الكل", "يرجّع كل حاجة زي ما كانت") {
        Booster.allOff(act)
        toast("كل حاجة رجعت زي ما كانت")
        rebuild()
    }, lpTop(c))

    body.addView(Ui.section(c, "الألعاب"))
    val pkgs = GameMode.list(this)
    if (pkgs.isEmpty()) body.addView(Ui.stateBox(c, "○", "مفيش ألعاب", "ضيف لعبة من تحت، وأول ما تفتح كل حاجة تقف."))
    pkgs.forEach { pkg ->
        body.addView(Ui.row(c, appLabel(pkg), pkg) {
            AlertDialog.Builder(c).setTitle("تشيل " + appLabel(pkg) + "؟")
                .setMessage("هتخرج من ليستة الألعاب، ووضع الألعاب مش هيتفعّل عليها.")
                .setPositiveButton("شيلها") { _, _ -> GameMode.remove(this, pkg); rebuild() }
                .setNegativeButton("إلغاء", null).show()
        }, lpTop(c))
    }
    body.addView(Ui.row(c, "أضف لعبة", "من التطبيقات المثبتة") {
        val pm = packageManager
        val seen = HashSet<String>()
        val apps = ArrayList<Pair<String, String>>()
        try {
            val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(i, 0).forEach { ri ->
                val p = ri.activityInfo.packageName
                if (p != packageName && seen.add(p)) apps.add(appLabel(p) to p)
            }
        } catch (e: Throwable) {}
        apps.sortBy { it.first }
        if (apps.isEmpty()) toast("مش لاقي تطبيقات")
        else {
            val labels = apps.map { it.first }.toTypedArray()
            AlertDialog.Builder(c).setTitle("ضيف لعبة")
                .setItems(labels) { _, which ->
                    GameMode.add(this, apps[which].second)
                    toast("اتضافت: " + apps[which].first)
                    rebuild()
                }.setNegativeButton("إلغاء", null).show()
        }
    }, lpTop(c))
    body.addView(Ui.space(c, 18))
    return root
}

/** One booster row: label, a short line under it, an info mark, and its control. */
internal fun MainActivity.boosterRow(c: Context, r: Booster.Row): View {
    val row = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), dp(10), dp(12), dp(10))
    }
    val texts = Ui.col(c)
    texts.addView(Ui.txt(c, r.label, 15f, if (r.ready) Ui.TEXT else Ui.DIM, true))
    val err = Booster.lastError(c, r.id)
    val sub = if (r.why != null) r.why else if (err != null) "آخر محاولة فشلت: " + err else r.hint
    if (!sub.isNullOrEmpty()) {
        texts.addView(Ui.space(c, 3))
        texts.addView(Ui.txt(c, sub, 11.5f, if (err != null && r.why == null) 0xFFFF8A8A.toInt() else Ui.DIM))
    }
    row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

    val mark = Ui.txt(c, "!", 11.5f, Ui.DIM, true).apply {
        gravity = Gravity.CENTER
        Ui.surface(this, c, 999f, Ui.A_CARD, Ui.A_STROKE)
        isClickable = true
        setOnClickListener {
            AlertDialog.Builder(c).setTitle(r.label)
                .setMessage(if (r.info.isNotEmpty()) r.info else (r.hint ?: r.label))
                .setPositiveButton("تمام", null).show()
        }
    }
    row.addView(mark, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) })

    when {
        !r.ready -> {}
        r.kind == Booster.KIND_CYCLE -> row.addView(Ui.txt(c, Booster.cycleLabel(c, r.id), 12f, Ui.GREEN, true).apply {
            setPadding(dp(8), dp(4), dp(8), dp(4))
            Ui.surface(this, c, 12f, Ui.A_CARD, Ui.A_STROKE)
            isClickable = true
            setOnClickListener { Booster.cycle(c, r.id); rebuild() }
        })
        r.kind == Booster.KIND_READ -> row.addView(Ui.txt(c, when (r.id) {
            "counter" -> Booster.readHz()
            "ping" -> if (Booster.isOn(c, "ping")) "شغال" else "مقفول"
            "gamemode_check" -> if (GameMode.active) "اللعبة في المقدمة" else "مفيش لعبة"
            else -> "—"
        }, 12f, Ui.DIM))
        r.kind == Booster.KIND_ACTION -> row.addView(Ui.txt(c, "نفّذ", 12f, Ui.TEXT, true).apply {
            setPadding(dp(12), dp(5), dp(12), dp(5))
            Ui.surface(this, c, 12f, Ui.A_CARD, Ui.A_STROKE)
            isClickable = true
            setOnClickListener {
                val res = Booster.action(c, r.id)
                if (r.id == "doctor") {
                    AlertDialog.Builder(c).setTitle("نتيجة الفحص")
                        .setMessage(res.removePrefix("ok: ").removePrefix("fail: "))
                        .setPositiveButton("تمام", null).show()
                } else toast(res)
                rebuild()
            }
        })
        else -> {
            val sw = Switch(c).apply {
                isChecked = Booster.isOn(c, r.id)
                setOnCheckedChangeListener { _, on -> toast(Booster.toggle(c, r.id, on)); rebuild() }
            }
            row.addView(sw)
        }
    }
    return row
}
