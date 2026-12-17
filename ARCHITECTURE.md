# FRIDAY AI — Scalable Agent Architecture

## Mission
Build a capable, modular personal AI assistant that can coordinate specialist agents and approved tools across research, communication, coding, content creation, productivity, and device workflows.

"Anything possible" is an aspiration, not a guarantee. Friday must report limitations honestly and never claim a task is complete unless verified.

## Design principle: add agents by capability, not by count
There is no fixed maximum number of specialist agents. Add a specialist when it has a distinct responsibility, clear inputs/outputs, tests, and a permission boundary. The orchestrator should select only the agents needed for a task; do not start every agent for every request.

## Core architecture
1. **User interface** — web/PWA dashboard plus native Android app for voice, supported device actions and local media workflows.
2. **Conversation gateway** — speech/text input, language detection, session context.
3. **Orchestrator** — decomposes tasks, chooses specialists, tracks progress, resolves dependencies.
4. **Specialist agents** — isolated task roles with typed input/output contracts.
5. **Tool adapters** — approved APIs and device integrations; no secret keys in the public repo.
6. **Memory and knowledge** — user-approved preferences, project state, searchable notes; user controls and deletion support.
7. **Policy and permissions** — least privilege, confirmations, audit log, allowlists.
8. **Evaluation and observability** — tests, traces, cost/latency tracking, failure reporting.
9. **Runtime** — hosted backend for persistent tasks; GitHub Actions only for suitable scheduled/CI jobs.

## Initial specialist catalogue (expandable)
- Orchestrator: plan, delegate, verify and summarize.
- Research: gather sources and cite findings.
- Browser/Web: navigate approved public web workflows.
- Coding: inspect, write, test and review code in authorized repositories.
- Debugging/QA: reproduce issues and run tests.
- Voice: speech recognition, voice selection and speech output.
- Translation: Hindi/English and other supported languages.
- Writing: drafts, summaries and formatting.
- Learning/Tutor: explain, quiz and build study plans.
- Productivity: tasks, reminders and calendar integrations when connected.
- Email/Communication: draft first; send only after explicit approval.
- Documents: read, create and organize supported documents.
- Data/Spreadsheet: analyze data and build reports.
- Presentation: create slide decks.
- Image/Media: create or edit media through authorized providers.
- Video/YouTube: scripts, storyboards, scene generation, voice/captions, rendering, QA, metadata and OAuth publishing; support a user-enabled 120-second no-response auto-upload policy with explicit No cancelling, and a selected visibility.
- Instagram Studio: original Reels concepts, hooks, captions and hashtags; publishing only through an approved, connected integration.
- Finance Admin: budgeting and calculations only; no autonomous transfers, purchases, loans or trades.
- Device Assistant: Android intents and supported settings only, with OS permission and user confirmation.
- Security: permission checks, secret scanning, prompt-injection defense and audit.
- Memory Curator: maintain user-approved project context and retention controls.

These are proposed roles, not deployed agents yet.

## Permission tiers
- **Tier 0 — Read-only:** inspect and explain.
- **Tier 1 — Prepare:** create drafts, plans, files and previews.
- **Tier 2 — Reversible actions:** execute only within an explicit allowlist; log actions.
- **Tier 3 — Sensitive/external actions:** require clear user confirmation immediately before execution (send, publish, delete, spend, change account/security settings), or a narrowly scoped, pre-authorized policy explicitly enabled by the owner (for example FRIDAY's 120-second no-response YouTube upload rule).

Never store API keys, OAuth tokens, passwords or private data in this public repository. Use server-side secret storage. Do not expose secrets to agents or browser clients.

## Android reality
- A web app cannot power on a fully switched-off phone.
- Native FRIDAY uses an Android microphone foreground service and SpeechRecognizer for a wake phrase. Android 14+ foreground-service start rules, battery optimisation, OEM firmware and user force-stop can interrupt background listening; it is not guaranteed to listen at all times.
- The stored owner phrase is a salted PBKDF2 check, not a speaker voiceprint. Do not describe it as biometric identity.
- The opted-in Accessibility Service performs only explicit navigation, scroll and user-requested visible-label interactions. The service inspects the active accessibility tree only on explicit read/tap/type commands; it does not continuously collect screen content. Sensitive controls are blocked from auto-tap.
- Camera permission is requested for flashlight control; microphone permission is requested for voice.
- Device actions remain within Android's permission model; the assistant does not bypass the lock screen, OS security or app safeguards.

## Build phases
### Phase 1 — Reliable foundation
- Define agent contracts and orchestration state machine.
- Add backend skeleton, authentication boundary, secrets configuration, logs and tests.
- Keep existing PWA working.
### Phase 2 — Real AI
- Connect one chosen model provider through a server-side adapter.
- Add tool calling, structured outputs, retries, budgets and evaluation.
### Phase 3 — Specialist agents
- Add agents incrementally from the catalogue, each with tests and scoped tools.
### Phase 4 — Voice
- Integrate a high-quality speech-to-text and neural text-to-speech provider.
- Offer voice selection; provider costs and data handling must be disclosed.
### Phase 5 — Android
- Build a native Android app for permitted device integrations and supported background behavior.
### Phase 6 — Reliability and expansion
- Add monitoring, regression tests, cost controls, recovery, user-configurable permissions and new specialists.

## Definition of done for each agent
- Clear purpose and non-overlapping responsibility.
- Typed request/response schema.
- Explicit tools and permission tier.
- Unit/integration tests and failure cases.
- Logs without secrets or unnecessary personal data.
- Honest status: planned, implemented, tested, blocked, or failed.

## Current status (2026-12-17)
- Mobile PWA: existing dashboard remains available for agent/workflow and server settings. It is separate from the native Android app.
- Backend: authenticated chat, bounded specialist orchestration, live research routes and provider adapters are implemented. External provider health/quotas depend on deployment configuration and live service status.
- Specialist roles: nine prompt profiles exist, including YouTube Studio and Instagram Studio; they are not independent autonomous services.
- Orchestration: deterministic plans and sequential specialist hand-off are implemented with stop-on-failure; no automatic paid-model fallback.
- Native Android app v0.9.28 (signed release CI build successful): wake phrase listener via foreground microphone service, owner passphrase check, four language choices, supported local voice commands, online AI Brain chat using an authenticated in-memory session, and user-enabled Accessibility navigation/scroll, explicit read-screen, tap-by-visible-label and non-password text-entry actions.
- Native device actions: supported app launches, Home/Back/Recents/Notifications/Quick Settings/Lock Screen/Power Menu/scroll, volume, time, battery status, flashlight (camera permission), and dialer launch for a phone number.
- Native Video Studio: gallery selection, preview, trim start/end, remove original audio, output resolution selection, aspect-ratio crop, MP4 export. AI video can submit to Agnes Flash or CogVideoX Flash, poll provider status, and save completed clips to Movies/FRIDAY.
- Native Agent Network & Diagnostics: signed-session health checks, nine registered specialist profiles, provider-secret presence flags, configuration warnings, and a session-local error log. No secret values are returned to the app. Owner-phrase authentication and the command window expire automatically; speech-recognition retries use bounded backoff.
- CI: GitHub Actions compiles debug APKs. The latest release build must be checked by commit SHA; compilation does not prove real-device behavior or provider availability.
- Not implemented: speaker biometric verification, unrestricted third-party UI control, guaranteed wake listening while powered off/force-stopped, direct YouTube OAuth upload, autonomous message sending/calling, automatic stitching of multiple AI clips, or the full long-form editing pipeline (narration, captions, soundtrack, thumbnail and publish). The requested Creator Autopilot and 120-second no-response upload policy are specified in [CREATOR_AUTOPILOT.md](CREATOR_AUTOPILOT.md) and remain planned.
- User setup still required: enable Accessibility and microphone/camera permissions as needed; configure Render login, LLM provider and either Agnes or CogVideoX provider secret. Never place API keys in this public repository.

Keep the distinction between implemented, CI-compiled, device-tested, and live-deployed features explicit in all status reporting.
