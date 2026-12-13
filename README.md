# FRIDAY AI — Native Android Assistant

FRIDAY is a personal Android voice assistant with a pink/magenta animated home core, a hamburger feature drawer, a shared owner login, specialist AI agents, a native video studio, and scheduled content workflows.

## Current working branch

This integration is being built on `feat/friday-full-vision-integration`. It is not merged into `main`. Use its latest signed APK only after the GitHub Actions build succeeds.

## Android app

- Home: animated magenta FRIDAY neural-core animation; the feature controls are in the hamburger drawer.
- Tap-to-talk now uses an FRIDAY-branded in-app listening dialog instead of launching the separate Google voice UI. Recognized commands use local app/device handlers first, then fall back to the shared authenticated FRIDAY AI session. Speech recognition may still be provided by Google Speech Services/device services; this is not offline recognition.
- Voice and device controls: Hinglish, Hindi, Urdu and English recognition options, passphrase-free background wake-word listening (after microphone/notification permission), foreground listening service and Android Accessibility integration (must be enabled by the owner in Android settings).
- App commands include opening common apps. “Instagram kholo aur meri profile dikhao” opens Instagram and best-effort taps the visible Profile tab; if Instagram is logged out, the app changes its layout, or Android blocks accessibility, the owner must finish the step.
- Video Studio: gallery import, trims, mute, resolution/aspect presets, multi-clip editor, multi-genre video generation prompts, AI Editor Director (saved/copyable edit plans), and YouTube controller.
- Selected FRIDAY mark: the owner's chosen female-Android logo crop is packaged as a drawable and used for the launcher icon and home header.
- Google Flow handoff: Video Studio or a voice command opens Google's official Flow workspace; export a finished clip and use Android Share → FRIDAY to import it into Movies/FRIDAY. Google Flow has no public developer API for FRIDAY to submit jobs directly, so this is an explicit share handoff—not unattended Flow automation.
- Free Shorts renderer: Video Studio opens a GitHub Actions workflow that renders a 20–45 second template-based caption video with TTS and thumbnail. This is not AI scene generation or automatic publishing; the workflow is manually dispatched in GitHub.
- X/Twitter Manager: drafts posts, threads and a content calendar. Publishing requires the official X API, OAuth and prepaid usage credits; no account password is collected and no post is sent automatically.
- YouTube Auto Setup: AI drafts a name suggestion, channel description/keywords and banner/avatar design prompts. After review it can apply description/keywords and upload an owner-selected JPEG/PNG banner (max 6 MB). Channel title and profile image remain YouTube Studio actions; the avatar prompt is not auto-generated or uploaded.
- Specialist Agent Hub: Video Generator, Video Editor, Website Developer, Instagram Manager, Facebook Manager, X/Twitter Manager, Upwork Freelancer, YouTube Studio, Trading Education and Research Analyst. Instagram/Facebook/X/website/Upwork agents prepare drafts/plans unless the relevant official API, owner OAuth and approval gates are configured; no fake publishing or client actions.
- One shared owner login is used by the AI Brain and authenticated backend agents. Server bearer sessions last 30 days so scheduled jobs can continue across days; the token is encrypted at rest with Android Keystore. The AI Brain account password is still required for the initial server sign-in.

## Daily content automation (IST)

After the owner signs in and enables the pipeline in the drawer → Daily Automation:

| Time | Task |
|---|---|
| 3:00 PM | Research a current India-focused trading-education angle and prepare a Hindi/Hinglish script |
| 4:00 PM | Ask the Video Generator to create one 10-second vertical clip using the selected provider |
| 5:30 PM | Audit script and SEO metadata; the AI does not claim to have visually watched the rendered video |
| 6:00 PM | Optional recurring YouTube upload of that day's FRIDAY-generated clip as **PRIVATE only**, after explicit one-time owner approval and a passing QA result |
| 7:00 PM | Review workflow outcomes and save improvement suggestions for owner approval |

Android WorkManager schedules are best-effort. Battery optimisation, device restarts, network availability and Android background restrictions may delay execution. The self-improvement task suggests improvements; it does not rewrite or deploy app code by itself. The workflow does not upload publicly.

## Required server-side settings (Render)

Keep all API keys in the backend environment, never in the APK, GitHub files, screenshots or chat.

- `FRIDAY_LOGIN_USERNAME`: private owner login username.
- `FRIDAY_LOGIN_PASSWORD`: owner password (at least 12 characters).
- `FRIDAY_AUTH_SECRET`: random signing secret of at least 32 characters.
- `FRIDAY_LLM_API_KEY`, `FRIDAY_LLM_BASE_URL`, `FRIDAY_LLM_MODEL`: existing LLM provider settings.
- `TAVILY_API_KEY`: enables live search for the research/script stage.
- `AGNES_API_KEY`: enables the Agnes video provider if selected.
- `ZHIPU_API_KEY`: enables CogVideoX Flash if selected.
- `KIE_API_KEY`: enables the KIE provider if selected.
- `LEONARDO_API_KEY`: Leonardo Production API key for the Leonardo Auto Video option. Current connected personal model access lists Auto Video; model choice depends on API account entitlement. Leonardo API access/credits are separate from the Leonardo web-app subscription; generation consumes paid API credits. No automatic paid-provider fallback is enabled.
- YouTube OAuth client credentials required by the existing YouTube controller.

After setting server secrets, redeploy the backend. Check `/health` and sign into FRIDAY to confirm the service. A configured status does not prove a generation will complete; a real provider job must succeed.

## Build

GitHub Actions workflow `.github/workflows/build-friday-apk.yml` builds:
- `FRIDAY-Android-debug`
- `FRIDAY-Android-release-signed` (when the release keystore secrets are configured)

Download the latest artifact from the Actions run for the `feat/friday-full-vision-integration` branch. Do not install a previous branch's artifact as the full integration build.

## Platform and safety boundaries

- An Android app cannot listen for a wake word while the phone is fully powered off. Foreground microphone listening is subject to Android permissions, service restrictions, OEM battery policy and lock-screen behavior.
- Accessibility features require the owner to enable the FRIDAY service. Some screens and sensitive actions are intentionally inaccessible or require owner confirmation.
- Video generation requires the chosen provider's API key, remaining quota/credits and service availability.
- Scheduled creation currently produces one 10-second clip, not a complete long-form episode. Voiceover, multi-scene continuity, full subtitle burn-in and advanced NLE effects remain separate work.
- Scheduled YouTube uploads are restricted to PRIVATE. Public upload, payments, deletion, messaging, social posting, Upwork proposals and website deployment are not silently executed.
- Physical-device tests on the owner's Vivo phone are still required after installation.

## Security

Never commit secrets. Rotate any key that has been exposed. Do not use the owner app as an unrestricted public API; keep authentication, rate limits and provider quotas enabled.
