# Veylo

Veylo translates live English audio into Marathi, Hindi, or Tamil. The primary app is native Android. A browser companion provides live tab sharing and translation of a video opened in Veylo.

Current Android app is version 0.8.1. The browser companion is live at https://veylo-demo.vercel.app.

The Android app uses Java and the Android SDK. The website uses HTML, CSS, and JavaScript. Small Node.js 22 serverless functions issue short-lived Gemini Live Translate credentials. The app sends no permanent Gemini key to the browser or APK.

## Web companion

Open [veylo-demo.vercel.app](https://veylo-demo.vercel.app). Choose a language and enter a demo access code in Settings to start live translation. You can also try the prepared sample without a code.

For local development, copy `aika/.env.example` to `aika/.env.local` and fill in the Gemini settings. Keep real values private. Then run:

```powershell
node aika/scripts/dev.mjs --web
```

Open http://127.0.0.1:5173. For desktop Chrome tab sharing, select the tab and enable **Share tab audio**. **Mute original tab sound** requests the browser to suppress local playback while sharing. The browser confirms whether suppression took effect. A video selected in Veylo has its own source mute and Restore sound controls.

## Android app

The Android 10+ app uses playback capture, MediaProjection, and a floating subtitle controller. Build a local debug APK with an installed Android SDK and Android Studio JBR:

```powershell
node aika-android/build.mjs
```

Build output and the debug signing key stay under the ignored `aika-android/build/` directory. The APK download artifacts are generated under `aika/web/downloads/`.

## Verification

```powershell
cd aika
npm test
npm run build
```

Android native assertion checks run as part of `node aika-android/build.mjs`. The disposable Android emulator smoke script is `aika-android/scripts/ui-polish-smoke.mjs`.
