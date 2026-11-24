package dev.aika.match;

/** Capture diagnostics driven by monotonic milliseconds, without Android dependencies. */
public final class CaptureHealth {
    public static final double AUDIBLE_THRESHOLD = 0.003;
    private static final long READ_TIMEOUT_MS = 3000, SIGNAL_HOLD_MS = 2000;

    public enum Status { WAITING, NO_FRAMES, STALLED, SILENT, LOW_SIGNAL, AUDIBLE }

    public static final class Snapshot {
        public final Status status;
        public final long samplesRead, lastReadMs;
        public final double lastRms, peakAbs, secondsRead;

        private Snapshot(Status status, long samplesRead, long lastReadMs,
                         double lastRms, double peakAbs, int sampleRate) {
            this.status = status;
            this.samplesRead = samplesRead;
            this.lastReadMs = lastReadMs;
            this.lastRms = lastRms;
            this.peakAbs = peakAbs;
            this.secondsRead = samplesRead / (double) sampleRate;
        }
    }

    private final long startMs;
    private final int sampleRate;
    private long samplesRead, lastReadMs = -1, lastNonzeroMs = -1, lastAudibleMs = -1;
    private double lastRms, peakAbs;

    public CaptureHealth(long startMs, int sampleRate) {
        if (startMs < 0 || sampleRate <= 0) throw new IllegalArgumentException("Invalid capture clock or sample rate");
        this.startMs = startMs;
        this.sampleRate = sampleRate;
    }

    public synchronized void record(short[] pcm, int count, long now) {
        validate(pcm, count);
        if (count == 0) return;
        if (now < startMs || (lastReadMs >= 0 && now < lastReadMs))
            throw new IllegalArgumentException("Capture clock must be monotonic");
        lastRms = rms(pcm, count);
        int peak = 0;
        for (int i = 0; i < count; i++) peak = Math.max(peak, Math.abs((int) pcm[i]));
        peakAbs = Math.max(peakAbs, peak / 32768.0);
        samplesRead += count;
        lastReadMs = now;
        if (peak > 0) lastNonzeroMs = now;
        if (lastRms > AUDIBLE_THRESHOLD) lastAudibleMs = now;
    }

    public synchronized Snapshot snapshot(long now) {
        Status status;
        if (samplesRead == 0) status = now - startMs < READ_TIMEOUT_MS ? Status.WAITING : Status.NO_FRAMES;
        else if (now - lastReadMs >= READ_TIMEOUT_MS) status = Status.STALLED;
        else if (recent(lastAudibleMs, now)) status = Status.AUDIBLE;
        else if (recent(lastNonzeroMs, now)) status = Status.LOW_SIGNAL;
        else status = Status.SILENT;
        return new Snapshot(status, samplesRead, lastReadMs, lastRms, peakAbs, sampleRate);
    }

    private static boolean recent(long time, long now) { return time >= 0 && now - time < SIGNAL_HOLD_MS; }

    public static double rms(short[] pcm, int count) {
        validate(pcm, count);
        if (count == 0) return 0;
        double energy = 0;
        for (int i = 0; i < count; i++) energy += (double) pcm[i] * pcm[i];
        return Math.sqrt(energy / count) / 32768.0;
    }

    private static void validate(short[] pcm, int count) {
        if (pcm == null || count < 0 || count > pcm.length)
            throw new IllegalArgumentException("Invalid PCM sample count");
    }
}
