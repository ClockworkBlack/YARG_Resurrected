package com.clockworkblack.yargconverter.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads and writes timed lyrics in the common .lrc format ("[01:23.45]words").
 *
 * Besides plain .lrc it understands:
 *  - word time stamps ("[00:12.00]<00:12.00>Say <00:12.40>my <00:12.90>name"), used as they are;
 *  - who sings what, for songs with several singers or a rapper. Either a header line before
 *    their lines, the way lyrics sites write it ("[Verse 1: Beyonce]", "[Chorus: Kelly &amp; Michelle]",
 *    "[Bridge: All]"), or a name at the start of a line ("Kelly: Say my name").
 *    Lines nobody is named for are sung by everyone.
 */
public final class Lrc {
    private Lrc() {}

    public static final class Line {
        public final double time;
        public final String text;
        /** Who sings this line; empty means everyone. */
        public final List<String> singers;
        /** Start time of each word of {@link #text} (split on spaces), NaN where the file gave none; null when it gave none at all. */
        public final double[] wordTimes;

        public Line(double time, String text) {
            this(time, text, new ArrayList<String>(), null);
        }

        public Line(double time, String text, List<String> singers, double[] wordTimes) {
            this.time = time;
            this.text = text;
            this.singers = singers;
            this.wordTimes = wordTimes;
        }
    }

    private static final Pattern STAMP = Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]");
    private static final Pattern OFFSET = Pattern.compile("\\[offset:\\s*([+-]?\\d+)\\s*\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern WORD_STAMP = Pattern.compile("<(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?>");
    /** .lrc information tags such as [ar:Artist] or [length:03:12], which are not lyrics. */
    private static final Pattern TAG = Pattern.compile("^\\[(ar|ti|al|au|by|re|ve|la|id|length|offset|tool|#)\\s*:.*\\]$", Pattern.CASE_INSENSITIVE);
    private static final Pattern BRACKETED = Pattern.compile("^\\[([^\\[\\]]{1,80})\\]$");
    private static final Pattern PREFIX = Pattern.compile("^([\\p{Lu}][\\p{L}\\p{M}.'’\\- ]{0,28}?)\\s*:\\s+(\\S.*)$");
    private static final Pattern SECTION = Pattern.compile(
            "^(intro|outro|verse|chorus|pre[- ]?chorus|post[- ]?chorus|hook|pre[- ]?hook|refrain|bridge|interlude|breakdown|"
                    + "instrumental|part|skit|spoken|rap|ad[- ]?libs?|break|drop|coda|vamp|solo|tag)\\b.*", Pattern.CASE_INSENSITIVE);
    private static final Pattern GROUP = Pattern.compile(
            "^(all|both|everyone|everybody|group|together|tutti|unison|full group|the group|band|ensemble)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern NAME_SPLIT = Pattern.compile("\\s*(?:,|&|\\+|/|;|\\band\\b|\\bwith\\b|\\bx\\b|\\bfeat\\.?|\\bft\\.?)\\s*", Pattern.CASE_INSENSITIVE);

    /** True when the text carries at least one "[mm:ss]" time stamp. */
    public static boolean hasTimestamps(String text) {
        return text != null && STAMP.matcher(text).find();
    }

    /**
     * Parses .lrc text. Lines without a time stamp are skipped (headers naming the singers are
     * remembered); blank timed lines are kept as gaps.
     */
    public static List<Line> parse(String text) {
        List<Line> out = new ArrayList<>();
        if (text == null) return out;
        double offset = 0;
        Matcher om = OFFSET.matcher(text);
        if (om.find()) {
            try {
                // Per the .lrc convention a positive offset makes lyrics appear earlier.
                offset = -Integer.parseInt(om.group(1)) / 1000.0;
            } catch (NumberFormatException ignored) {
                offset = 0;
            }
        }
        String[] raw = text.split("\\r?\\n");
        Names names = new Names(raw);
        List<String> current = new ArrayList<>();
        for (String r : raw) {
            Matcher m = STAMP.matcher(r);
            List<Double> times = new ArrayList<>();
            int end = 0;
            while (m.find() && m.start() == end) {
                times.add(seconds(m.group(1), m.group(2), m.group(3)));
                end = m.end();
            }
            String rest = r.substring(end).trim();
            if (TAG.matcher(rest).matches()) continue;
            List<String> header = names.header(rest);
            if (header != null) {
                current = header;
                continue;
            }
            if (times.isEmpty()) continue;

            // Word stamps: "<mm:ss.xx>" before a word says when it starts.
            List<String> words = new ArrayList<>();
            List<Double> wordAt = new ArrayList<>();
            boolean anyWordTime = false;
            Matcher wm = WORD_STAMP.matcher(rest);
            int at = 0;
            double pending = Double.NaN;
            while (true) {
                boolean found = wm.find();
                String chunk = rest.substring(at, found ? wm.start() : rest.length());
                for (String w : chunk.trim().split("\\s+")) {
                    if (w.isEmpty()) continue;
                    words.add(w);
                    wordAt.add(pending);
                    pending = Double.NaN;
                }
                if (!found) break;
                pending = seconds(wm.group(1), wm.group(2), wm.group(3)) + offset;
                anyWordTime = true;
                at = wm.end();
            }
            String line = join(words);
            List<String> singers = current;
            String[] named = names.prefix(line);
            if (named != null) {
                singers = names.split(named[0]);
                line = named[1];
                // The name was the first "word"; drop its time slot.
                int drop = named[0].trim().split("\\s+").length;
                for (int k = 0; k < drop && !words.isEmpty(); k++) {
                    words.remove(0);
                    double t = wordAt.remove(0);
                    if (!wordAt.isEmpty() && Double.isNaN(wordAt.get(0))) wordAt.set(0, t);
                }
            }
            double[] wt = null;
            if (anyWordTime && words.size() == line.split("\\s+").length) {
                wt = new double[wordAt.size()];
                for (int k = 0; k < wt.length; k++) wt[k] = wordAt.get(k) == null ? Double.NaN : Math.max(0, wordAt.get(k));
            }
            for (double t : times) out.add(new Line(Math.max(0, t + offset), line, singers, wt));
        }
        Collections.sort(out, new Comparator<Line>() {
            @Override
            public int compare(Line a, Line b) {
                return Double.compare(a.time, b.time);
            }
        });
        return out;
    }

    private static double seconds(String min, String sec, String frac) {
        double t = Integer.parseInt(min) * 60.0 + Integer.parseInt(sec);
        if (frac != null) t += Integer.parseInt(frac) / Math.pow(10, frac.length());
        return t;
    }

    private static String join(List<String> words) {
        StringBuilder sb = new StringBuilder();
        for (String w : words) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(w);
        }
        return sb.toString();
    }

    /** Everyone named as a singer in the lyrics, in order of first appearance. */
    public static List<String> singers(List<Line> lines) {
        List<String> out = new ArrayList<>();
        for (Line l : lines) for (String s : l.singers) if (!out.contains(s)) out.add(s);
        return out;
    }

    /**
     * Treats lines credited to the band itself (the artist name) as sung by everyone, so a
     * group's own name does not show up as one of its singers.
     */
    public static List<Line> creditBandToEveryone(List<Line> lines, String artist) {
        if (artist == null || artist.trim().isEmpty()) return lines;
        String band = simplify(artist);
        List<Line> out = new ArrayList<>(lines.size());
        for (Line l : lines) {
            List<String> s = new ArrayList<>();
            for (String name : l.singers) if (!simplify(name).equals(band)) s.add(name);
            out.add(s.size() == l.singers.size() ? l : new Line(l.time, l.text, s, l.wordTimes));
        }
        return out;
    }

    private static String simplify(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    /** Works out which names in a lyrics text are singers, and how each is spelled. */
    private static final class Names {
        /** Lower-cased spelling -> the spelling used for that singer. */
        private final Map<String, String> known = new LinkedHashMap<>();
        private final Map<String, Integer> prefixCount = new HashMap<>();

        Names(String[] raw) {
            // Headers first, so a name a header introduced is recognised at the start of a line too.
            for (String r : raw) {
                String rest = STAMP.matcher(r).replaceAll("").trim();
                List<String> h = header(rest);
                if (h != null) for (String n : h) learn(n);
            }
            for (String r : raw) {
                String rest = WORD_STAMP.matcher(STAMP.matcher(r).replaceAll("")).replaceAll(" ").replaceAll("\\s+", " ").trim();
                Matcher m = PREFIX.matcher(rest);
                if (m.matches() && !SECTION.matcher(m.group(1)).matches()) {
                    String key = m.group(1).trim().toLowerCase(Locale.ROOT);
                    Integer c = prefixCount.get(key);
                    prefixCount.put(key, c == null ? 1 : c + 1);
                }
            }
        }

        /** @return the singers a header line names (empty for everyone), or null if the line is not a header */
        List<String> header(String text) {
            if (text.isEmpty() || TAG.matcher(text).matches()) return null;
            Matcher m = BRACKETED.matcher(text);
            if (!m.matches()) return null;
            String inside = m.group(1).trim();
            int colon = inside.indexOf(':');
            if (colon >= 0) return split(inside.substring(colon + 1));
            if (SECTION.matcher(inside).matches()) return new ArrayList<>();
            // "[Beyonce]" on its own names the singer.
            return split(inside);
        }

        /** @return {name, rest of the line} when the line starts with a singer's name, else null */
        String[] prefix(String line) {
            Matcher m = PREFIX.matcher(line);
            if (!m.matches()) return null;
            String name = m.group(1).trim();
            if (SECTION.matcher(name).matches()) return null;
            String key = name.toLowerCase(Locale.ROOT);
            boolean declared = known.containsKey(key) || GROUP.matcher(name).matches();
            Integer count = prefixCount.get(key);
            // A one-off "Word: ..." is more likely part of the lyric than a singer's name.
            if (!declared && (count == null || count < 2)) return null;
            return new String[] {name, m.group(2)};
        }

        List<String> split(String names) {
            List<String> out = new ArrayList<>();
            String cleaned = names.replaceAll("[()\\[\\]{}*]", " ").replaceAll("\\s+", " ").trim();
            for (String part : NAME_SPLIT.split(cleaned)) {
                String n = part.trim();
                if (n.isEmpty()) continue;
                if (GROUP.matcher(n).matches()) return new ArrayList<>();
                String spelled = learn(n);
                if (!out.contains(spelled)) out.add(spelled);
            }
            return out;
        }

        /** Remembers a name; "Kelly" and "Kelly Rowland" are the same singer. */
        private String learn(String name) {
            String n = name.trim();
            if (n.isEmpty() || GROUP.matcher(n).matches()) return n;
            String key = n.toLowerCase(Locale.ROOT);
            String have = known.get(key);
            if (have != null) return have;
            for (Map.Entry<String, String> e : known.entrySet()) {
                String k = e.getKey();
                if (key.startsWith(k + " ") || k.startsWith(key + " ")) {
                    known.put(key, e.getValue());
                    return e.getValue();
                }
            }
            known.put(key, n);
            return n;
        }
    }

    /**
     * The sung lines of timed lyrics as written, without their times: a "Name:" in front of a
     * line stays, so timing them again keeps who sings what. Lines that are only a time (gaps),
     * info tags and headers are left out.
     */
    public static List<String> sungLines(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        for (String raw : text.split("\\r?\\n")) {
            Matcher m = STAMP.matcher(raw);
            int end = 0;
            boolean timed = false;
            while (m.find() && m.start() == end) {
                end = m.end();
                timed = true;
            }
            if (!timed) continue;
            String rest = WORD_STAMP.matcher(raw.substring(end)).replaceAll("").replaceAll("\\s+", " ").trim();
            if (rest.isEmpty() || TAG.matcher(rest).matches() || BRACKETED.matcher(rest).matches()) continue;
            out.add(rest);
        }
        return out;
    }

    /** Splits pasted lyrics into the lines that will be shown, dropping blanks and "[Chorus]" style headers. */
    public static List<String> plainLines(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        for (String raw : text.split("\\r?\\n")) {
            String s = raw.replaceAll("\\s+", " ").trim();
            if (s.isEmpty()) continue;
            if (isHeaderLine(s)) continue;
            out.add(s);
        }
        return out;
    }

    private static boolean isHeaderLine(String s) {
        return s.matches("^[\\[(].*[\\])]$") && s.length() < 80;
    }

    /**
     * Puts the singer headers of the original lyrics back into lyrics that were timed by
     * tapping (which only times the sung lines), each before the line it came before.
     */
    public static String restoreHeaders(String original, String timed) {
        if (original == null || timed == null) return timed;
        List<String> sung = new ArrayList<>();
        Map<Integer, List<String>> before = new HashMap<>();
        boolean timedOriginal = hasTimestamps(original);
        for (String raw : original.split("\\r?\\n")) {
            String s = raw.trim();
            String rest = STAMP.matcher(s).replaceAll("").trim();
            if (rest.isEmpty()) continue;
            if (TAG.matcher(rest).matches()) continue;
            if (BRACKETED.matcher(rest).matches() && rest.length() < 80) {
                List<String> list = before.get(sung.size());
                if (list == null) before.put(sung.size(), list = new ArrayList<>());
                list.add(rest);
                continue;
            }
            if (!timedOriginal && isHeaderLine(rest)) continue;
            if (timedOriginal && !STAMP.matcher(s).find()) continue;
            sung.add(rest);
        }
        if (before.isEmpty()) return timed;
        StringBuilder sb = new StringBuilder();
        int index = 0;
        for (String raw : timed.split("\\r?\\n")) {
            if (STAMP.matcher(raw).find()) {
                List<String> h = before.get(index);
                if (h != null) for (String x : h) sb.append(x).append('\n');
                index++;
            }
            sb.append(raw).append('\n');
        }
        List<String> tail = before.get(index);
        if (tail != null) for (String x : tail) sb.append(x).append('\n');
        return sb.toString();
    }

    public static String format(List<Line> lines) {
        StringBuilder sb = new StringBuilder();
        for (Line l : lines) {
            sb.append(stamp(l.time)).append(l.text).append('\n');
        }
        return sb.toString();
    }

    public static String stamp(double seconds) {
        int cs = (int) Math.round(Math.max(0, seconds) * 100);
        return String.format(Locale.US, "[%02d:%02d.%02d]", cs / 6000, (cs / 100) % 60, cs % 100);
    }
}
