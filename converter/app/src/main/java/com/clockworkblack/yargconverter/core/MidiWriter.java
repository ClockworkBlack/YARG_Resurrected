package com.clockworkblack.yargconverter.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** A minimal Standard MIDI File (format 1) writer: tempo, time signatures, text, lyrics and notes. */
final class MidiWriter {
    private final int resolution;
    private final List<Track> tracks = new ArrayList<>();

    MidiWriter(int resolution) {
        this.resolution = resolution;
    }

    Track track(String name) {
        Track t = new Track();
        t.meta(0, 0x03, name);
        tracks.add(t);
        return t;
    }

    static final class Track {
        private final List<Event> events = new ArrayList<>();
        private int seq;

        // Within one tick: notes that end go first, then text, then notes that start.
        void noteOn(long tick, int note) {
            events.add(new Event(tick, 2, seq++, new byte[] {(byte) 0x90, (byte) note, 100}));
        }

        void noteOff(long tick, int note) {
            events.add(new Event(tick, 0, seq++, new byte[] {(byte) 0x80, (byte) note, 0}));
        }

        void note(long tick, long end, int note) {
            noteOn(tick, note);
            noteOff(Math.max(tick + 1, end), note);
        }

        void text(long tick, String text) {
            meta(tick, 0x01, text);
        }

        void lyric(long tick, String text) {
            meta(tick, 0x05, text);
        }

        void tempo(long tick, long microsPerQuarter) {
            long m = Math.max(1, Math.min(0xFFFFFF, microsPerQuarter));
            events.add(new Event(tick, 1, seq++, new byte[] {(byte) 0xFF, 0x51, 3, (byte) (m >> 16), (byte) (m >> 8), (byte) m}));
        }

        void timeSignature(long tick, int numerator) {
            events.add(new Event(tick, 1, seq++, new byte[] {(byte) 0xFF, 0x58, 4, (byte) numerator, 2, 24, 8}));
        }

        void meta(long tick, int type, String text) {
            byte[] data = text.getBytes(StandardCharsets.UTF_8);
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            b.write(0xFF);
            b.write(type);
            writeVlq(b, data.length);
            b.write(data, 0, data.length);
            events.add(new Event(tick, 1, seq++, b.toByteArray()));
        }

        byte[] encode() {
            List<Event> sorted = new ArrayList<>(events);
            Collections.sort(sorted, new Comparator<Event>() {
                @Override
                public int compare(Event a, Event b) {
                    int c = Long.compare(a.tick, b.tick);
                    if (c != 0) return c;
                    c = Integer.compare(a.order, b.order);
                    return c != 0 ? c : Integer.compare(a.seq, b.seq);
                }
            });
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            long at = 0;
            for (Event e : sorted) {
                writeVlq(out, e.tick - at);
                at = e.tick;
                out.write(e.data, 0, e.data.length);
            }
            writeVlq(out, 0);
            out.write(0xFF);
            out.write(0x2F);
            out.write(0);
            return out.toByteArray();
        }
    }

    private static final class Event {
        final long tick;
        final int order;
        final int seq;
        final byte[] data;

        Event(long tick, int order, int seq, byte[] data) {
            this.tick = Math.max(0, tick);
            this.order = order;
            this.seq = seq;
            this.data = data;
        }
    }

    private static void writeVlq(ByteArrayOutputStream out, long value) {
        long v = Math.max(0, value);
        long buffer = v & 0x7F;
        while ((v >>= 7) > 0) {
            buffer <<= 8;
            buffer |= 0x80 | (v & 0x7F);
        }
        while (true) {
            out.write((int) (buffer & 0xFF));
            if ((buffer & 0x80) != 0) buffer >>= 8;
            else break;
        }
    }

    void write(OutputStream out) throws IOException {
        out.write(new byte[] {'M', 'T', 'h', 'd', 0, 0, 0, 6, 0, 1});
        out.write(new byte[] {(byte) (tracks.size() >> 8), (byte) tracks.size(), (byte) (resolution >> 8), (byte) resolution});
        for (Track t : tracks) {
            byte[] body = t.encode();
            out.write(new byte[] {'M', 'T', 'r', 'k',
                    (byte) (body.length >> 24), (byte) (body.length >> 16), (byte) (body.length >> 8), (byte) body.length});
            out.write(body);
        }
    }
}
