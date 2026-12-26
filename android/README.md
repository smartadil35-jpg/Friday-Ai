# FRIDAY AI — Native Android App

FRIDAY is a native Android personal assistant. The Android app provides phone actions and local video editing; the web dashboard does not replace Android permissions or native app capabilities.

## Implemented in version 0.9.33

- Tap-to-talk and background wake-word recognition run locally using the bundled Vosk small Hindi model. Audio recognition does not require Google Speech Services or send microphone audio to a cloud speech provider. The model is bundled into the APK, so the APK is larger (roughly 42 MB model archive before compression).

### Voice and AI
- Offline Hindi/Hinglish wake phrase listener using Vosk in a microphone foreground service, with a notification shortcut to open FRIDAY or stop listening. No Google Speech Services recognition popup is used.
- Tap-to-talk questions also reach the authenticated AI Brain session and can be spoken back using an installed Android TTS voice; the app prefers an installed female voice where the voice pack exposes one. Backend replies and native Hinglish acknowledgements use feminine first-person grammar (for example, “main karti hoon”).
- Hindi, Hinglish (Hindi speech locale), Urdu and English recognition choices.
- Locally stored owner passphrase hash (PBKDF2 with random salt). Wake-to-authentication window expires after 15 seconds; successful authentication opens one 20-second command window. This is a passphrase check, **not speaker biometric recognition**.
- Speech-recognition restarts use bounded backoff after repeated errors to avoid a rapid restart loop.
- Interactive, authenticated AI Brain chat with multiple back-and-forth turns. The last four conversation turns are held in RAM and shared with the wake-word voice service; they are not saved as long-term local memory. Signing out or changing the session clears this context.
- Text-to-speech uses the selected language where the Android TTS engine supports it.

### Agent Network & System Diagnostics
- The main screen includes an **Agent Network & Error Monitor** entry.
- Creator Autopilot opens from Video Studio or by voice: “Friday, open Creator Autopilot” / “Friday, start automation”.
- After connecting with the HTTPS backend and FRIDAY login, it checks the public API health and protected diagnostics endpoint.
- Displays the registered specialist prompt profiles, including YouTube Studio and Instagram Studio with their brand marks, plus provider-key presence flags and configuration warnings.
- The diagnostics response contains only configuration booleans and public agent metadata; it never returns provider key values.
- Recent errors from supported native AI and diagnostics flows are retained in memory for the current app process only.
- Native Creator Autopilot is now available from Video Studio and can submit durable jobs, restore the latest job after reopening, poll job status, open generated artifact links, launch YouTube OAuth, approve an upload, keep a draft, or cancel generation. It uses the same secure AI Brain bearer session.

### Supported phone actions
- Launch YouTube, Instagram, WhatsApp, Chrome, Maps, Gmail, Telegram, Contacts and Camera (where installed).
- Voice shortcuts: “Friday, open Video Studio”, “Friday, open Creator Autopilot / start automation”, and “Friday, open Agent Network” open their corresponding FRIDAY screens.
- Open the Android Home screen through the standard Home intent. System Back, Recents, notification shade control, scrolling and force-closing other apps are not available without Accessibility; this version does not include an Accessibility Service.
- Search locally saved contacts by spoken name after the owner grants Contacts permission. FRIDAY reads contact names and phone numbers from Android Contacts Provider on-device; it does not upload the contacts list.
- Place a direct phone call to a spoken saved-contact match when the user has granted Contacts and Phone permissions. Calling a raw number opens the dialer for review. An ordinary Android app cannot end an active cellular call; use the phone's red End Call button.
- Open a saved contact's WhatsApp chat using its phone number after Contacts permission. Supports WhatsApp, Instagram and Facebook app launch commands.
- Volume up/down/mute, battery percentage, time, flashlight on/off (after camera permission).
- Saved-contact calling requires Contacts and Phone permission. Call hang-up remains a manual phone-screen action.

### Video Studio

- Creator Autopilot submits a durable video job to the authenticated backend, shows progress, restores the latest job after app restart, opens MP4/thumbnail/script/caption/QA links, and supports YouTube connection, Yes upload, No draft and cancel. A saved idempotency key prevents duplicate jobs after uncertain submission timeouts.
- Pick a video from Gallery/document picker and preview it.
- Trim start/end, mute original audio, export at original/720p/480p resolution.
- Keep original ratio or centre-crop to Shorts 9:16, YouTube 16:9 or Square 1:1.
- Export MP4 to Movies/FRIDAY.
- AI video generation through configured Agnes Flash 720P, CogVideoX Flash, or KIE Grok Imagine endpoints; poll status and save completed MP4 to Movies/FRIDAY. FRIDAY writes every generation prompt for a 10-second scene and precise natural lip-sync when dialogue is present. Agnes and KIE receive a 10-second duration parameter. CogVideoX Flash does not accept a duration field in this integration, so its actual clip length may be provider-controlled. KIE Grok Imagine uses 480p by default; check provider quotas and credits before generating.

## Install and validation status

- Source release version is 0.9.33 (version code 43). The accessibility service registration and its supporting files have been removed to reduce sensitive permission surface. FRIDAY can still launch calls when Contacts/Phone permissions are granted, but Android does not let an ordinary app hang up active cellular calls.

- GitHub Actions produces a signed release APK and verifies its package metadata and APK signature when signing secrets are configured.
- Actions artifacts are ZIP files. Extract the ZIP and install the enclosed `app-release.apk`; do not try to install the ZIP itself. The build workflow also publishes a direct APK asset as a GitHub prerelease.
- CI success proves compilation and signing, not that every feature works on a physical phone. The current release still requires real-device testing for the selected Vivo/Android firmware, especially contact matching, WhatsApp deep links and call confirmation.
- The animated cyan HUD is a software dashboard, not a physical hologram. Provider-backed AI chat and video generation require a working HTTPS backend, login and configured provider credentials.

## Required setup

1. Install FRIDAY and set an owner passphrase in **Voice & Security**.
2. Grant microphone permission to enable wake-word listening. On Android 13+, grant notification permission so the microphone foreground-service notification and Stop Listening action are available.
3. In **Phone Shortcuts**, tap **Enable saved contacts & voice calling**. Grant Contacts permission for name lookup. Grant Phone permission only if you want FRIDAY to place calls after your spoken confirmation; without it, FRIDAY opens the dialer for you.
4. Grant camera permission only if using the flashlight feature.
5. Open **Ask FRIDAY AI Brain** and enter the HTTPS Render backend URL plus FRIDAY login. Password is used for login and is not saved by the app. Server URL and username are saved locally for convenience.
6. For AI chat, configure the backend login variables and an LLM provider key on the backend. For AI video, configure `AGNES_API_KEY`, `ZHIPU_API_KEY`/`BIGMODEL_API_KEY`, or `KIE_API_KEY` on the backend. KIE free trial credits are limited; Grok Imagine 480p is priced per second after trial credits. Provider queues, quota, cost and availability are controlled by providers; no automatic paid-model fallback exists.

## Safety and limitations

- This release contains no Accessibility Service and cannot inspect other apps' screens or automate taps inside them.
- Contacts are queried locally only after the owner grants Contacts permission. The app does not request SMS, call-log or notification access. Calls require a separate Phone permission and a spoken confirmation.
- Android permissions and OEM restrictions apply. FRIDAY cannot bypass the lock screen, Android security, app safeguards or phone power-off.
- Wake phrase listening depends on Android allowing a foreground microphone service. Battery optimisation, privacy controls, force-stop and firmware may interrupt it.
- The owner passphrase is not a voiceprint. Someone who knows/hears the phrase may repeat it; this is not biometric identity verification.
- Creator Autopilot's YouTube OAuth and approval controls are wired to the backend; live publishing requires the owner's Google OAuth and a healthy worker. The 120-second silent auto-upload is OFF by default and only applies when explicitly opted in.
- AI scene generation and final assembly depend on configured provider credentials, worker resources and quotas. Agnes rate limits generation requests to roughly one per minute, so multi-scene videos can take several minutes.
- 10 GB input support is not guaranteed; it depends on storage, codec compatibility, decoder support, thermals and device memory.
- CI produces a debug APK, not a Play Store-signed release package.

## Build

Open `android/` in Android Studio with JDK 17 and Android SDK 35, or run:

```bash
gradle --no-daemon :app:assembleDebug
```

GitHub Actions builds a debug APK and a signed release APK when the private signing secrets are configured. It verifies the release APK signature and package metadata, uploads ZIP artifacts for 14 days, and publishes a direct `.apk` asset in a GitHub prerelease. Install the raw `FRIDAY-Android-v0.9.33.apk` release asset; do not try to install the Actions artifact ZIP. CI success proves compilation and signature verification only, not real-device behavior or external provider health.


## FRIDAY Android 0.9.35 splash correction
The launch screen is generated from the original animated F-core artwork in `scripts/generate_avatar_motion.py`. It no longer reads the previous embedded human/cyborg portrait asset. The launcher and splash use the same clear F monogram identity.
