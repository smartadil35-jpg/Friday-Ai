# FRIDAY Video Autopilot Agent

Status: planned specification; not yet executable. This document defines the end-to-end agent before provider credentials and upload authorization are configured.

## Goal
Create original short-form animated videos in the style of the user's reference (2D anime-style dialogue scenes), improving quality where feasible. The agent chooses topics and dialogue from current trend evidence. The user should not need to write a prompt for each video.

## Daily autonomous workflow
1. Trend Scout: collect public India-focused YouTube category signals and recent creator/channel performance data where accessible. Use YouTube Data API videos.list with chart=mostPopular, regionCode=IN and a videoCategoryId for supported category charts. Supplement with Google Trends website data or an approved Trends API account if available. Record source URLs, collection time, region, category and observed metrics.
2. Opportunity Ranker: score topic candidates using growth/recency, repeated coverage across sources, audience fit, competition and production feasibility. Never claim a topic is guaranteed viral. Do not infer private competitor analytics.
3. Original Story & Dialogue Writer: generate a fresh hook, short story, dialogue, scene list and ending. Use trend patterns only as inspiration; never copy another creator's script, characters, footage, music or distinctive dialogue.
4. Visual Continuity Director: create consistent original character references, scene prompts, shot list and style guide based on the user's supplied reference. Default output: vertical 9:16, 20-40 seconds, 2D anime-inspired dialogue animation.
5. Video Generation Adapter: call a configured AI video provider for scene clips. Support retries, timeouts, cost caps and fallback to still-image motion only if the user has enabled that lower-quality fallback. Do not silently substitute low quality.
6. Voice & Lip-sync Adapter: generate licensed/original voices and align dialogue to mouth movement where the selected provider supports it. Keep character voices consistent.
7. Editor/Renderer: assemble clips, voice, captions, licensed/original music and sound effects into MP4 using FFmpeg/Remotion. Validate aspect ratio, duration, audio levels, captions and file integrity.
8. Quality Reviewer: inspect render metadata and sampled frames/audio; reject broken lip-sync, character drift, black frames, unreadable captions, unsafe content and copyright-risk material. Retry within the configured budget.
9. Packaging Agent: create title, description, hashtags, thumbnail, language and synthetic-media disclosure metadata when applicable.
10. Publisher: upload through YouTube Data API OAuth using the user's channel authorization. Default mode is private/unlisted draft for review. Public publishing requires separate explicit approval unless the user later enables a narrowly scoped scheduled auto-publish policy in settings.

## Safety and channel protection
- Never reuse copyrighted movie/TV footage, popular songs, another creator's video or copied dialogue.
- Never fabricate trend metrics or promise virality.
- Keep API keys and OAuth refresh tokens only in server-side secret storage; never commit them to GitHub or expose them to the browser.
- Respect YouTube API quota, provider rate limits, provider terms and YouTube monetization/reused-content policies.
- Maintain a job log with trend evidence, generation provider/model, estimated/actual cost, quality checks, upload ID and final visibility.
- Fail closed: if trend data, generation, lip-sync, rights status or upload authorization is missing, stop and report the exact blocker rather than pretending the video is done.

## Required integrations (not configured yet)
- YouTube Data API key for public trend/category data.
- YouTube OAuth 2.0 authorization for the target channel and video upload.
- An AI video-generation API with image/reference consistency support.
- A voice/TTS and lip-sync API (or a video provider with native voice/lip-sync).
- Optional trend source access such as Google Trends API alpha; it is limited-access, so do not assume availability.
- Persistent job storage and a worker/queue suitable for long renders; the current small chat endpoint is not a video-rendering worker.

## First acceptance test
Without any user-written prompt, generate one 20-30 second original vertical anime-style dialogue short from a documented India trend candidate; keep character identity consistent across at least three shots; add Hindi dialogue, captions and original/cleared audio; run QA; upload as private/unlisted draft; return the preview and trend-source notes. Do not publish publicly until the user approves.
