# Veylo web companion

The browser companion provides three modes:

- **Try a sample** plays prepared captions labelled **Sample · not live**.
- **Translate sample audio** sends authored sample audio through Gemini Live Translate.
- **Start translating** captures a user-selected browser tab with audio. In desktop Chrome, **Mute original tab sound** requests local playback suppression. Veylo checks whether the browser applied it and keeps processing the captured audio.

Settings also lets users translate a video opened in Veylo. Its original audio has a separate mute control.

## Local setup

Use Node.js 22. Copy `.env.example` to `.env.local`. Set a Gemini API key, confirm the project has billing disabled, enable live translation, and enter a private demo access code. Keep `.env.local` out of Git.

```powershell
node scripts/dev.mjs --web
```

Open http://127.0.0.1:5173.

## Checks

```powershell
npm test
npm run build
```

The live page sends captured audio for translation. The demo access code is required for live sessions and is not saved by the app. Gemini provider credentials remain server-side.
