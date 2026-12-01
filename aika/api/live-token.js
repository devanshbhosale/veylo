import { createHash, timingSafeEqual } from 'node:crypto';
import { HttpError, optionalSecret, readBounded, readJson, requireMethod, sendError, sendJson } from '../server-common.js';
import { LIVE_LANGUAGES, LIVE_TRANSLATION_MODEL, LIVE_WEBSOCKET_URL, liveSetup, liveTranslationConfigured } from '../live-config.js';

const hash = value => createHash('sha256').update(value).digest();

export function createLiveTokenHandler({ env = process.env, fetchImpl = globalThis.fetch, now = Date.now } = {}) {
  // ponytail: this protects one demo instance; add a shared issuance limit before a public multi-user rollout.
  let windowStart = 0, issued = 0, inFlight = false;
  return async function liveToken(req, res) {
    let reserved = false;
    try {
      requireMethod(req, res, 'POST');
      const body = await readJson(req, 2048);
      if (!liveTranslationConfigured(env)) throw new HttpError(503, 'LIVE_NOT_CONFIGURED', 'Live translation is not enabled for this demo.');
      const demoCode = body.demoCode;
      if (typeof demoCode !== 'string' || demoCode.length > 128 || !timingSafeEqual(hash(demoCode), hash(env.LIVE_DEMO_CODE))) {
        throw new HttpError(401, 'DEMO_ACCESS_REQUIRED', 'Enter the demo access code to start live translation.');
      }
      const language = body.language;
      if (!LIVE_LANGUAGES.some(item => item.code === language)) throw new HttpError(400, 'UNSUPPORTED_LANGUAGE', 'Choose a supported demo language.');
      const requestedAt = now();
      if (requestedAt - windowStart >= 10 * 60000 || requestedAt < windowStart) { windowStart = requestedAt; issued = 0; }
      if (inFlight || issued >= 6) throw new HttpError(429, 'DEMO_SESSION_LIMIT', 'The demo session limit was reached. Wait before starting another session.');
      inFlight = true; reserved = true; issued++;
      const expiresAt = new Date(requestedAt + 10 * 60000).toISOString();
      const newSessionExpiresAt = new Date(requestedAt + 60000).toISOString();
      const setup = liveSetup(language);
      // Raw REST uses BidiGenerateContentSetup, unlike the SDK's liveConnectConstraints wrapper.
      const upstream = await fetchImpl('https://generativelanguage.googleapis.com/v1beta/auth_tokens', {
        method: 'POST', headers: { 'Content-Type': 'application/json', 'x-goog-api-key': optionalSecret(env.GEMINI_API_KEY) },
        redirect: 'error', signal: AbortSignal.timeout(8000),
        body: JSON.stringify({ uses: 1, expireTime: expiresAt, newSessionExpireTime: newSessionExpiresAt, bidiGenerateContentSetup: setup }),
      });
      if (!upstream.ok) {
        await upstream.body?.cancel();
        if (upstream.status === 429) throw new HttpError(429, 'LIVE_QUOTA_REACHED', 'Gemini free-tier quota was reached. No paid model was used.');
        if ([401, 403].includes(upstream.status)) throw new HttpError(503, 'LIVE_ACCESS_UNAVAILABLE', 'The demo project cannot start a live session.');
        throw new HttpError(502, 'LIVE_TOKEN_UNAVAILABLE', 'Live session setup is unavailable. Try again shortly.');
      }
      const token = JSON.parse((await readBounded(upstream, 16 * 1024)).toString());
      if (typeof token.name !== 'string' || !/^auth_tokens\/[\x21-\x7e]{1,4096}$/.test(token.name)) throw new HttpError(502, 'INVALID_LIVE_TOKEN', 'The live service returned an invalid session token.');
      res.setHeader('X-Content-Type-Options', 'nosniff');
      res.setHeader('Pragma', 'no-cache');
      sendJson(res, 200, {
        token: token.name, websocketUrl: LIVE_WEBSOCKET_URL, model: LIVE_TRANSLATION_MODEL,
        language, setup, expiresAt, newSessionExpiresAt,
        inputSampleRate: 16000, outputSampleRate: 24000, channels: 1, encoding: 'pcm_s16le',
      });
    } catch (error) { sendError(res, error); }
    finally { if (reserved) inFlight = false; }
  };
}

export default createLiveTokenHandler();
