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
import android.os.CancellationSignal
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import java.util.concurrent.Executors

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
    private lateinit var menuButton: Button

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
        // Top-left 3-line menu (2026-12-31): app switch lives
        // inside, after login. Login screen stays clean.
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        menuButton = Button(this).apply {
            text = "\u2630"
            textSize = 20f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.TRANSPARENT)
            visibility = View.GONE
            setOnClickListener { showMainMenu() }
        }
        titleRow.addView(menuButton)
        val title = TextView(this).apply {
            text = "Ghost2 Control"
            textSize = 24f
            setTextColor(Color.WHITE)
        }
        titleRow.addView(title)
        root.addView(titleRow)
        statusText = TextView(this).apply {
            setTextColor(Color.parseColor("#FFD54F"))
            textSize = 14f
            setPadding(0, 8, 0, 8)
        }
        root.addView(statusText)
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this)
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        val savedApp = getSharedPreferences("ghost2", MODE_PRIVATE)
            .getString("current_app", "tinni")
        current = apps.firstOrNull { it.id == savedApp } ?: apps[1]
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
            // No autofill: it once glued a saved name onto the
            // owner email on the login screen (emulator check).
            if (Build.VERSION.SDK_INT >= 26)
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            if (password) inputType =
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }

    private fun actionButton(text: String, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            setOnClickListener { onClick() }
        }


    /* 3-line menu (2026-12-31): chat is full screen, everything
       else lives in this menu. */
    private fun showMainMenu() {
        val items = arrayOf(
            "Chat", "Switch app (" + current.label + ")",
            "Command", "Ban / Unban", "Report", "Learned",
            "Phone", "Permission (once)", "Notifications",
            "Password", "Owner Panel",
            "Logout (" + current.label + ")")
        android.app.AlertDialog.Builder(this)
            .setTitle("Menu")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showChat()
                    1 -> showAppMenu()
                    2 -> showCommand()
                    3 -> showBan()
                    4 -> showReport()
                    5 -> showActivity()
                    6 -> showPhone()
                    7 -> showConsent()
                    8 -> showNotifications()
                    9 -> showPassword()
                    10 -> showPanel()
                    else -> {
                        stopVoiceService()
                        saveToken("")
                        showHome()
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showAppMenu() {
        val names = apps.map {
            (if (it.id == current.id) "\u2713 " else "") + it.label
        }.toTypedArray()
        android.app.AlertDialog.Builder(this)
            .setTitle("Switch app")
            .setItems(names) { _, which ->
                current = apps[which]
                getSharedPreferences("ghost2", MODE_PRIVATE).edit()
                    .putString("current_app", current.id).apply()
                if (continuousVoice) startVoiceService()
                showHome()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    /* Google login (2026-12-31): pick Google account, backend
       accepts only the owner email. One login, all three apps. */
    private fun googleLogin() {
        statusText.text = "Google login opening..."
        thread {
            var webClientId = ""
            try {
                val conn = URL(apps[2].base +
                    "/api/auth/config").openConnection()
                    as HttpURLConnection
                conn.setRequestProperty("X-App-Id", "native")
                conn.connectTimeout = 15000
                conn.readTimeout = 20000
                val text = BufferedReader(
                    InputStreamReader(conn.inputStream)).readText()
                webClientId = JSONObject(text)
                    .optString("google_web_client_id")
            } catch (e: Exception) { }
            runOnUiThread {
                if (webClientId.isEmpty()) {
                    statusText.text =
                        "Google login failed: server config missing"
                    return@runOnUiThread
                }
                val option = GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(false)
                    .setServerClientId(webClientId)
                    .build()
                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(option)
                    .build()
                val manager = CredentialManager.create(this)
                manager.getCredentialAsync(this, request,
                    CancellationSignal(), Executors.newSingleThreadExecutor(),
                    object : androidx.credentials.CredentialManagerCallback<
                        GetCredentialResponse, GetCredentialException> {
                        override fun onResult(
                            result: GetCredentialResponse) {
                            val cred = result.credential
                            if (cred is CustomCredential && cred.type ==
                                GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                                val idToken = GoogleIdTokenCredential
                                    .createFrom(cred.data).idToken
                                googleLoginAll(idToken) { doneApps, err ->
                                    if (doneApps.isEmpty()) {
                                        statusText.text =
                                            "Google login failed: " +
                                                (err ?: "unknown")
                                    } else {
                                        statusText.text = "Logged in: " +
                                            doneApps.joinToString(", ")
                                        showHome()
                                    }
                                }
                            } else {
                                statusText.text =
                                    "Google login failed: wrong credential"
                            }
                        }
                        override fun onError(e: GetCredentialException) {
                            runOnUiThread {
                                statusText.text = "Google login failed: " +
                                    (e.message ?: e.type)
                            }
                        }
                    })
            }
        }
    }

    private fun googleLoginAll(idToken: String,
        done: (List<String>, String?) -> Unit) {
        thread {
            val doneApps = mutableListOf<String>()
            var lastErr: String? = null
            for (app in apps) {
                try {
                    val conn = URL(app.base +
                        "/api/ghost2/command/google-login")
                        .openConnection() as HttpURLConnection
                    conn.requestMethod = "POST"
                    conn.connectTimeout = 15000
                    conn.readTimeout = 20000
                    conn.setRequestProperty("X-App-Id", app.id)
                    conn.setRequestProperty("Content-Type",
                        "application/json")
                    conn.doOutput = true
                    val body = JSONObject()
                        .put("id_token", idToken).toString()
                    conn.outputStream.use { it.write(body.toByteArray()) }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream
                        else conn.errorStream
                    val text = BufferedReader(
                        InputStreamReader(stream)).readText()
                    val json = try { JSONObject(text) }
                        catch (e: Exception) { JSONObject() }
                    val tok = json.optString("token")
                    if (code in 200..299 && tok.isNotEmpty()) {
                        getSharedPreferences("ghost2", MODE_PRIVATE)
                            .edit().putString("token_" + app.id, tok)
                            .apply()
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

    private fun showHome() {
        content.removeAllViews()
        menuButton.visibility =
            if (token().isEmpty()) View.GONE else View.VISIBLE
        if (token().isEmpty()) {
            statusText.text = current.label + " — login (owner email + password)"
            val email = input("Owner email")
            // Owner login email pehle se bhara milega (2026-12-31:
            // login nahi ho raha tha, email yaad nahi rehta).
            email.setText("mishrajii7991@gmail.com")
            val pass = input("Owner password", password = true)
            content.addView(label("Login once for all three apps"))
            content.addView(email)
            content.addView(pass)
            val showPass = CheckBox(this).apply {
                text = "Show password"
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
                statusText.text = "Logging in..."
                // Ek login, andar teeno app alag-alag login ho jayenge
                // (2026-12-31: baar baar login na karna pade).
                loginAll(email.text.toString().trim().lowercase(),
                    pass.text.toString().trim()) { doneApps, err ->
                    if (doneApps.isEmpty()) {
                        statusText.text = when (err) {
                            "unauthorized" ->
                                "Login failed: email or password is wrong"
                            "owner_auth_not_configured" ->
                                "Login failed: login is off on the server"
                            else -> "Login failed: $err"
                        }
                    } else {
                        statusText.text = "Logged in: " +
                            doneApps.joinToString(", ")
                        showHome()
                    }
                }
            })
            content.addView(actionButton("Login with Google") {
                googleLogin()
            })
            // Password reset on the login screen too (2026-12-31):
            // old password first, then set the new one everywhere.
            val resetBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
            }
            val oldPw = input("Old password", password = true)
            val newPw = input("New password", password = true)
            val confirmPw = input("New password again", password = true)
            resetBox.addView(label("Reset password"))
            resetBox.addView(oldPw)
            resetBox.addView(newPw)
            resetBox.addView(confirmPw)
            resetBox.addView(actionButton("Reset password") {
                if (newPw.text.toString().trim().length < 6) {
                    statusText.text =
                        "New password must be at least 6 characters"
                    return@actionButton
                }
                if (newPw.text.toString().trim() !=
                    confirmPw.text.toString().trim()) {
                    statusText.text = "Both new passwords do not match"
                    return@actionButton
                }
                statusText.text = "Resetting password..."
                val mail = email.text.toString().trim().lowercase()
                loginAll(mail, oldPw.text.toString().trim()) {
                    doneApps, err ->
                    if (doneApps.isEmpty()) {
                        statusText.text =
                            "Reset failed: old password is wrong"
                    } else {
                        changePasswordAll(mail,
                            oldPw.text.toString().trim(),
                            newPw.text.toString().trim()) { done2, err2 ->
                            if (done2.isEmpty()) {
                                statusText.text =
                                    "Reset failed: " + (err2 ?: "unknown")
                            } else {
                                statusText.text = "Password reset done: " +
                                    done2.joinToString(", ")
                                showHome()
                            }
                        }
                    }
                }
            })
            content.addView(actionButton("Forgot password? Reset") {
                resetBox.visibility =
                    if (resetBox.visibility == View.VISIBLE)
                        View.GONE else View.VISIBLE
            })
            content.addView(resetBox)
            return
        }
        statusText.text = current.label + " — logged in"
        // Chat full screen (2026-12-31): no tabs, everything
        // else is in the 3-line menu.
        showChat()
    }

    private fun screenBody(): LinearLayout {
        content.removeAllViews()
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
    // Chat command mode (2026-12-31): from this same chat, give a
    // command for any app, or for all three apps at once.
    private var chatCommandMode = false
    private var chatAllApps = false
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
        body.addView(label("Chat with Ghost2 — " + current.label))
        // Mode: normal chat, or command for any app from here.
        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val chatModeBtn = actionButton("Chat") {}
        val cmdModeBtn = actionButton("Command") {}
        val appRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val appBtns = mutableListOf<Button>()
        fun refreshMode() {
            chatModeBtn.setBackgroundColor(
                if (!chatCommandMode) Color.parseColor("#7B1FA2")
                else Color.parseColor("#3A3A3A"))
            cmdModeBtn.setBackgroundColor(
                if (chatCommandMode) Color.parseColor("#7B1FA2")
                else Color.parseColor("#3A3A3A"))
            for ((i, b) in appBtns.withIndex()) {
                val selected = if (i == 0) chatAllApps
                    else !chatAllApps && apps[i - 1].id == current.id
                b.setBackgroundColor(
                    if (selected) Color.parseColor("#7B1FA2")
                    else Color.parseColor("#3A3A3A"))
            }
            chatInput?.hint = if (chatCommandMode)
                "Write a command for " +
                    (if (chatAllApps) "all apps" else current.label)
                else "Write to Ghost2"
        }
        chatModeBtn.setOnClickListener {
            chatCommandMode = false; refreshMode()
        }
        cmdModeBtn.setOnClickListener {
            chatCommandMode = true; refreshMode()
        }
        modeRow.addView(chatModeBtn, LinearLayout.LayoutParams(0, -2, 1f))
        modeRow.addView(cmdModeBtn, LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(modeRow)
        val allBtn = actionButton("All apps") {
            chatAllApps = true; refreshMode()
        }
        appBtns.add(allBtn)
        appRow.addView(allBtn, LinearLayout.LayoutParams(0, -2, 1f))
        for (app in apps) {
            val b = actionButton(app.label) {
                chatAllApps = false
                if (current.id != app.id) {
                    current = app
                    getSharedPreferences("ghost2", MODE_PRIVATE).edit()
                        .putString("current_app", current.id).apply()
                    if (continuousVoice) startVoiceService()
                    showChat()
                } else refreshMode()
            }
            appBtns.add(b)
            appRow.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        }
        body.addView(appRow)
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
                addBubble("ghost", "Old chat did not load: $err")
                return@api
            }
            val msgs = json?.optJSONArray("messages")
            if (msgs == null || msgs.length() == 0) {
                addBubble("ghost",
                    "Mr. Wrong, I am Ghost. Tell me, what is it?")
            }
            for (i in 0 until (msgs?.length() ?: 0)) {
                val m = msgs!!.getJSONObject(i)
                addBubble(m.optString("role"), m.optString("text"))
            }
        }
        val msg = input("Write to Ghost2")
        chatInput = msg
        body.addView(msg)
        refreshMode()
        fun sendText(raw: String) {
            val text = raw.trim()
            if (text.isEmpty() || chatBusy) return
            chatBusy = true
            addBubble("owner", text)
            msg.setText("")
            if (chatCommandMode) {
                // Command from chat: one app, or all three.
                val targets = if (chatAllApps) apps else listOf(current)
                statusText.text = "Command sent..."
                var pending = targets.size
                for (app in targets) {
                    apiApp(app, "POST", "/api/ghost2/command/command",
                        JSONObject().put("text", text)) { json, err ->
                        val reply = app.label + ": " +
                            (err ?: json?.optString("reply") ?: "No reply came")
                        addBubble("ghost", reply)
                        if (continuousVoice) speakViaService(reply)
                        else speakHindi(reply)
                        pending--
                        if (pending == 0) {
                            chatBusy = false
                            statusText.text = if (continuousVoice)
                                "Voice ON — listening, speak"
                            else current.label + " — logged in"
                        }
                    }
                }
                return
            }
            statusText.text = "Ghost is thinking..."
            api("POST", "/api/ghost2/chat",
                JSONObject().put("text", text)) { json, err ->
                chatBusy = false
                if (err != null) {
                    addBubble("ghost", "No reply came: $err")
                    statusText.text = if (continuousVoice)
                        "Voice ON — listening, speak"
                    else current.label + " — logged in"
                } else {
                    val reply = json?.optString("reply") ?: "No reply came"
                    addBubble("ghost", reply)
                    // Har jawab voice me aayega, automatic.
                    if (continuousVoice) {
                        statusText.text = "Ghost is speaking..."
                        speakViaService(reply)
                    } else {
                        statusText.text = current.label + " — logged in"
                        speakHindi(reply)
                    }
                }
            }
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(actionButton("Send") {
            sendText(msg.text.toString())
        }, LinearLayout.LayoutParams(0, -2, 1f))
        // Write and speak: typed text is spoken in Hindi voice.
        row.addView(actionButton("Speak") {
            val t = msg.text.toString().trim()
            if (t.isNotEmpty()) {
                addBubble("owner", t)
                if (continuousVoice) speakViaService(t)
                else speakHindi(t)
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val voiceButton = actionButton("") {}
        fun refreshVoice() {
            voiceButton.text = if (continuousVoice)
                "Turn voice OFF" else "Turn voice ON (once)"
        }
        refreshVoiceButton = { refreshVoice() }
        voiceButton.setOnClickListener {
            if (continuousVoice) {
                stopVoiceService()
                statusText.text = current.label + " — logged in"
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
                    statusText.text = "Give mic permission, then voice will work"
                    requestPermissions(
                        arrayOf(Manifest.permission.RECORD_AUDIO), 79)
                } else {
                    statusText.text = "Voice ON — listening, speak"
                    startVoiceService()
                }
            }
        }
        refreshVoice()
        row.addView(voiceButton, LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(row)
        body.addView(label(
            "Voice ON once — Ghost listens and speaks every reply " +
                "in Hindi voice. Command mode: give a command for " +
                "any app from this chat. Speak: written text is " +
                "spoken. Everything else is in the menu (top left).",
            12f))
    }

    private fun showCommand() {
        val body = screenBody()
        body.addView(label("Give Ghost2 a command — " + current.label))
        body.addView(label(
            "Runs at once: ban <ID>, unban <ID>, seekha: <lesson>. " +
                "Other commands are recorded.", 13f))
        val cmd = input("Write a command")
        val out = label("", 15f)
        body.addView(cmd)
        body.addView(actionButton("Send command") {
            api("POST", "/api/ghost2/command/command",
                JSONObject().put("text", cmd.text.toString())) { json, err ->
                out.text = err ?: json?.optString("reply") ?: "No reply came"
                if (err == null) cmd.setText("")
            }
        })
        body.addView(out)
        api("GET", "/api/ghost2/command/status", null) { json, err ->
            if (err == null && json != null) {
                statusText.text = current.label +
                    " | active ban: " + json.optInt("active_bans") +
                    " | command: " + json.optInt("commands_done") +
                     "| learned: " + json.optInt("lessons_learned") +
                    " | app problem: " + json.optInt("app_problems")
            }
        }
    }

    private fun showBan() {
        val body = screenBody()
        body.addView(label("ID Ban / Unban — " + current.label))
        val id = input("User ID")
        val reason = input("Reason (for ban)")
        val out = label("", 15f)
        body.addView(id)
        body.addView(reason)
        body.addView(actionButton("Ban ID (permanent)") {
            api("POST", "/api/ghost2/command/ban", JSONObject()
                .put("user_id", id.text.toString().trim())
                .put("reason", reason.text.toString().trim())) { json, err ->
                out.text = when {
                    err != null -> "Ban failed: $err"
                    json?.optString("full_ban_error").orEmpty().isNotEmpty() ->
                        "Chat/voice ban done. Full ID ban did not apply: " +
                            json?.optString("full_ban_error").orEmpty()
                    else -> "ID " + json?.optString("user_id").orEmpty() + " is banned (permanent)."
                }
            }
        })
        body.addView(actionButton("Unban ID") {
            api("POST", "/api/ghost2/command/unban", JSONObject()
                .put("user_id", id.text.toString().trim())) { json, err ->
                out.text = if (err != null) "Unban failed: $err"
                else "ID " + json?.optString("user_id").orEmpty() + " ban removed."
            }
        })
        body.addView(out)
    }

    private fun fmtTime(ms: Long): String =
        if (ms <= 0) "-" else SimpleDateFormat("dd MMM, hh:mm a", Locale.ENGLISH)
            .format(Date(ms))

    private fun showReport() {
        val body = screenBody()
        body.addView(label("Report — " + current.label))
        val userOut = label("User reports loading...", 14f)
        body.addView(userOut)
        api("GET", "/api/ghost2/command/reports?limit=50", null) { json, err ->
            if (err != null) {
                userOut.text = "User reports did not load: $err"
            } else {
                val reps = json?.optJSONArray("reports")
                val sb = StringBuilder()
                sb.append("User reports for Ghost2: ")
                    .append(json?.optInt("pending_count") ?: 0)
                    .append(" pending\n\n")
                if (reps == null || reps.length() == 0) {
                    sb.append("No user reports yet.")
                }
                for (i in 0 until (reps?.length() ?: 0)) {
                    val r = reps!!.getJSONObject(i)
                    sb.append("● ").append(r.optString("status"))
                        .append(" | room: ").append(r.optString("room_id"))
                        .append("\n  reporter: ").append(r.optString("reporter_id"))
                    val target = r.optString("target_user_id")
                    if (target.isNotEmpty() && target != "null") {
                        sb.append(" | reported ID: ").append(target)
                    }
                    sb.append("\n  reason: ").append(r.optString("reason"))
                        .append("\n  ").append(fmtTime(r.optLong("at")))
                        .append("\n\n")
                }
                userOut.text = sb.toString()
            }
        }
        body.addView(label("Ban Report + Proof — " + current.label))
        val out = label("Loading...", 14f)
        body.addView(out)
        api("GET", "/api/ghost2/command/bans?limit=50", null) { json, err ->
            if (err != null) {
                out.text = "Report did not load: $err"
                return@api
            }
            val bans = json?.optJSONArray("bans")
            val sb = StringBuilder()
            sb.append("Active ban: ").append(json?.optInt("active_count") ?: 0).append("\n")
            sb.append(json?.optString("proof_note").orEmpty()).append("\n\n")
            if (bans == null || bans.length() == 0) sb.append("No ban records.")
            for (i in 0 until (bans?.length() ?: 0)) {
                val b = bans!!.getJSONObject(i)
                val proof = b.optJSONObject("proof") ?: JSONObject()
                sb.append(if (b.optBoolean("active")) "● ACTIVE " else "○ ended ")
                sb.append(b.optString("kind")).append(" ban")
                val uid = b.optString("user_id")
                sb.append(" | ID: ").append(
                    if (uid.isNotEmpty() && uid != "null") uid
                    else "#" + b.optString("user_hash_short"))
                if (b.optBoolean("permanent")) sb.append(" | permanent")
                else if (!b.isNull("until")) sb.append(" | until: ")
                    .append(fmtTime(b.optLong("until")))
                sb.append("\n  proof: rule=").append(proof.optString("rule"))
                sb.append(", source=").append(proof.optString("source"))
                val room = proof.optString("room_id")
                if (room.isNotEmpty()) sb.append(", room=").append(room)
                sb.append(", times=").append(proof.optInt("count"))
                sb.append("\n  first: ").append(fmtTime(proof.optLong("first_at")))
                sb.append(" | last: ").append(fmtTime(proof.optLong("last_at")))
                sb.append("\n\n")
            }
            out.text = sb.toString()
        }
    }

    private fun showActivity() {
        val body = screenBody()
        body.addView(label("What Ghost2 learned / did — " + current.label))
        val lesson = input("Write a new lesson (it will be remembered)")
        body.addView(lesson)
        body.addView(actionButton("Teach") {
            api("POST", "/api/ghost2/command/learn", JSONObject()
                .put("lesson", lesson.text.toString())) { _, err ->
                if (err == null) showActivity()
                else statusText.text = "Lesson failed: $err"
            }
        })
        val out = label("Loading...", 14f)
        body.addView(out)
        api("GET", "/api/ghost2/command/activity?limit=50", null) { json, err ->
            if (err != null) {
                out.text = "List did not load: $err"
                return@api
            }
            val sb = StringBuilder()
            val skills = json?.optJSONArray("skills")
            sb.append("Learned work:\n")
            for (i in 0 until (skills?.length() ?: 0)) {
                sb.append("• ").append(skills!!.getJSONObject(i).optString("label"))
                    .append("\n")
            }
            sb.append("\nLearned / Done (new first):\n\n")
            val items = json?.optJSONArray("activity")
            if (items == null || items.length() == 0) sb.append("Nothing yet.")
            for (i in 0 until (items?.length() ?: 0)) {
                val a = items!!.getJSONObject(i)
                sb.append(if (a.optString("type") == "seekha") "LEARNED " else "DONE ")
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
                statusText.text = "Voice ON — listening, speak"
                startVoiceService()
            } else {
                continuousVoice = false
                refreshVoiceButton?.invoke()
                statusText.text =
                    "Mic permission not given — turn voice ON and allow it"
            }
        }
        if (requestCode == 81) {
            // Auto pickup ke liye call permission — phir permission
            // screen dobara dikhao (2026-12-31).
            showConsent()
        }
        if (requestCode == 82) {
            // Call talk ke liye call/SMS permission (2026-12-31).
            showConsent()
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
            statusText.text = "Voice draft ready — listen and approve"
        }
        if (requestCode == 78 && resultCode == RESULT_OK) {
            val said = data?.getStringArrayListExtra(
                RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
            chatInput?.setText(said)
            statusText.text = "Voice typed — press Send"
        }
    }

    private fun showPhone() {
        val body = screenBody()
        val prefs = getSharedPreferences("ghost2", MODE_PRIVATE)
        body.addView(label("Phone Bridge — " + current.label))
        body.addView(label(
            "1) Turn ON Ghost2 Phone Bridge in Accessibility settings. " +
                "2) Turn the bridge ON here. Password/OTP/money stay blocked. " +
                "A reply goes only after you approve the draft.", 13f))
        val out = label("", 14f)
        body.addView(actionButton("Open Accessibility settings") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        val toggle = actionButton("") {}
        fun refreshToggle() {
            toggle.text = if (prefs.getBoolean("bridge_on", false))
                "Bridge is ON — turn OFF" else "Bridge is OFF — turn ON"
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
        val pkg = input("App package (like com.whatsapp)")
        body.addView(pkg)
        body.addView(actionButton("Open app") {
            api("POST", "/api/ghost2/phone/command", JSONObject()
                .put("action", "open_app")
                .put("params", JSONObject()
                    .put("package", pkg.text.toString().trim()))) { _, err ->
                out.text = err ?: "Command sent — the app should open"
            }
        })
        body.addView(actionButton("Read screen") {
            api("POST", "/api/ghost2/phone/command", JSONObject()
                .put("action", "read_screen")
                .put("params", JSONObject())) { _, err ->
                out.text = err ?: "Command sent — result in status below"
            }
        })
        // Chota chrome page ya owner ke Chrome me page kholna
        // (2026-12-31): login ki zarurat nahi, owner ka session.
        val urlIn = input("URL (like https://example.com)")
        body.addView(urlIn)
        body.addView(actionButton("Open in small Chrome (your real Chrome)") {
            api("POST", "/api/ghost2/phone/command", JSONObject()
                .put("action", "open_webview")
                .put("params", JSONObject()
                    .put("url", urlIn.text.toString().trim()))) { _, err ->
                out.text = err ?: "Sent — small chrome should open"
            }
        })
        body.addView(actionButton("Open in owner Chrome (no login)") {
            api("POST", "/api/ghost2/phone/command", JSONObject()
                .put("action", "open_in_owner_browser")
                .put("params", JSONObject()
                    .put("url", urlIn.text.toString().trim()))) { _, err ->
                out.text = err ?: "Sent — Chrome should open with your login"
            }
        })
        body.addView(label("Call"))
        val callRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        callRow.addView(actionButton("Pick up") {
            api("POST", "/api/ghost2/phone/command", JSONObject()
                .put("action", "pickup_call")
                .put("params", JSONObject())) { _, err ->
                out.text = err ?: "Sent — call should be picked up"
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        callRow.addView(actionButton("Decline") {
            api("POST", "/api/ghost2/phone/command", JSONObject()
                .put("action", "decline_call")
                .put("params", JSONObject())) { _, err ->
                out.text = err ?: "Sent — call should be declined"
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        callRow.addView(actionButton("Hang up") {
            api("POST", "/api/ghost2/phone/command", JSONObject()
                .put("action", "hang_up_call")
                .put("params", JSONObject())) { _, err ->
                out.text = err ?: "Sent — call should end"
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(callRow)
        // Call reply (2026-12-31): utha kar Hindi me baat / mana kar SMS
        body.addView(label("Call reply"))
        val talkIn = input("Hindi line to speak when you pick up")
        talkIn.setText(prefs.getString("call_talk_text", "") ?: "")
        body.addView(talkIn)
        val smsIn = input("SMS text to send when you decline")
        smsIn.setText(prefs.getString("decline_sms_text", "") ?: "")
        body.addView(smsIn)
        val callReplyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        callReplyRow.addView(actionButton("Pick up + talk (Hindi)") {
            val line = talkIn.text.toString().trim()
            prefs.edit().putString("call_talk_text", line).apply()
            api("POST", "/api/ghost2/phone/command", JSONObject()
                .put("action", "pickup_talk")
                .put("params", JSONObject().put("text", line))) { _, err ->
                out.text = err ?: "Sent — will pick up and speak in Hindi"
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        callReplyRow.addView(actionButton("Decline + SMS") {
            val smsBody = smsIn.text.toString().trim()
            prefs.edit().putString("decline_sms_text", smsBody).apply()
            api("POST", "/api/ghost2/phone/command", JSONObject()
                .put("action", "decline_call_sms")
                .put("params", JSONObject().put("text", smsBody))) { _, err ->
                out.text = err ?: "Sent — will decline and send SMS"
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(callReplyRow)
        body.addView(label("Reply draft (will not go without approval)"))
        val draft = input("Write the reply or speak it")
        voiceDraftInput = draft
        body.addView(draft)
        body.addView(actionButton("Speak by voice (Hindi)") {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak the reply")
            try { startActivityForResult(intent, 77) }
            catch (e: Exception) { out.text = "Voice failed: " + e.message }
        })
        body.addView(actionButton("Listen to draft (Hindi voice)") {
            speakHindi(draft.text.toString())
        })
        body.addView(actionButton("Create draft") {
            api("POST", "/api/ghost2/phone/draft", JSONObject()
                .put("text", draft.text.toString().trim())
                .put("kind", "voice")) { _, err ->
                if (err == null) { draft.setText(""); showPhone() }
                else out.text = "Draft failed: $err"
            }
        })
        body.addView(out)
        val draftsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        body.addView(draftsBox)
        api("GET", "/api/ghost2/phone/drafts", null) { json, err ->
            if (err != null) { out.text = "Draft list did not load: $err"; return@api }
            val drafts = json?.optJSONArray("drafts")
            if (drafts == null || drafts.length() == 0) {
                draftsBox.addView(label("No pending drafts.", 14f))
            }
            for (i in 0 until (drafts?.length() ?: 0)) {
                val d = drafts!!.getJSONObject(i)
                val text = d.optString("text")
                draftsBox.addView(label("DRAFT: $text", 15f))
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                row.addView(actionButton("Listen") { speakHindi(text) },
                    LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(actionButton("Approve + send") {
                    api("POST", "/api/ghost2/phone/draft/decide", JSONObject()
                        .put("draft_id", d.optString("draft_id"))
                        .put("approve", true)) { _, e2 ->
                        if (e2 == null) showPhone()
                        else out.text = "Approve failed: $e2"
                    }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(actionButton("Reject") {
                    api("POST", "/api/ghost2/phone/draft/decide", JSONObject()
                        .put("draft_id", d.optString("draft_id"))
                        .put("approve", false)) { _, e2 ->
                        if (e2 == null) showPhone()
                        else out.text = "Reject failed: $e2"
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
                    .append(if (json.optBoolean("phone_seen")) "connected" else "not connected")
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



    /* Ek-baar permission (2026-12-31): owner ek baar haan bole to
       scope yaad rehta hai — baar baar permission nahi maangti.
       Auto reply ke liye notification access bhi ek baar dena hai. */
    private val consentScopes = listOf(
        "auto_reply" to "Auto reply (message ka jawab khud)",
        "ai_reply" to "AI khud reply likhe (message)",
        "auto_pickup" to "Auto pick up calls",
        "call_talk" to "AI call utha kar Hindi me baat",
        "auto_voice" to "Talk in voice",
        "owner_chrome" to "Owner Chrome work (no login)",
        "open_any_app" to "Open any app / small chrome",
        "notify" to "Tell me everything (push)",
    )

    private fun showConsent() {
        val body = screenBody()
        val prefs = getSharedPreferences("ghost2", MODE_PRIVATE)
        body.addView(label("Permission once — " + current.label))
        body.addView(label(
            "Give once, Ghost2 will not ask again. Money/password/" +
                "OTP stay blocked always.", 13f))
        body.addView(label("Auto reply text (goes to WhatsApp/messages)"))
        val arText = input("Auto reply text")
        arText.setText(prefs.getString("auto_reply_text", "") ?: "")
        body.addView(arText)
        body.addView(actionButton("Save auto reply + turn ON once") {
            prefs.edit()
                .putString("auto_reply_text", arText.text.toString().trim())
                .apply()
            api("POST", "/api/ghost2/consent/grant",
                JSONObject().put("scope", "auto_reply")) { _, err ->
                if (err == null) {
                    getSharedPreferences("ghost2", MODE_PRIVATE).edit()
                        .putBoolean("auto_reply_granted", true).apply()
                    statusText.text =
                        "Auto reply ON — now give notification access"
                    showConsent()
                } else statusText.text = "Failed: $err"
            }
        })
        body.addView(actionButton(
            "Open notification access (needed for auto reply)") {
            try {
                startActivity(Intent(
                    Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (e: Exception) {
                statusText.text = "Could not open settings"
            }
        })
        val out = label("", 14f)
        body.addView(out)
        val listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        body.addView(listBox)
        api("GET", "/api/ghost2/consent", null) { json, err ->
            if (err != null) {
                out.text = "Permission list did not load: $err"
                return@api
            }
            val granted = mutableSetOf<String>()
            val arr = json?.optJSONArray("granted")
            for (i in 0 until (arr?.length() ?: 0)) {
                granted.add(arr!!.getJSONObject(i).optString("scope"))
            }
            listBox.addView(label(
                if (granted.isEmpty()) "No permission yet."
                else "On: " + granted.joinToString(", "), 14f))
            fun localFlagFor(s: String): String? = when (s) {
                "auto_reply" -> "auto_reply_granted"
                "ai_reply" -> "ai_reply_granted"
                "call_talk" -> "call_talk_granted"
                else -> null
            }
            fun setLocalFlag(s: String, value: Boolean) {
                val key = localFlagFor(s) ?: return
                getSharedPreferences("ghost2", MODE_PRIVATE).edit()
                    .putBoolean(key, value).apply()
            }
            for ((scope, titleTxt) in consentScopes) {
                val on = granted.contains(scope)
                listBox.addView(actionButton(
                    (if (on) "[ON] " else "[OFF] ") + titleTxt +
                        "  (" + scope + ")") {
                    if (on) {
                        api("POST", "/api/ghost2/consent/revoke",
                            JSONObject().put("scope", scope)) { _, e2 ->
                            if (e2 == null) {
                                setLocalFlag(scope, false)
                                if (scope == "call_talk") {
                                    getSharedPreferences("ghost2",
                                        MODE_PRIVATE).edit()
                                        .putBoolean("auto_talk_on", false).apply()
                                }
                                showConsent()
                            } else out.text = "Failed: $e2"
                        }
                    } else {
                        if (scope == "auto_pickup" &&
                            Build.VERSION.SDK_INT >= 26 &&
                            checkSelfPermission(
                                Manifest.permission.ANSWER_PHONE_CALLS)
                                != PackageManager.PERMISSION_GRANTED) {
                            requestPermissions(arrayOf(
                                Manifest.permission.ANSWER_PHONE_CALLS), 81)
                        }
                        // Call talk ko call/SMS permission chahiye
                        if (scope == "call_talk") {
                            val need = mutableListOf<String>()
                            if (checkSelfPermission(
                                    Manifest.permission.SEND_SMS)
                                != PackageManager.PERMISSION_GRANTED)
                                need.add(Manifest.permission.SEND_SMS)
                            if (checkSelfPermission(
                                    Manifest.permission.READ_PHONE_STATE)
                                != PackageManager.PERMISSION_GRANTED)
                                need.add(Manifest.permission.READ_PHONE_STATE)
                            if (Build.VERSION.SDK_INT >= 29 &&
                                checkSelfPermission(
                                    Manifest.permission.READ_CALL_LOG)
                                != PackageManager.PERMISSION_GRANTED)
                                need.add(Manifest.permission.READ_CALL_LOG)
                            if (need.isNotEmpty())
                                requestPermissions(need.toTypedArray(), 82)
                        }
                        api("POST", "/api/ghost2/consent/grant",
                            JSONObject().put("scope", scope)) { _, e2 ->
                            if (e2 == null) {
                                setLocalFlag(scope, true)
                                if (scope == "call_talk") {
                                    getSharedPreferences("ghost2",
                                        MODE_PRIVATE).edit()
                                        .putBoolean("auto_talk_on", true).apply()
                                }
                                showConsent()
                            } else out.text = "Failed: $e2"
                        }
                    }
                })
            }
        }
    }

    /* Jo jo kiya wo owner ko batana (push feed) (2026-12-31). */
    private fun showNotifications() {
        val body = screenBody()
        body.addView(label("What Ghost2 did — " + current.label))
        body.addView(actionButton("Refresh") { showNotifications() })
        val out = label("Loading...", 14f)
        body.addView(out)
        api("GET", "/api/ghost2/phone/notifications?limit=50", null) {
            json, err ->
            if (err != null) { out.text = "Did not load: $err"; return@api }
            val arr = json?.optJSONArray("notifications")
            if (arr == null || arr.length() == 0) {
                out.text = "Nothing yet."
                return@api
            }
            val sb = StringBuilder()
            for (i in 0 until arr.length()) {
                val n = arr.getJSONObject(i)
                sb.append("● ").append(n.optString("action"))
                    .append(": ").append(n.optString("status"))
                val r = n.optString("result")
                if (r.isNotEmpty()) sb.append(" — ").append(r.take(200))
                sb.append("\n").append(fmtTime(n.optLong("at")))
                    .append("\n\n")
            }
            out.text = sb.toString()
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
                .setMessage(current.label + " — do this for sure?")
                .setPositiveButton("Yes") { _, _ -> run() }
                .setNegativeButton("No", null).show()
        }
        // Treasury
        content.addView(label("Treasury — " + current.label, 20f))
        val bal = label("Balance: ...", 18f)
        content.addView(bal)
        fun loadBal() {
            api("GET", "/api/owner/treasury", null) { json, err ->
                bal.text = if (err != null) "Balance not found: $err"
                    else "Balance: " + (json?.optLong("balance") ?: 0L) + " coins"
            }
        }
        loadBal()
        content.addView(actionButton("Balance refresh") { loadBal() })
        val adjAmt = input("Amount (add / deduct)")
        content.addView(adjAmt)
        content.addView(actionButton("Add to Treasury") {
            confirm("Treasury add") {
                api("POST", "/api/owner/treasury/adjust", JSONObject()
                    .put("delta", adjAmt.text.toString().trim().toLongOrNull() ?: 0)
                    .put("idempotency_key", key())) { j, e -> show(j, e); loadBal() }
            }
        })
        content.addView(actionButton("Deduct from Treasury") {
            confirm("Treasury deduct") {
                api("POST", "/api/owner/treasury/adjust", JSONObject()
                    .put("delta", -(adjAmt.text.toString().trim().toLongOrNull() ?: 0))
                    .put("idempotency_key", key())) { j, e -> show(j, e); loadBal() }
            }
        })
        val sendId = input("User ID (to send coins)")
        val sendAmt = input("Amount")
        val sendType = input("Wallet type: normal / coinseller / merchant")
        sendType.setText("normal")
        content.addView(sendId); content.addView(sendAmt)
        content.addView(sendType)
        content.addView(actionButton("Send coins to ID") {
            confirm("Send coins") {
                api("POST", "/api/owner/treasury/transfer", JSONObject()
                    .put("to_user_id", sendId.text.toString().trim())
                    .put("amount", sendAmt.text.toString().trim().toLongOrNull() ?: 0)
                    .put("wallet_type", sendType.text.toString().trim())
                    .put("idempotency_key", key())) { j, e -> show(j, e); loadBal() }
            }
        })
        content.addView(actionButton("Take coins back from ID") {
            confirm("Take coins back") {
                api("POST", "/api/owner/treasury/withdraw", JSONObject()
                    .put("from_user_id", sendId.text.toString().trim())
                    .put("amount", sendAmt.text.toString().trim().toLongOrNull() ?: 0)
                    .put("wallet_type", sendType.text.toString().trim())
                    .put("idempotency_key", key())) { j, e -> show(j, e); loadBal() }
            }
        })
        content.addView(actionButton("ID history") {
            api("GET", "/api/owner/treasury/history?user_id=" +
                java.net.URLEncoder.encode(sendId.text.toString().trim(), "UTF-8"),
                null) { j, e -> show(j, e) }
        })
        // Manage
        content.addView(label("Manage — " + current.label, 20f))
        val uId = input("User ID")
        content.addView(uId)
        content.addView(actionButton("ID details") {
            api("GET", "/api/owner/user-detail?user_id=" +
                java.net.URLEncoder.encode(uId.text.toString().trim(), "UTF-8"),
                null) { j, e -> show(j, e) }
        })
        val uName = input("New name")
        content.addView(uName)
        content.addView(actionButton("Change name") {
            api("POST", "/api/owner/user-manage", JSONObject()
                .put("user_id", uId.text.toString().trim())
                .put("display_name", uName.text.toString().trim()))
                { j, e -> show(j, e) }
        })
        val uVip = input("VIP level 0-18")
        content.addView(uVip)
        content.addView(actionButton("Set VIP") {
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
        val wAsset = input("coins or diamonds")
        wAsset.setText("coins")
        content.addView(wAmt); content.addView(wAsset)
        content.addView(actionButton("Add to wallet") {
            confirm("Wallet add") {
                api("POST", "/api/owner/wallet-adjust", JSONObject()
                    .put("user_id", uId.text.toString().trim())
                    .put("asset", wAsset.text.toString().trim())
                    .put("delta", wAmt.text.toString().trim().toLongOrNull() ?: 0)
                    .put("idempotency_key", key())) { j, e -> show(j, e) }
            }
        })
        content.addView(actionButton("Deduct from wallet") {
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
        content.addView(actionButton("Set position") {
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
        statusText.text = "Change password — all three apps together"
        val email = input("Owner email")
        email.setText("mishrajii7991@gmail.com")
        val cur = input("Old password", password = true)
        val newPw = input("New password", password = true)
        val confirm = input("New password again", password = true)
        content.addView(label("Password change / reset"))
        content.addView(email)
        content.addView(cur)
        content.addView(newPw)
        content.addView(confirm)
        content.addView(actionButton("Change password") {
            if (newPw.text.toString().trim().length < 6) {
                statusText.text = "New password must be at least 6 characters"
                return@actionButton
            }
            if (newPw.text.toString().trim() !=
                confirm.text.toString().trim()) {
                statusText.text = "Both new passwords do not match"
                return@actionButton
            }
            statusText.text = "Changing password..."
            changePasswordAll(email.text.toString().trim().lowercase(),
                cur.text.toString().trim(),
                newPw.text.toString().trim()) { doneApps, err ->
                statusText.text = if (doneApps.isEmpty())
                    "Password not changed: " +
                        if (err == "unauthorized")
                            "old password is wrong" else "$err"
                else "Password changed: " + doneApps.joinToString(", ") +
                    ". Login with the new password now."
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
    ) = apiApp(current, method, path, body, auth, done)

    private fun apiApp(
        app: AppInfo, method: String, path: String,
        body: JSONObject?, auth: Boolean = true,
        done: (JSONObject?, String?) -> Unit,
    ) {
        val tok = getSharedPreferences("ghost2", MODE_PRIVATE)
            .getString("token_" + app.id, "") ?: ""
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
                val text = if (stream == null) "" else BufferedReader(InputStreamReader(stream)).readText()
                val json = try { JSONObject(text) } catch (e: Exception) { JSONObject() }
                if (code in 200..299 && json.optBoolean("ok", true)) {
                    result = json
                } else {
                    error = json.optString("error", "HTTP $code")
                    if (code == 401 && auth) {
                        getSharedPreferences("ghost2", MODE_PRIVATE).edit()
                            .remove("token_" + app.id).apply()
                        error = "login ended, login again"
                    }
                }
            } catch (e: Exception) {
                error = e.message ?: "network error"
            }
            runOnUiThread { done(result, error) }
        }
    }
}
