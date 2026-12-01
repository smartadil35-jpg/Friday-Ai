# Deploy FRIDAY API

The frontend is hosted separately on GitHub Pages. The API must run on a server; GitHub Pages cannot run Python/FastAPI.

## Render deployment
1. Sign in to Render and choose **New → Blueprint**.
2. Connect `smartadil35-jpg/Friday-Ai` and select the `main` branch.
3. Render reads `render.yaml` and creates the web service.
4. Set the secret `FRIDAY_LLM_API_KEY` in the Render service environment. Never commit it to GitHub or put it in the website.
5. Deploy. Copy the HTTPS service URL.
6. Open the GitHub Pages app, paste the API URL into **FRIDAY AI SERVER URL**, and save it.

## Provider configuration
The initial backend expects an OpenAI-compatible chat-completions API:
- `FRIDAY_LLM_API_KEY` (server-side secret)
- `FRIDAY_LLM_BASE_URL` (optional; defaults to `https://api.openai.com/v1`)
- `FRIDAY_LLM_MODEL` (defaults to `gpt-4o-mini`)

API usage may incur provider charges. Check the provider's current pricing and limits before adding a key. Do not deploy an unauthenticated public API with a paid key for long-term use; add per-user authentication and rate limiting before broad public access.

## Current limitations
This deploy creates a text AI API only. It does not provide always-on wake-word detection, Android background microphone access, neural voice, long-term memory, browsing tools, or phone-control permissions. Browser speech is still provided by the device.
