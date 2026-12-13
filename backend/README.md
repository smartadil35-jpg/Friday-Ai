# FRIDAY backend (foundation)

This is the first server-side foundation: a FastAPI API, nine specialist profiles, deterministic routing, and automated tests.

## Run locally
```bash
cd backend
python -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
export FRIDAY_LLM_API_KEY="your-server-side-provider-key"
uvicorn friday.main:app --reload
```

Open `/docs`, `/health`, `/agents`, or the authenticated `/system/diagnostics` route. Send `POST /chat` with `{"message":"Hello Friday" }`.

## Configuration
- `FRIDAY_LLM_API_KEY`: required secret; never put it in frontend code or Git.
- `FRIDAY_LLM_BASE_URL`: optional OpenAI-compatible API base URL.
- `FRIDAY_LLM_MODEL`: optional model name.

## Important status
The API is a foundation, not a deployed always-on assistant. It currently routes text to specialist prompts; it does not yet have tools, long-term memory, web browsing, Android background listening, or permissioned device automation. Deploy this backend to a secure server before connecting the public Pages frontend. Use HTTPS, authentication, rate limits, and server-side secrets before public exposure.
