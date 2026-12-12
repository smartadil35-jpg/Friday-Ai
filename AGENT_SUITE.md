# FRIDAY Single Login and Specialist Agent Suite

## One owner login

FRIDAY uses one owner identity configured on the backend:

- `FRIDAY_LOGIN_USERNAME`
- `FRIDAY_LOGIN_PASSWORD`
- `FRIDAY_AUTH_SECRET` (at least 32 characters)

The Android app signs in through `POST /auth/login` once. The resulting bearer session is encrypted at rest with an Android Keystore AES-GCM key and reused by the AI Brain, voice service and authenticated controllers. Passwords are never saved on the phone. The server session currently expires after eight hours; when it expires, FRIDAY asks the owner to sign in again. This is one login system, not one permanent session.

The separate local owner voice phrase is a wake-word/device-access check, not a second account login. It remains separate so a spoken wake word alone cannot authorize sensitive device commands.

## Specialist agents

All agents use the same authenticated `/chat` endpoint and the shared owner session:

| Agent | Current capability | External integration still needed |
|---|---|---|
| Video Generator | Original brief, timed storyboard, script, lip-sync cues, generation prompt, thumbnail prompt, SEO and hashtag package | A configured video generation provider is required to render an actual MP4. |
| Website Developer | Website architecture, code, responsive UI, SEO, tests and deployment instructions | Repository/hosting connection for writing files and deployment. |
| Instagram Manager | Reels/post ideas, captions, keywords, hashtags and calendar drafts | Meta Business Login, professional Instagram account and approved Graph API permissions. |
| Upwork Freelancer | Honest profile drafts, job-fit analysis and tailored proposal drafts | Authorized Upwork access, where available. Account verification, proposal submission, client messages and contracts require owner approval. |
| Facebook Manager | Page content plans, copy, keywords, hashtags and calendar drafts | Meta Business Login, Page access token and approved Graph API permissions. |

## Action boundaries

- No social post or Reel is published or scheduled without a separate owner approval.
- No Upwork proposal, client message, contract, Connects purchase or account/profile change is sent without owner approval.
- FRIDAY must not request platform passwords or bypass official APIs, access restrictions or platform limits.
- A draft, script or content plan is not an uploaded video or a published post. FRIDAY reports completion only after the connected service confirms it.
- AI provider calls, video-generation credits, hosting, Meta app review and third-party API access may have separate limits or costs.

## Current implementation stage

This change adds the shared login/session and registers all five specialist agent profiles. The Video Generator can prepare a complete production brief in FRIDAY chat. Live rendering, Meta publishing/scheduling, Upwork account operations, repository writes and public website deployment are staged integrations, not yet claimed as operational.
