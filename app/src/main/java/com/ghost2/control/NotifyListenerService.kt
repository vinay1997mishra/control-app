package com.ghost2.control

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ClipData
import android.content.Intent
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/* Auto reply (2026-12-31): owner ne ek baar permission diya, ab
   naye message par Ghost2 khud jawab de deti hai — baar baar
   permission nahi maangti. WhatsApp jaise messaging app ke
   notification ke "reply" button se seedha jawab jata hai, app
   kholne ki zarurat nahi. Password/OTP/paisa wale message par
   kabhi jawab nahi. Sirf owner ke ON karne par chalta hai. */
class NotifyListenerService : NotificationListenerService() {

    companion object {
        private val REPLY_PKGS = setOf(
            "com.whatsapp", "com.whatsapp.w4b",
            "org.telegram.messenger", "org.telegram.plus",
            "com.instagram.android", "com.facebook.orca",
            "com.google.android.apps.messaging",
            "com.samsung.android.messaging",
        )
        private val SENSITIVE =
            Regex("(otp|password|passwd|pin|cvv|upi|bank|payment|balance)",
                RegexOption.IGNORE_CASE)
    }

    private val recent = HashMap<String, Long>()

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val s = sbn ?: return
        // Network (AI reply) ho sakti hai, isliye alag thread par.
        thread { try { handle(s) } catch (e: Exception) { /* chup-chaap agla */ } }
    }

    private fun handle(s: StatusBarNotification) {
        val prefs = getSharedPreferences("ghost2", MODE_PRIVATE)
        if (!prefs.getBoolean("bridge_on", false)) return
        if (!prefs.getBoolean("auto_reply_granted", false)) return
        if (!REPLY_PKGS.contains(s.packageName)) return
        val n = s.notification ?: return
        val extras = n.extras ?: return
        val incoming = extras.getCharSequence(Notification.EXTRA_TEXT)
            ?.toString()?.trim().orEmpty()
        if (incoming.isEmpty()) return
        if (SENSITIVE.containsMatchIn(incoming)) return
        val key = s.key ?: (s.packageName + "|" + incoming)
        val now = System.currentTimeMillis()
        synchronized(recent) {
            recent.entries.removeAll { it.value < now - 600000 }
            if ((recent[key] ?: 0L) > now - 60000) return
            recent[key] = now
        }
        val fixed = (prefs.getString("auto_reply_text", "") ?: "").trim()
        // AI mode (2026-12-31): Ghost khud jawab likhe; model band
        // ho to fixed text fallback.
        val aiOn = prefs.getBoolean("ai_reply_granted", false)
        val reply = if (aiOn) aiReply(prefs, incoming).ifBlank { fixed } else fixed
        if (reply.isBlank()) return
        val sent = tryDirectReply(n, reply)
        if (sent) {
            val appId = prefs.getString("current_app", "tinni") ?: "tinni"
            notifyOwner("auto reply", s.packageName)
            thread {
                try { logAutoReply(appId, reply) } catch (e: Exception) {}
            }
        }
    }

    /* AI reply (2026-12-31): backend se model ka likha jawab laata
       hai. Password/OTP/paisa wale message par khali (chup). */
    private fun aiReply(prefs: android.content.SharedPreferences,
                        incoming: String): String {
        val appId = prefs.getString("current_app", "tinni") ?: "tinni"
        val base = bases[appId] ?: bases["tinni"]!!
        val token = prefs.getString("token_" + appId, "") ?: ""
        return try {
            val conn = URL(base + "/api/ghost2/phone/auto/ai-reply")
                .openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 15000
            // Model thanda ho to pehla jawab der se — isliye lamba
            conn.readTimeout = 75000
            conn.setRequestProperty("X-App-Id", appId)
            if (token.isNotEmpty())
                conn.setRequestProperty("x-owner-session", token)
            conn.setRequestProperty("Content-Type", "application/json")
            conn.doOutput = true
            conn.outputStream.use {
                it.write(JSONObject()
                    .put("incoming", incoming)
                    .put("fallback", prefs.getString("auto_reply_text", "") ?: "")
                    .toString().toByteArray())
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = if (stream == null) ""
                else BufferedReader(InputStreamReader(stream)).readText()
            JSONObject(text).optString("reply").trim()
        } catch (e: Exception) { "" }
    }

    /* Notification ke reply action se seedha jawab (app khole bina). */
    private fun tryDirectReply(n: Notification, reply: String): Boolean {
        val actions = n.actions ?: return false
        for (action in actions) {
            val inputs = action.remoteInputs ?: continue
            val ri = inputs.firstOrNull() ?: continue
            try {
                val intent = Intent()
                val bundle = android.os.Bundle()
                bundle.putCharSequence(ri.resultKey, reply)
                RemoteInput.addResultsToIntent(arrayOf(ri), intent, bundle)
                try {
                    intent.clipData = ClipData.newPlainText(ri.resultKey, reply)
                } catch (e: Exception) {}
                action.actionIntent.send(this, 0, intent)
                return true
            } catch (e: Exception) { /* agla action try */ }
        }
        return false
    }

    /* Backend feed me bhi likho (jo jo kiya wo owner ko dikhe). */
    private fun logAutoReply(appId: String, reply: String) {
        val base = bases[appId] ?: bases["tinni"]!!
        val token = getSharedPreferences("ghost2", MODE_PRIVATE)
            .getString("token_" + appId, "") ?: ""
        val conn = URL(base + "/api/ghost2/phone/auto/reply")
            .openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 15000
        conn.readTimeout = 20000
        conn.setRequestProperty("X-App-Id", appId)
        if (token.isNotEmpty())
            conn.setRequestProperty("x-owner-session", token)
        conn.setRequestProperty("Content-Type", "application/json")
        conn.doOutput = true
        conn.outputStream.use {
            it.write(JSONObject().put("text", reply).toString().toByteArray())
        }
        try { conn.responseCode } catch (e: Exception) {}
    }

    private fun notifyOwner(action: String, detail: String) {
        try {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(NotificationChannel(
                    "ghost2_actions", "Ghost2 Actions",
                    NotificationManager.IMPORTANCE_DEFAULT))
            }
            val open = PendingIntent.getActivity(
                this, 8, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val builder = if (Build.VERSION.SDK_INT >= 26)
                Notification.Builder(this, "ghost2_actions")
            else Notification.Builder(this)
            nm.notify(
                (System.currentTimeMillis() % 100000).toInt() + 700,
                builder
                    .setContentTitle("Ghost2: " + action)
                    .setContentText(detail.take(140))
                    .setSmallIcon(android.R.drawable.ic_menu_info_details)
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build())
        } catch (e: Exception) {}
    }

    private val bases = mapOf(
        "vybed" to "https://vybed-api-iooovy5e7q-uc.a.run.app",
        "tinni" to "https://tinni-api-iooovy5e7q-uc.a.run.app",
        "native" to "https://native-api-iooovy5e7q-uc.a.run.app",
    )
}
