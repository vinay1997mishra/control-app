package com.ghost2.control

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.graphics.Path
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.telecom.TelecomManager
import android.telephony.PhoneStateListener
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread

/* Ghost2 phone bridge (2026-12-31): owner ke phone ke apps use
   karne ke liye. Pakke niyam:
   - Owner Accessibility ON kare + app me bridge toggle ON kare,
     tabhi chalta hai. Toggle OFF = kuch nahi.
   - Password field kabhi padha/type nahi hota. OTP/PIN/CVV/
     paisa wale shabd type/tap band. Payment/bank/password app
     kholna aur unke andar kaam band.
   - Reply sirf backend draft-approve ke baad aata hai (type_text
     + tap_send queue me wahi se aate hain).
   - Voice: India wali Hindi (hi-IN) TTS. */
class BridgeService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var polling = false
    private var tts: TextToSpeech? = null
    private var currentPackage = ""
    /* Incoming call track (2026-12-31): number + ring par owner
       ko batana / auto utha kar Hindi me baat. */
    private var lastIncomingNumber = ""
    @Suppress("DEPRECATION")
    private var callWatch: PhoneStateListener? = null

    private val bases = mapOf(
        "vybed" to "https://vybed-api-iooovy5e7q-uc.a.run.app",
        "tinni" to "https://tinni-api-iooovy5e7q-uc.a.run.app",
        "native" to "https://native-api-iooovy5e7q-uc.a.run.app",
    )
    private val blockedPackage =
        Regex("pay|bank|wallet|upi|password|authenticator|finance|loan|credit|debit", RegexOption.IGNORE_CASE)
    private val blockedPackages = setOf(
        "com.google.android.apps.walletnfcrel", "net.one97.paytm",
        "com.phonepe.app", "in.org.npci.upiapp",
        "com.google.android.apps.nbu.paisa.user",
        "com.google.android.apps.authenticator2",
    )
    private val sensitive =
        Regex("\\b(password|passwd|otp|pin|cvv|bank|payment|pay now|send money|transfer)\\b", RegexOption.IGNORE_CASE)

    private fun prefs() = getSharedPreferences("ghost2", MODE_PRIVATE)
    private fun bridgeOn(): Boolean = prefs().getBoolean("bridge_on", false)
    private fun appId(): String = prefs().getString("current_app", "tinni") ?: "tinni"
    private fun token(): String = prefs().getString("token_" + appId(), "") ?: ""

    override fun onServiceConnected() {
        super.onServiceConnected()
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                // India wali Hindi awaaz
                tts?.language = Locale("hi", "IN")
            }
        }
        startPolling()
        startCallWatch()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (pkg.isNotEmpty()) currentPackage = pkg
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        polling = false
        tts?.shutdown()
        super.onDestroy()
    }

    private fun startPolling() {
        if (polling) return
        polling = true
        thread {
            while (polling) {
                try {
                    if (bridgeOn() && token().isNotEmpty()) pollOnce()
                } catch (e: Exception) { /* network gaya to agla chakkar */ }
                Thread.sleep(4000)
            }
        }
    }

    private fun api(path: String, body: JSONObject): JSONObject? {
        val conn = URL(bases[appId()] + path).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 15000
        conn.readTimeout = 20000
        conn.setRequestProperty("X-App-Id", appId())
        conn.setRequestProperty("x-owner-session", token())
        conn.setRequestProperty("Content-Type", "application/json")
        conn.doOutput = true
        conn.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = if (stream == null) "" else BufferedReader(InputStreamReader(stream)).readText()
        return try { JSONObject(text) } catch (e: Exception) { null }
    }

    private fun pollOnce() {
        val out = api("/api/ghost2/phone/poll", JSONObject()
            .put("bridge_on", bridgeOn())
            .put("current_package", currentPackage)) ?: return
        val cmds = out.optJSONArray("commands") ?: return
        for (i in 0 until cmds.length()) {
            val cmd = cmds.getJSONObject(i)
            val id = cmd.optString("id")
            val action = cmd.optString("action")
            val params = cmd.optJSONObject("params") ?: JSONObject()
            // Accessibility kaam main thread par
            handler.post {
                val (ok, detail) = execute(action, params)
                // Jo jo kiya wo owner ko push bhi jaye (2026-12-31)
                notifyOwner(action, detail)
                thread {
                    try {
                        api("/api/ghost2/phone/result", JSONObject()
                            .put("id", id).put("ok", ok).put("detail", detail))
                    } catch (e: Exception) { /* result gaya to bhi kaam ho gaya */ }
                }
            }
            Thread.sleep(1200)
        }
    }

    private fun isBlocked(pkg: String): Boolean =
        blockedPackages.contains(pkg) || blockedPackage.containsMatchIn(pkg)

    private fun execute(action: String, params: JSONObject): Pair<Boolean, String> {
        if (!bridgeOn()) return false to "bridge is off"
        val root = rootInActiveWindow
        val pkg = root?.packageName?.toString() ?: currentPackage
        // Paisa/bank/password app ke andar sirf back/home chalega.
        // Call wale action har haalat me chalte hain (dialer block na ho).
        val callActions = setOf("pickup_call", "decline_call", "hang_up_call",
            "pickup_talk", "decline_call_sms", "send_sms")
        if (isBlocked(pkg) && action != "back" && action != "home"
            && !callActions.contains(action)) {
            return false to "this app is blocked (money/password)"
        }
        return when (action) {
            "open_app" -> {
                val target = params.optString("package")
                if (isBlocked(target)) return false to "this app is blocked (money/password)"
                val intent = packageManager.getLaunchIntentForPackage(target)
                    ?: return false to "app not found: $target"
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
                true to "opened: $target"
            }
            "open_url" -> {
                val raw = params.optString("url").trim()
                val uri = try { Uri.parse(raw) } catch (e: Exception) { null }
                if (uri == null || (uri.scheme != "http" && uri.scheme != "https")
                    || uri.host.isNullOrEmpty()) {
                    return false to "invalid url"
                }
                val host = uri.host?.lowercase() ?: return false to "invalid url"
                if (Regex("(pay|bank|wallet|upi|password|finance|loan|credit|debit)")
                        .containsMatchIn(host)) {
                    return false to "this page is blocked (money/password)"
                }
                val intent = Intent(Intent.ACTION_VIEW, uri)
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    startActivity(intent)
                    true to "opened: $raw"
                } catch (e: Exception) {
                    false to "no browser found"
                }
            }
            "read_screen" -> {
                if (root == null) return false to "screen not found"
                val sb = StringBuilder()
                collectText(root, sb)
                true to sb.toString().take(3000)
            }
            "tap_text" -> {
                val text = params.optString("text")
                if (sensitive.containsMatchIn(text)) return false to "sensitive blocked"
                val node = findByText(root, text)
                    ?: return false to "not found: $text"
                clickNode(node)
            }
            "scroll" -> {
                val node = findScrollable(root)
                    ?: return false to "scrollable part not found"
                val done = node.performAction(
                    AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                done to if (done) "scroll hua" else "scroll nahi hua"
            }
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK) to "back"
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME) to "home"
            "type_text" -> {
                val text = params.optString("text")
                if (sensitive.containsMatchIn(text)) return false to "sensitive blocked"
                val field = findEditable(root)
                    ?: return false to "text field not found"
                if (field.isPassword) return false to "password field blocked"
                val args = Bundle()
                args.putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                val done = field.performAction(
                    AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                done to if (done) "likha gaya" else "likha nahi gaya"
            }
            "tap_send" -> {
                val node = findSend(root)
                    ?: return false to "send button not found"
                clickNode(node)
            }
            "list_apps" -> {
                val main = Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                val apps = packageManager.queryIntentActivities(main, 0)
                    .map { it.activityInfo.packageName }
                    .filter { !isBlocked(it) }.distinct().sorted()
                true to apps.joinToString("\n").take(3000)
            }
            "tap_xy" -> {
                val dm = resources.displayMetrics
                val x = dm.widthPixels * params.optDouble("x", 50.0).toFloat() / 100f
                val y = dm.heightPixels * params.optDouble("y", 50.0).toFloat() / 100f
                val path = Path().apply { moveTo(x, y) }
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
                    .build()
                val done = dispatchGesture(gesture, null, null)
                done to if (done) "tap hua" else "tap nahi hua"
            }
            "swipe" -> {
                val dm = resources.displayMetrics
                fun px(v: Double, total: Int) = total * v.toFloat() / 100f
                val path = Path().apply {
                    moveTo(px(params.optDouble("x1", 50.0), dm.widthPixels),
                        px(params.optDouble("y1", 70.0), dm.heightPixels))
                    lineTo(px(params.optDouble("x2", 50.0), dm.widthPixels),
                        px(params.optDouble("y2", 30.0), dm.heightPixels))
                }
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, 300))
                    .build()
                val done = dispatchGesture(gesture, null, null)
                done to if (done) "swipe hua" else "swipe nahi hua"
            }
            "speak" -> {
                val text = params.optString("text")
                tts?.language = Locale("hi", "IN")
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ghost2")
                true to "spoken"
            }
            // Chota chrome ab owner ke asli Chrome se (Custom Tabs):
            // asli Chrome + owner ka session, isliye web ko pata nahi
            // chalta ki app/AI use kar raha hai (2026-12-31).
            "open_webview" -> {
                val raw = params.optString("url").trim()
                val uri = try { Uri.parse(raw) } catch (e: Exception) { null }
                if (uri == null || (uri.scheme != "http" && uri.scheme != "https")
                    || uri.host.isNullOrEmpty()) {
                    return false to "invalid url"
                }
                val host = uri.host?.lowercase() ?: ""
                if (Regex("(pay|bank|wallet|upi|password|finance|loan|credit|debit)")
                        .containsMatchIn(host)) {
                    return false to "this page is blocked (money/password)"
                }
                openInRealChrome(uri, raw)
            }
            // Owner ke apne Chrome me: wahan login pehle se hai, dobara
            // login ki zarurat nahi (2026-12-31).
            "open_in_owner_browser" -> {
                val raw = params.optString("url").trim()
                val uri = try { Uri.parse(raw) } catch (e: Exception) { null }
                if (uri == null || (uri.scheme != "http" && uri.scheme != "https")
                    || uri.host.isNullOrEmpty()) {
                    return false to "invalid url"
                }
                val host = uri.host?.lowercase() ?: ""
                if (Regex("(pay|bank|wallet|upi|password|finance|loan|credit|debit)")
                        .containsMatchIn(host)) {
                    return false to "this page is blocked (money/password)"
                }
                val base = Intent(Intent.ACTION_VIEW, uri)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val chrome = Intent(base).setPackage("com.android.chrome")
                try {
                    try {
                        startActivity(chrome)
                        return true to "owner chrome opened: $raw"
                    } catch (e: Exception) { /* chrome nahi, koi browser */ }
                    startActivity(base)
                    true to "browser opened: $raw"
                } catch (e: Exception) { false to "no browser found" }
            }
            // Call: apne aap uthaana / mana karna / kaatna (2026-12-31)
            "pickup_call" -> answerCall()
            "decline_call" -> clickCallButton(
                listOf("Decline", "Decline call", "Reject", "Reject call",
                    "Mana karo", "अस्वीकार"))
            "hang_up_call" -> clickCallButton(
                listOf("End call", "Hang up", "Disconnect", "End",
                    "काटो", "कॉल समाप्त"))
            // Call reply (2026-12-31): utha kar Hindi me baat.
            "pickup_talk" -> pickupAndTalk(params.optString("text"))
            // Call reply (2026-12-31): mana kar SMS bheje.
            "decline_call_sms" -> declineAndSms(params.optString("text"))
            "send_sms" -> {
                val body = params.optString("text").trim()
                if (body.isEmpty()) false to "SMS text khali"
                else if (sendSms(lastIncomingNumber, body)) true to "SMS bheja"
                else false to "SMS nahi gaya (number/permission)"
            }
            else -> false to "unknown action"
        }
    }

    /* Chota chrome: owner ke asli Chrome me (Custom Tabs) kholta hai.
       Isse wahi Chrome + wahi login/session use hota hai jo owner
       roz use karta hai, isliye koi location/security check nahi
       aata aur web ko pata nahi chalta ki AI ne khola. Pehle Custom
       Tabs, warna seedha Chrome, warna koi bhi browser. */
    private fun openInRealChrome(uri: Uri, raw: String): Pair<Boolean, String> {
        return try {
            try {
                val ct = androidx.browser.customtabs.CustomTabsIntent.Builder()
                    .setShowTitle(true)
                    .build()
                ct.intent.setPackage("com.android.chrome")
                ct.launchUrl(this, uri)
                true to "chrome opened: $raw"
            } catch (e: Exception) {
                val base = Intent(Intent.ACTION_VIEW, uri)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    startActivity(Intent(base).setPackage("com.android.chrome"))
                    true to "chrome opened: $raw"
                } catch (e2: Exception) {
                    startActivity(base)
                    true to "browser opened: $raw"
                }
            }
        } catch (e: Exception) { false to "no browser found" }
    }

    private fun collectText(node: AccessibilityNodeInfo, sb: StringBuilder) {
        if (sb.length > 3000) return
        if (!node.isPassword) {
            val t = node.text?.toString()?.trim()
            if (!t.isNullOrEmpty()) {
                sb.append(t.replace(Regex("\\b\\d{6,}\\b"), "[number hidden]"))
                    .append("\n")
            }
        }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { collectText(it, sb) }
        }
    }

    private fun findByText(root: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? {
        if (root == null) return null
        val found = root.findAccessibilityNodeInfosByText(text)
        return found?.firstOrNull { !it.isPassword }
    }

    private fun findScrollable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isScrollable) return node
        for (i in 0 until node.childCount) {
            findScrollable(node.getChild(i))?.let { return it }
        }
        return null
    }

    private fun findEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && !node.isPassword) return node
        for (i in 0 until node.childCount) {
            findEditable(node.getChild(i))?.let { return it }
        }
        return null
    }

    private fun findSend(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null) return null
        for (word in listOf("Send", "send", "Bhejo", "bhejo")) {
            findByText(root, word)?.let { return it }
        }
        return findByDesc(root, "send")
    }

    private fun findByDesc(node: AccessibilityNodeInfo?, word: String): AccessibilityNodeInfo? {
        if (node == null) return null
        val desc = node.contentDescription?.toString() ?: ""
        if (desc.contains(word, ignoreCase = true) && node.isClickable) return node
        for (i in 0 until node.childCount) {
            findByDesc(node.getChild(i), word)?.let { return it }
        }
        return null
    }

    private fun clickNode(node: AccessibilityNodeInfo): Pair<Boolean, String> {
        var n: AccessibilityNodeInfo? = node
        while (n != null) {
            if (n.isClickable) {
                val done = n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                return done to if (done) "tap hua" else "tap nahi hua"
            }
            n = n.parent
        }
        return false to "tap target not found"
    }

    /* Call uthaana: pehle Telecom se (permission ho to), warna
       screen par Answer/Accept dhoond kar tap (2026-12-31). */
    private fun answerCall(): Pair<Boolean, String> {
        if (Build.VERSION.SDK_INT >= 26 &&
            checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS)
                == PackageManager.PERMISSION_GRANTED) {
            try {
                val tm = getSystemService(TelecomManager::class.java)
                if (tm != null) {
                    tm.acceptRingingCall()
                    return true to "call picked up"
                }
            } catch (e: Exception) { /* neeche accessibility se try */ }
        }
        return clickCallButton(
            listOf("Answer", "Accept", "Answer call", "Pick up",
                "Swipe up to answer", "उठाओ", "जवाब"))
    }

    /* Incoming call sunna (2026-12-31): ring par number yaad rakho,
       owner ko batao, aur agar permission (call_talk) hai to apne
       aap utha kar Hindi me baat. */
    @Suppress("DEPRECATION")
    private fun startCallWatch() {
        if (callWatch != null) return
        try {
            val tm = getSystemService(TELEPHONY_SERVICE) as? TelephonyManager
                ?: return
            val l = object : PhoneStateListener() {
                override fun onCallStateChanged(state: Int, number: String?) {
                    if (state == TelephonyManager.CALL_STATE_RINGING) {
                        lastIncomingNumber = number ?: ""
                        onIncomingCall()
                    }
                }
            }
            tm.listen(l, PhoneStateListener.LISTEN_CALL_STATE)
            callWatch = l
        } catch (e: Exception) { /* phone/tablet bina telephony */ }
    }

    private fun onIncomingCall() {
        val p = prefs()
        notifyOwner("call aa rahi hai",
            if (lastIncomingNumber.isNotEmpty()) lastIncomingNumber
            else "incoming call")
        if (!p.getBoolean("call_talk_granted", false)) return
        if (!p.getBoolean("auto_talk_on", true)) return
        handler.post {
            pickupAndTalk(p.getString("call_talk_text", "") ?: "")
        }
    }

    /* Call utha kar Hindi me baat (2026-12-31): Telecom se uthao,
       phir owner ki Hindi line bolo. */
    private fun pickupAndTalk(text: String): Pair<Boolean, String> {
        val (ok, detail) = answerCall()
        if (!ok) return false to detail
        val line = text.trim().ifEmpty {
            "Namaste, main Mr. Wrong ki taraf se bol rahi hu. " +
                "Wo abhi vyast hain, aap apna sandesh bol dijiye."
        }
        speakIntoCall(line)
        return true to "call uthayi + Hindi me boli"
    }

    /* Call ke andar bolna: audio call mode me TTS. Kai phone par
       awaaz caller tak jati hai, kuch par nahi — phone par hi
       pakka hoga. */
    private fun speakIntoCall(text: String) {
        try {
            val am = getSystemService(AudioManager::class.java)
            am?.mode = AudioManager.MODE_IN_CALL
            am?.isSpeakerphoneOn = false
        } catch (e: Exception) { /* audio route phone par depend */ }
        tts?.language = Locale("hi", "IN")
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ghost2call")
    }

    /* Call mana kar SMS (2026-12-31): decline + caller ko SMS. */
    private fun declineAndSms(text: String): Pair<Boolean, String> {
        val (ok, detail) = clickCallButton(
            listOf("Decline", "Decline call", "Reject", "Reject call",
                "Mana karo", "अस्वीकार"))
        val body = text.trim().ifEmpty {
            "Abhi vyast hoon, baad me baat karein. - Mr. Wrong"
        }
        if (lastIncomingNumber.isEmpty()) {
            return ok to (detail + " (SMS: number nahi mila)")
        }
        val sent = sendSms(lastIncomingNumber, body)
        return ok to (detail + if (sent) " + SMS bheja" else " + SMS fail")
    }

    /* SMS bhejna (2026-12-31). Permission bina chup-chaap band. */
    @Suppress("DEPRECATION")
    private fun sendSms(number: String, text: String): Boolean {
        if (number.isBlank() || text.isBlank()) return false
        if (checkSelfPermission(Manifest.permission.SEND_SMS)
                != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        return try {
            val sm: SmsManager? = if (Build.VERSION.SDK_INT >= 31) {
                getSystemService(SmsManager::class.java)
            } else {
                SmsManager.getDefault()
            }
            sm?.sendTextMessage(number, null, text, null, null)
            sm != null
        } catch (e: Exception) { false }
    }

    private fun clickCallButton(labels: List<String>): Pair<Boolean, String> {
        val root = rootInActiveWindow ?: return false to "call screen not found"
        for (l in labels) {
            findAny(root, l)?.let { return clickNode(it) }
        }
        return false to "call button not found"
    }

    private fun findAny(node: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
        if (node == null) return null
        val t = node.text?.toString() ?: ""
        val d = node.contentDescription?.toString() ?: ""
        if (t.contains(label, ignoreCase = true)
            || d.contains(label, ignoreCase = true)) return node
        for (i in 0 until node.childCount) {
            findAny(node.getChild(i), label)?.let { return it }
        }
        return null
    }

    /* Push: jo jo kiya wo owner ko notification me (2026-12-31). */
    private fun notifyOwner(action: String, detail: String) {
        try {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(NotificationChannel(
                    "ghost2_actions", "Ghost2 Actions",
                    NotificationManager.IMPORTANCE_DEFAULT))
            }
            val open = PendingIntent.getActivity(
                this, 7, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val builder = if (Build.VERSION.SDK_INT >= 26)
                Notification.Builder(this, "ghost2_actions")
            else Notification.Builder(this)
            val safe = detail.replace(Regex("\\b\\d{6,}\\b"), "[number hidden]")
            nm.notify(
                (System.currentTimeMillis() % 100000).toInt() + 200,
                builder
                    .setContentTitle("Ghost2: " + action)
                    .setContentText(safe.take(140))
                    .setSmallIcon(android.R.drawable.ic_menu_info_details)
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build())
        } catch (e: Exception) { /* notification gaya to bhi kaam ho gaya */ }
    }
}
