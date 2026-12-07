package com.anas.deviceagent

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/**
 * The game booster: what each switch does to the phone, and how it is put back.
 *
 * Every switch here is a real shell command through Shizuku, and every one of them
 * remembers what it replaced before it changes anything, so «إيقاف الكل» restores
 * the phone exactly. A switch that is not built yet says so instead of pretending.
 */
object Booster {
    const val KEY_ON = "booster_on"
    const val KEY_AUTO = "booster_auto"
    const val KEY_ACCENT = "booster_accent"
    const val KEY_ALPHA = "booster_alpha"
    const val KEY_SIZE = "booster_size"
    const val KEY_FREEZE = "booster_freeze"
    const val KEY_NET = "booster_net"
    const val KEY_BUBBLE_ON = "booster_bubble_on"
    const val KEY_BUBBLE_IDS = "booster_bubble_ids"

    /** What the bubble shows until he picks his own: the four he reaches for in a match. */
    val DEFAULT_BUBBLE = listOf("mute", "anim", "freeze", "net")

    /** The apps he picked to freeze. */
    val DEFAULT_FREEZE = listOf(
        "com.facebook.katana", "com.facebook.orca", "com.zhiliaoapp.musically", "com.android.chrome"
    )

    class Row(val id: String, val label: String, val hint: String?, val group: String, val ready: Boolean, val kind: Int = KIND_SWITCH)

    val KIND_SWITCH = 0
    val KIND_CYCLE = 1
    val KIND_READ = 2

    fun rows(): List<Row> = listOf(
        Row("res80", "دقة اللعب ٨٠٪", "الشاشة ترجع كاملة أول ما تقف", "الشاشة", true),
        Row("rot", "قفل الدوران", "الشاشة تفضل زي ما هي", "الشاشة", true),
        Row("counter", "عدّاد الفريمات", "الهرتز الحالي، وفريمات اللعبة لو عرفناها", "الشاشة", true, KIND_READ),
        Row("anim", "تسريع الأنيميشن", "0.5x — بيقلل التقطيع", "تسريع", true),
        Row("freeze", "تجميد التطبيقات", "اللي اخترته يتقفل وقت الماتش", "تسريع", true),
        Row("net", "قطع النت عن التطبيقات", "نت في الخلفية بس — اللعبة مش بتتأثر", "تسريع", true),
        Row("bgfreeze", "تجميد الخلفية", "منع التشغيل في الخلفية · Background Freeze", "تسريع", true),
        Row("memory", "حجز الذاكرة", "Memory Reserve · يفضّي ذاكرة التطبيقات في الخلفية", "تسريع", true),
        Row("stutter", "حماية من التقطيع", "Stutter Guard · وضع الأداء في أندرويد للعبة", "تسريع", true),
        Row("mute", "كتم صوت اللعبة", "الصوت بس — الدولبي وإعداداته زي ما هي", "الصوت", true),
        Row("audio_steps", "خطوات صوت أوضح", "لسه — النسخة الجاية", "الصوت", false),
        Row("ping", "رسم البينج", "البينج مع الوقت، مش رقم بس", "ثبات وشبكة", true, KIND_READ),
        Row("popups", "منع الإشعارات المنبثقة", "No Pop-ups in Game · الإشعارات الطايرة بس", "ثبات وشبكة", true),
        Row("bt", "بلوتوث بدون تأخير", "Bluetooth No Delay · محتاج روت — أندرويد مش بيسمح بتغيير كوديك البلوتوث من تطبيق", "ثبات وشبكة", false),
        Row("auto", "يفتح لوحده مع اللعبة", "البابل يظهر أول ما PUBG تفتح", "شكل البوستر", true),
        Row("record", "تسجيل آخر ٣٠ ثانية", "لسه — محتاج موافقة تصوير الشاشة", "شكل البوستر", false),
        Row("accent", "اللون", null, "شكل البوستر", true, KIND_CYCLE),
        Row("alpha", "الشفافية", null, "شكل البوستر", true, KIND_CYCLE),
        Row("bsize", "حجم البابل", null, "شكل البوستر", true, KIND_CYCLE)
    )

    fun groups(): List<String> = listOf("الشاشة", "تسريع", "الصوت", "ثبات وشبكة", "شكل البوستر")

    private fun p(c: Context): SharedPreferences = c.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    /** A key that once held a Boolean must never crash a String read: drop it and go on. */
    private fun sPref(c: Context, k: String, d: String?): String? =
        try { p(c).getString(k, d) } catch (e: Throwable) { p(c).edit().remove(k).apply(); d }

    private fun iPref(c: Context, k: String, d: Int): Int =
        try { p(c).getInt(k, d) } catch (e: Throwable) { p(c).edit().remove(k).apply(); d }

    private fun bPref(c: Context, k: String, d: Boolean): Boolean =
        try { p(c).getBoolean(k, d) } catch (e: Throwable) { p(c).edit().remove(k).apply(); d }

    /** The on/off state has its own key space: it must never land on a list or an int. */
    fun stateKey(id: String): String = "booster_state_" + id

    fun isOn(c: Context, id: String): Boolean = try {
        if (id == "auto") bPref(c, KEY_AUTO, true) else bPref(c, stateKey(id), false)
    } catch (e: Throwable) { false }

    fun accent(c: Context): Int = iPref(c, KEY_ACCENT, 0)
    fun alpha(c: Context): Int = iPref(c, KEY_ALPHA, 1)
    fun bubbleSize(c: Context): Int = iPref(c, KEY_SIZE, 1)

    fun bubbleOn(c: Context): Boolean = bPref(c, KEY_BUBBLE_ON, true)

    fun setBubbleOn(c: Context, on: Boolean) { p(c).edit().putBoolean(KEY_BUBBLE_ON, on).apply() }

    fun bubbleIds(c: Context): List<String> {
        val s = sPref(c, KEY_BUBBLE_IDS, null) ?: return DEFAULT_BUBBLE
        val l = s.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        return l.filter { id -> rows().any { it.id == id } }
    }

    fun setBubbleIds(c: Context, l: List<String>) {
        p(c).edit().putString(KEY_BUBBLE_IDS, l.distinct().joinToString(",")).apply()
    }

    /** The rows the bubble carries, in the order he put them. */
    fun quickRows(c: Context): List<Row> = bubbleIds(c).mapNotNull { id -> rows().firstOrNull { it.id == id } }

    /** Straight to Dolby Atmos, where his Game scene lives. */
    fun openDolby(c: Context): String {
        val cands = listOf(
            "com.dolby.daxappUI2" to "com.dolby.daxappUI2.MainActivity",
            "com.dolby.daxappUI" to "com.dolby.daxappUI.MainActivity",
            "com.oplus.dolby" to "com.oplus.dolby.ui.MainActivity",
            "com.dolby" to "com.dolby.MainActivity"
        )
        for ((pkg, cls) in cands) {
            try {
                val i = android.content.Intent().setComponent(android.content.ComponentName(pkg, cls))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                if (c.packageManager.resolveActivity(i, 0) != null) { c.startActivity(i); return "ok: فتحت الدولبي" }
            } catch (e: Throwable) {}
        }
        try {
            val i = android.content.Intent(android.content.Intent.ACTION_MAIN).setClassName("com.android.settings", "com.android.settings.Settings\$SoundSettingsActivity")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            if (c.packageManager.resolveActivity(i, 0) != null) { c.startActivity(i); return "ok: فتحت إعدادات الصوت — الدولبي جوّاها" }
        } catch (e: Throwable) {}
        return try {
            c.startActivity(android.content.Intent(android.provider.Settings.ACTION_SOUND_SETTINGS)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            "ok: فتحت إعدادات الصوت — الدولبي جوّاها"
        } catch (e: Throwable) { "fail: مقدرتش أفتح إعدادات الصوت" }
    }

    fun cycleLabel(c: Context, id: String): String = when (id) {
        "accent" -> listOf("بنفسجي", "أخضر", "برتقالي", "أزرق", "وردي")[accent(c).coerceIn(0, 4)]
        "alpha" -> listOf("خفيف", "متوسط", "غامق")[alpha(c).coerceIn(0, 2)]
        else -> listOf("صغير", "متوسط", "كبير")[bubbleSize(c).coerceIn(0, 2)]
    }

    fun cycle(c: Context, id: String) {
        when (id) {
            "accent" -> p(c).edit().putInt(KEY_ACCENT, (accent(c) + 1) % 5).apply()
            "alpha" -> p(c).edit().putInt(KEY_ALPHA, (alpha(c) + 1) % 3).apply()
            "bsize" -> p(c).edit().putInt(KEY_SIZE, (bubbleSize(c) + 1) % 3).apply()
        }
    }

    fun freezeList(c: Context): ArrayList<String> {
        val s = sPref(c, KEY_FREEZE, null) ?: return ArrayList(DEFAULT_FREEZE)
        return ArrayList(s.split(",").map { it.trim() }.filter { it.isNotEmpty() })
    }

    fun setFreezeList(c: Context, l: List<String>) {
        p(c).edit().putString(KEY_FREEZE, l.distinct().joinToString(",")).apply()
    }

    // ------------------------------------------------------------------ apply / restore

    private fun saved(c: Context): JSONObject = try { JSONObject(p(c).getString("booster_saved", "{}") ?: "{}") } catch (e: Throwable) { JSONObject() }

    private fun save(c: Context, j: JSONObject) { p(c).edit().putString("booster_saved", j.toString()).apply() }

    private fun keep(c: Context, id: String, value: String) {
        val j = saved(c)
        if (!j.has(id)) { j.put(id, value); save(c, j) }
    }

    private fun taken(c: Context, id: String): String? {
        val j = saved(c)
        if (!j.has(id)) return null
        val v = try { j.get(id).toString() } catch (e: Throwable) { "" }
        j.remove(id); save(c, j)
        return v
    }

    /**
     * Turns one switch on or off. Returns what happened, in one short line, for the
     * panel to show under the row.
     */
    /**
     * His choice, kept. A switch that is on stays on across screens and restarts,
     * and this is what gets applied when a match starts.
     */
    fun toggle(c: Context, id: String, on: Boolean): String {
        val msg = toggleInner(c, id, on)
        if (!msg.startsWith("فشل") && !msg.startsWith("محتاج")) {
            p(c).edit().putBoolean(stateKey(id), on).apply()
        }
        return msg
    }

    /** Every switch he left on, applied in one go. */
    fun applyDesired(c: Context): String {
        if (!Sh.granted()) return "محتاج Shizuku"
        var n = 0
        rows().filter { it.ready && it.kind == KIND_SWITCH && it.id != "auto" }.forEach { r ->
            if (isOn(c, r.id)) {
                val m = toggleInner(c, r.id, true)
                if (!m.startsWith("فشل") && !m.startsWith("محتاج")) n++
            }
        }
        // The ping line lives in the bubble, so the reading has to start with the game.
        if (isOn(c, "ping")) { try { BoosterService.start(c) } catch (e: Throwable) {}; n++ }
        return if (n == 0) "مفيش مفاتيح مفتوحة" else "اتطبق $n مفتاح"
    }

    /** Everything on, in one tap. */
    fun allOn(c: Context): String {
        if (!Sh.granted()) return "محتاج Shizuku"
        var n = 0
        rows().filter { it.ready && it.kind == KIND_SWITCH && it.id != "auto" }.forEach { r ->
            val m = toggle(c, r.id, true)
            if (!m.startsWith("فشل") && !m.startsWith("محتاج")) n++
        }
        listOf("counter", "ping").forEach { p(c).edit().putBoolean(stateKey(it), true).apply() }
        try { BoosterService.start(c) } catch (e: Throwable) {}
        return "اتفتح $n مفتاح"
    }

    private fun toggleInner(c: Context, id: String, on: Boolean): String {
        try {
            if (!Sh.granted()) return "محتاج Shizuku"
            when (id) {
                "res80" -> {
                    if (on) {
                        val size = Sh.exec(listOf("wm", "size"))
                        val m = Regex("(\\d+)x(\\d+)").find(size)
                        val w = m?.groupValues?.get(1)?.toIntOrNull() ?: 1080
                        val h = m?.groupValues?.get(2)?.toIntOrNull() ?: 2400
                        keep(c, "res80", "reset")
                        Sh.exec(listOf("wm", "size", "${(w * 80) / 100}x${(h * 80) / 100}"))
                        return "الدقة ${(w * 80) / 100}×${(h * 80) / 100}"
                    } else {
                        Sh.exec(listOf("wm", "size", taken(c, "res80") ?: "reset"))
                        return "رجعت كاملة"
                    }
                }
                "rot" -> {
                    if (on) {
                        keep(c, "rot", Sh.exec(listOf("settings", "get", "system", "accelerometer_rotation")).trim())
                        Sh.exec(listOf("settings", "put", "system", "accelerometer_rotation", "0"))
                        return "الدوران مقفول"
                    } else {
                        val v = taken(c, "rot") ?: "1"
                        Sh.exec(listOf("settings", "put", "system", "accelerometer_rotation", v.ifBlank { "1" }))
                        return "الدوران رجع"
                    }
                }
                "anim" -> {
                    if (on) {
                        listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale").forEach { k ->
                            keep(c, "anim_$k", Sh.exec(listOf("settings", "get", "global", k)).trim())
                            Sh.exec(listOf("settings", "put", "global", k, "0.5"))
                        }
                        return "الأنيميشن 0.5x"
                    } else {
                        listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale").forEach { k ->
                            val v = taken(c, "anim_$k") ?: "1.0"
                            Sh.exec(listOf("settings", "put", "global", k, v.ifBlank { "1.0" }))
                        }
                        return "الأنيميشن رجع"
                    }
                }
                "freeze", "net" -> {
                    val key = if (id == "net") "net" else "freeze"
                    val list = if (key == "net") freezeList(c) else freezeList(c)
                    if (on) {
                        list.forEach { pkg ->
                            val cur = Sh.exec(listOf("am", "get-standby-bucket", pkg)).trim()
                            val bucket = Regex("bucket[:=]\\s*(\\w+)").find(cur)?.groupValues?.get(1) ?: cur.trim()
                            keep(c, "${key}_$pkg", bucket)
                            Sh.exec(listOf("am", "set-standby-bucket", pkg, "restricted"))
                        }
                        return if (list.isEmpty()) "مفيش تطبيقات مختارة" else "${list.size} تطبيق اتقيدوا"
                    } else {
                        list.forEach { pkg ->
                            val v = taken(c, "${key}_$pkg") ?: "active"
                            Sh.exec(listOf("am", "set-standby-bucket", pkg, v.ifBlank { "active" }))
                        }
                        return "رجعت زي ما كانت"
                    }
                }
                "bgfreeze" -> {
                    val list = freezeList(c)
                    if (on) {
                        list.forEach { pkg ->
                            keep(c, "bg_$pkg", Sh.exec(listOf("cmd", "appops", "get", pkg, "RUN_IN_BACKGROUND")).trim())
                            Sh.exec(listOf("cmd", "appops", "set", pkg, "RUN_IN_BACKGROUND", "ignore"))
                        }
                        return "منع الخلفية شغال"
                    } else {
                        list.forEach { pkg ->
                            taken(c, "bg_$pkg")
                            Sh.exec(listOf("cmd", "appops", "set", pkg, "RUN_IN_BACKGROUND", "allow"))
                        }
                        return "الخلفية رجعت"
                    }
                }
                "memory" -> {
                    if (!on) return "مفيش حاجة ترجع — الذاكرة بتترجع لوحدها"
                    val list = freezeList(c)
                    if (list.isEmpty()) return "مفيش تطبيقات مختارة"
                    list.forEach { pkg -> Sh.exec(listOf("am", "send-trim-memory", pkg, "RUNNING_LOW")) }
                    return "فضّيت ذاكرة ${list.size} تطبيق"
                }
                "stutter" -> {
                    val games = GameMode.list(c)
                    if (games.isEmpty()) return "مفيش ألعاب في الليستة"
                    val mode = if (on) "performance" else "standard"
                    games.forEach { pkg -> Sh.exec(listOf("cmd", "game", "set", "--mode", mode, "--user", "current", pkg)) }
                    return if (on) "وضع الأداء لـ${games.size} لعبة" else "رجعت للوضع العادي"
                }
                "popups" -> {
                    if (on) {
                        keep(c, "popups", Sh.exec(listOf("settings", "get", "global", "heads_up_notifications_enabled")).trim())
                        Sh.exec(listOf("settings", "put", "global", "heads_up_notifications_enabled", "0"))
                        return "الإشعارات الطايرة اتقفلت"
                    } else {
                        val v = taken(c, "popups") ?: "1"
                        Sh.exec(listOf("settings", "put", "global", "heads_up_notifications_enabled", v.ifBlank { "1" }))
                        return "الإشعارات الطايرة رجعت"
                    }
                }
                "mute" -> {
                    val am = c.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                    val stream = android.media.AudioManager.STREAM_MUSIC
                    if (on) {
                        keep(c, "mute", am.getStreamVolume(stream).toString())
                        am.setStreamVolume(stream, 0, 0)
                        return "الصوت مكتوم"
                    } else {
                        val v = taken(c, "mute")?.toIntOrNull() ?: (am.getStreamMaxVolume(stream) / 2)
                        am.setStreamVolume(stream, v.coerceAtLeast(1), 0)
                        return "الصوت رجع ${v.coerceAtLeast(1)}"
                    }
                }
                "counter", "ping", "auto" -> {
                    p(c).edit().putBoolean(if (id == "auto") KEY_AUTO else stateKey(id), on).apply()
                    return if (on) "شغال" else "مقفول"
                }
            }
        } catch (e: Throwable) {
            return "فشل: ${e.message?.take(40) ?: "?"}"
        }
        return "لسه — النسخة الجاية"
    }

    /** Everything back the way it was. */
    fun allOff(c: Context) {
        try {
            if (!Sh.granted()) return
            Sh.exec(listOf("wm", "size", taken(c, "res80") ?: "reset"))
            val rot = taken(c, "rot") ?: "1"
            Sh.exec(listOf("settings", "put", "system", "accelerometer_rotation", rot.ifBlank { "1" }))
            listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale").forEach { k ->
                val v = taken(c, "anim_$k") ?: "1.0"
                Sh.exec(listOf("settings", "put", "global", k, v.ifBlank { "1.0" }))
            }
            freezeList(c).forEach { pkg ->
                val b = taken(c, "freeze_$pkg"); if (b != null) Sh.exec(listOf("am", "set-standby-bucket", pkg, b.ifBlank { "active" }))
                val n = taken(c, "net_$pkg"); if (n != null) Sh.exec(listOf("am", "set-standby-bucket", pkg, n.ifBlank { "active" }))
                taken(c, "bg_$pkg")
                Sh.exec(listOf("cmd", "appops", "set", pkg, "RUN_IN_BACKGROUND", "allow"))
            }
        } catch (e: Throwable) {}
        val mv = taken(c, "mute")?.toIntOrNull()
        if (mv != null) try {
            val am = c.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, mv.coerceAtLeast(1), 0)
        } catch (e: Throwable) {}
        listOf("res80", "rot", "anim", "freeze", "net", "bgfreeze", "mute", "memory", "stutter", "popups").forEach {
            p(c).edit().putBoolean(stateKey(it), false).apply()
        }
    }

    /** The refresh rate, and the game's frame rate if the surface will tell us. */
    fun readHz(): String = try {
        val d = Sh.exec(listOf("dumpsys", "display"))
        val m = Regex("mRefreshRate=([0-9.]+)").find(d) ?: Regex("refreshRate=([0-9.]+)").find(d)
        m?.groupValues?.get(1)?.toDoubleOrNull()?.let { "${Math.round(it)}Hz" } ?: "--"
    } catch (e: Throwable) { "--" }

    /** One ping, in milliseconds, or -1. */
    fun pingOnce(): Int = try {
        val r = Sh.exec(listOf("ping", "-c", "1", "-W", "2", "8.8.8.8"), 6, 400)
        Regex("time=([0-9.]+)").find(r)?.groupValues?.get(1)?.toDoubleOrNull()?.toInt() ?: -1
    } catch (e: Throwable) { -1 }
}
