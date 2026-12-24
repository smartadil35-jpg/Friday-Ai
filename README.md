# FRIDAY AI

FRIDAY is a native Android personal-assistant prototype with a FastAPI AI backend and a separate web dashboard. The Android app is the main phone experience.

## Android app

Current source version: **0.9.33** (version code 43).

Implemented native features:
- Animated cyan HUD and FRIDAY avatar screen.
- Tap-to-talk and microphone foreground-service wake phrase flow, subject to Android/OEM background restrictions.
- Owner passphrase check, stored locally as a salted PBKDF2 hash. This is not speaker/voice biometric authentication.
- Hinglish, Hindi, Urdu and English recognition choices; speech output prefers an installed female Android TTS voice. AI replies are instructed to use feminine first-person grammar in Hindi/Hinglish.
- App launches through Android intents, local saved-contact lookup, confirmed direct calls and WhatsApp contact-chat links. No Accessibility Service is included.
- Android intents for supported apps, contact lookup/calling when separately enabled, brightness, volume and flashlight; active cellular calls cannot be ended by an ordinary app.
- Authenticated AI Brain chat. Recent turns are kept in RAM only and shared with the voice assistant for conversational continuity.
- Local video editing basics: choose, preview, trim, mute, crop/resize and export a video.
- AI video-provider adapters for configured backends; provider account quota, availability and charges remain outside this app.

See [android/README.md](android/README.md) for setup, supported actions and limitations.

## Creator Autopilot

Native Android Video Studio now has a Creator Autopilot panel connected to the authenticated backend job API. It supports topic/category/format/duration/language/visibility selection, durable job submission with idempotency keys, status polling, media preview links, YouTube OAuth launch, explicit upload approval, draft/no decision and cancellation. The PWA dashboard remains available. The worker pipeline supports research, script generation, AI scene-provider clips, Hindi/Hinglish narration, captions, MP4 rendering, QA, private artifact storage and resumable YouTube upload.

Live completion still depends on Render PostgreSQL, a running background worker, S3-compatible storage, Tavily and video-provider credentials, plus YouTube OAuth for publishing. CI cannot verify those external account settings or the target phone. See [CREATOR_AUTOPILOT.md](CREATOR_AUTOPILOT.md) and [DEPLOYMENT.md](DEPLOYMENT.md).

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
- Native Android and PWA Creator screens use the same backend job API; live end-to-end execution still requires owner-side cloud credentials, storage, database and YouTube OAuth.
- Live Render worker deployment, PostgreSQL, S3-compatible media bucket, provider keys and YouTube OAuth still need to be configured and verified in the owner's accounts.
- AI scene consistency and precise character lip-sync depend on provider capabilities; the pipeline does not claim guaranteed lip-sync.
- Verified physical-device testing for every Android/OEM feature in the current release.

## Privacy and safety

- The owner passphrase hash is stored locally; the original phrase is not stored.
- AI chat messages and the recent in-memory context are sent to the configured backend/provider for responses. The app does not currently implement persistent personal memory.
- Server passwords are used for sign-in and are not saved by the Android app. The short-lived bearer session is held in memory.
- Saved contacts are queried locally only after the owner grants Contacts permission. Calls require a separate Phone permission and explicit spoken confirmation.
- YouTube publishing requires the owner to connect the channel. Upload approval is explicit by default; the optional 120-second no-response auto-upload remains OFF unless the owner enables it. Default visibility is Private.

**Status labels matter:** CI-compiled and signature-verified does not mean real-device tested or fully production-ready. Configure the backend and test the app on the target phone before relying on it.
