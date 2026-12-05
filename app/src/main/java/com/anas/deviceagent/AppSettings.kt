package com.anas.deviceagent

import android.content.Context
import org.json.JSONObject
import java.util.Calendar

/**
 * The app's own settings, writable by the agent with free-form values instead of
 * the presets the screens offer. Everything here writes the same prefs those
 * screens write, so the capsule, the Always-On screen and the settings panel all
 * see the change without any extra plumbing. No alarm, no service, no polling.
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
        "aod_deepsleep_min", "aod_pulse", "aod_start", "aod_end", "charge_anim"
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
        else -> state(c)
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
                "ok: مدة المذاكرة بقت $m دقيقة"
            }
            "start" -> {
                val m = if (minutes > 0) minutes else StudyTimer.duration(c)
                if (m !in 1..240) return "error: minutes must be 1..240"
                StudyTimer.start(c, m)
                "ok: بدأت جلسة مذاكرة $m دقيقة"
            }
            "pause" -> {
                val s = StudyTimer.session(c)
                if (s == null || !s.running) "error: مفيش جلسة شغالة"
                else {
                    StudyTimer.pause(c)
                    "ok: الجلسة اتوقفت مؤقتًا وباقي ${StudyTimer.session(c)?.clock() ?: "?"}"
                }
            }
            "resume" -> {
                val s = StudyTimer.session(c)
                if (s == null || !s.paused) "error: مفيش جلسة موقوفة"
                else { StudyTimer.resume(c); "ok: الجلسة رجعت تكمل" }
            }
            "clear" -> { StudyTimer.cancel(c); "ok: اتشالت جلسة المذاكرة" }
            else -> "ok: " + studyLine(c)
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
            "add" -> {
                val name = j.optString("name").trim().ifBlank { "امتحان" }
                val d = parseDate(j.optString("date")) ?: return "error: date must be YYYY-MM-DD"
                Exams.add(c, name, d[0], d[1], d[2])
                "ok: اتضاف امتحان $name يوم ${d[2]}/${d[1]}/${d[0]}"
            }
            "delete" -> {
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
                "ok: اتشال امتحان ${e.name} (${e.day}/${e.month}/${e.year})"
            }
            else -> "ok: " + listExams(c)
        }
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
        val e = pr(c).edit()
        val m = ArrayList<String>()
        if (j.has("on")) {
            val on = j.optBoolean("on")
            e.putBoolean("sleep_on", on)
            m.add(if (on) "وضع النوم اتفتح" else "وضع النوم اتقفل")
        }
        val from = j.optString("from").trim()
        if (from.isNotEmpty()) {
            val v = parseTime(from) ?: return "error: from must be HH:MM (24h)"
            e.putInt("sleep_from", v); m.add("من ${fmt(v)}")
        }
        val to = j.optString("to").trim()
        if (to.isNotEmpty()) {
            val v = parseTime(to) ?: return "error: to must be HH:MM (24h)"
            e.putInt("sleep_to", v); m.add("لـ ${fmt(v)}")
        }
        if (m.isEmpty()) return "error: مفيش أي قيمة في الأمر. استخدم on و from و to"
        e.apply()
        return "ok: " + m.joinToString(" · ") + " · اقفل الشاشة وافتحها عشان تظهر"
    }

    // ------------------------------------------------------------ always-on

    private fun aod(c: Context, j: JSONObject): String {
        val e = pr(c).edit()
        val m = ArrayList<String>()
        if (j.has("on")) { val on = j.optBoolean("on"); e.putBoolean("aod_on", on); m.add("Always-On ${if (on) "اتفتحت" else "اتقفلت"}") }
        if (j.has("manual")) { val on = j.optBoolean("manual"); e.putBoolean("aod_manual", on); m.add("الوضع اليدوي ${if (on) "اتفتح" else "اتقفل"}") }
        if (j.has("pocket")) { val on = j.optBoolean("pocket"); e.putBoolean("aod_pocket", on); m.add("إطفاء في الجيب ${if (on) "اتفتح" else "اتقفل"}") }
        if (j.has("dark_fallback")) { val on = j.optBoolean("dark_fallback"); e.putBoolean("aod_dark_fallback", on); m.add("اعتبار الظلمة جيب ${if (on) "اتفتح" else "اتقفل"}") }
        if (j.has("deepsleep")) { val on = j.optBoolean("deepsleep"); e.putBoolean("aod_deepsleep", on); m.add("النوم العميق ${if (on) "اتفتح" else "اتقفل"}") }
        if (j.has("pulse")) { val on = j.optBoolean("pulse"); e.putBoolean("aod_pulse", on); m.add("التنبيه الأخضر ${if (on) "اتفتح" else "اتقفل"}") }
        if (j.has("charge_anim")) { val on = j.optBoolean("charge_anim"); e.putBoolean("charge_anim", on); m.add("أنميشن الشحن ${if (on) "اتفتح" else "اتقفل"}") }
        if (j.has("deepsleep_min")) {
            val v = j.optInt("deepsleep_min", 5)
            if (v !in 1..60) return "error: deepsleep_min must be 1..60"
            e.putInt("aod_deepsleep_min", v); m.add("النوم العميق بعد $v دقيقة")
        }
        if (j.has("from_hour")) {
            val v = j.optInt("from_hour", 7)
            if (v !in 0..23) return "error: from_hour must be 0..23"
            e.putInt("aod_start", v); m.add("Always-On تبدأ ${v}:00")
        }
        if (j.has("to_hour")) {
            val v = j.optInt("to_hour", 0)
            if (v !in 0..23) return "error: to_hour must be 0..23"
            e.putInt("aod_end", v); m.add("وتنتهي ${v}:00")
        }
        if (m.isEmpty()) return "error: مفيش أي إعداد في الأمر. استخدم on/manual/pocket/dark_fallback/deepsleep/deepsleep_min/pulse/charge_anim/from_hour/to_hour"
        e.apply()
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
        val what = when (op) {
            "cancel" -> "الإشعارات العائمة اتقفلت"
            "restore" -> "الإشعارات العائمة رجعت"
            "dnd_on" -> "عدم الإزعاج اتفتح"
            else -> "عدم الإزعاج اتقفل"
        }
        return "ok: $what"
    }

    private fun notifLine(c: Context): String {
        if (!Sh.binderReady() || !Sh.granted()) return "محتاج Shizuku عشان أقرا حالة النظام"
        val hu = readSetting(c, "heads_up_notifications_enabled")
        val zen = readSetting(c, "zen_mode")
        val huTxt = when (hu) { "1" -> "مفتوحة"; "0" -> "مقفولة"; else -> hu.ifBlank { "?" } }
        val zenTxt = when (zen) { "0" -> "مقفول"; "1" -> "أولويات بس"; "2", "3" -> "مفتوح"; else -> zen.ifBlank { "?" } }
        return "الإشعارات العائمة $huTxt · عدم الإزعاج $zenTxt"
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

    fun parseDate(s: String): IntArray? {
        val t = ascii(s.trim()).replace("/", "-").replace(".", "-")
        val p = t.split("-")
        if (p.size != 3) return null
        val y = p[0].toIntOrNull() ?: return null
        val mo = p[1].toIntOrNull() ?: return null
        val d = p[2].toIntOrNull() ?: return null
        if (y !in 2024..2100 || mo !in 1..12 || d !in 1..31) return null
        val cal = Calendar.getInstance()
        cal.clear()
        cal.set(y, mo - 1, d)
        if (cal.get(Calendar.MONTH) != mo - 1 || cal.get(Calendar.DAY_OF_MONTH) != d) return null
        return intArrayOf(y, mo, d)
    }
}
