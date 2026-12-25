# Deploy FRIDAY API

The frontend is hosted separately on GitHub Pages. The API runs as a FastAPI service on Render.

## Existing Render service

The current service is configured with:
- `FRIDAY_LLM_API_KEY`: OpenRouter key (server-side secret only)
- `FRIDAY_LLM_BASE_URL=https://openrouter.ai/api/v1`
- `FRIDAY_LLM_MODEL=openrouter/free`
- `FRIDAY_ALLOWED_ORIGINS=https://smartadil35-jpg.github.io`
- `TAVILY_API_KEY`: optional server-side key for market-news research
- `AGNES_API_KEY`: server-side key for Agnes AI video clips
- `AGNES_BASE_URL=https://apihub.agnes-ai.com/v1`

Never paste API keys into the GitHub repository, the browser, screenshots, or chat. If a key is exposed, revoke it and create a replacement.

## Fresh deployment with Render Blueprint

1. In Render, choose **New → Blueprint** and connect `smartadil35-jpg/Friday-Ai` on `main`.
2. Render reads `render.yaml` and creates the FastAPI web service.
3. Add the OpenRouter key as `FRIDAY_LLM_API_KEY`. Add `AGNES_API_KEY` using the value from your Agnes account. Add `TAVILY_API_KEY` only if live market-news research is required.
4. Confirm the base URL and model defaults are `https://openrouter.ai/api/v1` and `openrouter/free`, and `AGNES_BASE_URL` is `https://apihub.agnes-ai.com/v1`.
5. Deploy and copy the HTTPS service URL.
6. Open the GitHub Pages app, paste the API URL into **FRIDAY AI SERVER URL**, and save it.

## GitHub Free CPU video renderer connection

The Android Video Studio's **GitHub Free CPU Video Render** action calls the authenticated FRIDAY backend. The GitHub token is used only by the backend; never put it in Android, GitHub source files, or a browser.

1. Create a GitHub fine-grained personal access token restricted to `smartadil35-jpg/Friday-Ai`.
2. Grant repository **Actions: Read and write** permission. Do not grant broader repository permissions.
3. In the Render `friday-ai-api` web service Environment, set `FRIDAY_GITHUB_TOKEN` to that token. The Render Blueprint declares this as a secret prompt (`sync: false`). Do not add it to the background worker.
4. Redeploy the web service after setting the variable.
5. In FRIDAY Android Video Studio, open **GitHub Free CPU Video Render**, enter the HTTPS Render API URL and FRIDAY login, choose Gold or NASDAQ education, add a title/captions/narration, then submit.
6. Open the returned GitHub Actions link. Download the `friday-trading-short` artifact when the workflow succeeds. It contains an MP4 and thumbnail; Actions artifact retention is 7 days.
7. If dispatch returns a permission error, confirm the token is scoped to this repository and has Actions read/write permission. If it returns a missing-token error, set `FRIDAY_GITHUB_TOKEN` on the Render web service and redeploy.

This is a **free GitHub-hosted CPU motion-graphics renderer**, not an AI 3D/cinematic video generator. It produces a 720×1280 educational Short with Hindi neural voice and a thumbnail. GitHub runner availability, workflow quotas, and artifact retention are controlled by GitHub.

## Free-model routing

When the base URL is OpenRouter, FRIDAY sends the `openrouter/free` router model. OpenRouter dynamically chooses an available free model; FRIDAY does not pin one fixed model or fall back to paid models. Free model availability, rate limits and provider access can change, so a free route is not unlimited or guaranteed uptime.

If OpenRouter rejects a request because of account access, quota or rate limits, FRIDAY reports the failure rather than switching to a paid model. The backend HTTP read timeout is 35 seconds for the model response; Android voice chat allows 90 seconds overall so a Render cold start does not cause an early client timeout. Creator status reads have a separate 45/minute limit; write actions retain the 12/minute abuse guard.

## Agnes video clips

The Video Studio can request Agnes Video 2.5 Flash clips in 9:16 (Shorts) or 16:9 (landscape) at 720P, with 4–12 seconds per request. Selecting both formats submits two separate jobs and respects the server cooldown. These are raw scene clips, not finished long-form videos. Full production still needs multiple scenes, narration, captions, editing, persistent job storage, and YouTube OAuth upload. Agnes availability, free promotions, queue capacity, and rate limits can change. The API key must remain in Render Environment and must never be entered into the browser or committed to GitHub.

## Current limitations

This is a prototype, not a finished autonomous assistant. The backend includes chat, agent prompt selection, trading research, and the Creator Autopilot pipeline described below. The PWA and native Android Video Studio both provide Creator Autopilot job creation, progress polling, preview links, YouTube connection, Yes/No approval and cancellation. Native Android uses the same signed-in AI Brain session. Always-on wake-word behavior remains subject to Android/OEM background restrictions.

Do not expose this personal prototype as an unrestricted public API. The API requires authenticated sessions and applies per-process rate limits. The Creator status-polling read lane allows 45 requests/minute per client IP; Creator create/decision/cancel writes remain limited to 12/minute. For multiple web instances, replace this per-process limiter with a shared store and configure trusted proxy handling.

If the Render **web service** is on the Free plan, it can spin down after inactivity and may take about a minute to wake. A paid always-on web service avoids that free-instance cold-start behavior but incurs a hosting charge. Check the current Render service plan before changing it; the background worker is separately configured as paid Starter in the Blueprint.


## Creator Autopilot production setup

The Creator Autopilot worker is a separate Render Background Worker. The service is declared in `render.yaml` as `friday-ai-worker` on the **Starter** plan (paid). It requests up to 300 seconds for graceful shutdown and stops claiming new jobs after SIGTERM. Do not sync/deploy this service unless you accept the Render worker charge.

### Required web-service environment

Set these on `friday-ai-api` in Render Environment:

- `DATABASE_URL`: managed PostgreSQL connection string. The API and worker must use the same database.
- `FRIDAY_MEDIA_BUCKET`: private S3-compatible bucket name.
- `FRIDAY_S3_ENDPOINT_URL`: HTTPS S3 endpoint (for Cloudflare R2, use the account R2 endpoint).
- `FRIDAY_S3_ACCESS_KEY_ID` and `FRIDAY_S3_SECRET_ACCESS_KEY`: credentials for that bucket.
- `FRIDAY_S3_REGION=auto` for R2, or the region used by your S3 provider.
- `TAVILY_API_KEY`, `FRIDAY_LLM_API_KEY`, and `AGNES_API_KEY`.
- `FRIDAY_CREATOR_PIPELINE=friday.creator_pipeline:run`.
- `CREATOR_VIDEO_PROVIDER=agnes` (the default uses the Agnes adapter already in FRIDAY; KIE is an optional explicitly selected provider and can consume paid credits).
- `YOUTUBE_CLIENT_ID`, `YOUTUBE_CLIENT_SECRET`, `YOUTUBE_REDIRECT_URI`, and `FRIDAY_TOKEN_ENCRYPTION_KEY`.

Set the Google OAuth redirect URI to the exact HTTPS URL:
`https://YOUR-FRIDAY-API-HOST/youtube/oauth/callback`
and add that same URL to the Google OAuth client's authorized redirect URIs. Connect the YouTube channel from the authenticated FRIDAY session using `GET /youtube/connect`, then open the returned authorization URL.

Generate a valid Fernet key for `FRIDAY_TOKEN_ENCRYPTION_KEY` using Python's `Fernet.generate_key()`. Keep it private. The worker must receive the **same** database URL, S3 credentials, LLM/Tavily/video provider keys, YouTube OAuth client credentials, and Fernet key as the web service. The Render worker entry in `render.yaml` declares these as separate secret prompts; copy the same values into the worker Environment.

### Media and publishing behavior

- The pipeline researches sources with Tavily, asks FRIDAY's configured LLM for an original scene-based script, generates clips with the explicitly selected video adapter, creates Hindi/Hinglish neural narration, burns readable captions into the MP4, makes a thumbnail, runs media decode checks and an AI factual/editorial review, then stores MP4/SRT/thumbnail/script/QA in the private bucket.
- Private S3 object links returned by `GET /creator/jobs/{job_id}/artifacts` expire after 24 hours.
- A generated job enters `awaiting_decision`. Call `POST /creator/jobs/{job_id}/decision` with `{"decision":"yes"}` to queue the upload or `{"decision":"no"}` to preserve it as a draft. A Yes decision requires a connected YouTube channel.
- The default visibility is **Private**. `auto_upload_after_120_seconds` is opt-in and defaults to false. Silence only queues the upload after 120 seconds when that field was set true on job creation. An explicit No disables the timer and keeps the artifact draft. If No arrives during upload, the worker stops at its next safe checkpoint; a video already accepted by YouTube cannot be automatically withdrawn.
- The worker uses the YouTube Data API resumable upload protocol and saves upload session/offset progress in the job result. Thumbnail upload is attempted after the video upload; a thumbnail error is reported separately and does not misreport the video upload.
- KIE is not silently selected as a paid fallback. To use it, explicitly set `CREATOR_VIDEO_PROVIDER=kie` and provide `KIE_API_KEY` to both services. Verify account pricing/credits before using it.

### Creating a job

Authenticated request example:

```json
{
  "topic": "A beginner-friendly science fact",
  "market": "general",
  "format": "short",
  "duration_seconds": 30,
  "language": "Hindi/Hinglish",
  "audience": "India",
  "auto_upload_after_120_seconds": false,
  "visibility": "private"
}
```

Send this to `POST /creator/jobs` with the FRIDAY bearer token. Poll `GET /creator/jobs/{job_id}` for progress. The PWA dashboard and native Android Video Studio now connect to the same Creator Autopilot endpoints. The Android client persists the latest job ID and uses an idempotency key for safe retries.

### Important limits

- Provider quota, model availability, costs, commercial-use terms and upload quota are controlled by their providers. AI-generated media is not a guarantee of copyright clearance; review the provider's terms before approving publication.
- TTS uses Edge neural speech and requires outbound internet from the worker.
- Agnes is rate-limited by the existing adapter (one generation request per minute). Multi-scene jobs can take several minutes.
- This pipeline is implemented and covered by automated tests, but a live end-to-end generation/upload still requires real Render secrets, bucket configuration, connected YouTube channel, provider quota and a human test upload. Do not treat CI as proof that the user's live service is configured.


## GitHub Free CPU video renderer connection

The Android Video Studio's GitHub Free CPU Video Render action calls the authenticated FRIDAY backend. The GitHub token is used only by the backend; never put it in Android, GitHub source files, or a browser.

1. Create a GitHub fine-grained personal access token restricted to `smartadil35-jpg/Friday-Ai`.
2. Grant repository **Actions: Read and write** permission only; do not grant broader repository permissions.
3. In the Render `friday-ai-api` web service Environment, set `FRIDAY_GITHUB_TOKEN` to that token. The Render Blueprint declares it as a secret prompt (`sync: false`). Do not add it to the background worker.
4. Redeploy the web service after setting the variable.
5. In FRIDAY Android Video Studio, open **GitHub Free CPU Video Render**, enter the HTTPS Render API URL and FRIDAY login, choose Gold or NASDAQ education, add a title/captions/narration, then submit.
6. Open the returned GitHub Actions link. Download the `friday-trading-short` artifact when the workflow succeeds. It contains an MP4 and thumbnail; Actions artifact retention is 7 days.
7. If dispatch returns a permission error, confirm the token is scoped to this repository and has Actions read/write permission. If it returns a missing-token error, set `FRIDAY_GITHUB_TOKEN` on the Render web service and redeploy.

This is a **free GitHub-hosted CPU motion-graphics renderer**, not an AI 3D/cinematic video generator. It produces a 720×1280 educational Short with Hindi neural voice and a thumbnail. GitHub runner availability, workflow quotas, and artifact retention are controlled by GitHub.
