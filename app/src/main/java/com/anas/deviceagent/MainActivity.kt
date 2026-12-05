package com.anas.deviceagent

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.WallpaperManager
import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import java.util.Calendar
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import rikka.shizuku.Shizuku

class MainActivity : Activity() {
    private lateinit var logView: TextView
    private lateinit var scroll: ScrollView
    private lateinit var status: TextView
    private lateinit var sendBtn: Button
    private lateinit var stopBtn: Button
    private var pendingLocal: String? = null
    private var pendingShell: String? = null
    private lateinit var attachBtn: Button
    private lateinit var wpStatus: TextView

    private val binderListener = Shizuku.OnBinderReceivedListener { runOnUiThread { refresh() } }
    private val deadListener = Shizuku.OnBinderDeadListener { runOnUiThread { refresh() } }
    private val permListener = Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread { refresh() } }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun buildId(): String = LockSetup.buildId(this)

    private fun field(prefs: android.content.SharedPreferences, k: String, hint: String, secret: Boolean = false) =
        EditText(this).apply {
            this.hint = hint
            if (secret) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(prefs.getString(k, "")); setSingleLine()
        }

    override fun onCreate(b: Bundle?) {
        LockSetup.cleanupOnce(applicationContext)
        super.onCreate(b)
        val prefs = getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(32), dp(12), dp(12))
            isFocusableInTouchMode = true
        }
        status = TextView(this).apply { textSize = 13f }

        // Settings panel (collapsed by default once a provider is saved)
        val base2 = field(prefs, "base2", "المزود 1 Base URL (https://api.groq.com/openai/v1)")
        val model2 = field(prefs, "model2", "Model (openai/gpt-oss-120b)")
        val key2 = field(prefs, "key2", "API key", true)
        val vmodel2 = field(prefs, "vmodel2", "موديل الصور للمزود 1 (meta-llama/llama-4-scout-17b-16e-instruct)")
        val base3 = field(prefs, "base3", "المزود 2 اختياري Base URL (https://openrouter.ai/api/v1)")
        val model3 = field(prefs, "model3", "Model")
        val key3 = field(prefs, "key3", "API key", true)
        val vmodel3 = field(prefs, "vmodel3", "موديل الصور للمزود 2 (meta-llama/llama-4-scout)")
        val saveBtn = Button(this).apply {
            text = "حفظ"
            setOnClickListener {
                prefs.edit()
                    .putString("base2", base2.text.toString().trim()).putString("model2", model2.text.toString().trim())
                    .putString("key2", key2.text.toString().trim())
                    .putString("base3", base3.text.toString().trim()).putString("model3", model3.text.toString().trim())
                    .putString("key3", key3.text.toString().trim())
                    .putString("vmodel2", vmodel2.text.toString().trim()).putString("vmodel3", vmodel3.text.toString().trim()).apply()
                Toast.makeText(this@MainActivity, "تم الحفظ", Toast.LENGTH_SHORT).show()
            }
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (prefs.getString("key2", "").isNullOrEmpty()) View.VISIBLE else View.GONE
            addView(base2); addView(model2); addView(key2); addView(vmodel2); addView(base3); addView(model3); addView(key3); addView(vmodel3)
            addView(saveBtn)
        }
        val toggle = Button(this).apply {
            text = "⚙️ إعدادات"
            setOnClickListener { panel.visibility = if (panel.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
        }
        val shzBtn = Button(this).apply {
            text = "ربط Shizuku"
            setOnClickListener {
                try {
                    if (!Sh.binderReady()) {
                        Toast.makeText(this@MainActivity, "شغّل Shizuku الأول من تطبيقه", Toast.LENGTH_LONG).show()
                        packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let { startActivity(it) }
                    } else Sh.request(7001)
                } catch (e: Throwable) {}
            }
        }
        val row1 = LinearLayout(this).apply {
            addView(toggle, LinearLayout.LayoutParams(0, -2, 1f))
            addView(shzBtn, LinearLayout.LayoutParams(0, -2, 1f))
        }
        logView = TextView(this).apply { textSize = 15f; textDirection = View.TEXT_DIRECTION_FIRST_STRONG }
        scroll = ScrollView(this).apply { addView(logView) }
        val input = EditText(this).apply {
            hint = "اكتب الأمر"
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            minLines = 1; maxLines = 4
        }
        sendBtn = Button(this).apply {
            text = "نفّذ"
            setOnClickListener {
                val goal = input.text.toString().trim()
                if (goal.isEmpty()) return@setOnClickListener
                input.setText("")
                Agent.start(this@MainActivity, goal, pendingLocal, pendingShell)
                pendingLocal = null; pendingShell = null; attachBtn.text = "📎"
                refresh()
            }
        }
        stopBtn = Button(this).apply { text = "إيقاف"; setOnClickListener { Agent.stop() } }
        val row2 = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(input, LinearLayout.LayoutParams(0, -2, 1f))
            attachBtn = Button(this@MainActivity).apply {
                text = "📎"
                setOnClickListener {
                    startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), 21)
                }
            }
            addView(attachBtn); addView(sendBtn); addView(stopBtn)
        }
        // ---- agent panel
        val agentPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        agentPanel.addView(ScrollView(this).apply { addView(panel) }, LinearLayout.LayoutParams(-1, -2))
        agentPanel.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        resCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        resText = TextView(this).apply { textSize = 14f }
        undoBtn = Button(this).apply {
            text = "تراجع"
            setOnClickListener {
                val r = Agent.undoLast(this@MainActivity)
                resText.text = r
                text = "تراجع"
                visibility = View.GONE
                refreshStudyUi()
                refreshExamRows()
                refresh()
            }
        }
        resCard.addView(resText, LinearLayout.LayoutParams(0, -2, 1f))
        resCard.addView(undoBtn)
        agentPanel.addView(resCard)
        agentPanel.addView(row2)

        // ---- terminal panel
        val termOut = TextView(this).apply { textSize = 12f; typeface = android.graphics.Typeface.MONOSPACE; setTextIsSelectable(true) }
        val termScroll = ScrollView(this).apply { addView(termOut) }
        val termIn = EditText(this).apply { hint = "ls /sdcard/Download"; setSingleLine(); setTextDirection(View.TEXT_DIRECTION_LTR) }
        fun runTerm(cmd: String) {
            if (cmd.isBlank()) return
            termOut.append("$ $cmd\n")
            Thread {
                val r = Agent.runShell(cmd, 6000)
                runOnUiThread { termOut.append(r + "\n\n"); termScroll.post { termScroll.fullScroll(View.FOCUS_DOWN) } }
            }.start()
        }
        val runBtn = Button(this).apply { text = "نفّذ"; setOnClickListener { val c = termIn.text.toString(); termIn.setText(""); runTerm(c) } }
        fun quick(label: String, cmd: String) = Button(this).apply { text = label; textSize = 11f; setOnClickListener { runTerm(cmd) } }
        val quickRow = LinearLayout(this).apply {
            addView(quick("بطارية", "dumpsys battery"), LinearLayout.LayoutParams(0, -2, 1f))
            addView(quick("ذاكرة", "cat /proc/meminfo"), LinearLayout.LayoutParams(0, -2, 1f))
            addView(quick("CPU", "top -b -n 1"), LinearLayout.LayoutParams(0, -2, 1f))
            addView(quick("تخزين", "df"), LinearLayout.LayoutParams(0, -2, 1f))
            addView(quick("تطبيقات", "pm list packages -3"), LinearLayout.LayoutParams(0, -2, 1f))
        }
        val termPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(quickRow)
            addView(termScroll, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(LinearLayout(this@MainActivity).apply {
                addView(termIn, LinearLayout.LayoutParams(0, -2, 1f)); addView(runBtn)
            })
        }

        // ---- wallpaper panel
        wpStatus = TextView(this).apply { textSize = 14f }
        val audioBtn = Button(this).apply {
            text = "1) إذن الصوت (للمؤثرات مع الإيقاع)"
            setOnClickListener { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 11) }
        }
        val chooseBtn = Button(this).apply {
            text = "2) فعّل خلفية الموسيقى"
            setOnClickListener {
                try {
                    startActivity(Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                        .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(this@MainActivity, MusicWallpaper::class.java)))
                } catch (e: Exception) {
                    try { startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)) } catch (e2: Exception) {}
                }
            }
        }
        val listenBtn = Button(this).apply {
            text = "3) وضع الغلاف الاحتياطي (إذن قراءة الميديا)"
            setOnClickListener {
                Thread {
                    var done = false
                    if (Sh.granted()) {
                        val r = Sh.exec(listOf("cmd", "notification", "allow_listener", "$packageName/$packageName.MediaListener"))
                        done = r.startsWith("exit=0")
                    }
                    runOnUiThread {
                        if (!done) try { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (e: Exception) {}
                        refresh()
                    }
                }.start()
            }
        }
        val baseBtn = Button(this).apply {
            text = "4) اجعل الصورة المرفقة (📎) أساس الخلفية"
            setOnClickListener {
                val p = pendingLocal
                if (p == null) { Toast.makeText(this@MainActivity, "ارفق صورة بزرار 📎 الأول", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                try { java.io.File(p).copyTo(java.io.File(filesDir, "wp_base.jpg"), true); Toast.makeText(this@MainActivity, "تم", Toast.LENGTH_SHORT).show() }
                catch (e: Exception) { Toast.makeText(this@MainActivity, "فشل", Toast.LENGTH_SHORT).show() }
            }
        }
        fun slider(label: String, init: Int, max: Int, apply: (WStyle, Float) -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply { text = label; textSize = 12f })
            addView(SeekBar(this@MainActivity).apply {
                this.max = max
                progress = init
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                        if (!u) return
                        val st = WStyle.load(prefs); apply(st, p / max.toFloat()); st.save(prefs)
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {}
                })
            })
        }
        val st0 = WStyle.load(prefs)
        val resetBtn = Button(this).apply {
            text = "رجّع الستايل الافتراضي (سينمائي)"
            setOnClickListener { WStyle.reset(prefs); Toast.makeText(this@MainActivity, "تم، اقفل الشاشة وافتحها", Toast.LENGTH_SHORT).show() }
        }
        fun sceneBtn(label: String, v: String) = Button(this).apply {
            text = label
            setOnClickListener {
                prefs.edit().putString("wp_scene", v).apply()
                val cur = try { WallpaperManager.getInstance(this@MainActivity).wallpaperInfo?.serviceInfo?.name } catch (e: Exception) { null }
                if (cur != null && (cur.endsWith("RingWallpaper") || cur.endsWith("LiquidWallpaper"))) pickLive(MusicWallpaper::class.java)
                else Toast.makeText(this@MainActivity, "تم، اقفل الشاشة وافتحها", Toast.LENGTH_SHORT).show()
            }
        }
        val ringBtn = Button(this).apply {
            text = "مشهد: الحلقة الزجاجية"
            setOnClickListener { pickLive(RingWallpaper::class.java) }
        }
        val lockStatus = TextView(this).apply { textSize = 13f; text = LockSetup.status(this@MainActivity) }
        val lockCb = android.widget.CheckBox(this).apply {
            text = "شاشة القفل الجديدة (iOS 26 زجاجية) مفعّلة"
            isChecked = prefs.getBoolean("lock_on", false)
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("lock_on", on).apply(); if (on) LockSetup.startService(this@MainActivity) else stopService(Intent(this@MainActivity, LockService::class.java)); Toast.makeText(this@MainActivity, if (on) "تم، اقفل الشاشة وافتحها" else "اتقفلت", Toast.LENGTH_SHORT).show() }
        }
        val studyBtn = Button(this@MainActivity)
        val pauseBtn = Button(this@MainActivity)
        studyBtnView = studyBtn
        pauseBtnView = pauseBtn
        fun refreshStudy() { refreshStudyUi() }
        fun figRow(label: String, get: () -> Int, set: (Int) -> Unit, min: Int, max: Int) = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            val t = TextView(this@MainActivity).apply { textSize = 12f; text = "$label: ${get()}%" }
            addView(t)
            addView(SeekBar(this@MainActivity).apply {
                this.max = max - min
                progress = get() - min
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, pr: Int, u: Boolean) {
                        if (!u) return
                        set(pr + min); t.text = "$label: ${get()}%"
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) { Toast.makeText(this@MainActivity, "تم، اقفل الشاشة وافتحها", Toast.LENGTH_SHORT).show() }
                })
            })
        }
        val wpPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(40))
            addView(wpStatus); addView(audioBtn); addView(chooseBtn); addView(listenBtn); addView(baseBtn)
            addView(LinearLayout(this@MainActivity).apply {
                addView(sceneBtn("مشهد: صورتي", "image"), LinearLayout.LayoutParams(0, -2, 1f))
                addView(sceneBtn("مشهد: القمر 🌙", "moon"), LinearLayout.LayoutParams(0, -2, 1f))
                addView(sceneBtn("مشهد: الأكواد", "code"), LinearLayout.LayoutParams(0, -2, 1f))
            })
            addView(ringBtn)
            addView(lockStatus)
            addView(Button(this@MainActivity).apply { text = "تحديث الحالة"; setOnClickListener { lockStatus.text = LockSetup.status(this@MainActivity) } })
            addView(lockCb)
            val photoStatus = TextView(this@MainActivity).apply {
                textSize = 13f
                text = "صورة القفل: " + UserPhoto.state(this@MainActivity)
            }
            photoStatusView = photoStatus
            val photoPrev = ImageView(this@MainActivity).apply {
                visibility = View.GONE
                adjustViewBounds = true
                setPadding(0, dp(6), 0, dp(6))
            }
            photoPreview = photoPrev
            addView(photoStatus)
            addView(Button(this@MainActivity).apply {
                text = "اختار صورة للقفل (بتقص الشخص على الموبايل)"
                setOnClickListener { pickPhoto() }
            })
            addView(Button(this@MainActivity).apply {
                text = "الصورة الأصلية (زي أول نسخة، من غير أي معالجة)"
                setOnClickListener {
                    UserPhoto.setOrig(this@MainActivity, true)
                    photoStatus.text = "صورة القفل: " + UserPhoto.state(this@MainActivity)
                    refreshPhotoPreview()
                    Toast.makeText(this@MainActivity, "رجعت للصورة الأصلية", Toast.LENGTH_SHORT).show()
                }
            })
            addView(Button(this@MainActivity).apply {
                text = "امسح صورتك وارجع للأصلية"
                setOnClickListener {
                    Toast.makeText(this@MainActivity, UserPhoto.clear(this@MainActivity).removePrefix("ok: "), Toast.LENGTH_LONG).show()
                    photoStatus.text = "صورة القفل: " + UserPhoto.state(this@MainActivity)
                    refreshPhotoPreview()
                }
            })
            addView(figRow("حجم الشخص على القفل", { Fig.pct(this@MainActivity) }, { Fig.setScale(this@MainActivity, it / 100f) }, 30, 120))
            addView(figRow("مكان الشخص (سالب = فوق)", { Fig.dyPct(this@MainActivity).toInt() }, { Fig.setDy(this@MainActivity, it / 100f) }, -20, 20))
            addView(photoPrev)
            addView(TextView(this@MainActivity).apply { text = "الشاشة الدائمة (Always-On)"; textSize = 15f; setPadding(0, dp(14), 0, 0) })
            addView(android.widget.CheckBox(this@MainActivity).apply { text = "الشاشة الدائمة مفعّلة"; isChecked = prefs.getBoolean("aod_on", true); setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("aod_on", on).apply(); Toast.makeText(this@MainActivity, "تم، اقفل الشاشة وافتحها", Toast.LENGTH_SHORT).show() } })
            addView(android.widget.CheckBox(this@MainActivity).apply { text = "الشاشة الدائمة اليدوية"; isChecked = prefs.getBoolean("aod_manual", true); setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("aod_manual", on).apply(); Toast.makeText(this@MainActivity, "تم، اقفل الشاشة وافتحها", Toast.LENGTH_SHORT).show() } })
            addView(TextView(this@MainActivity).apply { text = "الشاشة تفضل سودا وما تنوّرش مع الرسايل؛ لمسة تعرض الشاشة الدائمة، ولمسة تانية تفتح شاشة القفل"; textSize = 12f })
            addView(android.widget.CheckBox(this@MainActivity).apply { text = "إطفاء تلقائي في الجيب"; isChecked = prefs.getBoolean("aod_pocket", true); setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("aod_pocket", on).apply() } })
            addView(TextView(this@MainActivity).apply { text = "بيحس بالجيب من حساس القرب، والإضاءة بتأكد الإحساس. الظلمة لوحدها مش بتعتبر جيب، فالأوضة الضلمة مش بتنيم الشاشة، وأي لمسة أو صحيان بيرجّع الشاشة"; textSize = 12f })
            addView(android.widget.CheckBox(this@MainActivity).apply {
                text = "اعتبر الظلمة جيب (لما حساس القرب يكون بايظ): بيطفي الشاشة بعد دقيقتين ظلمة وهي سودا، وتلات دقايق والمحتوى ظاهر"
                isChecked = prefs.getBoolean("aod_dark_fallback", false)
                setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("aod_dark_fallback", on).apply(); Toast.makeText(this@MainActivity, "تم، يشتغل مع أول قفل", Toast.LENGTH_SHORT).show() }
            })
            addView(android.widget.CheckBox(this@MainActivity).apply { text = "نوم عميق للشاشة السوداء"; isChecked = prefs.getBoolean("aod_deepsleep", true); setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("aod_deepsleep", on).apply(); Toast.makeText(this@MainActivity, "تم، اقفل الشاشة وافتحها", Toast.LENGTH_SHORT).show() } })
            addView(Button(this@MainActivity).apply {
                text = "مدة النوم العميق: ${prefs.getInt("aod_deepsleep_min", 5)} دقائق"
                setOnClickListener {
                    val next = when (prefs.getInt("aod_deepsleep_min", 5)) { 1 -> 5; 5 -> 10; else -> 1 }
                    prefs.edit().putInt("aod_deepsleep_min", next).apply()
                    text = "مدة النوم العميق: $next دقائق"
                }
            })
            addView(TextView(this@MainActivity).apply { text = "بعد المدة دي الشاشة بتطفي بجد لتوفير البطارية. الصحيان بالنقر المزدوج (فعّله من إعدادات النظام: أدوات الراحة ← الإيماءات والحركة ← إيماءات إيقاف الشاشة) أو زرار الباور، وبيظهر محتوى الشاشة الدائمة الأول"; textSize = 12f })
            addView(android.widget.CheckBox(this@MainActivity).apply { text = "تنبيه أخضر عند وصول إشعار"; isChecked = prefs.getBoolean("aod_pulse", true); setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("aod_pulse", on).apply() } })
            addView(android.widget.CheckBox(this@MainActivity).apply { text = "أنميشن الشحن"; isChecked = prefs.getBoolean("charge_anim", true); setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("charge_anim", on).apply(); Toast.makeText(this@MainActivity, "تم، اقفل الشاشة وافتحها", Toast.LENGTH_SHORT).show() } })
            addView(TextView(this@MainActivity).apply { text = "تايمر المذاكرة (شاشة القفل + الشاشة الدائمة)"; textSize = 15f; setPadding(0, dp(14), 0, 0) })
            val studyDurBtn = Button(this@MainActivity).apply {
                text = "مدة الجلسة: ${StudyTimer.duration(this@MainActivity)} دقيقة (اضغط للتغيير)"
                setOnClickListener {
                    val next = when (StudyTimer.duration(this@MainActivity)) { 25 -> 45; 45 -> 60; else -> 25 }
                    StudyTimer.setDuration(this@MainActivity, next)
                    text = "مدة الجلسة: $next دقيقة (اضغط للتغيير)"
                }
            }
            studyBtn.setOnClickListener {
                val st = StudyTimer.session(this@MainActivity)
                when {
                    st == null -> StudyTimer.start(this@MainActivity, StudyTimer.duration(this@MainActivity))
                    st.running || st.paused -> StudyTimer.cancel(this@MainActivity)
                    else -> StudyTimer.dismissDone(this@MainActivity)
                }
                refreshStudy()
            }
            pauseBtn.setOnClickListener {
                val st = StudyTimer.session(this@MainActivity)
                when {
                    st == null -> {}
                    st.paused -> StudyTimer.resume(this@MainActivity)
                    st.running -> StudyTimer.pause(this@MainActivity)
                    else -> {}
                }
                refreshStudy()
            }
            refreshStudy()
            studyDurView = studyDurBtn
            addView(studyDurBtn); addView(studyBtn); addView(pauseBtn)
            addView(android.widget.CheckBox(this@MainActivity).apply {
                text = "الكبسولة تظهر على شاشة القفل (المذاكرة والامتحان وعدم الإزعاج والنوم)"
                isChecked = StudyTimer.onLock(this@MainActivity)
                setOnCheckedChangeListener { _, on -> StudyTimer.setOnLock(this@MainActivity, on); Toast.makeText(this@MainActivity, "تم، اقفل الشاشة وافتحها", Toast.LENGTH_SHORT).show() }
            })
            addView(android.widget.CheckBox(this@MainActivity).apply {
                text = "اهتزاز وإشعار لما الجلسة تخلص (لو الشاشة مش شايفاها)"
                isChecked = StudyTimer.alert(this@MainActivity)
                setOnCheckedChangeListener { _, on -> StudyTimer.setAlert(this@MainActivity, on); Toast.makeText(this@MainActivity, if (on) "تم، هنبهك لما الجلسة تخلص" else "اتقفل، مش هينبهك", Toast.LENGTH_SHORT).show() }
            })
            addView(android.widget.CheckBox(this@MainActivity).apply {
                text = "تظهر على الشاشة الدائمة (بالدقايق)"
                isChecked = StudyTimer.onAod(this@MainActivity)
                setOnCheckedChangeListener { _, on -> StudyTimer.setOnAod(this@MainActivity, on); Toast.makeText(this@MainActivity, "تم", Toast.LENGTH_SHORT).show() }
            })
            addView(TextView(this@MainActivity).apply { text = "الجلسة بتتحسب بالوقت الحقيقي، فلو قفلت الشاشة التايمر بيكمل لوحده. الكبسولة مش بتتحدث غير وهي ظاهرة، والشاشة الدائمة بتحدّثه مرة في الدقيقة. الإيقاف المؤقت والاستكمال من هنا بس، مش من شاشة القفل."; textSize = 12f })
            addView(TextView(this@MainActivity).apply { text = "الامتحانات (عدّاد في نفس الكبسولة تحت الساعة)"; textSize = 15f; setPadding(0, dp(14), 0, 0) })
            val examBox = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            examBoxView = examBox
            fun refreshExams() { refreshExamRows() }
            addView(examBox)
            addView(Button(this@MainActivity).apply {
                text = "أضف امتحان"
                setOnClickListener {
                    val input = EditText(this@MainActivity).apply { hint = "اسم الامتحان" }
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("اسم الامتحان")
                        .setView(input)
                        .setPositiveButton("التالي") { _, _ ->
                            val name = input.text.toString().trim().ifBlank { "امتحان" }
                            val cal = Calendar.getInstance()
                            DatePickerDialog(this@MainActivity, { _, y, m, d ->
                                Exams.add(this@MainActivity, name, y, m + 1, d)
                                refreshExams()
                            }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
                        }
                        .setNegativeButton("إلغاء", null)
                        .show()
                }
            })
            refreshExams()
            addView(TextView(this@MainActivity).apply { text = "الدايرة بتفضّل الشحن، بعده جلسة المذاكرة لو شغالة، بعدها جلسة خلصت، بعدها عدم الإزعاج، بعدها وضع النوم، وأخيرًا عدّاد الامتحان. لو مفيش حاجة، المكان بيفضل فاضي."; textSize = 12f })
            addView(TextView(this@MainActivity).apply { text = "وضع النوم (هلال على شاشة القفل)"; textSize = 15f; setPadding(0, dp(14), 0, 0) })
            fun fmtTime(m: Int): String {
                val hh = m / 60; val mm = m % 60
                val ap = if (hh < 12) "ص" else "م"
                val h12 = when { hh == 0 -> 12; hh > 12 -> hh - 12; else -> hh }
                return "%d:%02d %s".format(h12, mm, ap)
            }
            val sleepFrom = Button(this@MainActivity).apply {
                text = "من: " + fmtTime(prefs.getInt("sleep_from", 22 * 60))
                setOnClickListener {
                    val cur = prefs.getInt("sleep_from", 22 * 60)
                    android.app.TimePickerDialog(this@MainActivity, { _, h, m ->
                        prefs.edit().putInt("sleep_from", h * 60 + m).apply()
                        text = "من: " + fmtTime(h * 60 + m)
                        Toast.makeText(this@MainActivity, "تم", Toast.LENGTH_SHORT).show()
                    }, cur / 60, cur % 60, false).show()
                }
            }
            val sleepTo = Button(this@MainActivity).apply {
                text = "لـ: " + fmtTime(prefs.getInt("sleep_to", 7 * 60))
                setOnClickListener {
                    val cur = prefs.getInt("sleep_to", 7 * 60)
                    android.app.TimePickerDialog(this@MainActivity, { _, h, m ->
                        prefs.edit().putInt("sleep_to", h * 60 + m).apply()
                        text = "لـ: " + fmtTime(h * 60 + m)
                        Toast.makeText(this@MainActivity, "تم", Toast.LENGTH_SHORT).show()
                    }, cur / 60, cur % 60, false).show()
                }
            }
            addView(android.widget.CheckBox(this@MainActivity).apply {
                text = "وضع النوم مفعّل"
                isChecked = prefs.getBoolean("sleep_on", false)
                setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("sleep_on", on).apply(); Toast.makeText(this@MainActivity, "تم، اقفل الشاشة وافتحها", Toast.LENGTH_SHORT).show() }
            })
            addView(LinearLayout(this@MainActivity).apply {
                addView(sleepFrom, LinearLayout.LayoutParams(0, -2, 1f))
                addView(sleepTo, LinearLayout.LayoutParams(0, -2, 1f))
            })
            addView(TextView(this@MainActivity).apply { text = "عدم الإزعاج بيتقري من النظام نفسه (زي ما بتفعّله من شريط الإعدادات)، وبيتحدّث فورًا طول ما قارئ الإشعارات شغال."; textSize = 12f })
            fun aodBar(label: String, key: String, def: Int) {
                val tv = TextView(this@MainActivity).apply { text = "$label: ${prefs.getInt(key, def)}"; textSize = 13f }
                addView(tv)
                addView(android.widget.SeekBar(this@MainActivity).apply {
                    max = 23; progress = prefs.getInt(key, def)
                    setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, u: Boolean) { tv.text = "$label: $p" }
                        override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
                        override fun onStopTrackingTouch(sb: android.widget.SeekBar?) { prefs.edit().putInt(key, sb?.progress ?: def).apply() }
                    })
                })
            }
            aodBar("تبدأ الساعة", "aod_start", 7)
            aodBar("تنتهي الساعة (0 = نص الليل)", "aod_end", 0)
            fun headsUp(v: Int) {
                Thread {
                    val r = try {
                        if (!Sh.granted()) "Shizuku مش متوصل"
                        else {
                            val put = Sh.exec(listOf("settings", "put", "global", "heads_up_notifications_enabled", v.toString()), 8, 200)
                            val get = Sh.exec(listOf("settings", "get", "global", "heads_up_notifications_enabled"), 8, 100)
                            val now = get.lines().drop(1).joinToString("").trim()
                            (if (now == v.toString()) "اتسجل ✅ القيمة دلوقتي $now" else "الأمر اتنفذ بس القيمة $now ❌") + "\n" + put.take(120)
                        }
                    } catch (e: Throwable) { "فشل: ${e.javaClass.simpleName} ${e.message?.take(80)}" }
                    runOnUiThread { Toast.makeText(this@MainActivity, r, Toast.LENGTH_LONG).show() }
                }.start()
            }
            addView(Button(this@MainActivity).apply { text = "إلغاء الإشعارات العائمة (النظام)"; setOnClickListener { headsUp(0) } })
            addView(Button(this@MainActivity).apply { text = "رجّع الإشعارات العائمة"; setOnClickListener { headsUp(1) } })
            addView(Button(this@MainActivity).apply {
                text = "تفعيل شاشة القفل الجديدة (يمنح كل الأذونات)"
                setOnClickListener {
                    prefs.edit().putBoolean("lock_on", true).apply()
                    lockCb.isChecked = true
                    LockSetup.startService(this@MainActivity)
                    Thread {
                        val r = LockSetup.grant(this@MainActivity)
                        runOnUiThread {
                            Toast.makeText(this@MainActivity, r, Toast.LENGTH_LONG).show()
                            lockStatus.text = LockSetup.status(this@MainActivity)
                            if (!android.provider.Settings.canDrawOverlays(this@MainActivity)) try { startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:$packageName"))) } catch (e: Throwable) {}
                        }
                    }.start()
                }
            })
            addView(Button(this@MainActivity).apply { text = "جرّب شاشة القفل دلوقتي"; setOnClickListener { startActivity(Intent(this@MainActivity, LockActivity::class.java)) } })
            addView(Button(this@MainActivity).apply { text = "مشهد: الزجاج السائل الأسود 🖤"; setOnClickListener { pickLive(LiquidWallpaper::class.java) } })
            addView(Button(this@MainActivity).apply {
                text = "تفعيل الاستيريو الحقيقي للسائل (إذن تسجيل الصوت الداخلي)"
                setOnClickListener { startActivity(Intent(this@MainActivity, StereoActivity::class.java)) }
            })
            addView(Button(this@MainActivity).apply {
                text = "إيقاف الاستيريو الحقيقي"
                setOnClickListener { try { startService(Intent(this@MainActivity, StereoService::class.java).setAction("stop")) } catch (e: Throwable) {}; Toast.makeText(this@MainActivity, "اتوقف", Toast.LENGTH_SHORT).show() }
            })
            addView(android.widget.CheckBox(this@MainActivity).apply {
                text = "خلفية سودا لما مفيش حاجة شغالة"
                isChecked = prefs.getBoolean("wp_black_idle", true)
                setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("wp_black_idle", on).apply(); Toast.makeText(this@MainActivity, "تم، اقفل الشاشة وافتحها", Toast.LENGTH_SHORT).show() }
            })
            addView(android.widget.CheckBox(this@MainActivity).apply {
                text = "زرّين الأغنية اللي بعدها واللي قبلها (مشهد الأكواد)"
                isChecked = prefs.getBoolean("wp_skip", true)
                setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("wp_skip", on).apply(); Toast.makeText(this@MainActivity, "تم، اقفل الشاشة وافتحها", Toast.LENGTH_SHORT).show() }
            })
            addView(android.widget.CheckBox(this@MainActivity).apply {
                text = "إشعارات شيك على شاشة القفل (بدل إشعارات النظام، اقفل إشعارات القفل من الإعدادات)"
                isChecked = prefs.getBoolean("wp_lock_notifs", true)
                setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("wp_lock_notifs", on).apply(); Toast.makeText(this@MainActivity, "تم، اقفل الشاشة وافتحها", Toast.LENGTH_SHORT).show() }
            })
            addView(android.widget.CheckBox(this@MainActivity).apply {
                text = "تجريبي: إخفاء كارت الموسيقى بتاع النظام من شاشة القفل (يظهر كارت الخلفية بس)"
                isChecked = prefs.getBoolean("wp_hide_stock_media", true)
                setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("wp_hide_stock_media", on).apply(); Toast.makeText(this@MainActivity, "تم، اقفل الشاشة وشغل موسيقى", Toast.LENGTH_SHORT).show() }
            })
            addView(android.widget.CheckBox(this@MainActivity).apply {
                text = "وضع البطارية الذكي: يخفف الحركة تلقائيًا لما البطارية تقل عن 20% (كل الخلفيات)"
                isChecked = prefs.getBoolean("wp_batt_saver", true)
                setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("wp_batt_saver", on).apply(); Toast.makeText(this@MainActivity, "تم", Toast.LENGTH_SHORT).show() }
            })
            addView(android.widget.CheckBox(this@MainActivity).apply {
                text = "حافة بيضا منوّرة سايحة حوالين الكورة (الزجاج السائل)"
                isChecked = prefs.getBoolean("wp_liquid_rim", true)
                setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("wp_liquid_rim", on).apply(); Toast.makeText(this@MainActivity, "تم، اقفل الشاشة وافتحها", Toast.LENGTH_SHORT).show() }
            })
            addView(android.widget.CheckBox(this@MainActivity).apply {
                text = "حروف العنوان تطير وتتجمع (مشهد الأكواد)"
                isChecked = prefs.getBoolean("wp_fly", true)
                setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("wp_fly", on).apply(); Toast.makeText(this@MainActivity, "تم، اقفل الشاشة وافتحها", Toast.LENGTH_SHORT).show() }
            })
            addView(slider("مكان الموجات والأضواء: أفقي (الراديو)", (st0.ax * 100).toInt(), 100) { s, v -> s.ax = v })
            addView(slider("مكان الموجات والأضواء: رأسي (الراديو)", (st0.ay * 100).toInt(), 100) { s, v -> s.ay = v })
            addView(slider("شدة التأثير", ((st0.intensity - 0.3f) / 1.3f * 100).toInt(), 100) { s, v -> s.intensity = 0.3f + v * 1.3f })
            addView(resetBtn)
        }
        val wpScroll = ScrollView(this).apply { visibility = View.GONE; isFillViewport = false; addView(wpPanel) }

        fun show(i: Int) {
            agentPanel.visibility = if (i == 0) View.VISIBLE else View.GONE
            termPanel.visibility = if (i == 1) View.VISIBLE else View.GONE
            wpScroll.visibility = if (i == 2) View.VISIBLE else View.GONE
            if (i == 2) refreshStudy()
            refresh()
        }
        fun tab(label: String, i: Int) = Button(this).apply { text = label; setOnClickListener { show(i) } }
        val tabs = LinearLayout(this).apply {
            addView(tab("الوكيل", 0), LinearLayout.LayoutParams(0, -2, 1f))
            addView(tab("Terminal", 1), LinearLayout.LayoutParams(0, -2, 1f))
            addView(tab("الخلفية", 2), LinearLayout.LayoutParams(0, -2, 1f))
        }
        root.addView(status)
        root.addView(row1)
        root.addView(tabs)
        root.addView(agentPanel, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(termPanel, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(wpScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        refreshPhotoPreview()
        if (intent?.getBooleanExtra("pick_photo", false) == true) {
            window.decorView.post { pickPhoto() }
        }
        Agent.onSettingsChanged = { label, count ->
            runOnUiThread {
                resText.text = if (count > 1) "$label\n(المهمة دي عملت $count تغيير — التراجع بيرجّعهم كلهم)" else label
                undoBtn.text = if (count > 1) "تراجع عن الكل" else "تراجع"
                undoBtn.visibility = if (count > 0) View.VISIBLE else View.GONE
                resCard.visibility = View.VISIBLE
                refreshStudyUi()
                refreshExamRows()
                refresh()
            }
        }
        try {
            Shizuku.addBinderReceivedListenerSticky(binderListener)
            Shizuku.addBinderDeadListener(deadListener)
            Shizuku.addRequestPermissionResultListener(permListener)
        } catch (e: Throwable) {}
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val uri = data?.data
        if (req == 22) {
            if (res != RESULT_OK || uri == null) return
            Toast.makeText(this, "بجهّز الصورة وأقص الشخص…", Toast.LENGTH_SHORT).show()
            Thread {
                val r = UserPhoto.set(this, uri)
                runOnUiThread {
                    resText.text = r.removePrefix("ok: ").removePrefix("error: ")
                    resCard.visibility = View.VISIBLE
                    undoBtn.visibility = View.GONE
                    photoStatusView?.text = "صورة القفل: " + UserPhoto.state(this)
                    refreshPhotoPreview()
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
                runOnUiThread { attachBtn.text = "🖼✅" ; Toast.makeText(this, "الصورة اتضافت للأمر الجاي", Toast.LENGTH_SHORT).show() }
            } catch (e: Throwable) {
                runOnUiThread { Toast.makeText(this, "مقدرتش أقرا الصورة", Toast.LENGTH_SHORT).show() }
            }
        }.start()
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(code, p, r)
        refresh()
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            Shizuku.removeBinderReceivedListener(binderListener)
            Shizuku.removeBinderDeadListener(deadListener)
            Shizuku.removeRequestPermissionResultListener(permListener)
        } catch (e: Throwable) {}
    }

    override fun onResume() {
        super.onResume()
        Agent.listener = { line -> runOnUiThread { append(line) } }
        Agent.onFinished = { runOnUiThread { refresh() } }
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
        logView.text = ""
        synchronized(Agent.log) { Agent.log.forEach { append(it) } }
        refreshExamRows()
        refresh()
    }

    override fun onPause() {
        super.onPause()
        Agent.listener = null
        Agent.confirmer = null
    }

    private fun append(line: String) {
        logView.append(line + "\n\n")
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    /** Opens the gallery for the lock screen photo. The agent cannot see the gallery, so it asks for this. */
    private fun pickPhoto() {
        try {
            startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*")
                .addCategory(Intent.CATEGORY_OPENABLE), 22)
        } catch (e: Throwable) {
            Toast.makeText(this, "مقدرتش أفتح الجاليري", Toast.LENGTH_SHORT).show()
        }
    }

    /** Small preview of the result: the person layer on the same dark surface the lock uses. */
    private fun refreshPhotoPreview() {
        val iv = photoPreview ?: return
        val orig = UserPhoto.orig(this)
        if (!orig && !UserPhoto.exists(this)) { iv.visibility = View.GONE; iv.setImageDrawable(null); return }
        Thread {
            val c = (if (orig) try { android.graphics.BitmapFactory.decodeStream(assets.open("lock_cut.webp")) } catch (e: Throwable) { null }
                     else UserPhoto.cut(this)) ?: return@Thread
            val w = 200; val h = 444
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val cv = Canvas(out)
            val r = Rect(0, 0, w, h)
            val bg = if (orig) try { android.graphics.BitmapFactory.decodeStream(assets.open("lock_photo.jpg")) } catch (e: Throwable) { null }
                     else UserPhoto.bg(this)
            if (bg != null) cv.drawBitmap(bg, null, r, Paint(Paint.FILTER_BITMAP_FLAG))
            else cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(),
                Paint().apply { shader = android.graphics.LinearGradient(0f, 0f, 0f, h.toFloat(),
                    android.graphics.Color.rgb(13, 15, 19), android.graphics.Color.BLACK, android.graphics.Shader.TileMode.CLAMP) })
            cv.drawBitmap(c, null, r, Paint(Paint.FILTER_BITMAP_FLAG))
            runOnUiThread {
                iv.setImageBitmap(out)
                iv.visibility = View.VISIBLE
            }
        }.start()
    }

    private fun pickLive(c: Class<*>) {
        Toast.makeText(this, "في شاشة التفعيل اختار «الشاشة الرئيسية» بس، مش «الرئيسية والقفل»", Toast.LENGTH_LONG).show()
        try {
            startActivity(Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(this, c)))
        } catch (e: Exception) {
            try { startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)) } catch (e2: Exception) {}
        }
    }

    private var examBoxView: LinearLayout? = null
    private var photoStatusView: TextView? = null
    private lateinit var resCard: LinearLayout
    private lateinit var resText: TextView
    private lateinit var undoBtn: Button
    private var photoPreview: ImageView? = null

    /** Rebuilds the exam rows from the same store the agent writes and the capsule reads. */
    private fun refreshExamRows() {
        val box = examBoxView ?: return
        box.removeAllViews()
        val list = Exams.all(this)
        if (list.isEmpty()) {
            box.addView(TextView(this).apply { text = "مفيش امتحانات مضافة، الكبسولة بتفضل فاضية"; textSize = 13f })
        }
        list.forEachIndexed { i, e ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(Button(this).apply {
                text = "حذف"; textSize = 11f
                setOnClickListener { Exams.remove(this@MainActivity, i); refreshExamRows() }
            })
            row.addView(TextView(this).apply {
                text = "${e.name} — ${e.day}/${e.month}/${e.year}"
                textSize = 14f
                setPadding(dp(10), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            box.addView(row)
        }
    }

    private var studyDurView: Button? = null
    private var studyBtnView: Button? = null
    private var pauseBtnView: Button? = null

    /** Keeps the study buttons honest when the agent changes the timer, not the panel. */
    private fun refreshStudyUi() {
        val st = StudyTimer.session(this)
        studyBtnView?.text = when {
            st == null -> "ابدأ جلسة ${StudyTimer.duration(this)} دقيقة"
            st.running -> "جلسة شغالة · باقي ${st.clock()} — اضغط للإلغاء"
            st.paused -> "جلسة موقوفة · باقي ${st.clock()} — اضغط للمسح"
            else -> "خلصت الجلسة — اضغط للمسح"
        }
        pauseBtnView?.text = if (st != null && st.paused) "استكمال الجلسة" else "إيقاف مؤقت"
        pauseBtnView?.isEnabled = st != null && (st.running || st.paused)
        pauseBtnView?.alpha = if (pauseBtnView?.isEnabled == true) 1f else 0.4f
        studyDurView?.text = "مدة الجلسة: ${StudyTimer.duration(this)} دقيقة (اضغط للتغيير)"
    }

    private fun refresh() {
        val shz = when {
            Sh.granted() -> "✅ Shizuku"
            Sh.binderReady() -> "⚠️ Shizuku شغال بس مش مصرّح (دوس ربط Shizuku)"
            else -> "⚠️ شغّل Shizuku-Next الأول (بعد إعادة تشغيل الموبايل بيقف)"
        }
        status.text = shz + "\n" + "الإصدار " + buildId()
        stopBtn.isEnabled = Agent.running
        studyDurView?.text = "مدة الجلسة: ${StudyTimer.duration(this)} دقيقة (اضغط للتغيير)"
        val audio = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val lis = (Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: "").contains(packageName)
        wpStatus.text = (if (audio) "✅ إذن الصوت" else "⚠️ إذن الصوت ناقص") + "\n" +
            (if (lis) "✅ إذن الميديا (الغلاف)" else "ℹ️ إذن الميديا مش مفعل (احتياطي)") + "\n" +
            "الوضع الحالي: " + MusicState.mode + (if (MusicState.title.isNotBlank()) "\n🎵 " + MusicState.title else "")
    }
}
