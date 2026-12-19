package com.bhithi.assistant

import android.Manifest
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.abs

class BhiThiNotificationService : NotificationListenerService() {
    companion object {
        val recentMessages = mutableListOf<String>()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val pkg = sbn?.packageName ?: return
        if (pkg == packageName) return
        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: ""
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim() ?: ""
        if (title.isEmpty() || text.isEmpty()) return

        val appLabel = when {
            pkg.contains("whatsapp") -> "WhatsApp"
            pkg.contains("messaging") || pkg.contains("mms") || pkg.contains("sms") -> "SMS"
            pkg.contains("orca") -> "Messenger"
            else -> return
        }
        val entry = "$appLabel থেকে $title লিখেছেন: $text"
        synchronized(recentMessages) {
            if (recentMessages.firstOrNull() != entry) {
                recentMessages.add(0, entry)
                if (recentMessages.size > 10) recentMessages.removeAt(recentMessages.lastIndex)
            }
        }
    }
}

class BhiThiFloatingService : Service() {
    private var windowManager: WindowManager? = null
    private var floatingView: TextView? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startPersistentNotification()
        showFloatingBubble()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (floatingView == null) showFloatingBubble()
        return START_STICKY
    }

    private fun startPersistentNotification() {
        val channelId = "bhithi_live_channel"
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(channelId, "Bhi Thi Shortcut", NotificationManager.IMPORTANCE_LOW)
        nm.createNotificationChannel(channel)

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("auto_listen", true)
        }
        val pending = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Bhi Thi চালু আছে")
            .setContentText("কথা বলতে এখানে বা ফ্লোটিং বাটনে ট্যাপ করুন")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setContentIntent(pending)
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1001, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1001, notif)
        }
    }

    private fun showFloatingBubble() {
        if (!Settings.canDrawOverlays(this) || floatingView != null) return
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val bubble = TextView(this).apply {
            text = "🎙️"
            textSize = 24f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#2563EB"))
                setStroke(4, Color.parseColor("#93C5FD"))
            }
        }

        val params = WindowManager.LayoutParams(
            145, 145,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 450
        }

        var initialX = 0
        var initialY = 0
        var downX = 0f
        var downY = 0f

        bubble.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    downX = event.rawX
                    downY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - downX).toInt()
                    params.y = initialY + (event.rawY - downY).toInt()
                    windowManager?.updateViewLayout(bubble, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (abs(event.rawX - downX) < 15 && abs(event.rawY - downY) < 15) {
                        val i = Intent(this, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                            putExtra("auto_listen", true)
                        }
                        startActivity(i)
                    }
                    true
                }
                else -> false
            }
        }

        windowManager?.addView(bubble, params)
        floatingView = bubble
    }

    override fun onDestroy() {
        floatingView?.let { windowManager?.removeView(it) }
        floatingView = null
        super.onDestroy()
    }
}

class MainActivity : AppCompatActivity() {

    private lateinit var chatLayout: LinearLayout
    private lateinit var scrollView: ScrollView
    private lateinit var inputBox: EditText
    private lateinit var micBtn: Button
    private lateinit var voiceModeBtn: Button
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var ttsMissingBengali = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var isVoiceMode = false
    private var silentRetries = 0
    private val history = mutableListOf<Pair<String, String>>()

    private val prefs by lazy { getSharedPreferences("bhithi_prefs", Context.MODE_PRIVATE) }

    private val voiceFallbackLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
            if (!spoken.isNullOrEmpty()) handleUserMessage(spoken)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupUI()
        initVoice()
        requestNeededPermissions()

        if (prefs.getBoolean("floating_on", false) && Settings.canDrawOverlays(this)) {
            startFloatingService()
        }

        if (getApiKey().isEmpty()) {
            addBubble("স্বাগতম! আমি Bhi Thi। শুরু করতে ⚙️ সেটিংস বাটনে চাপ দিয়ে আপনার Gemini API Key সেভ করুন।", false)
        } else {
            addBubble("হ্যালো! আমি Bhi Thi। কথা বলতে '📞 লাইভ' বা '🎤' চাপুন।", false)
        }

        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(i: Intent?) {
        val shouldListen = i?.getBooleanExtra("auto_listen", false) == true ||
                i?.action == Intent.ACTION_ASSIST ||
                i?.action == Intent.ACTION_VOICE_COMMAND
        if (shouldListen) {
            isVoiceMode = true
            updateVoiceBtnUI()
            Handler(Looper.getMainLooper()).postDelayed({ startListening() }, 450)
        }
    }

    private fun setupUI() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(28, 44, 24, 24)
            setBackgroundColor(Color.parseColor("#1E293B"))
        }

        val title = TextView(this).apply {
            text = "Bhi Thi"
            textSize = 20f
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        voiceModeBtn = Button(this).apply {
            text = "📞 লাইভ"
            textSize = 13f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#334155"))
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.marginEnd = 10
            layoutParams = lp
            setOnClickListener {
                isVoiceMode = !isVoiceMode
                updateVoiceBtnUI()
                if (isVoiceMode) {
                    silentRetries = 0
                    startListening()
                } else {
                    speechRecognizer?.cancel()
                    tts?.stop()
                    micBtn.text = "🎤"
                }
            }
        }

        val settingsBtn = Button(this).apply {
            text = "⚙️ সেটিংস"
            textSize = 13f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#334155"))
            setOnClickListener { showSettingsDialog() }
        }

        header.addView(title)
        header.addView(voiceModeBtn)
        header.addView(settingsBtn)

        scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        chatLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }
        scrollView.addView(chatLayout)

        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(20, 16, 20, 24)
            setBackgroundColor(Color.parseColor("#1E293B"))
        }

        inputBox = EditText(this).apply {
            hint = "কথা বলুন বা লিখুন..."
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(28, 22, 28, 22)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        micBtn = Button(this).apply {
            text = "🎤"
            textSize = 18f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#2563EB"))
            val lp = LinearLayout.LayoutParams(130, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.marginStart = 12
            layoutParams = lp
            setOnClickListener {
                silentRetries = 0
                startListening()
            }
        }

        val sendBtn = Button(this).apply {
            text = "➤"
            textSize = 18f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#10B981"))
            val lp = LinearLayout.LayoutParams(130, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.marginStart = 12
            layoutParams = lp
            setOnClickListener {
                val txt = inputBox.text.toString().trim()
                if (txt.isNotEmpty()) {
                    inputBox.setText("")
                    handleUserMessage(txt)
                }
            }
        }

        bottomBar.addView(inputBox)
        bottomBar.addView(micBtn)
        bottomBar.addView(sendBtn)

        root.addView(header)
        root.addView(scrollView)
        root.addView(bottomBar)
        setContentView(root)
    }

    private fun updateVoiceBtnUI() {
        voiceModeBtn.text = if (isVoiceMode) "🔴 লাইভ অন" else "📞 লাইভ"
        voiceModeBtn.setBackgroundColor(Color.parseColor(if (isVoiceMode) "#DC2626" else "#334155"))
    }

    private fun addBubble(message: String, isUser: Boolean) {
        val tv = TextView(this).apply {
            text = message.replace("**", "")
            textSize = 16f
            setTextColor(Color.WHITE)
            setPadding(30, 22, 30, 22)
            background = GradientDrawable().apply {
                cornerRadius = 28f
                setColor(Color.parseColor(if (isUser) "#2563EB" else "#1E293B"))
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = if (isUser) Gravity.END else Gravity.START
                topMargin = 12
                bottomMargin = 12
                if (isUser) marginStart = 100 else marginEnd = 100
            }
            layoutParams = lp
        }
        chatLayout.addView(tv)
        scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
    }

    private fun initVoice() {
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ttsReady = true
                var res = tts?.setLanguage(Locale("bn", "BD"))
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    res = tts?.setLanguage(Locale("bn", "IN"))
                }
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    ttsMissingBengali = true
                    tts?.language = Locale.US
                }
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        if (isVoiceMode && utteranceId == "bhithi_tts") {
                            runOnUiThread {
                                Handler(Looper.getMainLooper()).postDelayed({
                                    if (isVoiceMode) startListening()
                                }, 350)
                            }
                        }
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {}
                })
            }
        }

        if (SpeechRecognizer.isRecognitionAvailable(this)) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
            speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { micBtn.text = "🔴" }
                override fun onBeginningOfSpeech() { silentRetries = 0 }
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { micBtn.text = "🎤" }
                override fun onError(error: Int) {
                    micBtn.text = "🎤"
                    if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        if (isVoiceMode && silentRetries < 2) {
                            silentRetries++
                            Handler(Looper.getMainLooper()).postDelayed({
                                if (isVoiceMode) startListening()
                            }, 500)
                        } else if (isVoiceMode) {
                            isVoiceMode = false
                            updateVoiceBtnUI()
                            Toast.makeText(this@MainActivity, "কথা শোনা যায়নি, কথা বলতে আবার 🎤 চাপুন", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        launchVoiceFallback()
                    }
                }
                override fun onResults(results: Bundle?) {
                    micBtn.text = "🎤"
                    silentRetries = 0
                    val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val spoken = list?.firstOrNull()?.trim() ?: return
                    handleUserMessage(spoken)
                }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
    }

    private fun startListening() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestNeededPermissions()
            return
        }
        tts?.stop()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }
        if (speechRecognizer != null) {
            speechRecognizer?.startListening(intent)
        } else {
            launchVoiceFallback()
        }
    }

    private fun launchVoiceFallback() {
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Bhi Thi শুনছে, বলুন...")
            }
            voiceFallbackLauncher.launch(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "ফোনে Google Voice Typing চালু করুন", Toast.LENGTH_SHORT).show()
        }
    }

    private fun speak(text: String) {
        val clean = text.replace("*", "").replace("#", "").trim()
        if (ttsReady && clean.isNotEmpty()) {
            tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "bhithi_tts")
        }
    }

    private fun handleUserMessage(userText: String) {
        addBubble(userText, true)
        val key = getApiKey()
        if (key.isEmpty()) {
            val msg = "দয়া করে ⚙️ সেটিংসে গিয়ে আপনার Gemini API Key সেভ করুন।"
            addBubble(msg, false)
            speak(msg)
            return
        }

        thread {
            val reply = callGemini(key, userText)
            val cmdRegex = Regex("<cmd>(\\{.*?\\})</cmd>", RegexOption.DOT_MATCHES_ALL)
            val match = cmdRegex.find(reply)
            val displayReply = reply.replace(cmdRegex, "").trim()

            runOnUiThread {
                val willLeaveApp = match != null && !reply.contains("\"read_messages\"")
                if (willLeaveApp && isVoiceMode) {
                    isVoiceMode = false
                    updateVoiceBtnUI()
                }
                if (displayReply.isNotEmpty()) {
                    addBubble(displayReply, false)
                    speak(displayReply)
                }
                match?.groupValues?.getOrNull(1)?.let { executeCommand(it) }
            }
        }
    }

    private fun callGemini(apiKey: String, userMsg: String): String {
        history.add("user" to userMsg)
        if (history.size > 10) history.removeAt(0)

        val sysPrompt = """
            তোমার নাম Bhi Thi (ভীথি)। তুমি ব্যবহারকারীর ব্যক্তিগত অ্যান্ড্রয়েড AI অ্যাসিস্ট্যান্ট।
            সবসময় বাংলায় সংক্ষিপ্ত, আন্তরিক ও সরাসরি উত্তর দেবে (যেহেতু তোমার উত্তর কথায় পড়ে শোনানো হয়, তাই ছোট ও সহজ বাক্যে বলবে)।
            ব্যবহারকারী যদি ফোনের কোনো কাজ করতে বলে, তবে সংক্ষিপ্ত উত্তরের একদম শেষে নিচের ফরম্যাটে একটি JSON কমান্ড দেবে:
            - সাধারণ কল করতে: <cmd>{"action":"call","target":"কন্টাক্টের নাম বা নম্বর"}</cmd>
            - WhatsApp কল করতে: <cmd>{"action":"whatsapp_call","target":"কন্টাক্টের নাম বা নম্বর"}</cmd>
            - যেকোনো অ্যাপ খুলতে: <cmd>{"action":"open_app","target":"অ্যাপের ইংরেজি বা বাংলা নাম"}</cmd>
            - নতুন মেসেজ পড়ে শোনাতে: <cmd>{"action":"read_messages"}</cmd>
            - অ্যালার্ম সেট করতে: <cmd>{"action":"set_alarm","hour":7,"minute":30,"label":"সকালের অ্যালার্ম"}</cmd>
            সাধারণ প্রশ্ন বা পরামর্শ চাইলে কোনো <cmd> দেবে না।
        """.trimIndent()

        val models = listOf("gemini-3.8-flash", "gemini-4-hydrogen", "gemini-3.5-flash-lite")
        for (model in models) {
            try {
                val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    doOutput = true
                    connectTimeout = 15000
                    readTimeout = 25000
                }

                val contentsArr = JSONArray()
                for ((role, text) in history) {
                    contentsArr.put(JSONObject().apply {
                        put("role", role)
                        put("parts", JSONArray().put(JSONObject().put("text", text)))
                    })
                }

                val body = JSONObject().apply {
                    put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sysPrompt))))
                    put("contents", contentsArr)
                }

                OutputStreamWriter(conn.outputStream).use { it.write(body.toString()) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val respStr = BufferedReader(InputStreamReader(stream)).readText()

                if (code in 200..299) {
                    val json = JSONObject(respStr)
                    val parts = json.getJSONArray("candidates").getJSONObject(0)
                        .getJSONObject("content").getJSONArray("parts")
                    val sb = StringBuilder()
                    for (i in 0 until parts.length()) {
                        val p = parts.getJSONObject(i)
                        if (!p.optBoolean("thought", false) && p.has("text")) {
                            sb.append(p.getString("text"))
                        }
                    }
                    val answer = sb.toString().trim()
                    history.add("model" to answer)
                    return answer
                } else if (code in listOf(404, 429, 500, 503)) {
                    continue
                } else {
                    return "API সমস্যা হয়েছে ($code)। আপনার API Key চেক করুন।"
                }
            } catch (e: Exception) {
                if (model == models.last()) return "নেটওয়ার্ক সমস্যা: ${e.localizedMessage}"
            }
        }
        return "সার্ভার এখন ব্যস্ত আছে, কিছুক্ষণ পর আবার বলুন।"
    }

    private fun executeCommand(jsonStr: String) {
        try {
            val obj = JSONObject(jsonStr)
            val action = obj.optString("action")
            val target = obj.optString("target")

            when (action) {
                "call" -> makePhoneCall(target)
                "whatsapp_call" -> makeWhatsAppCall(target)
                "open_app" -> openInstalledApp(target)
                "read_messages" -> readLatestMessages()
                "set_alarm" -> {
                    val hour = obj.optInt("hour", 7)
                    val min = obj.optInt("minute", 0)
                    val label = obj.optString("label", "Bhi Thi Alarm")
                    val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                        putExtra(AlarmClock.EXTRA_HOUR, hour)
                        putExtra(AlarmClock.EXTRA_MINUTES, min)
                        putExtra(AlarmClock.EXTRA_MESSAGE, label)
                    }
                    startActivity(intent)
                }
            }
        } catch (_: Exception) {}
    }

    private fun findContactNumber(nameQuery: String): String? {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val cursor = contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, null
        ) ?: return null

        cursor.use {
            val nameIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (it.moveToNext()) {
                val name = if (nameIdx >= 0) it.getString(nameIdx) ?: "" else ""
                val num = if (numIdx >= 0) it.getString(numIdx) ?: "" else ""
                if (name.contains(nameQuery, ignoreCase = true)) return num
            }
        }
        return null
    }

    private fun makePhoneCall(target: String) {
        val digits = target.filter { it.isDigit() || it == '+' }
        val number = if (digits.length >= 4) digits else findContactNumber(target)
        if (number.isNullOrEmpty()) {
            val msg = "'$target' নামে কোনো নম্বর ফোনে পাওয়া যায়নি।"
            addBubble(msg, false); speak(msg); return
        }
        val canCall = ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val intent = Intent(if (canCall) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:$number"))
        startActivity(intent)
    }

    private fun makeWhatsAppCall(target: String) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            val cursor = contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf(ContactsContract.Data._ID, ContactsContract.Data.DISPLAY_NAME, ContactsContract.Data.MIMETYPE),
                "${ContactsContract.Data.MIMETYPE} = ?",
                arrayOf("vnd.android.cursor.item/vnd.com.whatsapp.voip.call"),
                null
            )
            cursor?.use {
                val idIdx = it.getColumnIndex(ContactsContract.Data._ID)
                val nameIdx = it.getColumnIndex(ContactsContract.Data.DISPLAY_NAME)
                while (it.moveToNext()) {
                    val name = if (nameIdx >= 0) it.getString(nameIdx) ?: "" else ""
                    if (name.contains(target, ignoreCase = true)) {
                        val id = it.getLong(idIdx)
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(Uri.parse("content://com.android.contacts/data/$id"), "vnd.android.cursor.item/vnd.com.whatsapp.voip.call")
                            setPackage("com.whatsapp")
                        }
                        try { startActivity(intent); return } catch (_: Exception) {}
                    }
                }
            }
        }
        val number = findContactNumber(target)?.filter { it.isDigit() }
        if (!number.isNullOrEmpty()) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$number")))
        } else {
            openInstalledApp("WhatsApp")
        }
    }

    private fun openInstalledApp(appNameQuery: String) {
        val aliases = mapOf(
            "হোয়াটসঅ্যাপ" to "whatsapp", "হোয়াটসঅ্যাপ" to "whatsapp",
            "ইউটিউব" to "youtube", "ফেসবুক" to "facebook", "ক্যামেরা" to "camera",
            "ক্রোম" to "chrome", "সেটিংস" to "settings", "গ্যালারি" to "gallery"
        )
        val q = aliases[appNameQuery.trim()] ?: appNameQuery.trim()
        val pm = packageManager
        val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
        for (app in apps) {
            val label = pm.getApplicationLabel(app).toString()
            if (label.contains(q, ignoreCase = true)) {
                val launch = pm.getLaunchIntentForPackage(app.packageName)
                if (launch != null) {
                    startActivity(launch)
                    return
                }
            }
        }
        val msg = "'$appNameQuery' অ্যাপটি ফোনে খুঁজে পাওয়া যায়নি।"
        addBubble(msg, false); speak(msg)
    }

    private fun readLatestMessages() {
        val collected = mutableListOf<String>()
        synchronized(BhiThiNotificationService.recentMessages) {
            collected.addAll(BhiThiNotificationService.recentMessages.take(4))
        }
        if (collected.isEmpty() && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) {
            val cursor = contentResolver.query(Telephony.Sms.Inbox.CONTENT_URI, arrayOf("address", "body"), null, null, "date DESC")
            cursor?.use {
                var count = 0
                while (it.moveToNext() && count < 3) {
                    val sender = it.getString(0) ?: "অজানা"
                    val body = it.getString(1) ?: ""
                    collected.add("SMS ($sender): $body")
                    count++
                }
            }
        }
        val resultText = if (collected.isEmpty()) {
            "নতুন কোনো মেসেজ পাওয়া যায়নি। WhatsApp মেসেজ শুনতে ⚙️ সেটিংস থেকে Notification Access চালু করুন।"
        } else {
            "আপনার সর্বশেষ মেসেজগুলো হলো:\n" + collected.joinToString("\n• ", prefix = "• ")
        }
        addBubble(resultText, false)
        speak(resultText)
    }

    private fun startFloatingService() {
        val intent = Intent(this, BhiThiFloatingService::class.java)
        ContextCompat.startForegroundService(this, intent)
    }

    private fun showSettingsDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 32, 48, 16)
        }
        val keyInput = EditText(this).apply {
            hint = "এখানে Gemini API Key পেস্ট করুন"
            setText(getApiKey())
        }

        val isFloatingOn = prefs.getBoolean("floating_on", false)
        val floatingBtn = Button(this).apply {
            text = if (isFloatingOn) "🟢 ফ্লোটিং শর্টকাট বাটন: বন্ধ করুন" else "🟢 ফ্লোটিং শর্টকাট বাটন: চালু করুন"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    Toast.makeText(this@MainActivity, "Bhi Thi-এর Display over other apps চালু করুন", Toast.LENGTH_LONG).show()
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                } else {
                    val next = !prefs.getBoolean("floating_on", false)
                    prefs.edit().putBoolean("floating_on", next).apply()
                    if (next) {
                        startFloatingService()
                        text = "🟢 ফ্লোটিং শর্টকাট বাটন: বন্ধ করুন"
                    } else {
                        stopService(Intent(this@MainActivity, BhiThiFloatingService::class.java))
                        text = "🟢 ফ্লোটিং শর্টকাট বাটন: চালু করুন"
                    }
                }
            }
        }

        val assistBtn = Button(this).apply {
            text = "২. ডিফল্ট অ্যাসিস্ট্যান্ট সেট করুন"
            setOnClickListener { startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) }
        }
        val notifBtn = Button(this).apply {
            text = "৩. মেসেজ পড়ার পারমিশন (Notification)"
            setOnClickListener { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        }
        val ttsBtn = Button(this).apply {
            text = if (ttsMissingBengali) "⚠️ ৪. বাংলা ভয়েস প্যাক ডাউনলোড করুন" else "৪. ভয়েস / TTS সেটিংস চেক করুন"
            setOnClickListener {
                try {
                    startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
                } catch (_: Exception) {
                    startActivity(Intent("com.android.settings.TTS_SETTINGS"))
                }
            }
        }

        layout.addView(keyInput)
        layout.addView(floatingBtn)
        layout.addView(assistBtn)
        layout.addView(notifBtn)
        layout.addView(ttsBtn)

        AlertDialog.Builder(this)
            .setTitle("Bhi Thi সেটিংস")
            .setView(layout)
            .setPositiveButton("সেভ করুন") { _, _ ->
                prefs.edit().putString("api_key", keyInput.text.toString().trim()).apply()
                Toast.makeText(this, "API Key সেভ হয়েছে!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("বাতিল", null)
            .show()
    }

    private fun getApiKey(): String = prefs.getString("api_key", "") ?: ""

    private fun requestNeededPermissions() {
        val perms = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.READ_SMS
        )
        if (Build.VERSION.SDK_INT >= 33) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) ActivityCompat.requestPermissions(this, missing.toTypedArray(), 101)
    }

    override fun onDestroy() {
        speechRecognizer?.destroy()
        tts?.shutdown()
        super.onDestroy()
    }
}
