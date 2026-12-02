package com.clockworkblack.yargconverter.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Turns timed lyric lines into a vocal part: one phrase per line, one note per sung syllable.
 * YARG shows these in its lyric bar and on the vocals track, where they can be sung.
 *
 * A lyrics file only says when each line starts. When the separated vocals are available, the
 * syllables are placed on the singing itself: the line starts where the voice comes in, each
 * syllable lands on the next place the voice starts a new sound, the phrase ends where the voice
 * stops (so the lyrics neither race ahead of a drawn-out note nor hang on after the line), and
 * each note gets the pitch that was sung. Lines delivered faster than anyone sings (rap) become
 * spoken notes, which score on rhythm rather than pitch.
 *
 * Without the separated vocals there is no pitch to go on: the syllables are spread at an
 * unhurried singing pace that always stops before the next line and before the song ends, and
 * every note is a spoken one.
 */
public final class LyricsCharter {
    private LyricsCharter() {}

    /** One sung syllable. */
    public static final class Note {
        public long tick;
        public long end;
        /** The syllable as written to the chart, with its "-" (joins the next) and "#" (spoken) marks. */
        public String text;
        /** MIDI note sung, or -1 for a spoken note. */
        public int pitch;
        /** True for the second and later notes of a syllable that moves between notes (a "+" slide). */
        public boolean slide;
    }

    /** One lyric line. */
    public static final class Phrase {
        public long start;
        public long end;
        public final List<Note> notes = new ArrayList<>();
        /** Who sings it; empty means everyone. */
        public List<String> singers = new ArrayList<>();
        public boolean starPower;
        /** True when the line was placed on the separated vocals, false when it was paced. */
        public boolean onVoice;
    }

    public static final class Result {
        public final List<Phrase> phrases = new ArrayList<>();
        /** The singers named in the lyrics (empty when nobody was named). */
        public final List<String> vocalists = new ArrayList<>();
        /** Seconds the lyrics file's times were moved by to line up with the singing. */
        public double shift;
        public int pitchedNotes;
        public int spokenNotes;
        public int linesOnVoice;
        /** Lines dropped because they come after the song ends. */
        public int linesPastEnd;
    }

    /** Lines sung faster than this many syllables a second are rap: spoken notes. */
    static final double RAP_RATE = 5.5;
    /** Unhurried singing pace used when there is nothing to listen to: seconds per syllable. */
    static final double PACE = 0.42;
    private static final int MAX_VOCALISTS = 8;

    public static Result build(List<Lrc.Line> lines, TempoMap map, double duration) {
        return build(lines, map, duration, null);
    }

    /**
     * @param voice the separated vocals, or null to pace the lyrics instead
     */
    public static Result build(List<Lrc.Line> input, TempoMap map, double duration, VocalAnalyzer.Track voice) {
        Result r = new Result();
        List<Lrc.Line> lines = new ArrayList<>();
        for (Lrc.Line l : input) {
            if (words(l.text).isEmpty()) continue;
            // A line that starts in the last moments of the song (or after it, when the lyrics
            // were timed against a longer version) would only run on past the end.
            if (l.time >= duration - 0.5) {
                r.linesPastEnd++;
                continue;
            }
            lines.add(l);
        }
        for (Lrc.Line l : lines) {
            for (String s : l.singers) if (!r.vocalists.contains(s) && r.vocalists.size() < MAX_VOCALISTS) r.vocalists.add(s);
        }
        Voice v = voice == null ? null : Voice.of(voice);
        if (v != null) r.shift = v.bestShift(lines);

        double prevEnd = 0;
        for (int i = 0; i < lines.size(); i++) {
            Lrc.Line line = lines.get(i);
            double start = clampTime(line.time + r.shift, duration);
            double next = i + 1 < lines.size() ? clampTime(lines.get(i + 1).time + r.shift, duration) : duration;
            List<Syl> syls = syllables(line);
            if (syls.isEmpty()) continue;
            anchorWords(syls, line, r.shift);

            boolean placed = v != null && v.place(syls, prevEnd + 0.02, start, next, duration);
            if (!placed) pace(syls, Math.max(prevEnd + 0.02, start), next, duration);

            Phrase p = toPhrase(syls, map, r.phrases.isEmpty() ? 0 : r.phrases.get(r.phrases.size() - 1).end + 1);
            if (p == null) continue;
            p.onVoice = placed;
            if (placed) r.linesOnVoice++;
            for (String s : line.singers) if (r.vocalists.contains(s)) p.singers.add(s);
            r.phrases.add(p);
            prevEnd = syls.get(syls.size() - 1).end;
        }
        // Star Power on every fourth line, the way vocal charts spread it out.
        for (int i = 2; i < r.phrases.size(); i += 4) r.phrases.get(i).starPower = true;
        for (Phrase p : r.phrases) {
            for (Note n : p.notes) {
                if (n.pitch < 0) r.spokenNotes++;
                else r.pitchedNotes++;
            }
        }
        return r;
    }

    private static double clampTime(double t, double duration) {
        return Math.max(0, Math.min(duration, t));
    }

    // ------------------------------------------------------------------ syllables

    /** A syllable while it is being timed, in seconds. */
    static final class Syl {
        String text;
        boolean joinNext;
        boolean wordStart;
        int weight;
        double start = Double.NaN, end = Double.NaN;
        /** Set when the lyrics file timed this word itself. */
        double anchor = Double.NaN;
        /** Sung pitch of each part of the syllable (more than one when it slides), empty when spoken. */
        final List<float[]> parts = new ArrayList<>(); // {start, end, midi}
    }

    private static List<Syl> syllables(Lrc.Line line) {
        List<Syl> out = new ArrayList<>();
        for (String w : words(line.text)) {
            List<String> pieces = Syllables.split(w);
            for (int k = 0; k < pieces.size(); k++) {
                Syl s = new Syl();
                s.text = pieces.get(k);
                s.joinNext = k + 1 < pieces.size();
                s.wordStart = k == 0;
                int letters = 0;
                for (int c = 0; c < s.text.length(); c++) if (Character.isLetterOrDigit(s.text.charAt(c))) letters++;
                s.weight = 6 + Math.min(letters, 8);
                out.add(s);
            }
        }
        return out;
    }

    /** Word times from the lyrics file (enhanced .lrc) are used as they are. */
    private static void anchorWords(List<Syl> syls, Lrc.Line line, double shift) {
        if (line.wordTimes == null) return;
        int word = -1;
        for (Syl s : syls) {
            if (s.wordStart) word++;
            if (s.wordStart && word < line.wordTimes.length && !Double.isNaN(line.wordTimes[word])) {
                s.anchor = line.wordTimes[word] + shift;
            }
        }
        // Anchors must move forwards.
        double last = -1;
        for (Syl s : syls) {
            if (Double.isNaN(s.anchor)) continue;
            if (s.anchor <= last + 0.05) s.anchor = Double.NaN;
            else last = s.anchor;
        }
    }

    /**
     * Spreads the syllables over the time up to the next line at an unhurried pace, never past
     * the next line or the end of the song. All notes are spoken (there is no pitch to go on).
     */
    private static void pace(List<Syl> syls, double start, double next, double duration) {
        double limit = Math.min(next - 0.15, duration - 0.1);
        double avail = Math.max(0.12 * syls.size(), limit - start);
        double span = Math.min(avail, 0.3 + PACE * syls.size());
        if (limit - start < 0.12 * syls.size()) span = Math.max(0.06 * syls.size(), limit - start);
        double end = start + span;
        // Words the lyrics file timed may stretch the line.
        for (Syl s : syls) if (!Double.isNaN(s.anchor) && s.anchor + 0.2 > end) end = Math.min(Math.max(limit, start + span), s.anchor + 0.35);
        spread(syls, start, end, null);
        for (int i = 0; i < syls.size(); i++) {
            Syl s = syls.get(i);
            s.end = i + 1 < syls.size() ? syls.get(i + 1).start - 0.04 : end;
            if (s.end < s.start + 0.04) s.end = s.start + 0.04;
        }
    }

    /**
     * Gives every syllable a start time between {@code from} and {@code to}, in proportion to its
     * length, measured along the voiced time only when {@code clock} is given (pauses get no
     * syllables). Anchored syllables keep their times and the rest fill in around them.
     */
    private static void spread(List<Syl> syls, double from, double to, double[] clock) {
        int n = syls.size();
        double[] at = new double[n];
        // Segments between anchors (the first syllable is anchored at "from" unless timed).
        List<Integer> fixed = new ArrayList<>();
        double[] fixedAt = new double[n + 1];
        for (int i = 0; i < n; i++) {
            Syl s = syls.get(i);
            if (i == 0) {
                fixed.add(0);
                fixedAt[0] = !Double.isNaN(s.anchor) ? Math.max(from - 0.3, s.anchor) : from;
            } else if (!Double.isNaN(s.anchor) && s.anchor > fixedAt[fixed.get(fixed.size() - 1)] && s.anchor < to) {
                fixed.add(i);
                fixedAt[i] = s.anchor;
            }
        }
        for (int f = 0; f < fixed.size(); f++) {
            int a = fixed.get(f);
            int b = f + 1 < fixed.size() ? fixed.get(f + 1) : n;
            double ta = fixedAt[a];
            double tb = b < n ? fixedAt[b] : to;
            double total = 0;
            for (int i = a; i < b; i++) total += syls.get(i).weight;
            double acc = 0;
            for (int i = a; i < b; i++) {
                double frac = total > 0 ? acc / total : 0;
                at[i] = clock == null ? ta + frac * (tb - ta) : along(clock, ta, tb, frac);
                acc += syls.get(i).weight;
            }
            at[a] = ta;
        }
        for (int i = 0; i < n; i++) syls.get(i).start = at[i];
    }

    /** The moment {@code frac} of the voiced time between {@code a} and {@code b} has passed. */
    private static double along(double[] clock, double a, double b, double frac) {
        // clock: {time0, voiced0, time1, voiced1, ...}: voiced seconds so far at each time.
        double va = voicedAt(clock, a), vb = voicedAt(clock, b);
        if (vb - va < 1e-3) return a + frac * (b - a);
        double target = va + frac * (vb - va);
        for (int i = 2; i < clock.length; i += 2) {
            if (clock[i + 1] >= target) {
                double t0 = clock[i - 2], v0 = clock[i - 1], t1 = clock[i], v1 = clock[i + 1];
                double t = v1 > v0 ? t0 + (target - v0) / (v1 - v0) * (t1 - t0) : t1;
                return Math.max(a, Math.min(b, t));
            }
        }
        return b;
    }

    private static double voicedAt(double[] clock, double t) {
        if (t <= clock[0]) return clock[1];
        for (int i = 2; i < clock.length; i += 2) {
            if (clock[i] >= t) {
                double t0 = clock[i - 2], v0 = clock[i - 1], t1 = clock[i], v1 = clock[i + 1];
                return t1 > t0 ? v0 + (t - t0) / (t1 - t0) * (v1 - v0) : v1;
            }
        }
        return clock[clock.length - 1];
    }

    // ------------------------------------------------------------------ listening to the vocals

    /** The separated vocals, prepared for timing lyrics. */
    /** Line alignment: cost of a syllable on no new sound, of leaving one unused, of straying. */
    private static final double VIRTUAL_COST = 1.2, SKIP_COST = 0.6, DEVIATION_COST = 4.0;

    private static final class Voice {
        final VocalAnalyzer.Track t;
        final boolean[] active;
        final int[] activePrefix;
        /** Where the voice starts a new sound: frame and strength. */
        final int[] onsetFrame;
        final float[] onsetStrength;

        private Voice(VocalAnalyzer.Track t, boolean[] active, int[] onsetFrame, float[] onsetStrength) {
            this.t = t;
            this.active = active;
            this.onsetFrame = onsetFrame;
            this.onsetStrength = onsetStrength;
            activePrefix = new int[active.length + 1];
            for (int i = 0; i < active.length; i++) activePrefix[i + 1] = activePrefix[i] + (active[i] ? 1 : 0);
        }

        static Voice of(VocalAnalyzer.Track t) {
            int n = t.frames();
            if (n < 50) return null;
            float[] level = new float[n];
            for (int i = 0; i < n; i++) {
                float s = 0;
                int c = 0;
                for (int k = Math.max(0, i - 1); k <= Math.min(n - 1, i + 1); k++) {
                    s += t.rms[k];
                    c++;
                }
                level[i] = s / c;
            }
            float[] sorted = level.clone();
            Arrays.sort(sorted);
            float loud = sorted[(int) (n * 0.95)];
            // Nothing that sounds like a voice: an instrumental, or a separation that found no vocals.
            if (loud < 2e-3f) return null;
            boolean[] active = new boolean[n];
            for (int i = 0; i < n; i++) active[i] = level[i] > 0.1f * loud;
            // Consonants and breaths between syllables are part of the singing.
            int bridge = (int) Math.round(t.fps * 0.08);
            int i = 0;
            while (i < n) {
                if (active[i]) {
                    i++;
                    continue;
                }
                int j = i;
                while (j < n && !active[j]) j++;
                if (i > 0 && j < n && j - i <= bridge) for (int k = i; k < j; k++) active[k] = true;
                i = j;
            }
            int activeCount = 0;
            for (boolean a : active) if (a) activeCount++;
            if (activeCount < t.fps * 3) return null;

            // New sounds: the voice coming in, a jump in loudness (a new syllable after a
            // consonant), or a move to a different note.
            float[] logLevel = new float[n];
            for (int k = 0; k < n; k++) logLevel[k] = (float) Math.log(level[k] + 1e-5);
            float[] score = new float[n];
            for (int k = 1; k < n; k++) {
                if (active[k] && !active[k - 1]) score[k] = Math.max(score[k], 3f);
                float min = logLevel[k];
                for (int b = Math.max(0, k - 6); b < k; b++) min = Math.min(min, logLevel[b]);
                float rise = logLevel[k] - min;
                if (rise > 0.6f && (active[k] || (k + 2 < n && active[k + 2]))) score[k] = Math.max(score[k], rise);
                if (k >= 6 && k + 6 < n) {
                    float before = median(t.midi, t.conf, k - 6, k);
                    float after = median(t.midi, t.conf, k, k + 6);
                    if (!Float.isNaN(before) && !Float.isNaN(after) && Math.abs(after - before) >= 1.5f) {
                        score[k] = Math.max(score[k], 1.0f);
                    }
                }
            }
            List<Integer> frames = new ArrayList<>();
            List<Float> strengths = new ArrayList<>();
            int near = Math.max(2, (int) Math.round(t.fps * 0.05));
            for (int k = 1; k < n; k++) {
                if (score[k] <= 0) continue;
                boolean peak = true;
                for (int b = Math.max(0, k - near); b <= Math.min(n - 1, k + near) && peak; b++) {
                    if (score[b] > score[k] || (score[b] == score[k] && b < k)) peak = false;
                }
                if (!peak) continue;
                // A rise in loudness peaks near the top of the attack; the sound began
                // earlier, about where it was half way up.
                int at = k;
                if (!(active[k] && !active[k - 1])) {
                    int m = k;
                    for (int b = Math.max(0, k - 6); b < k; b++) if (logLevel[b] < logLevel[m]) m = b;
                    if (m < k) {
                        float half = logLevel[m] + 0.5f * (logLevel[k] - logLevel[m]);
                        at = m + 1;
                        while (at < k && logLevel[at] < half) at++;
                    }
                }
                if (!frames.isEmpty() && frames.get(frames.size() - 1) >= at) continue;
                frames.add(at);
                strengths.add(score[k]);
            }
            int[] f = new int[frames.size()];
            float[] s = new float[frames.size()];
            for (int k = 0; k < f.length; k++) {
                f[k] = frames.get(k);
                s[k] = strengths.get(k);
            }
            return new Voice(t, active, f, s);
        }

        double activeShare(double a, double b) {
            int fa = t.frameAt(a), fb = t.frameAt(b);
            if (fb <= fa) return 0;
            return (activePrefix[fb] - activePrefix[fa]) / (double) (fb - fa);
        }

        /**
         * How far the lyrics file's times are off the singing, as one shift for the whole song
         * (files are often timed a little early or late, or against a copy with a different
         * lead-in). The shift that puts the most line starts where the voice comes in wins.
         */
        double bestShift(List<Lrc.Line> lines) {
            if (lines.size() < 4) return 0;
            double best = 0, bestScore = score(lines, 0), zero = bestScore;
            for (double d = -2.0; d <= 2.0001; d += 0.02) {
                double s = score(lines, d);
                if (s > bestScore + 1e-9) {
                    bestScore = s;
                    best = d;
                }
            }
            if (Math.abs(best) < 0.06 || bestScore - zero < 0.08 * lines.size()) return 0;
            return Math.round(best * 100) / 100.0;
        }

        private double score(List<Lrc.Line> lines, double d) {
            double s = 0;
            for (Lrc.Line l : lines) {
                double t0 = l.time + d;
                s += activeShare(t0, t0 + 0.5) - activeShare(t0 - 0.45, t0 - 0.05);
            }
            return s;
        }

        /**
         * Places one line's syllables on the singing between {@code lo} and the next line.
         * @return false when no singing was found there (the line is then paced instead)
         */
        boolean place(List<Syl> syls, double lo, double stamp, double next, double duration) {
            int k = syls.size();
            double hi = Math.min(duration, next - 0.12);
            lo = Math.max(lo, stamp - 0.35);
            if (hi - lo < 0.25) return false;
            int n = t.frames();
            int f = t.frameAt(lo);
            int last = t.frameAt(Math.min(hi, stamp + 2.5));
            int need = Math.max(1, (int) Math.round(t.fps * 0.06));
            int startFrame = -1;
            for (; f <= last; f++) {
                if (!active[f]) continue;
                int run = 0;
                while (f + run < n && active[f + run] && run < need) run++;
                if (run >= need) {
                    startFrame = f;
                    break;
                }
            }
            if (startFrame < 0) return false;
            double start = Math.max(lo, t.timeOf(startFrame));
            // Line up with where the sound starts, if that is a touch earlier.
            int on = nearestOnset(start - 0.05, start + 0.1, start, 0.1);
            if (on >= 0 && t.timeOf(onsetFrame[on]) >= lo) start = Math.max(lo, t.timeOf(onsetFrame[on]));

            // Follow the singing until it pauses after enough of it for this many syllables.
            int hiFrame = t.frameAt(hi);
            double enough = Math.max(0.35, 0.16 * k);
            double voiced = 0;
            int endFrame = startFrame;
            int i = startFrame;
            while (i <= hiFrame) {
                if (!active[i]) {
                    int j = i;
                    while (j <= hiFrame && !active[j]) j++;
                    double gap = (j - i) / t.fps;
                    if (j > hiFrame) break;
                    if ((gap > 0.45 && voiced >= enough) || gap > 1.6) break;
                    i = j;
                    continue;
                }
                voiced += 1 / t.fps;
                endFrame = i;
                i++;
            }
            double end = Math.min(hi, t.timeOf(endFrame) + 0.06);
            if (end - start < 0.06 * k) end = Math.min(hi, start + 0.06 * k);
            if (end <= start + 0.1) return false;

            // A voiced-time clock over the line: pauses inside it get no syllables.
            int fa = t.frameAt(start), fb = t.frameAt(end);
            double[] clock = new double[2 * (fb - fa + 2)];
            double v = 0;
            int c = 0;
            for (int x = fa; x <= fb + 1; x++) {
                clock[c++] = t.timeOf(x);
                clock[c++] = v;
                if (x < n && active[x]) v += 1 / t.fps;
            }
            boolean useClock = v >= 0.08 * k;
            spread(syls, start, end, useClock ? clock : null);

            // Move the syllables onto the new sounds the voice makes, the whole line at once.
            double avg = (useClock ? v : end - start) / k;
            double minGap = Math.min(0.07, 0.6 * avg);
            align(syls, start, end, useClock ? clock : null, minGap);
            // Each syllable lasts until the next, or until the voice pauses before it.
            for (int s = 0; s < k; s++) {
                Syl y = syls.get(s);
                double stop = s + 1 < k ? syls.get(s + 1).start : end;
                double cut = stop;
                int ya = t.frameAt(y.start + 0.06), yb = t.frameAt(stop);
                int quiet = 0;
                int needQuiet = (int) Math.round(t.fps * 0.12);
                for (int x = ya; x < yb; x++) {
                    if (!active[x]) {
                        if (++quiet >= needQuiet) {
                            cut = t.timeOf(x - quiet + 1);
                            break;
                        }
                    } else {
                        quiet = 0;
                    }
                }
                y.end = Math.max(y.start + 0.05, Math.min(cut, stop - (s + 1 < k ? 0.02 : 0)));
            }
            pitch(syls);
            return true;
        }

        /**
         * Picks, for every syllable after the first, either one of the new sounds the voice makes
         * in the line or (when none fits) its evenly spread time. The best choice for the whole
         * line wins: strong new sounds used, few left unused between syllables (each one is
         * usually a syllable of its own), and syllables not far from their spread positions. So
         * one missed sound does not push every later syllable onto the wrong one.
         */
        private void align(List<Syl> syls, double start, double end, double[] clock, double minGap) {
            int k = syls.size();
            if (k < 2) return;
            // The new sounds inside the line (not the one that starts it).
            List<Double> ot = new ArrayList<>();
            List<Float> os = new ArrayList<>();
            for (int o = lowerBound(t.frameAt(start)); o < onsetFrame.length; o++) {
                double x = t.timeOf(onsetFrame[o]);
                if (x >= end) break;
                if (x <= start + 0.04) continue;
                ot.add(x);
                os.add(onsetStrength[o]);
            }
            int m = ot.size();
            double[] prefix = new double[m + 1];
            for (int j = 0; j < m; j++) prefix[j + 1] = prefix[j] + os.get(j);
            double v0 = clock != null ? voicedAt(clock, start) : start;
            double vTotal = Math.max(1e-3, (clock != null ? voicedAt(clock, end) : end) - v0);

            // Choices per syllable: {time, gain, onset index or -1}.
            List<double[]>[] choices = new List[k];
            for (int s = 1; s < k; s++) {
                Syl y = syls.get(s);
                List<double[]> c = new ArrayList<>();
                choices[s] = c;
                if (!Double.isNaN(y.anchor)) {
                    c.add(new double[] {y.start, 0, -1});
                    continue;
                }
                double est = clock != null ? voicedAt(clock, y.start) : y.start;
                c.add(new double[] {y.start, -VIRTUAL_COST, -1});
                for (int j = 0; j < m; j++) {
                    double x = ot.get(j);
                    double dev = Math.abs((clock != null ? voicedAt(clock, x) : x) - est) / vTotal;
                    if (dev > 0.45) continue;
                    c.add(new double[] {x, os.get(j) - DEVIATION_COST * dev, j});
                }
            }
            double[][] best = new double[k][];
            int[][] from = new int[k][];
            for (int s = 1; s < k; s++) {
                List<double[]> c = choices[s];
                best[s] = new double[c.size()];
                from[s] = new int[c.size()];
                for (int a = 0; a < c.size(); a++) {
                    double[] here = c.get(a);
                    best[s][a] = Double.NEGATIVE_INFINITY;
                    if (s == 1) {
                        if (here[0] >= start + minGap) best[s][a] = here[1] - SKIP_COST * skipped(ot, prefix, start + 0.04, -1, here);
                        continue;
                    }
                    List<double[]> pc = choices[s - 1];
                    for (int b = 0; b < pc.size(); b++) {
                        double[] prev = pc.get(b);
                        if (best[s - 1][b] == Double.NEGATIVE_INFINITY || here[0] < prev[0] + minGap) continue;
                        // An onset cannot carry two syllables.
                        if (here[2] >= 0 && here[2] == prev[2]) continue;
                        double score = best[s - 1][b] + here[1] - SKIP_COST * skipped(ot, prefix, prev[0], (int) prev[2], here);
                        if (score > best[s][a]) {
                            best[s][a] = score;
                            from[s][a] = b;
                        }
                    }
                }
            }
            // New sounds after the last syllable starts are left unused too, unless it is long
            // enough to be sung as a run.
            int pick = -1;
            double top = Double.NEGATIVE_INFINITY;
            List<double[]> lastChoices = choices[k - 1];
            for (int a = 0; a < lastChoices.size(); a++) {
                if (best[k - 1][a] == Double.NEGATIVE_INFINITY) continue;
                double[] here = lastChoices.get(a);
                if (here[0] > end - minGap) continue;
                double tail = SKIP_COST * 0.5 * skipped(ot, prefix, here[0], (int) here[2], new double[] {end, 0, -1});
                if (best[k - 1][a] - tail > top) {
                    top = best[k - 1][a] - tail;
                    pick = a;
                }
            }
            if (pick < 0) return; // keep the spread times
            for (int s = k - 1; s >= 1; s--) {
                syls.get(s).start = choices[s].get(pick)[0];
                pick = from[s][pick];
            }
        }

        /** Strength of the new sounds strictly between two choices (onsets themselves excluded). */
        private static double skipped(List<Double> ot, double[] prefix, double after, int afterIndex, double[] here) {
            int lo = afterIndex >= 0 ? afterIndex + 1 : upper(ot, after);
            int hi = here[2] >= 0 ? (int) here[2] : upper(ot, here[0] - 1e-9);
            return hi > lo ? prefix[hi] - prefix[lo] : 0;
        }

        /** Index of the first onset later than {@code x}. */
        private static int upper(List<Double> ot, double x) {
            int lo = 0, hi = ot.size();
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (ot.get(mid) <= x) lo = mid + 1;
                else hi = mid;
            }
            return lo;
        }

        private int nearestOnset(double a, double b, double target, double tol) {
            int best = -1;
            double bestScore = 0;
            int lo = lowerBound(t.frameAt(a));
            for (int o = lo; o < onsetFrame.length; o++) {
                double ot = t.timeOf(onsetFrame[o]);
                if (ot > b) break;
                if (ot < a) continue;
                double s = onsetStrength[o] / (1 + Math.abs(ot - target) / tol);
                if (s > bestScore) {
                    bestScore = s;
                    best = o;
                }
            }
            return best;
        }

        private int lowerBound(int frame) {
            int lo = 0, hi = onsetFrame.length;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (onsetFrame[mid] < frame) lo = mid + 1;
                else hi = mid;
            }
            return lo;
        }

        /** Reads the sung note of every syllable; a line delivered like rap stays spoken. */
        private void pitch(List<Syl> syls) {
            int k = syls.size();
            double span = syls.get(k - 1).end - syls.get(0).start;
            if (span > 0 && k / span > RAP_RATE && k >= 4) return;
            int pitched = 0;
            float[] centre = new float[k];
            for (int s = 0; s < k; s++) {
                Syl y = syls.get(s);
                centre[s] = Float.NaN;
                int a = t.frameAt(y.start + 0.03), b = t.frameAt(y.end - 0.02);
                if (b < a) b = a;
                float m = median(t.midi, t.conf, a, b + 1);
                int count = countPitched(a, b + 1);
                if (!Float.isNaN(m) && count >= Math.max(2, 0.35 * (b - a + 1))) {
                    centre[s] = m;
                    pitched++;
                }
            }
            // Mostly unpitched (whispered, spoken, or the separation is unsure): spoken notes.
            if (pitched < 0.5 * k) return;
            // Octave slips: keep every note within reach of the line's middle.
            float[] known = new float[pitched];
            int c = 0;
            for (float v : centre) if (!Float.isNaN(v)) known[c++] = v;
            Arrays.sort(known);
            float mid = known[known.length / 2];
            for (int s = 0; s < k; s++) {
                if (Float.isNaN(centre[s])) {
                    // A syllable with no clear pitch takes its neighbour's.
                    float near = Float.NaN;
                    for (int d = 1; d < k && Float.isNaN(near); d++) {
                        if (s - d >= 0 && !Float.isNaN(centre[s - d])) near = centre[s - d];
                        else if (s + d < k && !Float.isNaN(centre[s + d])) near = centre[s + d];
                    }
                    centre[s] = near;
                }
                centre[s] = fold(centre[s], mid);
            }
            for (int s = 0; s < k; s++) {
                Syl y = syls.get(s);
                List<float[]> segs = slides(y, centre[s], mid);
                y.parts.addAll(segs);
            }
        }

        /** Splits a long syllable where the voice moves to another note and holds it (a run). */
        private List<float[]> slides(Syl y, float centre, float mid) {
            List<float[]> out = new ArrayList<>();
            double len = y.end - y.start;
            if (len < 0.4) {
                out.add(new float[] {(float) y.start, (float) y.end, centre});
                return out;
            }
            int a = t.frameAt(y.start + 0.03), b = t.frameAt(y.end - 0.02);
            int hold = (int) Math.round(t.fps * 0.12);
            float current = median(t.midi, t.conf, a, Math.min(b, a + 6));
            if (Float.isNaN(current)) current = centre;
            current = fold(current, mid);
            double segStart = y.start;
            int moved = 0;
            for (int x = a; x <= b && out.size() < 3; x++) {
                float here = median(t.midi, t.conf, Math.max(a, x - 2), Math.min(b, x + 2) + 1);
                if (Float.isNaN(here)) {
                    moved = 0;
                    continue;
                }
                here = fold(here, mid);
                if (Math.abs(here - current) >= 1.2f) {
                    if (++moved >= hold) {
                        int at = x - moved + 1;
                        double when = t.timeOf(at);
                        if (when - segStart >= 0.1 && y.end - when >= 0.1) {
                            out.add(new float[] {(float) segStart, (float) when, current});
                            segStart = when;
                            float next = median(t.midi, t.conf, at, Math.min(b, at + 8) + 1);
                            current = Float.isNaN(next) ? here : fold(next, mid);
                        }
                        moved = 0;
                    }
                } else {
                    moved = 0;
                }
            }
            out.add(new float[] {(float) segStart, (float) y.end, current});
            return out;
        }

        private int countPitched(int a, int b) {
            int c = 0;
            for (int x = Math.max(0, a); x < Math.min(t.frames(), b); x++) if (active[x] && !Float.isNaN(t.midi[x]) && t.conf[x] >= 0.55f) c++;
            return c;
        }
    }

    private static float fold(float p, float mid) {
        if (Float.isNaN(p)) return p;
        while (p - mid > 8f) p -= 12f;
        while (mid - p > 8f) p += 12f;
        return p;
    }

    /** Median pitch of the clear readings in frames [a, b), NaN if there are none. */
    private static float median(float[] midi, float[] conf, int a, int b) {
        a = Math.max(0, a);
        b = Math.min(midi.length, b);
        int n = 0;
        float[] v = new float[Math.max(0, b - a)];
        for (int i = a; i < b; i++) if (!Float.isNaN(midi[i]) && conf[i] >= 0.55f) v[n++] = midi[i];
        if (n == 0) return Float.NaN;
        Arrays.sort(v, 0, n);
        return v[n / 2];
    }

    // ------------------------------------------------------------------ to chart ticks

    /** Lowest and highest note YARG's vocal track shows. */
    private static final int LOW = 36, HIGH = 84;
    /** Shortest note, and the gap left between notes that do not slide into each other. */
    private static final long MIN_TICKS = 12, GAP_TICKS = 3;

    private static Phrase toPhrase(List<Syl> syls, TempoMap map, long floor) {
        Phrase p = new Phrase();
        long prevEnd = floor - GAP_TICKS;
        for (int s = 0; s < syls.size(); s++) {
            Syl y = syls.get(s);
            boolean spoken = y.parts.isEmpty();
            List<float[]> parts = spoken ? new ArrayList<float[]>() : y.parts;
            if (spoken) parts.add(new float[] {(float) y.start, (float) y.end, Float.NaN});
            for (int k = 0; k < parts.size(); k++) {
                float[] part = parts.get(k);
                Note n = new Note();
                n.slide = k > 0;
                long tick = map.timeToTick(part[0]);
                long min = n.slide ? prevEnd : prevEnd + GAP_TICKS;
                if (tick < min) tick = min;
                n.tick = tick;
                n.end = Math.max(tick + MIN_TICKS, map.timeToTick(part[1]));
                n.pitch = spoken ? -1 : clampPitch(Math.round(part[2]));
                if (n.slide) {
                    n.text = "+";
                } else {
                    n.text = y.text + (y.joinNext ? "-" : "") + (spoken ? "#" : "");
                }
                // A slide needs the note before it to run right up to it.
                if (n.slide && !p.notes.isEmpty()) p.notes.get(p.notes.size() - 1).end = n.tick;
                p.notes.add(n);
                prevEnd = n.end;
            }
        }
        if (p.notes.isEmpty()) return null;
        // Notes must not overlap: trim each to just before the next (slides join exactly).
        for (int i = 0; i + 1 < p.notes.size(); i++) {
            Note a = p.notes.get(i), b = p.notes.get(i + 1);
            long limit = b.slide ? b.tick : b.tick - GAP_TICKS;
            if (a.end > limit) a.end = Math.max(a.tick + 1, limit);
            if (b.slide) a.end = b.tick;
        }
        p.start = p.notes.get(0).tick;
        p.end = p.notes.get(p.notes.size() - 1).end;
        return p;
    }

    private static int clampPitch(int p) {
        while (p < LOW) p += 12;
        while (p > HIGH) p -= 12;
        return p;
    }

    /** Splits a line into words that are safe to put inside a chart's lyric events. */
    static List<String> words(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        for (String raw : text.trim().split("\\s+")) {
            String w = raw.replace("\"", "").replace("“", "").replace("”", "")
                    .replace("[", "").replace("]", "").replace("{", "").replace("}", "");
            // These characters are control codes in vocal charts (joins, pitch flags, hidden text).
            w = w.replaceAll("[+#^%$/§_*=]", "");
            if (w.endsWith("-")) w = w.substring(0, w.length() - 1) + "=";
            w = w.replaceAll("^-+", "");
            if (!w.isEmpty() && !w.equals("=")) out.add(w);
        }
        return out;
    }
}
