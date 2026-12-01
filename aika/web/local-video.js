/** Captures an owned video before its independently controlled original-audio monitor. */
export class LocalVideoSource {
  constructor(video, { AudioContextImpl = globalThis.AudioContext || globalThis.webkitAudioContext,
    AudioWorkletNodeImpl = globalThis.AudioWorkletNode, urlImpl = globalThis.URL, onSourceMuteChange = () => {} } = {}) {
    this.video = video; this.AudioContextImpl = AudioContextImpl;
    this.AudioWorkletNodeImpl = AudioWorkletNodeImpl; this.urlImpl = urlImpl;
    this.onSourceMuteChange = onSourceMuteChange;
    this.context = null; this.source = null; this.monitor = null; this.worklet = null;
    this.silent = null; this.url = ''; this.name = ''; this.muted = true;
    this.monitorVolume = 1;
    this.revision = 0; this.closed = false; this.active = false;
    this.ended = () => { if (this.active) this.onEnded?.(); };
    this.played = () => this.resumeMonitor();
    this.volumeChanged = () => {
      if (!this.active || (this.video.volume === 1 && !this.video.muted)) return;
      // Native player volume affects MediaElementAudioSource input too. Move its intent after the capture split.
      if (this.video.volume !== 1) this.monitorVolume = this.video.volume;
      this.muted = this.video.muted || this.monitorVolume === 0;
      this.monitor.gain.value = this.muted ? 0 : this.monitorVolume;
      this.video.volume = 1; this.video.muted = false;
      this.onSourceMuteChange(this.muted);
    };
    video.addEventListener('ended', this.ended);
    video.addEventListener('play', this.played);
    video.addEventListener('volumechange', this.volumeChanged);
  }

  get selected() { return Boolean(this.url); }

  select(file) {
    if (this.closed) throw new Error('The video player is closed. Reload to continue.');
    if (!file || !file.size || (!/^video\//i.test(file.type || '') && !/\.(mp4|webm|mov|m4v|ogg|ogv)$/i.test(file.name || ''))) {
      throw new Error('Choose a video file that this browser can play.');
    }
    this.clear();
    this.url = this.urlImpl.createObjectURL(file); this.name = file.name;
    this.video.src = this.url; this.video.load();
    this.setMuted(this.muted);
  }

  setMuted(value) {
    this.muted = Boolean(value);
    if (this.monitor) {
      this.video.muted = false;
      if (!this.muted && this.monitorVolume === 0) this.monitorVolume = 1;
      this.monitor.gain.value = this.muted ? 0 : this.monitorVolume;
      if (!this.muted && this.selected) this.resumeMonitor();
    } else this.video.muted = this.muted;
  }

  resumeMonitor() {
    if (this.closed || !this.selected || !this.context || this.context.state === 'running') return;
    // Resume only the existing graph; a user Play/Restore sound action never starts playback or capture.
    try { this.context.resume().catch(() => {}); } catch {}
  }

  async start({ onChunk, onEnded, ready = Promise.resolve() } = {}) {
    if (!this.selected || this.closed) throw new Error('Choose a local video first.');
    if (!this.AudioContextImpl || !this.AudioWorkletNodeImpl) throw new Error('This browser cannot translate local video audio. Try desktop Chrome or Edge.');
    this.stopCapture(false);
    this.video.pause();
    const revision = ++this.revision;
    if (!this.context) {
      this.context = new this.AudioContextImpl({ latencyHint: 'interactive' });
      this.source = this.context.createMediaElementSource(this.video);
      this.monitor = this.context.createGain();
      this.source.connect(this.monitor).connect(this.context.destination);
    }
    // The original track is routed through monitor; changing it cannot silence captured input.
    this.video.volume = 1; this.video.muted = false; this.setMuted(this.muted);
    const resumed = this.context.resume();
    this.workletReady ||= this.context.audioWorklet.addModule('/live-worklet.js');
    try { await Promise.all([resumed, this.workletReady, ready]); }
    catch (error) { this.workletReady = null; throw error; }
    if (revision !== this.revision || this.closed) return false;
    const worklet = new this.AudioWorkletNodeImpl(this.context, 'aika-live-capture');
    const silent = this.context.createGain(); silent.gain.value = 0;
    this.source.connect(worklet).connect(silent).connect(this.context.destination);
    this.worklet = worklet; this.silent = silent; this.active = true; this.onEnded = onEnded;
    this.video.dataset.translating = 'true';
    worklet.port.onmessage = ({ data }) => {
      if (revision === this.revision && this.active && data?.type === 'chunk') onChunk?.(data.audio, data.sampleRate);
    };
    if (this.video.ended) this.video.currentTime = 0;
    try { await this.video.play(); }
    catch (error) { if (revision === this.revision) this.stopCapture(); throw error; }
    if (revision !== this.revision || this.closed) return false;
    return true;
  }

  stopCapture(restoreSound = true) {
    const wasActive = this.active;
    ++this.revision; this.active = false; this.onEnded = null;
    delete this.video.dataset.translating;
    if (this.worklet) {
      this.worklet.port.onmessage = null;
      try { this.source?.disconnect(this.worklet); this.worklet.disconnect(); } catch {}
    }
    try { this.silent?.disconnect(); } catch {}
    this.worklet = this.silent = null;
    if (restoreSound) {
      if (wasActive && this.monitor) {
        this.video.volume = this.monitorVolume || 1;
        this.monitorVolume = 1;
      }
      this.setMuted(false);
    }
  }

  clear() {
    const preference = this.muted;
    this.stopCapture(); this.video.pause(); this.video.removeAttribute('src'); this.video.load();
    if (this.url) this.urlImpl.revokeObjectURL(this.url);
    this.url = ''; this.name = ''; this.muted = preference;
    this.context?.suspend?.().catch?.(() => {});
  }

  close() {
    if (this.closed) return;
    this.clear(); this.closed = true;
    this.video.removeEventListener('ended', this.ended);
    this.video.removeEventListener('play', this.played);
    this.video.removeEventListener('volumechange', this.volumeChanged);
    try { this.source?.disconnect(); this.monitor?.disconnect(); } catch {}
    this.context?.close().catch?.(() => {});
    this.source = this.monitor = this.context = null;
  }
}
