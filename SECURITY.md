# FRIDAY security baseline

- Never commit provider API keys, passwords, OAuth tokens, or personal secrets.
- Keep model-provider credentials in the backend host's secret environment.
- Use HTTPS for the frontend and backend.
- Restrict CORS to the exact frontend origin.
- The backend currently has a lightweight per-process limit of 12 expensive requests per client IP per minute. This is only an abuse guard: it resets on restart, is not shared across replicas, and is not a substitute for authentication or a persistent rate-limit store.
- The API now requires a signed bearer session for `/agents`, `/chat`, `/orchestrate`, and all trading endpoints. `/health`, `/auth/status`, and `/auth/login` remain public by design.
- Login uses `FRIDAY_LOGIN_USERNAME`, `FRIDAY_LOGIN_PASSWORD`, and `FRIDAY_AUTH_SECRET` from the backend environment. The signing secret should be a cryptographically random value of at least 32 bytes. Never commit these values or place them in frontend code.
- Sessions expire after 8 hours. The PWA keeps the bearer token in `sessionStorage` (cleared when the tab/session ends); it is not a persistent remember-me login. Passwords are compared in constant time and are never returned to the browser.
- Login attempts are covered by the existing 12-request-per-minute per-process guard. This is not a durable brute-force defense.
- Do not expose this personal prototype as a public paid-API endpoint without persistent shared rate limits, stronger login abuse protection, usage caps, and monitoring. Keep the provider restricted to free models unless the owner explicitly approves paid usage.
- Treat model output and user-provided content as untrusted.
- Require explicit confirmation before external actions, purchases, messages, account changes, or destructive operations.
- Do not store voice recordings or transcripts unless the user explicitly enables a clearly explained feature.
- A browser PWA cannot reliably listen continuously when backgrounded or when the phone is locked.
