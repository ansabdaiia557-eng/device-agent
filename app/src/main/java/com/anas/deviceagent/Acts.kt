package com.anas.deviceagent

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * The app, as something the agent can drive.
 *
 * He says "افتح الإعدادات" or "اقفل حركة الخلفية" in his own words; the model turns
 * that into one of the actions here, and these functions do the same thing the
 * buttons do. Nothing is reimplemented: the screens are the app's own screens, and
 * the values are the app's own preferences.
 */
object Acts {
    const val OPEN = "com.anas.deviceagent.OPEN"

    /** The names he actually says, per screen. */
    private val SCREENS: List<Pair<String, List<String>>> = listOf(
        "chat" to listOf("الشات", "المحادثة", "المحادثه", "الوكيل", "الرئيسية", "الرئيسيه"),
        "settings" to listOf("الإعدادات", "الاعدادات", "ضبط"),
        "provider" to listOf("المزود", "مزود", "المفتاح", "الموديل"),
        "terminal" to listOf("التيرمنال", "تيرمنال", "الطرفية", "الاوامر", "الأوامر", "الشل"),
        "wallpaper" to listOf("الخلفية", "الخلفيه", "الخلفيات", "الوالبر"),
        "photo" to listOf("الصورة", "الصوره", "صورتي"),
        "exams" to listOf("الامتحانات", "امتحانات", "الامتحان"),
        "study" to listOf("المذاكرة", "المذاكره", "مذاكرة"),
        "sleep" to listOf("النوم", "وقت النوم"),
        "notif" to listOf("الاشعارات", "الإشعارات", "اشعارات"),
        "capsule" to listOf("الكبسولة", "الكبسوله"),
        "aod" to listOf("الشاشة الدائمة", "الشاشه الدائمه", "always on", "aod"),
        "lock" to listOf("شاشة القفل", "القفل"),
        "game" to listOf("وضع الالعاب", "الالعاب", "الألعاب", "ببجي", "اللعبة"),
        "setup" to listOf("التهيئة", "الصلاحيات")
    )

    fun keyFor(name: String): String? {
        val n = name.trim().lowercase()
        if (n.isEmpty()) return null
        SCREENS.forEach { (k, names) ->
            if (names.any { it.lowercase() == n } || names.any { n.contains(it.lowercase()) }) return k
        }
        return null
    }

    /**
     * Opens one of the app's own screens. If the app is already up, the running
     * activity takes it; if it is closed, it is started on that screen.
     */
    fun open(ctx: Context, name: String): String {
        val k = keyFor(name)
            ?: return "fail: مفيش شاشة اسمها \"$name\". المتاح: chat, settings, provider, terminal, wallpaper, photo, exams, study, sleep, notif, capsule, aod, lock, game, setup"
        var handled = false
        try {
            ctx.sendOrderedBroadcast(
                Intent(OPEN).setPackage(ctx.packageName).putExtra("screen", k), null,
                object : BroadcastReceiver() {
                    override fun onReceive(c: Context?, r: Intent?) { handled = resultCode == 1 }
                }, null, 0, null, null)
        } catch (e: Throwable) {}
        if (!handled) {
            try {
                ctx.startActivity(Intent(ctx, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("screen", k))
                return "ok: فتحت $k (التطبيق كان مقفول)"
            } catch (e: Throwable) { return "fail: مقدرتش أفتح التطبيق" }
        }
        return "ok: فتحت $k"
    }

    /**
     * One switch or value, the same one the screen writes. Free-form values are
     * allowed inside each bound; anything outside is refused instead of guessed.
     */
    fun set(ctx: Context, key: String, value: String): String {
        val p = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val v = value.trim()
        fun bool(): Boolean? = when (v.lowercase()) {
            "true", "on", "1", "شغل", "شغال", "افتح", "فعّل", "فعل", "yes" -> true
            "false", "off", "0", "اقفل", "قفل", "قفّل", "اطفي", "اطفئ", "no" -> false
            else -> null
        }
        fun int(lo: Int, hi: Int): Int? = v.toIntOrNull()?.coerceIn(lo, hi)
        // The booster: one switch at a time, plus all-off.
        if (key == "booster") return bool()?.let {
            if (it) BoosterService.start(ctx) else BoosterService.stop(ctx)
            "ok: البوستر ${if (it) "شغال" else "مقفول"}"
        } ?: "fail: قيمة غير مفهومة"
        if (key == "booster_all_off") { Booster.allOff(ctx); return "ok: كل حاجة رجعت زي ما كانت" }
        if (key.startsWith("booster_")) {
            val id = key.removePrefix("booster_")
            val row = Booster.rows().firstOrNull { it.id == id }
                ?: return "fail: مفيش مفتاح اسمه \"$id\""
            if (!row.ready) return "fail: \"$id\" لسه مش متبني"
            val on = bool() ?: !Booster.isOn(ctx, id)
            return "ok: " + Booster.toggle(ctx, id, on)
        }
        return when (key) {
            "wp_motion" -> bool()?.let { Motion.set(ctx, it); "ok: حركة الخلفية ${if (it) "شغالة" else "مقفولة"}" } ?: "fail: قيمة غير مفهومة"
            "game_mode" -> bool()?.let { GameMode.setEnabled(ctx, it); "ok: وضع الألعاب ${if (it) "شغال" else "مقفول"}" } ?: "fail: قيمة غير مفهومة"
            "aod_on" -> bool()?.let { p.edit().putBoolean("aod_on", it).apply(); "ok: Always-On ${if (it) "مفعّلة" else "مقفولة"} · اقفل الشاشة وافتحها" } ?: "fail: قيمة غير مفهومة"
            "lock_on" -> bool()?.let {
                p.edit().putBoolean("lock_on", it).apply()
                if (it) LockSetup.startService(ctx) else ctx.stopService(Intent(ctx, LockService::class.java))
                "ok: شاشة القفل ${if (it) "مفعّلة" else "مقفولة"}"
            } ?: "fail: قيمة غير مفهومة"
            "wp_lock_notifs" -> bool()?.let { p.edit().putBoolean("wp_lock_notifs", it).apply(); "ok: إشعارات القفل ${if (it) "شغالة" else "مقفولة"} · اقفل الشاشة وافتحها" } ?: "fail: قيمة غير مفهومة"
            "wp_black_idle" -> bool()?.let { p.edit().putBoolean("wp_black_idle", it).apply(); "ok: الخلفية السودا وقت الفراغ ${if (it) "شغالة" else "مقفولة"}" } ?: "fail: قيمة غير مفهومة"
            "wp_skip" -> bool()?.let { p.edit().putBoolean("wp_skip", it).apply(); "ok: أزرار التالي والسابق ${if (it) "ظاهرة" else "متشالة"}" } ?: "fail: قيمة غير مفهومة"
            "wp_fly" -> bool()?.let { p.edit().putBoolean("wp_fly", it).apply(); "ok: حروف العنوان ${if (it) "بتطير" else "واقفة"}" } ?: "fail: قيمة غير مفهومة"
            "sleep_on" -> bool()?.let { p.edit().putBoolean("sleep_on", it).apply(); "ok: وضع النوم ${if (it) "مفعّل" else "مقفول"}" } ?: "fail: قيمة غير مفهومة"
            "study_lock" -> bool()?.let { StudyTimer.setOnLock(ctx, it); "ok: المؤقت على القفل ${if (it) "ظاهر" else "متشال"}" } ?: "fail: قيمة غير مفهومة"
            "study_aod" -> bool()?.let { StudyTimer.setOnAod(ctx, it); "ok: المؤقت على الشاشة الدائمة ${if (it) "ظاهر" else "متشال"}" } ?: "fail: قيمة غير مفهومة"
            "study_dur" -> int(1, 240)?.let { p.edit().putInt("study_dur", it).apply(); "ok: مدة المذاكرة $it دقيقة" } ?: "fail: محتاج رقم من 1 لـ 240"
            "sleep_from" -> int(0, 1439)?.let { p.edit().putInt("sleep_from", it).apply(); "ok: بداية النوم ${clock(it)}" } ?: "fail: محتاج دقايق من 0 لـ 1439"
            "sleep_to" -> int(0, 1439)?.let { p.edit().putInt("sleep_to", it).apply(); "ok: نهاية النوم ${clock(it)}" } ?: "fail: محتاج دقايق من 0 لـ 1439"
            "base2" -> if (v.isBlank()) "fail: فاضي" else { p.edit().putString("base2", v).apply(); "ok: عنوان المزود اتظبط" }
            "model2" -> if (v.isBlank()) "fail: فاضي" else { p.edit().putString("model2", v).apply(); "ok: الموديل بقى $v" }
            "key2" -> if (v.isBlank()) "fail: فاضي" else { p.edit().putString("key2", v).apply(); "ok: المفتاح اتسجل" }
            else -> "fail: مش عارف الإعداد \"$key\". المتاح: booster, booster_all_off, booster_<id>, wp_motion, game_mode, aod_on, lock_on, wp_lock_notifs, wp_black_idle, wp_skip, wp_fly, sleep_on, sleep_from, sleep_to, study_dur, study_lock, study_aod, base2, model2, key2"
        }
    }

    private fun clock(min: Int): String {
        val h = min / 60; val m = min % 60
        return "%02d:%02d".format(h, m)
    }

    /** What the app looks like right now, so relative requests ("كبره شوية") have a base. */
    fun state(ctx: Context): String {
        val p = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val model = p.getString("model2", "") ?: ""
        val st = StudyTimer.session(ctx)
        return listOf(
            "screen=${if (MainActivity.alive) "open" else "closed"}",
            "provider=" + (if ((p.getString("key2", "") ?: "").isBlank()) "no key" else "ok") + (if (model.isBlank()) "" else " model=$model"),
            "wallpaper_scene=" + p.getString("wp_scene", "image"),
            "motion=" + (if (Motion.on(ctx)) "on" else "off"),
            "lock=" + (if (p.getBoolean("lock_on", false)) "on" else "off"),
            "aod=" + (if (p.getBoolean("aod_on", true)) "on" else "off"),
            "capsule_lock=" + (if (StudyTimer.onLock(ctx)) "on" else "off"),
            "capsule_aod=" + (if (StudyTimer.onAod(ctx)) "on" else "off"),
            "study_min=" + StudyTimer.duration(ctx),
            "study_running=" + (if (st != null && st.running) "yes ${st.minutesLeft()}m left" else "no"),
            "sleep=" + (if (p.getBoolean("sleep_on", false)) "on " else "off ") + clock(p.getInt("sleep_from", 22 * 60)) + "-" + clock(p.getInt("sleep_to", 7 * 60)),
            "booster=" + (if (BoosterService.running) "running" else "off") + " auto=" + (if (Booster.isOn(ctx, "auto")) "on" else "off"),
            "game_mode=" + (if (GameMode.enabled(ctx)) "on" else "off") + " games=" + GameMode.list(ctx).size + (if (GameMode.active) " ACTIVE" else ""),
            "exams=" + Exams.all(ctx).size
        ).joinToString(" · ")
    }
}
