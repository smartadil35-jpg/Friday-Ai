# FRIDAY Daily Series and Self-Improvement

All times below are India Standard Time (Asia/Kolkata).

## Daily trading-series pipeline

The scheduled workflow starts at **3:00 PM IST** every day. It alternates GOLD and NASDAQ education topics, requests dated source material from the FRIDAY backend, generates a validated Hindi/Hinglish package, renders a 30-second motion-graphics Short with Hindi text-to-speech, validates the MP4, then waits until **6:00 PM IST** before uploading. Runs that miss the 6:07 PM cutoff stop rather than publishing late.

The current renderer creates caption-led motion graphics and voiceover. It does **not** yet generate AI character scenes, lip-sync, or complex multi-shot cinematic video. The automation must not describe those unfinished capabilities as complete.

## Required GitHub Actions secrets

Add these in repository Settings → Secrets and variables → Actions → New repository secret:

- `FRIDAY_API_URL`: the HTTPS base URL of the deployed FRIDAY backend, without a trailing slash.
- `FRIDAY_LOGIN_USERNAME` and `FRIDAY_LOGIN_PASSWORD`: the FRIDAY API login.
- `YOUTUBE_CLIENT_ID`, `YOUTUBE_CLIENT_SECRET`, `YOUTUBE_REFRESH_TOKEN`: OAuth credentials for the YouTube channel that should receive the videos.

Optional repository variables:

- `YOUTUBE_EXPECTED_CHANNEL_ID`: expected channel ID; mismatch cancels upload.
- `FRIDAY_YOUTUBE_VISIBILITY`: `unlisted` by default; may be `private` or `public`.
- `FRIDAY_ALLOW_PUBLIC_UPLOAD`: must be explicitly set to `true` before public uploads are permitted.

The Render backend must also have its AI provider login, AI provider key, and `TAVILY_API_KEY` configured. YouTube OAuth must include the `youtube.upload` scope and be authorized for the intended channel. Never paste refresh tokens or client secrets into chat or source files.

## Self-improvement audit

A separate workflow runs daily at **6:15 PM IST**. It compiles Python modules, runs the backend regression tests, checks recent GitHub Actions failures, and stores an improvement report. It deliberately does not rewrite, merge, or deploy its own code; proposed changes need tests and review.

## Activation

GitHub scheduled workflows run from the repository's default branch. This implementation is currently on the feature branch `fix/media-playback-detection-v2`; the schedules will not become active until the changes are merged into the default branch. The existing PR is not merged by this change.
