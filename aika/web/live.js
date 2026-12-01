import { resampleMono } from './pipeline.js';

const MODEL = 'gemini-3.5-live-translate-preview';
const SOCKET_URL = 'wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContentConstrained';
const LANGUAGES = new Set(['mr', 'hi', 'ta']);
const MAX_QUEUED_AUDIO_SECONDS = 3;
const MAX_SOCKET_BACKLOG = 64 * 1024;
const MAX_MESSAGE_BYTES = 1024 * 1024;
const PCM_RATE = 24000;

/** One memory-only translated audio stream. Capture ownership stays with the caller. */
export class LiveSession {
  constructor({ language = 'mr', demoCode = '', volume = 100, onTranscript = () => {}, onStatus = () => {}, onFailure = () => {}, onReady = () => {},
    fetchImpl = globalThis.fetch, WebSocketImpl = globalThis.WebSocket, AudioContextImpl = globalThis.AudioContext || globalThis.webkitAudioContext } = {}) {
    if (!LANGUAGES.has(language)) throw new Error('Choose a supported demo language.');
    this.language = language; this.demoCode = demoCode;
    this.callbacks = { onTranscript, onStatus, onFailure, onReady };
    this.fetchImpl = fetchImpl.bind(globalThis); this.WebSocketImpl = WebSocketImpl; this.AudioContextImpl = AudioContextImpl;
    this.closed = false; this.ready = false; this.muted = false; this.revision = 0; this.audioRevision = 0; this.inputEnded = false;
    this.socket = null; this.context = null; this.abort = null; this.nodes = new Set();
    this.volume = 100; this.outputGain = null; this.setVolume(volume);
    this.input = new Float32Array(1600); this.inputOffset = 0; this.carry = -1; this.nextAudioAt = 0;
    this.english = ''; this.translatedText = ''; this.phraseComplete = false;
    this.receive = Promise.resolve(); this.pendingMessages = 0; this.pendingMessageBytes = 0;
  }

  connect() {
    if (this.closed) return Promise.reject(new DOMException('Live session closed.', 'AbortError'));
    if (this.connecting) return this.connecting;
    if (!this.AudioContextImpl || !this.WebSocketImpl) return Promise.reject(new Error('This browser does not support live audio.'));
    const revision = this.revision;
    // Creation and resume happen before the first await so the button's user activation is retained.
    this.context = new this.AudioContextImpl({ latencyHint: 'interactive' });
    this.outputGain = this.context.createGain();
    this.outputGain.gain.value = this.volume / 100;
    this.outputGain.connect(this.context.destination);
    let resumed;
    try { resumed = this.context.resume(); } catch { resumed = Promise.reject(new Error('Audio could not start. Tap Start again.')); }
    this.abort = new AbortController();
    this.connecting = new Promise((resolve, reject) => { this.resolveConnect = resolve; this.rejectConnect = reject; });
    this.connectionTimer = setTimeout(() => this.fail(new Error('Live translation did not become ready. Try again.')), 20000);
    this.callbacks.onStatus('Connecting live translation…');
    void this.start(resumed, revision);
    return this.connecting;
  }

  current(revision) { return !this.closed && revision === this.revision; }

  async start(resumed, revision) {
    try {
      await resumed;
      if (!this.current(revision)) return;
      const body = JSON.stringify({ language: this.language, demoCode: this.demoCode });
      this.demoCode = '';
      const response = await this.fetchImpl('/api/live-token', {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, body,
        signal: this.abort.signal, cache: 'no-store', redirect: 'error',
      });
      if (!this.current(revision)) { await response.body?.cancel(); return; }
      if (!response.ok) {
        await response.body?.cancel();
        throw new Error(response.status === 401 ? 'The demo access code was not accepted.' : response.status === 429
          ? 'Free demo quota reached. Stop and try again later.' : response.status === 503
            ? 'Live translation is not enabled for this demo.' : 'The live session could not be started.');
      }
      if (Number(response.headers?.get('content-length')) > 16384) throw new Error('Invalid live session response.');
      const ticket = await this.readTicket(response);
      if (!this.current(revision)) return;
      const expires = Date.parse(ticket.expiresAt), remaining = expires - Date.now();
      const setup = ticket.setup;
      if (ticket.websocketUrl !== SOCKET_URL || ticket.model !== MODEL || ticket.language !== this.language
        || typeof ticket.token !== 'string' || !/^auth_tokens\/[\x21-\x7e]{1,4096}$/.test(ticket.token)
        || ticket.inputSampleRate !== 16000 || ticket.outputSampleRate !== PCM_RATE || ticket.channels !== 1 || ticket.encoding !== 'pcm_s16le'
        || remaining <= 0 || remaining > 11 * 60000 || !Number.isFinite(remaining)
        || setup?.model !== `models/${MODEL}` || setup?.generationConfig?.translationConfig?.targetLanguageCode !== this.language
        || setup?.generationConfig?.translationConfig?.echoTargetLanguage !== false
        || JSON.stringify(setup.generationConfig.responseModalities) !== '["AUDIO"]'
        || !setup.inputAudioTranscription || !setup.outputAudioTranscription) throw new Error('Invalid live session response.');
      const url = new URL(SOCKET_URL); url.searchParams.set('access_token', ticket.token);
      let socket;
      try { socket = new this.WebSocketImpl(url.href); } catch { throw new Error('The secure live connection could not be opened.'); }
      this.socket = socket; socket.binaryType = 'arraybuffer';
      this.expiryTimer = setTimeout(() => this.fail(new Error('The live session expired. Start again to continue.')), remaining);
      socket.addEventListener('open', () => { if (this.current(revision) && this.socket === socket) try { socket.send(JSON.stringify({ setup })); } catch { this.fail(new Error('The live session setup could not be sent.')); } });
      socket.addEventListener('message', event => { if (this.current(revision) && this.socket === socket) this.queueMessage(event.data, revision); });
      socket.addEventListener('error', () => { if (this.current(revision)) this.fail(new Error('The live connection failed. Check your connection and restart.')); });
      socket.addEventListener('close', event => { if (this.current(revision)) this.fail(new Error(/quota|RESOURCE_EXHAUSTED/i.test(String(event.reason || '').slice(0, 500))
        ? 'Free demo quota reached. Stop and try again later.' : 'The live connection ended. Start again to continue.')); });
    } catch (error) { if (this.current(revision)) this.fail(error instanceof SyntaxError ? new Error('Invalid live session response.') : error instanceof Error ? error : new Error('Live translation is unavailable.')); }
  }

  async readTicket(response) {
    const reader = response.body?.getReader?.();
    if (!reader) throw new Error('Invalid live session response.');
    const chunks = []; let size = 0;
    try {
      while (true) {
        const { value, done } = await reader.read(); if (done) break;
        size += value.byteLength;
        if (size > 16384) { await reader.cancel(); throw new Error('Invalid live session response.'); }
        chunks.push(value);
      }
    } finally { reader.releaseLock(); }
    const bytes = new Uint8Array(size); let offset = 0;
    for (const chunk of chunks) { bytes.set(chunk, offset); offset += chunk.length; }
    return JSON.parse(new TextDecoder().decode(bytes));
  }

  queueMessage(data, revision) {
    const audioRevision = this.audioRevision;
    const bytes = typeof data === 'string' ? data.length * 2 : data?.byteLength ?? data?.size;
    if (!Number.isFinite(bytes) || bytes > MAX_MESSAGE_BYTES || this.pendingMessages >= 16 || this.pendingMessageBytes + bytes > 2 * MAX_MESSAGE_BYTES) {
      this.fail(new Error('Live translation fell behind. Restart to return to current commentary.')); return;
    }
    this.pendingMessages++; this.pendingMessageBytes += bytes;
    this.receive = this.receive.then(async () => {
      if (!this.current(revision)) return;
      let text;
      if (typeof data === 'string') text = data;
      else if (data instanceof ArrayBuffer) text = new TextDecoder().decode(data);
      else if (ArrayBuffer.isView(data)) text = new TextDecoder().decode(data);
      else if (typeof data?.text === 'function') text = await data.text();
      else throw new Error('Invalid live session response.');
      if (this.current(revision)) this.handleMessage(JSON.parse(text), audioRevision);
    }).catch(() => { if (this.current(revision)) this.fail(new Error('The live service returned an invalid response.')); })
      .finally(() => { this.pendingMessages = Math.max(0, this.pendingMessages - 1); this.pendingMessageBytes = Math.max(0, this.pendingMessageBytes - bytes); });
  }

  handleMessage(message, audioRevision = this.audioRevision) {
    if (message.error) { this.fail(new Error(message.error.code === 429 ? 'Free demo quota reached. Stop and try again later.' : 'Live translation is unavailable. Start again.')); return; }
    if (message.goAway) { this.fail(new Error('The live connection is ending. Start again to continue.')); return; }
    if (message.setupComplete && !this.ready) {
      this.ready = true; clearTimeout(this.connectionTimer); this.resolveConnect?.(this); this.resolveConnect = this.rejectConnect = null;
      this.callbacks.onStatus('Live translation ready.'); this.callbacks.onReady();
    }
    const content = message.serverContent;
    if (!content) return;
    if (content.interrupted) { this.flushAudio(); audioRevision = this.audioRevision; this.english = ''; this.translatedText = ''; this.phraseComplete = false; }
    const english = content.inputTranscription?.text, translated = content.outputTranscription?.text;
    if (typeof english === 'string' || typeof translated === 'string') {
      if (this.phraseComplete) { this.english = ''; this.translatedText = ''; this.phraseComplete = false; }
      if (typeof english === 'string') this.english = this.appendTranscript(this.english, english);
      if (typeof translated === 'string') this.translatedText = this.appendTranscript(this.translatedText, translated);
    }
    const complete = Boolean(content.turnComplete || content.outputTranscription?.finished);
    if (typeof english === 'string' || typeof translated === 'string' || complete || content.interrupted) {
      this.callbacks.onTranscript({ english: this.english, translatedText: this.translatedText, complete, language: this.language });
      if (complete) this.phraseComplete = true;
    }
    for (const part of content.modelTurn?.parts || []) if (part.inlineData?.data && audioRevision === this.audioRevision) this.enqueueAudio(part.inlineData.data, part.inlineData.mimeType);
    if (complete && this.carry !== -1) throw new Error('Incomplete PCM audio.');
  }

  appendTranscript(before, fragment) {
    const next = before && fragment.startsWith(before) ? fragment : before + fragment;
    if (next.length > 2000) throw new Error('Live caption exceeded the phrase limit.');
    return next;
  }

  enqueueAudio(base64, mimeType) {
    if (this.closed || this.muted || !this.context) return;
    const rate = /rate\s*=\s*(\d+)/i.exec(mimeType || '');
    if (typeof base64 !== 'string' || base64.length > PCM_RATE * 2 * MAX_QUEUED_AUDIO_SECONDS * 4 / 3 + 4
      || !/^[A-Za-z0-9+/]*={0,2}$/.test(base64)
      || !/^audio\/pcm(?:\s*;|$)/i.test(mimeType || '') || (rate && Number(rate[1]) !== PCM_RATE)) throw new Error('Invalid PCM output.');
    const decoded = atob(base64), bytes = new Uint8Array(decoded.length + (this.carry >= 0 ? 1 : 0));
    let offset = 0; if (this.carry >= 0) bytes[offset++] = this.carry;
    for (let i = 0; i < decoded.length; i++) bytes[offset + i] = decoded.charCodeAt(i);
    const length = Math.floor(bytes.length / 2); this.carry = bytes.length % 2 ? bytes[bytes.length - 1] : -1;
    if (!length) return;
    const start = Math.max(this.context.currentTime + 0.02, this.nextAudioAt), duration = length / PCM_RATE;
    if (start + duration - this.context.currentTime > MAX_QUEUED_AUDIO_SECONDS) { this.fail(new Error('Translated audio fell behind. Restart to return to current commentary.')); return; }
    const buffer = this.context.createBuffer(1, length, PCM_RATE), samples = buffer.getChannelData(0), view = new DataView(bytes.buffer);
    for (let i = 0; i < length; i++) samples[i] = view.getInt16(i * 2, true) / 32768;
    const source = this.context.createBufferSource(); source.buffer = buffer; source.connect(this.outputGain);
    source.onended = () => { this.nodes.delete(source); source.disconnect(); };
    this.nodes.add(source); this.nextAudioAt = start + duration; source.start(start);
  }

  sendPcm(audio, sampleRate) {
    if (!this.ready || this.closed || this.inputEnded || this.socket?.readyState !== 1) return false;
    if (!(audio instanceof Float32Array) || !Number.isFinite(sampleRate) || sampleRate < 8000 || sampleRate > 192000 || audio.length > sampleRate) {
      this.fail(new Error('Invalid live capture audio.')); return false;
    }
    if (this.socket.bufferedAmount > MAX_SOCKET_BACKLOG) { this.fail(new Error('Audio upload fell behind. Restart to return to current commentary.')); return false; }
    const pcm = resampleMono(audio, sampleRate, 16000);
    for (let i = 0; i < pcm.length; i++) {
      this.input[this.inputOffset++] = pcm[i];
      if (this.inputOffset === this.input.length) { this.sendInput(this.input); this.inputOffset = 0; if (this.closed) return false; }
    }
    return true;
  }

  sendInput(samples) {
    if (this.closed || !this.ready || this.socket?.readyState !== 1) return;
    if (this.socket.bufferedAmount > MAX_SOCKET_BACKLOG) { this.fail(new Error('Audio upload fell behind. Restart to return to current commentary.')); return; }
    const bytes = new Uint8Array(samples.length * 2), view = new DataView(bytes.buffer);
    for (let i = 0; i < samples.length; i++) { const sample = Number.isFinite(samples[i]) ? Math.max(-1, Math.min(1, samples[i])) : 0; view.setInt16(i * 2, Math.max(-32768, Math.min(32767, Math.round(sample * 32768))), true); }
    let binary = ''; for (const byte of bytes) binary += String.fromCharCode(byte);
    try { this.socket.send(JSON.stringify({ realtimeInput: { audio: { mimeType: 'audio/pcm;rate=16000', data: btoa(binary) } } })); }
    catch { this.fail(new Error('Audio upload ended. Start again to continue.')); }
  }

  endInput() {
    if (!this.ready || this.closed || this.inputEnded || this.socket?.readyState !== 1) return;
    if (this.inputOffset) { this.sendInput(this.input.subarray(0, this.inputOffset)); this.inputOffset = 0; }
    this.inputEnded = true;
    if (!this.closed) try { this.socket.send(JSON.stringify({ realtimeInput: { audioStreamEnd: true } })); } catch { this.fail(new Error('Audio upload ended. Start again to continue.')); }
  }

  setMuted(value) { const muted = Boolean(value); if (muted === this.muted) return; this.muted = muted; this.flushAudio(); }
  setVolume(value) {
    const percent = Number(value);
    if (!Number.isFinite(percent)) return;
    this.volume = Math.max(0, Math.min(100, Math.round(percent)));
    if (this.outputGain) this.outputGain.gain.value = this.volume / 100;
  }
  flushAudio() {
    this.audioRevision++;
    for (const source of this.nodes) { source.onended = null; try { source.stop(); source.disconnect(); } catch {} }
    this.nodes.clear(); this.nextAudioAt = this.context?.currentTime || 0; this.carry = -1;
  }

  fail(error) {
    if (this.closed) return;
    const safe = error instanceof Error ? error : new Error('Live translation is unavailable.');
    const reject = this.rejectConnect; this.rejectConnect = this.resolveConnect = null;
    void this.close(); reject?.(safe); this.callbacks.onFailure(safe);
  }

  close() {
    if (this.closed) return Promise.resolve();
    this.closed = true; this.ready = false; this.revision++; this.demoCode = '';
    clearTimeout(this.connectionTimer); clearTimeout(this.expiryTimer); this.abort?.abort(); this.abort = null;
    this.flushAudio(); this.input.fill(0); this.inputOffset = 0; this.english = this.translatedText = ''; this.phraseComplete = false;
    try { this.outputGain?.disconnect(); } catch {}
    this.outputGain = null;
    const reject = this.rejectConnect; this.rejectConnect = this.resolveConnect = null;
    reject?.(new DOMException('Live session closed.', 'AbortError'));
    const socket = this.socket; this.socket = null; try { socket?.close(); } catch {}
    const context = this.context; this.context = null;
    try { return Promise.resolve(context?.close()).catch(() => {}); } catch { return Promise.resolve(); }
  }
}

export function createLiveSession(options) { return new LiveSession(options); }
