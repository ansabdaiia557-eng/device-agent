package com.anas.deviceagent

import android.app.Activity
import android.app.AlertDialog
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import rikka.shizuku.Shizuku

/**
 * The app's own window: the agent chat, the terminal, the wallpaper screen and the
 * settings screens. It only ever draws inside this window - the lock screen, the
 * Always-On screen, the capsule, the notifications, the cutout and the glass are
 * untouched by everything in here.
 */
class MainActivity : Activity() {
    internal lateinit var prefs: SharedPreferences
    private lateinit var host: FrameLayout
    private lateinit var root: LinearLayout

    /** which screen is showing, and the stack behind it */
    internal var screenKey: String = "chat"
    internal val backStack = ArrayList<String>()

    // live handles the screens and the agent run need
    internal var chatBox: LinearLayout? = null
    internal var chatScroll: ScrollView? = null
    internal var chatInput: EditText? = null
    internal var chatSend: TextView? = null
    internal var chatStop: TextView? = null
    internal var chatWorking: LinearLayout? = null
    internal var resHost: LinearLayout? = null
    internal var termOut: TextView? = null
    internal var termScroll: ScrollView? = null
    internal var termEmpty: View? = null
    internal var photoPreview: ImageView? = null
    internal var photoStatusView: TextView? = null
    internal var examBoxView: LinearLayout? = null
    internal var statusView: TextView? = null
    internal var provStateView: TextView? = null

    /** what the setup screen's verify button last said, so a rebuild keeps it */
    internal var lastVerify: String? = null

    internal var pendingLocal: String? = null
    private var pendingShell: String? = null

    private val binderListener = Shizuku.OnBinderReceivedListener { runOnUiThread { refreshAll() } }
    private val deadListener = Shizuku.OnBinderDeadListener { runOnUiThread { refreshAll() } }
    private val permListener = Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread { refreshAll() } }

    internal fun dp(v: Int): Int = Ui.dpi(this, v)
    internal fun toast(s: String) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show() }

    override fun onCreate(b: Bundle?) {
        LockSetup.cleanupOnce(applicationContext)
        super.onCreate(b)
        prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        Chat.load(this)
        // Game mode: the watcher runs while the screen is on, and the lock service
        // keeps it alive after this screen is gone.
        try { GameMode.watch(this) } catch (e: Throwable) {}
        // Game mode needs to read the foreground app. Grant that once through Shizuku
        // so he never has to find the row and press it himself.
        if (!GameMode.hasAccess(this) && Sh.granted()) {
            val pkg = packageName
            Thread {
                try { Sh.exec(listOf("appops", "set", pkg, "GET_USAGE_STATS", "allow"), 8, 200) } catch (e: Throwable) {}
            }.start()
        }
        alive = true
        // first open after installing: the setup screen, and only then
        if (!prefs.getBoolean("setup_done", false)) screenKey = "setup"
        window.statusBarColor = Ui.BG_TOP
        window.navigationBarColor = Ui.BG_BOT
        try {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = 0   // light icons on the dark bar
        } catch (e: Throwable) {}
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Ui.BG_TOP, Ui.BG_BOT))
        }
        host = FrameLayout(this)
        root.addView(host, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        render(false)

        Agent.onSettingsChanged = { label, count ->
            runOnUiThread {
                showResult(if (count > 1) "$label\n(المهمة دي عملت $count تغيير — التراجع بيرجّعهم كلهم)" else label, count > 0)
                refreshAll()
            }
        }
        try {
            Shizuku.addBinderReceivedListenerSticky(binderListener)
            Shizuku.addBinderDeadListener(deadListener)
            Shizuku.addRequestPermissionResultListener(permListener)
        } catch (e: Throwable) {}
        if (intent?.getBooleanExtra("pick_photo", false) == true) {
            window.decorView.post { pickPhoto() }
        }
    }

    // ---------------------------------------------------------------- navigation

    /** Lets the agent open a screen in a running app instead of starting a second one. */
    private val openRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            val k = i?.getStringExtra("screen") ?: return
            resultCode = 1
            if (k != screenKey) { backStack.clear(); screenKey = k; render(true) }
        }
    }

    companion object {
        /** Whether the app's own window is up, so the agent knows if a screen can be shown. */
        @Volatile var alive = false
    }

    private fun openFrom(i: Intent?) {
        val k = i?.getStringExtra("screen") ?: return
        if (k == screenKey) return
        backStack.clear()
        screenKey = k
        render(false)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        openFrom(intent)
    }

    private fun viewFor(k: String): View = when (k) {
        "setup" -> screenSetup()
        "chat" -> screenChat()
        "terminal" -> screenTerminal()
        "wallpaper" -> screenWallpaper()
        "settings" -> screenSettings()
        "provider" -> screenProvider()
        "game" -> screenGame()
        "study" -> screenStudy()
        "exams" -> screenExams()
        "sleep" -> screenSleep()
        "notif" -> screenNotif()
        "capsule" -> screenCapsule()
        "photo" -> screenPhoto()
        "lock" -> screenLock()
        "aod" -> screenAod()
        else -> screenChat()
    }

    internal fun render(animate: Boolean = true) {
        chatBox = null; chatScroll = null; chatInput = null; chatSend = null; chatStop = null
        chatWorking = null; resHost = null; termOut = null; termScroll = null; termEmpty = null
        photoPreview = null; photoStatusView = null; examBoxView = null; statusView = null; provStateView = null
        val fresh = viewFor(screenKey)
        val old = if (host.childCount > 0) host.getChildAt(0) else null
        host.addView(fresh, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (!animate || old == null) {
            if (old != null) host.removeView(old)
            return
        }
        fresh.alpha = 0f
        fresh.translationX = dp(26).toFloat()
        old.animate().alpha(0f).translationX(-dp(18).toFloat()).setDuration(160)
            .setInterpolator(DecelerateInterpolator()).withEndAction { host.removeView(old) }.start()
        fresh.animate().alpha(1f).translationX(0f).setDuration(220)
            .setInterpolator(DecelerateInterpolator()).start()
    }

    /** Rebuild the screen in place (state changed), keeping the scroll where it was. */
    internal fun rebuild() {
        if (screenKey == "chat") { refreshChat(); refreshComposer(); return }
        if (screenKey == "terminal") { refreshTerminalEmpty(); return }
        val y = scrollY(host)
        render(false)
        if (y > 0) host.post { setScrollY(host, y) }
    }

    private fun scrollY(v: View): Int {
        if (v is ScrollView) return v.scrollY
        if (v is ViewGroup) for (i in 0 until v.childCount) {
            val y = scrollY(v.getChildAt(i))
            if (y > 0) return y
        }
        return 0
    }

    private fun setScrollY(v: View, y: Int) {
        if (v is ScrollView) { v.scrollTo(0, y); return }
        if (v is ViewGroup) for (i in 0 until v.childCount) setScrollY(v.getChildAt(i), y)
    }

    internal fun go(k: String) {
        if (k == screenKey) return
        backStack.add(screenKey)
        screenKey = k
        render(true)
    }

    internal fun back() {
        if (backStack.isEmpty()) { screenKey = "chat"; render(true); return }
        screenKey = backStack.removeAt(backStack.size - 1)
        render(true)
    }

    override fun onBackPressed() {
        if (screenKey != "chat" || backStack.isNotEmpty()) back() else super.onBackPressed()
    }

    // ---------------------------------------------------------------- agent run

    internal fun sendGoal(text: String) {
        val goal = text.trim()
        if (goal.isEmpty()) return
        if (Agent.running) { toast("في مهمة شغالة، استنى أو اضغط إيقاف"); return }
        val noKey = (prefs.getString("key2", "") ?: "").isBlank() && (prefs.getString("key3", "") ?: "").isBlank()
        Chat.user(this, goal)
        chatInput?.setText("")
        if (noKey) {
            Chat.error(this, "⚠️ مفيش مفتاح مزود متسجل. افتح الإعدادات وحط الـ Base URL والموديل والمفتاح.")
            refreshChat(); refreshComposer()
            showResult("الإعدادات ناقصة", false)
            return
        }
        Agent.start(this, goal, pendingLocal, pendingShell)
        pendingLocal = null; pendingShell = null
        refreshChat(); refreshComposer()
    }

    internal fun stopAgent() {
        Agent.stop()
        refreshComposer()
    }

    internal fun attachImage() {
        startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*")
            .addCategory(Intent.CATEGORY_OPENABLE), 21)
    }

    internal fun hasAttachment(): Boolean = pendingLocal != null

    // ---------------------------------------------------------------- chat view updates

    internal fun refreshChat() {
        val box = chatBox ?: return
        box.removeAllViews()
        val items = synchronized(Chat.items) { ArrayList(Chat.items) }
        if (items.isEmpty()) {
            box.addView(chatEmptyState())
        } else {
            items.takeLast(120).forEachIndexed { i, m -> box.addView(bubble(m, i == items.size - 1)) }
        }
        chatScroll?.post { chatScroll?.fullScroll(View.FOCUS_DOWN) }
    }

    internal fun appendChatTail() {
        val box = chatBox ?: return
        box.removeAllViews()
        val items = synchronized(Chat.items) { ArrayList(Chat.items) }
        items.takeLast(120).forEach { m -> box.addView(bubble(m, false)) }
        chatScroll?.post { chatScroll?.fullScroll(View.FOCUS_DOWN) }
    }

    private fun chatEmptyState(): View {
        val c = this
        val box = Ui.col(c).apply { setPadding(dp(20), dp(10), dp(20), dp(10)) }
        val noKey = (prefs.getString("key2", "") ?: "").isBlank() && (prefs.getString("key3", "") ?: "").isBlank()
        box.addView(Ui.stateBox(c, "✦", "ابدأ من هنا",
            if (noKey) "لسه مفيش مزود متسجل. حط المفتاح في الإعدادات وبعدها اكتبله أي حاجة."
            else "اكتبله عادي: «اقفل الإشعارات العائمة»، «حط امتحان فقه ٣١/١٢»، «صغّر الشخص على القفل».",
            if (noKey) "افتح الإعدادات" else null) { go("settings") })
        box.addView(Ui.space(c, 14))
        listOf(
            "اقفل الإشعارات العائمة",
            "حط امتحان فقه ٣١/١٢",
            "صغّر الشخص على القفل",
            "ابدأ مذاكرة ٢٥ دقيقة"
        ).forEach { s ->
            val chip = Ui.txt(c, s, 13.5f, Ui.TEXT).apply {
                setPadding(dp(14), dp(10), dp(14), dp(10))
                Ui.surface(this, c, 999f, Ui.A_CARD, Ui.A_STROKE)
                isClickable = true
                setOnClickListener { sendGoal(s) }
                Ui.press(this, 0.96f)
            }
            val wrap = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, 0, dp(8)) }
            wrap.addView(chip)
            box.addView(wrap)
        }
        return box
    }

    private fun bubble(m: Chat.Msg, isLast: Boolean): View {
        val c = this
        val mine = m.role == Chat.USER
        val err = m.role == Chat.ERROR
        val wrap = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(5), dp(16), dp(5))
            gravity = if (mine) Gravity.START else Gravity.END
        }
        val fill = when {
            err -> Ui.RED_BG
            mine -> 0x1FFFFFFF
            else -> Ui.A_CARD
        }
        val stroke = when {
            err -> 0x33F87171
            mine -> 0x24FFFFFF
            else -> Ui.A_STROKE
        }
        val t = Ui.txt(c, m.text, 14.5f, if (err) 0xFFFCA5A5.toInt() else Ui.TEXT).apply {
            setTextIsSelectable(true)
            setPadding(dp(15), dp(11), dp(15), dp(11))
            background = Ui.shape(18f, fill, stroke, 1f, c)
            maxWidth = (resources.displayMetrics.widthPixels * 0.84f).toInt()
        }
        wrap.addView(t)
        if (isLast) Ui.enter(wrap, 0, 8)
        return wrap
    }

    internal fun refreshComposer() {
        val running = Agent.running
        chatSend?.let { Ui.enabled(it, !running) }
        chatStop?.let { it.visibility = if (running) View.VISIBLE else View.GONE }
        chatWorking?.let { it.visibility = if (running) View.VISIBLE else View.GONE }
    }

    internal fun showResult(text: String, undoable: Boolean) {
        val c = this
        val box = resHost ?: return
        box.removeAllViews()
        val card = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = Ui.shape(18f, Ui.A_CARD2, Ui.A_STROKE, 1f, c)
        }
        card.addView(Ui.txt(c, text, 13f, Ui.DIM), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (undoable) {
            val undo = Ui.txt(c, "تراجع", 13f, Ui.TEXT, true).apply {
                setPadding(dp(12), dp(7), dp(12), dp(7))
                Ui.surface(this, c, 999f, Ui.A_SEL, Ui.A_STROKE)
                isClickable = true
                setOnClickListener {
                    val r = Agent.undoLast(this@MainActivity)
                    Chat.line(this@MainActivity, r)
                    refreshChat(); refreshAll()
                    box.removeAllViews()
                }
                Ui.press(this)
            }
            card.addView(undo)
        }
        box.addView(card)
        Ui.enter(card, 0, 8)
    }

    // ---------------------------------------------------------------- terminal

    internal fun runTerm(cmd: String) {
        val out = termOut ?: return
        val c = cmd.trim()
        if (c.isEmpty()) return
        out.append("$ $c\n")
        Thread {
            val r = Agent.runShell(c, 8000)
            runOnUiThread {
                out.append(r + "\n\n")
                termScroll?.post { termScroll?.fullScroll(View.FOCUS_DOWN) }
                refreshTerminalEmpty()
            }
        }.start()
    }

    internal fun refreshTerminalEmpty() {
        termEmpty?.visibility = if (termOut?.text.isNullOrEmpty()) View.VISIBLE else View.GONE
    }

    // ---------------------------------------------------------------- state refresh

    internal fun refreshAll() {
        refreshComposer()
        statusView?.text = shizukuLine()
        examBoxView?.let { fillExamRows(it) }
        photoStatusView?.text = UserPhoto.state(this)
        provStateView?.text = providerLine()
        if (screenKey == "chat") refreshChat()
    }

    internal fun shizukuLine(): String = when {
        Sh.granted() -> "Shizuku متصل"
        Sh.binderReady() -> "Shizuku شغال بس مش مصرّح"
        else -> "Shizuku واقف"
    }

    internal fun shizukuOk(): Boolean = Sh.granted()

    internal fun buildId(): String = LockSetup.buildId(this)

    internal fun providerLine(): String {
        val k2 = prefs.getString("key2", "") ?: ""
        val k3 = prefs.getString("key3", "") ?: ""
        if (k2.isBlank() && k3.isBlank()) return "مفيش مزود متسجل"
        val n = (if (k2.isNotBlank()) 1 else 0) + (if (k3.isNotBlank()) 1 else 0)
        val m = prefs.getString("model2", "") ?: ""
        return if (n > 1) "مزودان جاهزان · احتياطي" else "متصل · $m"
    }

    internal fun requestShizuku() {
        try {
            if (!Sh.binderReady()) {
                toast("شغّل Shizuku الأول من تطبيقه")
                packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let { startActivity(it) }
            } else Sh.request(7001)
        } catch (e: Throwable) {}
    }

    // ---------------------------------------------------------------- photo

    internal fun pickPhoto() {
        try {
            startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*")
                .addCategory(Intent.CATEGORY_OPENABLE), 22)
        } catch (e: Throwable) {
            toast("مقدرتش أفتح الجاليري")
        }
    }

    /** The person layer on the same dark surface the lock uses, so the preview is real. */
    internal fun refreshPhotoPreview() {
        val iv = photoPreview ?: return
        val orig = UserPhoto.orig(this)
        if (!orig && !UserPhoto.exists(this)) { iv.visibility = View.GONE; iv.setImageDrawable(null); return }
        Thread {
            val cut = (if (orig) try { android.graphics.BitmapFactory.decodeStream(assets.open("lock_cut.webp")) } catch (e: Throwable) { null }
                       else UserPhoto.cut(this)) ?: return@Thread
            val w = 220; val h = 488
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val cv = Canvas(out)
            val r = Rect(0, 0, w, h)
            val bg = if (orig) try { android.graphics.BitmapFactory.decodeStream(assets.open("lock_photo.jpg")) } catch (e: Throwable) { null }
                     else UserPhoto.bg(this)
            if (bg != null) cv.drawBitmap(bg, null, r, Paint(Paint.FILTER_BITMAP_FLAG))
            else cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(),
                Paint().apply {
                    shader = android.graphics.LinearGradient(0f, 0f, 0f, h.toFloat(),
                        android.graphics.Color.rgb(13, 15, 19), android.graphics.Color.BLACK, android.graphics.Shader.TileMode.CLAMP)
                })
            cv.drawBitmap(cut, null, r, Paint(Paint.FILTER_BITMAP_FLAG))
            runOnUiThread {
                iv.setImageBitmap(out)
                iv.visibility = View.VISIBLE
            }
        }.start()
    }

    internal fun pickLive(c: Class<*>) {
        toast("في شاشة التفعيل اختار «الشاشة الرئيسية» بس، مش «الرئيسية والقفل»")
        try {
            startActivity(Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(this, c)))
        } catch (e: Exception) {
            try { startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)) } catch (e2: Exception) {}
        }
    }

    // ---------------------------------------------------------------- exams / study

    internal fun fillExamRows(box: LinearLayout) {
        box.removeAllViews()
        val list = Exams.all(this)
        if (list.isEmpty()) {
            box.addView(Ui.stateBox(this, "◷", "مفيش امتحانات", "الكبسولة بتفضل فاضية لحد ما تضيف أول امتحان."))
            return
        }
        list.forEachIndexed { i, e ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(12), dp(12), dp(12))
                background = Ui.shape(18f, Ui.A_CARD, Ui.A_STROKE_SOFT, 1f, this@MainActivity)
            }
            val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            left.addView(Ui.txt(this@MainActivity, e.name, 15.5f, Ui.TEXT, true))
            left.addView(Ui.space(this@MainActivity, 3))
            left.addView(Ui.txt(this@MainActivity, "${e.day}/${e.month}/${e.year}", 12.5f, Ui.DIM))
            row.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val del = Ui.txt(this@MainActivity, "حذف", 12.5f, Ui.RED, true).apply {
                setPadding(dp(12), dp(7), dp(12), dp(7))
                background = Ui.shape(999f, Ui.RED_BG, 0, 0f, this@MainActivity)
                isClickable = true
                setOnClickListener {
                    Exams.remove(this@MainActivity, i)
                    fillExamRows(box)
                }
                Ui.press(this)
            }
            row.addView(del)
            box.addView(row)
            box.addView(Ui.space(this@MainActivity, 8))
        }
    }

    // ---------------------------------------------------------------- results / resume

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val uri: Uri? = data?.data
        if (req == 22) {
            if (res != RESULT_OK || uri == null) return
            toast("بجهّز الصورة وأقص الشخص…")
            Thread {
                val r = UserPhoto.set(this, uri)
                runOnUiThread {
                    showResult(r.removePrefix("ok: ").removePrefix("error: "), false)
                    photoStatusView?.text = UserPhoto.state(this)
                    refreshPhotoPreview()
                    refreshAll()
                }
            }.start()
            return
        }
        if (req != 21 || res != RESULT_OK || uri == null) return
        Thread {
            try {
                val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                val opt = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opt)
                var ss = 1
                while (Math.max(opt.outWidth, opt.outHeight) / ss > 2400) ss *= 2
                val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                    android.graphics.BitmapFactory.Options().apply { inSampleSize = ss })!!
                val dir = getExternalFilesDir(null)!!
                val name = "img_" + System.currentTimeMillis() + ".jpg"
                val f = java.io.File(dir, name)
                f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
                var shellPath: String? = null
                if (Sh.granted()) {
                    Sh.exec(listOf("mkdir", "-p", "/sdcard/Pictures/DeviceAgent"))
                    val r = Sh.exec(listOf("cp", f.absolutePath, "/sdcard/Pictures/DeviceAgent/$name"))
                    if (r.startsWith("exit=0")) shellPath = "/sdcard/Pictures/DeviceAgent/$name"
                }
                pendingLocal = f.absolutePath; pendingShell = shellPath
                runOnUiThread {
                    toast("الصورة اتضافت للأمر الجاي")
                    rebuild()
                }
            } catch (e: Throwable) {
                runOnUiThread { toast("مقدرتش أقرا الصورة") }
            }
        }.start()
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(code, p, r)
        refreshAll()
    }

    override fun onResume() {
        super.onResume()
        Agent.listener = { line ->
            runOnUiThread {
                Chat.line(this, line)
                appendChatTail()
            }
        }
        Agent.onFinished = {
            runOnUiThread {
                Chat.closeRun()
                appendChatTail()
                refreshComposer()
                refreshAll()
            }
        }
        Agent.confirmer = { msg ->
            val latch = CountDownLatch(1)
            val ok = BooleanArray(1)
            runOnUiThread {
                AlertDialog.Builder(this).setTitle("تأكيد مطلوب").setMessage(msg)
                    .setPositiveButton("وافق") { _, _ -> ok[0] = true; latch.countDown() }
                    .setNegativeButton("لا") { _, _ -> latch.countDown() }
                    .setOnCancelListener { latch.countDown() }.show()
            }
            latch.await(90, TimeUnit.SECONDS)
            ok[0]
        }
        try {
            if (Build.VERSION.SDK_INT >= 33)
                registerReceiver(openRx, IntentFilter(Acts.OPEN), Context.RECEIVER_NOT_EXPORTED)
            else registerReceiver(openRx, IntentFilter(Acts.OPEN))
        } catch (e: Throwable) {}
        alive = true
        refreshAll()
        if (screenKey == "chat") appendChatTail()
    }

    override fun onPause() {
        super.onPause()
        try { unregisterReceiver(openRx) } catch (e: Throwable) {}
        Agent.listener = null
        Agent.confirmer = null
        Chat.save(this)
    }

    override fun onDestroy() {
        alive = false
        super.onDestroy()
        try {
            Shizuku.removeBinderReceivedListener(binderListener)
            Shizuku.removeBinderDeadListener(deadListener)
            Shizuku.removeRequestPermissionResultListener(permListener)
        } catch (e: Throwable) {}
    }
}
