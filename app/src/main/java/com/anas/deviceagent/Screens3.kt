package com.anas.deviceagent

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import java.util.Calendar

/**
 * Study, exams, sleep, notifications, the capsule and the photo. Same system, same
 * states: every screen says what it is doing right now, and never shows a bare hole.
 */

// ------------------------------------------------------------------ study

internal fun MainActivity.screenStudy(): View {
    val c = this
    val root = pageRoot()
    root.addView(subBar("المذاكرة", "جلسة بتتحسب بالوقت الحقيقي، وبتفضل شغالة لو قفلت الشاشة"))
    val scroll = ScrollView(c).apply { overScrollMode = View.OVER_SCROLL_NEVER }
    val body = body()
    scroll.addView(body)
    root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

    val st = StudyTimer.session(this)
    val card = Ui.card(c, 18)
    val stateLabel = Ui.txt(c,
        when {
            st == null -> "جاهز تبدأ"
            st.done -> "خلصت"
            st.paused -> "موقوفة مؤقتًا"
            else -> "شغالة"
        }, 12.5f,
        when {
            st == null -> Ui.FAINT
            st.done -> Ui.GREEN
            st.paused -> Ui.AMBER
            else -> Ui.GREEN
        }, true)
    card.addView(stateLabel)
    card.addView(Ui.space(c, 10))
    val clock = Ui.txt(c, st?.clock() ?: "${StudyTimer.duration(this)}:00", 52f, Ui.TEXT, true).apply {
        gravity = Gravity.CENTER
    }
    card.addView(clock, Ui.lpFull(c))
    card.addView(Ui.space(c, 6))
    val sub = Ui.txt(c,
        if (st == null) "مدة الجلسة ${StudyTimer.duration(this)} دقيقة" else "${st.minutes} دقيقة · باقي ${st.minutesLeft()} دقيقة",
        12.5f, Ui.DIM).apply { gravity = Gravity.CENTER }
    card.addView(sub, Ui.lpFull(c))
    card.addView(Ui.space(c, 14))

    // progress: a real bar, not decoration
    val track = Ui.bar(c, 6, Ui.A_TRACK)
    val barHost = android.widget.FrameLayout(c)
    barHost.addView(track, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6)))
    val fill = View(c).apply { background = Ui.shape(999f, Ui.GREEN, 0, 0f, c) }
    val progress = st?.progress ?: 0f
    barHost.addView(fill, android.widget.FrameLayout.LayoutParams(0, dp(6)).apply {
        gravity = Gravity.START
    })
    barHost.post {
        val w = barHost.width
        fill.layoutParams = android.widget.FrameLayout.LayoutParams((w * progress).toInt().coerceAtLeast(0), dp(6)).apply {
            gravity = Gravity.START
        }
    }
    card.addView(barHost, Ui.lpFull(c))
    body.addView(card)

    // actions
    val primaryLabel = when {
        st == null -> "ابدأ ${StudyTimer.duration(this)} دقيقة"
        st.running -> "إيقاف مؤقت"
        st.paused -> "استكمال"
        else -> "مسح الجلسة"
    }
    body.addView(Ui.primary(c, primaryLabel) {
        val s = StudyTimer.session(this)
        when {
            s == null -> StudyTimer.start(this, StudyTimer.duration(this))
            s.running -> StudyTimer.pause(this)
            s.paused -> StudyTimer.resume(this)
            else -> StudyTimer.dismissDone(this)
        }
        rebuild()
    }, lpTop(c, 12))
    if (st != null && (st.running || st.paused)) {
        body.addView(Ui.danger(c, "إلغاء الجلسة") {
            StudyTimer.cancel(this)
            rebuild()
        }, lpTop(c, 8))
    }

    body.addView(Ui.section(c, "الجلسة"))
    body.addView(Ui.row(c, "مدة الجلسة", "${StudyTimer.duration(this)} دقيقة — اضغط للتغيير") {
        val next = when (StudyTimer.duration(this)) { 25 -> 45; 45 -> 60; else -> 25 }
        StudyTimer.setDuration(this, next)
        rebuild()
    }, lpTop(c))
    body.addView(Ui.switchRow(c, "تظهر على شاشة القفل", "الكبسولة تحت الساعة", StudyTimer.onLock(this)) { on ->
        StudyTimer.setOnLock(this, on); toast("تم، اقفل الشاشة وافتحها")
    }, lpTop(c))
    body.addView(Ui.switchRow(c, "اهتزاز وإشعار لما تخلص", "لو الشاشة مش شايفاها", StudyTimer.alert(this)) { on ->
        StudyTimer.setAlert(this, on); toast(if (on) "هنبهك لما الجلسة تخلص" else "اتقفل، مش هينبهك")
    }, lpTop(c))
    body.addView(Ui.switchRow(c, "تظهر على الشاشة الدائمة", "بالدقايق", StudyTimer.onAod(this)) { on ->
        StudyTimer.setOnAod(this, on); toast("تم")
    }, lpTop(c))
    body.addView(Ui.txt(c, "الإيقاف المؤقت والاستكمال من هنا بس، مش من شاشة القفل. الكبسولة مش بتتحدث غير وهي ظاهرة.",
        11.5f, Ui.FAINT).apply { setPadding(dp(4), dp(12), dp(4), 0) }, Ui.lpFull(c))

    // live clock while the session runs and this screen is the one on top
    val handler = Handler(Looper.getMainLooper())
    val tick = object : Runnable {
        override fun run() {
            if (screenKey != "study") return
            val s = StudyTimer.session(this@screenStudy)
            clock.text = s?.clock() ?: "${StudyTimer.duration(this@screenStudy)}:00"
            if (s != null && s.running) handler.postDelayed(this, 1000)
        }
    }
    handler.postDelayed(tick, 1000)
    return root
}

// ------------------------------------------------------------------ exams

internal fun MainActivity.screenExams(): View {
    val c = this
    val root = pageRoot()
    root.addView(subBar("الامتحانات", "عدّاد في الكبسولة تحت الساعة"))
    val scroll = ScrollView(c).apply { overScrollMode = View.OVER_SCROLL_NEVER }
    val body = body()
    scroll.addView(body)
    root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

    val list = Exams.all(this)
    val next = Exams.next(this)
    val head = Ui.card(c)
    if (next == null) {
        head.addView(Ui.txt(c, "مفيش امتحانات", 16f, Ui.TEXT, true))
        head.addView(Ui.space(c, 6))
        head.addView(Ui.txt(c, "أضف أول امتحان، والكبسولة هتعرض الأقرب لوحدها.", 12.5f, Ui.DIM))
    } else {
        head.addView(Ui.txt(c, "الأقرب", 12.5f, Ui.FAINT))
        head.addView(Ui.space(c, 6))
        head.addView(Ui.txt(c, next.name, 18f, Ui.TEXT, true))
        head.addView(Ui.space(c, 4))
        head.addView(Ui.txt(c, if (next.today) "النهاردة" else "باقي ${Exams.arabic(next.days)} يوم", 13f,
            if (next.days <= 3) Ui.AMBER else Ui.DIM))
    }
    body.addView(head)

    body.addView(Ui.section(c, if (list.isEmpty()) "القائمة" else "القائمة (${list.size})"))
    examBoxView = Ui.col(c)
    body.addView(examBoxView)
    fillExamRows(examBoxView!!)

    body.addView(Ui.primary(c, "أضف امتحان") {
        val input = android.widget.EditText(this).apply { hint = "اسم الامتحان" }
        AlertDialog.Builder(this)
            .setTitle("اسم الامتحان")
            .setView(input)
            .setPositiveButton("التالي") { _, _ ->
                val name = input.text.toString().trim().ifBlank { "امتحان" }
                val cal = Calendar.getInstance()
                DatePickerDialog(this, { _, y, m, d ->
                    Exams.add(this, name, y, m + 1, d)
                    rebuild()
                }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }, lpTop(c, 14))
    if (list.isNotEmpty()) {
        body.addView(Ui.ghost(c, "قدّم الامتحانات اللي فاتت للسنة الجاية") {
            Exams.setAll(this, list.map { e ->
                val now = Calendar.getInstance()
                var y = e.year
                if (y < now.get(Calendar.YEAR) || (y == now.get(Calendar.YEAR) && e.month < now.get(Calendar.MONTH) + 1)) y += 1
                Exam(e.name, y, e.month, e.day)
            })
            toast("تم")
            rebuild()
        }, lpTop(c, 8))
    }
    return root
}

// ------------------------------------------------------------------ sleep

internal fun MainActivity.screenSleep(): View {
    val c = this
    val root = pageRoot()
    root.addView(subBar("وقت النوم", "هلال على شاشة القفل في الوقت ده"))
    val scroll = ScrollView(c).apply { overScrollMode = View.OVER_SCROLL_NEVER }
    val body = body()
    scroll.addView(body)
    root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

    body.addView(Ui.switchRow(c, "وضع النوم مفعّل", "بيشتغل من نفسه في الوقت المحدد", prefs.getBoolean("sleep_on", false)) { on ->
        prefs.edit().putBoolean("sleep_on", on).apply(); toast("تم، اقفل الشاشة وافتحها")
    })
    body.addView(Ui.row(c, "من", sleepRange().substringBefore(" – ")) {
        val cur = prefs.getInt("sleep_from", 22 * 60)
        TimePickerDialog(this, { _, h, m ->
            prefs.edit().putInt("sleep_from", h * 60 + m).apply()
            rebuild()
        }, cur / 60, cur % 60, false).show()
    }, lpTop(c, 12))
    body.addView(Ui.row(c, "لـ", sleepRange().substringAfter(" – ")) {
        val cur = prefs.getInt("sleep_to", 7 * 60)
        TimePickerDialog(this, { _, h, m ->
            prefs.edit().putInt("sleep_to", h * 60 + m).apply()
            rebuild()
        }, cur / 60, cur % 60, false).show()
    }, lpTop(c))
    body.addView(Ui.txt(c, "عدم الإزعاج بيتقري من النظام نفسه (زي ما بتفعّله من شريط الإعدادات)، وبيتحدّث فورًا طول ما قارئ الإشعارات شغال.",
        11.5f, Ui.FAINT).apply { setPadding(dp(4), dp(14), dp(4), 0) }, Ui.lpFull(c))
    return root
}

// ------------------------------------------------------------------ notifications

internal fun MainActivity.screenNotif(): View {
    val c = this
    val root = pageRoot()
    root.addView(subBar("الإشعارات", "الإشعارات العائمة بتاعة النظام"))
    val scroll = ScrollView(c).apply { overScrollMode = View.OVER_SCROLL_NEVER }
    val body = body()
    scroll.addView(body)
    root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

    val stateLine = Ui.txt(c, "بقرأ الحالة…", 13f, Ui.DIM).apply { setPadding(dp(2), dp(4), dp(2), dp(4)) }
    val card = Ui.card(c)
    card.addView(Ui.txt(c, "الإشعارات العائمة", 16f, Ui.TEXT, true))
    card.addView(Ui.space(c, 6))
    card.addView(stateLine)
    body.addView(card)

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
            runOnUiThread {
                toast(r)
                stateLine.text = "آخر محاولة: $r"
                stateLine.setTextColor(if (r.contains("✅")) Ui.GREEN else Ui.AMBER)
            }
        }.start()
    }
    fun readState() {
        Thread {
            val v = try {
                if (!Sh.granted()) null
                else Sh.exec(listOf("settings", "get", "global", "heads_up_notifications_enabled"), 8, 100)
                    .lines().drop(1).joinToString("").trim()
            } catch (e: Throwable) { null }
            runOnUiThread {
                stateLine.text = when (v) {
                    "1" -> "مفعّلة — الإشعارات بتظهر عائمة فوق الشاشة"
                    "0" -> "مقفولة — مفيش إشعارات عائمة"
                    null -> "مش قادر أقرأ الحالة (Shizuku مش متوصل)"
                    else -> "القيمة الحالية: $v"
                }
                stateLine.setTextColor(if (v == "0") Ui.GREEN else Ui.DIM)
            }
        }.start()
    }
    readState()

    body.addView(Ui.danger(c, "اقفل الإشعارات العائمة") { headsUp(0) }, lpTop(c, 12))
    body.addView(Ui.ghost(c, "رجّع الإشعارات العائمة") { headsUp(1) }, lpTop(c, 8))
    body.addView(Ui.ghost(c, "اقرأ الحالة من جديد") { readState() }, lpTop(c, 8))
    body.addView(Ui.txt(c, "الأمر بيروح للنظام على طول، والقيمة بتتقري تاني بعده عشان تتأكد إنه اتسجل فعلًا. لو Shizuku واقف مفيش حاجة هتتغير.",
        11.5f, Ui.FAINT).apply { setPadding(dp(4), dp(14), dp(4), 0) }, Ui.lpFull(c))
    return root
}

// ------------------------------------------------------------------ capsule

internal fun MainActivity.screenCapsule(): View {
    val c = this
    val root = pageRoot()
    root.addView(subBar("الكبسولة", "اللي بيتعرض تحت الساعة على القفل والشاشة الدائمة"))
    val scroll = ScrollView(c).apply { overScrollMode = View.OVER_SCROLL_NEVER }
    val body = body()
    scroll.addView(body)
    root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

    val st = StudyTimer.session(this)
    val exam = Exams.next(this)
    val now = when {
        st != null && st.running -> "جلسة مذاكرة · باقي ${st.minutesLeft()} دقيقة"
        st != null && st.done -> "جلسة خلصت"
        prefs.getBoolean("sleep_on", false) && Slot.sleepWindow(this) -> "وضع النوم"
        exam != null && exam.days <= 7 -> "امتحان ${exam.name} · باقي ${Exams.arabic(exam.days)} يوم"
        else -> "فاضية"
    }
    val card = Ui.card(c)
    card.addView(Ui.txt(c, "المعروض دلوقتي", 12.5f, Ui.FAINT))
    card.addView(Ui.space(c, 8))
    card.addView(Ui.txt(c, now, 16f, if (now == "فاضية") Ui.DIM else Ui.TEXT, true))
    body.addView(card)

    body.addView(Ui.section(c, "الظهور"))
    body.addView(Ui.switchRow(c, "على شاشة القفل", null, StudyTimer.onLock(this)) { on ->
        StudyTimer.setOnLock(this, on); toast("تم، اقفل الشاشة وافتحها")
    }, lpTop(c))
    body.addView(Ui.switchRow(c, "على الشاشة الدائمة", "بتتحدث مرة في الدقيقة", StudyTimer.onAod(this)) { on ->
        StudyTimer.setOnAod(this, on); toast("تم")
    }, lpTop(c))
    body.addView(Ui.switchRow(c, "إشعارات على القفل", "كروت زجاج بدل إشعارات النظام", prefs.getBoolean("wp_lock_notifs", true)) { on ->
        prefs.edit().putBoolean("wp_lock_notifs", on).apply(); toast("تم، اقفل الشاشة وافتحها")
    }, lpTop(c))

    body.addView(Ui.section(c, "الترتيب"))
    val order = listOf("الشحن", "جلسة مذاكرة شغالة", "جلسة خلصت", "عدم الإزعاج", "وضع النوم", "عدّاد الامتحان")
    val ord = Ui.card(c, 16)
    order.forEachIndexed { i, s ->
        val r = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        r.addView(Ui.txt(c, "${i + 1}", 12f, Ui.FAINT, true).apply {
            gravity = Gravity.CENTER
            background = Ui.shape(999f, Ui.A_TRACK, Ui.A_STROKE_SOFT, 1f, c)
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
        })
        r.addView(Ui.txt(c, s, 13.5f, Ui.TEXT).apply { setPadding(dp(10), dp(6), 0, dp(6)) })
        ord.addView(r)
    }
    ord.addView(Ui.space(c, 8))
    ord.addView(Ui.txt(c, "لو مفيش حاجة، المكان بيفضل فاضي — مفيش كبسولة فاضية بتترسم.", 11.5f, Ui.FAINT))
    body.addView(ord, lpTop(c))
    return root
}

// ------------------------------------------------------------------ photo

internal fun MainActivity.screenPhoto(): View {
    val c = this
    val root = pageRoot()
    root.addView(subBar("الصورة", "صورة القفل، وحجم الشخص ومكانه"))
    val scroll = ScrollView(c).apply { overScrollMode = View.OVER_SCROLL_NEVER }
    val body = body()
    scroll.addView(body)
    root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

    val card = Ui.card(c, 18)
    val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    val left = Ui.col(c)
    left.addView(Ui.txt(c, "الصورة الحالية", 12.5f, Ui.FAINT))
    left.addView(Ui.space(c, 6))
    photoStatusView = Ui.txt(c, UserPhoto.state(this), 13.5f, Ui.TEXT)
    left.addView(photoStatusView)
    row.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    val preview = ImageView(c).apply {
        visibility = View.GONE
        scaleType = ImageView.ScaleType.FIT_CENTER
        background = Ui.shape(18f, Ui.A_TRACK, Ui.A_STROKE_SOFT, 1f, c)
        setPadding(dp(4), dp(4), dp(4), dp(4))
    }
    photoPreview = preview
    row.addView(preview, LinearLayout.LayoutParams(dp(84), dp(186)).apply { leftMargin = dp(10) })
    card.addView(row)
    body.addView(card)
    refreshPhotoPreview()

    body.addView(Ui.primary(c, "اختار صورة للقفل") { pickPhoto() }, lpTop(c, 12))
    body.addView(Ui.ghost(c, "الصورة الأصلية زي أول نسخة") {
        UserPhoto.setOrig(this, true)
        photoStatusView?.text = UserPhoto.state(this)
        refreshPhotoPreview()
        toast("رجعت للصورة الأصلية")
    }, lpTop(c, 8))
    body.addView(Ui.danger(c, "امسح صورتك وارجع للأصلية") {
        toast(UserPhoto.clear(this).removePrefix("ok: "))
        photoStatusView?.text = UserPhoto.state(this)
        refreshPhotoPreview()
    }, lpTop(c, 8))

    body.addView(Ui.section(c, "على شاشة القفل"))
    body.addView(Ui.slider(c, "حجم الشخص", 30, 120, Fig.pct(this), { "$it%" }) { v ->
        Fig.setScale(this, v / 100f)
    }, lpTop(c))
    body.addView(Ui.slider(c, "مكان الشخص (سالب = فوق)", -20, 20, Fig.dyPct(this).toInt(), { "$it%" }) { v ->
        Fig.setDy(this, v / 100f)
    }, lpTop(c))
    body.addView(Ui.txt(c, "القص بيحصل على الموبايل، والصورة مش بتطلع منه. التغيير بيبان لما تقفل الشاشة وتفتحها.",
        11.5f, Ui.FAINT).apply { setPadding(dp(4), dp(12), dp(4), 0) }, Ui.lpFull(c))
    return root
}
