import com.clockworkblack.yargconverter.core.AudioAnalyzer;
import com.clockworkblack.yargconverter.core.Features;
import com.clockworkblack.yargconverter.core.GuitarCharter;
import com.clockworkblack.yargconverter.core.Lrc;
import com.clockworkblack.yargconverter.core.SongMeta;
import com.clockworkblack.yargconverter.core.SongWriter;
import com.clockworkblack.yargconverter.core.TempoMap;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Self-contained checks for the chart engine. No Android and no test framework needed:
 *   javac -d out $(find ../app/src/main/java -path '*core*' -name '*.java') CoreTest.java
 *   java -cp out CoreTest
 * With arguments it converts raw audio instead (mono 32-bit float little-endian):
 *   java -cp out CoreTest song.f32 44100 outDir [lyrics.lrc]
 */
public final class CoreTest {
    private static int failures;

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("sample")) {
            VocalTest.writeSample(new File(args[1]));
            return;
        }
        if (args.length >= 3) {
            cli(args);
            return;
        }
        synthetic(44100, 128.0, 0.31, 70, 1);
        synthetic(48000, 93.0, 0.05, 60, 2);
        synthetic(44100, 150.0, 0.62, 45, 3);
        synthetic(22050, 110.0, 0.20, 40, 4);
        band("Band, steady 118 BPM", new SynthBand(44100, 118.0, 0.0, 0.40, 4, 7), 4);
        band("Band, tempo drifting around 104 BPM", new SynthBand(44100, 104.0, 0.03, 0.25, 4, 7), 4);
        band("Band, fast 142 BPM at 48 kHz", new SynthBand(48000, 142.0, 0.015, 0.10, 4, 7), 4);
        band("Band, busy mix 96 BPM", new SynthBand(44100, 96.0, 0.02, 0.50, 4, 7, true), 4);
        band("Band, waltz 126 BPM", new SynthBand(44100, 126.0, 0.0, 0.30, 3, 7), 3);
        rnb("Slow R&B, half-time 138 BPM, trap hi-hats, soft guitar", SynthBand.rnb(44100, 138.0, 9));
        rnb("Slow R&B, 72 BPM", SynthBand.rnb(44100, 72.0, 5));
        oddInputs();
        failures += StemTest.run();
        lyrics();
        failures += VocalTest.run();
        if (failures > 0) {
            System.out.println("FAILED: " + failures + " check(s)");
            System.exit(1);
        }
        System.out.println("All checks passed");
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            failures++;
            System.out.println("  FAIL: " + what);
        }
    }

    /**
     * A whole synthetic band with verses and choruses: checks that the charts follow the guitar,
     * that the same note keeps its fret, that higher notes go to higher frets, that repeated
     * sections get the same chart, and that chords and single notes are told apart.
     */
    private static void band(String name, SynthBand song, int beatsPerMeasure) throws Exception {
        System.out.println(name);
        AudioAnalyzer an = new AudioAnalyzer(song.sampleRate);
        for (int i = 0; i < song.audio.length; i += 4096) an.feed(song.audio, i, Math.min(4096, song.audio.length - i));
        SongWriter.Result r = SongWriter.analyze(an.finish(), null);
        ChartEval e = ChartEval.score(song, r);
        System.out.println(e.report());
        boolean four = beatsPerMeasure == 4;
        check(r.beatsPerMeasure == beatsPerMeasure, "measures of " + beatsPerMeasure + " beats (found " + r.beatsPerMeasure + ")");
        check(Math.abs(e.tempoRatio - 1) < 0.04, "tempo right");
        check(e.beatWorstMs < 40 && Math.abs(e.beatAvgMs) < 15, "beat grid tight");
        check(e.downbeatRate >= 0.9, "measures start on the downbeat");
        check(e.coverage >= (four ? 0.95 : 0.9), "guitar notes are charted");
        check(e.samePitchSameFret >= (four ? 0.85 : 0.7), "same note keeps its fret");
        check(e.rightDirection >= 0.6 && e.wrongDirection <= (four ? 0.1 : 0.2), "frets follow pitch");
        check(e.repeatMatch >= (four ? 0.85 : 0.7), "repeated sections get the same chart");
        check(e.chordAsChord >= (four ? 0.85 : 0.7) && e.singleAsSingle >= 0.85, "chords and single notes told apart");
        check(e.subset >= 0.99, "easier levels are thinned-out Expert");
        check(e.counts[0] < e.counts[1] && e.counts[1] < e.counts[2] && e.counts[2] <= e.counts[3], "note counts rise with difficulty");
        for (int d = 0; d < 4; d++) {
            for (GuitarCharter.Note n : r.chart.notes.get(d)) {
                int top = d == 0 ? 2 : d == 1 ? 3 : 4;
                check(n.lane >= 0 && n.lane <= top && n.lane2 <= top && n.lane2 != n.lane, "frets in range for level " + d);
                check(d != 0 || n.lane2 < 0, "no chords on Easy");
            }
        }
        validateMidi(new SongMeta(), r, false);
    }

    /**
     * Slow R&B (songs like Folded): soft guitar under busy trap hi-hats and an 808. The chart must
     * follow the guitar without lagging behind it, never chart the hats or the 808, and stay
     * playable: notes far enough apart for each level, hammer-ons only where a fret changes
     * quickly, and every other note strummed.
     */
    private static void rnb(String name, SynthBand song) throws Exception {
        System.out.println(name);
        AudioAnalyzer an = new AudioAnalyzer(song.sampleRate);
        for (int i = 0; i < song.audio.length; i += 4096) an.feed(song.audio, i, Math.min(4096, song.audio.length - i));
        SongWriter.Result r = SongWriter.analyze(an.finish(), null);
        ChartEval e = ChartEval.score(song, r);
        System.out.println(e.report());
        System.out.printf(java.util.Locale.US, "  timing: chart is %+.1f ms from the guitar on average%n", e.timingAvgMs);
        check(Math.abs(e.tempoRatio - 1) < 0.04 || Math.abs(e.tempoRatio - 2) < 0.08 || Math.abs(e.tempoRatio - 0.5) < 0.02, "tempo right or a clean double/half (" + e.tempoRatio + ")");
        check(e.coverage >= 0.85, "guitar notes are charted");
        int drumNotes = 0;
        for (GuitarCharter.Note n : r.chart.notes.get(3)) {
            double t = r.tempo.tickToTime(n.tick), near = 1;
            for (SynthBand.GuitarNote g : song.guitar) near = Math.min(near, Math.abs(g.time - t));
            for (double k : song.keysHits) near = Math.min(near, Math.abs(k - t));
            if (near > 0.045) drumNotes++;
        }
        System.out.printf(java.util.Locale.US, "  Expert notes on drums or 808 alone: %d of %d%n", drumNotes, r.chart.notes.get(3).size());
        check(drumNotes <= 0.03 * r.chart.notes.get(3).size(), "no notes from the hi-hats or the 808");
        check(Math.abs(e.timingAvgMs) <= 12, "notes do not lag behind the guitar");
        check(e.samePitchSameFret >= 0.8, "same note keeps its fret");
        check(e.subset >= 0.99, "easier levels are thinned-out Expert");
        check(e.counts[0] < e.counts[1] && e.counts[1] < e.counts[2] && e.counts[2] <= e.counts[3], "note counts rise with difficulty");
        String[] levels = {"Easy", "Medium", "Hard", "Expert"};
        for (int d = 0; d < 4; d++) {
            List<GuitarCharter.Note> notes = r.chart.notes.get(d);
            int tooClose = 0, badHopo = 0, hopos = 0;
            double shortest = 1e9;
            for (int i = 1; i < notes.size(); i++) {
                GuitarCharter.Note a = notes.get(i - 1), b = notes.get(i);
                double gap = r.tempo.tickToTime(b.tick) - r.tempo.tickToTime(a.tick);
                boolean same = a.lane == b.lane && a.lane2 == b.lane2;
                shortest = Math.min(shortest, gap);
                if (gap < (same ? GuitarCharter.sameFretGapSeconds(d) : GuitarCharter.minGapSeconds(d)) - 0.002) tooClose++;
                if (b.hopo) {
                    hopos++;
                    // A hammer-on needs a new fret, a single note, no sustain before it, and to come quickly.
                    boolean ok = b.lane2 < 0 && b.lane != a.lane && b.lane != a.lane2 && a.sustain == 0
                            && gap <= GuitarCharter.hopoSeconds(d) + 0.002;
                    if (!ok) badHopo++;
                }
            }
            System.out.printf(java.util.Locale.US, "  %s: %d notes, closest %.0f ms, %d hammer-ons%n", levels[d], notes.size(), shortest * 1000, hopos);
            check(tooClose == 0, levels[d] + ": no notes too close to hit (" + tooClose + ")");
            check(badHopo == 0, levels[d] + ": hammer-ons only where they can be played (" + badHopo + ")");
            check(d >= 2 || hopos == 0, levels[d] + ": no hammer-ons");
        }
        validateMidi(new SongMeta(), r, false);
    }

    /** Inputs with nothing sensible to chart must still produce a valid song, never a crash. */
    private static void oddInputs() throws Exception {
        System.out.println("Odd inputs (silence, noise, one long tone, clicks, two seconds of audio)");
        Random rnd = new Random(3);
        int sr = 44100;
        float[][] cases = new float[5][];
        cases[0] = new float[sr * 20];
        cases[1] = new float[sr * 20];
        for (int i = 0; i < cases[1].length; i++) cases[1][i] = (float) (rnd.nextDouble() - 0.5);
        cases[2] = new float[sr * 20];
        for (int i = 0; i < cases[2].length; i++) cases[2][i] = (float) (0.4 * Math.sin(2 * Math.PI * 220 * i / sr));
        cases[3] = new float[sr * 20];
        for (int i = 0; i < 40; i++) for (int k = 0; k < 200; k++) cases[3][i * sr / 2 + k] = (float) (rnd.nextDouble() - 0.5);
        cases[4] = new float[sr * 2];
        for (int i = 0; i < cases[4].length; i++) cases[4][i] = (float) (0.3 * Math.sin(2 * Math.PI * 330 * i / sr) * (i % 11025 < 4000 ? 1 : 0));
        for (float[] x : cases) {
            AudioAnalyzer an = new AudioAnalyzer(sr);
            an.feed(x, 0, x.length);
            SongWriter.Result r = SongWriter.analyze(an.finish(), Lrc.parse("[00:01.00]La la\n[00:30.00]Too late"));
            validateMidi(new SongMeta(), r, false);
            check(r.bpm > 30 && r.bpm < 300, "sane tempo for odd input (" + r.bpm + ")");
        }
    }

    /** A drum + melody loop at a known tempo, so beats and note timing can be verified exactly. */
    private static void synthetic(int sr, double bpm, double offset, int seconds, long seed) throws Exception {
        System.out.println("Synthetic song: " + bpm + " BPM, " + sr + " Hz, first beat at " + offset + " s");
        Random rnd = new Random(seed);
        int n = sr * seconds;
        float[] x = new float[n];
        double beat = 60.0 / bpm;
        List<Double> noteTimes = new ArrayList<>();
        int[] scale = {0, 2, 4, 7, 9, 12, 14, 16};
        int beats = (int) ((seconds - offset - 1) / beat);
        for (int b = 0; b < beats; b++) {
            double t = offset + b * beat;
            boolean down = b % 4 == 0;
            // Kick on every beat, louder on the one.
            burst(x, sr, t, 0.12, 60, down ? 0.9f : 0.55f, false, rnd);
            burst(x, sr, t, 0.008, 0, down ? 0.3f : 0.2f, true, rnd); // beater click
            // Hi-hat on the off-beat.
            burst(x, sr, t + beat / 2, 0.03, 0, 0.12f, true, rnd);
            // Melody: eighth notes with some gaps and a few sixteenths.
            for (int s = 0; s < 4; s++) {
                boolean play = s == 0 ? rnd.nextInt(10) < 8 : s == 2 ? rnd.nextInt(10) < 6 : rnd.nextInt(10) < 2;
                if (!play) continue;
                double nt = t + s * beat / 4;
                double hz = 220.0 * Math.pow(2, scale[rnd.nextInt(scale.length)] / 12.0);
                tone(x, sr, nt, beat * 0.45, hz, 0.35f);
                noteTimes.add(nt);
            }
        }
        AudioAnalyzer an = new AudioAnalyzer(sr);
        for (int i = 0; i < n; i += 4096) an.feed(x, i, Math.min(4096, n - i));
        Features f = an.finish();

        List<Lrc.Line> lrc = Lrc.parse("[00:05.00]Hello there world\n[00:08.50]Second line \"quoted\" well-\n[00:12.00]\n[00:20.00]Last one");
        SongWriter.Result r = SongWriter.analyze(f, lrc);
        System.out.printf("  tempo %.2f BPM, %d tempo marker(s), pickup %d, notes E/M/H/X = %d/%d/%d/%d, star power %d%n",
                r.bpm, r.tempo.tick.length, r.tempo.pickupBeats,
                r.noteCount(0), r.noteCount(1), r.noteCount(2), r.noteCount(3), r.chart.starPower.size());

        double ratio = r.bpm / bpm;
        check(Math.abs(ratio - 1) < 0.01 || Math.abs(ratio - 0.5) < 0.005 || Math.abs(ratio - 2) < 0.02,
                "tempo " + r.bpm + " should match " + bpm);

        // Every true beat must sit on the chart's beat grid (allowing a half/double-time grid).
        double worst = 0, sum = 0;
        for (int b = 0; b < beats; b++) {
            double t = offset + b * beat;
            long tick = r.tempo.snap(t, TempoMap.RESOLUTION / 2);
            double err = r.tempo.tickToTime(tick) - t;
            worst = Math.max(worst, Math.abs(err));
            sum += err;
        }
        System.out.printf("  beat grid error: worst %.1f ms, average %+.1f ms%n", worst * 1000, sum / beats * 1000);
        check(worst < 0.030, "beat grid within 30 ms (worst " + worst + ")");
        check(Math.abs(sum / beats) < 0.012, "beat grid not biased (avg " + sum / beats + ")");

        // The first full measure should start on a kick-heavy "one".
        double firstMeasure = r.tempo.tickToTime(r.tempo.measureStart(0));
        double rel = (firstMeasure - offset) / beat;
        if (Math.abs(ratio - 1) < 0.01) {
            check(Math.abs(rel - Math.round(rel)) < 0.1 && Math.floorMod(Math.round(rel), 4) == 0,
                    "measure starts on the downbeat (found beat " + rel + ")");
        }

        // Expert notes should land on real note starts.
        List<GuitarCharter.Note> expert = r.chart.notes.get(GuitarCharter.EXPERT);
        int near = 0;
        double bias = 0;
        for (GuitarCharter.Note note : expert) {
            double t = r.tempo.tickToTime(note.tick);
            double best = 1e9;
            for (double nt : noteTimes) if (Math.abs(nt - t) < Math.abs(best)) best = nt - t;
            for (int b = 0; b < beats * 2; b++) {
                double bt = offset + b * beat / 2;
                if (Math.abs(bt - t) < Math.abs(best)) best = bt - t;
            }
            if (Math.abs(best) < 0.045) near++;
            bias += best;
        }
        check(!expert.isEmpty(), "expert chart has notes");
        if (!expert.isEmpty()) {
            System.out.printf("  expert notes on real sounds: %d%% (avg offset %+.1f ms)%n", near * 100 / expert.size(), bias / expert.size() * 1000);
            check(near >= expert.size() * 0.92, "expert notes line up with sounds");
            int melody = 0;
            for (double nt : noteTimes) {
                for (GuitarCharter.Note note : expert) {
                    if (Math.abs(r.tempo.tickToTime(note.tick) - nt) < 0.045) {
                        melody++;
                        break;
                    }
                }
            }
            System.out.printf("  melody notes charted on Expert: %d%%%n", melody * 100 / Math.max(1, noteTimes.size()));
            check(melody >= 0.85 * noteTimes.size(), "melody notes charted");
        }
        check(r.noteCount(0) > 0 && r.noteCount(0) < r.noteCount(1) && r.noteCount(1) < r.noteCount(2) && r.noteCount(2) <= r.noteCount(3),
                "note counts rise with difficulty");
        int[] maxLane = new int[4];
        for (int d = 0; d < 4; d++) {
            long prev = -1;
            boolean[] used = new boolean[5];
            for (GuitarCharter.Note note : r.chart.notes.get(d)) {
                check(note.tick > prev, "notes strictly ordered");
                prev = note.tick;
                maxLane[d] = Math.max(maxLane[d], Math.max(note.lane, note.lane2));
                used[note.lane] = true;
                check(note.lane2 != note.lane, "chord uses two different frets");
            }
            int count = 0;
            for (boolean u : used) if (u) count++;
            check(count >= (d == 0 ? 3 : d == 1 ? 3 : 4), "difficulty " + d + " uses a spread of frets (" + count + ")");
        }
        check(maxLane[0] <= 2 && maxLane[1] <= 3, "easy uses 3 frets, medium 4");
        check(r.lyricLines == 3, "three lyric lines charted (got " + r.lyricLines + ")");

        SongMeta meta = new SongMeta();
        meta.title = "Test \"Song\"";
        meta.artist = "Tester";
        MidiCheck mc = validateMidi(meta, r, true);
        check(mc.notesPerTrack.containsKey("PART VOCALS"), "lyrics make a vocals track");
        // Without the separated vocals the lines are paced: never past the next line, and at
        // an unhurried pace rather than racing ahead.
        List<long[]> ph = mc.phrases.get("PART VOCALS");
        if (ph != null && ph.size() == 3) {
            double[] starts = {5.0, 8.5, 20.0};
            for (int i = 0; i < 3; i++) {
                double a = r.tempo.tickToTime(ph.get(i)[0]), b = r.tempo.tickToTime(ph.get(i)[1]);
                check(Math.abs(a - starts[i]) < 0.03, "line " + i + " starts on its time stamp (" + a + ")");
                if (i < 2) check(b <= starts[i + 1] - 0.1, "line " + i + " ends before the next line (" + b + ")");
            }
            double last = r.tempo.tickToTime(ph.get(2)[1]);
            check(last - 20.0 >= 0.6 && last - 20.0 <= 1.4, "two-syllable last line is not rushed or dragged (" + (last - 20.0) + " s)");
        }
    }

    private static void burst(float[] x, int sr, double t, double len, double hz, float amp, boolean noise, Random rnd) {
        int start = (int) Math.round(t * sr);
        int count = (int) (len * sr);
        for (int i = 0; i < count && start + i < x.length; i++) {
            double env = Math.exp(-5.0 * i / count);
            double v = noise ? rnd.nextDouble() * 2 - 1 : Math.sin(2 * Math.PI * hz * i / sr * (1 + 0.5 * env));
            x[start + i] += (float) (amp * env * v);
        }
    }

    private static void tone(float[] x, int sr, double t, double len, double hz, float amp) {
        int start = (int) Math.round(t * sr);
        int count = (int) (len * sr);
        for (int i = 0; i < count && start + i < x.length; i++) {
            double env = Math.min(1.0, i / (0.004 * sr)) * Math.exp(-3.0 * i / count);
            double ph = 2 * Math.PI * hz * i / sr;
            double v = Math.sin(ph) + 0.5 * Math.sin(2 * ph) + 0.25 * Math.sin(3 * ph);
            x[start + i] += (float) (amp * env * v / 1.75);
        }
    }

    /** Writes the song's notes.mid and checks how it is put together. */
    static MidiCheck validateMidi(SongMeta meta, SongWriter.Result r, boolean testTitle) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        SongWriter.writeMidi(out, meta, r);
        MidiCheck mc = MidiCheck.of(out.toByteArray());
        for (String p : mc.problems.subList(0, Math.min(10, mc.problems.size()))) check(false, "notes.mid: " + p);
        check(mc.resolution == TempoMap.RESOLUTION, "notes.mid resolution");
        check(mc.notesPerTrack.containsKey("PART GUITAR") && mc.notesPerTrack.containsKey("EVENTS"), "notes.mid has guitar and events: " + mc.notesPerTrack.keySet());
        int expert = r.noteCount(GuitarCharter.EXPERT);
        check(mc.expertGuitar.size() == expert, "every Expert note is in notes.mid (" + mc.expertGuitar.size() + " of " + expert + ")");
        int k = 0;
        for (GuitarCharter.Note n : r.chart.notes.get(GuitarCharter.EXPERT)) {
            int[] v = mc.expertGuitar.get(n.tick);
            if (v == null) continue;
            int mask = (1 << n.lane) | (n.lane2 >= 0 ? 1 << n.lane2 : 0);
            if (k++ < 2000) {
                check(v[0] == mask, "frets of the note at " + n.tick);
                check(v[1] == (n.hopo ? 5 : 6), "strum / hammer-on marker of the note at " + n.tick);
            }
        }
        if (testTitle) check("Test \"Song\"".equals(mc.title), "title kept in notes.mid: " + mc.title);
        return mc;
    }

    private static void lyrics() {
        System.out.println("Lyrics parsing");
        List<Lrc.Line> l = Lrc.parse("[ar:Someone]\n[offset:500]\n[00:10.50][01:00]Chorus line\n[00:02.5]First <00:03.00>word\nno stamp\n[02:03.456]End");
        check(l.size() == 4, "four timed lines (got " + l.size() + ")");
        if (l.size() == 4) {
            check(Math.abs(l.get(0).time - 2.0) < 1e-6 && l.get(0).text.equals("First word"), "word stamps stripped, offset applied: " + l.get(0).time + " '" + l.get(0).text + "'");
            check(Math.abs(l.get(1).time - 10.0) < 1e-6, "second line time");
            check(Math.abs(l.get(2).time - 59.5) < 1e-6, "repeated stamp");
            check(Math.abs(l.get(3).time - 122.956) < 1e-6, "millisecond stamp");
        }
        check(Lrc.hasTimestamps("[00:01.00]a") && !Lrc.hasTimestamps("just words\n[Chorus]"), "timestamp detection");
        List<String> plain = Lrc.plainLines("[Verse 1]\nOne  two\n\n(Chorus)\nThree");
        check(plain.size() == 2 && plain.get(0).equals("One two"), "plain lines skip headers: " + plain);
        check(Lrc.stamp(83.456).equals("[01:23.46]"), "stamp format " + Lrc.stamp(83.456));
        // Word stamps are kept as word times.
        check(l.size() == 4 && l.get(0).wordTimes != null && Math.abs(l.get(0).wordTimes[1] - 2.5) < 1e-6
                && Double.isNaN(l.get(0).wordTimes[0]), "word stamp read as the word's time");

        // Who sings what: headers before their lines, names at the start of lines, groups.
        String duet = "[ti:Song]\n[Intro]\n[00:01.00]Ooh\n[Verse 1: Beyonc\u00e9]\n[00:05.00]First verse line\n[00:07.00]Second one\n"
                + "[Chorus: Kelly Rowland & Beyonc\u00e9]\n[00:10.00]Say my name\n[00:12.00][Verse 2: Kelly]\n[00:12.50]Kelly sings this\n"
                + "[Bridge: All]\n[00:20.00]Everybody now\nMichelle: [00:25.00]not a prefix here\n[00:26.00]Michelle: My line\n[00:28.00]Michelle: Another line\n"
                + "[00:30.00]Listen: this is a lyric\n[00:32.00][Outro: Destiny's Child]\n[00:33.00]The end";
        List<Lrc.Line> d = Lrc.creditBandToEveryone(Lrc.parse(duet), "Destiny's Child");
        String[] expect = {"", "Beyonc\u00e9", "Beyonc\u00e9", "Kelly Rowland|Beyonc\u00e9", "Kelly Rowland", "", "Michelle", "Michelle", "", ""};
        check(d.size() == expect.length, "duet lines (got " + d.size() + ")");
        for (int i = 0; i < Math.min(d.size(), expect.length); i++) {
            check(String.join("|", d.get(i).singers).equals(expect[i]), "singers of line " + i + " '" + d.get(i).text + "': " + d.get(i).singers);
        }
        if (d.size() > 7) check(d.get(6).text.equals("My line"), "name taken off the line: " + d.get(6).text);
        if (d.size() > 8) check(d.get(8).text.equals("Listen: this is a lyric"), "a one-off 'Word:' stays in the lyric: " + d.get(8).text);
        check(Lrc.singers(d).equals(java.util.Arrays.asList("Beyonc\u00e9", "Kelly Rowland", "Michelle")), "singer list " + Lrc.singers(d));

        // Tap to sync times only the sung lines; the singer headers are put back.
        String pasted = "[Verse 1: Kelly]\nOne line\nTwo line\n[Chorus: All]\nThree line";
        String tapped = Lrc.format(java.util.Arrays.asList(new Lrc.Line(1, "One line"), new Lrc.Line(2, "Two line"), new Lrc.Line(3, "Three line")));
        List<Lrc.Line> back = Lrc.parse(Lrc.restoreHeaders(pasted, tapped));
        check(back.size() == 3 && back.get(0).singers.equals(java.util.Collections.singletonList("Kelly"))
                && back.get(1).singers.size() == 1 && back.get(2).singers.isEmpty(), "headers survive tap to sync");
        // Re-timing timed lyrics keeps a "Name:" in front of a line, drops gaps, tags and headers.
        List<String> sung = Lrc.sungLines("[ar: Destiny's Child]\n[Chorus]\n[00:01.00]Kelly: Say my name\n[00:02.50]\n[00:03.00]<00:03.00>Say <00:03.40>my name\n");
        check(sung.equals(java.util.Arrays.asList("Kelly: Say my name", "Say my name")), "sung lines for re-timing: " + sung);

        // Syllables.
        String[][] syl = {{"baby", "ba|by"}, {"name,", "name,"}, {"love", "love"}, {"little", "lit|tle"}, {"around", "a|round"},
                {"together", "to|ge|ther"}, {"don't", "don't"}, {"loved", "loved"}, {"wanted", "wan|ted"}, {"(Say", "(Say"},
                {"everybody", "e|ve|ry|bo|dy"}, {"\u4f60\u597d", "\u4f60\u597d"}, {"I", "I"}};
        for (String[] c : syl) {
            String got = String.join("|", com.clockworkblack.yargconverter.core.Syllables.split(c[0]));
            check(got.equals(c[1]), "syllables of " + c[0] + ": " + got);
        }

        SongMeta m = new SongMeta();
        m.artist = "AC/DC";
        m.title = "What? Why: \"Yes\".";
        check(m.folderName().equals("AC_DC - What_ Why_ _Yes_"), "folder name: " + m.folderName());
    }

    private static void cli(String[] args) throws Exception {
        File in = new File(args[0]);
        int sr = Integer.parseInt(args[1]);
        File out = new File(args[2]);
        AudioAnalyzer an = new AudioAnalyzer(sr);
        byte[] bytes = new byte[4096 * 4];
        float[] buf = new float[4096];
        try (DataInputStream dis = new DataInputStream(new FileInputStream(in))) {
            while (true) {
                int got = dis.readNBytes(bytes, 0, bytes.length);
                if (got < 4) break;
                int count = got / 4;
                ByteBuffer.wrap(bytes, 0, count * 4).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(buf, 0, count);
                an.feed(buf, 0, count);
            }
        }
        List<Lrc.Line> lrc = args.length > 3 ? Lrc.parse(new String(Files.readAllBytes(new File(args[3]).toPath()), "UTF-8")) : null;
        SongWriter.Result r = SongWriter.analyze(an.finish(), lrc);
        SongMeta meta = new SongMeta();
        meta.title = in.getName();
        SongWriter.writeFolder(out, meta, r);
        System.out.printf("%.1f s, %.2f BPM, %d tempo marker(s), notes E/M/H/X = %d/%d/%d/%d, lyric lines %d, tier %d%n",
                r.duration, r.bpm, r.tempo.tick.length, r.noteCount(0), r.noteCount(1), r.noteCount(2), r.noteCount(3), r.lyricLines, r.guitarTier);
    }
}
