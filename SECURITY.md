# FRIDAY security baseline

- Never commit provider API keys, passwords, OAuth tokens, or personal secrets.
- Keep model-provider credentials in the backend host's secret environment.
- Use HTTPS for the frontend and backend.
- Restrict CORS to the exact frontend origin.
- The backend currently has a lightweight per-process limit of 12 expensive requests per client IP per minute. This is only an abuse guard: it resets on restart, is not shared across replicas, and is not a substitute for authentication or a persistent rate-limit store.
- Do not expose this personal prototype as a public paid-API endpoint without authentication, persistent rate limits, usage caps, and monitoring. Keep the provider restricted to free models unless the owner explicitly approves paid usage.
- Treat model output and user-provided content as untrusted.
- Require explicit confirmation before external actions, purchases, messages, account changes, or destructive operations.
- Do not store voice recordings or transcripts unless the user explicitly enables a clearly explained feature.
- A browser PWA cannot reliably listen continuously when backgrounded or when the phone is locked.
