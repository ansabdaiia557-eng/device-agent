package com.anas.deviceagent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The agent tab's conversation. It is the same run the agent always did, shown as a
 * chat: what he asked, what the agent answered, and anything that went wrong as its
 * own line so a failure is never hidden inside a paragraph.
 */
object Chat {
    const val USER = "user"
    const val AGENT = "agent"
    const val ERROR = "error"

    class Msg(val role: String, var text: String, val ts: Long)

    val items = ArrayList<Msg>()
    /** true while the last agent bubble is still collecting lines from the same run. */
    @Volatile private var open = false

    private fun file(c: Context) = File(c.filesDir, "chat.json")

    fun load(c: Context) {
        synchronized(items) {
            items.clear()
            try {
                val raw = file(c).readText()
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    items.add(Msg(o.optString("r", AGENT), o.optString("t", ""), o.optLong("s", 0L)))
                }
            } catch (e: Throwable) {
            }
        }
    }

    private val io = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** Written off the main thread: a run can add a line a second and none of it should jank. */
    fun save(c: Context) {
        val app = c.applicationContext
        try { io.execute { saveNow(app) } } catch (e: Throwable) { saveNow(app) }
    }

    private fun saveNow(c: Context) {
        try {
            val arr = JSONArray()
            synchronized(items) {
                items.takeLast(160).forEach {
                    arr.put(JSONObject().put("r", it.role).put("t", it.text).put("s", it.ts))
                }
            }
            file(c).writeText(arr.toString())
        } catch (e: Throwable) {
        }
    }

    fun clear(c: Context) {
        synchronized(items) { items.clear() }
        open = false
        try { file(c).delete() } catch (e: Throwable) {}
    }

    fun user(c: Context, text: String) {
        synchronized(items) { items.add(Msg(USER, text, System.currentTimeMillis())) }
        open = false
        save(c)
    }

    fun error(c: Context, text: String) {
        synchronized(items) { items.add(Msg(ERROR, text, System.currentTimeMillis())) }
        open = false
        save(c)
    }

    /** One line from the agent run. Consecutive lines of the same run stay one bubble. */
    fun line(c: Context, raw: String) {
        val s = raw.trim()
        if (s.isEmpty()) return
        val isError = s.startsWith("⚠") || s.startsWith("⛔") || s.contains("HTTP 4") || s.contains("HTTP 5")
        synchronized(items) {
            if (isError) {
                items.add(Msg(ERROR, s, System.currentTimeMillis()))
                open = false
            } else if (open && items.isNotEmpty() && items.last().role == AGENT) {
                val last = items.last()
                last.text = if (last.text.isEmpty()) s else last.text + "\n" + s
            } else {
                items.add(Msg(AGENT, s, System.currentTimeMillis()))
                open = true
            }
        }
        save(c)
    }

    fun closeRun() {
        open = false
    }
}
