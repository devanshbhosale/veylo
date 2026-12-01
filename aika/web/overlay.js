const OVERLAY_CSS = `
@font-face{font-family:AikaOverlayIndic;src:url("__FONT__") format("truetype");font-display:swap}
.aika-overlay{--aika-ink:#f7faf8;--aika-muted:#b8c2bc;--aika-accent:#bce7cb;box-sizing:border-box;font:14px/1.5 system-ui,"Segoe UI",sans-serif;color:var(--aika-ink);pointer-events:none;text-align:left;color-scheme:dark}
.aika-overlay *{box-sizing:border-box}.aika-overlay [hidden]{display:none!important}
.aika-overlay[data-mode="inline"]{position:fixed;z-index:2147483000;left:0;right:0;bottom:max(16px,env(safe-area-inset-bottom))}
.aika-overlay[data-mode="inline"][data-position="top"]{top:max(16px,env(safe-area-inset-top));bottom:auto}
.aika-overlay[data-mode="pip"]{position:relative;width:100%;min-height:100dvh}
.aika-caption-pane{width:min(820px,calc(100% - 104px));margin:0 auto;text-align:center;pointer-events:none;color:#fff;text-shadow:0 2px 5px #000,0 0 2px #000}
.aika-overlay[data-mode="pip"] .aika-caption-pane{position:absolute;bottom:16px;left:16px;right:68px;width:auto}
.aika-overlay-caption{font:500 23px/1.6 AikaOverlayIndic,"Nirmala UI",Mangal,system-ui,sans-serif;white-space:pre-wrap;overflow-wrap:anywhere;margin:0}
.aika-overlay-kind{font-size:11px;margin:0 0 5px;color:#fff}
.aika-overlay-controller{position:fixed;right:max(8px,env(safe-area-inset-right));top:43%;width:48px;height:48px;pointer-events:auto;touch-action:none}
.aika-overlay[data-mode="pip"] .aika-overlay-controller{position:absolute;top:8px;right:8px}
.aika-overlay button,.aika-overlay select,.aika-overlay input{font:inherit}
.aika-overlay button{cursor:pointer;min-height:48px;border:1px solid #3a493f;border-radius:12px;padding:8px 11px;background:#263029;color:var(--aika-ink)}
.aika-overlay button:disabled,.aika-overlay select:disabled{opacity:.5;cursor:not-allowed}
.aika-overlay :focus-visible{outline:3px solid var(--aika-accent);outline-offset:2px}
.aika-overlay .aika-overlay-dot{border:0;border-radius:50%;width:48px;height:48px;padding:0;background:transparent;display:grid;place-items:center;touch-action:none}
.aika-overlay-dot span{display:grid;place-items:center;width:24px;height:24px;border:1px solid #6c8c78;border-radius:50%;background:#18221c;color:var(--aika-accent);font:500 17px/1 AikaOverlayIndic,"Nirmala UI",sans-serif;box-shadow:0 2px 8px #0005}
.aika-overlay-panel{position:fixed;right:64px;top:16px;width:min(292px,calc(100vw - 80px));max-height:calc(100dvh - 32px);overflow:auto;overscroll-behavior:contain;pointer-events:auto;touch-action:auto;background:#141b16;border:1px solid #3a493f;border-radius:22px;box-shadow:0 8px 32px #0005;padding:6px 13px 13px}
.aika-overlay-panel-header{display:flex;align-items:center;gap:8px;min-height:48px}
.aika-overlay-heading{font-size:14px;font-weight:500;flex:1;margin:0;color:var(--aika-accent)}
.aika-overlay .aika-overlay-collapse{width:48px;min-width:48px;padding:0;border:0;border-radius:50%;background:transparent;font-size:22px}
.aika-overlay-context{font-size:11px;color:var(--aika-muted);margin:0 0 10px}
.aika-overlay-language{display:flex;align-items:center;gap:10px;justify-content:space-between;min-height:48px;font-size:13px}
.aika-overlay-language select{max-width:155px;min-height:44px;font-size:16px;background:#263029;color:var(--aika-ink);border:1px solid #3a493f;border-radius:10px;padding:7px}
.aika-overlay-toggle{display:flex;align-items:center;gap:9px;min-height:48px;font-size:13px;cursor:pointer}
.aika-overlay-toggle input{width:18px;height:18px;accent-color:var(--aika-accent);margin:0}
.aika-overlay-range-label{display:flex;justify-content:space-between;align-items:center;font-size:13px;gap:8px;margin-top:8px}.aika-overlay-range{width:100%;min-height:44px;accent-color:var(--aika-accent);margin:0;cursor:pointer}.aika-overlay-small{font-size:11px;line-height:1.6;color:var(--aika-muted);margin:0 0 8px}.aika-overlay-style{padding-top:8px}.aika-overlay-style label{display:block;font-size:12px}.aika-overlay-style .aika-overlay-range-label{display:flex}.aika-overlay-style select{width:100%;min-height:44px;margin:5px 0 10px;background:#263029;color:var(--aika-ink);border:1px solid #3a493f;border-radius:10px;padding:7px}.aika-overlay-kind{display:table;margin-inline:auto;background:#141b16cc;padding:2px 7px;border-radius:4px}
.aika-overlay-details-toggle{width:100%;margin-top:6px;font-size:12px!important}
.aika-overlay-details{padding-top:9px}.aika-overlay-details p{margin:0 0 9px;font-size:12px;overflow-wrap:anywhere}
.aika-overlay-english{color:var(--aika-muted)}.aika-overlay-status strong{display:block;font-weight:500}.aika-overlay-status{font-size:12px;overflow-wrap:anywhere;margin-bottom:9px}
.aika-overlay-note{color:#e1c6ac}.aika-overlay-voice-status{color:var(--aika-accent)}
.aika-overlay-actions{display:flex;gap:6px;flex-wrap:wrap}.aika-overlay-actions button{font-size:12px}
.aika-overlay .aika-overlay-stop{width:100%;margin-top:9px;background:#37251f;border-color:#694239;color:#ffc1b4;position:sticky;bottom:0;z-index:1}
@media(max-width:420px){.aika-caption-pane{width:calc(100% - 64px)}.aika-overlay-caption{font-size:19px}.aika-overlay-panel{padding-left:10px;padding-right:10px}}
@media(forced-colors:active){.aika-overlay-caption,.aika-overlay-kind{background:Canvas;color:CanvasText;text-shadow:none}.aika-overlay-dot span,.aika-overlay-panel{border:1px solid CanvasText}}
@media(prefers-reduced-motion:reduce){.aika-overlay,.aika-overlay *{animation:none!important;transition:none!important;scroll-behavior:auto!important}}
`;

const LANGUAGES = Object.freeze({ mr: 'मराठी', hi: 'हिन्दी', ta: 'தமிழ்' });
const languageCode = value => Object.hasOwn(LANGUAGES, value) ? value : 'mr';

export function createCaptionOverlay({ onStop, onVoiceToggle, onReplay, onLanguageChange,
  onVoiceVolumeChange, onSubtitlesToggle, onCaptionSizeChange, onCaptionOffsetChange,
  onSourceMuteToggle, onRestoreSound } = {}) {
  const opener = window;
  const openerDocument = document;
  const fontUrl = new URL('/assets/NotoSansDevanagari.ttf', opener.location.href).href;
  const initialState = () => ({ caption: null, language: 'mr', status: {}, connection: {}, voiceEnabled: false, voiceStatus: '',
    voiceVolume: 100, subtitlesVisible: true, captionSize: 'large', captionOffset: 0, sourceMuted: false, sourceMuteAvailable: false });
  let state = initialState();
  let view = null;
  let opening = null;
  let generation = 0;
  let destroyed = false;
  let returnFocus = null;
  let captionExpiry;

  function release(closeWindow = true) {
    const old = view;
    view = null;
    if (!old) return;
    old.cleanup();
    if (closeWindow && old.pip && !old.pip.closed) old.pip.close();
  }

  function close() {
    ++generation;
    opening = null;
    release();
    if (returnFocus?.isConnected) returnFocus.focus();
  }

  function mount(targetDocument, pip = null, reason = '', { focus = true, showControls = false } = {}) {
    const listeners = [];
    const host = pip || opener;
    let controlsOpen = false, hideTimer, drag, suppressClick = false;
    const setText = (element, value) => { if (element.textContent !== value) element.textContent = value; };
    const node = (tag, className, text) => {
      const result = targetDocument.createElement(tag);
      if (className) result.className = className;
      if (text !== undefined) result.textContent = text;
      return result;
    };
    const listen = (target, event, callback) => {
      target.addEventListener(event, callback);
      listeners.push(() => target.removeEventListener(event, callback));
    };
    const button = (label, callback) => {
      const result = node('button', '', label);
      result.type = 'button'; listen(result, 'click', callback); return result;
    };
    const style = node('style', '', OVERLAY_CSS.replace('__FONT__', fontUrl));
    const root = node('section', 'aika-overlay');
    root.dataset.mode = pip ? 'pip' : 'inline';
    root.dataset.position = 'bottom'; root.dataset.collapsed = 'true';
    root.setAttribute('role', 'region'); root.setAttribute('aria-label', 'Veylo translated captions');
    const pane = node('div', 'aika-caption-pane');
    const kind = node('p', 'aika-overlay-kind');
    const translated = node('p', 'aika-overlay-caption');
    translated.setAttribute('aria-live', 'polite'); translated.setAttribute('aria-atomic', 'true');
    pane.append(kind, translated);
    const controller = node('div', 'aika-overlay-controller');
    const dot = button('', () => { if (suppressClick) { suppressClick = false; return; } setControls(!controlsOpen); });
    dot.className = 'aika-overlay-dot'; dot.setAttribute('aria-label', 'Open Veylo controls'); dot.setAttribute('aria-expanded', 'false');
    const glyph = node('span', '', 'V'); glyph.setAttribute('aria-hidden', 'true'); dot.append(glyph);
    const panel = node('section', 'aika-overlay-panel'); panel.setAttribute('aria-label', 'Veylo controls'); panel.hidden = true;
    const header = node('div', 'aika-overlay-panel-header');
    const heading = node('h2', 'aika-overlay-heading', 'Veylo');
    const collapse = button('×', () => { setControls(false); dot.focus(); });
    collapse.className = 'aika-overlay-collapse'; collapse.setAttribute('aria-label', 'Close Veylo controls'); header.append(heading, collapse);
    const context = node('p', 'aika-overlay-context', pip ? 'Floating caption window' : 'In-page preview');
    const languageLabel = node('label', 'aika-overlay-language');
    const language = node('select'); language.setAttribute('aria-label', 'Translation language');
    for (const [code, name] of Object.entries(LANGUAGES)) { const option = node('option', '', name); option.value = code; language.append(option); }
    languageLabel.append(node('span', '', 'Listen in'), language);
    listen(language, 'change', () => {
      if (language.disabled || !Object.hasOwn(LANGUAGES, language.value)) return;
      state = { ...state, language: language.value, caption: null };
      clearTimeout(captionExpiry); captionExpiry = null;
      view?.render(); onLanguageChange(language.value); dot.focus(); armControls();
    });
    const voiceLabel = node('label', 'aika-overlay-toggle');
    const voice = node('input'); voice.type = 'checkbox'; voice.setAttribute('aria-label', 'Play translated audio'); voice.disabled = typeof onVoiceToggle !== 'function';
    listen(voice, 'change', () => { if (voice.disabled) return; state = { ...state, voiceEnabled: voice.checked }; onVoiceToggle(voice.checked); view?.render(); armControls(); });
    voiceLabel.append(voice, node('span', '', 'Voice'));
    const volumeLabel = node('label', 'aika-overlay-range-label');
    const volumeText = node('span', '', 'Voice volume'), volumeValue = node('output');
    const volume = node('input', 'aika-overlay-range'); volume.type = 'range'; volume.min = '0'; volume.max = '100'; volume.step = '1'; volume.setAttribute('aria-label', 'Overlay voice volume');
    volumeLabel.append(volumeText, volumeValue);
    listen(volume, 'input', () => { const value = Math.max(0, Math.min(100, Math.round(Number(volume.value) || 0))); state = { ...state, voiceVolume: value }; view?.render(); onVoiceVolumeChange?.(value); armControls(); });
    const sourceLabel = node('label', 'aika-overlay-toggle');
    const sourceMute = node('input'); sourceMute.type = 'checkbox'; sourceMute.setAttribute('aria-label', 'Mute original video sound');
    sourceLabel.append(sourceMute, node('span', '', 'Mute original sound'));
    const sourceNote = node('p', 'aika-overlay-small');
    listen(sourceMute, 'change', () => { if (sourceMute.disabled) return; state = { ...state, sourceMuted: sourceMute.checked }; onSourceMuteToggle?.(sourceMute.checked); view?.render(); armControls(); });
    const captionsLabel = node('label', 'aika-overlay-toggle');
    const captions = node('input'); captions.type = 'checkbox'; captions.checked = true; captions.setAttribute('aria-label', 'Show translated captions');
    listen(captions, 'change', () => { state = { ...state, subtitlesVisible: captions.checked }; onSubtitlesToggle?.(captions.checked); view?.render(); armControls(); });
    captionsLabel.append(captions, node('span', '', 'Subtitles'));
    const appearance = node('div', 'aika-overlay-style'); appearance.hidden = true;
    const appearanceButton = button('Subtitle style', () => { appearance.hidden = !appearance.hidden; appearanceButton.setAttribute('aria-expanded', String(!appearance.hidden)); positionPanel(); armControls(); });
    appearanceButton.className = 'aika-overlay-details-toggle'; appearanceButton.setAttribute('aria-expanded', 'false');
    const sizeLabel = node('label', '', 'Text size');
    const size = node('select'); size.setAttribute('aria-label', 'Overlay text size');
    for (const [value, text] of [['standard', 'Standard'], ['large', 'Large'], ['largest', 'Largest']]) { const option = node('option', '', text); option.value = value; size.append(option); }
    sizeLabel.append(size);
    listen(size, 'change', () => { if (!['standard', 'large', 'largest'].includes(size.value)) return; state = { ...state, captionSize: size.value }; onCaptionSizeChange?.(size.value); view?.render(); armControls(); });
    const offsetLabel = node('label', 'aika-overlay-range-label', 'Subtitle height');
    const offsetValue = node('output'); offsetLabel.append(offsetValue);
    const offset = node('input', 'aika-overlay-range'); offset.type = 'range'; offset.min = '0'; offset.max = '40'; offset.step = '1'; offset.setAttribute('aria-label', 'Overlay subtitle height');
    listen(offset, 'input', () => { const value = Math.max(0, Math.min(40, Math.round(Number(offset.value) || 0))); state = { ...state, captionOffset: value }; onCaptionOffsetChange?.(value); view?.render(); armControls(); });
    appearance.append(sizeLabel, offsetLabel, offset);
    const details = node('div', 'aika-overlay-details'); details.hidden = true;
    const detailsButton = button('English & details', () => { details.hidden = !details.hidden; detailsButton.setAttribute('aria-expanded', String(!details.hidden)); positionPanel(); armControls(); });
    detailsButton.className = 'aika-overlay-details-toggle'; detailsButton.setAttribute('aria-expanded', 'false');
    const english = node('p', 'aika-overlay-english'); english.lang = 'en';
    const status = node('div', 'aika-overlay-status'); status.setAttribute('role', 'status');
    const statusTitle = node('strong'), statusDetail = node('span'); status.append(statusTitle, statusDetail);
    const voiceStatus = node('p', 'aika-overlay-voice-status'); voiceStatus.setAttribute('role', 'status');
    const note = node('p', 'aika-overlay-note', reason); note.hidden = !reason;
    const actions = node('div', 'aika-overlay-actions');
    const replayButton = button('Replay sample', () => onReplay?.()); replayButton.disabled = typeof onReplay !== 'function';
    const restoreButton = button('Restore sound', () => onRestoreSound?.());
    actions.append(replayButton, restoreButton);
    if (!pip) {
      if (opener.documentPictureInPicture?.requestWindow) actions.append(button('Float over match', () => { close(); open(); }));
      const position = button('Move captions to top', () => { const top = root.dataset.position !== 'top'; root.dataset.position = top ? 'top' : 'bottom'; position.textContent = top ? 'Move captions to bottom' : 'Move captions to top'; view?.render(); armControls(); });
      actions.append(position);
    }
    actions.append(button('Close preview', close));
    details.append(english, status, voiceStatus, note, actions);
    const stopButton = button('Stop translating', () => {
      clearTimeout(captionExpiry); captionExpiry = null;
      state = { ...state, caption: null }; view?.render();
      onStop?.(); close();
    });
    stopButton.className = 'aika-overlay-stop';
    panel.append(header, context, languageLabel, voiceLabel, volumeLabel, volume, sourceLabel, sourceNote, captionsLabel, appearanceButton, appearance, detailsButton, details, stopButton);
    controller.append(dot, panel); root.append(pane, controller);

    function positionPanel() {
      if (!controlsOpen) return;
      const rect = controller.getBoundingClientRect?.();
      if (!rect) return;
      const width = panel.offsetWidth || Math.min(292, (host.innerWidth || 440) - 80);
      const height = panel.offsetHeight || 330;
      const left = Math.max(12, Math.min((host.innerWidth || 440) - width - 12, rect.left - width - 8));
      const top = Math.max(12, Math.min((host.innerHeight || 600) - height - 12, rect.bottom - height));
      panel.style.right = 'auto'; panel.style.left = `${left}px`; panel.style.top = `${top}px`;
    }
    function armControls() {
      clearTimeout(hideTimer);
      if (!controlsOpen) return;
      hideTimer = setTimeout(() => {
        const active = targetDocument.activeElement;
        if (!panel.contains?.(active) || !active?.matches?.('select:focus,input[type="range"]:focus,:focus-visible')) setControls(false);
      }, 5000);
      hideTimer.unref?.();
    }
    function setControls(open) {
      controlsOpen = open; panel.hidden = !open; root.dataset.collapsed = String(!open);
      dot.setAttribute('aria-expanded', String(open)); dot.setAttribute('aria-label', open ? 'Close Veylo controls' : 'Open Veylo controls');
      positionPanel(); armControls();
    }
    listen(targetDocument, 'pointerdown', event => { if (controlsOpen && !controller.contains?.(event.target)) setControls(false); });
    listen(panel, 'pointerdown', () => clearTimeout(hideTimer));
    listen(panel, 'pointerup', armControls); listen(panel, 'focusout', armControls);
    listen(root, 'keydown', event => { if (event.key === 'Escape') { event.preventDefault(); event.stopPropagation(); if (controlsOpen) { setControls(false); dot.focus(); } else close(); } });
    listen(host, 'resize', () => { clampDot(); positionPanel(); });
    const clamp = (value, min, max) => Math.max(min, Math.min(Math.max(min, max), value));
    function clampDot() {
      if (!controller.style.left) return;
      controller.style.left = `${clamp(parseFloat(controller.style.left), 8, (host.innerWidth || 440) - 56)}px`;
      controller.style.top = `${clamp(parseFloat(controller.style.top), 8, (host.innerHeight || 600) - 56)}px`;
    }
    listen(dot, 'pointerdown', event => {
      if (pip || (event.button !== undefined && event.button !== 0)) return;
      const rect = controller.getBoundingClientRect?.(); if (!rect) return;
      suppressClick = false; drag = { id: event.pointerId, x: event.clientX, y: event.clientY, left: rect.left, top: rect.top, moved: false };
      dot.setPointerCapture?.(event.pointerId);
    });
    listen(dot, 'pointermove', event => {
      if (!drag || drag.id !== event.pointerId) return;
      const dx = event.clientX - drag.x, dy = event.clientY - drag.y;
      if (Math.hypot(dx, dy) > 7) drag.moved = true;
      if (!drag.moved) return;
      setControls(false); controller.style.right = 'auto'; controller.style.left = `${drag.left + dx}px`; controller.style.top = `${drag.top + dy}px`; clampDot();
    });
    listen(dot, 'pointerup', event => {
      if (!drag || drag.id !== event.pointerId) return;
      if (drag.moved) { suppressClick = true; controller.style.left = `${parseFloat(controller.style.left) < (host.innerWidth || 440) / 2 ? 8 : (host.innerWidth || 440) - 56}px`; clampDot(); }
      drag = null;
    });
    listen(dot, 'pointercancel', () => { drag = null; suppressClick = false; });
    if (pip) {
      targetDocument.title = 'Veylo · Floating captions'; targetDocument.documentElement.lang = 'en';
      targetDocument.body.style.margin = '0'; targetDocument.body.style.background = '#0f1012';
      listen(pip, 'pagehide', () => { ++generation; opening = null; release(false); });
    }
    targetDocument.head.append(style); targetDocument.body.append(root);
    view = {
      pip, mode: pip ? 'pip' : 'inline',
      showControls() { setControls(true); dot.focus(); },
      render() {
        const caption = state.caption;
        const active = Boolean(state.connection.active);
        const text = caption?.translatedText ?? caption?.marathi ?? '';
        const code = languageCode(state.language);
        root.dataset.active = String(active); root.dataset.speaking = String(Boolean(state.voiceEnabled && /playing|speaking|reading|streaming/i.test(state.voiceStatus)));
        const identity = caption?.kind === 'prepared' ? 'Prepared sample · not live'
          : ['sample', 'replay', 'demo'].includes(caption?.kind) ? 'AI sample replay'
          : caption?.kind === 'self-test' ? 'Audio self-test · not commentary'
          : caption?.kind === 'text' ? 'Text translation' : '';
        setText(kind, identity); kind.hidden = !identity;
        setText(translated, text); translated.lang = code;
        translated.hidden = !state.subtitlesVisible;
        pane.hidden = (!state.subtitlesVisible || !text) && !identity;
        translated.style.fontSize = ({ standard: '19px', large: '23px', largest: '30px' })[state.captionSize] || '23px';
        const height = Math.max(0, Math.min(40, Number(state.captionOffset) || 0));
        if (pip) pane.style.bottom = `calc(16px + ${height}dvh)`;
        else root.style.bottom = root.dataset.position === 'top' ? 'auto' : `calc(max(16px, env(safe-area-inset-bottom)) + ${height}dvh)`;
        setText(english, caption?.english || 'No current English transcript.');
        setText(statusTitle, state.status.title || (active ? 'Listening' : 'Ready when you are'));
        setText(statusDetail, state.status.detail || state.connection.source || '');
        voice.checked = Boolean(state.voiceEnabled); captions.checked = Boolean(state.subtitlesVisible);
        const percent = Math.max(0, Math.min(100, Math.round(Number(state.voiceVolume) || 0)));
        volume.value = String(percent); volume.setAttribute('aria-valuetext', `${percent}%`); setText(volumeValue, `${percent}%`); volume.disabled = typeof onVoiceVolumeChange !== 'function';
        size.value = state.captionSize; offset.value = String(height); setText(offsetValue, `${height}%`); offset.setAttribute('aria-valuetext', `${height}% from bottom`);
        sourceMute.checked = Boolean(state.sourceMuted); sourceMute.disabled = !state.sourceMuteAvailable || typeof onSourceMuteToggle !== 'function';
        setText(sourceNote, state.sourceMuteNote || (state.sourceMuteAvailable ? 'Mutes the video opened in Veylo.' : 'Open a video in Settings to mute its original sound.'));
        restoreButton.disabled = !state.sourceMuteAvailable || !state.sourceMuted || typeof onRestoreSound !== 'function';
        language.value = code; language.disabled = typeof onLanguageChange !== 'function' || caption?.kind === 'prepared';
        setText(voiceStatus, state.voiceStatus || (state.voiceEnabled ? 'Translated audio is on.' : 'Voice is off. Captions stay on.'));
        replayButton.disabled = active || typeof onReplay !== 'function';
        if (controlsOpen) positionPanel();
      },
      cleanup() { clearTimeout(hideTimer); for (const remove of listeners) remove(); root.remove(); style.remove(); },
    };
    view.render(); if (showControls) setControls(true); if (focus) dot.focus();
  }

  function open({ preferFloating = true, focus = true, showControls = false } = {}) {
    if (destroyed) return Promise.resolve(null);
    if (view) { if (focus) view.pip?.focus(); if (showControls) view.showControls(); return Promise.resolve(view.mode); }
    if (opening) return opening;
    const id = ++generation; returnFocus = focus ? openerDocument.activeElement : null;
    let request;
    let reason = 'Floating windows are unavailable in this browser. This preview stays inside Veylo.';
    try {
      // This call must stay before any await to retain the button's user activation.
      if (preferFloating && opener.documentPictureInPicture?.requestWindow) request = opener.documentPictureInPicture.requestWindow({ width: 440, height: 300 });
      if (!preferFloating) reason = 'This embedded preview stays inside Veylo. The Android test app provides the cross-app phone overlay.';
    } catch (error) { reason = `Floating window could not open: ${error?.message || error?.name || 'unavailable'}. This preview stays inside Veylo.`; }
    const operation = (async () => {
      let pip;
      if (request) {
        let timer; const timeout = Symbol('pip timeout');
        try {
          const result = await Promise.race([request, new Promise(resolve => { timer = setTimeout(() => resolve(timeout), 3000); })]);
          if (result === timeout) {
            reason = 'This browser did not open a floating window. This preview stays inside Veylo.';
            request.then(lateWindow => { if (!lateWindow.closed) lateWindow.close(); }, () => {});
          } else pip = result;
        } catch (error) { reason = `Floating window could not open: ${error?.message || error?.name || 'unavailable'}. This preview stays inside Veylo.`; }
        finally { clearTimeout(timer); }
      }
      if (destroyed || id !== generation) { if (pip && !pip.closed) pip.close(); return null; }
      try { mount(pip ? pip.document : openerDocument, pip, pip ? '' : reason, { focus, showControls }); return view.mode; }
      catch (error) { release(); if (pip && !pip.closed) pip.close(); throw error; }
    })();
    opening = operation;
    const settled = () => { if (opening === operation) opening = null; }; operation.then(settled, settled); return operation;
  }

  return {
    open, close,
    update(patch = {}) {
      if (destroyed) return;
      state = { ...state, ...patch, language: languageCode(patch.language ?? patch.caption?.language ?? state.language),
        status: patch.status ? { ...state.status, ...patch.status } : state.status,
        connection: patch.connection ? { ...state.connection, ...patch.connection } : state.connection,
      };
      if (Object.hasOwn(patch, 'caption')) {
        clearTimeout(captionExpiry); captionExpiry = null;
        if (state.caption) {
          captionExpiry = setTimeout(() => { state = { ...state, caption: null }; view?.render(); }, 12000);
          captionExpiry.unref?.();
        }
      }
      view?.render();
    },
    destroy() { destroyed = true; clearTimeout(captionExpiry); captionExpiry = null; close(); state = initialState(); },
    get mode() { return view?.mode || null; },
  };
}
