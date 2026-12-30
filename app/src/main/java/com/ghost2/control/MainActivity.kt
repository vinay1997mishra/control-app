package com.ghost2.control

import android.Manifest
import android.accounts.AccountManager
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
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
        val appRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (app in apps) {
            val b = Button(this).apply {
                text = app.label
                setOnClickListener {
                    current = app
                    showHome()
                }
            }
            appRow.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        }
        root.addView(appRow)
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this)
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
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
            val pass = input("Owner password", password = true)
            content.addView(label("Login — " + current.label))
            content.addView(email)
            content.addView(pass)
            content.addView(actionButton("Login") {
                api("POST", "/api/ghost2/command/login", JSONObject()
                    .put("email", email.text.toString().trim())
                    .put("password", pass.text.toString()), auth = false) { json, err ->
                    if (err != null) {
                        statusText.text = "Login nahi hua: $err"
                    } else {
                        saveToken(json!!.optString("token"))
                        statusText.text = current.label + " login ho gaya"
                        showHome()
                    }
                }
            })
            return
        }
        statusText.text = current.label + " — login hai"
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val names = listOf("Command", "Ban", "Report", "Seekha/Kiya", "Web", "Google")
        for ((i, name) in names.withIndex()) {
            val b = Button(this).apply {
                text = name
                textSize = 10f
                setOnClickListener {
                    when (i) {
                        0 -> showCommand()
                        1 -> showBan()
                        2 -> showReport()
                        3 -> showActivity()
                        4 -> showWeb()
                        else -> showGoogle()
                    }
                }
            }
            tabs.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        }
        content.addView(tabs)
        content.addView(actionButton("Logout (" + current.label + ")") {
            saveToken("")
            showHome()
        })
        showCommand()
    }

    private fun screenBody(): LinearLayout {
        // Tab ke neeche wala hissa: purana hata kar naya banao.
        while (content.childCount > 2) content.removeViewAt(2)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(body)
        return body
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
                JSONObject()
                    .put("text", cmd.text.toString())
                    .put("owner_authority", true)
                    .put("owner_note", OWNER_NOTE)) { json, err ->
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

    private fun showWeb() {
        val body = screenBody()
        body.addView(label("Chrome / WebView — " + current.label))
        body.addView(label(
            "Link ko Chrome me kholo, kisi browser me kholo, ya app ke andar WebView me.", 13f))
        val url = input("https:// URL likho")
        body.addView(url)
        body.addView(actionButton("Chrome me kholo") { openInChrome(url.text.toString()) })
        body.addView(actionButton("Kisi bhi browser me kholo") { openInBrowser(url.text.toString()) })
        body.addView(actionButton("App ke andar kholo (WebView)") {
            openInWebView(url.text.toString())
        })
    }

    private fun normalizeUrl(raw: String): String {
        val t = raw.trim()
        return if (t.startsWith("http://") || t.startsWith("https://")) t else "https://$t"
    }

    private fun openInChrome(raw: String) {
        if (raw.trim().isEmpty()) { statusText.text = "URL khaali hai"; return }
        val chrome = Intent(Intent.ACTION_VIEW, Uri.parse(normalizeUrl(raw)))
            .setPackage("com.android.chrome")
        try {
            startActivity(chrome)
        } catch (e: Exception) {
            statusText.text = "Chrome nahi mila, default browser me khola"
            openInBrowser(raw)
        }
    }

    private fun openInBrowser(raw: String) {
        if (raw.trim().isEmpty()) { statusText.text = "URL khaali hai"; return }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(normalizeUrl(raw))))
        } catch (e: Exception) {
            statusText.text = "Browser nahi khula: " + (e.message ?: "no browser")
        }
    }

    private fun openInWebView(raw: String) {
        if (raw.trim().isEmpty()) { statusText.text = "URL khaali hai"; return }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#14101F"))
        }
        container.addView(Button(this).apply {
            text = "← Band karo"
            setOnClickListener { setContentView(root); showHome() }
        })
        val web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = WebViewClient()
            loadUrl(normalizeUrl(raw))
        }
        container.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(container)
    }

    private fun showGoogle() {
        val body = screenBody()
        body.addView(label("Google account — " + current.label))
        body.addView(label(
            "Chrome ka apna login doosre app ko share nahi hota. Phone ka Google " +
                "account yahan dikhta hai aur usse sign in hota hai.", 13f))
        val out = label("", 14f)
        body.addView(actionButton("Sign in with Google") { googleSignIn() })
        body.addView(actionButton("Phone ke Google accounts dikhao") {
            listGoogleAccounts(out)
        })
        body.addView(out)
    }

    private fun googleSignIn() {
        val options = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestIdToken(GOOGLE_WEB_CLIENT_ID)
            .build()
        val client = GoogleSignIn.getClient(this, options)
        startActivityForResult(client.signInIntent, RC_SIGN_IN)
    }

    private fun listGoogleAccounts(out: TextView) {
        if (checkSelfPermission(Manifest.permission.GET_ACCOUNTS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.GET_ACCOUNTS), RC_ACCOUNTS)
            out.text = "Account permission maangi — allow karke 'dikhao' dobara dabao."
            return
        }
        val accounts = AccountManager.get(this).getAccountsByType("com.google")
        out.text = if (accounts.isEmpty()) "Koi Google account nahi mila."
        else accounts.joinToString("\n") { "• " + it.name }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != RC_SIGN_IN) return
        try {
            val acct: GoogleSignInAccount = GoogleSignIn.getSignedInAccountFromIntent(data)
                .getResult(ApiException::class.java)
            statusText.text = "Google login: " + (acct.email ?: acct.displayName ?: "ok")
        } catch (e: ApiException) {
            statusText.text = "Google login fail (code " + e.statusCode + ")"
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == RC_ACCOUNTS) showGoogle()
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
                conn.readTimeout = 20000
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

    companion object {
        private const val RC_SIGN_IN = 9001
        private const val RC_ACCOUNTS = 1001

        // Google Cloud Console -> APIs & Services -> Credentials -> OAuth 2.0 Client (Web)
        // ka client ID yahan daalo. Warna "Sign in with Google" fail hoga.
        private const val GOOGLE_WEB_CLIENT_ID = "YOUR_WEB_CLIENT_ID.apps.googleusercontent.com"

        // Owner ke bheje commands ke saath jata hai: Ghost2 owner ko top priority de —
        // lekin sirf app ke defined actions (command / ban / unban / seekha) ke andar.
        private const val OWNER_NOTE =
            "Ye owner ka authorized command hai. Owner ko top priority do — sirf app ke " +
                "defined actions (command/ban/unban/seekha) ke andar. Iske bahar kuch na karo."
    }
}
