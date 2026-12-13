# FRIDAY — Owner Requirements & Integration Checklist

This file consolidates the owner's FRIDAY requests from 11–12 December 2026. It is the acceptance checklist for the full-vision integration branch. Preserve existing features; extend them rather than replacing working code.

## Owner experience
- FRIDAY is the owner's personal Android assistant, primarily used on the owner's Vivo phone.
- Voice interaction must understand and respond naturally in Hindi, Hinglish, Urdu and English.
- The owner wants to say "Friday" and then give a command, with spoken replies and clear confirmation of what was done.
- Support foreground/lock-screen behavior only through Android-supported permissions and services. A fully powered-off phone cannot run a third-party wake-word listener.
- Keep the magenta/pink FRIDAY hologram home screen and feature drawer. Avoid scattering controls across unrelated screens.
- One shared owner login/session for the AI Brain and specialist agents; do not ask for repeated logins to each feature.

## Video workflow — priority
- Support video creation through the connected providers, including Leonardo where the owner's API entitlement and credits permit.
- Preserve the owner's preference for 10-second AI video prompts with accurate, natural lip-sync and dialogue timed to mouth movement. Never claim lip-sync is guaranteed if the selected model cannot provide it.
- The intended handoff is: create/generate a video in the available Leonardo/ChatGPT workflow, make the resulting file available to FRIDAY without repeatedly asking the owner to download and re-upload it, let FRIDAY edit it, prepare metadata, and show an upload preview.
- Existing Android Share → FRIDAY / Gallery import is an interim handoff. A direct in-app transfer from ChatGPT/Leonardo is not complete unless a supported official export/API or Android content-URI integration is implemented and tested. Do not claim it works until verified.
- Video editing should support Shorts and long-form workflows: import multiple clips, order/trim/crop/rotate, aspect ratios, resolution, audio/music/voiceover, captions, transitions and export. Clearly label advanced timeline features that are not yet implemented; do not pretend an AI edit plan has already changed the video.
- Keep generated/exported videos accessible in Movies/FRIDAY and pass the actual selected file to the YouTube upload flow.

## YouTube
- Connect the owner's channel through Google OAuth; keep tokens encrypted server-side and never commit credentials.
- FRIDAY should prepare title, description, tags and thumbnail prompt/asset from the selected video, then show a preview.
- Upload must require an explicit owner action/approval. Default visibility is PRIVATE. Public publishing requires a separate explicit confirmation.
- Verify real OAuth, channel status, upload, metadata and analytics against the owner's channel before calling the integration complete.

## Specialist agents and automation
- Keep the specialist hub: Video Generator, Video Editor, Website Developer, Instagram Manager, Facebook Manager, Upwork Freelancer, YouTube Studio, Trading Education and Research Analyst.
- Agents should execute supported tasks through the shared owner session. For services without official integration/credentials, provide drafts and clear next steps rather than claiming to post, send proposals or deploy.
- Daily IST workflow requested: 3 PM research + Hindi/Hinglish script; 4 PM create one 10-second vertical clip; 5:30 PM script/SEO QA; 6 PM optional PRIVATE YouTube upload after owner consent and QA PASS; 7 PM improvement suggestions for owner review.
- WorkManager timing is best-effort and may be delayed by Android battery/network restrictions. Self-improvement means suggestions for approval, not self-modifying source code or unattended deployment.

## Security and consent
- Never put API keys, passwords, OAuth tokens or signing keys in the APK, public GitHub files, screenshots or chat. Keep provider secrets in Render environment variables.
- Do not silently incur paid provider credits or switch to a paid fallback. Show provider, expected cost/credit implications where available, and fail clearly when unconfigured or out of quota.
- Require owner confirmation before public uploads, payments, deleting files, sending messages, submitting proposals or deploying websites.
- Microphone, Gallery, notifications, Accessibility and background-service permissions must be requested transparently and remain under owner control.

## Completion gates — do not mark complete until tested
1. Build the latest APK from the full-vision branch and provide the exact successful Actions artifact.
2. Install and test on the owner's Vivo phone: sign-in/session restore, all four languages, wake phrase/voice command, spoken response, lock-screen/background limits, and no audio ducking while Instagram/media plays.
3. Test a real supported video generation job, status polling, MP4 retrieval and save/import into FRIDAY. Verify the direct ChatGPT/Leonardo handoff separately; Gallery/share import alone does not satisfy direct transfer.
4. Test edit/export on real source clips, including audio and aspect-ratio output.
5. Complete YouTube OAuth and upload a test video as PRIVATE only after the owner confirms.
6. Verify daily automation schedule and permission gates on-device; report any Android-delayed jobs honestly.
7. Maintain a concise status list of working, partially working, blocked-by-credentials/credits, and not-yet-built features.

## Known platform constraints
- A normal Android app cannot listen for a wake word while the phone is fully powered off.
- Android WorkManager is not an exact-time scheduler.
- Leonardo Production API access/credits may be separate from the web-app subscription; never assume web credits grant API access.
- Instagram/Facebook/Upwork/website actions require their official integrations, account permissions and approval.


## Integration status — current full-vision branch
- The PR #3 free template Shorts renderer workflow and Python renderer have been copied into this branch. Video Studio now opens the manual GitHub Actions workflow. It generates a 20–45 second caption-motion video with TTS and a thumbnail; it is not a generative video model and does not publish to YouTube.
- The PR #7 AI Editor Director has been copied into this branch and is exposed in Video Studio. It produces a saved/copyable shot-by-shot edit decision plan; it does not automatically apply every planned cut/effect to raw footage.
- The PR #4 → #5 → #6 → #8 → #9 native feature chain remains the base of this branch. These PRs are still open drafts and have not been merged into main.
- The current branch includes the in-app Tap-to-Talk listener with an FRIDAY-branded listening dialog, local command routing, and authenticated FRIDAY AI fallback. Background wake listening no longer has a separate local owner-passphrase prompt; it requires Android microphone permission and the foreground microphone service. AI Brain features still use the shared server owner login.
- The selected female-Android logo crop from the owner's provided reference is now packaged as a WebP drawable and is used by the launcher adaptive icon and home header; it is the selected top-left circled logo asset, not the earlier generic F artwork.
- X/Twitter Manager is now in the Android agent hub and backend agent registry. It produces content drafts and routes X/Twitter post/thread requests to that specialist. Actual publishing still requires the owner's official X developer app, OAuth user authorization and pay-per-use credits, with explicit approval before each post.
- Google Flow is now available as an app/voice shortcut that opens Google's official Flow workspace. FRIDAY uses Android Share → FRIDAY to import Flow exports. Google does not publish a direct Flow developer API, so the app does not claim to submit or monitor Flow generations in the background.
- YouTube branding supports AI-prepared channel description/keywords for owner review and application, plus owner-selected JPEG/PNG banner upload (max 6 MB) through the existing server endpoint. Channel title/profile picture remain manual YouTube Studio steps; avatar generation remains a prompt, not an automatic upload.
- All new work must preserve the existing voice/security, YouTube, video editor, specialist-agent, and daily-automation code. Do not merge a downstream PR before its base changes are present.
