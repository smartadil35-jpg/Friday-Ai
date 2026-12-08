package com.friday.videostudio

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import java.util.Locale

class WakeWordService : Service(), TextToSpeech.OnInitListener {
    private var speech: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ready = false
    private var commandMode = false
    private var restarting = false

    override fun onCreate() {
        super.onCreate()
        tts = TextToSpeech(this, this)
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel("friday_voice", "FRIDAY voice assistant", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onInit(status: Int) {
        ready = status == TextToSpeech.SUCCESS
        tts?.language = Locale("en", "IN")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val note = NotificationCompat.Builder(this, "friday_voice")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("FRIDAY voice assistant active")
            .setContentText("Say Friday, then a command. Stop listening from the FRIDAY app.")
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(42, note, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(42, note)
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { stopSelf(); return START_NOT_STICKY }
        if (speech == null) createRecognizer()
        listen()
        return START_STICKY
    }

    private fun createRecognizer() {
        speech = SpeechRecognizer.createSpeechRecognizer(this)
        speech?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: android.os.Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
            override fun onPartialResults(partialResults: android.os.Bundle?) {}
            override fun onError(error: Int) { restart() }
            override fun onResults(results: android.os.Bundle?) {
                val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.lowercase(Locale.ROOT).orEmpty()
                handle(phrase)
                restart()
            }
        })
    }

    private fun listen() {
        if (restarting || speech == null) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 2)
        }
        runCatching { speech?.startListening(intent) }.onFailure { restart() }
    }

    private fun handle(phrase: String) {
        if (!commandMode) {
            if (phrase.contains("friday") || phrase.contains("फ्राइडे")) {
                commandMode = true
                say("Yes boss, I'm here.")
            }
            return
        }
        commandMode = false
        when {
            phrase.contains("instagram") || phrase.contains("reel") || phrase.contains("रील") -> openApp("com.instagram.android", "Opening Instagram.")
            phrase.contains("youtube") || phrase.contains("यूट्यूब") -> openApp("com.google.android.youtube", "Opening YouTube.")
            phrase.contains("camera") || phrase.contains("कैमरा") -> openIntent(Intent("android.media.action.IMAGE_CAPTURE"), "Opening camera.")
            phrase.contains("settings") || phrase.contains("सेटिंग") -> openIntent(Intent(android.provider.Settings.ACTION_SETTINGS), "Opening settings.")
            else -> say("Command not recognized.")
        }
    }

    private fun openApp(pkg: String, reply: String) {
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) say("App not installed.")
        else { say(reply); runCatching { intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(intent) } }
    }

    private fun openIntent(intent: Intent, reply: String) {
        say(reply)
        runCatching { intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(intent) }
    }

    private fun say(value: String) {
        if (ready) tts?.speak(value, TextToSpeech.QUEUE_FLUSH, null, "friday_reply")
    }

    private fun restart() {
        restarting = true
        android.os.Handler(mainLooper).postDelayed({
            restarting = false
            if (speech != null) listen()
        }, 900)
    }

    override fun onDestroy() {
        speech?.destroy()
        speech = null
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}