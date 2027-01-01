package com.friday.videostudio

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import java.util.Locale
import android.Manifest
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.BatteryManager
import android.content.IntentFilter
import android.net.Uri
import android.provider.ContactsContract
import java.text.SimpleDateFormat
import java.util.Date
import androidx.core.content.ContextCompat
import org.vosk.Recognizer
import org.vosk.android.SpeechService
import org.vosk.android.RecognitionListener as VoskRecognitionListener

class WakeWordService : Service(), TextToSpeech.OnInitListener {
    private var speech: SpeechService? = null
    private var voskRecognizer: Recognizer? = null
    private var voskModel: org.vosk.Model? = null
    private var tts: TextToSpeech? = null
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val recoveryExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    @Volatile private var destroyed = false
    private var modelLoading = false
    private var retryAttempt = 0
    private var recognitionStartedAt = 0L
    private var lastRecognitionCallbackAt = 0L
    private var lastPartialPersistAt = 0L
    private var pausedForTts = false
    private var lastPartialTranscript = ""
    private var lastHandledPhrase = ""
    private var lastHandledAt = 0L
    private val audioWatchdog = object : Runnable {
        override fun run() {
            if (destroyed) return
            if (listening && !pausedForTts) {
                val now = android.os.SystemClock.elapsedRealtime()
                val reference = if (lastRecognitionCallbackAt > 0L) lastRecognitionCallbackAt else recognitionStartedAt
                val silentFor = if (reference > 0L) now - reference else Long.MAX_VALUE
                if (silentFor > 8_000L) {
                    val failure = IllegalStateException("No Vosk audio callbacks for ${silentFor}ms; rebuilding microphone session.")
                    FridayCrashReporter.trace(this@WakeWordService, "Vosk audio watchdog detected a stale recognizer", failure)
                    restart(failure)
                    return
                }
            }
            mainHandler.postDelayed(this, 4_000L)
        }
    }
    private val commandSessionExpiry = object : Runnable {
        override fun run() {
            if (destroyed || !commandMode) return
            val remaining = commandExpiresAt - android.os.SystemClock.elapsedRealtime()
            if (remaining > 0L) {
                mainHandler.postDelayed(this, remaining)
                return
            }
            commandMode = false
            commandExpiresAt = 0L
            FridayCrashReporter.trace(this@WakeWordService, "Wake command session expired after inactivity")
            setAvatarActivityState(if (listening && !pausedForTts) "listening" else "idle")
        }
    }

    @Volatile private var ready = false
    @Volatile private var pendingSpeechText: String? = null
    @Volatile private var commandMode = false
    private var restarting = false
    private var listening = false
    private var languageTag = "hi-IN"
    @Volatile private var commandExpiresAt = 0L
    private var activeSpeechText: String = ""
    private data class VoiceContact(val name: String, val number: String)
    private var pendingCallContact: VoiceContact? = null
    private var pendingCallChoices: List<VoiceContact> = emptyList()
    private var pendingCallExpiresAt = 0L

    private val languageIndex: Int
        get() = getSharedPreferences("friday_voice", MODE_PRIVATE).getInt("language_index", 0).coerceIn(0, 3)

    private fun selectedLocale(): String = when (languageIndex) {
        2 -> "ur-PK"
        3 -> "en-IN"
        else -> "hi-IN"
    }

    override fun onCreate() {
        super.onCreate()
        FridayCrashReporter.trace(this, "WakeWordService.onCreate")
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
            // Prefer an installed female voice for the selected language; Android/OEM voice packs vary.
            val voices = tts?.voices.orEmpty()
            val language = Locale.forLanguageTag(languageTag).language
            val femaleVoice = voices.firstOrNull { voice ->
                voice.locale.language == language &&
                    Regex("female|woman|feminine|zira|heera|kalpana|priya", RegexOption.IGNORE_CASE).containsMatchIn(voice.name)
            } ?: voices.firstOrNull { voice ->
                voice.locale.language == language && !voice.isNetworkConnectionRequired
            }
            if (femaleVoice != null) tts?.voice = femaleVoice
            tts?.setPitch(1.12f)
            tts?.setSpeechRate(0.92f)
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    setAvatarSpeechState(true, 0.38f)
                }

                override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                    val character = activeSpeechText.getOrNull(start)?.lowercaseChar()
                    val openness = when (character) {
                        'a', 'e', 'i', 'o', 'u', 'आ', 'इ', 'ई', 'उ', 'ऊ', 'ए', 'ऐ', 'ओ', 'औ' -> 0.92f
                        ' ', '.', ',', '!', '?', '।', '،' -> 0.12f
                        null -> 0.38f
                        else -> 0.42f
                    }
                    setAvatarSpeechState(true, openness)
                }

                override fun onDone(utteranceId: String?) {
                    setAvatarSpeechState(false, 0f)
                }

                override fun onError(utteranceId: String?) {
                    setAvatarSpeechState(false, 0f)
                }
            })
            // TTS initialization is asynchronous. Speak the most recent queued reply
            // instead of silently dropping commands received during startup.
            pendingSpeechText?.also { queued ->
                pendingSpeechText = null
                mainHandler.post { say(queued) }
            }
        } else {
            FridayCrashReporter.trace(this, "Android TextToSpeech initialization failed: status=$status")
            FridaySystemMonitor.recordError("Text-to-speech", "Android TTS initialization failed (status=$status).")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        FridayCrashReporter.trace(this, "onStartCommand entered")
        if (intent?.action == ACTION_STOP_LISTENING) {
            commandMode = false
            commandExpiresAt = 0L
            mainHandler.removeCallbacks(commandSessionExpiry)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            FridayCrashReporter.trace(this, "Microphone permission missing in service")
            FridaySystemMonitor.recordError("Voice service", "Microphone permission was revoked before listening started.")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val openApp = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openPending = android.app.PendingIntent.getActivity(
            this, 42, openApp,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, WakeWordService::class.java).setAction(ACTION_STOP_LISTENING)
        val stopPending = android.app.PendingIntent.getService(
            this, 43, stopIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        val note = NotificationCompat.Builder(this, "friday_voice")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("FRIDAY voice assistant active")
            .setContentText("Say Friday, then your command.")
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_media_pause, "Stop listening", stopPending)
            .setOngoing(true).build()
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(42, note, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(42, note)
            }
        } catch (error: SecurityException) {
            FridayCrashReporter.trace(this, "startForeground denied", error)
            FridaySystemMonitor.recordError("Voice service foreground start", error.message ?: "Android denied microphone foreground service.")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (modelLoading) {
            FridayCrashReporter.trace(this, "Vosk model load already in progress; ignoring duplicate start")
            return START_STICKY
        }
        if (speech != null) {
            FridayCrashReporter.trace(this, "SpeechService already initialized; keeping the existing microphone session")
            if (!listening && !restarting) listen()
            return START_STICKY
        }
        modelLoading = true
        FridayCrashReporter.trace(this, "Foreground service active; requesting Vosk model")
        FridayVoskEngine.load(this) { model, error ->
            modelLoading = false
            if (destroyed) return@load
            FridayCrashReporter.trace(this, "Vosk model callback; loaded=${model != null}; error=${error ?: "none"}")
            if (model == null) {
                FridaySystemMonitor.recordError("Vosk model", error ?: "Offline Hindi model failed to load.")
                say("Boss, offline voice model load nahi hua. FRIDAY diagnostics check karo.")
                stopSelf()
                return@load
            }
            runCatching {
                voskModel = model
                createSpeechService()
                FridayCrashReporter.trace(this, "SpeechService created; starting listener")
                listen()
            }.onFailure { failure ->
                FridayCrashReporter.trace(this, "Vosk initialization failed", failure)
                FridaySystemMonitor.recordError("Vosk microphone", failure.message ?: "Could not start offline microphone.")
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun createSpeechService() {
        val model = voskModel ?: throw IllegalStateException("Vosk model is not loaded.")
        val recognizer = FridayVoskEngine.createRecognizer(model)
        try {
            val service = SpeechService(recognizer, 16000.0f)
            voskRecognizer = recognizer
            speech = service
            FridayCrashReporter.trace(this, "SpeechService and AudioRecord initialized")
        } catch (error: Exception) {
            runCatching { recognizer.close() }
            throw error
        }
    }

    private fun listen() {
        FridayCrashReporter.trace(this, "listen() called; speechReady=${speech != null}; listening=$listening; restarting=$restarting")
        if (destroyed || restarting || listening) return
        val activeSpeech = speech ?: return
        listening = true
        setAvatarActivityState("listening")
        val started = try {
            activeSpeech.startListening(object : VoskRecognitionListener {
                override fun onPartialResult(hypothesis: String?) {
                    retryAttempt = 0
                    lastRecognitionCallbackAt = android.os.SystemClock.elapsedRealtime()
                    val phrase = FridayVoskEngine.transcript(hypothesis.orEmpty())
                    if (phrase.isNotBlank() && phrase != lastPartialTranscript) {
                        lastPartialTranscript = phrase
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (now - lastPartialPersistAt >= 1_000L) {
                            lastPartialPersistAt = now
                            getSharedPreferences("friday_voice", MODE_PRIVATE).edit()
                                .putString("last_voice_partial", phrase.take(160))
                                .apply()
                        }
                    }
                }

                override fun onResult(hypothesis: String?) {
                    retryAttempt = 0
                    lastRecognitionCallbackAt = android.os.SystemClock.elapsedRealtime()
                    handleRecognitionResult(hypothesis, "endpoint")
                }

                override fun onFinalResult(hypothesis: String?) {
                    retryAttempt = 0
                    lastRecognitionCallbackAt = android.os.SystemClock.elapsedRealtime()
                    handleRecognitionResult(hypothesis, "final")
                }

                override fun onError(exception: Exception?) {
                    if (destroyed) return
                    listening = false
                    setAvatarActivityState("idle")
                    FridayCrashReporter.trace(this@WakeWordService, "Vosk recognition callback onError", exception)
                    FridaySystemMonitor.recordError(
                        "Vosk recognition",
                        exception?.let { "${it.javaClass.simpleName}: ${it.message ?: "no message"}" }
                            ?: "Offline recognition error (no exception detail)."
                    )
                    restart(exception)
                }

                override fun onTimeout() {}
            })
        } catch (error: Exception) {
            listening = false
            FridayCrashReporter.trace(this, "SpeechService.startListening threw", error)
            FridaySystemMonitor.recordError("Vosk startListening", "${error.javaClass.simpleName}: ${error.message}")
            restart(error)
            return
        }

        if (!started) {
            // Vosk returns false while its thread reference exists. The thread may
            // nevertheless have died; accept it only when its callback heartbeat is fresh.
            val now = android.os.SystemClock.elapsedRealtime()
            val reference = if (lastRecognitionCallbackAt > 0L) lastRecognitionCallbackAt else recognitionStartedAt
            val heartbeatAge = if (reference > 0L) now - reference else Long.MAX_VALUE
            if (heartbeatAge <= 8_000L) {
                listening = true
                activeSpeech.setPause(pausedForTts)
                mainHandler.removeCallbacks(audioWatchdog)
                mainHandler.postDelayed(audioWatchdog, 4_000L)
                FridayCrashReporter.trace(this, "Vosk recognizer thread already exists; audio heartbeat is fresh (${heartbeatAge}ms)")
            } else {
                listening = false
                restart(IllegalStateException("Vosk thread exists but audio callback heartbeat is stale (${heartbeatAge}ms)."))
            }
        } else {
            val now = android.os.SystemClock.elapsedRealtime()
            recognitionStartedAt = now
            lastRecognitionCallbackAt = now
            listening = true
            pausedForTts = false
            mainHandler.removeCallbacks(audioWatchdog)
            mainHandler.postDelayed(audioWatchdog, 4_000L)
            FridayCrashReporter.trace(this, "SpeechService.startListening returned true; audio watchdog armed")
        }
    }

    private fun handleRecognitionResult(hypothesis: String?, source: String) {
        val phrase = FridayVoskEngine.transcript(hypothesis.orEmpty())
            .lowercase(Locale.ROOT).trim()
        if (phrase.isBlank()) return
        val now = android.os.SystemClock.elapsedRealtime()
        getSharedPreferences("friday_voice", MODE_PRIVATE).edit()
            .putString("last_voice_final", phrase.take(160))
            .putLong("last_voice_result_at", System.currentTimeMillis())
            .apply()
        FridayCrashReporter.trace(this, "Vosk $source transcript: ${phrase.take(160)}")
        handle(phrase)
    }

    private fun handle(phrase: String) {
        if (phrase.isBlank()) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (phrase == lastHandledPhrase && now - lastHandledAt < 1_800L) return
        lastHandledPhrase = phrase
        lastHandledAt = now
        if (commandMode) {
            val sessionValid = android.os.SystemClock.elapsedRealtime() <= commandExpiresAt
            commandMode = false
            commandExpiresAt = 0L
            mainHandler.removeCallbacks(commandSessionExpiry)
            if (sessionValid) {
                dispatchRecognizedCommand(phrase)
                return
            }
            FridayCrashReporter.trace(this, "Expired wake command ignored; returning to wake-word detection")
            // Do not discard a fresh wake word that arrives in the same transcript.
        }
        // Hindi ASR may return the English name phonetically, with or without a space.
        val wakeWords = listOf(
            "friday", "fri day", "फ्राइडे", "फ्रायडे", "फ्राईडे",
            "फ्राइ डे", "फ्राय डे", "फ्राई डे", "فرائیڈے", "فریڈے", "فرائی دے"
        )
        val wakeWord = wakeWords.firstOrNull { phrase.contains(it) } ?: return
        FridayFloatingWindow.show(this, "FRIDAY • Ji boss, boliye")
        val command = phrase.substringAfter(wakeWord).trim().trimStart(',', '.', ' ')
        if (command.isNotBlank()) {
            dispatchRecognizedCommand(command)
        } else {
            commandMode = true
            commandExpiresAt = android.os.SystemClock.elapsedRealtime() + 15_000L
            mainHandler.removeCallbacks(commandSessionExpiry)
            mainHandler.postDelayed(commandSessionExpiry, 15_000L)
            FridayCrashReporter.trace(this, "Wake command session opened; expires after 15 seconds of inactivity")
            say(when (languageIndex) {
                1 -> "जी, बोलिए।"
                2 -> "جی، بولیے۔"
                3 -> "Yes, I'm listening."
                else -> "Ji boss, boliye."
            })
        }
    }

    private fun runCommand(phrase: String) {
        when {
            listOf(
                "what can you do", "what can you do for me", "what are your features",
                "your capabilities", "tum kya kar sakti ho", "tum kya kar sakte ho",
                "tum kya kya kar sakti ho", "tum kya kya kar sakte ho", "kya kya kar sakti ho",
                "aap kya kar sakti hain", "तुम क्या कर सकती हो", "तुम क्या कर सकते हो",
                "आप क्या कर सकती हैं", "آپ کیا کر سکتی ہو", "تم کیا کیا کر سکتی ہو",
                "آپ کیا کر سکتی ہیں"
            ).any { phrase.contains(it) } -> say(capabilitiesReply())
            listOf(
                "use latest video", "latest video", "latest gallery video", "find latest video", "select latest video",
                "open latest video", "newest video", "gallery ka latest video",
                "नया वीडियो चुनो", "सबसे नया वीडियो", "تازہ ترین ویڈیو", "گیلری کی نئی ویڈیو"
            ).any { phrase.contains(it) } -> openFridaySection("latest_video", "Boss, gallery ka latest video select karne ke liye FRIDAY khol rahi hoon.")
            listOf(
                "open video studio", "video studio", "video editor", "open video editor",
                "ai video generator", "वीडियो स्टूडियो", "वीडियो एडिटर", "ویڈیو اسٹوڈیو", "ویڈیو جنریٹر"
            ).any { phrase.contains(it) } -> openFridaySection("video", "Boss, FRIDAY Video Studio khol rahi hoon.")
            listOf(
                "creator autopilot", "open creator", "start automation", "video automation",
                "create video automatically", "make a video automatically", "video banao",
                "video bana do", "ऑटोमेशन शुरू", "वीडियो बनाओ", "creator automation"
            ).any { phrase.contains(it) } -> openFridaySection("creator", "Boss, Creator Autopilot khol rahi hoon.")
            listOf(
                "open agent network", "agent network", "error monitor", "system diagnostics",
                "agents", "एजेंट नेटवर्क", "एरर मॉनिटर", "سسٹم ڈائگناسٹکس"
            ).any { phrase.contains(it) } -> openFridaySection("agents", "Boss, FRIDAY Agent Network aur Error Monitor khol rahi hoon.")
            // Standard Android apps cannot dismiss other apps or synthesize system Back/Recents.
            listOf(
                "close chatgpt", "close chat gpt", "close whatsapp", "close youtube", "close chrome",
                "close instagram", "close facebook", "close maps", "close gmail", "close telegram",
                "close camera", "close contacts", "close phone", "close settings", "close play store",
                "close all apps", "close every app", "close all applications",
                "whatsapp band karo", "youtube band karo", "chrome band karo", "instagram band karo",
                "facebook band karo", "maps band karo", "gmail band karo", "telegram band karo",
                "camera band karo", "chatgpt band karo", "सभी ऐप बंद", "सब ऐप बंद करो",
                "व्हाट्सएप बंद", "यूट्यूब बंद", "क्रोम बंद", "इंस्टाग्राम बंद",
                "फेसबुक बंद", "मैप्स बंद", "जीमेल बंद", "टेलीग्राम बंद", "कैमरा बंद",
                "चैट जीपीटी बंद"
            ).any { phrase.contains(it) } ->
                say("Android security normal apps ko force-stop ya sab apps ko ek saath close karne nahi deti. Recent Apps screen kholo aur wahan se apps close karo.")
            listOf("home screen", "go home", "press home", "होम स्क्रीन", "ہوم اسکرین").any { phrase.contains(it) } ->
                openHomeScreen()
            listOf("go back", "press back", "back button", "वापस जाओ", "پیچھے جاؤ",
                "open recents", "recent apps", "show recent apps", "रीसेंट ऐप्स", "حالیہ ایپس").any { phrase.contains(it) } ->
                say("Back aur Recents ko doosri apps ke upar control karna Android normal apps ko allow nahi karta. Phone ke system buttons use karo.")
            extractWhatsAppContactName(phrase) != null ->
                openWhatsAppChatForContact(extractWhatsAppContactName(phrase)!!)
            listOf("play store", "google play", "open play store", "प्ले स्टोर").any { phrase.contains(it) } -> openApp("com.android.vending", "Opening Play Store.")
            listOf("calculator", "calculate app", "कैलकुलेटर").any { phrase.contains(it) } -> openIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALCULATOR), "Opening calculator.")
            listOf("clock", "alarm app", "घड़ी", "अलार्म").any { phrase.contains(it) } -> openIntent(Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS), "Opening clock and alarms.")
            listOf("calendar", "कैलेंडर").any { phrase.contains(it) } -> openIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR), "Opening calendar.")
            listOf("chatgpt", "chat gpt", "chat gee pee tee", "चैटजीपीटी", "चैट जीपीटी").any { phrase.contains(it) } ->
                openApp("com.openai.chatgpt", "Opening ChatGPT.")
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
            listOf(
                "open contacts", "open contact", "contacts app", "contact app", "phonebook",
                "address book", "contacts kholo", "contact kholo", "contact khol do",
                "कॉन्टैक्ट", "संपर्क", "फोनबुक", "رابطے"
            ).any { phrase.contains(it) } -> openContacts()
            listOf("instagram", "reel", "रील", "انسٹاگرام").any { phrase.contains(it) } ->
                openApp("com.instagram.android", "Opening Instagram.")
            listOf("facebook", "फेसबुक", "فیس بک").any { phrase.contains(it) } ->
                openFacebook()
            listOf("youtube", "यूट्यूब", "یوٹیوب").any { phrase.contains(it) } ->
                openApp("com.google.android.youtube", "Opening YouTube.")
            listOf("camera", "कैमरा", "کیمرا").any { phrase.contains(it) } ->
                openIntent(Intent("android.media.action.IMAGE_CAPTURE"), "Opening camera.")
            listOf("settings", "setting", "सेटिंग", "ترتیبات").any { phrase.contains(it) } ->
                openIntent(Intent(android.provider.Settings.ACTION_SETTINGS), "Opening settings.")
            listOf("wifi settings", "wi-fi settings", "internet settings", "वाईफाई सेटिंग", "وائی فائی سیٹنگ").any { phrase.contains(it) } || phrase.contains("wifi on") || phrase.contains("wifi off") || phrase.contains("wi-fi on") || phrase.contains("wi-fi off") -> openWifiPanel()
            listOf("bluetooth settings", "bluetooth on", "bluetooth off", "ब्लूटूथ", "بلوٹوتھ").any { phrase.contains(it) } -> openBluetoothPanel()
            listOf("open downloads", "downloads", "download folder", "डाउनलोड", "ڈاؤن لوڈ").any { phrase.contains(it) } -> openDownloads()
            Regex("""(?:set )?(?:screen )?brightness\s+(?:to\s+)?(\d{1,3})(?:\s*percent)?""").containsMatchIn(phrase) -> {
                val level = Regex("""(?:set )?(?:screen )?brightness\s+(?:to\s+)?(\d{1,3})""").find(phrase)!!.groupValues[1].toInt().coerceIn(1, 100)
                setScreenBrightness(level)
            }
            listOf("brightness up", "increase brightness", "screen bright", "रोशनी बढ़ाओ", "برائٹنس بڑھاؤ").any { phrase.contains(it) } -> adjustScreenBrightness(25)
            listOf("brightness down", "decrease brightness", "dim screen", "रोशनी कम", "برائٹنس کم").any { phrase.contains(it) } -> adjustScreenBrightness(-25)
            Regex("""(?:call|dial|phone|कॉल|फोन)\s+([+0-9][0-9 -]{5,})""").find(phrase) != null -> {
                val number = Regex("""(?:call|dial|phone|कॉल|फोन)\s+([+0-9][0-9 -]{5,})""")
                    .find(phrase)!!.groupValues[1].replace(" ", "").replace("-", "")
                openIntent(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")), "Dialer opened. Review the number and tap call yourself.")
            }
            listOf("hang up", "end call", "cut call", "disconnect call", "call cut", "call kaat do", "call kat do", "call kaat", "call kat", "phone kaat do", "phone kat do", "कॉल काट दो", "कॉल काट", "फोन काट दो", "کال کاٹ دو").any { phrase.contains(it) } ->
                say("Boss, Android security normal apps ko active phone call disconnect karne nahi deti. Call screen par red End Call button tap karo.")
            extractCallContactName(phrase) != null ->
                requestCallByContactName(extractCallContactName(phrase)!!)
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
            listOf("stop listening", "stop friday", "सुनना बंद", "بند کرو").any { phrase.contains(it) } -> {
                say("FRIDAY listening stopped.")
                android.os.Handler(mainLooper).postDelayed({ stopSelf() }, 1_800L)
            }
            else -> {
                if (FridayAiSession.isReady()) {
                    // Do not announce a generic "checking" phrase for every request.
                    // Let the AI answer directly; spoken progress is reserved for real diagnostics.
                    setAvatarActivityState("thinking")
                    FridayAiSession.ask(phrase) { answer ->
                        android.os.Handler(mainLooper).post { setAvatarActivityState("speaking"); say(answer) }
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

    private fun handlePendingCallConfirmation(command: String) {
        val contact = pendingCallContact ?: return
        if (android.os.SystemClock.elapsedRealtime() > pendingCallExpiresAt) {
            pendingCallContact = null
            say("Call confirmation expire ho gaya. Naam dobara bolo.")
            return
        }
        val phrase = command.lowercase(Locale.ROOT)
        val confirm = listOf("confirm call", "yes", "haan", "ha", "call karo", "करो", "ہاں").any { phrase.contains(it) }
        val decline = listOf("cancel call", "no", "nahi", "mat karo", "रद्द", "نہیں").any { phrase.contains(it) }
        pendingCallContact = null
        if (confirm) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
                say("Boss, direct calling permission enable karo.")
                return
            }
            openIntent(Intent(Intent.ACTION_CALL, Uri.parse("tel:" + contact.number)), "OK boss, calling " + contact.name + ".")
        } else if (decline) {
            say("Theek hai boss, call cancel kar di.")
        } else {
            runCommand(command)
        }
    }

    private fun dispatchRecognizedCommand(command: String) {
        if (pendingCallChoices.isNotEmpty()) {
            handlePendingCallChoice(command)
            return
        }
        if (pendingCallContact != null) {
            handlePendingCallConfirmation(command)
            return
        }
        runCommand(command)
    }

    private fun handlePendingCallChoice(phrase: String) {
        if (android.os.SystemClock.elapsedRealtime() > pendingCallExpiresAt) {
            pendingCallChoices = emptyList()
            say("Contact selection expire ho gaya. Naam dobara bolo.")
            return
        }
        val command = phrase.lowercase(Locale.ROOT).trim()
        val firstChoice = listOf("first", "1st", "one", "number one", "pehla", "pehli", "पहला", "पहली", "एक", "پہلا").any { command.contains(it) }
        val secondChoice = listOf("second", "2nd", "two", "number two", "doosra", "दूसरा", "दूसरी", "دو").any { command.contains(it) }
        val index = when {
            firstChoice -> 0
            secondChoice -> 1
            command.matches(Regex("[1-6]")) -> command.toInt() - 1
            else -> -1
        }
        if (index !in pendingCallChoices.indices) {
            say("Boss, first ya second bolo, ya contact ka poora naam bolo.")
            return
        }
        val selected = pendingCallChoices[index]
        pendingCallChoices = emptyList()
        pendingCallContact = selected
        pendingCallExpiresAt = android.os.SystemClock.elapsedRealtime() + 25_000L
        say("Boss, ${selected.name} ko call karna hai? Friday confirm call ya Friday cancel call bolo.")
    }

    private fun normalizeContactName(value: String): String =
        value.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    private fun extractCallContactName(phrase: String): String? {
        val text = phrase.trim()
        val match = Regex("""^(?:please\s+)?(?:call|phone|dial|ring|कॉल|फोन)\s+(?:to\s+)?(.+)$""", RegexOption.IGNORE_CASE)
            .find(text)
        val nameFirst = Regex("""^(.+?)\s+(?:ko\s+)?(?:call|phone|dial|ring)(?:\s+(?:karo|kar do|lagao))?$""", RegexOption.IGNORE_CASE)
            .find(text)
        var name = (match?.groupValues?.get(1) ?: nameFirst?.groupValues?.get(1) ?: return null).trim()
        listOf(" kar do", " karo", " lagao", " please", " now", " ko").forEach { suffix ->
            if (name.endsWith(suffix, ignoreCase = true)) name = name.dropLast(suffix.length).trim()
        }
        if (name.isBlank() || name.matches(Regex("""[+0-9][0-9 +()\-]{5,}"""))) return null
        return name
    }

    private fun extractWhatsAppContactName(phrase: String): String? {
        val text = phrase.trim()
        var name = when {
            text.startsWith("whatsapp message to ") -> text.removePrefix("whatsapp message to ")
            text.startsWith("message on whatsapp to ") -> text.removePrefix("message on whatsapp to ")
            text.startsWith("whatsapp chat with ") -> text.removePrefix("whatsapp chat with ")
            text.startsWith("whatsapp to ") -> text.removePrefix("whatsapp to ")
            text.startsWith("whatsapp ") -> text.removePrefix("whatsapp ")
            else -> return null
        }.trim()
        listOf(" kar do", " karo", " bhejo", " message", " msg", " chat", " ko").forEach { suffix ->
            if (name.endsWith(suffix, ignoreCase = true)) name = name.dropLast(suffix.length).trim()
        }
        if (name.isBlank() || name in setOf("open", "kholo", "khol do", "app")) return null
        return name
    }

    private fun findVoiceContacts(query: String): List<VoiceContact> {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            say("Contacts permission abhi nahi mili. FRIDAY app kholo aur Enable contact and calling voice control dabao.")
            return emptyList()
        }
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val all = mutableListOf<VoiceContact>()
        runCatching {
            contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE NOCASE ASC"
            )?.use { cursor ->
                val nameIndex = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numberIndex = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val contactName = cursor.getString(nameIndex)?.trim().orEmpty()
                    val number = cursor.getString(numberIndex)?.trim().orEmpty()
                    if (contactName.isNotBlank() && number.isNotBlank()) all.add(VoiceContact(contactName, number))
                }
            }
        }.onFailure { error ->
            FridaySystemMonitor.recordError("Contact lookup", error.message ?: "Contacts provider query failed.")
        }
        val normalized = normalizeContactName(query)
        if (normalized.isBlank()) return emptyList()
        val exact = all.filter { normalizeContactName(it.name) == normalized }
        val candidates = if (exact.isNotEmpty()) exact else all.filter {
            val contactName = normalizeContactName(it.name)
            contactName.contains(normalized) || normalized.contains(contactName)
        }
        return candidates.distinctBy { it.name + "|" + it.number.filter(Char::isDigit) }.take(6)
    }

    private fun requestCallByContactName(name: String) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            say("Boss, contacts permission enable karo.")
            return
        }
        val matches = findVoiceContacts(name)
        val contact = matches.firstOrNull()
        if (contact == null) {
            say("Boss, $name naam ka contact nahi mila.")
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            say("Boss, direct calling permission enable karo.")
            return
        }
        // The caller already explicitly asked to call this named contact.
        // Use the first exact/closest contact match; no spoken number or confirmation step.
        openIntent(
            Intent(Intent.ACTION_CALL, Uri.parse("tel:${contact.number}")),
            "OK boss."
        )
    }

    private fun openWhatsAppChatForContact(name: String) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            say("WhatsApp par saved contact dhoondhne ke liye FRIDAY app mein contacts permission enable karo.")
            return
        }
        val matches = findVoiceContacts(name)
        when {
            matches.isEmpty() -> say("$name naam ka saved contact nahi mila.")
            matches.size > 1 -> say("$name ke multiple contacts mile. Poora saved name bolo.")
            else -> {
                var digits = matches.first().number.filter(Char::isDigit)
                if (digits.length == 10) digits = "91$digits"
                else if (digits.length == 11 && digits.startsWith("0")) digits = digits.drop(1)
                if (digits.length !in 11..15) {
                    say("Is contact ka WhatsApp number format samajh nahi aaya.")
                    return
                }
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$digits"))
                if (packageManager.getLaunchIntentForPackage("com.whatsapp") != null) intent.setPackage("com.whatsapp")
                openIntent(intent, "WhatsApp chat ${matches.first().name} ke liye khol rahi hoon.")
            }
        }
    }

    private fun openHomeScreen() {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        openIntent(home, "Home screen khol rahi hoon.")
    }

    private fun capabilitiesReply(): String = when (languageIndex) {
        1 -> "मैं FRIDAY हूँ, Boss। मैं WhatsApp, Instagram, Facebook, YouTube, Maps, Gmail और Telegram खोल सकती हूँ। Contacts permission मिलने पर saved contact के नाम से WhatsApp chat खोल सकती हूँ और call के लिए contact खोज सकती हूँ। Call करने से पहले नाम और नंबर के आखिरी चार अंक बताकर confirmation लूँगी। Home screen, brightness, volume और flashlight भी control कर सकती हूँ। Android security के कारण दूसरी apps को force-close या उनके ऊपर system Back/Recents control नहीं कर सकती। AI Brain और Video Studio के लिए configured backend/provider चाहिए।"
        2 -> "میں FRIDAY ہوں، Boss۔ میں WhatsApp، Instagram، Facebook، YouTube، Maps، Gmail اور Telegram کھول سکتی ہوں۔ Contacts permission کے بعد saved contact کے نام سے WhatsApp chat کھول سکتی ہوں اور call کے لیے contact تلاش کر سکتی ہوں۔ Call سے پہلے نام اور نمبر کے آخری چار ہندسے بتا کر confirmation لوں گی۔ Home screen، brightness، volume اور flashlight بھی control کر سکتی ہوں۔ Android security کی وجہ سے دوسری apps کو force-close یا ان کے اوپر system Back/Recents control نہیں کر سکتی۔ AI Brain اور Video Studio کے لیے configured backend/provider چاہیے۔"
        3 -> "I can open WhatsApp, Instagram, Facebook, YouTube, Maps, Gmail and Telegram. With Contacts permission, I can find a saved contact by name, open their WhatsApp chat, and place a call after speaking the contact name and getting your confirmation. I can open the Home screen and control brightness, volume and flashlight where Android permissions allow. Android does not let a normal app force-close other apps or control system Back/Recents. AI Brain and video generation require a configured backend and providers."
        else -> "Main WhatsApp, Instagram, Facebook, YouTube, Maps, Gmail aur Telegram khol sakti hoon. Contacts aur calling permission ke baad saved contact ke naam se direct call kar sakti hoon. Active phone call end karne ke liye call screen ka red End Call button tap karna hoga. Home screen, brightness, volume aur flashlight control kar sakti hoon. Android security ke karan doosri apps force-close ya system Back/Recents control nahi kar sakti. AI Brain aur video generation ke liye configured backend aur providers chahiye."
    }

    private fun openWifiPanel() {
        val panel = if (Build.VERSION.SDK_INT >= 29) Intent(android.provider.Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
            else Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)
        openIntent(panel, "Opening Android internet controls. Confirm Wi-Fi changes on your phone.")
    }

    private fun openBluetoothPanel() {
        val panel = if (Build.VERSION.SDK_INT >= 29) Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)
            else Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)
        openIntent(panel, "Opening Android Bluetooth controls. Confirm changes on your phone.")
    }

    private fun openFridaySection(section: String, reply: String) {
        val intent = Intent(this, MainActivity::class.java).apply {
            putExtra("friday_open_section", section)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        openIntent(intent, reply)
    }

    private fun openDownloads() {
        openIntent(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS), "Opening Downloads.")
    }

    private fun setScreenBrightness(percent: Int) {
        if (Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.System.canWrite(this)) {
            say("Brightness permission needed. Opening FRIDAY modify-system-settings permission.")
            val intent = Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(intent) }
            return
        }
        val value = (percent.coerceIn(1, 100) * 255 / 100).coerceIn(1, 255)
        val changed = runCatching { android.provider.Settings.System.putInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, value) }.getOrDefault(false)
        say(if (changed) "Screen brightness set to $percent percent." else "Android did not allow the brightness change.")
    }

    private fun adjustScreenBrightness(delta: Int) {
        if (Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.System.canWrite(this)) {
            setScreenBrightness(if (delta > 0) 75 else 35)
            return
        }
        val current = runCatching { android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) }.getOrDefault(128)
        val next = (current + delta).coerceIn(1, 255)
        val changed = runCatching { android.provider.Settings.System.putInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, next) }.getOrDefault(false)
        say(if (changed) "Brightness adjusted." else "Brightness change was blocked by Android.")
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

    private fun openContacts() {
        val contactsIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CONTACTS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val fallbackIntent = Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val resolved = runCatching { packageManager.resolveActivity(contactsIntent, 0) }.getOrNull()
        openIntent(
            if (resolved != null) contactsIntent else fallbackIntent,
            "Opening your phone contacts."
        )
    }

    private fun openFacebook() {
        val facebookIntent = packageManager.getLaunchIntentForPackage("com.facebook.katana")
            ?: packageManager.getLaunchIntentForPackage("com.facebook.lite")
        if (facebookIntent == null) say("Facebook app installed nahi hai.")
        else openIntent(facebookIntent, "Opening Facebook.")
    }

    private fun openApp(pkg: String, reply: String) {
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) say("App not installed.") else openIntent(intent, reply)
    }

    private fun openIntent(intent: Intent, reply: String) {
        say(reply)
        val launchIntent = intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                val pending = android.app.PendingIntent.getActivity(
                    this, 7301, launchIntent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
                )
                val options = android.app.ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(
                        android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                pending.send(this, 0, null, null, null, null, options.toBundle())
            } else {
                startActivity(launchIntent)
            }
        }.onFailure { error ->
            FridaySystemMonitor.recordError("Open app command", error.message ?: "Android blocked the requested app launch.")
            say("Android ne background se app kholne ki permission nahi di. FRIDAY ko screen par lao aur command dobara bolo.")
        }
    }

    private fun setAvatarActivityState(state: String) {
        getSharedPreferences("friday_voice", MODE_PRIVATE).edit()
            .putBoolean("avatar_listening", state == "listening")
            .putBoolean("avatar_thinking", state == "thinking")
            .putBoolean("avatar_success", state == "success")
            .apply()
    }

    private fun setAvatarSpeechState(speaking: Boolean, openness: Float) {
        getSharedPreferences("friday_voice", MODE_PRIVATE).edit()
            .putBoolean("avatar_speaking", speaking)
            .putFloat("avatar_mouth_open", openness.coerceIn(0f, 1f))
            .apply()
    }

    private fun say(value: String) {
        if (value.isBlank() || destroyed) return
        if (!ready || tts == null) {
            // Keep only the newest short response while Android initializes TTS.
            pendingSpeechText = value.take(500)
            FridayCrashReporter.trace(this, "Queued speech until Android TTS is ready")
            return
        }
        if (listening) {
            // Pause audio processing while FRIDAY speaks; the microphone thread
            // remains allocated, so the watchdog is suspended until resume.
            pausedForTts = true
            speech?.setPause(true)
        } else if (!restarting) {
            restarting = true
        }
        activeSpeechText = value
        setAvatarActivityState("speaking")
        setAvatarSpeechState(true, 0.38f)
        tts?.setPitch(1.12f)
        tts?.setSpeechRate(0.92f)
        tts?.speak(value, TextToSpeech.QUEUE_FLUSH, null, "friday_reply")
        mainHandler.postDelayed({ resumeAfterSpeech() }, 250L)
    }

    private fun resumeAfterSpeech() {
        if (destroyed) return
        if (tts?.isSpeaking == true) {
            mainHandler.postDelayed({ resumeAfterSpeech() }, 250L)
            return
        }
        if (listening) {
            pausedForTts = false
            lastRecognitionCallbackAt = android.os.SystemClock.elapsedRealtime()
            speech?.setPause(false)
            restarting = false
            mainHandler.removeCallbacks(audioWatchdog)
            mainHandler.postDelayed(audioWatchdog, 4_000L)
            setAvatarActivityState("listening")
            return
        }
        pausedForTts = false
        speech?.setPause(false)
        restarting = false
        if (speech != null) listen()
    }

    private fun restart(cause: Throwable? = null) {
        if (restarting || destroyed) return
        restarting = true
        listening = false
        pausedForTts = false
        recognitionStartedAt = 0L
        lastRecognitionCallbackAt = 0L
        mainHandler.removeCallbacks(audioWatchdog)
        setAvatarActivityState("idle")
        val oldSpeech = speech
        val oldRecognizer = voskRecognizer
        val retryDelayMs = longArrayOf(1200L, 2500L, 5000L, 10000L)[retryAttempt.coerceAtMost(3)]
        retryAttempt = (retryAttempt + 1).coerceAtMost(3)
        FridayCrashReporter.trace(this, "Scheduling Vosk recorder recovery in ${retryDelayMs}ms", cause)

        recoveryExecutor.execute {
            // cancel() interrupts and joins the old recorder thread. shutdown()
            // releases its AudioRecord; a fresh recognizer/recorder is then built.
            runCatching { oldSpeech?.cancel() }
                .onFailure { FridayCrashReporter.trace(this, "Vosk cancel failed", it) }
            runCatching { oldSpeech?.shutdown() }
                .onFailure { FridayCrashReporter.trace(this, "Vosk AudioRecord release failed", it) }
            runCatching { oldRecognizer?.close() }
                .onFailure { FridayCrashReporter.trace(this, "Vosk recognizer release failed", it) }

            mainHandler.postDelayed({
                if (destroyed) return@postDelayed
                speech = null
                voskRecognizer = null
                val rebuilt = runCatching { createSpeechService() }
                if (rebuilt.isFailure) {
                    val error = rebuilt.exceptionOrNull()
                    FridayCrashReporter.trace(this, "Vosk recorder reinitialization failed", error)
                    FridaySystemMonitor.recordError(
                        "Vosk microphone initialization",
                        error?.let { "${it.javaClass.simpleName}: ${it.message}" } ?: "Unknown AudioRecord initialization failure."
                    )
                    restarting = false
                    return@postDelayed
                }
                restarting = false
                listen()
            }, retryDelayMs)
        }
    }

    override fun onDestroy() {
        destroyed = true
        mainHandler.removeCallbacksAndMessages(null)
        commandMode = false
        commandExpiresAt = 0L
        recoveryExecutor.shutdownNow()
        pausedForTts = false
        FridayCrashReporter.trace(this, "WakeWordService.onDestroy")
        setAvatarSpeechState(false, 0f)
        setAvatarActivityState("idle")
        listening = false
        runCatching { speech?.cancel() }
            .onFailure { FridayCrashReporter.trace(this, "Vosk cancel during destroy failed", it) }
        runCatching { speech?.shutdown() }
            .onFailure { FridayCrashReporter.trace(this, "Vosk AudioRecord release during destroy failed", it) }
        speech = null
        runCatching { voskRecognizer?.close() }
            .onFailure { FridayCrashReporter.trace(this, "Vosk recognizer close during destroy failed", it) }
        voskRecognizer = null
        voskModel = null
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val ACTION_STOP_LISTENING = "com.friday.videostudio.action.STOP_LISTENING"
    }
}