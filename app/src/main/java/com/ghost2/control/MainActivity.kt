package com.ghost2.control

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.speech.tts.UtteranceProgressListener
import android.graphics.Color
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.*
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/* Ghost2 Control: sirf owner ke liye alag app. Command dena,
   ID ban/unban, ban report + proof, kya seekha / kya kiya.
   Teeno app alag backend, alag login token. Ghost2 app ke andar
   chhupi hi rehti hai, ye app sirf owner ke phone ke liye hai. */
class MainActivity : Activity() {

    data class AppInfo(val id: String, val label: String, val base: String)

    private val apps = listOf(
        AppInfo("vybed", "VybeD", "https://vybed-api-iooovy5e7q-uc.a.run.app"),
        AppInfo("tinni", "Tinni", "https://tinni-api-iooovy5e7q-uc.a.run.app"),
        AppInfo("native", "Native", "https://native-api-iooovy5e7q-uc.a.run.app"),
    )
    private var current = apps[1]
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var statusText: TextView

    private fun token(): String =
        getSharedPreferences("ghost2", MODE_PRIVATE)
            .getString("token_" + current.id, "") ?: ""

    private fun saveToken(t: String) {
        getSharedPreferences("ghost2", MODE_PRIVATE).edit()
            .putString("token_" + current.id, t).apply()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#14101F"))
            setPadding(36, 36, 36, 36)
        }
        val title = TextView(this).apply {
            text = "Ghost2 Control"
            textSize = 24f
            setTextColor(Color.WHITE)
        }
        root.addView(title)
        statusText = TextView(this).apply {
            setTextColor(Color.parseColor("#FFD54F"))
            textSize = 14f
            setPadding(0, 8, 0, 8)
        }
        root.addView(statusText)
        // Andar se app badalne ka option (2026-12-31): upar teeno
        // app ke button hamesha dikhenge, jo chuna hai wo alag rang.
        root.addView(label("App badlo:", 13f))
        val appRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val appButtons = mutableListOf<Button>()
        for (app in apps) {
            val b = Button(this).apply {
                text = app.label
                setOnClickListener {
                    current = app
                    getSharedPreferences("ghost2", MODE_PRIVATE).edit()
                        .putString("current_app", app.id).apply()
                    for ((i, btn) in appButtons.withIndex()) {
                        btn.setBackgroundColor(
                            if (apps[i].id == current.id)
                                Color.parseColor("#7B1FA2")
                            else Color.parseColor("#333333"))
                        btn.setTextColor(Color.WHITE)
                    }
                    if (continuousVoice) startVoiceService()
                    showHome()
                }
            }
            b.setBackgroundColor(
                if (app.id == current.id) Color.parseColor("#7B1FA2")
                else Color.parseColor("#333333"))
            b.setTextColor(Color.WHITE)
            appButtons.add(b)
            appRow.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        }
        root.addView(appRow)
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this)
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        continuousVoice = getSharedPreferences("ghost2", MODE_PRIVATE)
            .getBoolean("voice_on", false)
        val filter = IntentFilter(VoiceService.ACTION_EVENT)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(voiceReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(voiceReceiver, filter)
        }
        showHome()
    }

    private fun label(text: String, size: Float = 16f): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(Color.WHITE)
            setPadding(0, 18, 0, 6)
        }

    private fun input(hint: String, password: Boolean = false): EditText =
        EditText(this).apply {
            this.hint = hint
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            if (password) inputType =
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }

    private fun actionButton(text: String, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            setOnClickListener { onClick() }
        }

    private fun showHome() {
        content.removeAllViews()
        if (token().isEmpty()) {
            statusText.text = current.label + " — login karo (owner email + password)"
            val email = input("Owner email")
            // Owner login email pehle se bhara milega (2026-12-31:
            // login nahi ho raha tha, email yaad nahi rehta).
            email.setText("mishrajii7991@gmail.com")
            val pass = input("Owner password", password = true)
            content.addView(label("Login — ek baar, teeno app ke liye"))
            content.addView(email)
            content.addView(pass)
            val showPass = CheckBox(this).apply {
                text = "Password dikhao"
                setTextColor(Color.WHITE)
                setOnCheckedChangeListener { _, checked ->
                    pass.inputType = if (checked)
                        InputType.TYPE_CLASS_TEXT or
                            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    else InputType.TYPE_CLASS_TEXT or
                        InputType.TYPE_TEXT_VARIATION_PASSWORD
                    pass.setSelection(pass.text.length)
                }
            }
            content.addView(showPass)
            content.addView(actionButton("Login") {
                statusText.text = "Login ho raha hai..."
                // Ek login, andar teeno app alag-alag login ho jayenge
                // (2026-12-31: baar baar login na karna pade).
                loginAll(email.text.toString().trim().lowercase(),
                    pass.text.toString().trim()) { doneApps, err ->
                    if (doneApps.isEmpty()) {
                        statusText.text = when (err) {
                            "unauthorized" ->
                                "Login nahi hua: email ya password galat hai"
                            "owner_auth_not_configured" ->
                                "Login nahi hua: server par login band hai"
                            else -> "Login nahi hua: $err"
                        }
                    } else {
                        statusText.text = "Login ho gaya: " +
                            doneApps.joinToString(", ")
                        showHome()
                    }
                }
            })
            return
        }
        statusText.text = current.label + " — login hai"
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val names = listOf("Chat", "Command", "Ban", "Report", "Seekha", "Phone", "Password", "Panel")
        for ((i, name) in names.withIndex()) {
            val b = Button(this).apply {
                text = name
                textSize = 11f
                setOnClickListener {
                    when (i) {
                        0 -> showChat()
                        1 -> showCommand()
                        2 -> showBan()
                        3 -> showReport()
                        4 -> showActivity()
                        5 -> showPhone()
                        6 -> showPassword()
                        else -> showPanel()
                    }
                }
            }
            tabs.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        }
        content.addView(tabs)
        content.addView(actionButton("Logout (" + current.label + ")") {
            stopVoiceService()
            saveToken("")
            showHome()
        })
        // Chat start: app khulte hi Ghost2 se baat wali chat.
        showChat()
    }

    private fun screenBody(): LinearLayout {
        // Tab ke neeche wala hissa: purana hata kar naya banao.
        while (content.childCount > 2) content.removeViewAt(2)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(body)
        return body
    }

    /* Ghost2 chat (2026-12-31): Ghost2 se baat. Likho ya voice
       se bolo (hi-IN), jawab India wali Hindi awaaz me suno. */
    private var chatInput: EditText? = null
    // Continuous voice: ek baar ON, jab tak Mr. Wrong band na kare
    // chalti rahegi. Automatic band nahi hogi, jawab khud bolegi.
    private var continuousVoice = false
    private var chatBusy = false
    private var refreshVoiceButton: (() -> Unit)? = null
    private var chatAddBubble: ((String, String) -> Unit)? = null
    private val voiceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val who = intent?.getStringExtra("who") ?: return
            val text = intent.getStringExtra("text") ?: return
            when (who) {
                "owner", "ghost" -> chatAddBubble?.invoke(who, text)
                "status" -> statusText.text = text
                "state" -> {
                    continuousVoice = text == "on"
                    refreshVoiceButton?.invoke()
                }
            }
        }
    }

    private fun showChat() {
        val body = screenBody()
        body.addView(label("Ghost2 se baat — " + current.label))
        val messagesBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        body.addView(messagesBox)
        fun addBubble(who: String, text: String) {
            // service se aaya jawab bhi yahi dikhega
            val t = label(
                (if (who == "ghost") "Ghost: " else "Mr. Wrong: ") + text, 15f)
            if (who == "ghost") {
                t.setTextColor(Color.parseColor("#B9F6CA"))
                t.setOnClickListener {
                    if (continuousVoice) speakViaService(text)
                    else speakHindi(text)
                }
            }
            messagesBox.addView(t)
        }
        chatAddBubble = { who, text -> addBubble(who, text) }
        api("GET", "/api/ghost2/chat/history?limit=50", null) { json, err ->
            if (err != null) {
                addBubble("ghost", "Purani chat nahi aayi: $err")
                return@api
            }
            val msgs = json!!.optJSONArray("messages")
            if (msgs == null || msgs.length() == 0) {
                addBubble("ghost",
                    "Mr. Wrong, mai Ghost hu. Bolo, kya baat hai?")
            }
            for (i in 0 until (msgs?.length() ?: 0)) {
                val m = msgs!!.getJSONObject(i)
                addBubble(m.optString("role"), m.optString("text"))
            }
        }
        val msg = input("Ghost2 ko likho")
        chatInput = msg
        body.addView(msg)
        fun sendText(raw: String) {
            val text = raw.trim()
            if (text.isEmpty() || chatBusy) return
            chatBusy = true
            addBubble("owner", text)
            msg.setText("")
            statusText.text = "Ghost soch rahi hai..."
            api("POST", "/api/ghost2/chat",
                JSONObject().put("text", text)) { json, err ->
                chatBusy = false
                if (err != null) {
                    addBubble("ghost", "Jawab nahi aaya: $err")
                    statusText.text = if (continuousVoice)
                        "Voice ON — sun rahi hu, bolo"
                    else current.label + " — login hai"
                } else {
                    val reply = json!!.optString("reply")
                    addBubble("ghost", reply)
                    // Har jawab voice me aayega, automatic.
                    if (continuousVoice) {
                        statusText.text = "Ghost bol rahi hai..."
                        speakViaService(reply)
                    } else {
                        statusText.text = current.label + " — login hai"
                        speakHindi(reply)
                    }
                }
            }
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(actionButton("Bhejo") {
            sendText(msg.text.toString())
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val voiceButton = actionButton("") {}
        fun refreshVoice() {
            voiceButton.text = if (continuousVoice)
                "Voice band karo" else "Voice ON karo (ek baar)"
        }
        refreshVoiceButton = { refreshVoice() }
        voiceButton.setOnClickListener {
            if (continuousVoice) {
                stopVoiceService()
                statusText.text = current.label + " — login hai"
            } else {
                continuousVoice = true
                refreshVoice()
                getSharedPreferences("ghost2", MODE_PRIVATE).edit()
                    .putString("current_app", current.id).apply()
                if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(
                        Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(
                        arrayOf(Manifest.permission.POST_NOTIFICATIONS), 80)
                }
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                    statusText.text = "Mic ki permission do, phir voice chalegi"
                    requestPermissions(
                        arrayOf(Manifest.permission.RECORD_AUDIO), 79)
                } else {
                    statusText.text = "Voice ON — sun rahi hu, bolo"
                    startVoiceService()
                }
            }
        }
        refreshVoice()
        row.addView(voiceButton, LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(row)
        body.addView(label(
            "Voice ek baar ON karo — phir har baar button nahi. " +
                "Dusra app khula ho tab bhi background me chalegi. " +
                "Ghost khud sunegi, har jawab Hindi voice me bolegi, " +
                "phir khud sunne lagegi. Automatic band nahi hogi — " +
                "band tum karoge tabhi band hogi.", 12f))
        // Har jawab voice me aayega, isliye OFF wala toggle nahi hai.
        body.addView(label("Har jawab voice me aayega.", 12f))
        body.addView(label(
            "Ghost ke jawab par touch karo to phir sunegi (Hindi awaaz).", 12f))
    }

    private fun showCommand() {
        val body = screenBody()
        body.addView(label("Ghost2 ko command do — " + current.label))
        body.addView(label(
            "Turant chalta hai: ban <ID>, unban <ID>, seekha: <baat>. " +
                "Baaki command record ho jata hai.", 13f))
        val cmd = input("Command likho")
        val out = label("", 15f)
        body.addView(cmd)
        body.addView(actionButton("Command bhejo") {
            api("POST", "/api/ghost2/command/command",
                JSONObject().put("text", cmd.text.toString())) { json, err ->
                out.text = err ?: json!!.optString("reply")
                if (err == null) cmd.setText("")
            }
        })
        body.addView(out)
        api("GET", "/api/ghost2/command/status", null) { json, err ->
            if (err == null && json != null) {
                statusText.text = current.label +
                    " | active ban: " + json.optInt("active_bans") +
                    " | command: " + json.optInt("commands_done") +
                    " | seekha: " + json.optInt("lessons_learned") +
                    " | app problem: " + json.optInt("app_problems")
            }
        }
    }

    private fun showBan() {
        val body = screenBody()
        body.addView(label("ID Ban / Unban — " + current.label))
        val id = input("User ID")
        val reason = input("Wajah (ban ke liye)")
        val out = label("", 15f)
        body.addView(id)
        body.addView(reason)
        body.addView(actionButton("ID Ban karo (permanent)") {
            api("POST", "/api/ghost2/command/ban", JSONObject()
                .put("user_id", id.text.toString().trim())
                .put("reason", reason.text.toString().trim())) { json, err ->
                out.text = when {
                    err != null -> "Ban nahi laga: $err"
                    json!!.optString("full_ban_error").isNotEmpty() ->
                        "Chat/voice ban lag gaya. Poori ID ban gateway se nahi lagi: " +
                            json.optString("full_ban_error")
                    else -> "ID " + json.optString("user_id") + " ban ho gayi (permanent)."
                }
            }
        })
        body.addView(actionButton("ID Unban karo") {
            api("POST", "/api/ghost2/command/unban", JSONObject()
                .put("user_id", id.text.toString().trim())) { json, err ->
                out.text = if (err != null) "Unban nahi hua: $err"
                else "ID " + json!!.optString("user_id") + " ka ban hata diya."
            }
        })
        body.addView(out)
    }

    private fun fmtTime(ms: Long): String =
        if (ms <= 0) "-" else SimpleDateFormat("dd MMM, hh:mm a", Locale.ENGLISH)
            .format(Date(ms))

    private fun showReport() {
        val body = screenBody()
        body.addView(label("Ban Report + Proof — " + current.label))
        val out = label("Load ho raha hai...", 14f)
        body.addView(out)
        api("GET", "/api/ghost2/command/bans?limit=50", null) { json, err ->
            if (err != null) {
                out.text = "Report nahi aayi: $err"
                return@api
            }
            val bans = json!!.optJSONArray("bans")
            val sb = StringBuilder()
            sb.append("Active ban: ").append(json.optInt("active_count")).append("\n")
            sb.append(json.optString("proof_note")).append("\n\n")
            if (bans == null || bans.length() == 0) sb.append("Koi ban record nahi.")
            for (i in 0 until (bans?.length() ?: 0)) {
                val b = bans!!.getJSONObject(i)
                val proof = b.optJSONObject("proof") ?: JSONObject()
                sb.append(if (b.optBoolean("active")) "● ACTIVE " else "○ khatam ")
                sb.append(b.optString("kind")).append(" ban")
                val uid = b.optString("user_id")
                sb.append(" | ID: ").append(
                    if (uid.isNotEmpty() && uid != "null") uid
                    else "#" + b.optString("user_hash_short"))
                if (b.optBoolean("permanent")) sb.append(" | permanent")
                else if (!b.isNull("until")) sb.append(" | kab tak: ")
                    .append(fmtTime(b.optLong("until")))
                sb.append("\n  proof: rule=").append(proof.optString("rule"))
                sb.append(", source=").append(proof.optString("source"))
                val room = proof.optString("room_id")
                if (room.isNotEmpty()) sb.append(", room=").append(room)
                sb.append(", kitni baar=").append(proof.optInt("count"))
                sb.append("\n  pehli baar: ").append(fmtTime(proof.optLong("first_at")))
                sb.append(" | aakhri: ").append(fmtTime(proof.optLong("last_at")))
                sb.append("\n\n")
            }
            out.text = sb.toString()
        }
    }

    private fun showActivity() {
        val body = screenBody()
        body.addView(label("Ghost2 ne kya seekha / kya kiya — " + current.label))
        val lesson = input("Nayi seekh likho (yaad rahegi)")
        body.addView(lesson)
        body.addView(actionButton("Seekha do") {
            api("POST", "/api/ghost2/command/learn", JSONObject()
                .put("lesson", lesson.text.toString())) { _, err ->
                if (err == null) showActivity()
                else statusText.text = "Seekh nahi gayi: $err"
            }
        })
        val out = label("Load ho raha hai...", 14f)
        body.addView(out)
        api("GET", "/api/ghost2/command/activity?limit=50", null) { json, err ->
            if (err != null) {
                out.text = "List nahi aayi: $err"
                return@api
            }
            val sb = StringBuilder()
            val skills = json!!.optJSONArray("skills")
            sb.append("Seekhe hue kaam:\n")
            for (i in 0 until (skills?.length() ?: 0)) {
                sb.append("• ").append(skills!!.getJSONObject(i).optString("label"))
                    .append("\n")
            }
            sb.append("\nSeekha / Kiya (naye pehle):\n\n")
            val items = json.optJSONArray("activity")
            if (items == null || items.length() == 0) sb.append("Abhi kuch nahi.")
            for (i in 0 until (items?.length() ?: 0)) {
                val a = items!!.getJSONObject(i)
                sb.append(if (a.optString("type") == "seekha") "SEEKHA " else "KIYA ")
                sb.append(fmtTime(a.optLong("at"))).append("\n")
                sb.append(a.optString("text")).append("\n")
                val result = a.optString("result")
                if (result.isNotEmpty()) sb.append("→ ").append(result).append("\n")
                sb.append("\n")
            }
            out.text = sb.toString()
        }
    }


    /* Phone bridge: owner permission se phone ke apps. Reply
       draft pehle dikhta hai, approve ke baad hi jata hai.
       Voice: India wali Hindi (hi-IN) sunna + bolna. */
    private var tts: TextToSpeech? = null
    private var voiceDraftInput: EditText? = null

    private var ttsOnDone: (() -> Unit)? = null

    private fun speakHindi(text: String, onDone: (() -> Unit)? = null) {
        if (text.isBlank()) { onDone?.invoke(); return }
        ttsOnDone = onDone
        fun speakNow() {
            val hindi = Locale("hi", "IN")
            tts?.language = hindi
            try {
                val voice = tts?.voices?.firstOrNull {
                    it.locale.language == "hi" &&
                        it.locale.country == "IN"
                } ?: tts?.voices?.firstOrNull {
                    it.locale.language == "hi" }
                if (voice != null) tts?.voice = voice
            } catch (e: Exception) {}
            tts?.setSpeechRate(1.0f)
            tts?.setPitch(1.0f)
            tts?.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) {
                        runOnUiThread {
                            val cb = ttsOnDone; ttsOnDone = null
                            cb?.invoke()
                        }
                    }
                    @Deprecated("deprecated")
                    override fun onError(id: String?) {
                        runOnUiThread {
                            val cb = ttsOnDone; ttsOnDone = null
                            cb?.invoke()
                        }
                    }
                })
            val r = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null,
                "ghost2-" + System.currentTimeMillis())
            if (r == TextToSpeech.ERROR) {
                val cb = ttsOnDone; ttsOnDone = null; cb?.invoke()
            }
        }
        if (tts == null) {
            tts = TextToSpeech(this) { status ->
                runOnUiThread {
                    if (status == TextToSpeech.SUCCESS) speakNow()
                    else {
                        val cb = ttsOnDone; ttsOnDone = null; cb?.invoke()
                    }
                }
            }
        } else speakNow()
    }

    /* Continuous voice service control: asal sunna-bolna
       VoiceService me hai, isliye dusra app khula ho tab bhi
       background me chalti hai. */
    private fun startVoiceService() {
        getSharedPreferences("ghost2", MODE_PRIVATE).edit()
            .putBoolean("voice_on", true)
            .putString("current_app", current.id).apply()
        val i = Intent(this, VoiceService::class.java)
            .setAction(VoiceService.ACTION_START)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i)
        else startService(i)
    }

    private fun stopVoiceService() {
        continuousVoice = false
        getSharedPreferences("ghost2", MODE_PRIVATE).edit()
            .putBoolean("voice_on", false).apply()
        try {
            startService(Intent(this, VoiceService::class.java)
                .setAction(VoiceService.ACTION_STOP))
        } catch (e: Exception) {}
        refreshVoiceButton?.invoke()
    }

    private fun speakViaService(text: String) {
        try {
            startService(Intent(this, VoiceService::class.java)
                .setAction(VoiceService.ACTION_SPEAK)
                .putExtra("text", text))
        } catch (e: Exception) {
            speakHindi(text)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 79 && continuousVoice) {
            if (grantResults.firstOrNull() ==
                PackageManager.PERMISSION_GRANTED) {
                statusText.text = "Voice ON — sun rahi hu, bolo"
                startVoiceService()
            } else {
                continuousVoice = false
                refreshVoiceButton?.invoke()
                statusText.text =
                    "Mic permission nahi mili — Voice ON karke permission do"
            }
        }
    }

    override fun onDestroy() {
        // App band ho tab bhi voice service chalti rahegi.
        try { unregisterReceiver(voiceReceiver) } catch (e: Exception) {}
        try { tts?.shutdown() } catch (e: Exception) {}
        tts = null
        super.onDestroy()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 77 && resultCode == RESULT_OK) {
            val said = data?.getStringArrayListExtra(
                RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
            voiceDraftInput?.setText(said)
            statusText.text = "Voice draft ready — sun kar approve karo"
        }
        if (requestCode == 78 && resultCode == RESULT_OK) {
            val said = data?.getStringArrayListExtra(
                RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
            chatInput?.setText(said)
            statusText.text = "Voice likh gaya — Bhejo dabao"
        }
    }

    private fun showPhone() {
        val body = screenBody()
        val prefs = getSharedPreferences("ghost2", MODE_PRIVATE)
        body.addView(label("Phone Bridge — " + current.label))
        body.addView(label(
            "1) Accessibility settings me Ghost2 Phone Bridge ON karo. " +
                "2) Yahan bridge ON karo. Password/OTP/paisa band hai. " +
                "Reply draft approve ke baad hi jayega.", 13f))
        val out = label("", 14f)
        body.addView(actionButton("Accessibility settings kholo") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        val toggle = actionButton("") {}
        fun refreshToggle() {
            toggle.text = if (prefs.getBoolean("bridge_on", false))
                "Bridge ON hai — band karo" else "Bridge OFF hai — ON karo"
        }
        toggle.setOnClickListener {
            val nowOn = !prefs.getBoolean("bridge_on", false)
            prefs.edit().putBoolean("bridge_on", nowOn)
                .putString("current_app", current.id).apply()
            refreshToggle()
            statusText.text = if (nowOn) "Bridge ON" else "Bridge OFF"
        }
        refreshToggle()
        body.addView(toggle)
        val pkg = input("App package (jaise com.whatsapp)")
        body.addView(pkg)
        body.addView(actionButton("App kholo") {
            api("POST", "/api/ghost2/phone/command", JSONObject()
                .put("action", "open_app")
                .put("params", JSONObject()
                    .put("package", pkg.text.toString().trim()))) { _, err ->
                out.text = err ?: "Command gaya — app khul raha hoga"
            }
        })
        body.addView(actionButton("Screen padho") {
            api("POST", "/api/ghost2/phone/command", JSONObject()
                .put("action", "read_screen")
                .put("params", JSONObject())) { _, err ->
                out.text = err ?: "Command gaya — result niche status me"
            }
        })
        body.addView(label("Reply draft (approve bina nahi jayega)"))
        val draft = input("Reply likho ya voice se bolo")
        voiceDraftInput = draft
        body.addView(draft)
        body.addView(actionButton("Voice se bolo (Hindi)") {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Reply bolo")
            try { startActivityForResult(intent, 77) }
            catch (e: Exception) { out.text = "Voice nahi chala: " + e.message }
        })
        body.addView(actionButton("Draft suno (Hindi awaaz)") {
            speakHindi(draft.text.toString())
        })
        body.addView(actionButton("Draft banao") {
            api("POST", "/api/ghost2/phone/draft", JSONObject()
                .put("text", draft.text.toString().trim())
                .put("kind", "voice")) { _, err ->
                if (err == null) { draft.setText(""); showPhone() }
                else out.text = "Draft nahi bana: $err"
            }
        })
        body.addView(out)
        val draftsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        body.addView(draftsBox)
        api("GET", "/api/ghost2/phone/drafts", null) { json, err ->
            if (err != null) { out.text = "Draft list nahi aayi: $err"; return@api }
            val drafts = json!!.optJSONArray("drafts")
            if (drafts == null || drafts.length() == 0) {
                draftsBox.addView(label("Koi draft pending nahi.", 14f))
            }
            for (i in 0 until (drafts?.length() ?: 0)) {
                val d = drafts!!.getJSONObject(i)
                val text = d.optString("text")
                draftsBox.addView(label("DRAFT: $text", 15f))
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                row.addView(actionButton("Suno") { speakHindi(text) },
                    LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(actionButton("Approve + bhejo") {
                    api("POST", "/api/ghost2/phone/draft/decide", JSONObject()
                        .put("draft_id", d.optString("draft_id"))
                        .put("approve", true)) { _, e2 ->
                        if (e2 == null) showPhone()
                        else out.text = "Approve nahi hua: $e2"
                    }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(actionButton("Reject") {
                    api("POST", "/api/ghost2/phone/draft/decide", JSONObject()
                        .put("draft_id", d.optString("draft_id"))
                        .put("approve", false)) { _, e2 ->
                        if (e2 == null) showPhone()
                        else out.text = "Reject nahi hua: $e2"
                    }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                draftsBox.addView(row)
            }
        }
        api("GET", "/api/ghost2/phone/status", null) { json, err ->
            if (err == null && json != null) {
                val recent = json.optJSONArray("recent")
                val sb = StringBuilder()
                sb.append("Phone: ")
                    .append(if (json.optBoolean("phone_seen")) "juda hai" else "nahi juda")
                    .append(" | bridge: ")
                    .append(if (json.optBoolean("bridge_on")) "ON" else "OFF")
                    .append(" | app: ").append(json.optString("current_package"))
                    .append("\n")
                for (i in 0 until (recent?.length() ?: 0)) {
                    val r = recent!!.getJSONObject(i)
                    sb.append(r.optString("action")).append(": ")
                        .append(r.optString("status"))
                    val res = r.optString("result")
                    if (res.isNotEmpty()) sb.append(" — ").append(res.take(300))
                    sb.append("\n")
                }
                out.text = sb.toString()
            }
        }
    }



    /* Owner Panel app ke andar (2026-12-31): Treasury + Manage,
       teeno app alag — upar se app badlo, wahi app ka panel. */
    private fun showPanel() {
        content.removeAllViews()
        statusText.text = current.label + " Owner Panel"
        val out = label("", 13f)
        fun show(json: JSONObject?, err: String?) {
            out.text = if (err != null) "Error: $err"
                else json.toString()
        }
        fun key() = "panel-" + System.currentTimeMillis() + "-" +
            (1000..9999).random()
        fun confirm(title: String, run: () -> Unit) {
            android.app.AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(current.label + " me ye kaam pakka karna hai?")
                .setPositiveButton("Haan") { _, _ -> run() }
                .setNegativeButton("Nahi", null).show()
        }
        // Treasury
        content.addView(label("Treasury — " + current.label, 20f))
        val bal = label("Balance: ...", 18f)
        content.addView(bal)
        fun loadBal() {
            api("GET", "/api/owner/treasury", null) { json, err ->
                bal.text = if (err != null) "Balance nahi mila: $err"
                    else "Balance: " + json!!.optLong("balance") + " coins"
            }
        }
        loadBal()
        content.addView(actionButton("Balance refresh") { loadBal() })
        val adjAmt = input("Amount (add / deduct)")
        content.addView(adjAmt)
        content.addView(actionButton("Treasury me add") {
            confirm("Treasury add") {
                api("POST", "/api/owner/treasury/adjust", JSONObject()
                    .put("delta", adjAmt.text.toString().trim().toLongOrNull() ?: 0)
                    .put("idempotency_key", key())) { j, e -> show(j, e); loadBal() }
            }
        })
        content.addView(actionButton("Treasury se deduct") {
            confirm("Treasury deduct") {
                api("POST", "/api/owner/treasury/adjust", JSONObject()
                    .put("delta", -(adjAmt.text.toString().trim().toLongOrNull() ?: 0))
                    .put("idempotency_key", key())) { j, e -> show(j, e); loadBal() }
            }
        })
        val sendId = input("User ID (coins bhejne ke liye)")
        val sendAmt = input("Amount")
        val sendType = input("Wallet type: normal / coinseller / merchant")
        sendType.setText("normal")
        content.addView(sendId); content.addView(sendAmt)
        content.addView(sendType)
        content.addView(actionButton("ID ko coins bhejo") {
            confirm("Coins bhejo") {
                api("POST", "/api/owner/treasury/transfer", JSONObject()
                    .put("to_user_id", sendId.text.toString().trim())
                    .put("amount", sendAmt.text.toString().trim().toLongOrNull() ?: 0)
                    .put("wallet_type", sendType.text.toString().trim())
                    .put("idempotency_key", key())) { j, e -> show(j, e); loadBal() }
            }
        })
        content.addView(actionButton("ID se coins wapas lo") {
            confirm("Coins wapas") {
                api("POST", "/api/owner/treasury/withdraw", JSONObject()
                    .put("from_user_id", sendId.text.toString().trim())
                    .put("amount", sendAmt.text.toString().trim().toLongOrNull() ?: 0)
                    .put("wallet_type", sendType.text.toString().trim())
                    .put("idempotency_key", key())) { j, e -> show(j, e); loadBal() }
            }
        })
        content.addView(actionButton("ID ki history") {
            api("GET", "/api/owner/treasury/history?user_id=" +
                java.net.URLEncoder.encode(sendId.text.toString().trim(), "UTF-8"),
                null) { j, e -> show(j, e) }
        })
        // Manage
        content.addView(label("Manage — " + current.label, 20f))
        val uId = input("User ID")
        content.addView(uId)
        content.addView(actionButton("ID ki jaankari") {
            api("GET", "/api/owner/user-detail?user_id=" +
                java.net.URLEncoder.encode(uId.text.toString().trim(), "UTF-8"),
                null) { j, e -> show(j, e) }
        })
        val uName = input("Naya naam")
        content.addView(uName)
        content.addView(actionButton("Naam badlo") {
            api("POST", "/api/owner/user-manage", JSONObject()
                .put("user_id", uId.text.toString().trim())
                .put("display_name", uName.text.toString().trim()))
                { j, e -> show(j, e) }
        })
        val uVip = input("VIP level 0-18")
        content.addView(uVip)
        content.addView(actionButton("VIP set karo") {
            api("POST", "/api/owner/user-manage", JSONObject()
                .put("user_id", uId.text.toString().trim())
                .put("vip_level", uVip.text.toString().trim().toIntOrNull() ?: 0))
                { j, e -> show(j, e) }
        })
        content.addView(actionButton("Ban") {
            confirm("Ban") {
                api("POST", "/api/owner/user-manage", JSONObject()
                    .put("user_id", uId.text.toString().trim())
                    .put("banned", true)) { j, e -> show(j, e) }
            }
        })
        content.addView(actionButton("Unban") {
            api("POST", "/api/owner/user-manage", JSONObject()
                .put("user_id", uId.text.toString().trim())
                .put("banned", false)) { j, e -> show(j, e) }
        })
        val wAmt = input("Wallet amount")
        val wAsset = input("coins ya diamonds")
        wAsset.setText("coins")
        content.addView(wAmt); content.addView(wAsset)
        content.addView(actionButton("Wallet me add") {
            confirm("Wallet add") {
                api("POST", "/api/owner/wallet-adjust", JSONObject()
                    .put("user_id", uId.text.toString().trim())
                    .put("asset", wAsset.text.toString().trim())
                    .put("delta", wAmt.text.toString().trim().toLongOrNull() ?: 0)
                    .put("idempotency_key", key())) { j, e -> show(j, e) }
            }
        })
        content.addView(actionButton("Wallet se deduct") {
            confirm("Wallet deduct") {
                api("POST", "/api/owner/wallet-adjust", JSONObject()
                    .put("user_id", uId.text.toString().trim())
                    .put("asset", wAsset.text.toString().trim())
                    .put("delta", -(wAmt.text.toString().trim().toLongOrNull() ?: 0))
                    .put("idempotency_key", key())) { j, e -> show(j, e) }
            }
        })
        val uPos = input("Position: normal / coinseller / merchant")
        uPos.setText("normal")
        content.addView(uPos)
        content.addView(actionButton("Position set karo") {
            confirm("Position") {
                api("POST", "/api/owner/position", JSONObject()
                    .put("user_id", uId.text.toString().trim())
                    .put("position", uPos.text.toString().trim())
                    .put("idempotency_key", key())) { j, e -> show(j, e) }
            }
        })
        content.addView(out)
    }

    /* Password change/reset (2026-12-31): purana password dekar
       naya set karo, teeno app me ek saath badal jayega. */
    private fun showPassword() {
        content.removeAllViews()
        statusText.text = "Password badlo — teeno app me ek saath"
        val email = input("Owner email")
        email.setText("mishrajii7991@gmail.com")
        val cur = input("Purana password", password = true)
        val newPw = input("Naya password", password = true)
        val confirm = input("Naya password phir se", password = true)
        content.addView(label("Password change / reset"))
        content.addView(email)
        content.addView(cur)
        content.addView(newPw)
        content.addView(confirm)
        content.addView(actionButton("Password badal do") {
            if (newPw.text.toString().trim().length < 6) {
                statusText.text = "Naya password kam se kam 6 akshar ka rakho"
                return@actionButton
            }
            if (newPw.text.toString().trim() !=
                confirm.text.toString().trim()) {
                statusText.text = "Dono naya password ek jaise nahi hain"
                return@actionButton
            }
            statusText.text = "Password badal raha hai..."
            changePasswordAll(email.text.toString().trim().lowercase(),
                cur.text.toString().trim(),
                newPw.text.toString().trim()) { doneApps, err ->
                statusText.text = if (doneApps.isEmpty())
                    "Password nahi badla: " +
                        if (err == "unauthorized")
                            "purana password galat hai" else "$err"
                else "Password badal gaya: " + doneApps.joinToString(", ") +
                    ". Ab naye password se login hoga."
            }
        })
    }

    private fun changePasswordAll(email: String, currentPw: String,
        newPw: String, done: (List<String>, String?) -> Unit) {
        thread {
            val doneApps = mutableListOf<String>()
            var lastErr: String? = null
            for (app in apps) {
                try {
                    val tok = getSharedPreferences("ghost2", MODE_PRIVATE)
                        .getString("token_" + app.id, "") ?: ""
                    val conn = URL(app.base +
                        "/api/ghost2/command/change-password")
                        .openConnection() as HttpURLConnection
                    conn.requestMethod = "POST"
                    conn.connectTimeout = 15000
                    conn.readTimeout = 20000
                    conn.setRequestProperty("X-App-Id", app.id)
                    conn.setRequestProperty("x-owner-session", tok)
                    conn.setRequestProperty("Content-Type", "application/json")
                    conn.doOutput = true
                    val body = JSONObject().put("email", email)
                        .put("current_password", currentPw)
                        .put("new_password", newPw).toString()
                    conn.outputStream.use { it.write(body.toByteArray()) }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream
                        else conn.errorStream
                    val text = BufferedReader(InputStreamReader(stream))
                        .readText()
                    val json = try { JSONObject(text) }
                        catch (e: Exception) { JSONObject() }
                    if (code in 200..299 && json.optBoolean("ok")) {
                        doneApps.add(app.label)
                    } else {
                        lastErr = json.optString("error", "HTTP $code")
                    }
                } catch (e: Exception) {
                    lastErr = e.message ?: "network error"
                }
            }
            runOnUiThread { done(doneApps, lastErr) }
        }
    }

    /* Ek login se teeno backend ka token le lo, har app ka token
       alag save hota hai. Andar app badlo, dobara login nahi. */
    private fun loginAll(email: String, password: String,
        done: (List<String>, String?) -> Unit) {
        thread {
            val doneApps = mutableListOf<String>()
            var lastErr: String? = null
            for (app in apps) {
                try {
                    val conn = URL(app.base + "/api/ghost2/command/login")
                        .openConnection() as HttpURLConnection
                    conn.requestMethod = "POST"
                    conn.connectTimeout = 15000
                    conn.readTimeout = 20000
                    conn.setRequestProperty("X-App-Id", app.id)
                    conn.setRequestProperty("Content-Type", "application/json")
                    conn.doOutput = true
                    val body = JSONObject().put("email", email)
                        .put("password", password).toString()
                    conn.outputStream.use { it.write(body.toByteArray()) }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream
                        else conn.errorStream
                    val text = BufferedReader(InputStreamReader(stream))
                        .readText()
                    val json = try { JSONObject(text) }
                        catch (e: Exception) { JSONObject() }
                    val tok = json.optString("token")
                    if (code in 200..299 && tok.isNotEmpty()) {
                        getSharedPreferences("ghost2", MODE_PRIVATE).edit()
                            .putString("token_" + app.id, tok).apply()
                        doneApps.add(app.label)
                    } else {
                        lastErr = json.optString("error", "HTTP $code")
                    }
                } catch (e: Exception) {
                    lastErr = e.message ?: "network error"
                }
            }
            runOnUiThread { done(doneApps, lastErr) }
        }
    }

    private fun api(
        method: String, path: String, body: JSONObject?,
        auth: Boolean = true, done: (JSONObject?, String?) -> Unit,
    ) {
        val app = current
        val tok = token()
        thread {
            var result: JSONObject? = null
            var error: String? = null
            try {
                val conn = URL(app.base + path).openConnection() as HttpURLConnection
                conn.requestMethod = method
                conn.connectTimeout = 15000
                // Chat me model sochta hai, zyada time do.
                conn.readTimeout = if (path.startsWith("/api/ghost2/chat"))
                    75000 else 20000
                conn.setRequestProperty("X-App-Id", app.id)
                if (auth && tok.isNotEmpty()) {
                    conn.setRequestProperty("x-owner-session", tok)
                }
                if (body != null) {
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "application/json")
                    conn.outputStream.use { it.write(body.toString().toByteArray()) }
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = BufferedReader(InputStreamReader(stream)).readText()
                val json = try { JSONObject(text) } catch (e: Exception) { JSONObject() }
                if (code in 200..299 && json.optBoolean("ok", true)) {
                    result = json
                } else {
                    error = json.optString("error", "HTTP $code")
                    if (code == 401 && auth) {
                        getSharedPreferences("ghost2", MODE_PRIVATE).edit()
                            .remove("token_" + app.id).apply()
                        error = "login khatam, dobara login karo"
                    }
                }
            } catch (e: Exception) {
                error = e.message ?: "network error"
            }
            runOnUiThread { done(result, error) }
        }
    }
}
