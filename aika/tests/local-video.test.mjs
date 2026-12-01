import test from 'node:test';
import assert from 'node:assert/strict';
import { LocalVideoSource } from '../web/local-video.js';

const tick = () => new Promise(resolve => setImmediate(resolve));
function harness(t, { moduleFailure = false } = {}) {
  const contexts = [], worklets = [], revoked = [], muteChanges = [];
  const video = { src: '', volume: 0.5, muted: false, ended: false, currentTime: 4,
    listeners: new Map(), plays: 0, dataset: {},
    addEventListener(name, fn) { this.listeners.set(name, fn); },
    removeEventListener(name, fn) { if (this.listeners.get(name) === fn) this.listeners.delete(name); },
    load() {}, pause() { this.paused = true; },
    play() { this.plays++; this.paused = false; this.listeners.get('play')?.(); return Promise.resolve(); },
    removeAttribute(name) { if (name === 'src') this.src = ''; } };
  const node = () => ({ connections: new Set(), connect(target) { this.connections.add(target); return target; },
    disconnect(target) { if (target) this.connections.delete(target); else this.connections.clear(); } });
  class Context {
    constructor() { contexts.push(this); this.destination = {}; this.gains = []; this.sourceCount = 0; this.resumes = 0; this.state = 'suspended';
      this.audioWorklet = { addModule: async () => { if (moduleFailure) { moduleFailure = false; throw new Error('module failed'); } } }; }
    createMediaElementSource(element) { assert.equal(element, video); this.sourceCount++; return this.source = node(); }
    createGain() { const gain = Object.assign(node(), { gain: { value: 1 } }); this.gains.push(gain); return gain; }
    resume() { this.resumes++; this.state = 'running'; return Promise.resolve(); }
    suspend() { this.suspended = true; this.state = 'suspended'; return Promise.resolve(); }
    close() { this.closed = true; this.state = 'closed'; return Promise.resolve(); }
  }
  class Worklet {
    constructor() { Object.assign(this, node()); this.port = {}; worklets.push(this); }
  }
  let sequence = 0;
  const player = new LocalVideoSource(video, { AudioContextImpl: Context, AudioWorkletNodeImpl: Worklet,
    urlImpl: { createObjectURL: () => `blob:video-${++sequence}`, revokeObjectURL: url => revoked.push(url) },
    onSourceMuteChange: value => muteChanges.push(value) });
  t.after(() => player.close());
  const file = { name: 'commentary.mp4', size: 1000, type: 'video/mp4' };
  return { player, video, contexts, worklets, revoked, muteChanges, file };
}

test('local video waits for translation readiness and captures before the muted original monitor', async t => {
  const { player, video, contexts, worklets, file } = harness(t);
  player.select(file); player.setMuted(true);
  let resolveReady; const chunks = [];
  const starting = player.start({ ready: new Promise(resolve => { resolveReady = resolve; }), onChunk: (...args) => chunks.push(args) });
  assert.equal(contexts[0].resumes, 1, 'Audio resumes during the initiating click');
  await tick(); assert.equal(video.plays, 0, 'Do not lose the beginning while connecting the live service');
  resolveReady(); assert.equal(await starting, true);
  const context = contexts[0], monitor = context.gains[0], capture = worklets[0];
  assert.equal(context.sourceCount, 1); assert.equal(monitor.gain.value, 0);
  assert.equal(context.source.connections.has(monitor), true); assert.equal(context.source.connections.has(capture), true);
  assert.equal(video.muted, false); assert.equal(video.volume, 1);
  const audio = new Float32Array([0.25, -0.25]);
  capture.port.onmessage({data:{type:'chunk',audio,sampleRate:48000}});
  assert.deepEqual(chunks, [[audio, 48000]], 'Muting the monitor leaves input samples unchanged');
  player.setMuted(false); assert.equal(monitor.gain.value, 1);
});

test('Stop disconnects capture, restores original sound and reuses the media graph on restart', async t => {
  const { player, video, contexts, worklets, file } = harness(t);
  player.select(file); let received = 0, ended = 0;
  await player.start({onChunk:()=>received++,onEnded:()=>ended++});
  const stale = worklets[0].port.onmessage;
  video.listeners.get('ended')(); assert.equal(ended, 1);
  player.stopCapture();
  assert.equal(contexts[0].gains[0].gain.value, 1);
  assert.equal(contexts[0].source.connections.has(worklets[0]), false);
  stale({data:{type:'chunk',audio:new Float32Array(10),sampleRate:16000}});
  assert.equal(received, 0, 'Late capture frames cannot resume stopped translation');
  player.setMuted(true); video.ended = true;
  await player.start({onChunk:()=>received++});
  assert.equal(contexts.length, 1); assert.equal(contexts[0].sourceCount, 1);
  assert.equal(video.currentTime, 0, 'An ended video can be replayed');
  assert.equal(contexts[0].gains[0].gain.value, 0);
});

test('clearing during pending setup prevents later playback and releases the selected file', async t => {
  const { player, video, contexts, revoked, file } = harness(t);
  player.select(file);
  let finish; const starting = player.start({ready:new Promise(resolve=>{finish=resolve;})});
  player.clear(); finish(); assert.equal(await starting, false);
  assert.equal(player.selected, false); assert.equal(video.src, ''); assert.equal(video.plays, 0);
  assert.deepEqual(revoked, ['blob:video-1']); assert.equal(contexts[0].suspended, true);
  player.select(file); await player.start();
  assert.equal(contexts[0].sourceCount, 1, 'Selecting another file does not bind the element twice');
  player.close(); assert.equal(contexts[0].closed, true); assert.equal(video.listeners.has('ended'), false);
});

test('invalid video selection keeps the current file and a failed worklet can retry', async t => {
  const { player, contexts, file } = harness(t, {moduleFailure:true});
  player.select(file);
  assert.throws(()=>player.select({name:'text.txt',type:'text/plain',size:10}),/video file/);
  assert.equal(player.selected, true);
  await assert.rejects(player.start(),/module failed/);
  assert.equal(await player.start(), true); assert.equal(contexts[0].sourceCount, 1);
});

test('a replacement video can play and Restore sound resumes its monitor without restarting capture', async t => {
  const { player, video, contexts, worklets, file } = harness(t);
  player.select(file); await player.start();
  const context = contexts[0];
  player.clear();
  assert.equal(context.state, 'suspended');
  player.select(file);
  assert.equal(context.state, 'suspended', 'Selecting a file must not autoplay it');
  const plays = video.plays, captures = worklets.length;
  player.setMuted(false);
  assert.equal(context.state, 'running', 'Restore sound resumes the routed original audio');
  assert.equal(context.gains[0].gain.value, 1);
  assert.equal(video.plays, plays, 'Restore sound does not start playback');
  assert.equal(worklets.length, captures); assert.equal(player.active, false);
  context.suspend();
  await video.play();
  assert.equal(context.state, 'running', 'Native Play also resumes an existing media graph');
  assert.equal(worklets.length, captures, 'Preview playback never restarts translation capture');
  player.close(); assert.equal(video.listeners.has('play'), false);
});

test('native player mute and volume affect only the original monitor during capture', async t => {
  const { player, video, contexts, muteChanges, file } = harness(t);
  player.select(file); await player.start();
  const monitor = contexts[0].gains[0];
  assert.equal(video.dataset.translating, 'true');
  video.volume = 0.25; video.listeners.get('volumechange')();
  assert.equal(video.volume, 1, 'The captured source keeps its full input level');
  assert.equal(monitor.gain.value, 0.25); assert.equal(player.muted, false);
  video.muted = true; video.listeners.get('volumechange')();
  assert.equal(video.muted, false, 'Native mute must not silence captured input');
  assert.equal(monitor.gain.value, 0); assert.equal(player.muted, true);
  player.setMuted(false); assert.equal(monitor.gain.value, 0.25);
  video.volume = 0; video.listeners.get('volumechange')();
  assert.equal(video.volume, 1); assert.equal(monitor.gain.value, 0); assert.equal(player.muted, true);
  player.setMuted(false); assert.equal(monitor.gain.value, 1, 'Restore sound also recovers a zero original volume');
  assert.deepEqual(muteChanges, [false, true, true]);
  video.listeners.get('volumechange')();
  assert.equal(muteChanges.length, 3, 'Normalization events cannot trigger a volume-change loop');
  video.volume = 0.25; video.listeners.get('volumechange')();
  player.stopCapture(); assert.equal(video.dataset.translating, undefined);
  assert.equal(video.volume, 0.25); assert.equal(monitor.gain.value, 1, 'Native source volume is restored without applying it twice');
  video.volume = 0.5; video.listeners.get('volumechange')();
  assert.equal(video.volume, 0.5, 'Native volume works normally after translation stops');
  player.close(); assert.equal(video.listeners.has('volumechange'), false);
});
