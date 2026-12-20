# FRIDAY AI

FRIDAY is a native Android personal-assistant prototype with a FastAPI AI backend and a separate web dashboard. The Android app is the main phone experience.

## Android app

Current source version: **0.9.31** (version code 40).

Implemented native features:
- Animated cyan HUD and FRIDAY avatar screen.
- Tap-to-talk and microphone foreground-service wake phrase flow, subject to Android/OEM background restrictions.
- Owner passphrase check, stored locally as a salted PBKDF2 hash. This is not speaker/voice biometric authentication.
- Hinglish, Hindi, Urdu and English recognition choices; speech output prefers an installed female Android TTS voice. AI replies are instructed to use feminine first-person grammar in Hindi/Hinglish.
- App launches through Android intents, local saved-contact lookup, confirmed direct calls and WhatsApp contact-chat links. No Accessibility Service is included.
- Explicit read-screen, visible-label tap and non-password text entry; sensitive actions are blocked from voice tapping.
- Authenticated AI Brain chat. Recent turns are kept in RAM only and shared with the voice assistant for conversational continuity.
- Local video editing basics: choose, preview, trim, mute, crop/resize and export a video.
- AI video-provider adapters for configured backends; provider account quota, availability and charges remain outside this app.

See [android/README.md](android/README.md) for setup, supported actions and limitations.

## Creator Autopilot

The backend now includes a durable Creator Autopilot worker, live research/script generation, AI scene-provider adapters, neural voice narration, burned-in captions, MP4 rendering, factual/media QA, private artifact storage, owner approval/120-second opt-in timeout, and resumable YouTube upload. See [CREATOR_AUTOPILOT.md](CREATOR_AUTOPILOT.md) and [DEPLOYMENT.md](DEPLOYMENT.md). The Render worker and provider/storage/OAuth credentials still require live configuration and an end-to-end account test.

## Backend

The FastAPI service provides authenticated chat, specialist prompt profiles, bounded sequential orchestration, allowlisted date-checked market research, and server-side video-provider adapters.

Provider keys and login secrets must remain in the hosting provider's environment. The Android app must never contain API keys. Free model availability and provider credits are not guaranteed.

Run locally:

```bash
cd backend
python -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
uvicorn friday.main:app --reload
```

Run tests:

```bash
cd backend
pytest -q
```

## Build and install

GitHub Actions builds a debug APK and, when signing secrets are configured, a signed release APK. The workflow verifies the signed package and publishes a direct APK asset as a GitHub prerelease. The normal Actions artifact download is a ZIP; extract it and install the enclosed `app-release.apk`, not the ZIP file.

## Not yet complete

- Speaker biometric identity verification.
- Guaranteed always-on listening through lock screen, force-stop, battery restrictions, or while the phone is powered off.
- Unrestricted third-party UI automation or bypassing Android security prompts.
- Independent autonomous agent servers; current specialist agents are prompt profiles called by a bounded orchestrator.
- The PWA dashboard is wired to Creator Autopilot job creation, progress, preview and upload approval; native Android screens are not yet wired to those APIs.
- Live Render worker deployment, PostgreSQL, S3-compatible media bucket, provider keys and YouTube OAuth still need to be configured and verified in the owner's accounts.
- AI scene consistency and precise character lip-sync depend on provider capabilities; the pipeline does not claim guaranteed lip-sync.
- Verified physical-device testing for every Android/OEM feature in the current release.

## Privacy and safety

- The owner passphrase hash is stored locally; the original phrase is not stored.
- AI chat messages and the recent in-memory context are sent to the configured backend/provider for responses. The app does not currently implement persistent personal memory.
- Server passwords are used for sign-in and are not saved by the Android app. The short-lived bearer session is held in memory.
- Saved contacts are queried locally only after the owner grants Contacts permission. Calls require a separate Phone permission and explicit spoken confirmation.
- External publishing is not connected yet. The planned YouTube flow requires the owner to connect the channel and enable the narrow 120-second no-response upload policy; explicit No cancels and default visibility is Private.

**Status labels matter:** CI-compiled and signature-verified does not mean real-device tested or fully production-ready. Configure the backend and test the app on the target phone before relying on it.
