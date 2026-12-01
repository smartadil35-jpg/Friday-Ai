# FRIDAY AI

A mobile-first personal voice assistant prototype for Android/Chrome.

## Current prototype
- Tap-to-talk voice input using the browser Speech Recognition API where supported.
- Spoken replies using speech synthesis.
- Basic safe commands: time, date, help, and web search.
- Installable PWA shell (HTTPS required).

## Important Android limitation
FRIDAY cannot power on a fully switched-off phone. Android does not let an ordinary third-party app listen for a wake word while the phone is powered off. This prototype also cannot guarantee always-on listening while the screen is locked or the browser is in the background. Start FRIDAY and tap the microphone while the phone is on. A later native Android app can add permitted lock-screen/foreground-service features, subject to Android and device restrictions.

## Run
Enable GitHub Pages for this repository (Settings → Pages → Deploy from a branch → main → /(root)). Then open the published HTTPS URL in Chrome on Android, allow microphone permission, and use the microphone button. You can install it from Chrome's menu → Add to Home screen.

## Privacy and safety
Speech recognition may be processed by the browser/device provider. This starter does not send microphone audio to a custom server and does not execute arbitrary phone actions. Never add API keys or passwords to this public repository.

## Roadmap
1. Mobile PWA voice prototype.
2. Native Android app with explicit permissions and a foreground service for supported use cases.
3. Optional AI backend and task-specific agents, with confirmation before sensitive actions.
