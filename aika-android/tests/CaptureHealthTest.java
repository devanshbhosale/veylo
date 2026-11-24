package dev.aika.match;

public final class CaptureHealthTest {
    public static void main(String[] args) {
        CaptureHealth idle = new CaptureHealth(100, 16000);
        assert idle.snapshot(3099).status == CaptureHealth.Status.WAITING;
        assert idle.snapshot(3100).status == CaptureHealth.Status.NO_FRAMES;
        idle.record(new short[0], 0, 3200);
        assert idle.snapshot(3200).samplesRead == 0;
        assert idle.snapshot(3200).lastReadMs == -1;

        CaptureHealth silent = new CaptureHealth(0, 16000);
        silent.record(new short[800], 800, 50);
        assert silent.snapshot(50).status == CaptureHealth.Status.SILENT;
        assert silent.snapshot(3049).status == CaptureHealth.Status.SILENT;
        assert silent.snapshot(3050).status == CaptureHealth.Status.STALLED;
        assert silent.snapshot(50).lastRms == 0;
        assert silent.snapshot(50).peakAbs == 0;
        assert silent.snapshot(50).secondsRead == 0.05;

        CaptureHealth signal = new CaptureHealth(0, 16000);
        signal.record(new short[]{1, -1}, 2, 10);
        assert signal.snapshot(10).status == CaptureHealth.Status.LOW_SIGNAL;
        signal.record(new short[]{1000, -1000}, 2, 100);
        assert signal.snapshot(100).status == CaptureHealth.Status.AUDIBLE;
        signal.record(new short[]{0, 0}, 2, 500);
        assert signal.snapshot(2099).status == CaptureHealth.Status.AUDIBLE;
        assert signal.snapshot(2100).status == CaptureHealth.Status.SILENT;
        signal.record(new short[]{1}, 1, 2200);
        assert signal.snapshot(2200).status == CaptureHealth.Status.LOW_SIGNAL;
        signal.record(new short[]{0}, 1, 2500);
        assert signal.snapshot(4199).status == CaptureHealth.Status.LOW_SIGNAL;
        assert signal.snapshot(4200).status == CaptureHealth.Status.SILENT;
        assert signal.snapshot(5500).status == CaptureHealth.Status.STALLED;

        CaptureHealth fullScale = new CaptureHealth(0, 16000);
        fullScale.record(new short[]{Short.MIN_VALUE, Short.MAX_VALUE, 123}, 2, 0);
        CaptureHealth.Snapshot frozen = fullScale.snapshot(0);
        assert frozen.peakAbs == 1.0;
        assert frozen.samplesRead == 2;
        assert Math.abs(frozen.lastRms - CaptureHealth.rms(new short[]{Short.MIN_VALUE, Short.MAX_VALUE}, 2)) < 1e-12;
        fullScale.record(new short[15998], 15998, 1000);
        assert fullScale.snapshot(1000).secondsRead == 1.0;
        assert fullScale.snapshot(1000).peakAbs == 1.0;
        assert frozen.samplesRead == 2 && frozen.lastReadMs == 0;

        boolean rejected = false;
        try { fullScale.record(new short[1], -1, 1001); } catch (IllegalArgumentException expected) { rejected = true; }
        assert rejected && fullScale.snapshot(1001).samplesRead == 16000;
        rejected = false;
        try { CaptureHealth.rms(new short[1], 2); } catch (IllegalArgumentException expected) { rejected = true; }
        assert rejected;
        assert CaptureHealth.rms(new short[0], 0) == 0;
        System.out.println("Capture health: waiting, missing/stalled frames, signal latches, PCM levels, and duration pass.");
    }
}
