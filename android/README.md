# FRIDAY AI — Native Android App

FRIDAY is a native Android personal assistant companion. The Android app is the phone-control and local-video-editing surface; the web dashboard is not a substitute for Android permissions or native functionality.

## Implemented in version 0.7.0

### Voice and AI
- Wake phrase listener using Android SpeechRecognizer in a microphone foreground service.
- Hindi, Hinglish (Hindi speech locale), Urdu and English recognition choices.
- Locally stored owner passphrase hash (PBKDF2 with random salt). This is a passphrase check, **not speaker biometric recognition**.
- Authenticated FRIDAY AI Brain chat with server-side model credentials. After signing in once, the in-memory session can answer unrecognized natural-language voice commands.
- Text-to-speech replies use the selected language where the Android TTS engine supports it.

### Supported phone actions
- Launch YouTube, Instagram, WhatsApp, Chrome, Maps, Gmail, Telegram, Contacts and Camera (where installed).
- Home, Back, Recents, Notifications, Quick Settings, Lock Screen, Power Menu and vertical scroll actions through the user-enabled Android Accessibility Service.
- Volume up/down/mute, battery percentage, time, flashlight on/off (after camera permission).
- Phone-number commands open the dialer for review; FRIDAY does **not** place calls automatically.

### Video Studio
- Pick a video from Gallery/document picker and preview it.
- Trim start/end, mute original audio, export at original/720p/480p resolution.
- Keep original ratio or centre-crop to Shorts 9:16, YouTube 16:9 or Square 1:1.
- Export MP4 to Movies/FRIDAY.
- AI video generation through configured Agnes Flash 720P or CogVideoX Flash endpoints; poll task status and save completed MP4 to Movies/FRIDAY.

## Required setup

1. Install the APK and open FRIDAY.
2. Set an owner passphrase in **Voice & Security**.
3. For voice phone controls, tap **Enable FRIDAY device control**, then enable FRIDAY in Android Accessibility settings. Review the requested permission and leave it enabled only if you accept these actions.
4. Grant microphone permission for wake-word listening. Grant camera permission only when using the flashlight command.
5. Open **Ask FRIDAY AI Brain** and enter the HTTPS Render backend URL plus the FRIDAY login. The password is used for login and is not saved by the app. The username and server URL are saved locally for convenience.
6. For AI chat, configure the backend login variables and an LLM provider key on the backend. For AI video, configure either `AGNES_API_KEY` or `ZHIPU_API_KEY`/`BIGMODEL_API_KEY` on the backend. Provider queue, quota, price and availability are controlled by those providers; no paid-model fallback is implemented.

## Important limitations

- Android requires user permission. FRIDAY cannot bypass the lock screen, Android security controls, or OEM restrictions.
- Wake-word service runs only while Android permits the foreground microphone service. Battery optimisation, app force-stop, privacy controls and device firmware can interrupt it. A fully powered-off phone cannot listen.
- The owner passphrase is not a voiceprint. Someone who knows/hears the phrase may repeat it; this is not suitable as biometric identity verification.
- Accessibility is limited to explicit system navigation/scroll actions. FRIDAY does not read screen contents or click arbitrary controls inside other apps.
- Direct YouTube OAuth upload/publishing is **not implemented**. Exported/generated videos are saved locally so the owner can review and upload.
- AI generation currently produces provider clips, not a complete assembled long-form video with automatic narration, captions, soundtrack, thumbnail and YouTube publishing.
- 10 GB input support is not guaranteed; it depends on available storage, codec compatibility, decoder support, thermals and device memory. Keep sufficient free storage before export.
- The CI artifact is a debug APK, not a Play Store-signed release package.

## Build

Open `android/` in Android Studio with JDK 17 and Android SDK 35, or run:

```bash
gradle --no-daemon :app:assembleDebug
```

GitHub Actions builds a debug APK and stores it as the `FRIDAY-Android-debug` workflow artifact for 14 days. A successful CI build verifies compilation; it does not prove external backend/provider availability or real-device behavior.
