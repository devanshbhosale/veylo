import { createUI } from './ui.js';
import { rms } from './pipeline.js';
import { preparedSample } from './sample.js';
import { preparedLocales } from './prepared-locales.js';
import { LiveSession } from './live.js';
import { createCaptionOverlay } from './overlay.js';
import { LocalVideoSource } from './local-video.js';

let epoch = 0;
let session;
let voiceEnabled = true;
let voiceUtterance;
let voiceVolume = 100;
let subtitlesVisible = true;
let captionSize = 'large';
let captionOffset = 8;
let sourceMutePreference = true;
let muteSharedTab = true;
let localVideo;
let selectedLanguage='mr';
try { const saved=localStorage.getItem('aika-language');if(['mr','hi','ta'].includes(saved))selectedLanguage=saved; } catch {}
try {
  const volume = localStorage.getItem('veylo-voice-volume');
  if (volume !== null && Number.isFinite(Number(volume))) voiceVolume = Math.max(0, Math.min(100, Number(volume)));
  subtitlesVisible = localStorage.getItem('veylo-subtitles') !== 'false';
  const size = localStorage.getItem('veylo-caption-size');
  if (['standard', 'large', 'largest'].includes(size)) captionSize = size;
  const offset = localStorage.getItem('veylo-caption-offset');
  if (offset !== null && Number.isFinite(Number(offset))) captionOffset = Math.max(0, Math.min(40, Number(offset)));
  sourceMutePreference = localStorage.getItem('veylo-source-muted') !== 'false';
  muteSharedTab = localStorage.getItem('veylo-tab-muted') !== 'false';
} catch { /* Playback controls still work when preference storage is unavailable. */ }
const languageNames={mr:'Marathi',hi:'Hindi',ta:'Tamil'};
let overlay;

const ui = createUI({
  onConnect: () => startLive('tab'),
  onStop: () => stop(),
  onDemo: () => startLive('sample'),
  onPrepared: preparedDemo,
  onLanguageChange: setLanguage,
  onOpenOverlay: () => overlay.open({ preferFloating: false, showControls: true }).catch(showError),
  onPresentationChange: (patch) => {
    overlay?.update(patch);
    if (patch.connection?.active && overlay && !overlay.mode) void overlay.open({ preferFloating: false, focus: false }).catch(showError);
  },
  onVoiceToggle: setVoiceEnabled,
  onVoiceVolumeChange: setVoiceVolume,
  onSubtitlesToggle: setSubtitlesVisible,
  onCaptionSizeChange: setCaptionSize,
  onCaptionOffsetChange: setCaptionOffset,
  onSourceMuteToggle: setSourceMuted,
  onTabMuteChange: enabled => {
    muteSharedTab = enabled;
    savePreference('veylo-tab-muted', enabled);
  },
  onRestoreSound: () => setSourceMuted(false),
  onVideoSelected: selectVideo,
  onVideoStart: () => startLive('video'),
  onVideoClear: clearVideo,
  onClear: () => ui.clearCaptions(),
});
overlay = createCaptionOverlay({ onStop: () => stop(), onVoiceToggle: setVoiceEnabled, onReplay: () => startLive('sample'), onLanguageChange: setLanguage,
  onVoiceVolumeChange: setVoiceVolume, onSubtitlesToggle: setSubtitlesVisible, onCaptionSizeChange: setCaptionSize,
  onCaptionOffsetChange: setCaptionOffset, onSourceMuteToggle: setSourceMuted, onRestoreSound: () => setSourceMuted(false) });
localVideo = new LocalVideoSource(document.getElementById('local-video'), {
  onSourceMuteChange(value) {
    sourceMutePreference = value; savePreference('veylo-source-muted', value); syncVideoState();
  },
});
ui.setLanguage(selectedLanguage);
ui.setVoiceEnabled(voiceEnabled);
ui.setVoiceVolume(voiceVolume); ui.setSubtitlesVisible(subtitlesVisible);
ui.setCaptionSize(captionSize); ui.setCaptionOffset(captionOffset);
ui.setTabMute(muteSharedTab);
syncVideoState();
overlay.update({language:selectedLanguage,voiceVolume,subtitlesVisible,captionSize,captionOffset});

function savePreference(key, value) {
  try { localStorage.setItem(key, String(value)); } catch { /* Storage is optional. */ }
}

function setVoiceVolume(value) {
  const number = Number(value);
  if (!Number.isFinite(number)) return;
  voiceVolume = Math.max(0, Math.min(100, Math.round(number)));
  savePreference('veylo-voice-volume', voiceVolume);
  session?.live?.setVolume(voiceVolume);
  if (voiceUtterance) voiceUtterance.volume = voiceVolume / 100;
  if (voiceVolume === 0) { window.speechSynthesis?.cancel(); voiceUtterance = null; }
  ui.setVoiceVolume(voiceVolume); overlay.update({voiceVolume});
}

function setSubtitlesVisible(value) {
  subtitlesVisible = Boolean(value); savePreference('veylo-subtitles', subtitlesVisible);
  ui.setSubtitlesVisible(subtitlesVisible); overlay.update({subtitlesVisible});
}

function setCaptionSize(value) {
  if (!['standard','large','largest'].includes(value)) return;
  captionSize = value; savePreference('veylo-caption-size', value);
  ui.setCaptionSize(value); overlay.update({captionSize});
}

function setCaptionOffset(value) {
  const number = Number(value);
  if (!Number.isFinite(number)) return;
  captionOffset = Math.max(0, Math.min(40, Math.round(number)));
  savePreference('veylo-caption-offset', captionOffset);
  ui.setCaptionOffset(captionOffset); overlay.update({captionOffset});
}

function setSourceMuted(value) {
  if (!localVideo?.selected) return;
  sourceMutePreference = Boolean(value); savePreference('veylo-source-muted', sourceMutePreference);
  localVideo.setMuted(sourceMutePreference); syncVideoState();
}

function syncVideoState(message = '') {
  const selected = Boolean(localVideo?.selected), active = session?.kind === 'live-video';
  const sharingTab = session?.kind === 'live-tab';
  const suppressed = sharingTab && session.stream?.getAudioTracks()[0]?.getSettings().suppressLocalAudioPlayback === true;
  const note = sharingTab
    ? suppressed ? 'Shared tab sound is muted. Stop translating to restore it.'
      : 'Change the tab mute option before starting a new share.'
    : 'Mute the original sound of a video opened in Veylo.';
  ui.setSourceMute({
    enabled: sharingTab ? suppressed : selected && localVideo.muted,
    available: !sharingTab && selected,
    note,
  });
  ui.setVideoState({selected,name:localVideo?.name || '',active,message});
}

function selectVideo(file) {
  if (!file) return;
  stop('Video selected.');
  try { localVideo.select(file); localVideo.setMuted(sourceMutePreference); syncVideoState('Ready to translate this video.'); }
  catch (error) { syncVideoState('Choose an MP4 or WebM video this browser can play.'); showError(error); }
}

function clearVideo() {
  if (session?.kind === 'live-video') stop();
  localVideo.clear(); syncVideoState();
}

function setVoiceEnabled(enabled) {
  voiceEnabled = Boolean(enabled);
  ui.setVoiceEnabled(voiceEnabled);
  if (!voiceEnabled) { window.speechSynthesis?.cancel(); voiceUtterance = null; }
  if(session?.live){session.live.setMuted(!voiceEnabled);ui.setVoiceStatus(voiceEnabled?'Voice on':'Voice off. Subtitles stay on.');}
  else ui.setVoiceStatus(voiceEnabled ? 'Voice on' : 'Voice off.');
}

function showError(error) {
  ui.setBusy(false);
  const message=String(error?.message||''),kind=String(error?.name||'');
  let detail='Try again, or try a sample.';
  if(/demo.*code|demo access/i.test(message))detail='Enter your demo code in Settings, then start again.';
  else if(/quota|limit/i.test(message))detail='Demo limit reached. Try again later.';
  else if(/NotAllowed|Abort/.test(kind)||/cancelled|canceled|permission/i.test(message))detail='Audio sharing was cancelled. Start again when ready.';
  else if(/no.*audio|audio.*track/i.test(message))detail='Choose a tab and turn on Share tab audio.';
  else if(kind==='NotSupportedError'||/decode|no supported source|video file|media format/i.test(message))detail='Choose an MP4 or WebM video this browser can play.';
  else if(/Chrome|Edge/i.test(message))detail=/video/i.test(message)?'Use desktop Chrome or Edge for local-video translation.':'Use desktop Chrome or Edge for tab audio.';
  else if(/network|connection|fetch|connect/i.test(message))detail='Check your connection and try again.';
  ui.setStatus({ state: 'error', title: 'Could not translate', detail });
}

async function cleanup(old) {
  if (!old) return;
  for (const timer of old.timers || []) clearTimeout(timer);
  old.sampleAbort?.abort();
  old.live?.close();
  old.previewResolve?.();
  old.worklet?.disconnect();
  old.source?.disconnect();
  old.silent?.disconnect();
  old.stream?.getTracks().forEach((track) => track.stop());
}

function stop(message = 'Stopped.') {
  ++epoch;
  const old = session;
  session = null;
  if (old?.kind === 'live-video') localVideo?.stopCapture();
  void cleanup(old);
  window.speechSynthesis?.cancel();
  voiceUtterance = null;
  ui.clearCaptions();
  ui.setConnection({ active: false, source: '' });
  ui.setAudioLevel(0);
  ui.setBusy(false);
  ui.setStatus({ state: 'ready', title: message==='Stopped.'?'Stopped':'Ready', detail: message==='Stopped.'?'':message });
  syncVideoState();
}

async function preparedDemo() {
  stop();const id=epoch;const language=selectedLanguage;
  session={id,kind:'prepared',timers:[]};
  ui.setConnection({active:true,source:'Prepared captions · not live AI'});
  ui.setStatus({state:'sample',title:'Sample · not live',detail:'Written in advance. Audio sharing is off.'});
  for(let index=0;index<preparedSample.length&&id===epoch;index++){
    const [english,marathi]=preparedSample[index];
    const translatedText=preparedLocales[language]?.[index]||marathi;
    ui.addCaption({english,translatedText,language,at:Date.now(),kind:'prepared'});
    if(voiceEnabled && voiceVolume > 0){
      const installed=window.speechSynthesis?.getVoices().find(voice=>voice.localService&&voice.lang.toLowerCase().startsWith(language));
      if(installed){window.speechSynthesis.cancel();const utterance=new SpeechSynthesisUtterance(translatedText);utterance.voice=installed;utterance.lang=installed.lang;utterance.volume=voiceVolume/100;voiceUtterance=utterance;utterance.onend=utterance.onerror=()=>{if(voiceUtterance===utterance)voiceUtterance=null;};window.speechSynthesis.speak(utterance);ui.setVoiceStatus('Sample · not live · installed '+languageNames[language]+' voice');}
      else ui.setVoiceStatus('No installed '+languageNames[language]+' voice. Prepared captions continue.');
    }
    await new Promise(resolve=>{if(id!==epoch){resolve();return;}session.previewResolve=resolve;session.timers.push(setTimeout(resolve,5000));});
  }
  if(id===epoch)stop('Sample · not live finished. Temporary captions cleared.');
}

function setLanguage(language){
  if(!['mr','hi','ta'].includes(language)||language===selectedLanguage)return;
  const previous=session;const source=previous?.kind==='live-tab'?previous.stream:null;
  if(source)previous.stream=null;
  selectedLanguage=language;try{localStorage.setItem('aika-language',language);}catch{}
  stop('Language changed. Old speech and captions cleared.');ui.setLanguage(language);overlay.update({language,caption:null});
  if(previous?.live)void startLive(source?'tab':previous.kind==='live-video'?'video':'sample',source);
}

async function startLive(kind,reuseStream=null){
  if(kind==='video'&&!localVideo.selected)return showError(new Error('Choose a local video first.'));
  const code=ui.getDemoCode();
  if(code.length<12||code.length>128){reuseStream?.getTracks().forEach(track=>track.stop());ui.setSettingsOpen(true);document.getElementById('demo-access-code')?.focus?.();ui.setStatus({state:'ready',title:'Demo access needed',detail:'Enter your code in Settings, then start translating.'});return;}
  stop('Connecting live translation.');const id=epoch,language=selectedLanguage;
  ui.setBusy(true);
  const live=new LiveSession({language,demoCode:code,volume:voiceVolume,
    onTranscript:caption=>{if(id===epoch&&caption.language===selectedLanguage)ui.addCaption({...caption,at:Date.now(),kind:kind==='sample'?'live-sample':'live'});},
    onStatus:detail=>{if(id===epoch)ui.setStatus({state:'loading',title:'Connecting…',detail:detail.includes('waiting for current')?'Waiting for subtitles.':''});},
    onReady:()=>{if(id===epoch && kind!=='tab')ui.setStatus({state:'listening',title:'Translating',detail:kind==='sample'?'Sample audio · live translation':'Your video · live translation'});},
    onFailure:error=>{if(id!==epoch)return;stop('Translation ended.');showError(error);}
  });
  session={id,kind:kind==='sample'?'live-sample':kind==='video'?'live-video':'live-tab',live,timers:[],stream:reuseStream};
  live.setMuted(!voiceEnabled);
  syncVideoState();
  let selection;
  if(kind==='tab'&&!reuseStream){
    if(!navigator.mediaDevices?.getDisplayMedia){stop();return showError(new Error('Use desktop Chrome or Edge to share tab audio.'));}
    // Preserve the click's activation for both tab sharing and Web Audio playback.
    try {
      selection = navigator.mediaDevices.getDisplayMedia({
        video: { displaySurface: 'browser' },
        audio: { suppressLocalAudioPlayback: muteSharedTab },
        preferCurrentTab: false, selfBrowserSurface: 'exclude', systemAudio: 'exclude',
      });
    } catch(error) { stop(); return showError(error); }
  }
  const connected=live.connect();connected.catch(()=>{});
  try{
    if(kind==='tab'){
      let stream=reuseStream;
      if(selection){stream=await selection;if(id!==epoch){stream.getTracks().forEach(track=>track.stop());return;}session.stream=stream;}
      const [audioTrack] = stream.getAudioTracks();
      if(!audioTrack)throw new Error('Choose a tab with Share tab audio enabled.');
      for(const track of stream.getTracks())track.addEventListener('ended',()=>{if(id===epoch)stop();},{once:true});
      await connected;if(id!==epoch)return;
      const context=live.context;await context.audioWorklet.addModule('/live-worklet.js');if(id!==epoch)return;
      const source=context.createMediaStreamSource(new MediaStream([audioTrack]));
      const worklet=new AudioWorkletNode(context,'aika-live-capture');const silent=context.createGain();silent.gain.value=0;
      source.connect(worklet).connect(silent).connect(context.destination);Object.assign(session,{source,worklet,silent});
      worklet.port.onmessage=({data})=>{if(id!==epoch)return;if(data.type==='chunk'){ui.setAudioLevel(Math.min(1,rms(data.audio)*8));live.sendPcm(data.audio,data.sampleRate);}};
      syncVideoState();
      const suppressed = audioTrack.getSettings().suppressLocalAudioPlayback === true;
      ui.setStatus({ state: 'listening', title: 'Translating', detail: suppressed
        ? 'Original tab sound is muted. Stop translating to restore it.'
        : 'Original tab sound may still play. This share is not muted.' });
    }else if(kind==='video'){
      // Resume the owned-video graph in the same user activation as the translated-audio context.
      localVideo.setMuted(sourceMutePreference);
      const playing=localVideo.start({
        ready:connected,
        onChunk:(audio,sampleRate)=>{if(id===epoch&&live.ready){ui.setAudioLevel(Math.min(1,rms(audio)*8));live.sendPcm(audio,sampleRate);}},
        onEnded:()=>{if(id!==epoch)return;live.endInput();session.timers.push(setTimeout(()=>{if(id===epoch)stop('Video finished.');},12000));}
      });
      playing.catch(()=>{});
      await connected;if(id!==epoch)return;
      if(!await playing||id!==epoch)return;
      syncVideoState('Live translation is running.');
    }else{
      const sampleAbort = new AbortController();
      session.sampleAbort = sampleAbort;
      const sample = fetch('/assets/sample-commentary.wav', {
        signal: AbortSignal.any([sampleAbort.signal, AbortSignal.timeout(10000)]),
      }).then(response => {
        if (!response.ok) throw new Error('The authored sample could not load.');
        return response.arrayBuffer();
      }).then(bytes => live.context.decodeAudioData(bytes));
      const [, audio] = await Promise.all([connected, sample]);
      if (id !== epoch) return;
      const samples=audio.getChannelData(0);let offset=0;
      const feed=()=>{if(id!==epoch)return;const end=Math.min(samples.length,offset+Math.round(audio.sampleRate/10));live.sendPcm(samples.slice(offset,end),audio.sampleRate);offset=end;
        if(offset<samples.length)session.timers.push(setTimeout(feed,100));
        else{live.endInput();session.timers.push(setTimeout(()=>{if(id===epoch)stop('Sample finished.');},12000));}
      };feed();
    }
    if(id===epoch){ui.setConnection({active:true,source:kind==='sample'?'Sample · live translation':kind==='video'?'Your video · live translation':'Selected audio tab'});ui.setBusy(false);ui.setVoiceStatus(voiceEnabled?'Live '+languageNames[language]+' speech is on.':'Voice off. Subtitles stay on.');}
  }catch(error){if(id===epoch){stop();showError(error);}}
}

window.addEventListener('pagehide', () => { ui.clearDemoCode();stop(); localVideo.close(); overlay.destroy(); });
