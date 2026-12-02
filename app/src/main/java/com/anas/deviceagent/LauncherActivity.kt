package com.anas.deviceagent

import android.app.Activity
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Device Agent home launcher (v1).
 *
 *  Lightweight by design, following the same rules as the lock screen: Canvas drawing,
 *  manual springs that settle and stop, pre-rendered glass, no polling, and nothing
 *  runs while the screen is off. Features: glass clock/prayer/battery widget, icon grid
 *  with a staggered entrance cascade after unlock, app-open spring zoom from the icon,
 *  swipe-up app drawer with search, long-press actions (open / app info / uninstall /
 *  pin), and a charging splash while the home screen is showing.
 */
class LauncherActivity : Activity() {

    private lateinit var view: LauncherView
    private lateinit var search: EditText
    private val h = Handler(Looper.getMainLooper())

    private val pkgRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { view.reloadApps() }
    }
    private val screenRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (i?.action == Intent.ACTION_SCREEN_ON) view.pendingEntrance = true
        }
    }
    private val battRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (i == null) return
            val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            view.onBattery(plugged)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        view = LauncherView(this)
        val root = FrameLayout(this)
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
        search = EditText(this).apply {
            hint = "Search apps"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.argb(140, 255, 255, 255))
            setBackgroundColor(Color.TRANSPARENT)
            textSize = 17f
            visibility = View.GONE
            setSingleLine(true)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                    view.query = s?.toString()?.trim()?.lowercase(Locale.US) ?: ""
                    view.drawerScroll = 0f
                    view.invalidate()
                }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }
        val lp = FrameLayout.LayoutParams(-1, -2)
        lp.topMargin = (resources.displayMetrics.heightPixels * 0.205f).toInt()
        lp.leftMargin = (resources.displayMetrics.widthPixels * 0.16f).toInt()
        lp.rightMargin = (resources.displayMetrics.widthPixels * 0.08f).toInt()
        root.addView(search, lp)
        setContentView(root)

        val pf = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED); addDataScheme("package")
        }
        registerReceiver(pkgRx, pf)
        registerReceiver(screenRx, IntentFilter(Intent.ACTION_SCREEN_ON))
        registerReceiver(battRx, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        view.pendingEntrance = true
    }

    override fun onResume() {
        super.onResume()
        view.onShown()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        view.goHome()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Workaround for the Android bug where a 3rd-party launcher can stay frozen
        // after unlock: force a redraw whenever the window regains focus.
        if (hasFocus) view.invalidate()
    }

    override fun onDestroy() {
        try { unregisterReceiver(pkgRx) } catch (e: Throwable) {}
        try { unregisterReceiver(screenRx) } catch (e: Throwable) {}
        try { unregisterReceiver(battRx) } catch (e: Throwable) {}
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Home screen: back closes the drawer/menu, never exits the launcher.
        view.onBack()
    }

    fun setSearchVisible(v: Boolean) {
        search.visibility = if (v) View.VISIBLE else View.GONE
        if (!v) search.setText("")
    }

    companion object {
        fun requestDefaultHome(a: Activity) {
            try {
                val rm = a.getSystemService(RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME) && !rm.isRoleHeld(RoleManager.ROLE_HOME)) {
                    a.startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_HOME), 4711)
                    return
                }
            } catch (e: Throwable) {}
            try { a.startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) } catch (e: Throwable) {}
        }
    }
}

class LApp(val comp: ComponentName, val label: String, val key: String) {
    var icon: Bitmap? = null
}

class LauncherView(private val act: LauncherActivity) : View(act) {

    private val h = Handler(Looper.getMainLooper())
    private val pm: PackageManager = act.packageManager
    private val prefs = act.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    var apps: List<LApp> = emptyList()
    private var favs: MutableList<String> = mutableListOf()
    private var dockKeys: MutableList<String> = mutableListOf()
    var query = ""
    var drawerScroll = 0f
    var pendingEntrance = false

    // Springs (same integrator family as the lock screen: settle, then stop).
    private val entrance = Spring(0f, 0f, 150f, 0.92f)
    private val drawer = Spring(0f, 0f, 165f, 0.94f)
    private val openAnim = Spring(0f, 0f, 180f, 0.92f)
    private var openApp: LApp? = null
    private var openFrom = RectF()
    private var openLaunched = false
    private var menuApp: LApp? = null
    private var menuFrom = RectF()

    private var chargeT = -1f          // 0..1 splash life
    private var chargePct = 0
    private var chargeMins = -1L
    private var wasPlugged = false

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bmpP = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    init {
        reloadApps()
        loadPrefs()
    }

    // ---------- data ----------

    fun reloadApps() {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val list = pm.queryIntentActivities(intent, 0)
        val seen = HashSet<String>()
        val out = ArrayList<LApp>()
        for (ri in list) {
            val cn = ComponentName(ri.activityInfo.packageName, ri.activityInfo.name)
            val key = cn.flattenToString()
            if (!seen.add(key)) continue
            out.add(LApp(cn, ri.loadLabel(pm).toString(), key))
        }
        out.sortBy { it.label.lowercase(Locale.US) }
        apps = out
        loadPrefs()
        invalidate()
    }

    private fun loadPrefs() {
        val f = prefs.getString("launcher_favs", "") ?: ""
        favs = if (f.isEmpty()) apps.filter { it.comp.packageName != act.packageName }.take(16).map { it.key }.toMutableList()
               else f.split(",").filter { it.isNotEmpty() }.toMutableList()
        val d = prefs.getString("launcher_dock", "") ?: ""
        dockKeys = if (d.isEmpty()) defaultDock() else d.split(",").filter { it.isNotEmpty() }.toMutableList()
    }

    private fun defaultDock(): MutableList<String> {
        val out = ArrayList<String>()
        fun add(intent: Intent) {
            val ri = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            if (ri != null) {
                val k = ComponentName(ri.activityInfo.packageName, ri.activityInfo.name).flattenToString()
                if (k !in out) out.add(k)
            }
        }
        add(Intent(Intent.ACTION_DIAL))
        add(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING))
        add(Intent(Intent.ACTION_VIEW, Uri.parse("http://example.com")))
        add(Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE))
        for (a in apps) { if (out.size >= 4) break; if (a.key !in out) out.add(a.key) }
        return out.take(4).toMutableList()
    }

    private fun savePrefs() {
        prefs.edit().putString("launcher_favs", favs.joinToString(","))
            .putString("launcher_dock", dockKeys.joinToString(",")).apply()
    }

    private fun favApps(): List<LApp> = favs.mapNotNull { k -> apps.firstOrNull { it.key == k } }.take(16)
    private fun dockApps(): List<LApp> = dockKeys.mapNotNull { k -> apps.firstOrNull { it.key == k } }.take(4)
    private fun drawerApps(): List<LApp> =
        if (query.isEmpty()) apps else apps.filter { it.label.lowercase(Locale.US).contains(query) }

    private fun iconOf(app: LApp): Bitmap? {
        app.icon?.let { return it }
        return try {
            val d = pm.getActivityIcon(app.comp)
            val bmp = renderIcon(d, 168)
            app.icon = bmp
            bmp
        } catch (e: Throwable) { null }
    }

    private fun renderIcon(d: Drawable, size: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = size * 0.28f
        val path = android.graphics.Path().apply { addRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), r, r, android.graphics.Path.Direction.CW) }
        c.clipPath(path)
        if (d is AdaptiveIconDrawable) {
            d.background?.let { it.setBounds(0, 0, size, size); it.draw(c) }
            d.foreground?.let {
                val inset = (size * 0.16f).toInt()
                it.setBounds(-inset, -inset, size + inset, size + inset); it.draw(c)
            }
        } else {
            d.setBounds(0, 0, size, size); d.draw(c)
        }
        return bmp
    }

    // ---------- lifecycle / animation loop ----------

    fun onShown() {
        if (pendingEntrance) {
            pendingEntrance = false
            entrance.snap(0f); entrance.setTarget(1f)
        }
        kick()
    }

    fun goHome() {
        drawer.setTarget(0f)
        menuApp = null
        act.setSearchVisible(false)
        kick()
    }

    private val tick = object : Runnable {
        override fun run() {
            var again = false
            if (entrance.update(0.016f)) again = true
            if (drawer.update(0.016f)) again = true
            if (openAnim.update(0.016f)) {
                again = true
                if (!openLaunched && openAnim.value > 0.45f) { openLaunched = true; launchNow() }
                if (openAnim.value >= 0.999f) { openApp = null; openAnim.snap(0f) }
            }
            if (chargeT >= 0f) {
                chargeT += 0.016f / 7f
                if (chargeT >= 1f) chargeT = -1f else again = true
            }
            if (drawer.value > 0.55f) act.setSearchVisible(true)
            else if (drawer.value < 0.4f) act.setSearchVisible(false)
            invalidate()
            if (again) h.postDelayed(this, 16)
        }
    }

    private fun kick() { h.removeCallbacks(tick); h.post(tick) }

    fun onBattery(plugged: Boolean) {
        if (plugged && !wasPlugged) {
            val bm = act.getSystemService(BatteryManager::class.java)
            chargePct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0
            chargeMins = try { bm?.computeChargeTimeRemaining() ?: -1L } catch (e: Throwable) { -1L }
            chargeT = 0f
            kick()
        }
        wasPlugged = plugged
    }

    // ---------- launching ----------

    private fun startOpen(app: LApp, from: RectF) {
        openApp = app
        openFrom = RectF(from)
        openLaunched = false
        openAnim.snap(0f); openAnim.setTarget(1f)
        kick()
    }

    private fun launchNow() {
        val app = openApp ?: return
        try {
            val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(app.comp).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            act.startActivity(i)
        } catch (e: Throwable) {}
    }

    private fun appInfo(app: LApp) {
        try {
            act.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + app.comp.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Throwable) {}
    }

    private fun uninstall(app: LApp) {
        try {
            act.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:" + app.comp.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Throwable) {}
    }

    // ---------- drawing ----------

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        LockDesign.apply(c, width, height)
        drawWidget(c)
        drawGrid(c)
        drawDock(c)
        if (drawer.value > 0.001f) drawDrawer(c)
        if (chargeT >= 0f) drawCharging(c)
        menuApp?.let { drawMenu(c, it) }
        openApp?.let { drawOpen(c, it) }
    }

    private fun glass(c: Canvas, r: RectF, radius: Float, alpha: Int) {
        fill.color = Color.rgb(16, 16, 22); fill.alpha = alpha
        c.drawRoundRect(r, radius, radius, fill)
        stroke.color = Color.WHITE; stroke.alpha = 56; stroke.strokeWidth = 1.4f
        c.drawRoundRect(r, radius, radius, stroke)
    }

    private fun drawWidget(c: Canvas) {
        val e = ease(entrance.value)
        val rise = (1f - e) * 30f
        val r = RectF(56f, 120f + rise, 664f, 400f + rise)
        glass(c, r, 48f, (118 * e).toInt())
        val now = Calendar.getInstance()
        val date = SimpleDateFormat("EEE d MMM", Locale.US).format(now.time)
        val time = SimpleDateFormat("h:mm", Locale.US).format(now.time)
        text.color = Color.WHITE
        text.textSize = 27f; text.alpha = (200 * e).toInt()
        c.drawText(date, 110f, 202f + rise, text)
        text.textSize = 96f; text.typeface = android.graphics.Typeface.DEFAULT_BOLD; text.alpha = (255 * e).toInt()
        c.drawText(time, 104f, 322f + rise, text)
        text.typeface = android.graphics.Typeface.DEFAULT
        val bm = act.getSystemService(BatteryManager::class.java)
        val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0
        val next = PrayerCalc.next(now)
        val nextTime = String.format(Locale.US, "%d:%02d %s", (next.second / 60).let { if (it % 12 == 0) 12 else it % 12 }, next.second % 60, if (next.second / 60 >= 12) "PM" else "AM")
        text.textSize = 23f; text.alpha = (185 * e).toInt()
        c.drawText(next.first, 470f, 218f + rise, text)
        text.textSize = 34f; text.typeface = android.graphics.Typeface.DEFAULT_BOLD
        text.color = Color.rgb(150, 255, 190); text.alpha = (255 * e).toInt()
        c.drawText(nextTime, 468f, 262f + rise, text)
        text.color = Color.WHITE; text.typeface = android.graphics.Typeface.DEFAULT
        text.textSize = 23f; text.alpha = (185 * e).toInt()
        c.drawText("Battery $pct%", 470f, 330f + rise, text)
        text.alpha = 255
    }

    private fun ease(t: Float): Float { val x = t.coerceIn(0f, 1f); return 1f - (1f - x) * (1f - x) * (1f - x) }

    private fun iconCell(c: Canvas, app: LApp, x: Float, y: Float, size: Float, alpha: Int, label: Boolean) {
        val bmp = iconOf(app)
        bmpP.alpha = alpha
        if (bmp != null) c.drawBitmap(bmp, null, RectF(x, y, x + size, y + size), bmpP)
        else {
            fill.color = Color.rgb(70, 70, 80); fill.alpha = alpha
            c.drawRoundRect(RectF(x, y, x + size, y + size), size * 0.28f, size * 0.28f, fill)
        }
        if (label) {
            text.color = Color.WHITE; text.textSize = 20f; text.alpha = alpha
            text.textAlign = Paint.Align.CENTER
            val lbl = if (app.label.length > 11) app.label.take(10) + "…" else app.label
            c.drawText(lbl, x + size / 2, y + size + 27f, text)
            text.textAlign = Paint.Align.LEFT
        }
        bmpP.alpha = 255
    }

    private fun gridPos(i: Int): RectF {
        val x = 72f + (i % 4) * 156f
        val y = 470f + (i / 4) * 186f
        return RectF(x, y, x + 104f, y + 104f)
    }

    private fun drawGrid(c: Canvas) {
        val favsNow = favApps()
        for ((i, app) in favsNow.withIndex()) {
            val t = (entrance.value * 1.7f - i * 0.06f).coerceIn(0f, 1f)
            val e = ease(t)
            if (e <= 0f) continue
            val r = gridPos(i)
            r.offset(0f, (1f - e) * 52f)
            iconCell(c, app, r.left, r.top, 104f, (255 * e).toInt(), true)
        }
    }

    private fun dockPos(i: Int): RectF {
        val x = 82f + i * 156f
        return RectF(x, 1414f, x + 104f, 1518f)
    }

    private fun drawDock(c: Canvas) {
        val t = (entrance.value * 1.7f - 0.45f).coerceIn(0f, 1f)
        val e = ease(t)
        if (e <= 0f) return
        glass(c, RectF(36f, 1396f, 684f, 1536f), 44f, (46 * e).toInt())
        for ((i, app) in dockApps().withIndex()) {
            val r = dockPos(i)
            iconCell(c, app, r.left, r.top, 104f, (255 * e).toInt(), false)
        }
        // page dots
        fill.color = Color.WHITE
        for (i in 0..2) {
            fill.alpha = if (i == 0) 255 else 110
            c.drawCircle(360f + (i - 1) * 26f, 1353f, 5f, fill)
        }
        fill.alpha = 255
    }

    private fun drawDrawer(c: Canvas) {
        val v = drawer.value
        val top = 1600f - (1600f - 240f) * v
        glass(c, RectF(0f, top, 720f, 1600f), 56f, 242)
        // search pill (the real EditText sits on top of this)
        fill.color = Color.WHITE; fill.alpha = 30
        c.drawRoundRect(RectF(48f, top + 60f, 672f, top + 136f), 38f, 38f, fill)
        fill.alpha = 255
        val list = drawerApps()
        val startY = top + 200f - drawerScroll
        for ((i, app) in list.withIndex()) {
            val x = 72f + (i % 4) * 156f
            val y = startY + (i / 4) * 186f
            if (y < top + 150f || y > 1600f) continue
            iconCell(c, app, x, y, 104f, 255, true)
        }
    }

    private fun drawCharging(c: Canvas) {
        val t = chargeT
        if (t < 0.57f) {
            // splash ring for ~4s
            val e = ease((t / 0.57f).coerceIn(0f, 1f))
            fill.color = Color.BLACK; fill.alpha = (70 * e).toInt()
            c.drawRect(0f, 0f, 720f, 1600f, fill)
            val cx = 360f; val cy = 760f; val r = 120f
            stroke.color = Color.WHITE; stroke.alpha = 60; stroke.strokeWidth = 10f; stroke.strokeCap = Paint.Cap.ROUND
            c.drawCircle(cx, cy, r, stroke)
            stroke.color = Color.rgb(120, 255, 170); stroke.alpha = 255
            c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), -90f, 360f * chargePct / 100f, false, stroke)
            text.color = Color.WHITE; text.textAlign = Paint.Align.CENTER
            text.textSize = 64f; text.typeface = android.graphics.Typeface.DEFAULT_BOLD
            c.drawText("$chargePct%", cx, cy + 24f, text)
            text.typeface = android.graphics.Typeface.DEFAULT; text.textSize = 26f
            val mins = if (chargeMins > 0) " • Full in ~${chargeMins / 60000} min" else ""
            c.drawText("Charging$mins", cx, cy + r + 48f, text)
            text.textAlign = Paint.Align.LEFT
        } else {
            // settled pill for the remaining ~3s
            val a = ((1f - (t - 0.57f) / 0.43f) * 255).toInt().coerceIn(0, 255)
            glass(c, RectF(210f, 430f, 510f, 492f), 31f, (150 * a / 255))
            text.color = Color.rgb(150, 255, 190); text.textSize = 25f; text.textAlign = Paint.Align.CENTER
            text.alpha = a
            c.drawText("⚡ $chargePct%", 360f, 472f, text)
            text.textAlign = Paint.Align.LEFT; text.alpha = 255
        }
    }

    private fun drawMenu(c: Canvas, app: LApp) {
        fill.color = Color.BLACK; fill.alpha = 120
        c.drawRect(0f, 0f, 720f, 1600f, fill)
        val pinned = app.key in favs
        val items = listOf("فتح", "معلومات التطبيق", if (pinned) "إزالة من الرئيسية" else "تثبيت في الرئيسية", "حذف")
        val w = 330f; val ih = 64f
        var x = menuFrom.left; var y = menuFrom.bottom + 14f
        if (x + w > 700f) x = 700f - w
        if (y + ih * items.size > 1560f) y = menuFrom.top - ih * items.size - 14f
        glass(c, RectF(x, y, x + w, y + ih * items.size), 28f, 235)
        text.color = Color.WHITE; text.textSize = 24f
        for ((i, s) in items.withIndex()) {
            if (i == 3) text.color = Color.rgb(255, 110, 110) else text.color = Color.WHITE
            c.drawText(s, x + 26f, y + ih * i + 42f, text)
        }
        menuRect = RectF(x, y, x + w, y + ih * items.size)
        menuItems = items
    }
    private var menuRect = RectF()
    private var menuItems: List<String> = emptyList()

    private fun drawOpen(c: Canvas, app: LApp) {
        val t = ease(openAnim.value)
        val target = RectF(0f, 0f, 720f, 1600f)
        val r = RectF(
            openFrom.left + (target.left - openFrom.left) * t,
            openFrom.top + (target.top - openFrom.top) * t,
            openFrom.right + (target.right - openFrom.right) * t,
            openFrom.bottom + (target.bottom - openFrom.bottom) * t
        )
        fill.color = Color.rgb(18, 20, 26); fill.alpha = (60 + 195 * t).toInt().coerceIn(0, 255)
        c.drawRoundRect(r, 64f * (1f - t) + 8f, 64f * (1f - t) + 8f, fill)
        val bmp = iconOf(app)
        val isz = 104f + 60f * t
        bmpP.alpha = ((1f - t * 0.7f) * 255).toInt().coerceIn(0, 255)
        if (bmp != null) c.drawBitmap(bmp, null, RectF(r.centerX() - isz / 2, r.centerY() - isz / 2 - 30f, r.centerX() + isz / 2, r.centerY() + isz / 2 - 30f), bmpP)
        text.color = Color.WHITE; text.textSize = 30f; text.textAlign = Paint.Align.CENTER
        text.alpha = bmpP.alpha
        c.drawText(app.label, r.centerX(), r.centerY() + isz / 2 + 24f, text)
        text.textAlign = Paint.Align.LEFT; text.alpha = 255; bmpP.alpha = 255
    }

    // ---------- touch ----------

    private var downX = 0f; private var downY = 0f
    private var lastY = 0f
    private var downTime = 0L
    private var longFired = false
    private var draggingDrawer = false
    private var scrollVel = 0f

    private fun toDesignX(px: Float) = px * 720f / width
    private fun toDesignY(py: Float) = py * 1600f / height

    private fun hitApp(x: Float, y: Float): Pair<LApp, RectF>? {
        if (drawer.value > 0.5f) {
            val top = 240f
            val list = drawerApps()
            for ((i, app) in list.withIndex()) {
                val ix = 72f + (i % 4) * 156f
                val iy = top + 200f - drawerScroll + (i / 4) * 186f
                val r = RectF(ix, iy, ix + 104f, iy + 104f)
                if (r.contains(x, y)) return app to r
            }
            return null
        }
        for ((i, app) in dockApps().withIndex()) {
            val r = dockPos(i)
            if (r.contains(x, y)) return app to r
        }
        for ((i, app) in favApps().withIndex()) {
            val r = gridPos(i)
            if (r.contains(x, y)) return app to r
        }
        return null
    }

    private val longPress = Runnable {
        val hit = hitApp(downX, downY)
        if (hit != null && openApp == null) {
            longFired = true
            menuApp = hit.first; menuFrom = hit.second
            try { performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) } catch (e: Throwable) {}
            invalidate()
        }
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val x = toDesignX(ev.x); val y = toDesignY(ev.y)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x; downY = y; lastY = y; downTime = System.currentTimeMillis()
                longFired = false; draggingDrawer = false; scrollVel = 0f
                if (menuApp == null) h.postDelayed(longPress, 420)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = y - lastY
                if (kotlin.math.abs(y - downY) > 24f) h.removeCallbacks(longPress)
                if (menuApp != null) return true
                if (drawer.value > 0.5f) {
                    if (kotlin.math.abs(y - downY) > 18f) draggingDrawer = true
                    if (draggingDrawer) {
                        drawerScroll = (drawerScroll - dy).coerceAtLeast(0f)
                        scrollVel = -dy
                        invalidate()
                    }
                } else if (downY - y > 60f && drawer.value < 0.5f) {
                    drawer.setTarget(1f); kick()
                }
                lastY = y
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                h.removeCallbacks(longPress)
                if (menuApp != null) {
                    val app = menuApp!!
                    menuApp = null
                    if (menuRect.contains(x, y)) {
                        val idx = ((y - menuRect.top) / 64f).toInt().coerceIn(0, menuItems.size - 1)
                        when (idx) {
                            0 -> startOpen(app, menuFrom)
                            1 -> appInfo(app)
                            2 -> {
                                if (app.key in favs) favs.remove(app.key) else if (favs.size < 16) favs.add(app.key)
                                savePrefs()
                            }
                            3 -> uninstall(app)
                        }
                    }
                    invalidate()
                    return true
                }
                if (longFired) return true
                if (draggingDrawer) {
                    // fling decay
                    val fling = object : Runnable {
                        override fun run() {
                            if (kotlin.math.abs(scrollVel) < 1.5f) return
                            drawerScroll = (drawerScroll + scrollVel).coerceAtLeast(0f)
                            scrollVel *= 0.92f
                            invalidate()
                            h.postDelayed(this, 16)
                        }
                    }
                    h.post(fling)
                    return true
                }
                if (drawer.value > 0.5f && y < 240f) { goHome(); return true }
                val hit = hitApp(x, y)
                if (hit != null) startOpen(hit.first, hit.second)
                return true
            }
        }
        return true
    }

    fun onBack(): Boolean {
        if (menuApp != null) { menuApp = null; invalidate(); return true }
        if (drawer.value > 0.5f) { goHome(); return true }
        return false
    }
}
