class AikaLiveCapture extends AudioWorkletProcessor {
  constructor() {
    super();
    this.samples = new Float32Array(Math.max(1, Math.round(sampleRate / 10)));
    this.offset = 0;
  }
  process(inputs, outputs) {
    for (const output of outputs || []) for (const channel of output) channel.fill(0);
    const channels = inputs[0];
    if (!channels?.length) return true;
    for (let i = 0; i < channels[0].length; i++) {
      let sample = 0;
      for (const channel of channels) sample += channel[i] / channels.length;
      this.samples[this.offset++] = sample;
      if (this.offset === this.samples.length) {
        const audio = this.samples.slice();
        this.port.postMessage({ type: 'chunk', audio, sampleRate }, [audio.buffer]);
        this.offset = 0;
      }
    }
    // Output buffers remain silent: commentary goes only to the translation socket.
    return true;
  }
}
registerProcessor('aika-live-capture', AikaLiveCapture);
