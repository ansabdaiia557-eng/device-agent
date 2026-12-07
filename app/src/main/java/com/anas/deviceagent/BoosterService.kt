package com.anas.deviceagent

import android.app.Notification
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/**
 * The booster bubble and its panel: two overlay windows, nothing else.
 *
 * The bubble sits on the screen edge while a game is in front, the panel opens from
 * the right, and every row is one of [Booster]'s switches. No frames are drawn while
 * the panel is closed, and nothing runs at all when the service is not started.
 */
class BoosterService : Service() {

    companion object {
        @Volatile var running = false
        fun start(c: Context) {
            try { c.startForegroundService(Intent(c, BoosterService::class.java)) } catch (e: Throwable) {}
        }
        fun stop(c: Context) {
            try { c.stopService(Intent(c, BoosterService::class.java)) } catch (e: Throwable) {}
        }
    }

    private lateinit var wm: WindowManager
    private var bubble: View? = null
    private var panel: View? = null
    private val h = Handler(Looper.getMainLooper())
    private var readout: TextView? = null
    private var spark: Spark? = null
    private var counter: TextView? = null

    private val accents = intArrayOf(0xFFA88CFA.toInt(), 0xFF7FD1AE.toInt(), 0xFFFFB86B.toInt(), 0xFF7FB8FF.toInt(), 0xFFE48CB8.toInt())
    private fun accent() = accents[Booster.accent(this).coerceIn(0, accents.size - 1)]
    private fun bubbleDp() = intArrayOf(44, 52, 60)[Booster.bubbleSize(this).coerceIn(0, 2)]

    private val samples = ArrayList<Int>()

    private val pingTick = object : Runnable {
        override fun run() {
            try {
                if (Booster.isOn(this@BoosterService, "ping")) {
                    val v = Booster.pingOnce()
                    samples.add(v)
                    while (samples.size > 30) samples.removeAt(0)
                    spark?.push(v)
                }
            } catch (e: Throwable) {}
            h.postDelayed(this, 3000L)
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            try {
                counter?.text = Booster.readHz() + " · فريمات اللعبة --"
                if (Booster.isOn(this@BoosterService, "ping")) {
                    val v = Booster.pingOnce()
                    spark?.push(v)
                }
            } catch (e: Throwable) {}
            h.postDelayed(this, 2000L)
        }
    }

    private val gameRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (i?.action != GameMode.ACTION) return
            val on = i.getBooleanExtra("on", false)
            if (on && Booster.isOn(this@BoosterService, "auto")) showBubble()
            if (!on) { Booster.allOff(this@BoosterService); hidePanel(); removeBubble() }
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            if (android.os.Build.VERSION.SDK_INT >= 26)
                nm.createNotificationChannel(android.app.NotificationChannel("booster", "بوستر الألعاب", android.app.NotificationManager.IMPORTANCE_MIN))
            val n: Notification = android.app.Notification.Builder(this, "booster")
                .setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("البوستر شغال").setOngoing(true).build()
            startForeground(78, n)
        } catch (e: Throwable) {}
        try {
            registerReceiver(gameRx, IntentFilter(GameMode.ACTION))
        } catch (e: Throwable) {}
        running = true
        h.post(pingTick)
        showBubble()
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        showBubble()
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        h.removeCallbacks(ticker)
        h.removeCallbacks(pingTick)
        try { unregisterReceiver(gameRx) } catch (e: Throwable) {}
        hidePanel()
        removeBubble()
        Booster.allOff(this)
        super.onDestroy()
    }

    // ------------------------------------------------------------------ the bubble

    private fun showBubble() {
        if (bubble != null) return
        if (!Booster.bubbleOn(this)) return
        val size = dp(bubbleDp())
        val v = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xE6151720.toInt())
                setStroke(dp(2), accent())
            }
        }
        val bolt = TextView(this).apply {
            text = "⚡"
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }
        v.addView(bolt, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val lp = WindowManager.LayoutParams(
            size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(8); y = 900
        }
        var downX = 0f; var downY = 0f; var startY = 0; var moved = false
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startY = lp.y; moved = false; true }
                MotionEvent.ACTION_MOVE -> {
                    if (Math.abs(e.rawY - downY) > dp(10)) moved = true
                    lp.y = (startY + (e.rawY - downY).toInt()).coerceIn(0, 2400)
                    try { wm.updateViewLayout(v, lp) } catch (t: Throwable) {}
                    true
                }
                MotionEvent.ACTION_UP -> { if (!moved) togglePanel(); true }
                else -> false
            }
        }
        try { wm.addView(v, lp); bubble = v } catch (e: Throwable) {}
    }

    private fun removeBubble() {
        try { bubble?.let { wm.removeViewImmediate(it) } } catch (e: Throwable) {}
        bubble = null
    }

    // ------------------------------------------------------------------ the panel

    private fun togglePanel() { if (panel == null) showPanel() else hidePanel() }

    private fun hidePanel() {
        h.removeCallbacks(ticker)
        try { panel?.let { wm.removeViewImmediate(it) } } catch (e: Throwable) {}
        panel = null; readout = null; spark = null; counter = null
    }

    private fun showPanel() {
        if (panel != null) return
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(0x00000000)
            setPadding(0, 0, 0, 0)
        }
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadii = floatArrayOf(dp(26).toFloat(), dp(26).toFloat(), 0f, 0f, 0f, 0f, dp(26).toFloat(), dp(26).toFloat())
                setColor(withAlpha(0xF2101118.toInt(), Booster.alpha(this@BoosterService)))
                setStroke(dp(1), 0x33FFFFFF)
            }
            setPadding(dp(16), dp(18), dp(16), dp(12))
        }
        sheet.addView(TextView(this).apply {
            text = "البوستر"
            textSize = 19f
            typeface = Ui.tf(this@BoosterService, true)
            setTextColor(Color.WHITE)
        })
        sheet.addView(TextView(this).apply {
            text = "مفاتيح بس — كل واحد يشتغل لوحده"
            textSize = 11.5f
            typeface = Ui.tf(this@BoosterService, false)
            setTextColor(0x99FFFFFF.toInt())
            setPadding(0, dp(3), 0, dp(8))
        })

        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val quick = Booster.quickRows(this)
        if (quick.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "مفيش مفاتيح مختارة. اختار اللي يظهر هنا من التطبيق."
                textSize = 12f
                typeface = Ui.tf(this@BoosterService, false)
                setTextColor(0x99FFFFFF.toInt())
                setPadding(0, dp(14), 0, dp(6))
            })
        } else {
            quick.forEach { row -> list.addView(rowView(row)) }
        }
        scroll.addView(list)
        sheet.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // readout: the counter, and the ping line
        counter = TextView(this).apply {
            text = "—"
            textSize = 12f
            typeface = Ui.tf(this@BoosterService, false)
            setTextColor(0xCCFFFFFF.toInt())
            setPadding(0, dp(8), 0, dp(2))
        }
        sheet.addView(counter)
        spark = Spark(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(34))
            samples.toList().forEach { push(it) }
        }
        sheet.addView(spark!!)

        val allSettings = TextView(this).apply {
            text = "كل الإعدادات"
            textSize = 12.5f
            gravity = Gravity.CENTER
            typeface = Ui.tf(this@BoosterService, true)
            setTextColor(0xCCFFFFFF.toInt())
            setPadding(0, dp(9), 0, dp(9))
            setOnClickListener {
                hidePanel()
                try {
                    startActivity(Intent(this@BoosterService, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("screen", "game"))
                } catch (e: Throwable) {}
            }
        }
        sheet.addView(allSettings)
        val dolby = TextView(this).apply {
            text = "دولبي أتوموس — وضع Game"
            textSize = 12.5f
            gravity = Gravity.CENTER
            typeface = Ui.tf(this@BoosterService, true)
            setTextColor(accent())
            setPadding(0, dp(6), 0, dp(9))
            setOnClickListener {
                try {
                    startActivity(Intent(Booster.openDolby(this@BoosterService)))
                } catch (e: Throwable) {}
            }
        }
        sheet.addView(dolby)
        val offAll = TextView(this).apply {
            text = "إيقاف الكل"
            textSize = 14f
            gravity = Gravity.CENTER
            typeface = Ui.tf(this@BoosterService, true)
            setTextColor(0xFF15161C.toInt())
            background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(0xFFEDEFF5.toInt()) }
            setPadding(0, dp(11), 0, dp(11))
            setOnClickListener {
                Booster.allOff(this@BoosterService)
                hidePanel(); showPanel()
            }
        }
        sheet.addView(offAll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })

        root.addView(sheet, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val lp = WindowManager.LayoutParams(
            dp(330), ViewGroup.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; x = 0; y = 0 }
        try { wm.addView(root, lp); panel = root } catch (e: Throwable) { panel = null }
        h.post(ticker)
    }

    private fun rowView(r: Booster.Row): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(0x14FFFFFF) }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(5) }
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = r.label
            textSize = 13.5f
            typeface = Ui.tf(this@BoosterService, true)
            setTextColor(if (r.ready) Color.WHITE else 0x66FFFFFF)
        })
        if (r.hint != null) texts.addView(TextView(this).apply {
            text = r.hint
            textSize = 10.5f
            typeface = Ui.tf(this@BoosterService, false)
            setTextColor(0x77FFFFFF)
        })
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        when (r.kind) {
            Booster.KIND_READ -> {
                val v = TextView(this).apply {
                    text = "—"
                    textSize = 12f
                    setTextColor(0xAAFFFFFF.toInt())
                    typeface = Ui.tf(this@BoosterService, false)
                }
                row.addView(v)
                h.postDelayed({
                    v.text = when (r.id) {
                        "counter" -> Booster.readHz()
                        "ping" -> if (Booster.isOn(this, "ping")) "شغال" else "مقفول"
                        else -> "—"
                    }
                }, 300L)
                if (r.id == "ping") {
                    row.isClickable = true
                    row.setOnClickListener {
                        val on = !Booster.isOn(this, "ping")
                        Booster.toggle(this, "ping", on)
                        v.text = if (on) "شغال" else "مقفول"
                    }
                }
            }
            Booster.KIND_CYCLE -> {
                val v = TextView(this).apply {
                    text = Booster.cycleLabel(this@BoosterService, r.id)
                    textSize = 12f
                    setTextColor(accent())
                    typeface = Ui.tf(this@BoosterService, true)
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setStroke(dp(1), accent()) }
                    setOnClickListener {
                        Booster.cycle(this@BoosterService, r.id)
                        text = Booster.cycleLabel(this@BoosterService, r.id)
                        if (r.id == "bsize") { removeBubble(); showBubble() }
                    }
                }
                row.addView(v)
            }
            else -> {
                val sw = Switch(this).apply {
                    isChecked = Booster.isOn(this@BoosterService, r.id)
                    isEnabled = r.ready
                    setOnCheckedChangeListener { _, checked ->
                        if (r.ready) Booster.toggle(this@BoosterService, r.id, checked)
                    }
                }
                row.addView(sw)
            }
        }
        return row
    }

    private fun withAlpha(color: Int, level: Int): Int {
        val a = intArrayOf(0xB0, 0xD8, 0xF2)[level.coerceIn(0, 2)]
        return (a shl 24) or (color and 0x00FFFFFF)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    /** The ping line: the last 30 readings, one pixel column each. */
    class Spark(c: Context) : View(c) {
        private val vals = ArrayList<Int>()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 2f; color = 0xFFA88CFA.toInt() }
        fun push(v: Int) {
            vals.add(v)
            while (vals.size > 30) vals.removeAt(0)
            invalidate()
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (vals.isEmpty()) return
            val max = (vals.filter { it > 0 }.maxOrNull() ?: 100).coerceAtLeast(60).toFloat()
            val dx = width.toFloat() / 30f
            var px = 0f
            var py = height - (vals[0].coerceAtLeast(0) / max) * height
            for (i in 1 until vals.size) {
                val x = i * dx
                val y = height - (vals[i].coerceAtLeast(0) / max) * height
                canvas.drawLine(px, py, x, y, paint)
                px = x; py = y
            }
        }
    }
}
