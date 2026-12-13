# Deploy FRIDAY API

The Android app is native Kotlin; the FastAPI backend runs separately on Render.

## Render environment variables

Required for secure owner login:
- `FRIDAY_LOGIN_USERNAME`
- `FRIDAY_LOGIN_PASSWORD` (minimum 12 characters)
- `FRIDAY_AUTH_SECRET` (random secret, minimum 32 characters)

LLM and research:
- `FRIDAY_LLM_API_KEY`
- `FRIDAY_LLM_BASE_URL`
- `FRIDAY_LLM_MODEL`
- `TAVILY_API_KEY` (live research and source-backed script writing)

Optional video providers:
- `AGNES_API_KEY` and `AGNES_BASE_URL=https://apihub.agnes-ai.com/v1`
- `ZHIPU_API_KEY` for CogVideoX Flash
- `KIE_API_KEY` for KIE video generation
- `LEONARDO_API_KEY` for Leonardo Production API

YouTube:
- Existing YouTube OAuth client credentials and a connected channel are required for upload.

Keep every secret in the Render Environment dashboard. Never put provider keys in Android resources, GitHub files, screenshots or prompts. Redeploy after editing the environment.

## Leonardo video provider

FRIDAY uses Leonardo's server-side Production API:
- Create: `POST https://cloud.leonardo.ai/api/rest/v2/generations`
- Status/output lookup: `GET https://cloud.leonardo.ai/api/rest/v1/generations/{generation_id}`
- Default model: `auto-preset-video` (matches the connected personal account's available model list). `wan-2.7` may be selected in Render only when the Production API account has access.
- Default portrait output: 720 × 1280, 10 seconds, one output, private.
- The API key is read only by the backend; it is not sent to the Android app.
- Leonardo requires an active API plan and API credits. These are separate from web-app subscription tokens. API generation consumes credits; no silent switch to another paid model occurs.

Check the provider configuration with the authenticated `GET /trading/video/leonardo/provider` route. If it returns `configured: false`, add the key to Render and redeploy.

Official docs: [Quick Start](https://docs.leonardo.ai/docs/getting-started) · [Wan 2.7 Video](https://docs.leonardo.ai/docs/wan-27)

## Daily automation setup

1. Deploy the backend with owner login and the provider keys you intend to use.
2. Install the latest signed APK from Actions and sign into AI Brain.
3. Enable Android microphone, notification and (when using scheduled uploads) Gallery video permissions as prompted.
4. Open hamburger → Daily Automation and enable the content pipeline.
5. Choose the video provider in Video Generator. For Leonardo, select **Leonardo Wan 2.7**.
6. Connect the YouTube channel. Recurring upload is optional and requires separate owner confirmation; it uploads PRIVATE only and only after the day's script/SEO QA passes.

Times are best-effort, not exact guarantees. Android background limits may delay jobs. The signed owner session lasts 30 days; sign in again when it expires. The Android app stores the session token encrypted with Android Keystore and does not save the account password.

## Current scope and limitations

- 3 PM: live research/script (requires Tavily).
- 4 PM: one 10-second vertical generated clip (requires the selected provider and credits).
- 5:30 PM: script and metadata QA; generated media is not visually inspected by this QA step.
- 6 PM: optional PRIVATE upload of today's generated clip only, if the owner explicitly enabled it, YouTube is connected, Gallery permission exists, and QA passes.
- 7 PM: self-review suggestions only; FRIDAY does not modify its own source code or deploy without owner approval.
- Social/Upwork/website specialists produce drafts and plans. Real posting, proposals and deployments remain gated by official integrations and explicit approval.

Android WorkManager is best-effort and can be delayed by doze, network and OEM power management. A phone that is fully powered off cannot run FRIDAY or listen for a wake word.


### YouTube token persistence (important)

FRIDAY stores the encrypted YouTube OAuth refresh token in SQLite at `/var/data/friday_youtube.sqlite3`. The `/var/data` directory must be backed by a Render persistent disk mounted at `/var/data`. Render Free web services do not support persistent disks and their filesystems are ephemeral, so YouTube authorization may be lost after a restart or redeploy. Do not enable recurring YouTube upload until the persistent disk is attached and the channel connection has been rechecked. This disk requires a paid Render web-service plan; no paid plan or disk is enabled automatically by this repository.
