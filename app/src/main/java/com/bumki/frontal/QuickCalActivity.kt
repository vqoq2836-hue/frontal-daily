package com.bumki.frontal

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime

/**
 * 잠금화면 바로가기 '말로 일정': 열리자마자 마이크가 켜지고, 말하면 구글 캘린더에 바로 저장.
 * 잠금을 풀지 않아도 동작하고, 이 화면에서는 일정 추가만 할 수 있어요.
 */
class QuickCalActivity : ComponentActivity() {

    private var recognizer: SpeechRecognizer? = null
    private lateinit var status: TextView
    private lateinit var heard: TextView
    private lateinit var result: TextView
    private lateinit var btnRow: LinearLayout
    private lateinit var btnCancel: Button
    private lateinit var btnAgain: Button
    private val main = Handler(Looper.getMainLooper())
    private var savedId: Long = -1
    private var closeTask: Runnable? = null

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) listen() else showMsg("마이크 권한이 필요해요", "설정에서 범키데일리의 마이크를 허용해 주세요.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        else @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        setContentView(buildUi())
        start()
    }

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private fun buildUi(): View {
        val ink = Color.parseColor("#1F2A3A")
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#99000000"))
            setOnClickListener { finishSoon(0) }
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(22f).toInt(); setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FFFDF8")); cornerRadius = dp(26f); setStroke(dp(1.8f).toInt(), ink)
            }
            isClickable = true
        }
        fun tv(size: Float, color: String, bold: Boolean) = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size); setTextColor(Color.parseColor(color))
            typeface = Typeface.create(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }
        val head = tv(13f, "#43B489", true).apply { text = "📅 말로 일정 넣기" }
        status = tv(22f, "#1F2A3A", true).apply { text = "듣고 있어요…"; setPadding(0, dp(8f).toInt(), 0, 0) }
        heard = tv(16f, "#5E6573", false).apply { text = "예: 다음 주 월요일 3시 학부모 상담"; setPadding(0, dp(6f).toInt(), 0, 0) }
        result = tv(15f, "#1F2A3A", true).apply { visibility = View.GONE; setPadding(0, dp(10f).toInt(), 0, 0) }
        fun btn(label: String, primary: Boolean) = Button(this).apply {
            text = label; isAllCaps = false; setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(if (primary) Color.WHITE else ink)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(if (primary) "#43B489" else "#FFFDF8")); cornerRadius = dp(14f); setStroke(dp(1.6f).toInt(), ink)
            }
        }
        btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE; setPadding(0, dp(14f).toInt(), 0, 0) }
        btnCancel = btn("취소(지우기)", false)
        btnAgain = btn("다시 말하기", false)
        val btnOk = btn("확인", true)
        val lp = { LinearLayout.LayoutParams(0, dp(46f).toInt(), 1f).apply { marginEnd = dp(8f).toInt() } }
        btnRow.addView(btnCancel, lp()); btnRow.addView(btnAgain, lp())
        btnRow.addView(btnOk, LinearLayout.LayoutParams(0, dp(46f).toInt(), 1f))
        btnCancel.setOnClickListener { undo() }
        btnAgain.setOnClickListener { undo(silent = true); listen() }
        btnOk.setOnClickListener { finishSoon(0) }
        card.addView(head); card.addView(status); card.addView(heard); card.addView(result); card.addView(btnRow)
        root.addView(card, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            val m = dp(14f).toInt(); setMargins(m, m, m, dp(28f).toInt())
        })
        return root
    }

    private fun start() {
        if (!CalendarWriter.granted(this)) {
            showMsg("캘린더 권한이 아직 없어요", "범키데일리 앱의 '말해서 일정 넣기'에서 한 번 캘린더를 허용해 주세요.")
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO); return
        }
        listen()
    }

    private fun listen() {
        cancelClose()
        result.visibility = View.GONE; btnRow.visibility = View.GONE
        status.text = "듣고 있어요…"; heard.text = "예: 다음 주 월요일 3시 학부모 상담"
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            showMsg("이 폰에서 음성 인식을 쓸 수 없어요", "구글 앱의 음성 입력이 켜져 있는지 확인해 주세요."); return
        }
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { status.text = "말해 주세요 🎙" }
                override fun onBeginningOfSpeech() { status.text = "듣고 있어요…" }
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { status.text = "알아듣는 중…" }
                override fun onError(error: Int) {
                    val msg = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "못 들었어요"
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "인터넷 연결을 확인해 주세요"
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "마이크 권한이 필요해요"
                        else -> "음성 인식이 멈췄어요"
                    }
                    showMsg(msg, "아래 ‘다시 말하기’를 눌러 주세요.")
                }
                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    if (text.isBlank()) showMsg("못 들었어요", "아래 ‘다시 말하기’를 눌러 주세요.") else save(text)
                }
                override fun onPartialResults(partial: Bundle?) {
                    partial?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { if (it.isNotBlank()) heard.text = "“$it”" }
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ko-KR")
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        runCatching { recognizer?.startListening(i) }.onFailure { showMsg("음성 인식을 시작하지 못했어요", "아래 ‘다시 말하기’를 눌러 주세요.") }
    }

    private fun pickCalendar(): Long? {
        val prefs = getSharedPreferences("frontal", Context.MODE_PRIVATE)
        val list = runCatching { JSONArray(CalendarWriter.list(this)) }.getOrDefault(JSONArray())
        val saved = prefs.getLong("cal_id", -1L)
        val all = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
        all.firstOrNull { it.optLong("id") == saved }?.let { return it.optLong("id") }
        val google = all.filter { it.optString("type") == "com.google" }
        return (google.firstOrNull { it.optBoolean("primary") } ?: google.firstOrNull()
            ?: all.firstOrNull { it.optBoolean("primary") } ?: all.firstOrNull())?.optLong("id")
    }

    private fun save(text: String) {
        heard.text = "“$text”"
        val d = VoiceSchedule.parse(text, LocalDateTime.now())
        val cal = pickCalendar()
        if (cal == null) {
            showMsg("저장할 캘린더가 없어요", "폰에 구글 계정 캘린더가 연결돼 있는지 확인해 주세요."); return
        }
        val o = JSONObject().put("calendarId", cal).put("title", d.title).put("date", d.date)
            .put("allDay", d.allDay).put("start", d.start).put("end", d.end).put("location", d.location).put("remind", 30)
        val r = runCatching { JSONObject(CalendarWriter.add(this, o.toString())) }.getOrNull()
        if (r?.optBoolean("ok") == true) {
            savedId = r.optLong("id", -1)
            status.text = "저장했어요 ✓"
            result.text = d.label() + (if (d.location.isNotEmpty()) " · ${d.location}" else "")
            result.visibility = View.VISIBLE; btnRow.visibility = View.VISIBLE; btnCancel.visibility = View.VISIBLE
            // 앱을 열면 '최근 말로 넣은 일정'에 보이게 남겨 둠
            runCatching {
                val prefs = getSharedPreferences("frontal", Context.MODE_PRIVATE)
                val arr = runCatching { JSONArray(prefs.getString("quick_cal", "[]")) }.getOrDefault(JSONArray())
                arr.put(JSONObject().put("id", savedId).put("label", d.label()).put("raw", text).put("at", System.currentTimeMillis()))
                val keep = JSONArray(); for (k in maxOf(0, arr.length() - 20) until arr.length()) keep.put(arr.get(k))
                prefs.edit().putString("quick_cal", keep.toString()).apply()
            }
            finishSoon(6000)
        } else {
            val locked = (getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isDeviceLocked
            showMsg("저장하지 못했어요", if (locked) "폰을 켠 뒤 한 번도 잠금을 풀지 않았다면 먼저 잠금을 풀어 주세요." else "다시 말해 보거나 앱에서 넣어 주세요.")
        }
    }

    private fun undo(silent: Boolean = false) {
        if (savedId > 0) {
            val ok = CalendarWriter.delete(this, savedId)
            savedId = -1
            if (!silent) { status.text = if (ok) "지웠어요" else "지우지 못했어요"; result.visibility = View.GONE; btnCancel.visibility = View.GONE; finishSoon(1500) }
        } else if (!silent) finishSoon(0)
    }

    private fun showMsg(title: String, sub: String) {
        cancelClose()
        status.text = title; heard.text = sub
        result.visibility = View.GONE; btnRow.visibility = View.VISIBLE; btnCancel.visibility = View.GONE
    }

    private fun cancelClose() { closeTask?.let { main.removeCallbacks(it) }; closeTask = null }
    private fun finishSoon(ms: Long) {
        cancelClose()
        closeTask = Runnable { finish() }.also { main.postDelayed(it, ms) }
    }

    override fun onDestroy() {
        cancelClose()
        runCatching { recognizer?.destroy() }
        super.onDestroy()
    }
}
