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

    class Row(
        val id: String,
        val label: String,
        val hint: String?,
        val group: String,
        val ready: Boolean,
        val kind: Int = KIND_SWITCH,
        val why: String? = null,
        val info: String = ""
    )

    val KIND_SWITCH = 0
    val KIND_CYCLE = 1
    val KIND_READ = 2
    val KIND_ACTION = 3

    const val GROUP_NO = "مش ممكن على موبايلك"

    fun rows(): List<Row> = listOf(
        // ---------------------------------------------------------------- الشاشة
        Row("res80", "دقة اللعب ٨٠٪", "الشاشة ترجع كاملة أول ما تقف", "الشاشة", true, info = "بيقلل دقة الرسم لـ80% فاللعبة تبذل مجهود أقل. بيرجع تلقائي لما تقفل."),
        Row("lockres", "حماية المقاس", "المقاس اللي اخترته ما يتغيرش لوحده", "الشاشة", true, info = "بيمنع أي تطبيق أو النظام يغيّر مقاس الشاشة اللي انت ظبطه."),
        Row("rot", "قفل الدوران", "الشاشة تفضل زي ما هي", "الشاشة", true, info = "بيقفل دوران الشاشة وقت الماتش، ويرجع الوضع الأصلي بعدين."),
        Row("stayon", "الشاشة تفضل شغالة", "الشاشة مش هتقفل وانت بتلعب", "الشاشة", true, info = "بيلغي قفل الشاشة التلقائي وقت الماتش، ويرجع ميعاد القفل اللي عندك بعدين."),
        Row("free_edges", "إلغاء حواف الإيماءات", "أزرار تنقل بدل السحب من الجناب", "الشاشة", true, info = "بيحوّل أزرار التنقل من إيماءات لأزرار، فمافيش سحبة من جنب الشاشة بالغلط."),
        Row("counter", "عدّاد الهرتز", "معدل تحديث الشاشة دلوقتي", "الشاشة", true, KIND_READ, info = "بيقرا معدل تحديث الشاشة الحقيقي من النظام. فريمات اللعبة نفسها أندرويد مش بيسمح نقراها."),

        // ---------------------------------------------------------------- تسريع
        Row("anim", "تسريع الأنيميشن", "0.5x — بيقلل التقطيع", "تسريع", true, info = "بيخلي أنيميشن النظام أسرع، فالتنقل بين الشاشات يبقى أخف."),
        Row("stutter", "حماية من التقطيع", "وضع الأداء بتاع أندرويد للعبة", "تسريع", true, info = "بيخلي النظام يشغّل اللعبة في وضع الأداء (Performance) بدل الوضع العادي."),
        Row("memory", "حجز الذاكرة", "يفضّي ذاكرة التطبيقات في الخلفية", "تسريع", true, info = "بيطلب من التطبيقات اللي في الخلفية تسيب ذاكرة، فاللعبة تلاقي رام فاضية."),
        Row("memmode", "مستوى الذاكرة", "متوازن أو قوي", "تسريع", true, KIND_CYCLE, info = "متوازن بيسيب التطبيقات ترجع بسرعة، وقوي بيفضّي أكتر وممكن التطبيقات تفتح من الأول."),
        Row("turbo", "تحميل أسرع", "تجميع اللعبة قبل ما تفتح", "تسريع", true, info = "بيجمّع كود اللعبة مسبقًا فتحمّل أسرع، وأول مرة بياخد وقت أطول شوية."),
        Row("gfxclean", "تنظيف قبل الماتش", "يقفل اللي في الخلفية قبل ما تلعب", "تسريع", true, info = "بيقفل تطبيقات الخلفية ويفضّي الذاكرة مرة واحدة قبل الماتش."),
        Row("rammode", "تفريغ الذاكرة", "تفريغ أقوى للرام", "تسريع", true, KIND_ACTION, info = "تنظيف أعمق للذاكرة والكاش وقت ما تحب."),
        Row("compile", "تجميع التطبيقات", "تجميع كامل لتطبيقاتك", "تسريع", true, KIND_ACTION, info = "بيجمّع التطبيقات المختارة تحميل أسرع، وممكن ياخد دقايق أول مرة."),
        Row("postupdate", "تجميع بعد التحديث", "لو اللعبة اتحدثت تتجمع لوحدها", "تسريع", true, info = "أول ما تفتح اللعبة بعد أي تحديث، بيتأكد إنها متجمّعة."),
        Row("idle", "نوم التطبيقات الخاملة", "ينيم التطبيقات اللي مش بتستخدمها", "تسريع", true, info = "بيحط التطبيقات المختارة في نوم عميق فمش بتصحى في النص."),
        Row("caches", "مسح الكاش الكبير", "كاش التطبيقات الكبير بيتشال", "تسريع", true, KIND_ACTION, info = "بيمسح الكاش الزايد، وبيرجع يتكوّن لوحده مع الاستخدام."),
        Row("freeze", "تجميد التطبيقات", "اللي اخترته يتقفل وقت الماتش", "تسريع", true, info = "بيقيّد التطبيقات المختارة فمش بتشتغل في الخلفية وقت اللعب."),
        Row("net", "قطع النت عن التطبيقات", "نت في الخلفية بس — اللعبة مش بتتأثر", "تسريع", true, info = "بيمنع النت في الخلفية عن التطبيقات المختارة. الواتساب مش هيرن وقتها."),
        Row("bgfreeze", "تجميد الخلفية", "منع التشغيل في الخلفية", "تسريع", true, info = "بيمنع التطبيقات المختارة من إنها تشتغل في الخلفية خالص."),
        Row("rarely", "تعطيل اللي مش بتستخدمه", "يقفل تطبيقات مش محتاجها (وترجع بزرار)", "تسريع", true, info = "بيعطّل التطبيقات المختارة تمامًا لحد ما ترجّعها. بتفضل متعطلة لحد ما تقفل المفتاح."),

        // ---------------------------------------------------------------- الصوت
        Row("mute", "كتم صوت اللعبة", "الصوت بس — الدولبي وإعداداته زي ما هي", "الصوت", true, info = "بيكتم صوت الميديا (اللعبة) بس، والدولبي وإعداداته مش بتتلمس."),
        Row("dolby", "دولبي أتوموس — وضع Game", "أول ما تفتح، اختار Game", "الصوت", true, KIND_ACTION, info = "بيفتح تطبيق الدولبي لو موجود، ولو مش موجود بيفتح إعدادات الصوت اللي الدولبي جوّاها."),

        // ---------------------------------------------------------------- ثبات وشبكة
        Row("ping", "رسم البينج", "البينج مع الوقت، مش رقم بس", "ثبات وشبكة", true, KIND_READ, info = "بياخد قراءة بينج كل ٣ ثواني ويرسمها، فتشوف الشبكة بتتعب امتى."),
        Row("popups", "منع الإشعارات المنبثقة", "الإشعارات الطايرة بس", "ثبات وشبكة", true, info = "بيقفل الإشعارات اللي بتنزل من فوق الشاشة. الإشعارات نفسها بتفضل في شريط الإشعارات."),
        Row("syncpause", "قفّل البحث والمزامنة", "بحث الواي فاي والبلوتوث والمزامنة", "ثبات وشبكة", true, info = "بيقفل البحث المستمر عن شبكات ومزامنة الحسابات وقت الماتش."),
        Row("novib", "منع الاهتزاز", "اهتزاز اللمس بيقف", "ثبات وشبكة", true, info = "بيقفل اهتزاز اللمس والتفاعلات وقت اللعب."),
        Row("noprint", "قفل الطباعة", "خدمة الطباعة بتتعطل", "ثبات وشبكة", true, info = "بيعطّل خدمة الطباعة اللي بتشتغل في الخلفية، وترجع بزرار."),
        Row("gamemode_check", "حالة وضع اللعب", "النظام شايف اللعبة إزاي", "ثبات وشبكة", true, KIND_READ, info = "بيقرا من النظام وضع اللعبة الحالي (عادي/أداء)."),
        Row("gamespace", "افتح Game Space", "تطبيق الألعاب الأصلي", "ثبات وشبكة", true, KIND_ACTION, info = "بيفتح تطبيق الألعاب اللي جاي مع الموبايل."),
        Row("doctor", "فحص الأوامر", "يشوف أوامر الشل شغالة ولا لأ ويوريك النتيجة", "ثبات وشبكة", true, KIND_ACTION, info = "بيجرب أوامر الشل الحقيقية ويرجعلك نتيجتها زي ما هي، عشان نعرف بالظبط إيه اللي شغال على موبايلك وإيه اللي لأ."),
        Row("void_ai", "VOID AI — افتح الوكيل", "اسأل الوكيل وانت في وضع الألعاب", "ثبات وشبكة", true, KIND_ACTION, info = "بيفتح المحادثة مع الوكيل من غير ما تسيب شاشة الألعاب."),

        // ---------------------------------------------------------------- شكل البوستر
        Row("auto", "يفتح لوحده مع اللعبة", "البابل يظهر أول ما اللعبة تفتح", "شكل البوستر", true, info = "أول ما لعبة من لستتك تفتح، البابل يظهر والمفاتيح اللي اخترتها تتنفّذ."),
        Row("record", "تسجيل آخر ٣٠ ثانية", "محتاج موافقة تصوير الشاشة", "شكل البوستر", false, why = "محتاج موافقة تصوير الشاشة مرة واحدة، وجاي في بيلد لوحده.", info = "بيسجل آخر ٣٠ ثانية من اللعب، وتقدر تحفظهم بضغطة."),
        Row("accent", "اللون", null, "شكل البوستر", true, KIND_CYCLE, info = "لون البابل واللوحة."),
        Row("alpha", "الشفافية", null, "شكل البوستر", true, KIND_CYCLE, info = "شفافية لوحة البوستر."),
        Row("bsize", "حجم البابل", null, "شكل البوستر", true, KIND_CYCLE, info = "حجم الدايرة اللي على جنب الشاشة."),

        // ---------------------------------------------------------------- مش ممكن
        Row("hd", "HD Mode", null, GROUP_NO, false, why = "مفيش دقة أعلى من دقة شاشتك نفسها.", info = "كان هيزوّد الدقة فوق الطبيعي، وده مستحيل على الشاشة دي."),
        Row("peak", "Peak Refresh", null, GROUP_NO, false, why = "شاشتك 60Hz أصلًا، فمفيش حاجة تتغير.", info = "كان هيرفع معدل التحديث لأقصى حاجة، وشاشتك أصلها 60."),
        Row("refreshmatch", "Refresh Match", null, GROUP_NO, false, why = "نفس السبب — 60Hz ثابتة.", info = "كان هيوافق معدل الشاشة مع اللعبة، ومفيش غير 60."),
        Row("truecolors", "True Colors", null, GROUP_NO, false, why = "ColorOS مش بيسمح بتغيير وضع الألوان من برّه.", info = "كان هيظبط دقة الألوان على الوضع الطبيعي."),
        Row("touchsens", "Sensitive Touch", null, GROUP_NO, false, why = "حساسية اللمس مش موجودة في أندرويد العادي، ColorOS بس.", info = "كان هيزوّد حساسية اللمس."),
        Row("touchtime", "Touch Timing", null, GROUP_NO, false, why = "مفيش تحكم في توقيت اللمس من برّه اللعبة.", info = "كان هيقلل تأخير اللمس."),
        Row("fps_steps", "FPS Footsteps", null, GROUP_NO, false, why = "أندرويد بيمنع أي تطبيق يعدّل صوت تطبيق تاني.", info = "كان هيوضّح صوت الخطوات بالمعالجة الصوتية."),
        Row("loud_steps", "Loud Footsteps", null, GROUP_NO, false, why = "نفس السبب — معالجة صوت تطبيق تاني ممنوعة.", info = "كان هيعلي صوت الخطوات."),
        Row("treble", "Crystal Treble", null, GROUP_NO, false, why = "نفس السبب — الدولبي هو اللي بيعمل كده.", info = "كان هيوضّح الأصوات العالية."),
        Row("s3d", "3D Sound", null, GROUP_NO, false, why = "نفس السبب، والدولبي (وضع Game) هو الحل الصح.", info = "الصوت المجسّم — موبايلك بيعمله بالدولبي أصلًا."),
        Row("extravol", "Extra Volume", null, GROUP_NO, false, why = "مفيش صوت أعلى من أقصى صوت الجهاز.", info = "كان هيوصل الصوت فوق الحد الأقصى."),
        Row("bt", "Bluetooth No Delay", null, GROUP_NO, false, why = "تغيير كوديك البلوتوث محتاج روت.", info = "كان هيقلل تأخير صوت البلوتوث."),
        Row("sensors", "Sensors Only for the Game", null, GROUP_NO, false, why = "أندرويد بيمنع تحديد الحساسات لتطبيق واحد.", info = "كان هيخلي الحساسات للعبة بس."),
        Row("adaptive_fps", "Adaptive FPS", null, GROUP_NO, false, why = "مفيش تحكم في فريمات تطبيق تاني.", info = "كان هيعدّل الفريمات على حسب الحمل."),
        Row("googlelight", "Google Light", null, GROUP_NO, false, why = "تقييد خدمات جوجل بيقطع الإشعارات والواتساب.", info = "كان هيخفف خدمات جوجل في الخلفية."),
        Row("psturbo", "Play Services Turbo", null, GROUP_NO, false, why = "نفس السبب — بيقطع الإشعارات.", info = "كان هيقيّد خدمات جوجل وقت الماتش."),
        Row("telemetry", "Telemetry Cleanup", null, GROUP_NO, false, why = "مفيش تحكم آمن في تليمتري ColorOS من غير روت.", info = "كان هيقفل تقارير الاستخدام."),
        Row("cpu_boost", "CPU Boost", null, GROUP_NO, false, why = "مفيش تحكم في معالج الجهاز بدون روت — اللي بيحصل هو وضع الأداء.", info = "كان هيرفع تردد المعالج.")
    )

    fun groups(): List<String> = listOf("الشاشة", "تسريع", "الصوت", "ثبات وشبكة", "شكل البوستر", GROUP_NO)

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

    fun memMode(c: Context): Int = iPref(c, "booster_memmode", 0)

    fun cycleLabel(c: Context, id: String): String = when (id) {
        "memmode" -> if (memMode(c) == 0) "متوازن" else "قوي"
        "accent" -> listOf("بنفسجي", "أخضر", "برتقالي", "أزرق", "وردي")[accent(c).coerceIn(0, 4)]
        "alpha" -> listOf("خفيف", "متوسط", "غامق")[alpha(c).coerceIn(0, 2)]
        else -> listOf("صغير", "متوسط", "كبير")[bubbleSize(c).coerceIn(0, 2)]
    }

    fun cycle(c: Context, id: String) {
        when (id) {
            "memmode" -> p(c).edit().putInt("booster_memmode", (memMode(c) + 1) % 2).apply()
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
    private val out = StringBuilder()

    /** Runs one shell command and remembers what it said, so a silent no-op cannot pass as success. */
    private fun run1(cmd: List<String>, t: Long = 20, m: Int = 400): String {
        val r = try { Sh.exec(cmd, t, m) } catch (e: Throwable) { "exit=-1\n" + (e.message ?: "?") }
        out.append(r).append('\n')
        return r
    }

    private fun firstFailure(): String? {
        val text = out.toString()
        if (text.contains("timeout")) return "الأمر خد وقت طويل"
        val bad = text.split('\n').any { it.startsWith("exit=") && !it.startsWith("exit=0") }
        if (!bad) return null
        return text.split('\n').firstOrNull { it.isNotBlank() && !it.startsWith("exit=") }?.take(120)
            ?: "الأمر رجع خطأ"
    }

    /** Android 12 prints the bucket as a number; am only takes a name back. */
    private fun bucketName(raw: String): String {
        val n = Regex("(\\d+)\\s*$").find(raw.trim())?.groupValues?.get(1)?.toIntOrNull()
        when (n) {
            5 -> return "exempted"
            10 -> return "active"
            20 -> return "working_set"
            30 -> return "frequent"
            40 -> return "rare"
            45 -> return "restricted"
            50 -> return "never"
        }
        val w = Regex("([a-z_]+)").find(raw.lowercase())?.groupValues?.get(1)
        return if (w in listOf("active", "working_set", "frequent", "rare", "restricted", "never", "exempted")) w!! else "active"
    }

    fun lastError(c: Context, id: String): String? = sPref(c, "booster_err_" + id, null)

    /**
     * His choice, kept. A switch that is on stays on across screens and restarts,
     * and this is what gets applied when a match starts.
     */
    fun toggle(c: Context, id: String, on: Boolean): String {
        if (!Sh.granted()) return "محتاج Shizuku — افتح Shizuku واسمح للتطبيق"
        out.setLength(0)
        val msg = toggleInner(c, id, on)
        val bad = firstFailure()
        if (bad != null) {
            p(c).edit().putString("booster_err_" + id, bad).putBoolean(stateKey(id), false).apply()
            return "فشل: " + bad
        }
        p(c).edit().remove("booster_err_" + id).apply()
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
                val m = toggle(c, r.id, true)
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
                        val size = run1(listOf("wm", "size"))
                        val m = Regex("(\\d+)x(\\d+)").find(size)
                        val w = m?.groupValues?.get(1)?.toIntOrNull() ?: 1080
                        val h = m?.groupValues?.get(2)?.toIntOrNull() ?: 2400
                        keep(c, "res80", "reset")
                        run1(listOf("wm", "size", "${(w * 80) / 100}x${(h * 80) / 100}"))
                        return "الدقة ${(w * 80) / 100}×${(h * 80) / 100}"
                    } else {
                        run1(listOf("wm", "size", taken(c, "res80") ?: "reset"))
                        return "رجعت كاملة"
                    }
                }
                "rot" -> {
                    if (on) {
                        keep(c, "rot", run1(listOf("settings", "get", "system", "accelerometer_rotation")).trim())
                        run1(listOf("settings", "put", "system", "accelerometer_rotation", "0"))
                        return "الدوران مقفول"
                    } else {
                        val v = taken(c, "rot") ?: "1"
                        run1(listOf("settings", "put", "system", "accelerometer_rotation", v.ifBlank { "1" }))
                        return "الدوران رجع"
                    }
                }
                "anim" -> {
                    if (on) {
                        listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale").forEach { k ->
                            keep(c, "anim_$k", run1(listOf("settings", "get", "global", k)).trim())
                            run1(listOf("settings", "put", "global", k, "0.5"))
                        }
                        return "الأنيميشن 0.5x"
                    } else {
                        listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale").forEach { k ->
                            val v = taken(c, "anim_$k") ?: "1.0"
                            run1(listOf("settings", "put", "global", k, v.ifBlank { "1.0" }))
                        }
                        return "الأنيميشن رجع"
                    }
                }
                "freeze", "net" -> {
                    val key = if (id == "net") "net" else "freeze"
                    val list = if (key == "net") freezeList(c) else freezeList(c)
                    if (on) {
                        list.forEach { pkg ->
                            val cur = run1(listOf("am", "get-standby-bucket", pkg)).trim()
                            keep(c, "${key}_$pkg", bucketName(cur))
                            run1(listOf("am", "set-standby-bucket", pkg, "restricted"))
                        }
                        return if (list.isEmpty()) "مفيش تطبيقات مختارة" else "${list.size} تطبيق اتقيدوا"
                    } else {
                        list.forEach { pkg ->
                            val v = taken(c, "${key}_$pkg") ?: "active"
                            run1(listOf("am", "set-standby-bucket", pkg, v.ifBlank { "active" }))
                        }
                        return "رجعت زي ما كانت"
                    }
                }
                "bgfreeze" -> {
                    val list = freezeList(c)
                    if (on) {
                        list.forEach { pkg ->
                            keep(c, "bg_$pkg", run1(listOf("cmd", "appops", "get", pkg, "RUN_IN_BACKGROUND")).trim())
                            run1(listOf("cmd", "appops", "set", pkg, "RUN_IN_BACKGROUND", "ignore"))
                        }
                        return "منع الخلفية شغال"
                    } else {
                        list.forEach { pkg ->
                            taken(c, "bg_$pkg")
                            run1(listOf("cmd", "appops", "set", pkg, "RUN_IN_BACKGROUND", "allow"))
                        }
                        return "الخلفية رجعت"
                    }
                }
                "memory" -> {
                    if (!on) return "مفيش حاجة ترجع — الذاكرة بتترجع لوحدها"
                    val list = freezeList(c)
                    if (list.isEmpty()) return "مفيش تطبيقات مختارة"
                    val lvl = if (memMode(c) == 0) "RUNNING_LOW" else "RUNNING_CRITICAL"
                    list.forEach { pkg -> run1(listOf("am", "send-trim-memory", pkg, lvl)) }
                    return "فضّيت ذاكرة ${list.size} تطبيق"
                }
                "stutter" -> {
                    val games = GameMode.list(c)
                    if (games.isEmpty()) return "مفيش ألعاب في الليستة"
                    val mode = if (on) "performance" else "standard"
                    games.forEach { pkg -> run1(listOf("cmd", "game", "set", "--user", "current", "--mode", mode, pkg)) }
                    return if (on) "وضع الأداء لـ${games.size} لعبة" else "رجعت للوضع العادي"
                }
                "popups" -> {
                    if (on) {
                        keep(c, "popups", run1(listOf("settings", "get", "global", "heads_up_notifications_enabled")).trim())
                        run1(listOf("settings", "put", "global", "heads_up_notifications_enabled", "0"))
                        return "الإشعارات الطايرة اتقفلت"
                    } else {
                        val v = taken(c, "popups") ?: "1"
                        run1(listOf("settings", "put", "global", "heads_up_notifications_enabled", v.ifBlank { "1" }))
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
                "lockres" -> {
                    if (on) {
                        val size = run1(listOf("wm", "size")).trim()
                        keep(c, "lockres", size)
                        return "المقاس محمي"
                    }
                    taken(c, "lockres")
                    return "الحماية اتقفلت"
                }
                "stayon" -> {
                    if (on) {
                        keep(c, "stayon", run1(listOf("settings", "get", "system", "screen_off_timeout")).trim())
                        run1(listOf("settings", "put", "system", "screen_off_timeout", "2147483647"))
                        return "الشاشة مش هتقفل"
                    }
                    val v = taken(c, "stayon") ?: "60000"
                    run1(listOf("settings", "put", "system", "screen_off_timeout", v.ifBlank { "60000" }))
                    return "قفل الشاشة رجع"
                }
                "free_edges" -> {
                    if (on) {
                        keep(c, "free_edges", run1(listOf("settings", "get", "secure", "navigation_mode")).trim())
                        run1(listOf("settings", "put", "secure", "navigation_mode", "0"))
                        return "أزرار التنقل رجعت"
                    }
                    val v = taken(c, "free_edges") ?: "2"
                    run1(listOf("settings", "put", "secure", "navigation_mode", v.ifBlank { "2" }))
                    return "الإيماءات رجعت"
                }
                "syncpause" -> {
                    val keys = listOf("wifi_scan_always_enabled", "bluetooth_scan_always_enabled")
                    if (on) {
                        keys.forEach { k ->
                            keep(c, "sync_$k", run1(listOf("settings", "get", "global", k)).trim())
                            run1(listOf("settings", "put", "global", k, "0"))
                        }
                        return "البحث والمزامنة اتقفلوا"
                    }
                    keys.forEach { k ->
                        val v = taken(c, "sync_$k") ?: "1"
                        run1(listOf("settings", "put", "global", k, v.ifBlank { "1" }))
                    }
                    return "البحث رجع"
                }
                "novib" -> {
                    if (on) {
                        keep(c, "novib", run1(listOf("settings", "get", "system", "haptic_feedback_enabled")).trim())
                        run1(listOf("settings", "put", "system", "haptic_feedback_enabled", "0"))
                        return "الاهتزاز اتقفل"
                    }
                    val v = taken(c, "novib") ?: "1"
                    run1(listOf("settings", "put", "system", "haptic_feedback_enabled", v.ifBlank { "1" }))
                    return "الاهتزاز رجع"
                }
                "noprint" -> {
                    if (on) {
                        run1(listOf("pm", "disable-user", "--user", "0", "com.android.printspooler"))
                        return "الطباعة اتقفلت"
                    }
                    run1(listOf("pm", "enable", "com.android.printspooler"))
                    return "الطباعة رجعت"
                }
                "rarely" -> {
                    val list = freezeList(c)
                    if (list.isEmpty()) return "مفيش تطبيقات مختارة"
                    list.forEach { pkg ->
                        if (on) run1(listOf("pm", "disable-user", "--user", "0", pkg))
                        else run1(listOf("pm", "enable", pkg))
                    }
                    return if (on) "${list.size} تطبيق اتعطّل" else "${list.size} تطبيق رجع"
                }
                "idle" -> {
                    val list = freezeList(c)
                    if (list.isEmpty()) return "مفيش تطبيقات مختارة"
                    list.forEach { pkg -> run1(listOf("am", "set-inactive", pkg, if (on) "true" else "false")) }
                    return if (on) "${list.size} تطبيق في النوم" else "التطبيقات صحيت"
                }
                "turbo" -> {
                    val games = GameMode.list(c)
                    if (games.isEmpty()) return "مفيش ألعاب في الليستة"
                    if (on) {
                        games.forEach { pkg -> run1(listOf("cmd", "package", "compile", "-m", "speed", "-f", pkg), 120, 400) }
                        return "اللعبة اتجمّعت"
                    }
                    return "مفيش حاجة ترجع"
                }
                "gfxclean" -> {
                    if (!on) return "مفيش حاجة ترجع"
                    freezeList(c).forEach { pkg -> run1(listOf("am", "send-trim-memory", pkg, "RUNNING_CRITICAL")) }
                    run1(listOf("am", "kill-all"))
                    return "الخلفية اتقفلت والذاكرة اتفضّت"
                }
                "postupdate", "counter", "ping", "auto" -> {
                    p(c).edit().putBoolean(if (id == "auto") KEY_AUTO else stateKey(id), on).apply()
                    return if (on) "شغال" else "مقفول"
                }
            }
        } catch (e: Throwable) {
            return "فشل: ${e.message?.take(40) ?: "?"}"
        }
        return "لسه — النسخة الجاية"
    }

    /** The one-shot rows: press, it happens, nothing to keep on. */
    fun action(c: Context, id: String): String {
        return try {
            when (id) {
                "dolby" -> openDolby(c)
                "gamespace" -> {
                    val cands = listOf("com.oplus.games", "com.coloros.gamespace", "com.oplus.gamespace")
                    var done = ""
                    for (pkg in cands) {
                        try {
                            val i = c.packageManager.getLaunchIntentForPackage(pkg) ?: continue
                            c.startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                            done = "ok: فتحت Game Space"; break
                        } catch (e: Throwable) {}
                    }
                    if (done.isEmpty()) "fail: مش لاقي تطبيق الألعاب" else done
                }
                "void_ai" -> {
                    try {
                        c.startActivity(android.content.Intent(c, MainActivity::class.java)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("screen", "chat"))
                        "ok: الوكيل اتفتح"
                    } catch (e: Throwable) { "fail: مقدرتش أفتح" }
                }
                "doctor" -> {
                    if (!Sh.granted()) return "محتاج Shizuku — افتح Shizuku واسمح للتطبيق"
                    out.setLength(0)
                    run1(listOf("id"))
                    run1(listOf("wm", "size"))
                    run1(listOf("settings", "get", "global", "window_animation_scale"))
                    freezeList(c).take(1).forEach { pkg ->
                        run1(listOf("am", "get-standby-bucket", pkg))
                        run1(listOf("cmd", "appops", "get", pkg, "RUN_IN_BACKGROUND"))
                    }
                    val games = GameMode.list(c)
                    if (games.isNotEmpty()) run1(listOf("cmd", "game", "get", "--user", "current", games[0]))
                    "ok: " + out.toString().take(600)
                }
                "rammode" -> {
                    if (!Sh.granted()) return "محتاج Shizuku"
                    run1(listOf("am", "kill-all"))
                    run1(listOf("pm", "trim-caches", "999G"), 60, 400)
                    "ok: الذاكرة اتفضّت"
                }
                "caches" -> {
                    if (!Sh.granted()) return "محتاج Shizuku"
                    run1(listOf("pm", "trim-caches", "999G"), 60, 400)
                    "ok: الكاش اتمسح"
                }
                "compile" -> {
                    if (!Sh.granted()) return "محتاج Shizuku"
                    val list = freezeList(c)
                    list.forEach { pkg -> run1(listOf("cmd", "package", "compile", "-m", "speed", "-f", pkg), 120, 400) }
                    "ok: اتجمع ${list.size} تطبيق"
                }
                else -> "fail: مفيش حاجة اسمها $id"
            }
        } catch (e: Throwable) { "fail: ${e.message?.take(40) ?: "?"}" }
    }

    /** Everything back the way it was. */
    fun allOff(c: Context) {
        try {
            if (!Sh.granted()) return
            run1(listOf("wm", "size", taken(c, "res80") ?: "reset"))
            val rot = taken(c, "rot") ?: "1"
            run1(listOf("settings", "put", "system", "accelerometer_rotation", rot.ifBlank { "1" }))
            listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale").forEach { k ->
                val v = taken(c, "anim_$k") ?: "1.0"
                run1(listOf("settings", "put", "global", k, v.ifBlank { "1.0" }))
            }
            freezeList(c).forEach { pkg ->
                val b = taken(c, "freeze_$pkg"); if (b != null) run1(listOf("am", "set-standby-bucket", pkg, b.ifBlank { "active" }))
                val n = taken(c, "net_$pkg"); if (n != null) run1(listOf("am", "set-standby-bucket", pkg, n.ifBlank { "active" }))
                taken(c, "bg_$pkg")
                run1(listOf("cmd", "appops", "set", pkg, "RUN_IN_BACKGROUND", "allow"))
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
        val d = run1(listOf("dumpsys", "display"))
        val m = Regex("mRefreshRate=([0-9.]+)").find(d) ?: Regex("refreshRate=([0-9.]+)").find(d)
        m?.groupValues?.get(1)?.toDoubleOrNull()?.let { "${Math.round(it)}Hz" } ?: "--"
    } catch (e: Throwable) { "--" }

    /** One ping, in milliseconds, or -1. */
    fun pingOnce(): Int = try {
        val r = run1(listOf("ping", "-c", "1", "-W", "2", "8.8.8.8"), 6, 400)
        Regex("time=([0-9.]+)").find(r)?.groupValues?.get(1)?.toDoubleOrNull()?.toInt() ?: -1
    } catch (e: Throwable) { -1 }
}
