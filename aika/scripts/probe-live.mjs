import { readFile, mkdir, writeFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { resolve } from 'node:path';
import { LIVE_TRANSLATION_MODEL, LIVE_WEBSOCKET_URL, LIVE_LANGUAGES, liveSetup } from '../live-config.js';

// Deliberately bounded real-provider test. Never logs credentials or stores speech audio.
const args = process.argv.slice(2);
const language = args.find(arg => arg.startsWith('--language='))?.slice(11) || 'mr';
if (!LIVE_LANGUAGES.some(item => item.code === language)) throw new Error('Use --language=mr, hi, or ta.');
if (!args.includes('--live')) {
  console.log('Dry run. Add --live to make one constrained token request and one <=15-second Live Translate session.');
  process.exit(0);
}
process.loadEnvFile(fileURLToPath(new URL('../.env.local', import.meta.url)));
if (!process.env.GEMINI_API_KEY || process.env.GEMINI_FREE_TIER_CONFIRMED !== 'true') throw new Error('A confirmed free-tier Gemini project is required.');
const output = fileURLToPath(new URL('../../test-results/', import.meta.url));
await mkdir(output, { recursive: true });
const report = { at: new Date().toISOString(), model: LIVE_TRANSLATION_MODEL, language, sourceKind: 'authored-synthetic-sample', tokenRequested: false, setupComplete: false, inputPcmBytes: 0, outputPcmBytes: 0, inputTranscript: '', outputTranscript: '', passed: false };
const setup = liveSetup(language);
const start = performance.now();
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

function pcm16k(wav) {
  if (wav.toString('ascii', 0, 4) !== 'RIFF' || wav.toString('ascii', 8, 12) !== 'WAVE') throw new Error('Invalid fixture');
  let rate, channels, bits, format, data;
  for (let at = 12; at + 8 <= wav.length;) {
    const size = wav.readUInt32LE(at + 4), end = at + 8 + size;
    if (end > wav.length) throw new Error('Invalid fixture length');
    if (wav.toString('ascii', at, at + 4) === 'fmt ') { format = wav.readUInt16LE(at + 8); channels = wav.readUInt16LE(at + 10); rate = wav.readUInt32LE(at + 12); bits = wav.readUInt16LE(at + 22); }
    if (wav.toString('ascii', at, at + 4) === 'data') data = wav.subarray(at + 8, end);
    at = end + (size % 2);
  }
  if (format !== 1 || bits !== 16 || ![1, 2].includes(channels) || !rate || !data) throw new Error('Use a PCM16 fixture');
  const length = Math.min(96000, Math.floor(data.length / (2 * channels) * 16000 / rate));
  const pcm = Buffer.alloc(length * 2);
  for (let i = 0; i < length; i++) {
    const source = Math.min(Math.floor(i * rate / 16000), data.length / (2 * channels) - 1);
    let value = 0; for (let channel = 0; channel < channels; channel++) value += data.readInt16LE((source * channels + channel) * 2) / channels;
    pcm.writeInt16LE(Math.round(value), i * 2);
  }
  return pcm;
}

try {
  const now = Date.now();
  const tokenResponse = await fetch('https://generativelanguage.googleapis.com/v1beta/auth_tokens', {
    method: 'POST', headers: { 'Content-Type': 'application/json', 'x-goog-api-key': process.env.GEMINI_API_KEY },
    redirect: 'error', signal: AbortSignal.timeout(8000),
    body: JSON.stringify({ uses: 1, expireTime: new Date(now + 10 * 60000).toISOString(), newSessionExpireTime: new Date(now + 60000).toISOString(), bidiGenerateContentSetup: setup }),
  });
  report.tokenRequested = true; report.tokenStatus = tokenResponse.status;
  if (!tokenResponse.ok) { report.failure = `TOKEN_HTTP_${tokenResponse.status}`; throw new Error('TOKEN_REQUEST_FAILED'); }
  const token = await tokenResponse.json();
  if (typeof token.name !== 'string' || token.name.length > 4096) throw new Error('INVALID_TOKEN');
  const url = new URL(LIVE_WEBSOCKET_URL); url.searchParams.set('access_token', token.name);
  const ws = new WebSocket(url); let finished = false;
  const fixture = pcm16k(await readFile(fileURLToPath(new URL('../web/assets/sample-4.wav', import.meta.url))));
  await new Promise((resolveSession, reject) => {
    let timer;
    const finish = error => { if (finished) return; finished = true; clearTimeout(timer); try { ws.close(); } catch {} if (error) reject(error); else resolveSession(); };
    timer = setTimeout(() => finish(), 15000);
    ws.addEventListener('open', () => { report.openMs = Math.round(performance.now() - start); ws.send(JSON.stringify({ setup })); });
    ws.addEventListener('error', () => finish(new Error('WEBSOCKET_FAILED')));
    ws.addEventListener('close', event => { report.closeCode = event.code; report.closeReason = String(event.reason || '').replaceAll(process.env.GEMINI_API_KEY, '[redacted]').replaceAll(token.name, '[redacted]').slice(0, 500); if (!finished) finish(); });
    ws.addEventListener('message', async event => {
      try {
        const text = typeof event.data === 'string' ? event.data : await event.data.text();
        const message = JSON.parse(text);
        if (message.error) { report.providerErrorCode = message.error.code; finish(new Error('PROVIDER_ERROR')); return; }
        if (message.setupComplete && !report.setupComplete) {
          report.setupComplete = true; report.setupMs = Math.round(performance.now() - start);
          for (let offset = 0; offset < fixture.length && !finished; offset += 3200) {
            ws.send(JSON.stringify({ realtimeInput: { audio: { mimeType: 'audio/pcm;rate=16000', data: fixture.subarray(offset, offset + 3200).toString('base64') } } }));
            report.inputPcmBytes += Math.min(3200, fixture.length - offset); await sleep(100);
          }
          for (let i = 0; i < 15 && !finished; i++) { ws.send(JSON.stringify({ realtimeInput: { audio: { mimeType: 'audio/pcm;rate=16000', data: Buffer.alloc(3200).toString('base64') } } })); await sleep(100); }
          if (!finished) ws.send(JSON.stringify({ realtimeInput: { audioStreamEnd: true } }));
        }
        const content = message.serverContent;
        if (content?.inputTranscription?.text) report.inputTranscript = (report.inputTranscript + content.inputTranscription.text).slice(-2000);
        if (content?.outputTranscription?.text) report.outputTranscript = (report.outputTranscript + content.outputTranscription.text).slice(-2000);
        for (const part of content?.modelTurn?.parts || []) if (part.inlineData?.data) {
          if (!report.firstAudioMs) report.firstAudioMs = Math.round(performance.now() - start);
          report.outputPcmBytes += Buffer.from(part.inlineData.data, 'base64').length;
        }
      } catch { finish(new Error('INVALID_SESSION_RESPONSE')); }
    });
  });
  report.passed = report.setupComplete && report.outputPcmBytes > 0 && Boolean(report.outputTranscript);
  if (!report.passed && !report.failure) report.failure = 'NO_TRANSLATED_AUDIO_AND_TRANSCRIPT';
} catch (error) { if (!report.failure) report.failure = ['TOKEN_REQUEST_FAILED', 'INVALID_TOKEN', 'WEBSOCKET_FAILED', 'PROVIDER_ERROR', 'INVALID_SESSION_RESPONSE'].includes(error.message) ? error.message : error.name; }
report.elapsedMs = Math.round(performance.now() - start);
await writeFile(resolve(output, `live-translate-probe-${language}.json`), JSON.stringify(report, null, 2) + '\n');
console.log(JSON.stringify(report, null, 2));
if (!report.passed) process.exitCode = 1;
