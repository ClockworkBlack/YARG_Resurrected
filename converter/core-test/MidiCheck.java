import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import javax.sound.midi.MetaMessage;
import javax.sound.midi.MidiEvent;
import javax.sound.midi.MidiSystem;
import javax.sound.midi.Sequence;
import javax.sound.midi.ShortMessage;
import javax.sound.midi.Track;

/**
 * Reads back a notes.mid written by the converter (with Java's own MIDI reader) and checks it
 * is put together the way YARG expects: a tempo map first, notes that start and end, lyrics
 * inside phrases, vocal notes that do not overlap, and every guitar note marked as strum or
 * hammer-on. The game's own reader is run on the same file in tests/VocalsTests.
 */
final class MidiCheck {
    /** Problems found; empty when the file is fine. */
    final List<String> problems = new ArrayList<>();
    final Map<String, Integer> notesPerTrack = new LinkedHashMap<>();
    /** Vocal notes per track: {start, end, pitch}. */
    final Map<String, List<long[]>> vocals = new HashMap<>();
    final Map<String, List<long[]>> phrases = new HashMap<>();
    final Map<String, TreeMap<Long, String>> lyrics = new HashMap<>();
    /** Expert guitar: tick -> {frets mask, forced type (5 hopo / 6 strum, 0 none), sustain}. */
    final TreeMap<Long, int[]> expertGuitar = new TreeMap<>();
    int resolution;
    String title;

    static MidiCheck of(byte[] file) throws Exception {
        MidiCheck c = new MidiCheck();
        Sequence seq = MidiSystem.getSequence(new ByteArrayInputStream(file));
        c.resolution = seq.getResolution();
        if (seq.getDivisionType() != Sequence.PPQ) c.problems.add("not a ticks-per-beat file");
        Track[] tracks = seq.getTracks();
        if (tracks.length < 3) c.problems.add("only " + tracks.length + " tracks");
        for (int t = 0; t < tracks.length; t++) c.read(t, tracks[t]);
        return c;
    }

    private void read(int index, Track track) {
        String name = null;
        boolean tempoAtZero = false;
        Map<Integer, Long> open = new HashMap<>();
        List<long[]> notes = new ArrayList<>(); // start, end, number
        TreeMap<Long, String> text = new TreeMap<>();
        for (int i = 0; i < track.size(); i++) {
            MidiEvent e = track.get(i);
            long tick = e.getTick();
            if (e.getMessage() instanceof MetaMessage) {
                MetaMessage m = (MetaMessage) e.getMessage();
                String s = new String(m.getData(), StandardCharsets.UTF_8);
                if (m.getType() == 0x03 && name == null) name = s;
                if (m.getType() == 0x51 && tick == 0) tempoAtZero = true;
                if (m.getType() == 0x05 || m.getType() == 0x01) {
                    if (text.containsKey(tick)) problems.add(name + ": two texts at tick " + tick);
                    text.put(tick, s);
                }
            } else if (e.getMessage() instanceof ShortMessage) {
                ShortMessage m = (ShortMessage) e.getMessage();
                int key = m.getData1();
                boolean on = m.getCommand() == ShortMessage.NOTE_ON && m.getData2() > 0;
                boolean off = m.getCommand() == ShortMessage.NOTE_OFF || (m.getCommand() == ShortMessage.NOTE_ON && m.getData2() == 0);
                if (on) {
                    if (open.containsKey(key)) problems.add(name + ": note " + key + " started twice at " + tick);
                    open.put(key, tick);
                } else if (off) {
                    Long start = open.remove(key);
                    if (start == null) problems.add(name + ": note " + key + " ended without starting at " + tick);
                    else notes.add(new long[] {start, tick, key});
                }
            }
        }
        if (!open.isEmpty()) problems.add(name + ": notes never ended " + open.keySet());
        if (index == 0) {
            title = name;
            if (!tempoAtZero) problems.add("first track has no tempo at tick 0");
            return;
        }
        if (name == null) {
            problems.add("track " + index + " has no name");
            return;
        }
        notesPerTrack.put(name, notes.size());
        if (name.equals("PART GUITAR")) guitar(notes);
        if (name.equals("PART GUITAR") || name.equals("PART BASS")) frets(name, notes);
        if (name.equals("PART VOCALS") || name.startsWith("HARM")) vocal(name, notes, text);
        if (name.equals("EVENTS")) {
            for (String s : text.values()) if (!s.startsWith("[")) problems.add("EVENTS text without brackets: " + s);
        }
    }

    private void guitar(List<long[]> notes) {
        for (long[] n : notes) {
            int key = (int) n[2];
            if (key < 96 || key > 102) continue;
            int[] v = expertGuitar.get(n[0]);
            if (v == null) expertGuitar.put(n[0], v = new int[3]);
            if (key <= 100) {
                v[0] |= 1 << (key - 96);
                v[2] = (int) Math.max(v[2], n[1] - n[0]);
            } else {
                v[1] = key - 96;
            }
        }
    }

    private void frets(String name, List<long[]> notes) {
        // Each level: every note start has a forced marker, and each marker sits on a note.
        int[] bases = {60, 72, 84, 96};
        for (int base : bases) {
            TreeMap<Long, Boolean> starts = new TreeMap<>();
            TreeMap<Long, Integer> forced = new TreeMap<>();
            for (long[] n : notes) {
                int key = (int) n[2];
                if (key >= base && key <= base + 4) starts.put(n[0], true);
                if (key == base + 5 || key == base + 6) {
                    if (forced.containsKey(n[0])) problems.add(name + ": two force markers at " + n[0]);
                    forced.put(n[0], key - base);
                }
            }
            for (long t : starts.keySet()) if (!forced.containsKey(t)) problems.add(name + ": note at " + t + " (level " + base + ") not marked strum or hammer-on");
            for (long t : forced.keySet()) if (!starts.containsKey(t)) problems.add(name + ": force marker without a note at " + t);
        }
    }

    private void vocal(String name, List<long[]> notes, TreeMap<Long, String> text) {
        List<long[]> sung = new ArrayList<>();
        List<long[]> phr = new ArrayList<>();
        for (long[] n : notes) {
            if (n[2] == 105) phr.add(n);
            else if (n[2] >= 36 && n[2] <= 84) sung.add(n);
            else if (n[2] != 116) problems.add(name + ": unexpected note " + n[2]);
        }
        sung.sort((a, b) -> Long.compare(a[0], b[0]));
        phr.sort((a, b) -> Long.compare(a[0], b[0]));
        for (int i = 1; i < phr.size(); i++) {
            if (phr.get(i)[0] < phr.get(i - 1)[1]) problems.add(name + ": phrases overlap at " + phr.get(i)[0]);
        }
        for (int i = 0; i < sung.size(); i++) {
            long[] n = sung.get(i);
            if (i > 0 && n[0] < sung.get(i - 1)[1]) problems.add(name + ": vocal notes overlap at " + n[0]);
            if (n[1] <= n[0]) problems.add(name + ": empty vocal note at " + n[0]);
            if (!text.containsKey(n[0])) problems.add(name + ": vocal note without a lyric at " + n[0]);
            boolean inside = false;
            for (long[] p : phr) if (n[0] >= p[0] && n[1] <= p[1]) inside = true;
            if (!inside) problems.add(name + ": vocal note outside a phrase at " + n[0]);
        }
        for (Map.Entry<Long, String> e : text.entrySet()) {
            String s = e.getValue();
            if (s.contains("[") || s.contains("]") || s.contains("\"")) problems.add(name + ": unsafe lyric " + s);
            boolean onNote = false;
            for (long[] n : sung) if (n[0] == e.getKey()) onNote = true;
            if (!onNote) problems.add(name + ": lyric without a note: " + s);
        }
        vocals.put(name, sung);
        phrases.put(name, phr);
        lyrics.put(name, text);
    }
}
