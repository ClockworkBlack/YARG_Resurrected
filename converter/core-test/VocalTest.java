import com.clockworkblack.yargconverter.core.LyricsCharter;
import com.clockworkblack.yargconverter.core.Lrc;
import com.clockworkblack.yargconverter.core.SongMeta;
import com.clockworkblack.yargconverter.core.SongWriter;
import com.clockworkblack.yargconverter.core.Syllables;
import com.clockworkblack.yargconverter.core.TempoMap;
import com.clockworkblack.yargconverter.core.VocalAnalyzer;

import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * A synthetic singer with known answers: every syllable's start, end and note is known, the
 * lines are sung by three named singers, one syllable is a run that moves between notes, and
 * one line is rapped. The lyrics file's line times are off by a little, as real ones are.
 * Scores how well the lyrics are placed on the singing and how well the notes are read.
 */
final class VocalTest {
    private static int failures;
    private static final boolean DEBUG = System.getenv("VOCAL_DEBUG") != null;

    private static void check(boolean ok, String what) {
        if (!ok) {
            failures++;
            System.out.println("  FAIL: " + what);
        }
    }

    /** One sung syllable as it really is in the audio. */
    static final class Sung {
        double start, end;
        int midi;
        /** Second note of a run (the syllable moves to it halfway), or -1. */
        int runTo = -1;
    }

    static final class Line {
        String text;
        String singer;
        boolean rap;
        final List<Sung> sung = new ArrayList<>();
    }

    static int run() throws Exception {
        failures = 0;
        System.out.println("Vocals: synthetic singers, lyrics placed on the singing");
        song(0.0, false, "lyrics file timed to the song");
        song(0.45, false, "lyrics file 0.45 s late all through");
        song(-0.3, true, "rough separation: reverb, leaked drums and keys; lyrics 0.3 s early");
        paced();
        return failures;
    }

    private static final String[] TEXT = {
            "Say my name say my name", "When no one is around you", "Say baby I love you",
            "If you aint running game", "Hold me closer tonight", "Everybody wanted something",
            "Folded all my letters", "Never let it go now", "Tell me what you really want",
            "Little by little we come together"};

    /** The synthetic singers: their audio, the true answers, and a lyrics file for them. */
    static final class Singers {
        final int sr = 44100;
        final List<Line> lines = new ArrayList<>();
        final String[] names = {"Beyonce", "Kelly", "Michelle"};
        float[] voice;
        double duration;
        String lrc;
    }

    static Singers singers(double lrcLate, boolean rough, double startAt) {
        Singers out = new Singers();
        int sr = out.sr;
        Random rnd = new Random(11);
        List<Line> lines = out.lines;
        String[] singers = out.names;
        double t = startAt;
        int[] scale = {57, 59, 60, 62, 64, 65, 67, 69, 71, 72};
        for (int i = 0; i < TEXT.length + 1; i++) {
            Line l = new Line();
            l.rap = i == 5;
            l.text = l.rap ? "I got the money and the time so tell me what you want from me right now" : TEXT[i % TEXT.length];
            l.singer = i % 4 == 3 ? null : singers[i % 3];
            int deg = rnd.nextInt(5) + 2;
            List<String> syl = new ArrayList<>();
            for (String w : l.text.split(" ")) syl.addAll(Syllables.split(w));
            for (int s = 0; s < syl.size(); s++) {
                Sung y = new Sung();
                double len = l.rap ? 0.13 : (s == syl.size() - 1 ? 0.9 : 0.22 + 0.25 * rnd.nextDouble());
                y.start = t;
                y.end = t + len;
                deg = Math.max(0, Math.min(scale.length - 1, deg + rnd.nextInt(5) - 2));
                y.midi = l.rap ? 55 : scale[deg];
                // The last syllable of every other line is a run up to another note.
                if (!l.rap && s == syl.size() - 1 && i % 2 == 0) y.runTo = y.midi + (deg < 6 ? 3 : -4);
                l.sung.add(y);
                t = y.end + (l.rap ? 0.03 : 0.06);
            }
            lines.add(l);
            t += 1.0 + rnd.nextDouble() * 1.5;
        }
        double duration = t + 3.0;
        float[] voice = new float[(int) (duration * sr)];
        for (Line l : lines) for (Sung y : l.sung) sing(voice, sr, y, rnd);
        if (rough) roughen(voice, sr, rnd);

        // The lyrics file: each line stamped a little off where it starts (as hand-timed
        // files are), headers naming the singer.
        StringBuilder lrc = new StringBuilder();
        for (Line l : lines) {
            lrc.append(l.singer == null ? "[Chorus: All]" : "[Verse: " + l.singer + "]").append('\n');
            double stamp = l.sung.get(0).start + lrcLate + (rnd.nextDouble() * 0.3 - 0.2);
            lrc.append(Lrc.stamp(stamp)).append(l.text).append('\n');
        }
        out.voice = voice;
        out.duration = duration;
        out.lrc = lrc.toString();
        return out;
    }

    private static void song(double lrcLate, boolean rough, String what) throws Exception {
        System.out.println("  " + what);
        Singers sg = singers(lrcLate, rough, 2.0);
        int sr = sg.sr;
        List<Line> lines = sg.lines;
        String[] singers = sg.names;
        float[] voice = sg.voice;
        double duration = sg.duration;
        String lrc = sg.lrc;
        List<Lrc.Line> parsed = Lrc.parse(lrc);
        check(parsed.size() == lines.size(), "every line parsed");

        VocalAnalyzer an = new VocalAnalyzer(sr);
        for (int i = 0; i < voice.length; i += 4096) an.feed(voice, i, Math.min(4096, voice.length - i));
        VocalAnalyzer.Track track = an.finish();
        TempoMap map = steadyMap(120, duration);
        LyricsCharter.Result r = LyricsCharter.build(parsed, map, duration, track);

        check(r.phrases.size() == lines.size(), "one phrase per line (" + r.phrases.size() + ")");
        check(Math.abs(r.shift + lrcLate) < 0.12, "lyrics file shift found: " + r.shift);
        check(r.linesOnVoice == lines.size(), "every line placed on the singing (" + r.linesOnVoice + ")");
        check(r.vocalists.equals(Arrays.asList(singers)), "singers " + r.vocalists);

        List<Double> startErr = new ArrayList<>();
        int pitchRight = 0, pitchCount = 0, runs = 0, runsFound = 0, endsClose = 0, runOn = 0;
        for (int i = 0; i < Math.min(lines.size(), r.phrases.size()); i++) {
            Line l = lines.get(i);
            LyricsCharter.Phrase p = r.phrases.get(i);
            check(l.singer == null ? p.singers.isEmpty() : p.singers.equals(java.util.Collections.singletonList(l.singer)),
                    "line " + i + " sung by " + l.singer + ": " + p.singers);
            List<LyricsCharter.Note> heads = new ArrayList<>();
            for (LyricsCharter.Note n : p.notes) if (!n.slide) heads.add(n);
            check(heads.size() == l.sung.size(), "line " + i + ": a note per syllable (" + heads.size() + " for " + l.sung.size() + ")");
            if (l.rap) {
                boolean spoken = true;
                for (LyricsCharter.Note n : p.notes) spoken &= n.pitch < 0;
                check(spoken, "rapped line is spoken notes");
            }
            for (int s = 0; s < Math.min(heads.size(), l.sung.size()); s++) {
                Sung y = l.sung.get(s);
                LyricsCharter.Note n = heads.get(s);
                if (DEBUG) System.out.printf(Locale.US, "      %d.%d %-8s true %.3f-%.3f %d%s  got %.3f-%.3f %d%n", i, s, n.text, y.start, y.end, y.midi,
                        y.runTo >= 0 ? ">" + y.runTo : "", map.tickToTime(n.tick), map.tickToTime(n.end), n.pitch);
                startErr.add(Math.abs(map.tickToTime(n.tick) - y.start));
                if (!l.rap) {
                    pitchCount++;
                    if (n.pitch >= 0 && Math.abs(n.pitch - y.midi) <= 1) pitchRight++;
                }
                if (y.runTo >= 0) {
                    runs++;
                    int at = p.notes.indexOf(n);
                    if (at + 1 < p.notes.size() && p.notes.get(at + 1).slide && Math.abs(p.notes.get(at + 1).pitch - y.runTo) <= 1) runsFound++;
                }
            }
            double trueEnd = l.sung.get(l.sung.size() - 1).end;
            double end = map.tickToTime(p.end);
            if (Math.abs(end - trueEnd) <= 0.2) endsClose++;
            if (end > trueEnd + 0.3) runOn++;
        }
        double[] e = new double[startErr.size()];
        for (int i = 0; i < e.length; i++) e[i] = startErr.get(i);
        Arrays.sort(e);
        int within = 0;
        for (double v : e) if (v <= 0.08) within++;
        System.out.printf(Locale.US, "    syllable starts: median error %.0f ms, %d%% within 80 ms; line ends within 0.2 s: %d of %d; lines running on: %d%n",
                e[e.length / 2] * 1000, 100 * within / e.length, endsClose, r.phrases.size(), runOn);
        System.out.printf(Locale.US, "    notes within a semitone: %d%%; runs found: %d of %d; spoken notes %d, sung %d%n",
                100 * pitchRight / Math.max(1, pitchCount), runsFound, runs, r.spokenNotes, r.pitchedNotes);
        check(e[e.length / 2] <= (rough ? 0.06 : 0.04), "syllables start on the singing (median)");
        check(within >= (rough ? 0.8 : 0.9) * e.length, "most syllables within 80 ms");
        check(runOn == 0, "no line runs on after its singing ends");
        check(endsClose >= 0.8 * r.phrases.size(), "lines end where the singing ends");
        check(pitchRight >= (rough ? 0.85 : 0.95) * pitchCount, "sung notes read right");
        check(runsFound >= 0.6 * runs, "runs become slides");

        // Written out: vocals, three harmony parts, and the file that says who sings what.
        SongWriter.Result song = new SongWriter.Result();
        song.tempo = map;
        song.duration = duration;
        song.vocals = r;
        song.chart = emptyChart();
        java.io.ByteArrayOutputStream mid = new java.io.ByteArrayOutputStream();
        SongWriter.writeMidi(mid, new SongMeta(), song);
        MidiCheck mc = MidiCheck.of(mid.toByteArray());
        for (String pr : mc.problems.subList(0, Math.min(10, mc.problems.size()))) check(false, "notes.mid: " + pr);
        check(mc.notesPerTrack.containsKey("HARM1") && mc.notesPerTrack.containsKey("HARM3") && !mc.notesPerTrack.containsKey("HARM4"),
                "three singers make three harmony parts: " + mc.notesPerTrack.keySet());
        if (mc.vocals.containsKey("HARM2")) {
            int kelly = 0;
            for (LyricsCharter.Phrase p : r.phrases) if (p.singers.isEmpty() || p.singers.contains("Kelly")) kelly += p.notes.size();
            check(mc.vocals.get("HARM2").size() == kelly, "Kelly's part has her lines and everyone's (" + mc.vocals.get("HARM2").size() + " of " + kelly + ")");
            check(mc.phrases.get("HARM2").size() == r.phrases.size(), "every harmony part marks every line");
        }
        StringWriter vw = new StringWriter();
        SongWriter.writeVocalists(vw, r);
        String v = vw.toString();
        check(v.contains("name 1 = Beyonce") && v.contains("name 3 = Michelle"), "vocalists file names the singers");
        check(v.contains("phrase = " + r.phrases.get(0).start + " " + r.phrases.get(0).end + " 1\n"), "vocalists file lists the phrases");
        check(v.contains(" all\n"), "lines for everyone are marked all");
    }

    /**
     * Writes a song folder the way the app does (the slow R&B band, three singers over it) plus
     * expected.txt with what the game should find in it. tests/VocalsTests loads it with the
     * game's own chart reader.
     */
    static void writeSample(java.io.File dir) throws Exception {
        SynthBand band = SynthBand.rnb(44100, 138.0, 9);
        Singers sg = singers(0.0, false, 3.0);
        float[] mix = band.audio.clone();
        for (int i = 0; i < Math.min(mix.length, sg.voice.length); i++) mix[i] += 0.8f * sg.voice[i];
        com.clockworkblack.yargconverter.core.AudioAnalyzer an = new com.clockworkblack.yargconverter.core.AudioAnalyzer(band.sampleRate);
        for (int i = 0; i < mix.length; i += 4096) an.feed(mix, i, Math.min(4096, mix.length - i));
        VocalAnalyzer va = new VocalAnalyzer(sg.sr);
        for (int i = 0; i < sg.voice.length; i += 4096) va.feed(sg.voice, i, Math.min(4096, sg.voice.length - i));
        SongWriter.Stems stems = new SongWriter.Stems();
        stems.vocals = va.finish();
        SongWriter.Result r = SongWriter.analyze(an.finish(), Lrc.parse(sg.lrc), null, stems);
        SongMeta meta = new SongMeta();
        meta.title = "Sing As Sample";
        meta.artist = "Synthetic Trio";
        if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("cannot create " + dir);
        SongWriter.writeFolder(dir, meta, r);

        StringBuilder e = new StringBuilder();
        e.append("phrases ").append(r.vocals.phrases.size()).append('\n');
        int notes = 0, spoken = 0, slides = 0;
        for (LyricsCharter.Phrase p : r.vocals.phrases) {
            for (LyricsCharter.Note n : p.notes) {
                notes++;
                if (n.pitch < 0) spoken++;
                if (n.slide) slides++;
            }
        }
        e.append("notes ").append(notes).append('\n');
        e.append("spoken ").append(spoken).append('\n');
        e.append("slides ").append(slides).append('\n');
        for (int k = 1; k <= r.vocals.vocalists.size(); k++) {
            String who = r.vocals.vocalists.get(k - 1);
            int phrases = 0, own = 0;
            for (LyricsCharter.Phrase p : r.vocals.phrases) {
                if (p.singers.isEmpty() || p.singers.contains(who)) {
                    phrases++;
                    own += p.notes.size();
                }
            }
            e.append("singer ").append(k).append(' ').append(phrases).append(' ').append(own).append(' ').append(who).append('\n');
        }
        int hopos = 0;
        for (com.clockworkblack.yargconverter.core.GuitarCharter.Note n : r.chart.notes.get(3)) if (n.hopo) hopos++;
        e.append("expert ").append(r.chart.notes.get(3).size()).append(' ').append(hopos).append('\n');
        java.nio.file.Files.write(new java.io.File(dir, "expected.txt").toPath(), e.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        System.out.print(e);
    }

    /** No separated vocals: lines are paced, spoken, never past the next line or the song's end. */
    private static void paced() {
        System.out.println("  no separated vocals (paced lyrics)");
        double duration = 30;
        TempoMap map = steadyMap(100, duration);
        List<Lrc.Line> lrc = Lrc.parse("[00:02.00]Say my name say my name\n[00:03.20]Quick one\n[00:06.00]A line with time to breathe\n"
                + "[00:28.80]Too close to the end\n[00:31.00]After the song");
        LyricsCharter.Result r = LyricsCharter.build(lrc, map, duration);
        check(r.phrases.size() == 4 && r.linesPastEnd == 1, "line after the end dropped (" + r.phrases.size() + ", " + r.linesPastEnd + ")");
        if (r.phrases.size() < 4) return;
        double end0 = map.tickToTime(r.phrases.get(0).end);
        check(end0 <= 3.2 - 0.1, "squeezed line stops before the next: " + end0);
        double end2 = map.tickToTime(r.phrases.get(2).end), start2 = map.tickToTime(r.phrases.get(2).start);
        int syl = 0;
        for (LyricsCharter.Note n : r.phrases.get(2).notes) if (!n.slide) syl++;
        double perSyl = (end2 - start2) / syl;
        System.out.printf(Locale.US, "    unhurried line: %.2f s per syllable%n", perSyl);
        check(perSyl >= 0.35 && perSyl <= 0.5, "paced at a singing speed, not racing (" + perSyl + ")");
        check(map.tickToTime(r.phrases.get(3).end) <= duration - 0.05, "last line ends before the song does");
        for (LyricsCharter.Phrase p : r.phrases) for (LyricsCharter.Note n : p.notes) check(n.pitch < 0, "paced notes are spoken");
    }

    static TempoMap steadyMap(double bpm, double duration) {
        int n = (int) (duration * bpm / 60) + 4;
        double[] beats = new double[n];
        for (int i = 0; i < n; i++) beats[i] = i * 60.0 / bpm;
        return TempoMap.fromBeats(beats, 0, 4);
    }

    private static com.clockworkblack.yargconverter.core.GuitarCharter.Chart emptyChart() {
        com.clockworkblack.yargconverter.core.GuitarCharter.Chart c = new com.clockworkblack.yargconverter.core.GuitarCharter.Chart();
        for (int d = 0; d < 4; d++) c.notes.add(new ArrayList<com.clockworkblack.yargconverter.core.GuitarCharter.Note>());
        return c;
    }

    /**
     * What a real separation leaves behind: a reverb tail on the voice, drums leaking through
     * (a kick on every beat, hi-hats on eighths at 120 BPM) and a quiet keyboard chord.
     */
    private static void roughen(float[] x, int sr, Random rnd) {
        int[] delays = {(int) (0.031 * sr), (int) (0.047 * sr), (int) (0.067 * sr)};
        float[] wet = new float[x.length];
        for (int i = 0; i < x.length; i++) {
            float v = x[i];
            for (int d : delays) if (i >= d) v += 0.28f * wet[i - d];
            wet[i] = v;
        }
        for (int i = 0; i < x.length; i++) x[i] = 0.8f * x[i] + 0.25f * wet[i];
        double beat = 0.5;
        for (int i = 0; i < x.length; i++) {
            double t = i / (double) sr;
            double inBeat = t % beat, inEighth = t % (beat / 2);
            double kick = Math.exp(-inBeat * 30) * Math.sin(2 * Math.PI * (55 + 80 * Math.exp(-inBeat * 40)) * inBeat);
            double hat = Math.exp(-inEighth * 90) * (rnd.nextDouble() - 0.5);
            double keys = Math.sin(2 * Math.PI * 261.6 * t) + Math.sin(2 * Math.PI * 329.6 * t) + Math.sin(2 * Math.PI * 392.0 * t);
            x[i] += (float) (0.03 * kick + 0.02 * hat + 0.004 * keys);
        }
    }

    /** A sung vowel: harmonics shaped by two formants, vibrato on long notes, soft attack. */
    private static void sing(float[] x, int sr, Sung y, Random rnd) {
        int a = (int) (y.start * sr), b = Math.min(x.length, (int) (y.end * sr));
        double phase = 0;
        double len = y.end - y.start;
        for (int i = a; i < b; i++) {
            double t = (i - a) / (double) sr;
            double midi = y.midi;
            if (y.runTo >= 0 && t > len * 0.5) midi = y.runTo;
            if (len > 0.4) midi += 0.3 * Math.sin(2 * Math.PI * 5.5 * t) * Math.min(1, t / 0.3);
            double f0 = 440 * Math.pow(2, (midi - 69) / 12.0);
            phase += 2 * Math.PI * f0 / sr;
            double env = Math.min(1, t / 0.03) * Math.min(1, (y.end - y.start - t) / 0.04);
            double v = 0;
            for (int h = 1; h <= 20 && h * f0 < sr / 2.5; h++) {
                double hz = h * f0;
                double formant = 1 + 3 * Math.exp(-Math.pow((hz - 700) / 250, 2)) + 2 * Math.exp(-Math.pow((hz - 1200) / 300, 2));
                v += Math.sin(h * phase) * formant / h;
            }
            x[i] += (float) (0.12 * env * v + 0.004 * env * (rnd.nextDouble() - 0.5));
        }
        // A consonant: a short breathy burst just before the vowel.
        for (int i = Math.max(0, a - (int) (0.03 * sr)); i < a; i++) x[i] += (float) (0.02 * (rnd.nextDouble() - 0.5));
    }
}
