package com.clockworkblack.yargconverter.core;

import java.util.Arrays;

/**
 * Streaming analysis of a separated vocal part: how loud the voice is and which note it is on,
 * about 86 times a second. Used to time lyrics to the singing and to give vocal notes their pitch.
 *
 * The audio is first brought down to a quarter of its sample rate (a voice's pitch and its
 * syllables are all well below 5 kHz), then each frame's pitch is found with the YIN method:
 * the delay at which the waveform best repeats itself is the length of one cycle.
 */
public final class VocalAnalyzer {
    /** Lowest and highest singing pitch looked for. */
    private static final double F0_MIN_HZ = 65.0, F0_MAX_HZ = 1100.0;
    /** YIN's "how well it repeats" threshold; lower is stricter. */
    private static final double YIN_THRESHOLD = 0.20;
    private static final int TAPS = 31;

    private final int inRate;
    private final int decim;
    private final int rate;
    private final int hop;
    private final int window;
    private final int maxLag;
    private final int minLag;
    private final float[] filter = new float[TAPS];
    private final float[] inBuf = new float[TAPS];
    private int inFill;
    private long inCount;

    private final float[] buf;
    private int filled;
    private final double[] diff;

    private float[] rms = new float[4096];
    private float[] midi = new float[4096];
    private float[] conf = new float[4096];
    private int frames;
    private long totalSamples;

    public VocalAnalyzer(int sampleRate) {
        if (sampleRate < 8000) throw new IllegalArgumentException("Unsupported sample rate " + sampleRate);
        inRate = sampleRate;
        decim = sampleRate >= 32000 ? 4 : sampleRate >= 16000 ? 2 : 1;
        rate = sampleRate / decim;
        // About 86 frames a second, like AudioAnalyzer, so times line up frame for frame.
        hop = Math.max(32, (int) Math.round(rate / 86.13));
        maxLag = (int) Math.ceil(rate / F0_MIN_HZ);
        minLag = Math.max(2, (int) Math.floor(rate / F0_MAX_HZ));
        window = maxLag + Math.max(256, (int) (rate * 0.035));
        buf = new float[window];
        diff = new double[maxLag + 2];
        // Low-pass at 0.4 of the new Nyquist frequency (windowed sinc).
        double cutoff = 0.4 / decim;
        double sum = 0;
        for (int i = 0; i < TAPS; i++) {
            int k = i - TAPS / 2;
            double sinc = k == 0 ? 2 * cutoff : Math.sin(2 * Math.PI * cutoff * k) / (Math.PI * k);
            double w = 0.54 - 0.46 * Math.cos(2 * Math.PI * i / (TAPS - 1));
            filter[i] = (float) (sinc * w);
            sum += filter[i];
        }
        for (int i = 0; i < TAPS; i++) filter[i] /= (float) sum;
    }

    public void feed(float[] mono, int off, int len) {
        totalSamples += len;
        for (int i = 0; i < len; i++) {
            System.arraycopy(inBuf, 1, inBuf, 0, TAPS - 1);
            inBuf[TAPS - 1] = mono[off + i];
            if (inFill < TAPS) inFill++;
            if (inCount++ % decim != 0) continue;
            float y = 0;
            if (decim == 1) {
                y = inBuf[TAPS - 1];
            } else {
                for (int k = 0; k < TAPS; k++) y += filter[k] * inBuf[k];
            }
            push(y);
        }
    }

    private void push(float y) {
        buf[filled++] = y;
        if (filled == window) {
            processFrame();
            System.arraycopy(buf, hop, buf, 0, window - hop);
            filled = window - hop;
        }
    }

    private void processFrame() {
        if (frames == rms.length) {
            int n = frames * 2;
            rms = Arrays.copyOf(rms, n);
            midi = Arrays.copyOf(midi, n);
            conf = Arrays.copyOf(conf, n);
        }
        int w = window - maxLag;
        // Loudness of the newest stretch (the part the pitch describes best).
        double e = 0;
        for (int i = window - w; i < window; i++) e += buf[i] * buf[i];
        float level = (float) Math.sqrt(e / w);
        rms[frames] = level;
        midi[frames] = Float.NaN;
        conf[frames] = 0f;
        if (level > 1e-4f) {
            // YIN difference function and its cumulative-mean normalisation.
            diff[0] = 1;
            double running = 0;
            int best = -1;
            for (int lag = 1; lag <= maxLag; lag++) {
                double d = 0;
                for (int i = 0; i < w; i++) {
                    double x = buf[i] - buf[i + lag];
                    d += x * x;
                }
                running += d;
                diff[lag] = running > 0 ? d * lag / running : 1;
            }
            for (int lag = minLag; lag < maxLag; lag++) {
                if (diff[lag] < YIN_THRESHOLD) {
                    while (lag + 1 < maxLag && diff[lag + 1] < diff[lag]) lag++;
                    best = lag;
                    break;
                }
            }
            if (best < 0) {
                // No clear repeat: take the best one, but only trust it if it is fairly clear.
                double min = 1;
                for (int lag = minLag; lag < maxLag; lag++) {
                    if (diff[lag] < min) {
                        min = diff[lag];
                        best = lag;
                    }
                }
                if (min > 0.45) best = -1;
            }
            if (best > minLag && best < maxLag) {
                double a = diff[best - 1], b = diff[best], c = diff[best + 1];
                double denom = a - 2 * b + c;
                double shift = Math.abs(denom) > 1e-12 ? Math.max(-0.5, Math.min(0.5, 0.5 * (a - c) / denom)) : 0;
                double hz = rate / (best + shift);
                midi[frames] = (float) (69 + 12 * Math.log(hz / 440.0) / Math.log(2));
                conf[frames] = (float) Math.max(0, Math.min(1, 1 - b));
            }
        }
        frames++;
    }

    /** Per-frame measurements of the vocals. */
    public static final class Track {
        public final double fps;
        /** Seconds from the start of the song to the moment frame 0 describes. */
        public final double frameOffset;
        public final double duration;
        public final float[] rms;
        /** Sung pitch as a MIDI note number (fractional), NaN when there is no clear pitch. */
        public final float[] midi;
        /** 0..1: how clear the pitch is. */
        public final float[] conf;

        public Track(double fps, double frameOffset, double duration, float[] rms, float[] midi, float[] conf) {
            this.fps = fps;
            this.frameOffset = frameOffset;
            this.duration = duration;
            this.rms = rms;
            this.midi = midi;
            this.conf = conf;
        }

        public int frames() {
            return rms.length;
        }

        public double timeOf(int frame) {
            return frameOffset + frame / fps;
        }

        public int frameAt(double time) {
            int f = (int) Math.round((time - frameOffset) * fps);
            return Math.max(0, Math.min(frames() - 1, f));
        }
    }

    public Track finish() {
        double fps = (double) rate / hop;
        // A frame describes the newest part of its window: the middle of the last stretch.
        double offset = (window - (window - maxLag) / 2.0) / rate + (TAPS / 2.0) / inRate;
        return new Track(fps, offset, (double) totalSamples / inRate,
                Arrays.copyOf(rms, frames), Arrays.copyOf(midi, frames), Arrays.copyOf(conf, frames));
    }
}
