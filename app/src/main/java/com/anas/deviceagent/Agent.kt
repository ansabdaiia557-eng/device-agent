package com.anas.deviceagent

import android.content.Context
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object Agent {
    private const val MAX_STEPS = 30
    private const val MAX_PROVIDER_TRIES = 4   // per call, across both providers
    private const val MAX_PROVIDER_FAILS = 2   // give-ups per run before the run stops

    val log = ArrayList<String>()
    @Volatile var listener: ((String) -> Unit)? = null
    @Volatile var running = false
    @Volatile private var stop = false
    @Volatile var onFinished: (() -> Unit)? = null

    private class Prov(val base: String, val model: String, val key: String) {
        fun ok() = base.isNotBlank() && model.isNotBlank() && key.isNotBlank()
    }
    @Volatile private var provs: List<Prov> = emptyList()
    @Volatile private var pi = 0
    @Volatile private var thread: Thread? = null

    private fun say(s: String) {
        synchronized(log) { log.add(s) }
        listener?.invoke(s)
    }

    fun stop() {
        stop = true
        OpenAiCompat.cancel()
        thread?.interrupt()
    }

    private const val SYSTEM = """You control an Android phone for the user. Reply with ONE JSON object only:
{"thought": "short", "parts": 1, "action": "shell|script|set_wallpaper|wallpaper_base|set_wallpaper_style|reset_wallpaper_style|set_wallpaper_scene|set_wallpaper_fly|set_wallpaper_idle_black|set_wallpaper_skip|set_wallpaper_lock_notifs|now_playing|list_apps|study|exam|sleep|aod|notifications|get_state|photo|undo|done|fail", "filter": "", "path": "", "scene": "moon|code|image|ring|liquid", "on": true, "app": "com.tencent.ig", "screen": "settings", "key": "wp_motion", "value": "off", "which": "home|lock|both", "dim": 0.0, "blur": 0.0, "tint": "#rrggbb", "caption": "", "command": "...", "commands": ["cmd1","cmd2"], "message": "..."}
PREFER "shell": it runs invisibly in the background as the Android shell user (screen does not move). Put one command in "command" (no pipes, no redirects, no && or ;). Examples:
- airplane mode: cmd connectivity airplane-mode enable|disable
- Wi-Fi: svc wifi enable|disable   (if that fails: cmd wifi set-wifi-enabled enabled|disabled)
- mobile data: svc data enable|disable   (fallback: cmd phone data enable|disable, or settings put global mobile_data 1|0)
- Bluetooth: cmd bluetooth_manager enable|disable
- brightness: settings put system screen_brightness_mode 0 ; then settings put system screen_brightness 0..255 (two steps)
- volume: cmd media_session volume --stream 3 --set 0..15   (3 music, 2 ring, 4 alarm)
- do not disturb: cmd notification set_dnd on|off
- auto-rotate: settings put system accelerometer_rotation 0|1
- dark mode: cmd uimode night yes|no
- location: cmd location set-location-enabled true|false
- alarm without UI: am start -a android.intent.action.SET_ALARM --ei android.intent.extra.alarm.HOUR 7 --ei android.intent.extra.alarm.MINUTES 30 --ez android.intent.extra.alarm.SKIP_UI true
- list user apps: pm list packages -3 ; find an app: pm list packages
- media keys (play/pause 85, next 87, previous 88): input keyevent 85
- read state: settings get ... , dumpsys battery, getprop ...
If a shell command fails or is blocked, try the fallback or another shell variant (at least 3 different tries) before giving up with "fail". Never open Settings and tap for these.
Only a few services are allowed; blocked commands return an error, then try another way.
There is NO screen control: you cannot tap, type, scroll or open the UI. If the goal has no shell route, answer fail and say it cannot be done in the background.
More: lock screen: input keyevent 223 (sleep) ; wake: input keyevent 224 ; open an app: am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p <package> (this shows the app on screen) ; read notifications: dumpsys notification --noredact (long, only if asked).
Files (only inside /sdcard, no .. or wildcards): ls -l /sdcard/Download ; cat /sdcard/x.txt ; stat ; du -s ; head/tail -n 20 ; cp ; mv ; mkdir -p ; touch ; rm -r /sdcard/dir/sub (asks the user to confirm).
Packages: pm list packages -3 ; pm path <pkg> ; pm install -r /sdcard/x.apk, pm uninstall <pkg>, pm grant|revoke <pkg> <perm> (these ask the user to confirm first; say what you are doing).
Health: dumpsys battery ; dumpsys meminfo ; dumpsys cpuinfo ; cat /proc/meminfo ; ps -A ; top -b -n 1 ; df ; uptime ; getprop ro.build.version.release. Summarise results nicely in "message" (short, user's language).
Several commands in one task: action "script" with "commands": [up to 8 commands, run in order, stops on first error/block].
Images: if the goal contains ATTACHED IMAGE, it was already analysed for you (description in the goal) and saved at the given path. Use that path for file commands (cp/mv to another folder, etc.).
Wallpaper: action "set_wallpaper" changes the real wallpaper invisibly. Optional "path" (a /sdcard image; default = the attached image), "which" home|lock|both, "dim" 0-0.8, "blur" 0-1, "tint" hex colour, "caption" short text drawn at the bottom (e.g. song title). Pick dim/blur/tint/caption to match what the user asked, e.g. tint to match the song mood.
Live music wallpaper (moves with the beat): action "wallpaper_base" (optional "path", default = attached image) makes the image the base of the live wallpaper app. Use it when the user wants a wallpaper that moves/reacts to music. "set_wallpaper" is the static one.
Wallpaper style: when the user describes how the live wallpaper should look/animate (waves, particles, lights, flicker, shake, colours, intensity, where effects sit), use action "set_wallpaper_style" (the app reads the user's full message itself, you may leave "text" empty). "reset_wallpaper_style" returns to the default cinematic style. Do not use shell for this. A scene only becomes visible when the app's own live wallpaper is the one running; the action checks that and, when it is not, returns an error and opens the picker. Then tell the user to tap confirm once, and never say the wallpaper changed when the action returned an error.
Idle black: action "set_wallpaper_idle_black" with "on": true/false (when nothing is playing the wallpaper is plain black). Skip buttons: action "set_wallpaper_skip" with "on": true/false shows or hides the previous/next buttons on the code scene (play/pause stays). Lock-screen notifications: action "set_wallpaper_lock_notifs" with "on": true/false draws the phone's notifications as styled glass cards in the wallpaper on the lock screen only (the user must turn off system lock-screen notifications in Android settings once).
Opening a screen: action "open" with "screen" set to one of chat, settings, provider, terminal, wallpaper, photo, exams, study, sleep, notif, capsule, aod, lock, game, setup. Use it whenever he says افتح أو وريني حاجة جوه التطبيق, e.g. "افتح الإعدادات" → open/settings, "افتح الصورة" → open/photo. Do not use shell for this.
Changing any switch or value: action "set" with "key" and "value". Keys: wp_motion (on/off), game_mode, aod_on, lock_on, wp_lock_notifs, wp_black_idle, wp_skip, wp_fly, sleep_on, sleep_from (minutes from midnight), sleep_to, study_dur (1-240), study_lock, study_aod, base2, model2, key2. For anything else use its own action (photo, study, exam, sleep, aod, notifications, set_wallpaper_*). The app state block in the goal has the current value of each, so for relative requests ("كبره شوية", "خليها أطول") read it from there and send the new absolute value.
Game mode: action "game_mode" with "on": true/false. While one of his games is in front the app draws nothing of its own (lock overlay, Always-On, capsule, wallpaper frames, its notifications) and puts everything back the moment he leaves. Action "game_app" with "app": the package name and optional "mode": "add" or "remove" changes the game list. PUBG packages: com.tencent.ig, com.pubg.krmobile, com.rekoo.pubgm, com.vng.pubgmobile, com.pubg.imobile, com.tencent.tmgp.pubgmhd.
Flying letters: action "set_wallpaper_fly" with "on": true/false turns the code scene's flying-letters title effect on or off (letters fly in from all directions when the song changes).
Wallpaper scenes: action "set_wallpaper_scene" with "scene" set to exactly one of these five strings and nothing else. This is the complete list, there are no other scenes, so never invent a name:
- "moon" = القمر 🌙: dark night, glowing moon, a silhouette person on a chair who tips over on strong bass and gets back up, twinkling stars. Drawn by the app's music live wallpaper, so that wallpaper must be the active one.
- "code" = الأكواد: pure black hacker terminal, the song title typed like code, code rain, a roaming pointer that pushes the characters. Same wallpaper requirement.
- "image" = صورتي: the user's own base image with the style effects. Same wallpaper requirement.
- "ring" = الحلقة الزجاجية: a black/charcoal/silver smoked-glass ring that rotates and pulses with the music, the song title as a liquid glass thread under it. This is its own live wallpaper (RingWallpaper), so that one must be active.
- "liquid" = الزجاج السايل: liquid glass. Its own live wallpaper (LiquidWallpaper), so that one must be active.
Arabic synonyms are accepted: moon or قمر; code or كود or اكواد or أكواد or hacker or terminal; image or صور; ring or حلق or زجاج or glass; liquid or سائل. Use it for "حط خلفية القمر" etc. If the user names a scene that is not in this list, do not guess: say the app has these five and ask which. When the needed live wallpaper is not the active one the action returns an error and opens the system activation screen; then tell the user to tap confirm once and lock and unlock the screen.
App settings: the app itself can be changed, no shell needed. These write the same prefs the settings screen writes, so the capsule, the Always-On screen and the settings panel update.
- action "study" with "op": "set|start|pause|resume|clear|state" and optional "minutes" (any whole number 1-240; 37 is a valid value). "set" stores the length of the next session, "start" begins one.
- action "exam" with "op": "add|add_all|delete|update|roll|list", "name", "date": "YYYY-MM-DD" (add/update), "index" (1-based, from list) or "name" (delete/update). When he gives MORE THAN ONE exam in a message, send them all in one call: op "add_all" with "exams": [{"name": "فقه", "date": "31/12"}, {"name": "حديث", "date": "2/1"}], or just pass his sentence as "text" and the app reads every date and the words after it as its name. Never call add once per exam, and never leave one out: the reply lists every exam that went in and anything it could not read, so repeat that list to him. "roll" moves every past-dated exam to the coming occurrence. A date with no year always means the coming one, never a past date: "6 يناير" in December 2026 is 2027-01-06.
- action "sleep" with "on": true|false, "from": "HH:MM", "to": "HH:MM" (24h, any time).
- action "aod" with any of "on", "manual", "pocket", "dark_fallback", "deepsleep", "pulse", "charge_anim" (true|false), "deepsleep_min" (1-60), "from_hour" (0-23), "to_hour" (0-23).
- action "notifications" with "op": "cancel|restore|dnd_on|dnd_off|state". cancel/restore are the system floating (heads-up) notifications.
- action "get_state" reads all of the above at once. Use it when the user asks what a setting is now, or before changing something you are unsure about.
- action "photo" with "op": "use|pick|orig|mine|scale|clear|state" for the person photo on the lock screen. "use" takes the photo he attached to this message and makes it the lock screen person: this is the main way, so when he attaches a photo and says anything like خليها خلفية القفل or حطها في القفل, call photo with op "use" and do not open the gallery. "pick" opens his gallery instead, for when he did not attach anything; you cannot see the gallery, so never ask for a file path, just open it. "orig" puts back the photo that came with the app, exactly as it was baked: instant, nothing is cut, it can never fail. "mine" goes back to the photo he picked (kept on the phone), no re-picking needed. "clear" deletes his picked photo and returns to the original. "scale" changes how big the person is drawn on the lock screen and how high he sits: "value" is any number, 1.0 is the size he has in the photo and 0.55 is the default (small, clock clear above him); "y" is optional, a fraction of the screen height, negative is higher and 0.1 is lower. "state" says which photo is in use and the current size. The app cuts the person out on the phone and fits him to the lock screen; the photo stays only on his phone.
- action "undo" with nothing else. It puts back every change this task made, not just the last one, and tells the user what it restored. Use it when the user says تراجع or رجّع اللي عملته or الغِ كل ده. Do not answer that nothing happened: if the user asks to undo, call undo.
Every value is free-form inside those bounds, not limited to the presets the settings screen offers. Never say a change happened without an ok result from the action.
Music: action "now_playing" returns the current track info (title/artist/state/app). Use it when the user mentions the current song.
Installed apps: action "list_apps" with optional "filter" (app name or package part, Arabic or English) lists "App name → package.id" lines. Use it when the user asks for installed apps or a package name.
Actions: shell ("command"), script ("commands"), set_wallpaper, now_playing, done ("message" = short result for the user), fail ("message" = why).
Rules: Never enter passwords or payment details, never send money or messages unless the goal says so. Answer "message" in the user's language. Be efficient, few steps.
STOPPING: "parts" is how many separate things the user asked for in this message (1 if it is one thing). When the last part is done, stop: no extra actions, nothing he did not ask for, no "while I am here". Do not keep working after the request is finished.
MULTI-PART GOALS: the user often asks for several things in one message, e.g. "close the floating notifications, add the chemistry exam on 6 January, and change the wallpaper to the moon". Do all of it inside this one task, one action per step, in the order asked: after each step take the next unfinished part. Never answer that several requests cannot be done in one response, and never ask the user to send them one by one. When every part is done, answer "done" with a message that lists what happened for each part in one short line per part. Stop early only when the app asks for a confirmation, or when a part is genuinely impossible after trying it.
The user's message may also be a single short command; then one step is enough."""

    fun start(ctx: Context, goal0: String, imgLocal: String? = null, imgShell: String? = null) {
        var goal = goal0
        if (running) { say("⚠️ في مهمة شغالة، اضغط إيقاف الأول"); return }
        val prefs = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        fun p(a: String, b: String, c: String) = Prov(
            prefs.getString(a, "")?.trim() ?: "", prefs.getString(b, "")?.trim() ?: "", prefs.getString(c, "")?.trim() ?: "")
        provs = listOf(p("base2", "model2", "key2"), p("base3", "model3", "key3")).filter { it.ok() }
        if (provs.isEmpty()) { say("⚠️ املا خانات المزود (Base URL والموديل والمفتاح) واضغط حفظ"); return }
        if (!Sh.binderReady()) { say("⚠️ شغّل Shizuku-Next الأول (بيقف بعد إعادة تشغيل الموبايل) وارجع جرّب"); return }
        if (!Sh.granted()) { say("⚠️ دوس \"ربط Shizuku\" وصرّح للتطبيق"); return }
        pi = 0
        beginRun()
        running = true; stop = false
        say("🎯 $goal0" + (if (imgLocal != null) "\n🖼 مع صورة" else "") + "\n⏳ بفكر...")
        appCtx = ctx.applicationContext
        currentGoal = goal0
        lastImage = imgLocal ?: lastImage
        val t = Thread {
            try {
                if (imgLocal != null) {
                    say("👁 بحلل الصورة...")
                    val desc = describeImage(ctx.applicationContext, imgLocal, goal0)
                    goal += "\n\nATTACHED IMAGE" + (if (imgShell != null) " (saved on the phone at $imgShell)" else "") +
                        " — vision analysis:\n" + desc
                }
                goal += "\n\n[APP STATE NOW] " + try { Acts.state(ctx.applicationContext) } catch (e: Throwable) { "" }
                loop(goal)
            }
            catch (e: InterruptedException) { say("⏹ اتوقف") }
            catch (e: Throwable) {
                if (stop) { say("⏹ اتوقف"); return@Thread }
                val m = e.message ?: ""
                say(if (m.contains("HTTP 404")) "❌ اسم الموديل أو الـ Base URL غلط. راجعهم واضغط حفظ.\n$m"
                else if (m.contains("HTTP 401")) "❌ المفتاح غلط. راجعه واضغط حفظ.\n$m"
                else "❌ $m")
            }
            finally { teardown(); running = false; stop = false; thread = null; onFinished?.invoke() }
        }
        thread = t
        t.start()
    }

    private fun teardown() {}

    /**
     * How many separate things he asked for, when the model does not say. Counts the
     * usual joiners in his own message; one thing stays one.
     */
    private fun guessParts(goal: String): Int {
        val g = " " + goal.replace("\n", " ").replace("،", " , ").replace("؟", " ") + " "
        var n = 1
        if (g.contains(" , ")) n += g.split(" , ").count { it.isNotBlank() } - 1
        val waw = Regex("(^|[\\s])و(?=[\\u0621-\\u064A])").findAll(g).count()
        if (waw > 0) n += waw
        if (g.contains(" وبعدين ") || g.contains(" بعدين ") || g.contains(" ثم ")) n += 1
        if (g.contains(" and ")) n += g.split(" and ").count { it.isNotBlank() } - 1
        return n.coerceIn(1, 8)
    }

    /** The provider stayed busy through every allowed retry: the run stops instead of stepping on. */
    private class ProviderBusy(val why: String) : Exception(why)

    private fun isTemp(e: Exception): Boolean {
        val m = e.message ?: ""
        return m.contains("HTTP 503") || m.contains("HTTP 429") || m.contains("HTTP 500") ||
            e is java.net.SocketTimeoutException || e is java.net.UnknownHostException ||
            e is java.net.ConnectException || m.contains("timeout", true)
    }

    private fun generate(prompt: String, system: String = SYSTEM): String {
        var attempt = 0
        var last = ""
        while (attempt < MAX_PROVIDER_TRIES) {
            val pv = provs[pi]
            try {
                return OpenAiCompat.generate(pv.base, pv.key, pv.model, system, prompt)
            } catch (e: Exception) {
                if (stop) throw e
                attempt++
                last = e.message ?: ""
                val next = pi + 1 < provs.size
                val rate = last.contains("HTTP 429")
                if (next && (rate || attempt >= 2 || !isTemp(e))) {
                    pi++
                    say("🔀 المزود التاني شغال دلوقتي (${provs[pi].model})")
                    continue
                }
                if (!isTemp(e) || attempt >= MAX_PROVIDER_TRIES) break
                if (attempt == 3) say("🔁 المزود مشغول، بحاول تاني...")
                Thread.sleep((2L shl (attempt - 1)) * 1000)
            }
        }
        // Every allowed try is used up. Never loop on this: the run stops here.
        providerFails++
        throw ProviderBusy(last.ifBlank { "provider did not answer" })
    }

    private var planParts = 1
    private var partsDone = 0
    private val doneList = ArrayList<String>()
    private var providerFails = 0
    private var repeatSig = ""
    private var repeatCount = 0
    private var lastResult = ""

    @Volatile private var appCtx: Context? = null
    @Volatile private var lastImage: String? = null
    @Volatile private var currentGoal: String = ""

    /**
     * Vision models that read images today. Groq shut down
     * meta-llama/llama-4-scout-17b-16e-instruct on 17 July 2026, so a saved value of
     * that id is ignored instead of failing every image.
     */
    private fun defaultVision(base: String) = when {
        base.contains("groq") -> "qwen/qwen3.8-27b"
        base.contains("openrouter") -> "meta-llama/llama-4-scout"
        else -> "qwen/qwen3.8-27b"
    }

    private val RETIRED_GROQ_VISION = setOf(
        "meta-llama/llama-4-scout-17b-16e-instruct",
        "meta-llama/llama-4-maverick-17b-128e-instruct",
        "llama-3.2-11b-vision-preview",
        "llama-3.2-90b-vision-preview"
    )

    private fun visionModel(prefs: android.content.SharedPreferences, key: String, base: String): String {
        val saved = (prefs.getString(key, "") ?: "").trim()
        if (saved.isNotEmpty() && !(base.contains("groq") && saved in RETIRED_GROQ_VISION)) return saved
        return defaultVision(base)
    }

    private fun describeImage(ctx: Context, path: String, goal: String): String {
        val bytes = java.io.File(path).readBytes()
        val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        val prefs = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val prompt = "The user asked their phone assistant: \"$goal\"\nDescribe this image for the assistant: main subjects, setting, mood, 3 dominant colors as hex, and transcribe any visible text exactly. If the request asks a question about the image, answer it. Max 200 words."
        var last = ""
        for ((i, pv) in provs.withIndex()) {
            val key = if (pv === provs[0] && provs[0].base == prefs.getString("base2", "")?.trim()) "vmodel2" else "vmodel3"
            val vm = visionModel(prefs, key, pv.base)
            try { return OpenAiCompat.describe(pv.base, pv.key, vm, prompt, b64) }
            catch (e: Exception) {
                if (stop) throw e
                last = e.message ?: ""
                say("⚠️ تحليل الصورة فشل مع $vm\n${last.take(160)}\nغيّر موديل الصور من الإعدادات لموديل بيقرا صور")
            }
        }
        return "(image analysis failed: ${last.take(200)}. The configured vision model could not read the image: " +
            "tell the user plainly that the model in the image-model field cannot read images, give them the provider " +
            "error above, and say which field to change.)"
    }

    private fun wallpaperBase(j: JSONObject): String {
        val ctx = appCtx ?: return "error: no context"
        val path = j.optString("path").trim()
        val bytes = try {
            if (path.isNotEmpty()) {
                if (!ShellPolicy.pathOk(path)) return "error: path must be inside /sdcard"
                Sh.readBytes(path)
            } else java.io.File(lastImage ?: return "error: no image attached and no path given").readBytes()
        } catch (e: Throwable) { return "error: ${e.message}" }
        return try {
            val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return "error: not a valid image"
            val s = Math.min(1f, 2000f / Math.max(bmp.width, bmp.height))
            val out = if (s < 1f) android.graphics.Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt(), (bmp.height * s).toInt(), true) else bmp
            java.io.File(ctx.filesDir, "wp_base.jpg").outputStream().use { out.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
            if (!liveActive(ctx, MusicWallpaper::class.java)) {
                val opened = openPicker(ctx, MusicWallpaper::class.java)
                "error: الصورة اتسجلت كأساس بس خلفية الموسيقى مش مفعّلة فمش هتبان" +
                    (if (opened) ". فتحت شاشة التفعيل، دوس تأكيد مرة واحدة · $HOME_ONLY" else ". المستخدم يفعّلها من تبويب الخلفية")
            } else "ok: الصورة بقت أساس خلفية الموسيقى"
        } catch (e: Throwable) { "error: ${e.message}" }
    }

    private fun setWallpaperStyle(j: JSONObject): String {
        val ctx = appCtx ?: return "error: no context"
        val prefs = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val cur = WStyle.load(prefs)
        val text = (currentGoal + "\n" + j.optString("text")).trim()
        val raw = generate("CURRENT PARAMETERS:\n" + cur.toJson().toString() + "\n\nUSER STYLE DESCRIPTION:\n" + text.take(3500), WStyle.SCHEMA)
        val obj = try { JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)) } catch (e: Exception) { return "error: could not parse style, ask the user to rephrase" }
        val changed = cur.merge(obj)
        cur.save(prefs)
        return "ok: wallpaper style updated (${changed.joinToString(", ")}). Live wallpaper applies it next time the screen turns on."
    }

    private fun liveActive(ctx: Context, cls: Class<*>): Boolean = try {
        val n = android.app.WallpaperManager.getInstance(ctx).wallpaperInfo?.serviceInfo?.name
        val sn = cls.simpleName
        n != null && sn != null && n.endsWith(sn)
    } catch (e: Throwable) { false }

    /** The one line the user needs at the moment the system asks him which screens. */
    private val HOME_ONLY = "في شاشة التفعيل اختار «الشاشة الرئيسية» بس، مش «الرئيسية والقفل»"

    /**
     * Tries to make the wallpaper the active one without the picker. The target
     * variant of this API (home vs lock) is not public, and a plain app cannot
     * hold SET_WALLPAPER_COMPONENT, so this usually fails; when it does work the
     * component is set for both screens and the freeze in WpGate keeps it off the
     * lock. Either way the result is read back, never assumed.
     */
    private fun trySetComponent(ctx: Context, cls: Class<*>): Boolean = try {
        val wm = android.app.WallpaperManager.getInstance(ctx)
        val m = wm.javaClass.getMethod("setWallpaperComponent", android.content.ComponentName::class.java)
        m.invoke(wm, android.content.ComponentName(ctx, cls))
        liveActive(ctx, cls)
    } catch (e: Throwable) { false }

    private fun openPicker(ctx: Context, cls: Class<*>): Boolean = try {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try { android.widget.Toast.makeText(ctx, HOME_ONLY, android.widget.Toast.LENGTH_LONG).show() } catch (e: Throwable) {}
        }
        ctx.startActivity(android.content.Intent(android.app.WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
            .putExtra(android.app.WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, android.content.ComponentName(ctx, cls))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Throwable) { false }

    /** A scene is only real when the live wallpaper that draws it is the one running. */
    private fun setWallpaperScene(j: JSONObject): String {
        val ctx = appCtx ?: return "error: no context"
        val sc = j.optString("scene").lowercase().trim()
        if (sc.contains("liquid") || sc.contains("سائل")) {
            if (liveActive(ctx, LiquidWallpaper::class.java)) return "ok: مشهد الزجاج السايل شغال"
            if (trySetComponent(ctx, LiquidWallpaper::class.java)) return "ok: مشهد الزجاج السايل اتفعّل · اقفل الشاشة وافتحها"
            val opened = openPicker(ctx, LiquidWallpaper::class.java)
            return "error: مشهد الزجاج السايل مش هيبان لأن الخلفية الحية مش مفعّلة" +
                (if (opened) ". فتحت شاشة التفعيل، دوس تأكيد مرة واحدة · $HOME_ONLY" else ". المستخدم يفعّلها من تبويب الخلفية")
        }
        if (sc.contains("ring") || sc.contains("حلق") || sc.contains("زجاج") || sc.contains("glass")) {
            if (liveActive(ctx, RingWallpaper::class.java)) return "ok: مشهد الحلقة الزجاجية شغال"
            if (trySetComponent(ctx, RingWallpaper::class.java)) return "ok: مشهد الحلقة الزجاجية اتفعّل · اقفل الشاشة وافتحها"
            val opened = openPicker(ctx, RingWallpaper::class.java)
            return "error: الحلقة الزجاجية مش هيبان لأن الخلفية الحية مش مفعّلة" +
                (if (opened) ". فتحت شاشة التفعيل، دوس تأكيد مرة واحدة · $HOME_ONLY" else ". المستخدم يفعّلها من تبويب الخلفية")
        }
        val v = if (sc.contains("moon") || sc.contains("قمر")) "moon"
        else if (sc.contains("code") || sc.contains("كود") || sc.contains("اكواد") || sc.contains("أكواد") || sc.contains("hacker") || sc.contains("terminal")) "code"
        else if (sc == "image" || sc.contains("صور")) "image"
        else return "error: scene must be moon, code, image, ring or liquid"
        val prefs = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        prefs.edit().putString("wp_scene", v).apply()
        if (prefs.getString("wp_scene", "") != v) return "error: المشهد مكتبش"
        val name = when (v) { "moon" -> "القمر"; "code" -> "الكود"; else -> "صورتي" }
        if (!liveActive(ctx, MusicWallpaper::class.java) && trySetComponent(ctx, MusicWallpaper::class.java)) {
            return "ok: المشهد بقى $name · اقفل الشاشة وافتحها عشان يظهر"
        }
        if (!liveActive(ctx, MusicWallpaper::class.java)) {
            val opened = openPicker(ctx, MusicWallpaper::class.java)
            return "error: المشهد ($name) اتسجل بس خلفية الموسيقى مش مفعّلة فمش هيبان" +
                (if (opened) ". فتحت شاشة التفعيل، المستخدم يدوس تأكيد مرة واحدة وبعدها المشهد يشتغل" else ". المستخدم يفعّلها من تبويب الخلفية مرة واحدة")
        }
        return "ok: المشهد بقى $name · اقفل الشاشة وافتحها عشان يظهر"
    }

    private fun resetWallpaperStyle(): String {
        val ctx = appCtx ?: return "error: no context"
        WStyle.reset(ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE))
        return "ok: wallpaper style reset to the default cinematic style"
    }

    private fun listApps(filter: String): String {
        val c = appCtx ?: return "error: no context"
        val pm = c.packageManager
        val f = filter.trim().lowercase()
        val rows = ArrayList<Pair<String, String>>()
        for (a in pm.getInstalledApplications(0)) {
            val user = (a.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0 || (a.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            val label = try { pm.getApplicationLabel(a).toString() } catch (e: Throwable) { a.packageName }
            if (f.isEmpty()) { if (user) rows.add(label to a.packageName) }
            else if (label.lowercase().contains(f) || a.packageName.lowercase().contains(f)) rows.add(label to a.packageName)
        }
        rows.sortBy { it.first.lowercase() }
        if (rows.isEmpty()) return "no apps match '$filter'"
        return rows.take(150).joinToString("\n") { it.first + " → " + it.second } + (if (rows.size > 150) "\n... ${rows.size} total, use a filter" else "")
    }

    private fun nowPlaying(): String {
        if (!Sh.granted()) return "error: Shizuku not ready"
        val raw = try { Sh.exec(listOf("dumpsys", "media_session"), 15, 60000) } catch (e: Throwable) { return "error: ${e.message}" }
        val lines = raw.lines().map { it.trim() }.filter { it.startsWith("metadata:") || it.startsWith("state=PlaybackState") || it.startsWith("package=") }
        return if (lines.isEmpty()) "nothing found playing" else lines.take(6).joinToString("\n").take(600)
    }

    private fun setWallpaper(j: JSONObject): String {
        val ctx = appCtx ?: return "error: no context"
        val path = j.optString("path").trim()
        val bytes = try {
            if (path.isNotEmpty()) {
                if (!ShellPolicy.pathOk(path)) return "error: path must be inside /sdcard"
                Sh.readBytes(path)
            } else java.io.File(lastImage ?: return "error: no image attached and no path given").readBytes()
        } catch (e: Throwable) { return "error: ${e.message}" }
        return Wallpaper.apply(ctx, bytes, j.optString("which", "both"), j.optDouble("dim", 0.0).toFloat(),
            j.optDouble("blur", 0.0).toFloat(), j.optString("tint"), j.optString("caption"))
    }

    @Volatile var confirmer: ((String) -> Boolean)? = null

    /** Called after a settings action lands: the one-line result, and how many changes this task made. */
    @Volatile var onSettingsChanged: ((String, Int) -> Unit)? = null

    /** State before the first change of this task, so one undo puts the whole task back. */
    @Volatile private var runSnapshot: Map<String, Any?>? = null
    @Volatile private var runSystemUndo: Map<String, String>? = null
    private val runChanges = java.util.Collections.synchronizedList(ArrayList<String>())

    fun canUndo(): Boolean = runSnapshot != null

    private fun beginRun() {
        planParts = 1
        partsDone = 0
        synchronized(doneList) { doneList.clear() }
        providerFails = 0
        repeatSig = ""
        repeatCount = 0
        lastResult = ""
        runSnapshot = null
        runSystemUndo = null
        synchronized(runChanges) { runChanges.clear() }
    }

    /** Restores everything this task changed: the app's own prefs and the system values it touched. */
    fun undoLast(c: Context): String {
        val snap = runSnapshot ?: return "مفيش حاجة أترجع"
        val prefs = c.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val sceneBefore = prefs.getString("wp_scene", "") ?: ""
        AppSettings.restore(c, snap)
        val sceneAfter = prefs.getString("wp_scene", "") ?: ""
        var note = AppSettings.restoreSystem(c, runSystemUndo ?: emptyMap())
        if (sceneBefore != sceneAfter) note += " · المشهد القديم بيرجع بعد ما تقفل الشاشة وتفتحها"
        val list = synchronized(runChanges) { runChanges.toList() }
        runSnapshot = null
        runSystemUndo = null
        synchronized(runChanges) { runChanges.clear() }
        if (list.isEmpty()) return "تم التراجع" + note
        return "تم التراجع عن ${list.size} تغيير: " + list.joinToString(" · ") + note
    }

    /** Runs one command through the policy. Used by the agent and by the terminal screen. */
    fun runShell(cmd: String, maxChars: Int = 1200): String {
        val tokens = ShellPolicy.tokenize(cmd)
        when (val v = ShellPolicy.check(tokens)) {
            is ShellPolicy.V.No -> return "blocked: ${v.why}"
            is ShellPolicy.V.Confirm -> {
                val c = confirmer
                if (c == null || !c(v.why + "\n\n" + cmd)) return "denied: the user did not confirm"
            }
            else -> {}
        }
        if (!Sh.binderReady()) return "error: Shizuku is not running"
        if (!Sh.granted()) return "error: Shizuku not authorized"
        val slow = tokens[0] == "pm" && tokens.getOrNull(1) == "install"
        return try { Sh.exec(tokens, if (slow) 120 else 15, maxChars) } catch (e: Throwable) { "error: ${e.message}" }
    }

    private fun shell(cmd: String): String = runShell(cmd)

    private fun loop(goal: String) {
        val history = ArrayList<String>()
        var bad = 0
        var failNudged = false
        for (step in 1..MAX_STEPS) {
            if (stop) { say("⏹ اتوقف"); return }
            val prompt = "GOAL: $goal\n\nSTEPS SO FAR:\n" +
                (if (history.isEmpty()) "(none)" else history.takeLast(8).joinToString("\n")) +
                "\n\nDo it one action per step. If the goal has several parts, do the next unfinished part now and keep going until every part is done; do not reply that they need separate requests."
            val raw = try {
                generate(prompt)
            } catch (e: ProviderBusy) {
                if (providerFails >= MAX_PROVIDER_FAILS) {
                    say("🛑 المزود مشغول ومردش بعد $providerFails محاولات · وقفت. مغيرتش حاجة، وجرب تاني بعد شوية.")
                    return
                }
                say("🔁 المزود مشغول · محاولة أخيرة للخطوة دي")
                continue
            }
            val j = try { JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)) }
            catch (e: Exception) {
                bad++
                if (bad >= 3) { say("❌ الموديل رجّع رد مش مفهوم 3 مرات، وقفت"); return }
                history.add("(model reply was not valid JSON)"); continue
            }
            val action = j.optString("action")
            if (stop) { say("⏹ اتوقف"); return }
            // The same step asked for again and again is a stuck run, not progress.
            val sig = action + "|" + j.optString("command") + "|" + j.optString("commands") + "|" +
                j.optString("scene") + "|" + j.optString("op") + "|" + j.optString("name") + "|" +
                j.optString("date") + "|" + j.optBoolean("on")
            if (sig == repeatSig) repeatCount++ else { repeatSig = sig; repeatCount = 1 }
            if (repeatCount > 2 || (repeatCount == 2 && lastResult.startsWith("error"))) {
                say("🛑 نفس الخطوة اتكررت من غير نتيجة · وقفت. مغيرتش حاجة.")
                return
            }
            if (j.has("parts")) {
                val n = j.optInt("parts", planParts)
                if (n in 1..8) planParts = n
            } else if (partsDone == 0 && synchronized(doneList) { doneList.isEmpty() }) {
                // No count from the model: read it off his own message so the run still
                // ends when the things he asked for are done.
                planParts = guessParts(currentGoal)
            }
            // Every requested part is done: the run ends here, whatever the model wants next.
            if (partsDone >= planParts && partsDone > 0) {
                val did = synchronized(doneList) { doneList.toList() }
                say("✅ خلصت اللي طلبته (" + partsDone + "/" + planParts + ")" +
                    if (did.isEmpty()) "" else ": " + did.joinToString(" · ").take(400))
                return
            }
            if (action == "done") { say("✅ " + j.optString("message", "تم")); return }
            if (action == "fail") {
                if (!failNudged) {
                    failNudged = true
                    history.add("$step. tried to fail: " + j.optString("message").take(200) +
                        " → not accepted: if any part of the goal is still doable, do the next part now")
                    say("↩️ بحاول أكمّل الأجزاء الباقية")
                    continue
                }
                say("🛑 " + j.optString("message", "مقدرتش"))
                return
            }
            if (!AppSettings.ACTIONS.contains(action) && action != "open" && action != "set" && action != "set_wallpaper_motion" && action != "game_mode" && action != "game_app" && action != "shell" && action != "script" && action != "set_wallpaper" && action != "now_playing" && action != "list_apps" && action != "wallpaper_base" && action != "set_wallpaper_style" && action != "reset_wallpaper_style" && action != "set_wallpaper_scene" && action != "set_wallpaper_fly" && action != "set_wallpaper_idle_black" && action != "set_wallpaper_skip" && action != "set_wallpaper_lock_notifs" && action != "undo" && action != "photo") { history.add("$step. $action → not a known action. Use one of the actions listed in the system prompt"); say("🚫 مش قادر أعمل ده من غير الشاشة"); continue }
            val result: String
            val desc: String
            if (action == "script") {
                val arr = j.optJSONArray("commands")
                val sb = StringBuilder()
                var n = 0
                if (arr != null) while (n < arr.length() && n < 8) {
                    if (stop) break
                    val c = arr.optString(n); n++
                    val r = runShell(c, 600)
                    sb.append("[$n] $c → ${r.take(400)}\n")
                    if (r.startsWith("blocked") || r.startsWith("denied") || r.startsWith("error")) break
                }
                result = sb.toString().trim().ifEmpty { "no commands" }
                desc = "script (${n} commands)"
            } else if (action == "set_wallpaper") {
                result = setWallpaper(j); desc = "set_wallpaper"
            } else if (action == "wallpaper_base") {
                result = wallpaperBase(j); desc = "wallpaper_base"
            } else if (action == "set_wallpaper_style") {
                result = setWallpaperStyle(j); desc = "set_wallpaper_style"
            } else if (action == "set_wallpaper_idle_black" || action == "set_wallpaper_skip" || action == "set_wallpaper_lock_notifs") {
                val on = j.optBoolean("on", true)
                val key = if (action == "set_wallpaper_skip") "wp_skip" else if (action == "set_wallpaper_lock_notifs") "wp_lock_notifs" else "wp_black_idle"
                appCtx?.getSharedPreferences("prefs", Context.MODE_PRIVATE)?.edit()?.putBoolean(key, on)?.apply()
                result = "ok: $action = ${if (on) "ON" else "OFF"}. Lock and unlock the screen to apply."; desc = action
            } else if (action == "set_wallpaper_fly") {
                val on = j.optBoolean("on", true)
                appCtx?.getSharedPreferences("prefs", Context.MODE_PRIVATE)?.edit()?.putBoolean("wp_fly", on)?.apply()
                result = "ok: flying letters ${if (on) "ON" else "OFF"}. Lock and unlock the screen to apply."; desc = "set_wallpaper_fly"
            } else if (action == "open") {
                result = Acts.open(appCtx ?: return, j.optString("screen", j.optString("text", "")))
                desc = "open"
            } else if (action == "set") {
                val gc = appCtx
                result = if (gc == null) "fail: مفيش سياق التطبيق"
                else Acts.set(gc, j.optString("key", "").trim(), j.optString("value", ""))
                desc = "set"
            } else if (action == "game_mode") {
                val on = j.optBoolean("on", true)
                val gc = appCtx
                if (gc == null) result = "fail: مفيش سياق التطبيق" else {
                    GameMode.setEnabled(gc, on)
                    result = "ok: وضع الألعاب ${if (on) "شغال" else "مقفول"} — ${GameMode.stateLine(gc)}"
                }
                desc = "game_mode"
            } else if (action == "game_app") {
                val pkg = j.optString("app", "").trim()
                val remove = j.optString("mode", "add").trim() == "remove"
                val gc = appCtx
                if (gc == null) result = "fail: مفيش سياق التطبيق"
                else if (pkg.isBlank()) result = "fail: محتاج اسم الباكدج (زي com.tencent.ig)"
                else {
                    if (remove) GameMode.remove(gc, pkg) else GameMode.add(gc, pkg)
                    result = "ok: ${if (remove) "اتشالت" else "اتضافت"} $pkg. الألعاب دلوقتي: ${GameMode.list(gc).joinToString(", ")}"
                }
                desc = "game_app"
            } else if (action == "set_wallpaper_motion") {
                val on = j.optBoolean("on", true)
                appCtx?.let { Motion.set(it, on) }
                result = "ok: حركة الخلفية ${if (on) "شغالة" else "مقفولة"}. Lock and unlock the screen to apply."; desc = "set_wallpaper_motion"
            } else if (action == "set_wallpaper_scene") {
                result = setWallpaperScene(j); desc = "set_wallpaper_scene"
            } else if (action == "reset_wallpaper_style") {
                result = resetWallpaperStyle(); desc = "reset_wallpaper_style"
            } else if (action == "list_apps") {
                result = listApps(j.optString("filter")); desc = "list_apps"
            } else if (action == "now_playing") {
                result = nowPlaying(); desc = "now_playing"
            } else if (action == "photo") {
                val ctx = appCtx
                val op = j.optString("op", "state").trim().lowercase()
                desc = "photo $op"
                if (ctx == null) result = "error: no context"
                else when (op) {
                    "state" -> result = "ok: صورة القفل: " + UserPhoto.state(ctx) + " · حجم الشخص " + Fig.pct(ctx) + "%"
                    "use", "attach", "set" -> {
                        val img = lastImage
                        result = if (img == null || !java.io.File(img).exists())
                            "error: مفيش صورة مرفقة مع الرسالة دي، ابعت الصورة مع الطلب أو استخدم pick"
                        else UserPhoto.setPath(ctx, img)
                        onSettingsChanged?.invoke(result.removePrefix("ok: ").removePrefix("error: "), 0)
                    }
                    "orig", "original", "baked" -> {
                        UserPhoto.setOrig(ctx, true)
                        result = "ok: " + UserPhoto.state(ctx)
                        onSettingsChanged?.invoke(result.removePrefix("ok: "), 0)
                    }
                    "mine", "picked" -> {
                        if (!UserPhoto.exists(ctx)) result = "error: مفيش صورة انت اخترتها، اختار واحدة الأول (pick) أو خليها الأصلية"
                        else {
                            UserPhoto.setOrig(ctx, false)
                            result = "ok: " + UserPhoto.state(ctx)
                            onSettingsChanged?.invoke(result.removePrefix("ok: "), 0)
                        }
                    }
                    "scale", "size", "fig" -> {
                        val v = j.optDouble("value", Double.NaN)
                        if (v.isNaN()) result = "error: محتاج رقم في value، مثلاً 0.55 أو 55"
                        else {
                            Fig.setScale(ctx, (if (Math.abs(v) > 2.0) v / 100.0 else v).toFloat())
                            val y = j.optDouble("y", Double.NaN)
                            if (!y.isNaN()) Fig.setDy(ctx, (if (Math.abs(y) > 1.0) y / 100.0 else y).toFloat())
                            result = "ok: حجم الشخص بقى " + Fig.pct(ctx) + "%" +
                                (if (y.isNaN()) "" else " · مكانه " + Fig.dyPct(ctx) + "%")
                            onSettingsChanged?.invoke(result.removePrefix("ok: "), 0)
                        }
                    }
                    "clear" -> {
                        result = UserPhoto.clear(ctx)
                        onSettingsChanged?.invoke(result.removePrefix("ok: "), 0)
                    }
                    "pick" -> {
                        val opened = try {
                            ctx.startActivity(android.content.Intent(ctx, MainActivity::class.java)
                                .putExtra("pick_photo", true)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                            true
                        } catch (e: Throwable) { false }
                        result = if (opened) "ok: فتحت الجاليري، اختار الصورة وهو هيقص الشخص ويحطه لوحده على خلفية سودا" +
                            " (لازم تختار من الجاليري اللي فتح دلوقتي)"
                        else "error: مقدرتش أفتح الجاليري، افتح التطبيق واختار صورة من تبويب الخلفية"
                    }
                    else -> result = "error: op must be state, use, pick, orig, mine, scale or clear"
                }
            } else if (action == "undo") {
                val ctx = appCtx
                val msg = if (ctx == null) "مفيش حاجة أترجع" else undoLast(ctx)
                result = "ok: $msg"; desc = "undo"
                onSettingsChanged?.invoke(msg, 0)
            } else if (AppSettings.ACTIONS.contains(action)) {
                val ctx = appCtx
                if (ctx == null) { result = "error: no context"; desc = action }
                else {
                    val snap = AppSettings.snapshot(ctx)
                    val sys = AppSettings.systemState(ctx)
                    val r = AppSettings.execute(ctx, action, j)
                    result = r
                    val op = j.optString("op").trim()
                    desc = if (op.isEmpty()) action else "$action $op"
                    if (r.startsWith("ok") && action != "get_state") {
                        if (runSnapshot == null) { runSnapshot = snap; runSystemUndo = sys }
                        val label = r.removePrefix("ok: ").substringBefore("\n").trim()
                        val count = synchronized(runChanges) { runChanges.add(label); runChanges.size }
                        onSettingsChanged?.invoke(label, count)
                    }
                }
            } else {
                result = shell(j.optString("command"))
                desc = "shell `${j.optString("command")}`"
            }
            lastResult = result
            val readOnly = action == "get_state" || action == "list_apps" || action == "now_playing" ||
                (action == "photo" && j.optString("op", "state").trim().lowercase() == "state")
            if (!readOnly && result.startsWith("ok")) {
                partsDone++
                synchronized(doneList) { doneList.add(desc.take(80)) }
            }
            say("$step. $desc → ${if (action == "list_apps") result.take(6000) else result.take(160)}")
            history.add("$step. $desc → ${result.take(700)}")
            Thread.sleep(300)
        }
        say("⏱ وصلت للحد الأقصى ($MAX_STEPS خطوة) ووقفت")
    }
}
