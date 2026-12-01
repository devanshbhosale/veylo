import test from 'node:test';
import assert from 'node:assert/strict';
import { createCaptionOverlay } from '../web/overlay.js';

class FakeTarget {
  listeners = new Map();
  addEventListener(type, callback) { if (!this.listeners.has(type)) this.listeners.set(type, new Set()); this.listeners.get(type).add(callback); }
  removeEventListener(type, callback) { this.listeners.get(type)?.delete(callback); }
  emit(type, fields = {}) { for (const callback of [...(this.listeners.get(type) || [])]) callback({ target: this, preventDefault() {}, stopPropagation() {}, ...fields }); }
}
class FakeElement extends FakeTarget {
  constructor(tag, document) { super(); this.tagName = tag; this.ownerDocument = document; this.children = []; this.dataset = {}; this.style = {}; this.attributes = {}; this.textContent = ''; this.offsetWidth = 280; this.offsetHeight = 330; }
  append(...children) { for (const child of children) { child.parent = this; this.children.push(child); } }
  remove() { if (this.parent) { this.parent.children = this.parent.children.filter(child => child !== this); this.parent = null; } }
  setAttribute(name, value) { this.attributes[name] = String(value); }
  focus() { this.ownerDocument.activeElement = this; }
  contains(target) { return target === this || this.children.some(child => child.contains(target)); }
  matches() { return Boolean(this.focusVisible || (this.tagName === 'select' && this.ownerDocument.activeElement === this)); }
  getBoundingClientRect() { const left = parseFloat(this.style.left) || 380, top = parseFloat(this.style.top) || 240; return { left, top, bottom: top + 48, width: 48, height: 48 }; }
  get isConnected() { return this === this.ownerDocument.body || this === this.ownerDocument.head || Boolean(this.parent?.isConnected); }
}
function fakeWindow() {
  const target = new FakeTarget();
  const document = new FakeTarget();
  Object.assign(document, { createElement(tag) { return new FakeElement(tag, document); }, documentElement: {}, title: '' });
  document.head = new FakeElement('head', document); document.body = new FakeElement('body', document); document.activeElement = document.body;
  Object.assign(target, { document, innerWidth: 480, innerHeight: 640, location: { href: 'https://aika.example/' }, closed: false, focus() {}, close() { this.closed = true; this.emit('pagehide'); } });
  return target;
}
function environment(context, opener = fakeWindow()) {
  const oldWindow = globalThis.window, oldDocument = globalThis.document;
  globalThis.window = opener; globalThis.document = opener.document;
  context.after(() => { if (oldWindow === undefined) delete globalThis.window; else globalThis.window = oldWindow; if (oldDocument === undefined) delete globalThis.document; else globalThis.document = oldDocument; });
  return opener;
}
function descendants(node) { return [node, ...node.children.flatMap(descendants)]; }
function textOf(node) { return descendants(node).map(child => child.textContent).join(' '); }
function find(node, predicate) { return descendants(node).find(predicate); }
const byLabel = (root, label) => find(root, node => node.attributes['aria-label'] === label);
const byClass = (root, className) => find(root, node => node.className === className);

 test('inline preview keeps text-only captions while controls are closed and safely renders untrusted text', async context => {
  const opener = environment(context);
  const overlay = createCaptionOverlay({ onReplay() {}, onVoiceToggle() {} });
  overlay.update({ caption: { english: '<img src=x onerror=alert(1)>', marathi: 'चार धावा!', kind: 'prepared' }, voiceEnabled: true });
  assert.equal(await overlay.open(), 'inline');
  const root = opener.document.body.children[0], pane = byClass(root, 'aika-caption-pane'), panel = byLabel(root, 'Veylo controls');
  assert.equal(root.dataset.position, 'bottom'); assert.equal(root.dataset.collapsed, 'true'); assert.equal(panel.hidden, true); assert.equal(pane.hidden, false);
  assert.match(textOf(pane), /Prepared sample/); assert.match(textOf(pane), /चार धावा!/);
  assert.equal(find(pane, node => node.className === 'aika-overlay-english'), undefined, 'Original English must not occupy the normal watching view');
  assert.match(textOf(root), /<img src=x onerror=alert\(1\)>/); assert.equal(find(root, node => node.tagName === 'img'), undefined);
  assert.match(textOf(root), /In-page preview/); assert.match(textOf(root), /stays inside Veylo/);
  byLabel(root, 'Open Veylo controls').emit('click'); assert.equal(panel.hidden, false);
  find(root, node => node.textContent === 'English & details').emit('click');
  const position = find(root, node => node.textContent === 'Move captions to top'); position.emit('click'); assert.equal(root.dataset.position, 'top'); position.emit('click'); assert.equal(root.dataset.position, 'bottom');
  root.emit('keydown', { key: 'Escape' }); assert.equal(panel.hidden, true); assert.equal(pane.hidden, false);
  root.emit('keydown', { key: 'Escape' }); assert.equal(overlay.mode, null); assert.equal(opener.document.body.children.length, 0); assert.equal(opener.document.head.children.length, 0);
  overlay.destroy();
});

test('voice and caption controls remain independent and Stop clears content and closes the preview', async context => {
  const opener = environment(context); const voices = []; let stopped = 0, replayed = 0;
  const overlay = createCaptionOverlay({ onStop: () => stopped++, onReplay: () => replayed++, onVoiceToggle: enabled => voices.push(enabled) });
  overlay.update({ caption: { translatedText: 'बाद नाही.', english: 'Not out.', language: 'mr', kind: 'prepared' }, voiceEnabled: true });
  await overlay.open({ preferFloating: false }); const root = opener.document.body.children[0], pane = byClass(root, 'aika-caption-pane');
  byLabel(root, 'Open Veylo controls').emit('click'); find(root, node => node.textContent === 'Replay sample').emit('click');
  const voice = byLabel(root, 'Play translated audio'), captions = byLabel(root, 'Show translated captions');
  voice.checked = false; voice.emit('change'); assert.deepEqual(voices, [false]); assert.equal(pane.hidden, false);
  captions.checked = false; captions.emit('change'); assert.equal(pane.hidden, false, 'Prepared sample identity stays visible'); assert.equal(byClass(root, 'aika-overlay-caption').hidden, true); assert.equal(voice.checked, false);
  captions.checked = true; captions.emit('change'); assert.equal(pane.hidden, false); assert.equal(voice.checked, false); assert.match(textOf(pane), /बाद नाही/);
  find(root, node => node.textContent === 'Stop translating').emit('click'); assert.equal(stopped, 1); assert.equal(replayed, 1); assert.equal(overlay.mode, null);
  await overlay.open({ preferFloating: false }); assert.doesNotMatch(textOf(opener.document.body), /बाद नाही|Not out\./); overlay.destroy();
});

test('language changes clear old captions and a disabled selector cannot relabel authored translations', async context => {
  const opener = environment(context); const changes = [];
  const overlay = createCaptionOverlay({ onLanguageChange: value => changes.push(value) });
  overlay.update({ caption: { translatedText: 'चार धावा.', english: 'Four runs.', language: 'mr', kind: 'live' }, connection: { active: true } });
  await overlay.open({ preferFloating: false }); const root = opener.document.body.children[0], select = byLabel(root, 'Translation language');
  assert.equal(select.disabled, false); select.value = 'hi'; select.emit('change'); assert.deepEqual(changes, ['hi']);
  assert.equal(byClass(root, 'aika-caption-pane').hidden, true); assert.doesNotMatch(textOf(root), /चार धावा\.|Four runs\./);
  overlay.update({ language: 'hi', caption: { translatedText: 'चार रन।', english: 'Four runs.', language: 'hi', kind: 'live' } });
  assert.equal(byClass(root, 'aika-overlay-caption').lang, 'hi'); assert.match(textOf(root), /चार रन/);
  overlay.update({ caption: { translatedText: 'तयार नमुना.', language: 'mr', kind: 'prepared' } }); assert.equal(select.disabled, true);
  select.value = 'ta'; select.emit('change'); assert.deepEqual(changes, ['hi']); assert.equal(byClass(root, 'aika-overlay-caption').lang, 'mr');
  overlay.destroy();
});

test('language is disabled unless its actual translation callback is supplied', async context => {
  const opener = environment(context); const overlay = createCaptionOverlay(); await overlay.open({ preferFloating: false });
  const root = opener.document.body.children[0], select = byLabel(root, 'Translation language'); assert.equal(select.disabled, true);
  select.value = 'ta'; select.emit('change'); assert.equal(byClass(root, 'aika-overlay-caption').lang, 'mr'); overlay.destroy();
});

test('overlay shares volume, subtitle style and source controls without changing voice state', async context => {
  const opener = environment(context); const changes = [];
  const overlay = createCaptionOverlay({
    onVoiceVolumeChange: value => changes.push(['volume', value]),
    onSubtitlesToggle: value => changes.push(['subtitles', value]),
    onCaptionSizeChange: value => changes.push(['size', value]),
    onCaptionOffsetChange: value => changes.push(['offset', value]),
    onSourceMuteToggle: value => changes.push(['source', value]),
    onRestoreSound: () => changes.push(['restore']),
  });
  overlay.update({ voiceEnabled: true, voiceVolume: 75, sourceMuteAvailable: true, sourceMuted: true,
    caption: { translatedText: 'चार धावा!', kind: 'prepared' } });
  const previousFocus = opener.document.activeElement;
  await overlay.open({ preferFloating: false, focus: false });
  assert.equal(opener.document.activeElement, previousFocus, 'Automatic overlay does not steal keyboard focus');
  await overlay.open({ preferFloating: false, showControls: true });
  const root = opener.document.body.children[0];
  assert.equal(byLabel(root, 'Veylo controls').hidden, false);
  const volume = byLabel(root, 'Overlay voice volume'); assert.equal(volume.value, '75');
  volume.value = '0'; volume.emit('input');
  assert.equal(byLabel(root, 'Play translated audio').checked, true, 'Volume zero does not turn Voice off');
  const captions = byLabel(root, 'Show translated captions'); captions.checked = false; captions.emit('change');
  assert.equal(byClass(root, 'aika-overlay-caption').hidden, true);
  assert.equal(byClass(root, 'aika-overlay-kind').hidden, false, 'Prepared label survives hidden subtitles');
  const size = byLabel(root, 'Overlay text size'); size.value = 'largest'; size.emit('change');
  const offset = byLabel(root, 'Overlay subtitle height'); offset.value = '20'; offset.emit('input');
  assert.equal(byClass(root, 'aika-overlay-caption').style.fontSize, '30px'); assert.match(root.style.bottom, /20dvh/);
  find(root, node => node.textContent === 'Restore sound').emit('click');
  const mute = byLabel(root, 'Mute original video sound'); mute.checked = false; mute.emit('change');
  assert.deepEqual(changes, [['volume', 0], ['subtitles', false], ['size', 'largest'], ['offset', 20], ['restore'], ['source', false]]);
  overlay.update({ voiceVolume: 25, subtitlesVisible: true, captionSize: 'standard', captionOffset: 5, sourceMuteAvailable: false });
  assert.equal(volume.value, '25'); assert.equal(captions.checked, true); assert.equal(mute.disabled, true);
  assert.equal(find(root, node => node.textContent === 'Restore sound').disabled, true);
  overlay.destroy();
});

test('current caption expiry removes both translated and English content without retaining history', async context => {
  const opener = environment(context); context.mock.timers.enable({ apis: ['setTimeout'] });
  const overlay = createCaptionOverlay(); overlay.update({ caption: { translatedText: 'உரை.', english: 'Current phrase.', language: 'ta', kind: 'live' } }); await overlay.open({ preferFloating: false });
  const root = opener.document.body.children[0]; assert.match(textOf(root), /உரை/); context.mock.timers.tick(12000);
  assert.equal(byClass(root, 'aika-caption-pane').hidden, true); assert.doesNotMatch(textOf(root), /உரை|Current phrase\./); overlay.destroy();
});

test('dot drag docks to a safe edge without opening controls and listeners are removed on destroy', async context => {
  const opener = environment(context); const overlay = createCaptionOverlay(); await overlay.open({ preferFloating: false });
  const root = opener.document.body.children[0], dot = byLabel(root, 'Open Veylo controls'), controller = byClass(root, 'aika-overlay-controller');
  dot.emit('pointerdown', { pointerId: 1, button: 0, clientX: 400, clientY: 264 }); dot.emit('pointermove', { pointerId: 1, clientX: 20, clientY: 140 }); dot.emit('pointerup', { pointerId: 1 }); dot.emit('click');
  assert.equal(root.dataset.collapsed, 'true'); assert.equal(controller.style.left, '8px');
  overlay.destroy(); assert.equal(dot.listeners.get('click').size, 0); assert.equal(opener.listeners.get('resize').size, 0); assert.equal(opener.document.listeners.get('pointerdown').size, 0);
});

test('controls dismiss after pointer inactivity but stay available during keyboard focus', async context => {
  const opener = environment(context); context.mock.timers.enable({ apis: ['setTimeout'] });
  const overlay = createCaptionOverlay({ onVoiceToggle() {} }); await overlay.open({ preferFloating: false });
  const root = opener.document.body.children[0], dot = byLabel(root, 'Open Veylo controls'), panel = byLabel(root, 'Veylo controls'), voice = byLabel(root, 'Play translated audio');
  dot.emit('click'); voice.focus(); voice.checked = false; voice.emit('change'); context.mock.timers.tick(5000); assert.equal(panel.hidden, true);
  dot.emit('click'); voice.focusVisible = true; voice.focus(); voice.emit('change'); context.mock.timers.tick(5000); assert.equal(panel.hidden, false);
  overlay.destroy();
});

test('an unresponsive PiP host falls back instead of leaving the button waiting forever', async context => {
  const opener = environment(context); opener.documentPictureInPicture = { requestWindow: () => new Promise(() => {}) };
  const overlay = createCaptionOverlay(); assert.equal(await overlay.open(), 'inline'); assert.match(textOf(opener.document.body), /did not open a floating window/); overlay.destroy();
});

test('embedded preview does not request a separate window', async context => {
  const opener = environment(context); let requests = 0; opener.documentPictureInPicture = { requestWindow: () => { requests++; return new Promise(() => {}); } };
  const overlay = createCaptionOverlay(); assert.equal(await overlay.open({ preferFloating: false }), 'inline'); assert.equal(requests, 0); assert.match(textOf(opener.document.body), /Android test app provides the cross-app phone overlay/); overlay.destroy();
});

test('PiP updates its own document, merges status, and cleans up on window close', async context => {
  const opener = environment(context), pip = fakeWindow(); opener.documentPictureInPicture = { requestWindow(options) { assert.deepEqual(options, { width: 440, height: 300 }); return Promise.resolve(pip); } };
  const overlay = createCaptionOverlay({ onReplay() {} }); overlay.update({ status: { title: 'Listening', detail: 'Match tab' }, connection: { active: true, source: 'Cricket' } });
  assert.equal(await overlay.open(), 'pip'); assert.equal(opener.document.body.children.length, 0); assert.match(pip.document.head.children[0].textContent, /https:\/\/aika.example\/assets\/NotoSansDevanagari.ttf/);
  overlay.update({ caption: { english: 'Four runs.', translatedText: 'நான்கு ரன்கள்!', language: 'ta', kind: 'live' }, status: { title: 'Catching up' } });
  assert.match(textOf(pip.document.body), /நான்கு ரன்கள்/); assert.match(textOf(pip.document.body), /Catching up Match tab/); assert.equal(find(pip.document.body, node => node.textContent === 'Replay sample').disabled, true);
  pip.close(); assert.equal(overlay.mode, null); assert.equal(pip.document.body.children.length, 0); assert.equal(pip.listeners.get('pagehide').size, 0); overlay.destroy(); assert.equal(await overlay.open(), null);
});

test('a rejected PiP request preserves its safe explanation inside controls', async context => {
  const opener = environment(context); opener.documentPictureInPicture = { requestWindow() { return Promise.reject(new Error('<script>blocked</script>')); } };
  const overlay = createCaptionOverlay(); assert.equal(await overlay.open(), 'inline'); assert.match(textOf(opener.document.body), /<script>blocked<\/script>/); assert.equal(find(opener.document.body, node => node.tagName === 'script'), undefined); overlay.destroy();
});

test('concurrent open calls share one request and a late window is closed after destroy', async context => {
  const opener = environment(context), pip = fakeWindow(); let resolve, requests = 0;
  opener.documentPictureInPicture = { requestWindow() { requests++; return new Promise(done => { resolve = done; }); } };
  const overlay = createCaptionOverlay(), first = overlay.open(); assert.equal(overlay.open(), first); assert.equal(requests, 1);
  overlay.destroy(); resolve(pip); assert.equal(await first, null); assert.equal(pip.closed, true); assert.equal(overlay.mode, null); assert.equal(pip.document.body.children.length, 0);
});
