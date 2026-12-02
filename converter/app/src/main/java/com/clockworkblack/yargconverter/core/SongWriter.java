package com.clockworkblack.yargconverter.core;

import java.io.BufferedOutputStream;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Writes the notes.mid and song.ini files of a YARG song folder (plus vocalists.txt when the
 * lyrics name their singers). A .mid is used rather than a .chart because only .mid carries a
 * vocals track that can be sung.
 */
public final class SongWriter {
    private SongWriter() {}

    /** Everything the analysis produced for one song. */
    public static final class Result {
        public TempoMap tempo;
        /** Guitar charts. */
        public GuitarCharter.Chart chart;
        /** Bass charts, or null when there is no separate bass to chart. */
        public GuitarCharter.Chart bassChart;
        /** What the guitar chart was made from, in words for the user. */
        public String guitarSource = "the full mix";
        public int bassTier = -1;
        /** The vocal part made from the lyrics, or null when there are none. */
        public LyricsCharter.Result vocals;
        public double bpm;
        public double duration;
        public int lyricLines;
        public int beatsPerMeasure = 4;
        public int guitarTier;
        public long previewMs;
        /** Vocal difficulty 0..6, or -1 without vocals. */
        public int vocalsTier = -1;

        public int noteCount(int difficulty) {
            return chart.notes.get(difficulty).size();
        }
    }

    /** Runs the whole analysis on already-measured audio. */
    public static Result analyze(Features f, List<Lrc.Line> lyrics) {
        return analyze(f, lyrics, null);
    }

    /** Measurements of the separated instruments, when the song has been split into stems. */
    public static final class Stems {
        /** The guitar on its own. */
        public Features guitar;
        /** Guitar, keys and other pitched instruments together (no drums, bass or vocals). */
        public Features melodic;
        /** The bass on its own. */
        public Features bass;
        /** The vocals on their own: used to time the lyrics and give the sung notes their pitch. */
        public VocalAnalyzer.Track vocals;
        /** Sum of squared samples of each, for comparing how much of the song they make up. */
        public double guitarEnergy, melodicEnergy, bassEnergy, mixEnergy;
    }

    public static Result analyze(Features f, List<Lrc.Line> lyrics, GuitarCharter.Options options) {
        return analyze(f, lyrics, options, null);
    }

    /**
     * @param f the full mix; always used for tempo, beats and measures
     * @param stems separated instruments, or null to chart everything from the full mix
     */
    public static Result analyze(Features f, List<Lrc.Line> lyrics, GuitarCharter.Options options, Stems stems) {
        Result r = new Result();
        BeatTracker.Result beats = BeatTracker.track(f);
        r.bpm = beats.bpm;
        r.duration = f.duration;
        r.beatsPerMeasure = beats.beatsPerMeasure;
        List<GuitarCharter.Onset> onsets = GuitarCharter.detectOnsets(f);
        double[] times = new double[onsets.size()];
        float[] strengths = new float[onsets.size()];
        for (int i = 0; i < times.length; i++) {
            times[i] = onsets.get(i).time;
            strengths[i] = onsets.get(i).strength;
        }
        double[] aligned = BeatTracker.alignToOnsets(beats.beats, times, strengths);
        r.tempo = TempoMap.fromBeats(aligned, beats.firstDownbeat, beats.beatsPerMeasure);
        r.chart = GuitarCharter.build(f, onsets, r.tempo, r.bpm, options);
        if (stems != null) chartFromStems(r, stems, options);
        if (lyrics != null && !lyrics.isEmpty()) {
            r.vocals = LyricsCharter.build(lyrics, r.tempo, f.duration, stems == null ? null : stems.vocals);
            r.lyricLines = r.vocals.phrases.size();
            if (r.lyricLines == 0) r.vocals = null;
            else r.vocalsTier = vocalsTier(r.vocals, r.tempo);
        }
        double nps = f.duration > 1 ? r.noteCount(GuitarCharter.EXPERT) / f.duration : 0;
        r.guitarTier = (int) Math.max(0, Math.min(6, Math.round(nps * 1.1)));
        r.previewMs = previewStart(f);
        return r;
    }

    /**
     * Replaces the full-mix guitar chart with one made from the separated guitar, and adds a
     * bass chart. If a stem turns out to be nearly empty (a song with no guitar, say), the next
     * best source is used instead, down to the full-mix chart already in {@code r}.
     */
    private static void chartFromStems(Result r, Stems stems, GuitarCharter.Options options) {
        int mixNotes = r.noteCount(GuitarCharter.EXPERT);
        // The guitar stem is used when guitar is a real part of the song's pitched instruments;
        // in a piano- or synth-led song the pitched instruments together stand in for it.
        boolean guitarLed = stems.guitar != null && stems.guitarEnergy >= 0.30 * Math.max(1e-12, stems.melodicEnergy);
        Features[] sources = guitarLed ? new Features[] {stems.guitar, stems.melodic} : new Features[] {stems.melodic, stems.guitar};
        String[] names = guitarLed
                ? new String[] {"the separated guitar", "the separated guitar and keys"}
                : new String[] {"the separated guitar and keys", "the separated guitar"};
        for (int i = 0; i < sources.length; i++) {
            if (sources[i] == null) continue;
            List<GuitarCharter.Onset> onsets = GuitarCharter.detectOnsets(sources[i]);
            GuitarCharter.Chart chart = GuitarCharter.build(sources[i], onsets, r.tempo, r.bpm, options);
            int notes = chart.notes.get(GuitarCharter.EXPERT).size();
            // A stem with almost nothing in it is not worth charting from.
            if (notes >= 24 && notes >= 0.2 * mixNotes) {
                r.chart = chart;
                r.guitarSource = names[i];
                break;
            }
        }
        if (stems.bass != null && stems.bassEnergy >= 0.003 * Math.max(1e-12, stems.mixEnergy)) {
            GuitarCharter.Options bassOptions = options == null ? new GuitarCharter.Options() : options.copy();
            bassOptions.chords = false;
            List<GuitarCharter.Onset> onsets = GuitarCharter.detectOnsets(stems.bass, true);
            GuitarCharter.Chart chart = GuitarCharter.build(stems.bass, onsets, r.tempo, r.bpm, bassOptions);
            int notes = chart.notes.get(GuitarCharter.EXPERT).size();
            if (notes >= 16) {
                r.bassChart = chart;
                double nps = r.duration > 1 ? notes / r.duration : 0;
                r.bassTier = (int) Math.max(0, Math.min(6, Math.round(nps * 1.1)));
            }
        }
    }

    /** Vocal difficulty from how quickly the syllables come and how far the tune moves. */
    private static int vocalsTier(LyricsCharter.Result v, TempoMap map) {
        double sung = 0;
        int notes = 0, leaps = 0, prev = -1;
        for (LyricsCharter.Phrase p : v.phrases) {
            sung += map.tickToTime(p.end) - map.tickToTime(p.start);
            for (LyricsCharter.Note n : p.notes) {
                notes++;
                if (n.pitch >= 0 && prev >= 0 && Math.abs(n.pitch - prev) >= 5) leaps++;
                if (n.pitch >= 0) prev = n.pitch;
            }
        }
        double rate = sung > 0 ? notes / sung : 0;
        double tier = rate * 0.9 + (notes > 0 ? 6.0 * leaps / notes : 0);
        return (int) Math.max(0, Math.min(6, Math.round(tier)));
    }

    /** Start of the loudest 30 seconds, used as the song preview in the menu. */
    private static long previewStart(Features f) {
        int n = f.frames();
        int win = (int) (f.fps * 30);
        if (n <= win + 1) return 0;
        double[] prefix = new double[n + 1];
        for (int i = 0; i < n; i++) prefix[i + 1] = prefix[i] + f.rms[i];
        int best = 0;
        double bestSum = -1;
        int step = Math.max(1, (int) f.fps);
        for (int i = 0; i + win <= n; i += step) {
            double s = prefix[i + win] - prefix[i];
            if (s > bestSum) {
                bestSum = s;
                best = i;
            }
        }
        return Math.max(0, Math.round(f.timeOf(best) * 1000));
    }

    /** Name of the file listing who sings which vocal phrase, read by YARG Resurrected's Vocalist option. */
    public static final String VOCALISTS_FILE = "vocalists.txt";
    /** Chart files YARG reads; only the one written is kept, or YARG could pick up an old one. */
    private static final String[] CHART_FILES = {"notes.mid", "notes.midi", "notes.chart", "notes.txt"};

    /** The audio sits next to it as song.mp3 / .ogg / .opus / .wav, which YARG finds by name. */
    public static void writeFolder(File dir, SongMeta meta, Result r) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Could not create " + dir);
        for (String name : CHART_FILES) {
            File old = new File(dir, name);
            if (!name.equals("notes.mid") && old.exists() && !old.delete()) throw new IOException("Could not replace " + old);
        }
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(new File(dir, "notes.mid")))) {
            writeMidi(out, meta, r);
        }
        try (Writer w = open(new File(dir, "song.ini"))) {
            writeIni(w, meta, r);
        }
        File vocalists = new File(dir, VOCALISTS_FILE);
        if (r.vocals != null && !r.vocals.vocalists.isEmpty()) {
            try (Writer w = open(vocalists)) {
                writeVocalists(w, r.vocals);
            }
        } else if (vocalists.exists() && !vocalists.delete()) {
            throw new IOException("Could not replace " + vocalists);
        }
    }

    private static Writer open(File f) throws IOException {
        return new BufferedWriter(new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8));
    }

    // Note numbers of a five-fret track: the first fret of each level, and the force markers.
    private static final int[] FRET_BASE = {60, 72, 84, 96};
    private static final int FORCE_HOPO = 5, FORCE_STRUM = 6;
    private static final int STAR_POWER = 116, PHRASE = 105;
    /** Length written for notes that are not held; YARG treats anything under a third of a beat as not held. */
    private static final long TAP_LENGTH = 12;

    public static void writeMidi(OutputStream out, SongMeta meta, Result r) throws IOException {
        TempoMap map = r.tempo;
        MidiWriter midi = new MidiWriter(TempoMap.RESOLUTION);

        MidiWriter.Track sync = midi.track(meta.titleOrDefault());
        // A short first measure holds any beats before the first real "one".
        int full = map.beatsPerMeasure;
        sync.timeSignature(0, map.pickupBeats > 0 ? map.pickupBeats : full);
        if (map.pickupBeats > 0) sync.timeSignature(map.origin(), full);
        for (int i = 0; i < map.tick.length; i++) {
            // .mid stores tempo as microseconds per beat.
            sync.tempo(map.tick[i], Math.round(6.0e10 / map.milliBpm[i]));
        }

        // Practice sections every 16 measures.
        MidiWriter.Track events = midi.track("EVENTS");
        long endTick = map.timeToTick(r.duration);
        int part = 1;
        for (int m = 0; map.measureStart(m) < endTick; m += 16) {
            events.text(m == 0 ? 0 : map.measureStart(m), "[section Part " + part++ + "]");
        }

        writeFrets(midi.track("PART GUITAR"), r.chart);
        if (r.bassChart != null) writeFrets(midi.track("PART BASS"), r.bassChart);

        if (r.vocals != null && !r.vocals.phrases.isEmpty()) {
            writeVocals(midi.track("PART VOCALS"), r.vocals.phrases, null);
            List<String> singers = r.vocals.vocalists;
            // Two or three named singers also get a harmony part each, so that many people can
            // each sing their own part at once (YARG's Harmony instrument). Lines nobody is
            // named for are in every part.
            if (singers.size() >= 2 && singers.size() <= 3) {
                for (int h = 0; h < singers.size(); h++) {
                    writeVocals(midi.track("HARM" + (h + 1)), r.vocals.phrases, singers.get(h));
                }
            }
        }
        midi.write(out);
    }

    private static void writeFrets(MidiWriter.Track t, GuitarCharter.Chart chart) {
        for (int d = GuitarCharter.EASY; d <= GuitarCharter.EXPERT; d++) {
            int base = FRET_BASE[d];
            for (GuitarCharter.Note n : chart.notes.get(d)) {
                long end = n.tick + (n.sustain > 0 ? n.sustain : TAP_LENGTH);
                t.note(n.tick, end, base + n.lane);
                if (n.lane2 >= 0) t.note(n.tick, end, base + n.lane2);
                // Every note says outright whether it is strummed or a hammer-on, so the game
                // never has to guess from how close the notes are.
                t.note(n.tick, n.tick + 1, base + (n.hopo ? FORCE_HOPO : FORCE_STRUM));
            }
        }
        List<GuitarCharter.Note> expert = chart.notes.get(GuitarCharter.EXPERT);
        for (long[] p : chart.starPower) {
            if (hasNoteIn(expert, p[0], p[0] + p[1])) t.note(p[0], p[0] + p[1], STAR_POWER);
        }
    }

    /** @param singer only this singer's lines (and everyone's), or null for every line */
    private static void writeVocals(MidiWriter.Track t, List<LyricsCharter.Phrase> phrases, String singer) {
        for (LyricsCharter.Phrase p : phrases) {
            // Harmony parts share one set of phrases (the game takes them from the first part),
            // so every part marks every line, and only fills in the notes of its own.
            t.note(p.start, p.end, PHRASE);
            if (p.starPower) t.note(p.start, p.end, STAR_POWER);
            if (singer != null && !p.singers.isEmpty() && !p.singers.contains(singer)) continue;
            int spokenPitch = spokenPitch(p);
            for (LyricsCharter.Note n : p.notes) {
                t.lyric(n.tick, n.text);
                t.note(n.tick, n.end, n.pitch >= 0 ? n.pitch : spokenPitch);
            }
        }
    }

    /** Spoken notes still need a note number; the middle of the line keeps the track's range steady. */
    private static int spokenPitch(LyricsCharter.Phrase p) {
        for (LyricsCharter.Note n : p.notes) if (n.pitch >= 0) return n.pitch;
        return 60;
    }

    private static boolean hasNoteIn(List<GuitarCharter.Note> notes, long a, long b) {
        for (GuitarCharter.Note n : notes) {
            if (n.tick >= b) return false;
            if (n.tick >= a) return true;
        }
        return false;
    }

    /**
     * Who sings each vocal phrase, by the phrase's start tick in the vocals track. YARG
     * Resurrected's Song Setup reads this to offer "sing as" a single vocalist.
     */
    public static void writeVocalists(Writer w, LyricsCharter.Result vocals) throws IOException {
        w.write("# Written by YARG Converter for YARG Resurrected (Song Setup > Vocalist).\n");
        w.write("# name N = singer; phrase = start tick, end tick (PART VOCALS), then the singers' numbers, or \"all\".\n");
        for (int i = 0; i < vocals.vocalists.size(); i++) {
            w.write("name " + (i + 1) + " = " + line(vocals.vocalists.get(i)) + "\n");
        }
        for (LyricsCharter.Phrase p : vocals.phrases) {
            StringBuilder who = new StringBuilder();
            for (String s : p.singers) {
                int i = vocals.vocalists.indexOf(s);
                if (i >= 0) who.append(' ').append(i + 1);
            }
            w.write("phrase = " + p.start + " " + p.end + (who.length() == 0 ? " all" : who.toString()) + "\n");
        }
    }

    public static void writeIni(Writer w, SongMeta meta, Result r) throws IOException {
        w.write("[song]\n");
        w.write("name = " + line(meta.titleOrDefault()) + "\n");
        w.write("artist = " + line(meta.artistOrDefault()) + "\n");
        if (!meta.album.trim().isEmpty()) w.write("album = " + line(meta.album) + "\n");
        if (!meta.genre.trim().isEmpty()) w.write("genre = " + line(meta.genre) + "\n");
        if (!meta.year.trim().isEmpty()) w.write("year = " + line(meta.year) + "\n");
        w.write("charter = " + line(meta.charter) + "\n");
        w.write("song_length = " + Math.round(r.duration * 1000) + "\n");
        w.write("preview_start_time = " + r.previewMs + "\n");
        w.write("diff_guitar = " + r.guitarTier + "\n");
        w.write("diff_bass = " + r.bassTier + "\n");
        w.write("diff_rhythm = -1\n");
        w.write("diff_drums = -1\n");
        w.write("diff_keys = -1\n");
        w.write("diff_vocals = " + r.vocalsTier + "\n");
        boolean harmonies = r.vocals != null && r.vocals.vocalists.size() >= 2 && r.vocals.vocalists.size() <= 3;
        w.write("diff_vocals_harm = " + (harmonies ? r.vocalsTier : -1) + "\n");
        w.write("delay = 0\n");
        w.write("loading_phrase = Auto-charted from audio by YARG Converter.\n");
    }

    private static String line(String s) {
        return s.replace("\r", " ").replace("\n", " ").trim();
    }
}
