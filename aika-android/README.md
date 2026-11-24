# Veylo Android testing build

**Published update 0.7.0:** Veylo branding, compact plain-language home, Settings/Demo tools and simplified floating controls. [Download Veylo](https://aika-marathi.vercel.app/downloads/veylo-android-0.7.0-debug.apk). [Release details, actual checks and phone steps](../docs/VEYLO-070.md). The package/signing identity and saved preferences remain compatible.

**Published update 0.6.2:** adjustable **Translation volume** in setup and the floating controller. [Instructions and verification](../docs/TRANSLATION-VOLUME-062.md).

**Published update 0.6.1:** opt-in original-media mute experiment and pause/resume caption recovery. [Instructions and actual checks](../docs/MUTE-CAPTIONS-061.md). Public download/hash verification passes; physical-phone acceptance of these changes remains pending.

**Use [Veylo 0.7.0](https://aika-marathi.vercel.app/downloads/veylo-android-0.7.0-debug.apk) for phone testing.** Confirm the version under Settings → About Veylo. The existing demo code and saved language/volume/mute preferences apply. The earlier instructions below preserve the prior Aika live-demo and legacy-capture history; use [current phone steps](../docs/VEYLO-070.md) for the simplified interface.


Native Android 10+ prototype for a Marathi caption panel above another sports app. This is a debug APK for testing, not a production or Play Store release.

## Test on a phone

1. Download [Aika 0.5.0](https://aika-marathi.vercel.app/downloads/aika-android-0.5.0-debug.apk) on the Android phone and install it using Android's normal installation flow. It upgrades the earlier debug build using the same signing identity. Check for **Testing build 0.5.0** at the bottom of Aika.
2. Open Aika, choose **Allow floating captions**, enable the permission for Aika, and return.
3. Choose **Start prepared overlay** first. Open another app and move the caption panel using its handle. These captions are written in advance and are not related to the match. The notification and overlay both have a Stop action. Optional preview speech uses an offline Marathi phone voice if one is installed.
4. Stop the preview, then choose **Test audio capture**. Grant audio permission and the sharing prompt; use entire-screen sharing when offered. Keep Aika's English sample audible. After 12 seconds, the overlay shows **SELF-TEST PASSED** or **SELF-TEST: NO USABLE AUDIO**, with a PCM sample count and peak level. This diagnostic captures only Aika's own sample and makes no Gemini or Fish requests.
5. Stop the test, leave **Pause-aware captions · fast** enabled, choose **Start live capture**, accept a fresh sharing prompt, and open a player that permits audio capture. Keep its original audio audible. Open **Details** to see the meter, which distinguishes zero audio, quiet input, stalled reads, and audible input. Wait for **AI ready**, the first pause-aware audio segment, and provider processing. Turn fast mode off before a new session for 3–6-second clips, longer context, and fewer requests.
6. The server currently has the owner's Gemini and Fish configuration. Live audio clips go to `/api/commentary`, which transcribes and translates with the pinned Gemini model. Enable **Voice** for Fish speech; captions continue if speech is unavailable. If the self-test passes but the source player supplies zero PCM, report that comparison rather than assuming the AI service failed.

**A real sports-app test is essential.** Android lets source apps block playback capture and hide overlays. Silence can also mean that nothing is playing. Aika does not bypass these controls. Locking the device can end MediaProjection; restart through a fresh sharing prompt. Stop other media audio before testing, since Android may supply other permitted media/game audio.

## Data and lifecycle

This native mode differs from desktop recognition: up to six seconds of captured PCM audio are sent to the backend and Gemini when configured. No screen images are captured. Without Gemini setup, the app does not upload captured audio. No provider keys are embedded in the APK. Live capture excludes Aika's UID and accepts media, game, and unknown audio usages permitted by Android. Synthesized speech uses the accessibility audio category, including phone TTS, so it is excluded from that filter. The self-test instead matches only Aika's UID and never uploads its audio.

Version 0.3.0 captures mono PCM at 44.1 kHz and resamples to the existing 16 kHz WAV API contract. This replaces the earlier 16 kHz capture assumption. It also requests default-display consent on Android 14 or later. These are compatibility changes, not proof that a particular player permits capture.

The earlier version 0.4.0 defaulted to three-second clips and displays collection duration plus caption-service time. Speech shows the time from its request to playback readiness. These are processing measurements, not a full audio/video synchronization measurement. Continuous speech can create up to 20 caption requests per minute instead of 10; actual requests are lower when audio is silent or a request is already in flight. Short clips can split phrases, so six-second mode remains available. Fish uses its supported `balanced` latency setting with the same free model.

Version 0.5.0 streams Fish PCM16LE at 24 kHz through both services into Android AudioTrack. Playback can begin on the first PCM bytes while synthesis continues. A new caption cancels and flushes older speech, disconnects its request, and replaces its pending task. Speech that has waited more than 10 seconds since caption display cannot start. First-audio timing measures request-to-playback submission, not hardware output latency.

Fast capture waits for 300 ms of quiet after at least 1.5 seconds and caps clips at 4 seconds. Context mode uses a 3-second minimum and 6-second cap. Requests are spaced at least 3 or 6 seconds apart, with one translation in flight. Audio continues accumulating within the bounded clip while waiting for that interval; hard-cap clips can still be skipped while AI is busy. Crowd noise can hide quiet gaps, so this energy heuristic does not guarantee linguistic sentence boundaries.

The new Dynamic Island-inspired overlay starts expanded near the top center. Tap the chevron or header to collapse; drag the header to move it. Marathi remains visible when compact. Details reveals capture diagnostics; the Stop × remains available. Prepared sample and self-test labels remain explicit. The UI respects display cutouts, screen bounds, rotation, and disabled system animations.

The overlay retains the original English sound. It does not change another app's volume or the phone's media volume. The owner chose to keep this cross-app limitation. A reliable Marathi-only integration needs control of the host player; global media mute can also silence Aika's speech on Android.

The user starts every session. A foreground notification stays visible, and Stop releases capture, MediaProjection, audio playback, network connections, and the overlay. The service does not restart itself after being killed and does not start at boot. One translation request can be in flight; later chunks are skipped while it is busy rather than queued indefinitely. Speech also avoids an accumulating queue.

## Build

The project uses Android framework views and Java with no third-party application libraries. `node build.mjs` uses the installed Android SDK and Android Studio JBR, compiles the code, produces dex, packages the APK, signs it with a disposable debug identity, verifies the signature, and copies it into the web download directory. Set `ANDROID_SDK_ROOT` and `JAVA_HOME` if their default locations differ.

Build output and the debug keystore stay under ignored `build/`. The public APK has a companion `.sha256` file. Source compilation and signature verification do not establish that audio capture works with a particular phone/player.

## Future Dream11 integration

The clean in-app integration would consume an authorized player audio/transcript feed and render the caption component inside the player. It would not require capturing another app or requesting draw-over-apps permission. No Dream11 integration has been performed or authorized by Dream11; this is a proposed reuse of the caption and speech pipeline.
