import test from 'node:test';
import assert from 'node:assert/strict';
import { createLiveTokenHandler } from '../api/live-token.js';
import { createConfigHandler } from '../api/config.js';
import { LIVE_LANGUAGES, LIVE_TRANSLATION_MODEL, LIVE_WEBSOCKET_URL, liveSetup } from '../live-config.js';

const env = { GEMINI_API_KEY: 'test-provider-key', GEMINI_FREE_TIER_CONFIRMED: 'true', LIVE_TRANSLATE_ENABLED: 'true', LIVE_DEMO_CODE: 'test-demo-code-1234' };
const payload = { language: 'mr', demoCode: env.LIVE_DEMO_CODE };
async function call(handler, body = payload, method = 'POST', headers = { 'content-type': 'application/json' }) {
  const res = { statusCode: 200, headers: {}, setHeader(key, value) { this.headers[key] = value; }, end(value) { this.body = JSON.parse(value); } };
  await handler({ method, body, headers }, res); return res;
}

test('live model/language config is fixed and unavailable unless explicitly configured', async () => {
  assert.equal(LIVE_LANGUAGES.length, 3);
  assert.ok(Object.isFrozen(LIVE_LANGUAGES) && LIVE_LANGUAGES.every(Object.isFrozen));
  for (const code of ['mr', 'hi', 'ta']) assert.equal(liveSetup(code).generationConfig.translationConfig.targetLanguageCode, code);
  assert.throws(() => liveSetup('arbitrary prompt'));
  const response = await call(createConfigHandler({ env: {}, fetchImpl: async () => { throw Error('unexpected provider call'); } }), undefined, 'GET');
  assert.equal(response.body.liveTranslation.enabled, false);
  assert.equal(response.body.liveTranslation.model, LIVE_TRANSLATION_MODEL);
  assert.equal(response.body.liveTranslation.requiresDemoCode, true);
  assert.equal(JSON.stringify(response.body).includes(env.LIVE_DEMO_CODE), false);
});

test('missing enablement, free-tier attestation or valid demo configuration cannot issue tokens', async () => {
  let calls = 0;
  for (const patch of [{ LIVE_TRANSLATE_ENABLED: 'false' }, { GEMINI_FREE_TIER_CONFIRMED: '' }, { GEMINI_API_KEY: '' }, { LIVE_DEMO_CODE: 'short' }]) {
    const response = await call(createLiveTokenHandler({ env: { ...env, ...patch }, fetchImpl: async () => { calls++; } }));
    assert.equal(response.statusCode, 503);
  }
  assert.equal(calls, 0);
});

test('invalid credentials, languages, methods and large bodies stop before provider access', async () => {
  let calls = 0;
  const handler = createLiveTokenHandler({ env, fetchImpl: async () => { calls++; } });
  for (const [body, status] of [[{ ...payload, demoCode: '' }, 401], [{ ...payload, demoCode: 'wrong-value' }, 401], [{ ...payload, demoCode: {} }, 401], [{ ...payload, language: 'fr' }, 400], [{ ...payload, excess: 'x'.repeat(2200) }, 413]]) {
    assert.equal((await call(handler, body)).statusCode, status);
  }
  assert.equal((await call(handler, payload, 'GET')).statusCode, 405);
  assert.equal((await call(handler, payload, 'POST', { 'content-type': 'text/plain' })).statusCode, 415);
  assert.equal(calls, 0);
});

test('issuance pins the raw REST setup, expires, and returns only the temporary credential', async () => {
  const at = Date.UTC(2026, 10, 1);
  let sent;
  const handler = createLiveTokenHandler({ env, now: () => at, fetchImpl: async (url, options) => {
    assert.equal(url, 'https://generativelanguage.googleapis.com/v1beta/auth_tokens');
    assert.equal(options.headers['x-goog-api-key'], env.GEMINI_API_KEY);
    sent = JSON.parse(options.body);
    assert.equal(sent.uses, 1);
    assert.equal(sent.bidiGenerateContentSetup.model, `models/${LIVE_TRANSLATION_MODEL}`);
    assert.deepEqual(sent.bidiGenerateContentSetup.generationConfig, { responseModalities: ['AUDIO'], translationConfig: { targetLanguageCode: 'hi', echoTargetLanguage: false } });
    assert.deepEqual(sent.bidiGenerateContentSetup.inputAudioTranscription, {});
    assert.deepEqual(sent.bidiGenerateContentSetup.outputAudioTranscription, {});
    assert.equal('liveConnectConstraints' in sent, false);
    assert.equal(options.redirect, 'error');
    return Response.json({ name: 'auth_tokens/temporary-test-token', untrustedExtra: env.GEMINI_API_KEY });
  } });
  const result = await call(handler, { language: 'hi', demoCode: env.LIVE_DEMO_CODE, model: 'paid-model', url: 'http://untrusted.test' });
  assert.equal(result.statusCode, 200);
  assert.equal(result.body.websocketUrl, LIVE_WEBSOCKET_URL);
  assert.match(result.body.websocketUrl, /BidiGenerateContentConstrained$/);
  assert.equal(result.body.token, 'auth_tokens/temporary-test-token');
  assert.equal(result.body.inputSampleRate, 16000); assert.equal(result.body.outputSampleRate, 24000);
  assert.equal(Date.parse(result.body.newSessionExpiresAt) - at, 60000);
  assert.equal(Date.parse(result.body.expiresAt) - at, 600000);
  assert.equal(result.headers['Cache-Control'], 'no-store');
  assert.equal(JSON.stringify(result.body).includes(env.GEMINI_API_KEY), false);
  assert.equal(JSON.stringify(result.body).includes(env.LIVE_DEMO_CODE), false);
});

test('demo issuance is bounded per instance and a concurrent request cannot race through', async () => {
  let at = 1000000, finish, calls = 0;
  const handler = createLiveTokenHandler({ env, now: () => at, fetchImpl: () => { calls++; return new Promise(resolve => { finish = resolve; }); } });
  const pending = call(handler);
  await new Promise(resolve => setImmediate(resolve));
  assert.equal((await call(handler)).statusCode, 429);
  finish(Response.json({ name: 'auth_tokens/first' })); assert.equal((await pending).statusCode, 200);
  for (let i = 0; i < 5; i++) { const next = call(handler); await new Promise(resolve => setImmediate(resolve)); finish(Response.json({ name: `auth_tokens/${i}` })); assert.equal((await next).statusCode, 200); }
  assert.equal((await call(handler)).statusCode, 429); assert.equal(calls, 6);
  at += 600000; const next = call(handler); await new Promise(resolve => setImmediate(resolve)); finish(Response.json({ name: 'auth_tokens/new-window' })); assert.equal((await next).statusCode, 200);
});

test('quota/auth/error replies are safe, bounded and never retry or switch models', async () => {
  for (const [status, expected] of [[429, 429], [403, 503], [500, 502]]) {
    let calls = 0;
    const handler = createLiveTokenHandler({ env, fetchImpl: async () => { calls++; return new Response(`credential:${env.GEMINI_API_KEY}`, { status }); } });
    const result = await call(handler); assert.equal(result.statusCode, expected); assert.equal(calls, 1);
    assert.equal(JSON.stringify(result.body).includes(env.GEMINI_API_KEY), false);
  }
  for (const output of [{ name: env.GEMINI_API_KEY }, { name: 'auth_tokens/bad value' }, { name: 'auth_tokens/' + 'x'.repeat(5000) }]) {
    assert.equal((await call(createLiveTokenHandler({ env, fetchImpl: async () => Response.json(output) }))).statusCode, 502);
  }
  assert.equal((await call(createLiveTokenHandler({ env, fetchImpl: async () => new Response('x'.repeat(20000)) }))).statusCode, 502);
});
