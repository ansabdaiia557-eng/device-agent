package com.anas.deviceagent

import android.content.Context
import java.util.Calendar

/**
 * The exam list and the countdown to the next one. Pure date math on top of
 * prefs: no alarm, no timer, no service. The countdown is worked out from
 * local midnight whenever a surface draws, so it is right after a reboot, a
 * timezone change or a month in a drawer.
 */
data class Exam(val name: String, val year: Int, val month: Int, val day: Int)

object Exams {
    private const val P = "prefs"
    private const val K_LIST = "exams_list"
    private const val K_SEED = "exams_seeded"

    /** Exactly the three he is sitting; the 9 and 10 January papers are not his. */
    private val DEFAULT = listOf(
        Exam("أول امتحان", 2026, 12, 31),
        Exam("فيزياء", 2027, 1, 3),
        Exam("إنجليزي", 2027, 1, 4)
    )

    private fun p(c: Context) = c.getSharedPreferences(P, Context.MODE_PRIVATE)

    fun all(c: Context): List<Exam> {
        val pr = p(c)
        if (!pr.getBoolean(K_SEED, false)) {
            pr.edit().putString(K_LIST, encode(DEFAULT)).putBoolean(K_SEED, true).apply()
        }
        val raw = pr.getString(K_LIST, "") ?: ""
        val list = decode(raw)
        // A stored list that is not empty but cannot be read is corrupt, not an empty
        // list: put the seeded exams back instead of losing the countdown for good.
        if (list.isEmpty() && raw.isNotBlank()) {
            pr.edit().putString(K_LIST, encode(DEFAULT)).apply()
            return DEFAULT.sortedBy { key(it) }
        }
        return list
    }

    private fun decode(raw: String): List<Exam> {
        return raw.split(";").mapNotNull { part ->
            val f = part.split("|")
            if (f.size != 2) return@mapNotNull null
            val d = f[1].split("-")
            if (d.size != 3) return@mapNotNull null
            val y = d[0].toIntOrNull() ?: return@mapNotNull null
            val m = d[1].toIntOrNull() ?: return@mapNotNull null
            val dd = d[2].toIntOrNull() ?: return@mapNotNull null
            if (m !in 1..12 || dd !in 1..31) return@mapNotNull null
            Exam(f[0], y, m, dd)
        }.sortedBy { key(it) }
    }

    fun add(c: Context, name: String, year: Int, month: Int, day: Int) {
        val list = (all(c) + Exam(name.trim().ifBlank { "امتحان" }, year, month, day)).sortedBy { key(it) }
        p(c).edit().putString(K_LIST, encode(list)).apply()
    }

    /** Replaces the whole list. Used when dates have to be corrected in place. */
    fun setAll(c: Context, list: List<Exam>) {
        p(c).edit().putString(K_LIST, encode(list.sortedBy { key(it) })).putBoolean(K_SEED, true).apply()
    }

    fun remove(c: Context, index: Int) {
        val list = all(c).toMutableList()
        if (index in list.indices) list.removeAt(index)
        p(c).edit().putString(K_LIST, encode(list)).apply()
    }

    private fun key(e: Exam) = e.year * 10000 + e.month * 100 + e.day
    private fun encode(list: List<Exam>) = list.joinToString(";") { "${it.name}|${it.year}-${it.month}-${it.day}" }

    /** One line of the capsule: the big line and the small line under it. */
    class Countdown(val days: Long, val name: String) {
        val today: Boolean get() = days == 0L
        fun big(): String = when {
            days == 0L -> "النهاردة امتحان"
            days == 1L -> "فاضل يوم"
            days == 2L -> "فاضل يومين"
            days in 3L..10L -> "فاضل ${arabic(days)} أيام"
            else -> "فاضل ${arabic(days)} يوم"
        }
        fun small(): String = if (days == 0L) name else "على $name"
    }

    /** The next exam that has not passed, or null when the list is empty or all of them are past. */
    fun next(c: Context, now: Calendar = Calendar.getInstance()): Countdown? {
        val today = midnight(now)
        for (e in all(c)) {
            val ex = Calendar.getInstance().apply {
                clear()
                set(e.year, e.month - 1, e.day, 0, 0, 0)
            }
            val diff = ex.timeInMillis - today.timeInMillis
            val days = Math.round(diff / 86_400_000.0)
            if (days >= 0L) return Countdown(days, e.name)
        }
        return null
    }

    private fun midnight(cal: Calendar): Calendar = (cal.clone() as Calendar).apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }

    private val AR = charArrayOf('٠', '١', '٢', '٣', '٤', '٥', '٦', '٧', '٨', '٩')

    fun arabic(n: Long): String = n.toString().map { ch ->
        if (ch in '0'..'9') AR[ch - '0'] else ch
    }.joinToString("")
}
