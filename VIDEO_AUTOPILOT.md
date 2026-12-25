# FRIDAY Video Autopilot Agent

Status: backend Creator Autopilot prototype implemented, with a native Android client and PWA panel. It supports live source research, original script generation, AI scene clips through a configured provider, Hindi/Hinglish TTS narration, captions, MP4 assembly, thumbnail generation, media/factual QA, durable jobs, private artifact storage and owner-controlled YouTube upload. Character lip-sync is not implemented or guaranteed. Live generation/upload requires owner-side database, worker, bucket, provider keys and YouTube OAuth configuration. See [CREATOR_AUTOPILOT.md](CREATOR_AUTOPILOT.md).

## Channel profile
- Primary niche: trading education and market explainers for an India-focused audience.
- The agent must remember this channel niche; do not ask the user to repeat it for each video.
- Default format: vertical 9:16 YouTube Shorts, 20-45 seconds, Hindi/Hinglish narration, clear captions and simple charts/visuals.
- Cover beginner-friendly concepts, market structure, risk management, trading psychology, chart-reading education, common mistakes, and explainers of verified market news/events.
- Do not make personalized buy/sell recommendations, guaranteed-return claims, price targets, or unverified predictions. Label educational content clearly; include risk context and distinguish facts from opinion.

## Goal
Create original, high-quality trading videos without requiring a user-written prompt each day. The agent researches current topics, chooses the strongest suitable idea, writes original dialogue, generates visuals/voice, edits, quality-checks, and prepares the YouTube upload.

## Daily autonomous workflow
1. **Market & Trend Scout**: research India-focused trading/finance topics using accessible, lawful public sources. Check current market context only from reliable, timestamped sources (for example official exchange/regulator releases and reputable financial news); check YouTube trend/category signals where available. Store source URLs, publication/collection time, market date, and key facts. If markets are closed or reliable data is unavailable, choose evergreen trading education instead of inventing live-market updates.
2. **YouTube Trend Scout**: inspect accessible public video trends, titles, view velocity where observable, and recurring audience questions in the trading niche. Never claim access to private competitor analytics. Trend signals are evidence for topic selection, not proof a topic will go viral.
3. **Opportunity Ranker**: score candidate topics by freshness, source quality, audience relevance, educational value, production feasibility, and repetition/competition. Avoid sensational claims and misleading thumbnails.
4. **Original Script & Dialogue Writer**: independently create a strong opening hook, simple explanation, example, risk note, and memorable closing. Use original dialogue; never copy creators' scripts, signature lines, footage, charts, or music. Do not provide individualized financial advice or calls to trade.
5. **Visual & Chart Director**: create a consistent visual style with original animated characters, legible chart illustrations, labels, and on-screen sources/date stamps when discussing current events. Never fabricate price data or draw charts that imply false market movements.
6. **Video Generation Adapter**: call a configured AI video provider for scene clips. Support retries, timeouts, cost caps, and an optional still-image-motion fallback only if enabled. Do not silently substitute low quality.
7. **Voice & Lip-sync Adapter**: generate consistent Hindi/Hinglish narration or character dialogue and align mouth movement where supported by the provider.
8. **Editor/Renderer**: assemble clips, voice, captions, original/cleared music and sound effects into MP4 using FFmpeg/Remotion. Validate 9:16 aspect ratio, duration, audio levels, caption readability, source labels, and file integrity.
9. **Finance Fact-check & Quality Reviewer**: verify every market figure, date, ticker, claim, and source; reject stale or contradictory data, fabricated chart values, guaranteed-profit language, unsupported forecasts, broken lip-sync, character drift, black frames, and unreadable captions. Add a brief educational/risk disclaimer where appropriate.
10. **Packaging Agent**: create an accurate title, description, hashtags, thumbnail, language, source references, and synthetic-media disclosure metadata when applicable. Avoid clickbait that misstates market facts.
11. **Publisher**: upload through YouTube Data API OAuth using the user's channel authorization. The owner-requested 120-second decision flow is: explicit Yes uploads immediately; explicit No cancels and keeps a draft; silence for 120 seconds auto-uploads only when the owner has enabled that timed policy and selected the destination channel and visibility. Default visibility is Private. See [CREATOR_AUTOPILOT.md](CREATOR_AUTOPILOT.md).

## Safety and channel protection
- Educational content only; no personalized financial advice, guaranteed returns, fabricated signals, or manipulative claims.
- Never encourage viewers to risk money they cannot afford to lose or present leverage/options as easy income.
- Never reuse copyrighted footage, popular songs, another creator's video, copied dialogue, or unlicensed chart/data assets.
- Never fabricate trend metrics, market prices, or promise virality.
- Keep API keys and OAuth refresh tokens only in server-side secret storage; never commit them to GitHub or expose them to the browser.
- Respect source terms, provider rate limits, YouTube API quota, YouTube policies, and applicable financial-promotion rules.
- Maintain a job log with selected topic, evidence URLs/timestamps, market data date, generation provider/model, estimated/actual cost, QA checks, upload ID, and visibility.
- Fail closed: if reliable trend evidence, source facts, generation, rights status, or upload authorization is missing, stop and report the exact blocker rather than pretending the video is done.

## Current implementation snapshot\n- Tavily live search adapter with a restricted India-market source domain allowlist and provider publication-date checks.\n- Research-to-script endpoint can use supplied sources or search automatically.\n- FRIDAY PWA includes a trading research panel and Hindi/Hinglish Shorts script action.\n- Manual GitHub Actions workflow can render a 9:16 caption-led MP4 with Hindi neural TTS narration and a PNG thumbnail, retained as a downloadable artifact for 7 days. Visuals are procedural motion graphics, not AI-generated scenes.\n- The durable Creator worker stores job state in PostgreSQL, stores private MP4/SRT/thumbnail/script/QA artifacts in S3-compatible storage, and supports owner approval, opt-in 120-second silence handling and resumable YouTube upload.
- The native Android Creator Autopilot panel submits idempotent jobs, polls progress, opens artifacts and supports YouTube connect/approve/draft/cancel.
- Backend tests cover source filtering, date validation, job persistence, owner scoping, idempotency and orchestration. A live end-to-end run still requires configured cloud/provider accounts and an owner-controlled test channel.\n\n## Required integrations (not configured yet)
- Public trend/research sources and a reliable source allowlist for Indian market facts.
- YouTube Data API key for accessible public video/category signals.
- YouTube OAuth 2.0 authorization for the target channel and video upload.
- An AI video-generation API with image/reference consistency support.\n- Hindi/Hinglish voice generation, caption timing, and lip-sync provider.
- An AI scene-generation provider and character-consistency support.\n- Character lip-sync (current renderer has Hindi TTS audio only; no animated mouth movement).
- Persistent job storage and a worker/queue suitable for long renders; the current small chat endpoint is not a video-rendering worker.
- Server-side cost limits and usage monitoring for all paid/free-tier providers.

## First acceptance test
Without any user-written prompt, research one current India-relevant trading topic from timestamped sources; generate one original 20-30 second vertical Hindi/Hinglish animated short with a strong hook, accurate facts, readable chart visuals, risk context, captions, and original/cleared audio; run finance and media QA; upload as a private/unlisted draft; return preview, sources, and QA report. Do not publish publicly until the user approves.


## Agnes AI video adapter (new)
- Backend routes: `GET /trading/video/provider`, `POST /trading/video/create`, and `POST /trading/video/status`.
- Uses server-side `AGNES_API_KEY` only; never expose it to the PWA or commit it to the repository.
- Generation is hard-pinned to `agnes-video-2.5-flash`, 720P, one output, and 4–12 seconds. The API does not expose paid model selection.
- The create route has a one-request-per-minute in-process cooldown to respect the documented free-key video limit. A free model promotion and queue availability can change; HTTP 429/503 responses are surfaced without automatic paid fallback.
- Create returns a `video_id`; poll status with that ID. The completed provider URL is returned for the next import/rendering stage. This adapter does not yet download the clip, add narration/captions, or publish to YouTube.
- Required Render environment variable: `AGNES_API_KEY`. Optional `AGNES_BASE_URL` defaults to `https://apihub.agnes-ai.com/v1`.
- Endpoints require the existing FRIDAY bearer-session login. Test provider configuration with `GET /trading/video/provider`; create a video only after the user explicitly requests generation because it consumes provider quota.
