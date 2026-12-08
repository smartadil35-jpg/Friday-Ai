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

## Free-model routing

When the base URL is OpenRouter, FRIDAY selects task-specific model candidates whose IDs use the `:free` suffix, then tries `openrouter/free` as a final free-router fallback. It does not intentionally fall back to a paid model. Free model availability, rate limits, and provider access can change; a free route is not an unlimited or guaranteed-uptime service.

If OpenRouter rejects a request because of account access, quota, or rate limits, FRIDAY reports the failure rather than switching to a paid model.

## Agnes video clips

The Video Studio can request Agnes Video 2.5 Flash clips in 9:16 (Shorts) or 16:9 (landscape) at 720P, with 4–12 seconds per request. Selecting both formats submits two separate jobs and respects the server cooldown. These are raw scene clips, not finished long-form videos. Full production still needs multiple scenes, narration, captions, editing, persistent job storage, and YouTube OAuth upload. Agnes availability, free promotions, queue capacity, and rate limits can change. The API key must remain in Render Environment and must never be entered into the browser or committed to GitHub.

## Current limitations

This is a prototype, not a finished autonomous assistant. The current backend provides chat, agent prompt selection, and trading research/script endpoints. The current PWA provides tap-to-talk using browser speech recognition and speech synthesis. It does not provide always-on wake-word listening, native Android controls, persistent agent memory, or a complete AI video production/upload pipeline.

Do not expose this personal prototype as an unrestricted public API. Before broad access, add authentication, per-user rate limits, request quotas, and monitoring.
