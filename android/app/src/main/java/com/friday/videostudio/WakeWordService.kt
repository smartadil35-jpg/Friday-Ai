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
import android.speech.tts.UtteranceProgressListener
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import java.util.Locale
import android.Manifest
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.BatteryManager
import android.content.IntentFilter
import android.net.Uri
import java.text.SimpleDateFormat
import java.util.Date
import androidx.core.content.ContextCompat

private const val FRIDAY_AUDIO_LEVEL_ACTION = "com.friday.videostudio.FRIDAY_AUDIO_LEVEL"

class WakeWordService : Service(), TextToSpeech.OnInitListener {
    private var speech: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ready = false
    private var commandMode = false
    private var restarting = false
    private var listening = false
    private var languageTag = "hi-IN"
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    @Volatile private var speaking = false
    private val commandTimeout = Runnable { commandMode = false }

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
    }

    override fun onInit(status: Int) {
        ready = status == TextToSpeech.SUCCESS
        if (ready) {
            val result = tts?.setLanguage(Locale.forLanguageTag(languageTag))
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.language = Locale("en", "IN")
            }
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    speaking = true
                }
                override fun onDone(utteranceId: String?) {
                    mainHandler.post {
                        speaking = false
                        restart(350L)
                    }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.post {
                        speaking = false
                        restart(500L)
                    }
                }
                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                    mainHandler.post {
                        speaking = false
                        restart(350L)
                    }
                }
            })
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
            override fun onRmsChanged(rmsdB: Float) {
                val level = ((rmsdB + 2.0f) / 18.0f).coerceIn(0f, 1f)
                sendBroadcast(Intent(FRIDAY_AUDIO_LEVEL_ACTION).putExtra("level", level))
            }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                sendBroadcast(Intent(FRIDAY_AUDIO_LEVEL_ACTION).putExtra("level", 0f))
            }
            override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
            override fun onPartialResults(partialResults: android.os.Bundle?) {}
            override fun onError(error: Int) {
                sendBroadcast(Intent(FRIDAY_AUDIO_LEVEL_ACTION).putExtra("level", 0f))
                listening = false
                val delay = when (error) {
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 1400L
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                    SpeechRecognizer.ERROR_SERVER -> 1800L
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        say("Microphone permission nahi hai. FRIDAY app mein allow karo.")
                        2500L
                    }
                    else -> 850L
                }
                restart(delay)
            }
            override fun onResults(results: android.os.Bundle?) {
                sendBroadcast(Intent(FRIDAY_AUDIO_LEVEL_ACTION).putExtra("level", 0f))
                listening = false
                val phrases = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.map { it.trim() }
                    ?.filter { it.isNotBlank() }.orEmpty()

                val wakeCandidate = phrases.firstOrNull { containsWakeWord(normalize(it)) }
                handle(wakeCandidate ?: phrases.firstOrNull().orEmpty())
                restart()
            }
        })
    }

    private fun listen() {
        if (restarting || listening || speaking || speech == null) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1200L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
        }
        listening = true
        runCatching { speech?.startListening(intent) }.onFailure { listening = false; restart() }
    }

    private fun normalize(value: String): String =
        value.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    private fun containsWakeWord(value: String): Boolean =
        Regex("""(^|\s)(friday|फ्राइडे|فرائیڈے|فریڈے)(\s|$)""", RegexOption.IGNORE_CASE).containsMatchIn(value)

    private fun handle(phrase: String) {
        val clean = normalize(phrase)
        if (clean.isBlank()) return

        if (commandMode) {
            commandMode = false
            mainHandler.removeCallbacks(commandTimeout)
            runCommand(clean)
            return
        }

        val wake = Regex("""(^|\s)(friday|फ्राइडे|فرائیڈے|فریڈے)(\s|$)""", RegexOption.IGNORE_CASE).find(clean)
            ?: return
        val command = clean.substring(wake.range.last + 1)
            .replace(Regex("""^(hey|hello|hi|please|boss|یار|भाई|جی)\s+"""), "")
            .trim()
        if (command.isNotBlank()) {
            commandMode = false
            mainHandler.removeCallbacks(commandTimeout)
            runCommand(command)
        } else {
            commandMode = true
            mainHandler.removeCallbacks(commandTimeout)
            mainHandler.postDelayed(commandTimeout, 9000L)
            say(when (languageIndex) {
                1 -> "जी, बोलिए।"
                2 -> "جی، بولیں۔"
                3 -> "Yes, I'm listening."
                else -> "Ji, boliye."
            })
        }
    }

    private fun hasAny(phrase: String, words: List<String>): Boolean = words.any { phrase.contains(it) }

    private fun runCommand(phrase: String) {
        when {
            listOf("whatsapp", "واٹس ایپ", "व्हाट्सएप").any { phrase.contains(it) } ->
                openApp("com.whatsapp", "Opening WhatsApp.")
            listOf("chrome", "browser", "ब्राउज़र", "کروم").any { phrase.contains(it) } ->
                openApp("com.google.android.chrome", "Opening Chrome.")
            listOf("maps", "map", "नक्शा", "گوگل میپس").any { phrase.contains(it) } ->
                openApp("com.google.android.apps.maps", "Opening Maps.")
            listOf("gmail", "जीमेल", "جی میل").any { phrase.contains(it) } ->
                openApp("com.google.android.gm", "Opening Gmail.")
            listOf("telegram", "टेलीग्राम", "ٹیلیگرام").any { phrase.contains(it) } ->
                openApp("org.telegram.messenger", "Opening Telegram.")
            listOf("contacts", "contact", "कॉन्टैक्ट", "رابطے").any { phrase.contains(it) } ->
                openIntent(Intent(Intent.ACTION_VIEW, android.provider.ContactsContract.Contacts.CONTENT_URI), "Opening contacts.")
            listOf("instagram", "reel", "रील", "انسٹاگرام").any { phrase.contains(it) } ->
                openApp("com.instagram.android", "Opening Instagram.")
            isYouTubePhrase(phrase) && hasAny(phrase, listOf("settings", "setting", "सेटिंग", "ترتیبات")) ->
                openYouTubeSettings()
            isYouTubePhrase(phrase) && hasAny(phrase, listOf("pause", "रोक", "روک", "وقفہ")) ->
                controlYouTubePlayback(false, false)
            isYouTubePhrase(phrase) && hasAny(phrase, listOf("play", "resume", "चलाओ", "چلاؤ")) ->
                controlYouTubePlayback(true, false)
            isYouTubePhrase(phrase) && hasAny(phrase, listOf("close", "exit", "band", "बंद", "بند")) ->
                controlYouTubePlayback(false, true)
            isYouTubePhrase(phrase) ->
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
            phrase.startsWith("tap ") || phrase.startsWith("click ") || phrase.startsWith("press ") ->
                clickScreenLabel(phrase.substringAfter(" ").trim())
            phrase.startsWith("type ") || phrase.startsWith("write ") ->
                typeScreenText(phrase.substringAfter(" ").trim())
            listOf("read screen", "read this screen", "what is on screen", "screen par kya hai", "स्क्रीन पढ़ो", "اسکرین پڑھو").any { phrase.contains(it) } ->
                readScreenText()
            Regex("""(?:call|dial|phone|कॉल|फोन)\s+([+0-9][0-9 -]{5,})""").find(phrase) != null -> {
                val number = Regex("""(?:call|dial|phone|कॉल|फोन)\s+([+0-9][0-9 -]{5,})""")
                    .find(phrase)!!.groupValues[1].replace(" ", "").replace("-", "")
                openIntent(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")), "Dialer opened. Review the number and tap call yourself.")
            }
            listOf("flashlight on", "torch on", "टॉर्च चालू", "لائٹ آن").any { phrase.contains(it) } ->
                setFlashlight(true)
            listOf("flashlight off", "torch off", "टॉर्च बंद", "لائٹ بند").any { phrase.contains(it) } ->
                setFlashlight(false)
            listOf("volume up", "आवाज बढ़ाओ", "آواز بڑھاؤ").any { phrase.contains(it) } -> adjustVolume(AudioManager.ADJUST_RAISE)
            listOf("volume down", "आवाज कम", "آواز کم").any { phrase.contains(it) } -> adjustVolume(AudioManager.ADJUST_LOWER)
            listOf("mute volume", "mute sound", "म्यूट", "آواز بند").any { phrase.contains(it) } -> adjustVolume(AudioManager.ADJUST_MUTE)
            listOf("what time", "time now", "समय क्या", "وقت کیا").any { phrase.contains(it) } ->
                say("Abhi " + SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date()) + " baj rahe hain.")
            listOf("battery", "battery status", "बैटरी", "بیٹری").any { phrase.contains(it) } -> sayBattery()
            listOf("lock screen", "lock phone", "फोन लॉक", "موبائل لاک").any { phrase.contains(it) } ->
                deviceAction(AccessibilityServiceAction.LOCK, "Phone lock requested.")
            listOf("scroll down", "नीचे स्क्रॉल", "نیچے اسکرول").any { phrase.contains(it) } ->
                deviceAction(AccessibilityServiceAction.SCROLL_DOWN, "Scrolling down.")
            listOf("scroll up", "ऊपर स्क्रॉल", "اوپر اسکرول").any { phrase.contains(it) } ->
                deviceAction(AccessibilityServiceAction.SCROLL_UP, "Scrolling up.")
            listOf("power menu", "power options", "पावर मेन्यू").any { phrase.contains(it) } ->
                deviceAction(AccessibilityServiceAction.POWER, "Opening power menu.")
            listOf("stop listening", "stop friday", "सुनना बंद", "بند کرو").any { phrase.contains(it) } -> {
                say("FRIDAY listening stopped.")
                stopSelf()
            }
            else -> {
                if (FridayAiSession.isReady()) {
                    say("Ek second, main check karta hoon.")
                    FridayAiSession.ask(phrase) { answer ->
                        android.os.Handler(mainLooper).post { say(answer) }
                    }
                } else say(when (languageIndex) {
                    1 -> "यह command अभी उपलब्ध नहीं है। AI Brain login ke liye FRIDAY app खोलें।"
                    2 -> "یہ حکم ابھی دستیاب نہیں۔ AI Brain login کے لیے FRIDAY app کھولیں۔"
                    3 -> "That command is not available locally. Sign in to FRIDAY AI Brain in the app."
                    else -> "Ye command local list mein nahi hai. AI Brain ke liye FRIDAY app mein login karo."
                })
            }
        }
    }

    private fun clickScreenLabel(label: String) {
        val service = FridayAccessibilityService.instance
        if (service == null) {
            say("Pehle FRIDAY device control accessibility setting enable karo.")
            startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        if (label.isBlank()) {
            say("Button ka naam bolo. Example: tap Search.")
            return
        }
        val clicked = service.clickVisibleLabel(label)
        say(if (clicked) "Tapped $label." else "Ye button nahi mila ya action sensitive hai. Send, pay, delete, allow, upload aur publish main voice se nahi tap karta. Screen par khud confirm karo.")
    }

    private fun typeScreenText(value: String) {
        val service = FridayAccessibilityService.instance
        if (service == null) {
            say("Pehle FRIDAY device control accessibility setting enable karo.")
            startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        val done = service.setTextInFocusedField(value)
        say(if (done) "Text field mein likh diya. Send ya submit tum khud check karke karna." else "Focused normal text field nahi mila. Password fields mein voice typing block hai.")
    }

    private fun readScreenText() {
        val service = FridayAccessibilityService.instance
        if (service == null) {
            say("Pehle FRIDAY device control accessibility setting enable karo.")
            startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        say(service.readVisibleText())
    }

    private enum class AccessibilityServiceAction { HOME, BACK, RECENTS, NOTIFICATIONS, QUICK_SETTINGS, LOCK, SCROLL_DOWN, SCROLL_UP, POWER }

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
            AccessibilityServiceAction.LOCK -> service.lockScreen()
            AccessibilityServiceAction.SCROLL_DOWN -> service.scrollDown()
            AccessibilityServiceAction.SCROLL_UP -> service.scrollUp()
            AccessibilityServiceAction.POWER -> service.showPowerDialog()
        }
        say(if (success) reply else "Android ne ye action allow nahi kiya.")
    }

    private fun adjustVolume(direction: Int) {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
        say("Volume updated.")
    }

    private fun sayBattery() {
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val percent = if (level >= 0 && scale > 0) (level * 100 / scale) else -1
        say(if (percent >= 0) "Battery $percent percent." else "Battery status unavailable.")
    }

    private fun setFlashlight(enabled: Boolean) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            say("Flashlight permission nahi hai. FRIDAY app kholo aur camera permission allow karo.")
            return
        }
        runCatching {
            val camera = getSystemService(CAMERA_SERVICE) as CameraManager
            val id = camera.cameraIdList.firstOrNull { cameraId ->
                camera.getCameraCharacteristics(cameraId).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: throw IllegalStateException("Flashlight not available")
            camera.setTorchMode(id, enabled)
            say(if (enabled) "Flashlight on." else "Flashlight off.")
        }.onFailure { say("Flashlight control failed.") }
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

    private fun isYouTubePhrase(phrase: String): Boolean =
        hasAny(phrase, listOf("youtube", "you tube", "यूट्यूब", "یوٹیوب"))

    private fun openYouTubeSettings() {
        val accessibility = FridayAccessibilityService.instance
        val launch = packageManager.getLaunchIntentForPackage("com.google.android.youtube")
        if (launch == null) {
            say("YouTube app installed nahi hai.")
            return
        }
        val alreadyOpen = accessibility?.isYouTubeForeground() == true
        if (!alreadyOpen) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(launch) }.onFailure {
                say("YouTube open nahi ho paya.")
                return
            }
        }
        say("YouTube settings khol raha hoon.")
        mainHandler.postDelayed({
            val service = FridayAccessibilityService.instance
            val profileOpened = service?.clickFirstVisibleLabel(
                listOf("You", "Account", "Profile", "You tab", "Your account", "आप", "खाता", "پروفائل")
            ) == true
            if (profileOpened) {
                mainHandler.postDelayed({
                    val opened = FridayAccessibilityService.instance?.clickFirstVisibleLabel(
                        listOf("Settings", "सेटिंग", "ترتیبات")
                    ) == true
                    say(if (opened) "YouTube settings khul gayi." else "Profile khul gaya. Settings option screen par select karo ya bolo Friday tap Settings.")
                }, 900L)
            } else {
                say("YouTube khol diya. Profile ya You tab par jaakar Settings bolo.")
            }
        }, if (alreadyOpen) 350L else 1500L)
    }

    private fun controlYouTubePlayback(play: Boolean, goHome: Boolean) {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        val keyCode = if (play) KeyEvent.KEYCODE_MEDIA_PLAY else KeyEvent.KEYCODE_MEDIA_PAUSE
        runCatching {
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
        if (goHome) {
            val service = FridayAccessibilityService.instance
            if (service?.isYouTubeForeground() == true) {
                service.goHome()
                say("YouTube pause karke Home par aa gaya.")
            } else {
                say("Media pause command bhej diya. YouTube background mein ho sakta hai.")
            }
        } else {
            say(if (play) "YouTube play command bhej diya." else "YouTube pause command bhej diya.")
        }
    }

    private fun say(value: String) {
        if (ready) {
            speaking = true
            val result = tts?.speak(value, TextToSpeech.QUEUE_FLUSH, null, "friday_reply")
            if (result == TextToSpeech.ERROR) {
                speaking = false
                restart(500L)
            }
        } else {
            restart(500L)
        }
    }

    private fun restart(delayMs: Long = 850L) {
        if (restarting) return
        restarting = true
        mainHandler.postDelayed({
            restarting = false
            if (speech == null) return@postDelayed
            if (speaking) restart(500L) else listen()
        }, delayMs)
    }

    override fun onDestroy() {
        listening = false
        mainHandler.removeCallbacks(commandTimeout)
        mainHandler.removeCallbacksAndMessages(null)
        speech?.destroy()
        speech = null
        speaking = false
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}