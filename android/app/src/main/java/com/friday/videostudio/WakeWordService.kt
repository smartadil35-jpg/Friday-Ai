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
import android.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class WakeWordService : Service(), TextToSpeech.OnInitListener {
    private var speech: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ready = false
    private var commandMode = false
    private var authenticationMode = false
    private var restarting = false
    private var languageTag = "hi-IN"

    private val languageIndex: Int
        get() = getSharedPreferences("friday_voice", MODE_PRIVATE).getInt("language_index", 0).coerceIn(0, 3)

    private fun selectedLocale(): String = when (languageIndex) {
        2 -> "ur-PK"
        3 -> "en-IN"
        else -> "hi-IN"
    }

    override fun onCreate() {
        super.onCreate()
        languageTag = selectedLocale()
        tts = TextToSpeech(this, this)
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel("friday_voice", "FRIDAY voice assistant", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onInit(status: Int) {
        ready = status == TextToSpeech.SUCCESS
        if (ready) {
            val result = tts?.setLanguage(Locale.forLanguageTag(languageTag))
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.language = Locale("en", "IN")
            }
        }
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
                val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.lowercase(Locale.ROOT)?.trim().orEmpty()
                handle(phrase)
                restart()
            }
        })
    }

    private fun listen() {
        if (restarting || speech == null) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }
        runCatching { speech?.startListening(intent) }.onFailure { restart() }
    }

    private fun handle(phrase: String) {
        if (phrase.isBlank()) return
        if (authenticationMode) {
            authenticationMode = false
            if (verifyOwnerPhrase(phrase)) {
                commandMode = true
                say(when (languageIndex) {
                    1 -> "पहचान phrase सही है। अब command बताइए।"
                    2 -> "پاس فریز درست ہے۔ اب حکم بتائیں۔"
                    3 -> "Passphrase accepted. Give your command."
                    else -> "Phrase sahi hai boss. Ab command bolo."
                })
            } else {
                commandMode = false
                say(when (languageIndex) {
                    1 -> "गलत phrase। Access denied।"
                    2 -> "غلط phrase۔ رسائی مسترد۔"
                    3 -> "Wrong passphrase. Access denied."
                    else -> "Galat phrase. Access denied."
                })
            }
            return
        }
        if (commandMode) {
            commandMode = false
            runCommand(phrase)
            return
        }
        val wakeWords = listOf("friday", "फ्राइडे", "فرائیڈے", "فریڈے")
        if (wakeWords.any { phrase.contains(it) }) {
            authenticationMode = true
            say(when (languageIndex) {
                1 -> "Owner passphrase बोलिए।"
                2 -> "اپنا owner passphrase بولیں۔"
                3 -> "Please say your owner passphrase."
                else -> "Apna private owner phrase bolo."
            })
        }
    }

    private fun verifyOwnerPhrase(candidate: String): Boolean {
        return runCatching {
            val prefs = getSharedPreferences("friday_voice", MODE_PRIVATE)
            val saltText = prefs.getString("owner_salt", null) ?: return false
            val expectedText = prefs.getString("owner_hash", null) ?: return false
            val salt = Base64.decode(saltText, Base64.NO_WRAP)
            val expected = Base64.decode(expectedText, Base64.NO_WRAP)
            val spec = PBEKeySpec(candidate.trim().toCharArray(), salt, 120000, 256)
            val actual = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            spec.clearPassword()
            java.security.MessageDigest.isEqual(expected, actual)
        }.getOrDefault(false)
    }

    private fun runCommand(phrase: String) {
        when {
            listOf("instagram", "reel", "रील", "انسٹاگرام").any { phrase.contains(it) } ->
                openApp("com.instagram.android", "Opening Instagram.")
            listOf("youtube", "यूट्यूब", "یوٹیوب").any { phrase.contains(it) } ->
                openApp("com.google.android.youtube", "Opening YouTube.")
            listOf("camera", "कैमरा", "کیمرا").any { phrase.contains(it) } ->
                openIntent(Intent("android.media.action.IMAGE_CAPTURE"), "Opening camera.")
            listOf("settings", "setting", "सेटिंग", "ترتیبات").any { phrase.contains(it) } ->
                openIntent(Intent(android.provider.Settings.ACTION_SETTINGS), "Opening settings.")
            listOf("home", "होम", "گھر").any { phrase.contains(it) } ->
                deviceAction(AccessibilityServiceAction.HOME, "Going home.")
            listOf("back", "पीछे", "واپس").any { phrase.contains(it) } ->
                deviceAction(AccessibilityServiceAction.BACK, "Going back.")
            listOf("recent apps", "recents", "हाल के ऐप", "حالیہ ایپس").any { phrase.contains(it) } ->
                deviceAction(AccessibilityServiceAction.RECENTS, "Opening recent apps.")
            listOf("notifications", "notification", "नोटिफिकेशन", "اطلاعات").any { phrase.contains(it) } ->
                deviceAction(AccessibilityServiceAction.NOTIFICATIONS, "Opening notifications.")
            listOf("quick settings", "क्विक सेटिंग", "فوری ترتیبات").any { phrase.contains(it) } ->
                deviceAction(AccessibilityServiceAction.QUICK_SETTINGS, "Opening quick settings.")
            listOf("stop listening", "stop friday", "सुनना बंद", "بند کرو").any { phrase.contains(it) } -> {
                say("FRIDAY listening stopped.")
                stopSelf()
            }
            else -> say(when (languageIndex) {
                1 -> "यह command अभी उपलब्ध नहीं है।"
                2 -> "یہ command ابھی دستیاب نہیں ہے۔"
                3 -> "Command not recognized yet."
                else -> "Ye command abhi available nahi hai."
            })
        }
    }

    private enum class AccessibilityServiceAction { HOME, BACK, RECENTS, NOTIFICATIONS, QUICK_SETTINGS }

    private fun deviceAction(action: AccessibilityServiceAction, reply: String) {
        val service = FridayAccessibilityService.instance
        if (service == null) {
            say("Please enable FRIDAY accessibility service in Android settings first.")
            val intent = Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            return
        }
        val success = when (action) {
            AccessibilityServiceAction.HOME -> service.goHome()
            AccessibilityServiceAction.BACK -> service.goBack()
            AccessibilityServiceAction.RECENTS -> service.showRecents()
            AccessibilityServiceAction.NOTIFICATIONS -> service.showNotifications()
            AccessibilityServiceAction.QUICK_SETTINGS -> service.showQuickSettings()
        }
        say(if (success) reply else "Android ne ye action allow nahi kiya.")
    }

    private fun openApp(pkg: String, reply: String) {
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) say("App not installed.")
        else {
            say(reply)
            runCatching { intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(intent) }
        }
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