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

class WakeWordService : Service(), TextToSpeech.OnInitListener {
    private var speech: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ready = false
    private var commandMode = false
    private var restarting = false
    private var listening = false
    private var languageTag = "hi-IN"
    private var consecutiveSpeechErrors = 0
    private var commandExpiresAt = 0L
    private var activeSpeechText: String = ""
    private data class VoiceContact(val name: String, val number: String)
    private var pendingCallContact: VoiceContact? = null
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
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_LISTENING) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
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
            FridaySystemMonitor.recordError("Voice service foreground start", error.message ?: "Android denied microphone foreground service.")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            FridaySystemMonitor.recordError("Voice service", "Android speech recognition is unavailable on this device.")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        return try {
            if (speech == null) createRecognizer()
            listen()
            START_STICKY
        } catch (error: Exception) {
            FridaySystemMonitor.recordError("Voice service startup", error.message ?: "Speech recognizer could not start.")
            stopSelf(startId)
            START_NOT_STICKY
        }
    }

    private fun createRecognizer() {
        speech = SpeechRecognizer.createSpeechRecognizer(this)
        speech?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: android.os.Bundle?) { setAvatarActivityState("listening") }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
            override fun onPartialResults(partialResults: android.os.Bundle?) {}
            override fun onError(error: Int) {
                listening = false
                setAvatarActivityState("idle")
                if (restarting) return
                if (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                    error == SpeechRecognizer.ERROR_NO_MATCH) {
                    // Silence and an unmatched phrase are normal during wake-word listening.
                    consecutiveSpeechErrors = 0
                } else {
                    consecutiveSpeechErrors = (consecutiveSpeechErrors + 1).coerceAtMost(4)
                    FridaySystemMonitor.recordError("Speech recognition", "Recognition error code $error")
                }
                restart()
            }
            override fun onResults(results: android.os.Bundle?) {
                listening = false
                setAvatarActivityState("idle")
                consecutiveSpeechErrors = 0
                val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.lowercase(Locale.ROOT)?.trim().orEmpty()
                handle(phrase)
                restart()
            }
        })
    }

    private fun listen() {
        if (restarting || listening || speech == null) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }
        listening = true
        setAvatarActivityState("listening")
        runCatching { speech?.startListening(intent) }.onFailure { listening = false; restart() }
    }

    private fun handle(phrase: String) {
        if (phrase.isBlank()) return
        if (commandMode) {
            commandMode = false
            if (android.os.SystemClock.elapsedRealtime() > commandExpiresAt) {
                say("Command window expired. Say Friday again.")
                return
            }
            dispatchRecognizedCommand(phrase)
            return
        }
        val wakeWords = listOf("friday", "फ्राइडे", "فرائیڈے", "فریڈے")
        val wakeWord = wakeWords.firstOrNull { phrase.contains(it) } ?: return
        val command = phrase.substringAfter(wakeWord).trim().trimStart(',', '.', ' ')
        if (command.isNotBlank()) {
            dispatchRecognizedCommand(command)
        } else {
            commandMode = true
            commandExpiresAt = android.os.SystemClock.elapsedRealtime() + 15_000L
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
                "open agent network", "agent network", "error monitor", "system diagnostics",
                "agents", "एजेंट नेटवर्क", "एरर मॉनिटर", "سسٹم ڈائگناسٹکس"
            ).any { phrase.contains(it) } -> openFridaySection("agents", "Boss, FRIDAY Agent Network aur Error Monitor khol rahi hoon.")
            // Standard Android apps cannot dismiss other apps or synthesize system Back/Recents.
            listOf("close whatsapp", "close youtube", "close chrome", "close instagram", "close facebook",
                "close maps", "close gmail", "close telegram", "close camera", "whatsapp band", "youtube band",
                "instagram band", "facebook band", "camera band", "व्हाट्सएप बंद", "इंस्टाग्राम बंद").any { phrase.contains(it) } ->
                say("Android security doosri apps ko force-close karne nahi deti. App switcher se manually close karo.")
            listOf("home screen", "go home", "press home", "होम स्क्रीन", "ہوم اسکرین").any { phrase.contains(it) } ->
                openHomeScreen()
            listOf("go back", "press back", "back button", "वापस जाओ", "پیچھے جاؤ",
                "open recents", "recent apps", "show recent apps", "रीसेंट ऐप्स", "حالیہ ایپس").any { phrase.contains(it) } ->
                say("Back aur Recents ko doosri apps ke upar control karna Android normal apps ko allow nahi karta. Phone ke system buttons use karo.")
            extractWhatsAppContactName(phrase) != null ->
                openWhatsAppChatForContact(extractWhatsAppContactName(phrase)!!)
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
            listOf("facebook", "फेसबुक", "فیس بک").any { phrase.contains(it) } ->
                openApp("com.facebook.katana", "Opening Facebook.")
            listOf("youtube", "यूट्यूब", "یوٹیوب").any { phrase.contains(it) } ->
                openApp("com.google.android.youtube", "Opening YouTube.")
            listOf("camera", "कैमरा", "کیمرا").any { phrase.contains(it) } ->
                openIntent(Intent("android.media.action.IMAGE_CAPTURE"), "Opening camera.")
            listOf("settings", "setting", "सेटिंग", "ترتیبات").any { phrase.contains(it) } ->
                openIntent(Intent(android.provider.Settings.ACTION_SETTINGS), "Opening settings.")
            listOf("wifi settings", "wi-fi settings", "internet settings", "वाईफाई सेटिंग", "وائی فائی سیٹنگ").any { phrase.contains(it) } || phrase.contains("wifi on") || phrase.contains("wifi off") || phrase.contains("wi-fi on") || phrase.contains("wi-fi off") -> openWifiPanel()
            listOf("bluetooth settings", "bluetooth on", "bluetooth off", "ब्लूटूथ", "بلوٹوتھ").any { phrase.contains(it) } -> openBluetoothPanel()
            listOf("open downloads", "downloads", "download folder", "डाउनलोड", "ڈاؤن لوڈ").any { phrase.contains(it) } -> openDownloads()
            listOf("open files", "file manager", "files app", "फाइल मैनेजर", "فائل مینیجر").any { phrase.contains(it) } -> openIntent(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), "Opening file picker. Choose a file yourself.")
            listOf("open gallery", "gallery", "photos", "गैलरी", "گیلری").any { phrase.contains(it) } -> openIntent(Intent(Intent.ACTION_PICK, android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI), "Opening gallery.")
            listOf("open phone", "dialer", "फोन ऐप", "فون").any { phrase.contains(it) } -> openIntent(Intent(Intent.ACTION_DIAL), "Opening phone dialer.")
            listOf("open messages", "sms app", "messages", "मैसेज", "پیغامات").any { phrase.contains(it) } -> openIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING), "Opening messages.")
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
                    setAvatarActivityState("thinking")
                    say("Ek second, main check karti hoon.")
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

    private fun dispatchRecognizedCommand(command: String) {
        if (pendingCallContact != null) {
            handlePendingCallConfirmation(command)
            return
        }
        runCommand(command)
    }

    private fun normalizeContactName(value: String): String =
        value.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    private fun extractCallContactName(phrase: String): String? {
        val match = Regex("""^(?:please\s+)?(?:call|phone|dial|ring|कॉल|फोन)\s+(?:to\s+)?(.+)$""", RegexOption.IGNORE_CASE)
            .find(phrase.trim()) ?: return null
        var name = match.groupValues[1].trim()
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
            text.startsWith("whatsapp ") -> text.removePrefix("whatsapp ")
            else -> return null
        }.trim()
        listOf(" message", " msg", " chat", " ko").forEach { suffix ->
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
            say("Contacts permission chahiye. FRIDAY app mein Phone Shortcuts se contact calling enable karo.")
            return
        }
        val matches = findVoiceContacts(name)
        when {
            matches.isEmpty() -> say("Boss, $name naam ka contact nahi mila. Saved full name ke saath dobara bolo.")
            matches.size > 1 -> say("Boss, $name ke multiple matches mile. Contact ka poora saved name bolo.")
            else -> {
                pendingCallContact = matches.first()
                pendingCallExpiresAt = android.os.SystemClock.elapsedRealtime() + 25_000L
                val contact = matches.first()
                say("Boss, ${contact.name}, number ${contact.number}. Kya call karun? Friday confirm call ya Friday cancel call bolo.")
            }
        }
    }

    private fun handlePendingCallConfirmation(phrase: String) {
        val contact = pendingCallContact ?: return
        if (android.os.SystemClock.elapsedRealtime() > pendingCallExpiresAt) {
            pendingCallContact = null
            say("Call confirmation expire ho gaya. Contact ka naam dobara bolo.")
            return
        }
        val command = phrase.lowercase(Locale.ROOT).trim()
        val cancel = listOf("cancel", "cancel call", "no", "nahi", "nahin", "mat karo", "रद्द", "नहीं")
            .any { command.contains(it) }
        val confirm = listOf("confirm", "confirm call", "yes", "haan", "han", "ha", "call karo", "kar do", "करो", "हाँ")
            .any { command.contains(it) }
        when {
            cancel -> {
                pendingCallContact = null
                say("Theek hai Boss, call cancel kar diya.")
            }
            confirm -> {
                pendingCallContact = null
                val number = contact.number
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
                    openIntent(Intent(Intent.ACTION_CALL, Uri.parse("tel:$number")), "Calling ${contact.name}.")
                } else {
                    openIntent(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")), "Phone permission nahi mili, dialer khol diya hai. Call button tum dabao.")
                }
            }
            else -> say("Boss, please Friday confirm call ya Friday cancel call bolo.")
        }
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
        1 -> "मैं FRIDAY हूँ, Boss। मैं समर्थित apps खोल सकती हूँ और Android permissions मिलने पर Home, Back, Recents, notifications, brightness, volume, flashlight, screenshot और visible screen controls में मदद कर सकती हूँ। AI Brain login और internet के साथ सवालों के जवाब और multi-turn बातचीत कर सकती हूँ। Video Studio में permission मिलने पर latest accessible Gallery video select करके trim, mute, crop और export कर सकती हूँ। Configured AI provider होने पर छोटे video clips generate कर सकती हूँ। Agent Network में research, coding, YouTube और दूसरे specialist profiles उपलब्ध हैं; ये अभी independent autonomous servers नहीं हैं। Direct YouTube auto-upload और पूरा automatic video production अभी connected नहीं है। कुछ कामों के लिए permissions, backend login और provider keys चाहिए।"
        2 -> "میں FRIDAY ہوں، Boss۔ میں supported apps کھول سکتی ہوں اور Android permissions کے ساتھ Home، Back، Recents، notifications، brightness، volume، flashlight، screenshot اور visible screen controls میں مدد کر سکتی ہوں۔ AI Brain login اور internet کے ساتھ سوالات کے جواب اور multi-turn گفتگو کر سکتی ہوں۔ Video Studio میں اجازت ملنے پر Gallery کی latest accessible video select کرکے trim، mute، crop اور export کر سکتی ہوں۔ Configured AI provider ہو تو مختصر video clips generate کر سکتی ہوں۔ Agent Network میں research، coding، YouTube اور دوسرے specialist profiles موجود ہیں؛ یہ ابھی الگ autonomous servers نہیں ہیں۔ Direct YouTube auto-upload اور مکمل automatic video production ابھی connected نہیں۔ کچھ کاموں کے لیے permissions، backend login اور provider keys درکار ہیں۔"
        3 -> "I am FRIDAY, Boss. I can open supported apps and, with Android permissions, help with brightness, volume and flashlight. With AI Brain login and internet, I can answer questions and continue multi-turn conversations. Video Studio can select the latest accessible Gallery video after you grant media permission, then trim, mute, crop and export it. With a configured AI provider, I can generate short clips. Agent Network includes research, coding, YouTube and other specialist profiles; they are not independent autonomous servers yet. Direct YouTube auto-upload and fully automatic video production are not connected. Some features require Android permissions, backend login and provider API keys."
        else -> "Main FRIDAY hoon, Boss. Main WhatsApp, Instagram, Facebook, YouTube, Maps, Gmail aur Telegram khol sakti hoon. Contacts permission dene ke baad saved contact ke naam se WhatsApp chat khol sakti hoon aur call ke liye contact dhoondh sakti hoon. Call se pehle main naam aur number confirm karungi. Home screen khol sakti hoon, brightness, volume aur flashlight control kar sakti hoon. Android security ki wajah se doosri apps ko force-close, system Back ya Recents control nahi kar sakti. AI Brain login aur internet ke saath sawalon ke jawab de sakti hoon. Video Studio mein video trim, mute, crop aur export kar sakti hoon; AI video ke liye configured provider chahiye."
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
        if (!ready || value.isBlank()) return
        if (listening) {
            listening = false
            restarting = true
            speech?.cancel()
        } else if (!restarting) {
            restarting = true
        }
        activeSpeechText = value
        setAvatarActivityState("speaking")
        setAvatarSpeechState(true, 0.38f)
        tts?.setPitch(1.12f)
        tts?.setSpeechRate(0.92f)
        tts?.speak(value, TextToSpeech.QUEUE_FLUSH, null, "friday_reply")
        android.os.Handler(mainLooper).postDelayed({ resumeAfterSpeech() }, 250L)
    }

    private fun resumeAfterSpeech() {
        if (tts?.isSpeaking == true) {
            android.os.Handler(mainLooper).postDelayed({ resumeAfterSpeech() }, 250L)
            return
        }
        restarting = false
        if (speech != null && !listening) listen()
    }

    private fun restart() {
        if (restarting) return
        restarting = true
        val exponent = consecutiveSpeechErrors.coerceIn(0, 4)
        val delayMs = (900L shl exponent).coerceAtMost(15_000L)
        android.os.Handler(mainLooper).postDelayed({ resumeAfterSpeech() }, delayMs)
    }

    override fun onDestroy() {
        setAvatarSpeechState(false, 0f)
        setAvatarActivityState("idle")
        listening = false
        speech?.destroy()
        speech = null
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val ACTION_STOP_LISTENING = "com.friday.videostudio.action.STOP_LISTENING"
    }
}