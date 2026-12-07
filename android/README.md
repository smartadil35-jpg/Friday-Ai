# FRIDAY Video Studio (Android)

Native Android companion scaffold. The existing GitHub Pages PWA cannot browse the phone's full Gallery by itself; Android runtime permission is required.

## Implemented in this initial commit
- Android app module and launcher screen.
- Permission-gated MediaStore access to find the newest local video.
- Hindi speech-recognition button for a basic latest-video command.
- Android document picker fallback with persisted read permission.
- Media3 Transformer dependencies added for the upcoming editing pipeline.

## Not implemented or verified yet
- Actual trim, join, crop, captions, audio mixing, and MP4 export.
- Always-listening wake phrase in the background.
- Direct YouTube OAuth upload and resumable publishing.
- Tested support for 10 GB source files; that depends on phone storage, codecs, free space, and device performance.

Open the android directory in Android Studio with JDK 17 and Android SDK 35. This is an early scaffold, not an installable/release-tested app yet. Gallery access is permission-gated; this scaffold does not upload videos.
