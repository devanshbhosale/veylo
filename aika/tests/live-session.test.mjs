import test from 'node:test';
import assert from 'node:assert/strict';
import vm from 'node:vm';
import { readFile } from 'node:fs/promises';
import { LiveSession } from '../web/live.js';
import { liveSetup, LIVE_TRANSLATION_MODEL, LIVE_WEBSOCKET_URL } from '../live-config.js';

const tick = () => new Promise(resolve => setImmediate(resolve));
const ticket = language => ({ token: 'auth_tokens/test-ephemeral', websocketUrl: LIVE_WEBSOCKET_URL, model: LIVE_TRANSLATION_MODEL, language,
  setup: liveSetup(language), expiresAt: new Date(Date.now() + 600000).toISOString(), newSessionExpiresAt: new Date(Date.now() + 60000).toISOString(),
  inputSampleRate: 16000, outputSampleRate: 24000, channels: 1, encoding: 'pcm_s16le' });

function harness(t, options = {}) {
  const contexts = [], sockets = [], events = { ready: 0, transcripts: [], failures: [], requests: [], fetchReceivers: [] };
  class AudioContextMock {
    constructor() { this.currentTime = 0; this.destination = {}; this.sources = []; this.gains = []; this.resumeCalls = 0; contexts.push(this); }
    resume() { this.resumeCalls++; return Promise.resolve(); }
    close() { this.closed = true; return Promise.resolve(); }
    createBuffer(_channels, length, sampleRate) { const samples = new Float32Array(length); return { getChannelData: () => samples, length, sampleRate, samples }; }
    createBufferSource() { const source = { connect(target) { this.target = target; }, disconnect() {}, start(at) { this.startedAt = at; }, stop() { this.stopped = true; } }; this.sources.push(source); return source; }
    createGain() { const gain = { gain: { value: 1 }, connect(target) { this.target = target; }, disconnect() { this.disconnected = true; } }; this.gains.push(gain); return gain; }
  }
  class WebSocketMock {
    constructor(url) { this.url = url; this.readyState = 0; this.bufferedAmount = 0; this.sent = []; this.listeners = {}; sockets.push(this); }
    addEventListener(name, callback) { (this.listeners[name] ||= []).push(callback); }
    emit(name, value = {}) { for (const callback of this.listeners[name] || []) callback(value); }
    send(value) { this.sent.push(JSON.parse(value)); }
    open() { this.readyState = 1; this.emit('open'); }
    message(value) { this.emit('message', { data: JSON.stringify(value) }); }
    close() { this.readyState = 3; this.closed = true; this.emit('close'); }
  }
  const session = new LiveSession({ language: options.language || 'mr', demoCode: 'test-demo-code-1234', volume: options.volume, AudioContextImpl: AudioContextMock, WebSocketImpl: WebSocketMock,
    fetchImpl: async function (...args) { events.fetchReceivers.push(this); events.requests.push(args); return options.fetchImpl ? options.fetchImpl(...args) : Response.json(ticket(options.language || 'mr')); },
    onReady: () => events.ready++, onTranscript: value => events.transcripts.push(value), onFailure: error => events.failures.push(error) });
  t.after(() => session.close());
  return { session, contexts, sockets, events };
}

async function ready(t, options) {
  const fixture = harness(t, options), pending = fixture.session.connect();
  assert.equal(fixture.contexts[0].resumeCalls, 1, 'Audio resume is called in the initial user activation');
  await tick(); const socket = fixture.sockets[0]; assert.ok(socket); socket.open(); socket.message({ setupComplete: {} }); await pending;
  return { ...fixture, socket, context: fixture.contexts[0] };
}
const audio = (frames = 2400) => ({ serverContent: { modelTurn: { parts: [{ inlineData: { mimeType: 'audio/pcm;rate=24000', data: Buffer.alloc(frames * 2).toString('base64') } }] } } });

test('live connection uses only constrained ephemeral access and sends the validated setup', async t => {
  const { session, socket, events } = await ready(t, { language: 'hi' });
  assert.equal(events.ready, 1);
  const request = JSON.parse(events.requests[0][1].body);
  assert.deepEqual(request, { language: 'hi', demoCode: 'test-demo-code-1234' });
  assert.equal(events.requests[0][0], '/api/live-token');
  assert.equal(events.fetchReceivers[0], globalThis, 'Browser fetch must keep the Window/global receiver');
  assert.equal(new URL(socket.url).searchParams.get('access_token'), 'auth_tokens/test-ephemeral');
  assert.equal(new URL(socket.url).searchParams.has('key'), false);
  assert.deepEqual(socket.sent[0], { setup: liveSetup('hi') });
  assert.equal(session.demoCode, '');
  assert.equal(socket.binaryType, 'arraybuffer');
});

test('Stop before a late token response cannot create a socket or keep audio resources', async t => {
  let finish;
  const { session, sockets, contexts } = harness(t, { fetchImpl: () => new Promise(resolve => { finish = resolve; }) });
  const pending = session.connect(); const rejected = assert.rejects(pending, { name: 'AbortError' });
  await tick(); await session.close(); finish(Response.json(ticket('mr'))); await rejected; await tick();
  assert.equal(sockets.length, 0); assert.equal(contexts[0].closed, true); assert.equal(session.demoCode, '');
});

test('a closed session ignores a late binary response and pending asynchronous Blob decode', async t => {
  const { session, socket, context, events } = await ready(t);
  let finishBlob;
  socket.emit('message', { data: { size: 128, text: () => new Promise(resolve => { finishBlob = resolve; }) } });
  await tick(); await session.close(); finishBlob(JSON.stringify(audio())); await session.receive;
  socket.message({ serverContent: { outputTranscription: { text: 'old words' } } }); await tick();
  assert.equal(context.sources.length, 0); assert.equal(events.transcripts.length, 0); assert.equal(events.failures.length, 0);
});

test('streaming transcripts assemble current fragments and completed phrases are replaced', async t => {
  const { session, socket, events } = await ready(t);
  socket.message({ serverContent: { inputTranscription: { text: 'Four runs.' }, outputTranscription: { text: 'चार ' } } });
  socket.message({ serverContent: { outputTranscription: { text: 'धावा.' }, turnComplete: true } }); await session.receive;
  assert.deepEqual(events.transcripts.at(-1), { english: 'Four runs.', translatedText: 'चार धावा.', complete: true, language: 'mr' });
  const frame = new TextEncoder().encode(JSON.stringify({ serverContent: { inputTranscription: { text: 'A single.' }, outputTranscription: { text: 'एक धाव.' } } }));
  socket.emit('message', { data: frame.buffer }); await session.receive;
  assert.equal(events.transcripts.at(-1).english, 'A single.'); assert.equal(events.transcripts.at(-1).translatedText, 'एक धाव.');
  assert.equal(session.nodes.size, 0, 'Caption fragments do not invent or replay speech');
});

test('mute cancels scheduled audio immediately and late pre-mute frames cannot resume after unmute', async t => {
  const { session, socket, context } = await ready(t);
  socket.message(audio()); await session.receive; assert.equal(context.sources.length, 1);
  let finishBlob;
  socket.emit('message', { data: { size: 128, text: () => new Promise(resolve => { finishBlob = resolve; }) } }); await tick();
  session.setMuted(true); assert.equal(context.sources[0].stopped, true); assert.equal(session.nodes.size, 0);
  session.setMuted(false); finishBlob(JSON.stringify(audio())); await session.receive;
  assert.equal(context.sources.length, 1, 'A delayed frame from before mute must not start after unmute');
  socket.message(audio()); await session.receive; assert.equal(context.sources.length, 2);
  session.setMuted(false); assert.notEqual(context.sources[1].stopped, true, 'Repeated false is idempotent');
});

test('voice volume changes current translated output independently of mute and input capture', async t => {
  const { session, socket, context } = await ready(t, { volume: 25 });
  socket.message(audio()); await session.receive;
  const source = context.sources[0], gain = context.gains[0];
  assert.equal(source.target, gain); assert.equal(gain.target, context.destination);
  assert.equal(gain.gain.value, 0.25);
  session.setVolume(0);
  assert.equal(gain.gain.value, 0); assert.equal(session.muted, false);
  assert.notEqual(source.stopped, true, 'Volume does not restart or replay buffered speech');
  assert.equal(session.sendPcm(new Float32Array(1600).fill(0.25), 16000), true);
  assert.equal(socket.sent.filter(value => value.realtimeInput?.audio).length, 1, 'Input continues at zero output volume');
  session.setVolume(70); assert.equal(gain.gain.value, 0.7);
  session.setMuted(true); session.setVolume(35); session.setMuted(false);
  assert.equal(gain.gain.value, 0.35); assert.equal(session.volume, 35);
  session.setVolume(Infinity); assert.equal(session.volume, 35);
  session.setVolume(120); assert.equal(gain.gain.value, 1);
  session.setVolume(-10); assert.equal(gain.gain.value, 0);
  await session.close(); assert.equal(gain.disconnected, true);
});

test('PCM sample boundaries survive odd fragments and invalid-rate output fails closed', async t => {
  const { session, socket, context, events } = await ready(t);
  const frame = bytes => ({ serverContent: { modelTurn: { parts: [{ inlineData: { mimeType: 'audio/pcm;rate=24000', data: Buffer.from(bytes).toString('base64') } }] } } });
  socket.message(frame([0])); socket.message(frame([64, 0, 128])); await session.receive;
  assert.equal(context.sources.length, 1);
  assert.equal(context.sources[0].buffer.samples[0], 0.5); assert.equal(context.sources[0].buffer.samples[1], -1);
  const wrong = audio(); wrong.serverContent.modelTurn.parts[0].inlineData.mimeType = 'audio/pcm;rate=16000';
  socket.message(wrong); await session.receive; assert.equal(session.closed, true); assert.equal(events.failures.length, 1);
});

test('audio output and upload backlog are bounded instead of accumulating stale work', async t => {
  const out = await ready(t); out.socket.message(audio(24000)); out.socket.message(audio(24000)); out.socket.message(audio(24000)); await out.session.receive;
  assert.equal(out.session.closed, true); assert.equal(out.events.failures.length, 1); assert.ok(out.context.sources.every(source => source.stopped));
  const input = await ready(t); input.socket.bufferedAmount = 65537;
  assert.equal(input.session.sendPcm(new Float32Array(1600), 16000), false); assert.equal(input.session.closed, true);
});

test('capture resamples to 100 ms PCM packets and endInput sends only its bounded remainder once', async t => {
  const { session, socket } = await ready(t);
  assert.equal(session.sendPcm(new Float32Array(4410).fill(0.25), 44100), true);
  let input = socket.sent.filter(value => value.realtimeInput?.audio);
  assert.equal(input.length, 1); const bytes = Buffer.from(input[0].realtimeInput.audio.data, 'base64');
  assert.equal(bytes.length, 3200); assert.equal(bytes.readInt16LE(0), 8192);
  session.sendPcm(new Float32Array(100), 16000); session.endInput(); session.endInput();
  input = socket.sent.filter(value => value.realtimeInput?.audio); assert.equal(input.length, 2); assert.equal(Buffer.from(input[1].realtimeInput.audio.data, 'base64').length, 200);
  assert.equal(socket.sent.filter(value => value.realtimeInput?.audioStreamEnd).length, 1);
  assert.equal(session.sendPcm(new Float32Array(1600), 16000), false);
});

test('bad credentials or an untrusted session ticket never reach a WebSocket', async t => {
  const denied = harness(t, { fetchImpl: async () => new Response('', { status: 401 }) });
  await assert.rejects(denied.session.connect(), /access code/); assert.equal(denied.sockets.length, 0);
  const wrong = ticket('mr'); wrong.websocketUrl = 'wss://untrusted.test';
  const untrusted = harness(t, { fetchImpl: async () => Response.json(wrong) });
  await assert.rejects(untrusted.session.connect(), /Invalid live session/); assert.equal(untrusted.sockets.length, 0);
});

test('token response size and parse failures never expose temporary credentials or open a socket', async t => {
  const tooLarge = harness(t, { fetchImpl: async () => new Response('x'.repeat(17000), { headers: { 'Content-Type': 'application/json' } }) });
  await assert.rejects(tooLarge.session.connect(), /Invalid live session response/); assert.equal(tooLarge.sockets.length, 0);
  const badJson = harness(t, { fetchImpl: async () => new Response('{"token":"secret-ephemeral" BROKEN') });
  await assert.rejects(badJson.session.connect(), error => !error.message.includes('secret-ephemeral') && /Invalid live session response/.test(error.message));
  assert.equal(badJson.sockets.length, 0);
});

test('live capture worklet averages channels and emits 100 ms chunks without overlap or output', async () => {
  let Capture; const messages = [];
  const source = await readFile(new URL('../web/live-worklet.js', import.meta.url), 'utf8');
  vm.runInNewContext(source, {
    sampleRate: 16000, Float32Array,
    AudioWorkletProcessor: class { constructor() { this.port = { postMessage: value => messages.push(value) }; } },
    registerProcessor: (name, value) => { assert.equal(name, 'aika-live-capture'); Capture = value; },
  });
  const processor = new Capture(), output = new Float32Array(128).fill(1);
  for (let i = 0; i < 25; i++) processor.process([[new Float32Array(128).fill(0.6), new Float32Array(128).fill(0.2)]], [[output]]);
  assert.equal(messages.length, 2); assert.equal(messages[0].audio.length, 1600); assert.equal(messages[1].audio.length, 1600);
  assert.ok(Math.abs(messages[0].audio[0] - 0.4) < 0.00001); assert.equal(processor.offset, 0); assert.ok(output.every(value => value === 0));
});
