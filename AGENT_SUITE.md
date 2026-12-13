# FRIDAY Single Login and Specialist Agent Suite

## One owner login

FRIDAY uses one owner identity configured on the backend:

- `FRIDAY_LOGIN_USERNAME`
- `FRIDAY_LOGIN_PASSWORD`
- `FRIDAY_AUTH_SECRET` (at least 32 characters)

The Android app signs in through `POST /auth/login` once. The resulting bearer session is encrypted at rest with an Android Keystore AES-GCM key and reused by the AI Brain, voice service and authenticated controllers. Passwords are never saved on the phone. The signed server session lasts 30 days so WorkManager-based daily automation can continue across days. The session token is encrypted at rest with Android Keystore; the account password is not stored on the phone. This is one login system, not a permanent session.

The separate local owner voice phrase is a wake-word/device-access check, not a second account login. It remains separate so a spoken wake word alone cannot authorize sensitive device commands.

## Specialist agents

All agents use the same authenticated `/chat` endpoint and the shared owner session:

| Agent | Current capability | External integration still needed |
|---|---|---|
| Video Generator | Calls the agent through the shared login, creates a timed prompt/script/lip-sync/thumbnail brief and SEO metadata, submits the generated prompt to one of the existing Flash video provider routes, saves the returned MP4 to Movies/FRIDAY, and stores its SEO draft for YouTube upload preview | A provider API key and provider availability are required. The thumbnail is currently a prompt/brief, not an automatically rendered thumbnail image. |
| Video Editor | Native Pro Editor imports and reorders multiple clips, applies trim, crop/aspect presets, rotation, resolution, simple colour looks, static title/watermark overlays, optional music/voiceover mix and exports MP4 via Media3. AI Edit Director creates a niche-aware edit decision plan. | Export is device/codec dependent. Animated captions, keyframes, speed ramps, noise reduction, transitions, beat-sync and automatic application of AI edit plans are not implemented in this pass. |
| Website Developer | Website architecture, code, responsive UI, SEO, tests and deployment instructions | Repository/hosting connection for writing files and deployment. |
| Instagram Manager | Reels/post ideas, captions, keywords, hashtags and calendar drafts | Meta Business Login, professional Instagram account and approved Graph API permissions. |
| Upwork Freelancer | Honest profile drafts, job-fit analysis and tailored proposal drafts | Authorized Upwork access, where available. Account verification, proposal submission, client messages and contracts require owner approval. |
| Facebook Manager | Page content plans, copy, keywords, hashtags and calendar drafts | Meta Business Login, Page access token and approved Graph API permissions. |

## Action boundaries

- No social post or Reel is published or scheduled without a separate owner approval.
- No Upwork proposal, client message, contract, Connects purchase or account/profile change is sent without owner approval.
- FRIDAY must not request platform passwords or bypass official APIs, access restrictions or platform limits.
- Video creation requires a working configured provider and a successful generation response. A generated MP4 can be saved to Gallery; its SEO package is retained locally and reused in the YouTube upload preview.
- The YouTube controller currently uploads as Private after owner confirmation; public/scheduled publishing is not yet implemented.
- The thumbnail agent currently prepares a thumbnail prompt; actual image generation and attaching the image to YouTube still need an image provider/thumbnail workflow.
- A website code draft is not a deployed website. A social content plan is not a published or scheduled post. FRIDAY reports completion only after a connected service confirms it.
- AI provider calls, video-generation credits, hosting, Meta app review and third-party API access may have separate limits or costs.

## Current implementation stage

This change adds the shared login/session and registers all five specialist agent profiles. The Android Video Generator now calls the Video Generator agent before submitting its generated prompt to the existing provider routes; successful returned clips can be saved to Gallery with their SEO draft, and the YouTube upload preview reuses that metadata. Actual provider generation remains dependent on backend keys, quotas and provider availability. Meta publishing/scheduling, Upwork account operations, automatic thumbnail image creation, website repository writes and public website deployment remain staged integrations, not yet claimed as operational.

## Android Agent Hub

The native Android control deck includes a Specialist Agent Hub. It lets the owner explicitly select Video Generator, Video Editor, Website Developer, Instagram Manager, Facebook Manager, Upwork Freelancer, YouTube Studio, Trading Education or Research Analyst and submit a task through the shared authenticated `/chat` endpoint. Responses can be copied from the app. This is a task launcher, not an external-account integration.

The hub does not create or store Meta, Upwork, Google, GitHub or hosting credentials. It does not publish posts, submit proposals, message clients, purchase services or deploy websites. Those actions remain unavailable until the corresponding official API/OAuth integration is configured and owner approval is obtained.

## FRIDAY Pro Editor

The native Pro Editor is a separate Activity and supports multi-clip selection, reordering, shared trim window, 9:16 / 16:9 / 1:1 / 4:5 framing, rotation, source/1080p/720p/480p output, simple warm/cool colour looks, static title and watermark overlays, optional separate music/voiceover track, original-audio mute and MP4 export to Movies/FRIDAY. The AI Video Editor creates a plan but does not claim to have inspected footage or automatically applied every recommendation.

Not yet included: animated captions, keyframe animation, speed ramps, denoise, advanced transitions/fades, beat-sync, waveform editing and automatic execution of AI edit plans. Validate codec behavior, audio mix and export on the target Vivo device before treating the editor as production-ready.
