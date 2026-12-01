# FRIDAY security baseline

- Never commit provider API keys, passwords, OAuth tokens, or personal secrets.
- Keep model-provider credentials in the backend host's secret environment.
- Use HTTPS for the frontend and backend.
- Restrict CORS to the exact frontend origin.
- Do not expose this personal prototype as a public paid-API endpoint without authentication, rate limits, usage caps, and monitoring.
- Treat model output and user-provided content as untrusted.
- Require explicit confirmation before external actions, purchases, messages, account changes, or destructive operations.
- Do not store voice recordings or transcripts unless the user explicitly enables a clearly explained feature.
- A browser PWA cannot reliably listen continuously when backgrounded or when the phone is locked.
