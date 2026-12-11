# FRIDAY YouTube Controller

Status: backend controller routes and Android controller menu/voice adapters are present in this feature branch. The app can start OAuth, read channel/analytics, locate the latest Gallery video, draft metadata and upload it as Private after an on-screen confirmation. Real Google OAuth, CI compilation and Vivo device testing are still pending.

## Candidate channel brand

Recommended working name: **Trade Stories India**. The intended format is documentary-style trader stories, decisions, psychology, failures, recoveries and risk lessons—not signal-selling or guaranteed-profit content. The name/handle are candidates only; YouTube handle availability and trademark clearance are not guaranteed.

See `brand_profiles/trade_stories_india.json` for the draft description, keywords, country, language and Education category default. Do not apply this profile to the user's live channel until the user approves the rebrand.

## Implemented API surface in this branch

All routes except the Google OAuth callback require the existing FRIDAY bearer session.

- `GET /youtube/status` — reports configuration and connection state.
- `GET /youtube/oauth/start` and `GET /youtube/oauth/callback` — one-time Google OAuth connection.
- `GET /youtube/channel` — reads the authorized channel, description, keywords, counts and uploads playlist.
- `PATCH /youtube/channel/branding` — updates channel description, keywords, country and default language while preserving other writable branding values.
- `POST /youtube/channel/banner` — uploads and applies a banner image using YouTube's banner flow.
- `GET /youtube/categories?region_code=IN` — lists assignable video categories.
- `POST /youtube/videos/upload` — resumable upload; private by default, and public upload requires an explicit confirmation field.
- Android voice command `Friday, upload latest video` — opens the app, finds the newest accessible Gallery video, asks FRIDAY AI to draft title/description/tags from the filename, shows an upload preview, and uploads as Private only after the user taps confirmation.
- `PATCH /youtube/videos/{video_id}/metadata` — updates title, description, tags and category.
- `POST /youtube/videos/{video_id}/visibility` — private/unlisted by default; public visibility requires explicit confirmation.
- `POST /youtube/videos/{video_id}/thumbnail` — sets a JPEG/PNG thumbnail.
- `GET /youtube/analytics/summary?days=28` — reads channel analytics.
- `POST /youtube/disconnect` — deletes FRIDAY's stored refresh token.

## Google Cloud setup needed

1. Create/select a Google Cloud project and enable **YouTube Data API v3** and **YouTube Analytics API**.
2. Create a **Web application OAuth client**.
3. Set the authorized redirect URI to the exact Render callback: `https://YOUR-RENDER-HOST/youtube/oauth/callback`.
4. Set these Render environment variables (never commit their values):
   - `YOUTUBE_CLIENT_ID`
   - `YOUTUBE_CLIENT_SECRET`
   - `YOUTUBE_REDIRECT_URI`
   - `FRIDAY_YOUTUBE_TOKEN_ENCRYPTION_KEY` (Fernet key)
   - `FRIDAY_YOUTUBE_TOKEN_DB_PATH` (must point to persistent storage, e.g. `/var/data/friday_youtube.sqlite3`)
5. Start the OAuth flow from a logged-in FRIDAY session at `GET /youtube/oauth/start`, then authorize the intended channel.

The refresh token is encrypted before being stored. A persistent volume is required; an ephemeral server filesystem may lose the connection on redeploy/restart. Hosting storage may have a charge even though YouTube API authorization itself does not charge a per-connection fee.

## Important API limits

- The Data API can edit channel description/keywords and has a banner upload flow, but it ignores channel title writes. The channel title and profile picture must be changed manually in YouTube Studio unless a supported Studio workflow is added.
- Video category is a video-level setting, not a single channel-wide category.
- Community posts and some Studio-only controls are not exposed as a general public Data API surface.
- Analytics requires the separate read-only Analytics OAuth scope.
- If the Google OAuth consent screen remains External + Testing, Google says refresh tokens for non-basic scopes expire after 7 days. Move the app to an appropriate production/published state and complete any required verification for persistent use.
- All uploads default to Private. FRIDAY must not publish publicly without a separate, immediate user confirmation.
- API quota/rate limits, copyright checks, monetization decisions and YouTube distribution remain controlled by YouTube.

## Current gaps before calling FRIDAY a complete controller

- The Android controller menu and voice adapters are written but still need a successful CI compile and real-device tests.
- The latest-video upload relies on Android media permission; on Android 14+ a limited selected-video permission may expose only the media the user granted.
- A banner upload endpoint is present but still needs live verification. Profile-picture and channel-title changes remain a manual YouTube Studio step.
- Real OAuth callback, persistent-token behavior, video upload, banner update and analytics need live account testing.
- Add automated integration tests for Google API error paths and upload resume/retry behavior.
