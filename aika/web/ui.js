export function createUI(callbacks = {}) {
  const element = (id) => document.getElementById(id);
  const connect = element('connect-button');
  const demo = element('demo-button');
  const stop = element('stop-button');
  const badge = element('session-badge');
  const dialog = element('settings-dialog');
  const caption = element('marathi-caption');
  let busy = false;
  let connected = false;
  let videoSelected = false;
  let captionExpiry;
  let language='mr';
  const languageNames={mr:'मराठी',hi:'हिन्दी',ta:'தமிழ்'};
  const placeholders={mr:'भाषांतर इथे दिसेल.',hi:'अनुवाद यहाँ दिखाई देगा।',ta:'மொழிபெயர்ப்பு இங்கே தோன்றும்.'};

  const invoke = (name, ...args) => callbacks[name]?.(...args);

  function updateControls() {
    connect.disabled = busy || connected;
    connect.hidden = busy || connected;
    element('prepared-button').hidden = busy || connected;
    demo.disabled = busy || connected;
    element('prepared-button').disabled=busy||connected;
    stop.hidden = !busy && !connected;
    element('caption-stage').setAttribute('aria-busy', String(busy));
    element('video-start').disabled = busy || connected || !videoSelected;
  }

  function setSettingsOpen(open) {
    if (open && !dialog.open) dialog.showModal();
    if (!open && dialog.open) dialog.close();
  }

  connect.addEventListener('click', () => invoke('onConnect'));
  stop.addEventListener('click', () => invoke('onStop'));
  demo.addEventListener('click', () => invoke('onDemo'));
  element('prepared-button').addEventListener('click',()=>invoke('onPrepared'));
  element('target-language').addEventListener('change',event=>invoke('onLanguageChange',event.target.value));
  element('overlay-button').addEventListener('click', () => invoke('onOpenOverlay'));
  element('clear-button').addEventListener('click', () => invoke('onClear'));
  element('voice-toggle').addEventListener('change', (event) => invoke('onVoiceToggle', event.target.checked));
  element('voice-volume').addEventListener('input', event => invoke('onVoiceVolumeChange', Number(event.target.value)));
  element('subtitles-toggle').addEventListener('change', event => invoke('onSubtitlesToggle', event.target.checked));
  element('source-mute').addEventListener('change', event => invoke('onSourceMuteToggle', event.target.checked));
  element('tab-mute').addEventListener('change', event => invoke('onTabMuteChange', event.target.checked));
  element('caption-offset').addEventListener('input', event => invoke('onCaptionOffsetChange', Number(event.target.value)));
  element('restore-sound').addEventListener('click', () => invoke('onRestoreSound'));
  element('video-file').addEventListener('change', event => {
    const file = event.target.files?.[0];
    if (file) { setSettingsOpen(false); invoke('onVideoSelected', file); }
  });
  element('video-start').addEventListener('click', () => invoke('onVideoStart'));
  element('video-clear').addEventListener('click', () => invoke('onVideoClear'));
  element('settings-open').addEventListener('click', () => setSettingsOpen(true));
  element('settings-close').addEventListener('click', () => setSettingsOpen(false));
  element('settings-cancel').addEventListener('click', () => setSettingsOpen(false));
  dialog.addEventListener('click', (event) => {
    if (event.target !== dialog) return;
    const bounds = dialog.getBoundingClientRect();
    if (event.clientX < bounds.left || event.clientX > bounds.right || event.clientY < bounds.top || event.clientY > bounds.bottom) setSettingsOpen(false);
  });
  element('settings-form').addEventListener('submit', event => {
    event.preventDefault();
    setSettingsOpen(false);
  });

  const themeButton = element('theme-toggle');
  let theme = 'light';
  try { theme = localStorage.getItem('aika-theme') || (matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light'); } catch { /* Theme storage is optional. */ }
  function applyTheme() {
    document.documentElement.dataset.theme = theme;
    themeButton.textContent = theme === 'dark' ? 'Light mode' : 'Dark mode';
    themeButton.setAttribute('aria-label', `Switch to ${theme === 'dark' ? 'light' : 'dark'} mode`);
    document.querySelector('meta[name="theme-color"]').content = theme === 'dark' ? '#121b18' : '#f2f6f3';
  }
  applyTheme();
  themeButton.addEventListener('click', () => {
    theme = theme === 'dark' ? 'light' : 'dark';
    applyTheme();
    try { localStorage.setItem('aika-theme', theme); } catch { /* The chosen theme still works for this session. */ }
  });

  element('caption-size').addEventListener('change', (event) => {
    invoke('onCaptionSizeChange', event.target.value);
  });

  function formatTime(at) {
    if (typeof at === 'string' && /^\d{1,2}:\d{2}(?::\d{2})?$/.test(at)) return at;
    const date = at instanceof Date ? at : new Date(at ?? Date.now());
    return Number.isNaN(date.getTime()) ? '' : date.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' });
  }

  function clearCaptions() {
    invoke('onPresentationChange', { caption: null });
    clearTimeout(captionExpiry);
    caption.textContent = placeholders[language];
    caption.classList.add('is-placeholder');
    element('english-caption').textContent = 'The original words will appear here.';
    element('caption-hint').hidden = false;
    element('caption-time').textContent = '';
    element('clear-button').disabled = true;
  }

  return {
    setStatus({ state = 'idle', title = '', detail = '' } = {}) {
      invoke('onPresentationChange', { status: { state, title, detail } });
      element('session-status').dataset.state = state;
      element('status-title').textContent = title;
      element('status-detail').textContent = detail;
      if (state === 'demo' || state === 'sample') {
        badge.dataset.sample = 'true';
        badge.textContent = state==='sample'?'Sample · not live':'Sample';
      }
    },
    addCaption({ english = '', marathi = '', translatedText, language:captionLanguage=language, at, latencyMs, kind = 'live' } = {}) {
      const output=translatedText??marathi;
      invoke('onPresentationChange', { caption: { english,translatedText:output,language:captionLanguage,at,latencyMs,kind } });
      const time = formatTime(at);
      caption.textContent = output;
      caption.lang=captionLanguage;
      caption.classList.remove('is-placeholder');
      element('english-caption').textContent = english;
      element('caption-time').textContent = time;
      element('caption-hint').hidden = true;
      // Captions are temporary: keep only this phrase, with no history or export archive.
      clearTimeout(captionExpiry);
      captionExpiry = setTimeout(clearCaptions, 12000);
      element('clear-button').disabled = false;
    },
    setAudioLevel(level = 0) {
      const value = Math.max(0, Math.min(1, Number(level) || 0));
      element('audio-fill').style.transform = `scaleX(${value})`;
      element('audio-meter').setAttribute('aria-valuenow', String(Math.round(value * 100)));
    },
    setConnection({ active = false, source = '' } = {}) {
      invoke('onPresentationChange', { connection: { active, source } });
      connected = Boolean(active);
      const sample = /sample|replay|demo/i.test(source);
      badge.dataset.active = String(connected);
      badge.dataset.sample = String(sample);
      badge.textContent = connected ? (sample ? (/live translation/i.test(source)?'Sample · live':/prepared|not live/i.test(source)?'Sample · not live':'Sample') : 'Listening') : 'Ready';
      badge.title = source;
      if (!connected) {
        element('audio-fill').style.transform = 'scaleX(0)';
        element('audio-meter').setAttribute('aria-valuenow', '0');
      }
      updateControls();
    },
    setVoiceStatus(text = '') { element('voice-status').textContent = text; invoke('onPresentationChange', { voiceStatus: text }); },
    setVoiceEnabled(value) { element('voice-toggle').checked = Boolean(value); invoke('onPresentationChange', { voiceEnabled: Boolean(value) }); },
    setVoiceVolume(value) {
      const percent = Math.max(0, Math.min(100, Math.round(Number(value) || 0)));
      element('voice-volume').value = String(percent);
      element('voice-volume').setAttribute('aria-valuetext', `${percent}%`);
      element('voice-volume-value').textContent = `${percent}%`;
      invoke('onPresentationChange', { voiceVolume: percent });
    },
    setSubtitlesVisible(value) {
      const visible = Boolean(value);
      element('subtitles-toggle').checked = visible;
      element('caption-stage').hidden = !visible;
      invoke('onPresentationChange', { subtitlesVisible: visible });
    },
    setCaptionSize(value) {
      const sizes = { standard: 'clamp(1.65rem, 2.5vw, 2.65rem)', large: 'clamp(2rem, 3.1vw, 3.35rem)', largest: 'clamp(2.3rem, 3.8vw, 4.1rem)' };
      const size = Object.hasOwn(sizes, value) ? value : 'large';
      element('caption-size').value = size;
      element('captions').style.setProperty('--caption-size', sizes[size]);
      invoke('onPresentationChange', { captionSize: size });
    },
    setCaptionOffset(value) {
      const percent = Math.max(0, Math.min(40, Math.round(Number(value) || 0)));
      element('caption-offset').value = String(percent);
      element('caption-offset').setAttribute('aria-valuetext', `${percent}% from bottom`);
      element('caption-offset-value').textContent = `${percent}%`;
      invoke('onPresentationChange', { captionOffset: percent });
    },
    setTabMute(enabled) { element('tab-mute').checked = Boolean(enabled); },
    setSourceMute({ enabled = false, available = false, note = '' } = {}) {
      element('source-mute').checked = Boolean(enabled);
      element('source-mute').disabled = !available;
      element('restore-sound').disabled = !available || !enabled;
      element('source-mute-help').textContent = note;
      invoke('onPresentationChange', { sourceMuted: Boolean(enabled), sourceMuteAvailable: Boolean(available), sourceMuteNote: note });
    },
    setVideoState({ selected = false, name = '', active = false, message = '' } = {}) {
      videoSelected = Boolean(selected);
      element('video-panel').hidden = !videoSelected;
      element('video-heading').textContent = name || 'Your video';
      element('video-status').textContent = message || (active ? 'Translating this video.' : 'Ready to translate.');
      element('local-video').dataset.translating = String(active);
      if (!videoSelected) element('video-file').value = '';
      updateControls();
    },
    setBusy(value) { busy = Boolean(value); updateControls(); },
    setLanguage(value){
      if(!Object.hasOwn(languageNames,value))return;language=value;
      element('target-language').value=value;caption.lang=value;
      element('target-badge').textContent=languageNames[value];element('caption-language-label').textContent=languageNames[value];
      element('voice-heading').textContent='Voice';
      clearCaptions();updateControls();invoke('onPresentationChange',{language:value});
    },
    getDemoCode(){return element('demo-access-code').value.trim();},
    clearDemoCode(){element('demo-access-code').value='';},
    clearCaptions,
    setSettingsOpen,
  };
}
