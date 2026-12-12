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

class WakeWordService : Service(), TextToSpeech.OnInitListener {
    private var speech: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ready = false
    private var commandMode = false
    private var authenticationMode = false
    private var restarting = false
    private var listening = false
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
        FridayAiSession.initialize(applicationContext)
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
            override fun onError(error: Int) { listening = false; restart() }
            override fun onResults(results: android.os.Bundle?) {
                listening = false
                val phrases = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.map { it.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().replace(Regex("\\s+"), " ") }
                    .orEmpty()
                handle(phrases)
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
        runCatching { speech?.startListening(intent) }.onFailure { listening = false; restart() }
    }

    private fun handle(phrases: List<String>) {
        val phrase = phrases.firstOrNull().orEmpty()
        if (phrase.isBlank()) return
        if (authenticationMode) {
            authenticationMode = false
            if (phrases.any { verifyOwnerPhrase(it) }) {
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
            listOf("instagram", "insta", "انستا", "انسٹاگرام").any { phrase.contains(it) } &&
                listOf("profile", "meri profile", "my profile", "प्रोफाइल", "پروفائل").any { phrase.contains(it) } ->
                openInstagramProfile()
            listOf("instagram", "reel", "रील", "انسٹاگرام").any { phrase.contains(it) } ->
                openApp("com.instagram.android", "Opening Instagram.")
            listOf("upload latest video", "latest video upload", "upload latest", "video upload karo", "वीडियो अपलोड करो", "लेटेस्ट वीडियो अपलोड", "تازہ ویڈیو اپلوڈ").any { phrase.contains(it) } -> {
                say("Latest Gallery video check karke private YouTube upload preview khol raha hoon.")
                startActivity(Intent(this, MainActivity::class.java).apply {
                    action = FridayYoutubeController.ACTION_UPLOAD_LATEST
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                })
            }
            listOf("connect youtube", "youtube connect", "youtube jodo", "youtube ko connect", "यूट्यूब जोड़ो", "یوٹیوب جوڑو").any { phrase.contains(it) } ->
                FridayYoutubeController.connect(this) { message -> say(message) }
            listOf("youtube analytics", "channel analytics", "youtube ke views", "channel ke views", "यूट्यूब एनालिटिक्स", "چینل اینالیٹکس").any { phrase.contains(it) } ->
                FridayYoutubeController.analytics(this) { message -> say(message) }
            listOf("channel status", "youtube channel", "mera channel check", "my channel status", "चैनल चेक", "چینل چیک").any { phrase.contains(it) } ->
                FridayYoutubeController.checkChannel(this) { message -> say(message) }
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

    /** Opens Instagram and best-effort taps the visible Profile tab only after the owner asks. */
    private fun openInstagramProfile() {
        val intent = packageManager.getLaunchIntentForPackage("com.instagram.android")
        if (intent == null) {
            say("Instagram install nahi hai.")
            return
        }
        runCatching {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            say("Instagram khol raha hoon. Profile tab kholne ki koshish karta hoon.")
            android.os.Handler(mainLooper).postDelayed({
                val service = FridayAccessibilityService.instance
                val tapped = service?.clickVisibleLabel("Profile") == true ||
                    service?.clickVisibleLabel("Profile tab") == true
                if (tapped) {
                    android.os.Handler(mainLooper).postDelayed({
                        val current = FridayAccessibilityService.instance
                        if (current != null) say(current.readVisibleText())
                        else say("Profile khul gaya.")
                    }, 1200)
                } else {
                    say("Instagram khul gaya. Profile tab nahi mila; screen par Profile bolo ya khud tap karo.")
                }
            }, 1800)
        }.onFailure { say("Instagram open nahi ho paya.") }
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
        listening = false
        speech?.destroy()
        speech = null
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}