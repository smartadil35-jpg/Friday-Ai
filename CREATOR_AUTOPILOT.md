# FRIDAY Creator Autopilot & General Capability Plan

Status: design approved by the owner; implementation is staged. This document is a product contract, not a claim that the integrations already exist.

## Owner experience

The owner can say: "Friday, aaj ke liye ek Short banao" or give a topic. FRIDAY should then own the workflow end to end:

1. Understand the channel, format, language, audience and topic from saved preferences.
2. Research current facts when the topic needs them; keep source URLs and dates with the job.
3. Write an original script and split it into timed scenes.
4. Generate each scene with a configured video provider. Keep character/reference consistency where supported.
5. Generate narration, dialogue, captions and permitted background audio.
6. Render the scenes into one finished MP4, plus a thumbnail and upload metadata.
7. Run media and content QA: confirm the file plays, audio is present and balanced, captions fit, scene transitions work, the facts are supported, and all media has usable rights.
8. Show a preview, title, description, thumbnail and selected YouTube visibility.
9. Ask: "Boss, video ready hai. Upload kar doon?"

## Two-minute upload decision

The timer starts only after the finished MP4, metadata and QA report are ready.

- "Haan, upload karo" during the 120-second window: upload immediately.
- "Nahi, abhi mat upload karo" / "cancel": cancel automatic publishing and keep the finished video as a draft.
- No answer for 120 seconds: auto-upload only when the owner has explicitly enabled **Auto-upload after 2 minutes** and selected the destination channel and visibility in FRIDAY settings.
- Default visibility is **Private** until the owner changes it. The setting can be Public, Unlisted or Private and is shown in the ready notification.
- A missing/expired YouTube authorization, failed QA, uncertain rights, unavailable file, provider failure or missing required metadata pauses the job; it must never guess, silently publish, or claim success.
- Notifications must provide an actionable way to upload now or cancel. The owner can still stop a queued upload before the actual upload request begins.

Explicit "No" means cancel; it does not mean "wait two minutes and publish anyway". The two-minute fallback applies only to silence/no response and only under the opt-in policy.

## Production state machine

`draft → researching → scripting → storyboarding → generating_scenes → voice_and_captions → rendering → quality_check → packaging → ready_for_review → awaiting_decision → uploading → uploaded`

Terminal or paused states include `cancelled`, `blocked_needs_owner`, and `failed_retryable`. Every transition is persisted. Jobs use an idempotency key so retries cannot create duplicate public uploads.

## System components

- **Conversation gateway:** Hindi, Hinglish, Urdu and English voice/text; understands follow-up commands and job status.
- **Task orchestrator:** plans steps, selects only needed specialists, tracks state, handles retries and verifies outputs.
- **General assistant:** uses configured LLMs and connected tools for questions and work. It must state the exact missing permission, credential, provider or unsupported action instead of pretending an unavailable tool ran.
- **Research specialist:** web and source retrieval with publication dates and citations.
- **Creator specialist:** script, storyboard, shot prompts and packaging.
- **Media adapters:** configured image, video, voice, music and lip-sync providers; obey quotas, costs and rights restrictions.
- **Renderer:** FFmpeg/Remotion worker to stitch scenes, voice, captions, music/SFX and thumbnail.
- **QA reviewer:** deterministic media checks plus model review. Failed checks block auto-upload.
- **YouTube publisher:** OAuth 2.0 authorization for the owner's channel, resumable upload, explicit visibility, retry handling and upload receipt.
- **Durable job store and artifact storage:** persistent database, queue/worker and storage that survive server restarts. Do not rely on Render's ephemeral filesystem for pending uploads or completed videos.
- **Audit log:** job ID, provider/model, source evidence, estimated cost, QA result, selected visibility, owner decision, upload ID and final URL. Never log OAuth tokens or API keys.

## Required YouTube connection

The owner must authorize the target channel through Google's OAuth consent screen. The backend must keep refresh tokens encrypted server-side and use the YouTube Data API upload flow. Configure the OAuth client, allowed redirect URI, YouTube Data API, encryption secret and durable storage in the hosting environment. Never commit credentials to GitHub or put them in the Android app.

Every upload request must explicitly set `privacyStatus`; never rely on the YouTube API default. Use resumable uploads and safe retry logic.

## General capability promise

"Can do anything" is an ambition, not a technically honest guarantee. FRIDAY should attempt tasks through its connected tools, verify results, and continue through recoverable errors. It must not say "I can't" as a dead end when a safe alternative or missing integration can be identified. It must clearly name the exact blocker and the next required connection/permission. It must never claim an action is complete without verification.

## First end-to-end acceptance test

1. Use an owner-controlled test channel and a 20–30 second original vertical Short.
2. Generate all scenes, narration, captions, soundtrack/SFX, render, thumbnail and metadata.
3. Pass media QA and display the preview with visibility clearly shown.
4. Verify "yes" uploads immediately.
5. Verify explicit "no" leaves the job as a draft.
6. Verify no response for 120 seconds auto-uploads only when the opt-in policy is enabled.
7. Verify a failed QA check, expired OAuth token or upload error does not publish and is reported accurately.
8. Verify duplicate retry attempts do not create duplicate videos.

## Known dependencies and constraints

This feature needs OAuth setup, a durable job database/queue, persistent media storage, background workers, provider credentials and a real YouTube end-to-end test. AI-video providers create short clips rather than a complete finished video; scene assembly, narration, captions and export are separate stages. Free quotas and provider availability are not guaranteed. Android background listening and notifications remain subject to user permissions and operating-system battery/background rules.


## Zero-API local cartoon mode

A lightweight procedural 2D cartoon renderer is available as an alternative to external AI-video providers. Set `CREATOR_VIDEO_PROVIDER=local` on the worker. This mode builds original animated mascot/landscape scenes with Pillow and renders them with the bundled FFmpeg binary. It does not call Agnes, KIE, VidoGrid, Tavily, or an LLM to create the video/script, and it does not consume video-generation API credits.

Important limits:
- This is motion-graphics/cartoon animation, not generative cinematic video or realistic character animation.
- Offline narration is attempted with a locally installed `espeak-ng` or `espeak` executable. If neither exists, the MP4 has a silent audio track and the QA report warns that narration is unavailable.
- The current Creator Autopilot queue still needs its database, background worker, and configured private artifact storage. The local renderer removes paid video-generation API usage; it does not make Render hosting, PostgreSQL, or object storage free.
- For a genuinely no-hosting-cost setup, run the API and worker on the user's own computer and add local artifact serving/storage before relying on the PWA preview. Do not set the production Render worker to local mode and assume the files will be stored permanently without S3-compatible storage.
- No provider automatically falls back to a paid service. The selected provider is explicit.
