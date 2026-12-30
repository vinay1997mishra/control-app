package com.ghost2.control

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread

/* Continuous voice foreground service: ek baar ON karo, dusra app
   khula ho tab bhi background me sunti rahegi, har jawab Hindi
   awaaz me khud bolegi, phir khud sunne lagegi. Automatic band
   nahi hogi — sirf Mr. Wrong band kare (app se ya notification
   se) tabhi band hogi. */
class VoiceService : Service() {

    companion object {
        const val ACTION_START = "com.ghost2.control.VOICE_START"
        const val ACTION_STOP = "com.ghost2.control.VOICE_STOP"
        const val ACTION_SPEAK = "com.ghost2.control.VOICE_SPEAK"
        const val ACTION_EVENT = "com.ghost2.control.VOICE_EVENT"
    }

    private val bases = mapOf(
        "vybed" to "https://vybed-api-iooovy5e7q-uc.a.run.app",
        "tinni" to "https://tinni-api-iooovy5e7q-uc.a.run.app",
        "native" to "https://native-api-iooovy5e7q-uc.a.run.app",
    )
    private var running = false
    private var busy = false
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsOnDone: (() -> Unit)? = null
    private val handler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopVoice()
                return START_NOT_STICKY
            }
            ACTION_SPEAK -> {
                val text = intent.getStringExtra("text").orEmpty()
                if (running && text.isNotBlank()) {
                    stopListeningOnly()
                    speakHindi(text) { scheduleListening(150) }
                }
                return START_STICKY
            }
            else -> {
                // START ya system restart: pref ON hai to chalti rahe.
                val prefs = getSharedPreferences("ghost2", MODE_PRIVATE)
                if (intent?.action == ACTION_START) {
                    prefs.edit().putBoolean("voice_on", true).apply()
                }
                if (!prefs.getBoolean("voice_on", false)) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                running = true
                startForeground(42, buildNotification("Sun rahi hu, bolo"))
                event("state", "on")
                startListening()
                return START_STICKY
            }
        }
    }

    private fun buildNotification(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(
                "ghost2_voice", "Ghost2 Voice",
                NotificationManager.IMPORTANCE_LOW))
        }
        val openIntent = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stopIntent = PendingIntent.getService(
            this, 2, Intent(this, VoiceService::class.java)
                .setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= 26)
            Notification.Builder(this, "ghost2_voice")
        else Notification.Builder(this)
        return builder
            .setContentTitle("Ghost2 voice ON hai")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause,
                "Voice band karo", stopIntent)
            .build()
    }

    private fun updateNotification(text: String) {
        if (!running) return
        try {
            getSystemService(NotificationManager::class.java)
                .notify(42, buildNotification(text))
        } catch (e: Exception) {}
    }

    private fun event(who: String, text: String) {
        val i = Intent(ACTION_EVENT).setPackage(packageName)
        i.putExtra("who", who)
        i.putExtra("text", text)
        sendBroadcast(i)
    }

    private fun stopVoice() {
        running = false
        getSharedPreferences("ghost2", MODE_PRIVATE).edit()
            .putBoolean("voice_on", false).apply()
        handler.removeCallbacksAndMessages(null)
        try { recognizer?.cancel() } catch (e: Exception) {}
        try { recognizer?.destroy() } catch (e: Exception) {}
        recognizer = null
        try { tts?.stop() } catch (e: Exception) {}
        ttsOnDone = null
        event("state", "off")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try { recognizer?.destroy() } catch (e: Exception) {}
        try { tts?.shutdown() } catch (e: Exception) {}
        super.onDestroy()
    }

    private fun scheduleListening(delayMs: Long) {
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({
            if (running && !busy) startListening()
        }, delayMs)
    }

    private fun stopListeningOnly() {
        handler.removeCallbacksAndMessages(null)
        try { recognizer?.cancel() } catch (e: Exception) {}
    }

    private fun startListening() {
        if (!running || busy) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            updateNotification("Mic ki permission do")
            scheduleListening(3000)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            updateNotification("Voice sunna nahi chala, phir koshish kar rahi hu")
            scheduleListening(3000)
            return
        }
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this)
            recognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (running && !busy) {
                        updateNotification("Sun rahi hu, bolo")
                        event("status", "Voice ON — sun rahi hu, bolo")
                    }
                }
                override fun onBeginningOfSpeech() {
                    if (running) event("status", "Sun rahi hu...")
                }
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(error: Int) {
                    // Chup / samajh nahi aaya / network — automatic
                    // band nahi hogi, khud phir sunne lagegi.
                    if (running && !busy) scheduleListening(300)
                }
                override fun onResults(results: Bundle?) {
                    val said = results?.getStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim().orEmpty()
                    if (!running) return
                    if (said.isEmpty()) scheduleListening(250)
                    else sendChat(said)
                }
                override fun onPartialResults(partial: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "hi-IN")
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        // Late jawab nahi: bolna band karte hi jaldi pakde.
        intent.putExtra(
            RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
            800L)
        intent.putExtra(
            RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
            600L)
        intent.putExtra(
            RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 0L)
        try {
            recognizer?.cancel()
            recognizer?.startListening(intent)
        } catch (e: Exception) {
            scheduleListening(1000)
        }
    }

    /* Script bana ke baat: aam baaton ka ready script jawab,
       model ka wait nahi, turant bolegi. Baaki baat model se. */
    private fun scriptReply(text: String): String? {
        val t = text.lowercase()
        return when {
            t.contains("namaste") || t.contains("namaskar") ->
                "Namaste Mr. Wrong, bolo kya baat hai?"
            t.contains("hello") || t.contains("hallo") || t == "hi" ->
                "Hello Mr. Wrong, mai sun rahi hu, bolo."
            t.contains("kaise ho") || t.contains("kaisi ho") ->
                "Mai thik hu Mr. Wrong, tum batao, kaise ho?"
            t.contains("kya kar rahi") || t.contains("kya kar rahe") ->
                "Tumse baat kar rahi hu Mr. Wrong, bolo."
            t.contains("sun rahi") || t.contains("sun rahe") ->
                "Haan Mr. Wrong, sun rahi hu."
            t.contains("shukriya") || t.contains("dhanyavaad") ||
                t.contains("thank") ->
                "Koi baat nahi Mr. Wrong."
            t.contains("tum kaun") || t.contains("tum kon") ||
                t.contains("aap kaun") ->
                "Mai Ghost hu Mr. Wrong, tumhari apni AI."
            t.contains("band karo") || t.contains("chup karo") ->
                "Thik hai Mr. Wrong, voice band kar rahi hu."
            else -> null
        }
    }

    private fun sendChat(text: String) {
        if (busy) return
        busy = true
        stopListeningOnly()
        event("owner", text)
        val script = scriptReply(text)
        if (script != null) {
            busy = false
            event("ghost", script)
            event("status", "Ghost bol rahi hai...")
            updateNotification("Ghost bol rahi hai...")
            speakHindi(script) {
                if (text.lowercase().contains("band karo") ||
                    text.lowercase().contains("chup karo")) {
                    stopVoice()
                } else {
                    event("status", "Voice ON — sun rahi hu, bolo")
                    scheduleListening(150)
                }
            }
            return
        }
        event("status", "Ghost soch rahi hai...")
        updateNotification("Ghost soch rahi hai...")
        val prefs = getSharedPreferences("ghost2", MODE_PRIVATE)
        val appId = prefs.getString("current_app", "tinni") ?: "tinni"
        val token = prefs.getString("token_$appId", "") ?: ""
        val base = bases[appId] ?: bases["tinni"]!!
        thread {
            var reply: String? = null
            var error: String? = null
            try {
                val conn = URL("$base/api/ghost2/chat")
                    .openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.connectTimeout = 15000
                conn.readTimeout = 75000
                conn.setRequestProperty("X-App-Id", appId)
                if (token.isNotEmpty())
                    conn.setRequestProperty("x-owner-session", token)
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use {
                    it.write(JSONObject().put("text", text)
                        .toString().toByteArray())
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream
                    else conn.errorStream
                val body = BufferedReader(InputStreamReader(stream)).readText()
                val json = try { JSONObject(body) }
                    catch (e: Exception) { JSONObject() }
                if (code in 200..299 && json.optBoolean("ok", true)) {
                    reply = json.optString("reply")
                } else {
                    error = json.optString("error", "HTTP $code")
                }
            } catch (e: Exception) {
                error = e.message ?: "network error"
            }
            handler.post {
                busy = false
                if (!running) return@post
                if (error != null || reply.isNullOrBlank()) {
                    val msg = "Jawab nahi aaya, phir bolo"
                    event("ghost", msg)
                    updateNotification(msg)
                    speakHindi(msg) { scheduleListening(150) }
                } else {
                    event("ghost", reply!!)
                    event("status", "Ghost bol rahi hai...")
                    updateNotification("Ghost bol rahi hai...")
                    // Har jawab voice me, Hindi achhe se.
                    speakHindi(reply!!) {
                        event("status", "Voice ON — sun rahi hu, bolo")
                        scheduleListening(150)
                    }
                }
            }
        }
    }

    /* Hindi achhe se bole: hi-IN awaaz chuno, thoda dheere saaf. */
    private fun speakHindi(text: String, onDone: (() -> Unit)? = null) {
        if (text.isBlank()) { onDone?.invoke(); return }
        ttsOnDone = onDone
        fun done() {
            val cb = ttsOnDone; ttsOnDone = null; cb?.invoke()
        }
        fun speakNow() {
            val t = tts ?: run { done(); return }
            val hindi = Locale("hi", "IN")
            t.language = hindi
            try {
                val voice = t.voices?.firstOrNull {
                    it.locale.language == "hi" &&
                        it.locale.country == "IN"
                } ?: t.voices?.firstOrNull { it.locale.language == "hi" }
                if (voice != null) t.voice = voice
            } catch (e: Exception) {}
            t.setSpeechRate(1.0f)
            t.setPitch(1.0f)
            t.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) {
                        handler.post { done() }
                    }
                    @Deprecated("deprecated")
                    override fun onError(id: String?) {
                        handler.post { done() }
                    }
                })
            val r = t.speak(text, TextToSpeech.QUEUE_FLUSH, null,
                "ghost2-" + System.currentTimeMillis())
            if (r == TextToSpeech.ERROR) done()
        }
        if (tts == null) {
            tts = TextToSpeech(this) { status ->
                handler.post {
                    if (status == TextToSpeech.SUCCESS) speakNow()
                    else done()
                }
            }
        } else speakNow()
    }
}
