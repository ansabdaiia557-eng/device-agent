package com.anas.deviceagent

import android.content.Context
import org.json.JSONObject
import java.util.Calendar
import java.util.LinkedHashMap

/**
 * The app's own settings, writable by the agent with free-form values instead of
 * the presets the screens offer. Everything here writes the same prefs those
 * screens write, and every action reads its value back before it reports success,
 * so a card in the conversation never claims something that did not land.
 */
object AppSettings {

    private const val P = "prefs"

    /** Every key this surface may touch. A snapshot of them is what undo restores. */
    private val KEYS = listOf(
        "study_dur", "study_end", "study_sess_dur", "study_paused", "study_remain",
        "study_cleared", "study_lock", "study_aod", "study_alert",
        "exams_list", "exams_seeded",
        "sleep_on", "sleep_from", "sleep_to",
        "aod_on", "aod_manual", "aod_pocket", "aod_dark_fallback", "aod_deepsleep",
        "aod_deepsleep_min", "aod_pulse", "aod_start", "aod_end", "charge_anim",
        "wp_scene", "wp_fly", "wp_black_idle", "wp_skip", "wp_lock_notifs"
    )

    val ACTIONS = setOf("study", "exam", "sleep", "aod", "notifications", "get_state")

    private fun pr(c: Context) = c.getSharedPreferences(P, Context.MODE_PRIVATE)

    fun snapshot(c: Context): Map<String, Any?> {
        val all = pr(c).all
        val m = LinkedHashMap<String, Any?>()
        for (k in KEYS) m[k] = all[k]
        return m
    }

    fun restore(c: Context, snap: Map<String, Any?>) {
        val e = pr(c).edit()
        for ((k, v) in snap) when (v) {
            null -> e.remove(k)
            is Boolean -> e.putBoolean(k, v)
            is Int -> e.putInt(k, v)
            is Long -> e.putLong(k, v)
            is Float -> e.putFloat(k, v)
            is String -> e.putString(k, v)
        }
        e.apply()
        StudyTimer.ensureArmed(c)
    }

    /** Runs one settings action and returns a short Arabic line for the conversation. */
    fun execute(c: Context, action: String, j: JSONObject): String = when (action) {
        "study" -> study(c, j)
        "exam" -> exam(c, j)
        "sleep" -> sleep(c, j)
        "aod" -> aod(c, j)
        "notifications" -> notifications(c, j)
        "get_state" -> state(c)
        else -> "error: action غير معروف"
    }

    // --------------------------------------------------------------- study

    private fun study(c: Context, j: JSONObject): String {
        val op = j.optString("op", "state").trim().lowercase()
        val minutes = j.optInt("minutes", 0)
        if (minutes != 0 && minutes !in 1..240) return "error: minutes must be 1..240"
        return when (op) {
            "set" -> {
                val m = if (minutes > 0) minutes else StudyTimer.duration(c)
                StudyTimer.setDuration(c, m)
                val back = StudyTimer.duration(c)
                if (back != m) "error: المدة مكتبتش، لسه $back" else "ok: مدة المذاكرة بقت $back دقيقة"
            }
            "start" -> {
                val m = if (minutes > 0) minutes else StudyTimer.duration(c)
                if (m !in 1..240) return "error: minutes must be 1..240"
                StudyTimer.start(c, m)
                val s = StudyTimer.session(c)
                if (s == null || !s.running || s.minutes != m) "error: الجلسة مبدأتش"
                else "ok: بدأت جلسة مذاكرة ${s.minutes} دقيقة"
            }
            "pause" -> {
                val s = StudyTimer.session(c)
                if (s == null || !s.running) "error: مفيش جلسة شغالة"
                else {
                    StudyTimer.pause(c)
                    val now = StudyTimer.session(c)
                    if (now == null || !now.paused) "error: الجلسة م اتوقفتش"
                    else "ok: الجلسة اتوقفت مؤقتًا وباقي ${now.clock()}"
                }
            }
            "resume" -> {
                val s = StudyTimer.session(c)
                if (s == null || !s.paused) "error: مفيش جلسة موقوفة"
                else {
                    StudyTimer.resume(c)
                    val now = StudyTimer.session(c)
                    if (now == null || !now.running) "error: الجلسة م رجعتش"
                    else "ok: الجلسة رجعت تكمل، باقي ${now.clock()}"
                }
            }
            "clear" -> {
                StudyTimer.cancel(c)
                if (StudyTimer.session(c) != null) "error: الجلسة لسه موجودة" else "ok: اتشالت جلسة المذاكرة"
            }
            "state" -> "ok: " + studyLine(c)
            else -> "error: op must be set, start, pause, resume, clear or state"
        }
    }

    private fun studyLine(c: Context): String {
        val s = StudyTimer.session(c)
        val dur = StudyTimer.duration(c)
        return when {
            s == null -> "المدة $dur دقيقة · مفيش جلسة"
            s.running -> "المدة ${s.minutes} دقيقة · جلسة شغالة باقي ${s.clock()}"
            s.paused -> "المدة ${s.minutes} دقيقة · جلسة موقوفة باقي ${s.clock()}"
            else -> "المدة ${s.minutes} دقيقة · جلسة خلصت"
        }
    }

    // ---------------------------------------------------------------- exams

    private fun exam(c: Context, j: JSONObject): String {
        val op = j.optString("op", "list").trim().lowercase()
        return when (op) {
            "add" -> addExam(c, j)
            "add_all", "addall", "add_many", "addmany", "many" -> addExams(c, j)
            "delete" -> deleteExam(c, j)
            "update" -> updateExam(c, j)
            "roll" -> rollExams(c)
            "list" -> "ok: " + listExams(c)
            else -> "error: op must be add, add_all, delete, update, roll or list"
        }
    }

    /**
     * Writes through Exams, then reads the entry back from the same store the list
     * and the capsule read. A date that has already passed is moved to the coming
     * occurrence, because "6 يناير" always means the next 6 January.
     */
    private fun addExam(c: Context, j: JSONObject): String {
        val name = j.optString("name").trim().ifBlank { "امتحان" }
        val raw = j.optString("date").trim()
        var d = parseDate(raw) ?: return "error: مش فاهم التاريخ \"$raw\"، ابعته زي 2027-01-06 أو 6 يناير أو 6/1"
        var note = ""
        if (pastDate(d[0], d[1], d[2])) {
            val y = nextYearFor(d[1], d[2])
            d = intArrayOf(y, d[1], d[2])
            note = " · التاريخ ده كان فات فحطيته ${d[2]}/${d[1]}/${d[0]}"
        }
        Exams.add(c, name, d[0], d[1], d[2])
        val all = Exams.all(c)
        val back = all.firstOrNull { it.name == name && it.year == d[0] && it.month == d[1] && it.day == d[2] }
            ?: return "error: الكتبة مكتبتش، الامتحان مش موجود في الليستة بعد الإضافة"
        return "ok: اتضاف امتحان ${back.name} ${back.day}/${back.month}/${back.year} · عندك ${all.size} امتحان" + note
    }

    /**
     * His whole exam list in one message: "ضيف امتحاناتي: 31/12 فقه ورياضة بحتة، 2/1 حديث وصرف، 9/1 نحو وتوحد".
     * Every date starts a new exam and the words after it are that exam's name, so nothing is dropped.
     * Each one is written and then read back from the same store the list and the capsule read. The
     * reply names every exam that went in and names anything it could not read.
     */
    private fun addExams(c: Context, j: JSONObject): String {
        val items = ArrayList<Pair<String, String>>()      // name, date text
        val arr = j.optJSONArray("exams")
        if (arr != null) for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i)
            if (o != null) items.add(o.optString("name") to o.optString("date"))
            else items.addAll(splitPairs(arr.optString(i)))
        }
        if (items.isEmpty()) {
            val text = j.optString("text").ifBlank { j.optString("list").ifBlank { j.optString("message") } }
            items.addAll(splitPairs(text))
        }
        if (items.isEmpty()) return "error: مفيش ولا امتحان في الرسالة دي، ابعته زي: 31/12 فقه، 2/1 حديث"

        val added = ArrayList<String>()
        val there = ArrayList<String>()
        val bad = ArrayList<String>()
        for ((name0, dateText) in items) {
            var d = parseDate(dateText)
            if (d == null) { bad.add((name0 + " " + dateText).trim()); continue }
            val note = if (pastDate(d[0], d[1], d[2])) {
                val y = nextYearFor(d[1], d[2]); d = intArrayOf(y, d[1], d[2]); true
            } else false
            val nm = name0.trim().ifBlank { "امتحان" }
            val already = Exams.all(c).any { it.name == nm && it.year == d[0] && it.month == d[1] && it.day == d[2] }
            if (already) { there.add("$nm ${d[2]}/${d[1]}/${d[0]}"); continue }
            Exams.add(c, nm, d[0], d[1], d[2])
            val ok = Exams.all(c).any { it.name == nm && it.year == d[0] && it.month == d[1] && it.day == d[2] }
            if (ok) added.add("$nm ${d[2]}/${d[1]}/${d[0]}" + (if (note) " (التاريخ كان فات فبقى ${d[0]})" else ""))
            else bad.add("$nm ${d[2]}/${d[1]}/${d[0]}")
        }
        if (added.isEmpty() && there.isEmpty()) return "error: مقدرتش أضيف ولا امتحان من الرسالة دي: " + bad.joinToString(" · ")
        val sb = StringBuilder("ok: اتضاف ").append(added.size).append(" امتحان")
        if (added.isNotEmpty()) sb.append(": ").append(added.mapIndexed { i, e -> "${i + 1}) $e" }.joinToString(" · "))
        if (there.isNotEmpty()) sb.append(if (added.isEmpty()) "" else " · ").append("كانوا موجودين: ").append(there.mapIndexed { i, e -> "${i + 1}) $e" }.joinToString(" · "))
        if (bad.isNotEmpty()) sb.append(" · مش فاهم دول: ").append(bad.joinToString(" · "))
        sb.append(" · عندك ").append(Exams.all(c).size).append(" امتحان")
        return sb.toString()
    }

    /** Every date in the text starts a pair; the words between one date and the next are its name. */
    private fun splitPairs(text: String): List<Pair<String, String>> {
        val t = ascii(text)
        val ms = DATE_RE.findAll(t).toList()
        if (ms.isEmpty()) return emptyList()
        val out = ArrayList<Pair<String, String>>()
        for ((k, m) in ms.withIndex()) {
            val from = m.range.last + 1
            val to = if (k + 1 < ms.size) ms[k + 1].range.first else t.length
            var name = t.substring(from.coerceIn(0, t.length), to.coerceIn(0, t.length))
            name = name.replace(Regex("[،,;:.\\-–—\\n\\t\\(\\)]+"), " ")
            name = name.replace(Regex("^و\\s+"), "").replace(Regex("\\s+و$"), "").trim()
            out.add(name to m.value.trim())
        }
        return out
    }

    /** ISO, day/month(/year), or a day with an Arabic or English month name. */
    private val DATE_RE: Regex by lazy {
        val months = MONTHS.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }
        Regex("(\\d{4}-\\d{1,2}-\\d{1,2})|(\\d{1,2}\\s*/\\s*\\d{1,2}(?:\\s*/\\s*\\d{2,4})?)|(\\d{1,2}\\s*(?:$months))", RegexOption.IGNORE_CASE)
    }

    /** Re-dates one exam, by index or by name. */
    private fun updateExam(c: Context, j: JSONObject): String {
        val list = Exams.all(c)
        if (list.isEmpty()) return "error: مفيش امتحانات مضافة"
        val idx = j.optInt("index", 0)
        val byName = j.optString("name").trim()
        val i = when {
            idx in 1..list.size -> idx - 1
            byName.isNotEmpty() -> list.indexOfFirst { it.name.contains(byName) }
            else -> -1
        }
        if (i < 0 || i >= list.size) return "error: مش لاقي الامتحان ده، استخدم index من 1 لـ ${list.size}"
        var d = parseDate(j.optString("date")) ?: return "error: تاريخ غير مفهوم"
        if (pastDate(d[0], d[1], d[2])) {
            val y = nextYearFor(d[1], d[2])
            d = intArrayOf(y, d[1], d[2])
        }
        val old = list[i]
        Exams.remove(c, i)
        Exams.add(c, old.name, d[0], d[1], d[2])
        val back = Exams.all(c).firstOrNull { it.name == old.name && it.year == d[0] && it.month == d[1] && it.day == d[2] }
            ?: return "error: التعديل متمش"
        return "ok: ${old.name} بقى ${back.day}/${back.month}/${back.year} (كان ${old.day}/${old.month}/${old.year})"
    }

    /** Moves every exam whose date has passed to the coming occurrence of that day. */
    private fun rollExams(c: Context): String {
        val list = Exams.all(c)
        if (list.isEmpty()) return "error: مفيش امتحانات مضافة"
        val fixed = ArrayList<Exam>()
        val moved = ArrayList<String>()
        for (e in list) {
            if (pastDate(e.year, e.month, e.day)) {
                val y = nextYearFor(e.month, e.day)
                fixed.add(Exam(e.name, y, e.month, e.day))
                moved.add("${e.name} ${e.day}/${e.month} → $y")
            } else fixed.add(e)
        }
        if (moved.isEmpty()) return "ok: كل الامتحانات في المستقبل، مفيش حاجة اتحركت"
        Exams.setAll(c, fixed)
        val back = Exams.all(c)
        val still = back.count { pastDate(it.year, it.month, it.day) }
        if (still > 0) return "error: في $still امتحان لسه تاريخه فات"
        return "ok: اتحرك " + moved.joinToString(" · ") + " · عندك ${back.size} امتحان"
    }

    private fun deleteExam(c: Context, j: JSONObject): String {
        val list = Exams.all(c)
        if (list.isEmpty()) return "error: مفيش امتحانات مضافة"
        val idx = j.optInt("index", 0)
        val byName = j.optString("name").trim()
        val i = when {
            idx in 1..list.size -> idx - 1
            byName.isNotEmpty() -> list.indexOfFirst { it.name.contains(byName) }
            else -> -1
        }
        if (i < 0 || i >= list.size) return "error: مش لاقي الامتحان ده، استخدم index من 1 لـ ${list.size}"
        val e = list[i]
        Exams.remove(c, i)
        val after = Exams.all(c)
        if (after.any { it.name == e.name && it.year == e.year && it.month == e.month && it.day == e.day }) {
            return "error: الحذف متمش"
        }
        return "ok: اتشال امتحان ${e.name} (${e.day}/${e.month}/${e.year}) · فاضل ${after.size}"
    }

    private fun listExams(c: Context): String {
        val list = Exams.all(c)
        if (list.isEmpty()) return "مفيش امتحانات مضافة"
        val parts = list.mapIndexed { i, e -> "${i + 1}) ${e.name} ${e.day}/${e.month}/${e.year}" }
        val nxt = Exams.next(c)
        val tail = if (nxt == null) "" else " · القادم ${nxt.name} ${nxt.big()}"
        return "${list.size} امتحان: " + parts.joinToString(" · ") + tail
    }

    // ---------------------------------------------------------------- sleep

    private fun sleep(c: Context, j: JSONObject): String {
        val p = pr(c)
        val e = p.edit()
        val m = ArrayList<String>()
        val from = j.optString("from").trim()
        val to = j.optString("to").trim()
        val fv = if (from.isEmpty()) -1 else (parseTime(from) ?: return "error: from must be HH:MM (24h)")
        val tv = if (to.isEmpty()) -1 else (parseTime(to) ?: return "error: to must be HH:MM (24h)")
        if (j.has("on")) {
            val on = j.optBoolean("on")
            e.putBoolean("sleep_on", on)
            m.add(if (on) "وضع النوم اتفتح" else "وضع النوم اتقفل")
        }
        if (fv >= 0) { e.putInt("sleep_from", fv); m.add("من ${fmt(fv)}") }
        if (tv >= 0) { e.putInt("sleep_to", tv); m.add("لـ ${fmt(tv)}") }
        if (m.isEmpty()) return "error: مفيش أي قيمة في الأمر. استخدم on و from و to"
        e.apply()
        // read back
        if (j.has("on") && p.getBoolean("sleep_on", false) != j.optBoolean("on")) return "error: وضع النوم مكتبش"
        if (fv >= 0 && p.getInt("sleep_from", -1) != fv) return "error: وقت البداية مكتبش"
        if (tv >= 0 && p.getInt("sleep_to", -1) != tv) return "error: وقت النهاية مكتبش"
        return "ok: " + m.joinToString(" · ") + " · اقفل الشاشة وافتحها عشان تظهر"
    }

    // ------------------------------------------------------------ always-on

    private fun aod(c: Context, j: JSONObject): String {
        val p = pr(c)
        val e = p.edit()
        val m = ArrayList<String>()
        val bools = listOf(
            "on" to "Always-On", "manual" to "الوضع اليدوي", "pocket" to "إطفاء في الجيب",
            "dark_fallback" to "اعتبار الظلمة جيب", "deepsleep" to "النوم العميق",
            "pulse" to "التنبيه الأخضر", "charge_anim" to "أنميشن الشحن"
        )
        val keys = listOf("aod_on", "aod_manual", "aod_pocket", "aod_dark_fallback", "aod_deepsleep", "aod_pulse", "charge_anim")
        for ((i, pair) in bools.withIndex()) {
            if (!j.has(pair.first)) continue
            val on = j.optBoolean(pair.first)
            e.putBoolean(keys[i], on)
            m.add(pair.second + (if (on) " اتفتح" else " اتقفل"))
        }
        if (j.has("deepsleep_min")) {
            val v = j.optInt("deepsleep_min", 5)
            if (v !in 1..60) return "error: deepsleep_min must be 1..60"
            e.putInt("aod_deepsleep_min", v); m.add("النوم العميق بعد $v دقيقة")
        }
        if (j.has("from_hour")) {
            val v = j.optInt("from_hour", 7)
            if (v !in 0..23) return "error: from_hour must be 0..23"
            e.putInt("aod_start", v); m.add("Always-On تبدأ $v:00")
        }
        if (j.has("to_hour")) {
            val v = j.optInt("to_hour", 0)
            if (v !in 0..23) return "error: to_hour must be 0..23"
            e.putInt("aod_end", v); m.add("وتنتهي $v:00")
        }
        if (m.isEmpty()) return "error: مفيش أي إعداد في الأمر. استخدم on/manual/pocket/dark_fallback/deepsleep/deepsleep_min/pulse/charge_anim/from_hour/to_hour"
        e.apply()
        for ((i, pair) in bools.withIndex()) {
            if (j.has(pair.first) && p.getBoolean(keys[i], !j.optBoolean(pair.first)) != j.optBoolean(pair.first)) {
                return "error: ${pair.second} مكتبش"
            }
        }
        if (j.has("deepsleep_min") && p.getInt("aod_deepsleep_min", -1) != j.optInt("deepsleep_min", 5)) return "error: مدة النوم العميق مكتبتش"
        if (j.has("from_hour") && p.getInt("aod_start", -1) != j.optInt("from_hour", 7)) return "error: ساعة البداية مكتبتش"
        if (j.has("to_hour") && p.getInt("aod_end", -1) != j.optInt("to_hour", 0)) return "error: ساعة النهاية مكتبتش"
        return "ok: " + m.joinToString(" · ")
    }

    // -------------------------------------------------------- notifications

    private fun notifications(c: Context, j: JSONObject): String {
        val op = j.optString("op", "state").trim().lowercase()
        if (op == "state") return "ok: " + notifLine(c)
        if (!Sh.binderReady() || !Sh.granted()) return "error: Shizuku مش متوصل، مش قادر أعدّل إعدادات النظام"
        val cmd: List<String> = when (op) {
            "cancel" -> listOf("settings", "put", "global", "heads_up_notifications_enabled", "0")
            "restore" -> listOf("settings", "put", "global", "heads_up_notifications_enabled", "1")
            "dnd_on" -> listOf("cmd", "notification", "set_dnd", "on")
            "dnd_off" -> listOf("cmd", "notification", "set_dnd", "off")
            else -> return "error: op must be cancel, restore, dnd_on, dnd_off or state"
        }
        val r = Sh.exec(cmd, 8, 200)
        if (!r.startsWith("exit=0")) return "error: $r"
        // read the system value back instead of trusting the command
        return when (op) {
            "cancel", "restore" -> {
                val want = if (op == "cancel") "0" else "1"
                val got = readSetting(c, "heads_up_notifications_enabled")
                if (got != want) "error: الأمر اتنفذ بس القيمة لسه $got"
                else if (op == "cancel") "ok: الإشعارات العائمة اتقفلت" else "ok: الإشعارات العائمة رجعت"
            }
            else -> {
                val zen = readSetting(c, "zen_mode")
                val on = op == "dnd_on"
                if (on && zen == "0") "error: عدم الإزعاج لسه مقفول"
                else if (!on && zen != "0") "error: عدم الإزعاج لسه مفتوح ($zen)"
                else if (on) "ok: عدم الإزعاج اتفتح" else "ok: عدم الإزعاج اتقفل"
            }
        }
    }

    private fun notifLine(c: Context): String {
        if (!Sh.binderReady() || !Sh.granted()) return "محتاج Shizuku عشان أقرا حالة النظام"
        val hu = readSetting(c, "heads_up_notifications_enabled")
        val zen = readSetting(c, "zen_mode")
        val huTxt = when (hu) { "1" -> "مفتوحة"; "0" -> "مقفولة"; else -> hu.ifBlank { "?" } }
        val zenTxt = when (zen) { "0" -> "مقفول"; "1" -> "أولويات بس"; "2", "3" -> "مفتوح"; else -> zen.ifBlank { "?" } }
        return "الإشعارات العائمة $huTxt · عدم الإزعاج $zenTxt"
    }

    /** The system values this surface can change, captured before a change so undo can put them back. */
    fun systemState(c: Context): Map<String, String> {
        if (!Sh.binderReady() || !Sh.granted()) return emptyMap()
        val m = LinkedHashMap<String, String>()
        val hu = readSetting(c, "heads_up_notifications_enabled")
        if (hu.isNotEmpty()) m["heads_up_notifications_enabled"] = hu
        val zen = readSetting(c, "zen_mode")
        if (zen.isNotEmpty()) m["zen_mode"] = zen
        return m
    }

    fun restoreSystem(c: Context, m: Map<String, String>): String {
        if (m.isEmpty() || !Sh.binderReady() || !Sh.granted()) return ""
        val notes = ArrayList<String>()
        m["heads_up_notifications_enabled"]?.let { v ->
            Sh.exec(listOf("settings", "put", "global", "heads_up_notifications_enabled", v), 8, 100)
            notes.add("الإشعارات العائمة رجعت $v")
        }
        m["zen_mode"]?.let { v ->
            Sh.exec(listOf("cmd", "notification", "set_dnd", if (v == "0") "off" else "on"), 8, 100)
            notes.add("عدم الإزعاج رجع $v")
        }
        return if (notes.isEmpty()) "" else " · " + notes.joinToString(" · ")
    }

    private fun readSetting(c: Context, key: String): String {
        val raw = Sh.exec(listOf("settings", "get", "global", key), 8, 100)
        val body = raw.lines().dropWhile { it.startsWith("exit=") }.joinToString("\n").trim()
        return body.lines().lastOrNull()?.trim() ?: ""
    }

    // ---------------------------------------------------------------- state

    private fun state(c: Context): String {
        val p = pr(c)
        val sb = StringBuilder()
        sb.append("المذاكرة: ").append(studyLine(c))
        sb.append("\nالامتحانات: ").append(listExams(c))
        sb.append("\nالنوم: ")
            .append(if (p.getBoolean("sleep_on", false)) "مفتوح" else "مقفول")
            .append(" ").append(fmt(p.getInt("sleep_from", 22 * 60)))
            .append("→").append(fmt(p.getInt("sleep_to", 7 * 60)))
        sb.append("\nAlways-On: ")
            .append(if (p.getBoolean("aod_on", true)) "مفعّلة" else "مقفولة")
            .append(if (p.getBoolean("aod_manual", true)) " · يدوي" else "")
            .append(if (p.getBoolean("aod_pocket", true)) " · إطفاء في الجيب" else "")
            .append(" · نوم عميق ").append(p.getInt("aod_deepsleep_min", 5)).append(" د")
            .append(" · من ").append(p.getInt("aod_start", 7)).append(" لـ ").append(p.getInt("aod_end", 0))
        sb.append("\nالكبسولة: ")
            .append(if (StudyTimer.onLock(c)) "على القفل" else "مش على القفل")
            .append(" · ").append(if (StudyTimer.onAod(c)) "على Always-On" else "مش على Always-On")
        sb.append("\nالكبسولة دلوقتي: ").append(Slot.why(c))
        sb.append("\nحجم الشخص على القفل: ").append(Fig.pct(c)).append("%")
            .append(if (Fig.dyPct(c) != 0) " · مكانه " + Fig.dyPct(c) + "%" else "")
        sb.append("\n").append(notifLine(c))
        return sb.toString()
    }

    // -------------------------------------------------------------- helpers

    private val AR = charArrayOf('٠', '١', '٢', '٣', '٤', '٥', '٦', '٧', '٨', '٩')

    /** Arabic-Indic digits to ASCII, so a date or a time from the model still parses. */
    private fun ascii(s: String): String = buildString {
        for (ch in s) {
            val i = AR.indexOf(ch)
            append(if (i >= 0) ('0' + i) else ch)
        }
    }

    fun parseTime(s: String): Int? {
        val t = ascii(s.trim())
        val parts = t.split(":")
        if (parts.size != 2) return null
        val h = parts[0].trim().toIntOrNull() ?: return null
        val mi = parts[1].trim().toIntOrNull() ?: return null
        if (h !in 0..23 || mi !in 0..59) return null
        return h * 60 + mi
    }

    fun fmt(min: Int): String = "%02d:%02d".format(min / 60, min % 60)

    private val MONTHS = mapOf(
        "يناير" to 1, "فبراير" to 2, "مارس" to 3, "أبريل" to 4, "ابريل" to 4,
        "مايو" to 5, "يونيو" to 6, "يوليو" to 7, "أغسطس" to 8, "اغسطس" to 8,
        "سبتمبر" to 9, "أكتوبر" to 10, "اكتوبر" to 10, "نوفمبر" to 11, "ديسمبر" to 12,
        "january" to 1, "february" to 2, "march" to 3, "april" to 4, "may" to 5, "june" to 6,
        "july" to 7, "august" to 8, "september" to 9, "october" to 10, "november" to 11, "december" to 12,
        "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "jun" to 6, "jul" to 7,
        "aug" to 8, "sep" to 9, "oct" to 10, "nov" to 11, "dec" to 12
    )

    /**
     * Understands what he would actually type: 2027-01-06, 6/1, 6-1-2027, "6 يناير",
     * "6 يناير 2027". A missing year means the next time that day comes round.
     */
    fun parseDate(s: String): IntArray? {
        val t = ascii(s.trim()).replace("،", " ").replace("–", "-")
        if (t.isEmpty()) return null
        val lower = t.lowercase()
        val nums = Regex("\\d+").findAll(t).mapNotNull { it.value.toIntOrNull() }.toList()
        val monthWord = MONTHS.entries.firstOrNull { lower.contains(it.key) }?.value
        if (monthWord != null) {
            val day = nums.firstOrNull() ?: return null
            val year = when {
                nums.size >= 2 && nums[1] >= 1000 -> nums[1]
                nums.size >= 2 && nums[1] < 100 -> 2000 + nums[1]
                else -> nextYearFor(monthWord, day)
            }
            return build(year, monthWord, day)
        }
        return when (nums.size) {
            3 -> if (nums[0] >= 1000) build(nums[0], nums[1], nums[2])
            else build(if (nums[2] < 100) 2000 + nums[2] else nums[2], nums[1], nums[0])
            2 -> build(nextYearFor(nums[1], nums[0]), nums[1], nums[0])
            else -> null
        }
    }

    private fun build(y: Int, mo: Int, d: Int): IntArray? {
        if (y !in 2024..2100 || mo !in 1..12 || d !in 1..31) return null
        val cal = Calendar.getInstance()
        cal.clear()
        cal.set(y, mo - 1, d, 0, 0, 0)
        if (cal.get(Calendar.MONTH) != mo - 1 || cal.get(Calendar.DAY_OF_MONTH) != d) return null
        return intArrayOf(y, mo, d)
    }

    private fun todayMidnight(): Long {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    private fun nextYearFor(month: Int, day: Int): Int {
        val y = Calendar.getInstance().get(Calendar.YEAR)
        val cand = Calendar.getInstance()
        cand.clear()
        cand.set(y, month - 1, day, 0, 0, 0)
        return if (cand.timeInMillis < todayMidnight()) y + 1 else y
    }

    private fun pastDate(y: Int, mo: Int, d: Int): Boolean {
        val c = Calendar.getInstance()
        c.clear()
        c.set(y, mo - 1, d, 0, 0, 0)
        return c.timeInMillis < todayMidnight()
    }
}
