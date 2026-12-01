# Veylo Android

Native Java app for Android 10 and later. It captures audio from compatible apps with Android playback capture, sends audio to Gemini Live Translate, and shows translated subtitles in a floating controller.

The controlled-video demo opens a video selected by the user. It routes the original video sound separately from translated speech, so the user can mute or restore that source. For compatible external players, **Mute original sound** uses Android's media audio controls and routes Veylo speech through call audio.

## Build

Install the Android SDK and Android Studio JBR. Then run from the repository root:

```powershell
node aika-android/build.mjs
```

The build compiles Java 8-compatible source against the installed Android platform, runs native assertion checks, packages and signs a debug APK, then writes APK downloads under `aika/web/downloads/`. The generated APK and debug signing key stay under the ignored `aika-android/build/` directory.

The app uses the Android framework and a small pinned WebSocket dependency set listed in `dependencies.json`.

## Emulator smoke check

```powershell
node aika-android/scripts/ui-polish-smoke.mjs
```

This script targets only the disposable workspace-owned Veylo test emulator.
