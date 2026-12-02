package com.clockworkblack.yargconverter.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Splits English words into sung syllables ("baby" -> "ba", "by"), the way vocal charts give
 * each syllable its own note. A rule of thumb rather than a dictionary: one syllable per group of
 * vowels, a silent final "e" (and "-es" / "-ed" where they are not said), and the consonants
 * between two vowels shared out so the second syllable starts with a sound English allows.
 * Words that are not written in Latin letters stay whole.
 */
public final class Syllables {
    private Syllables() {}

    private static final String[] ONSETS = {
            "bl", "br", "ch", "cl", "cr", "dr", "dw", "fl", "fr", "gl", "gr", "kn", "ph", "pl", "pr", "qu", "sc",
            "sh", "sk", "sl", "sm", "sn", "sp", "st", "sw", "th", "tr", "tw", "wh", "wr", "scr", "shr", "spl",
            "spr", "squ", "str", "thr"};

    /** The pieces of {@code word}; joined together they give the word back exactly. */
    public static List<String> split(String word) {
        List<String> out = new ArrayList<>();
        int n = word.length();
        // Letters only in the middle; leading and trailing punctuation rides along.
        int a = 0, b = n;
        while (a < n && !Character.isLetter(word.charAt(a))) a++;
        while (b > a && !Character.isLetter(word.charAt(b - 1))) b--;
        String core = word.substring(a, b);
        if (core.length() < 3 || !latin(core)) {
            out.add(word);
            return out;
        }
        String low = core.toLowerCase(Locale.ROOT);
        int len = low.length();
        boolean[] vowel = new boolean[len];
        for (int i = 0; i < len; i++) {
            char c = low.charAt(i);
            vowel[i] = "aeiouàáâäèéêëìíîïòóôöùúûü".indexOf(c) >= 0 || (c == 'y' && i > 0 && !vowel[i - 1]);
        }
        // "qu": the u belongs to the q.
        for (int i = 1; i < len; i++) if (low.charAt(i) == 'u' && low.charAt(i - 1) == 'q') vowel[i] = false;
        List<int[]> groups = new ArrayList<>();
        for (int i = 0; i < len; ) {
            if (!vowel[i]) {
                i++;
                continue;
            }
            int j = i;
            while (j < len && vowel[j]) j++;
            groups.add(new int[] {i, j});
            i = j;
        }
        // Silent endings.
        boolean leEnding = false;
        if (groups.size() > 1) {
            int[] last = groups.get(groups.size() - 1);
            boolean endsE = last[0] == len - 1 && low.charAt(len - 1) == 'e';
            boolean le = endsE && len >= 3 && low.charAt(len - 2) == 'l' && !vowel[len - 3];
            leEnding = le;
            if (endsE && !le) groups.remove(groups.size() - 1);
            else if (last[0] == len - 2 && last[1] == len - 1 && (low.endsWith("es") || low.endsWith("ed"))) {
                char before = low.charAt(len - 3);
                boolean said = low.endsWith("ed") ? (before == 't' || before == 'd') : "sxzcg".indexOf(before) >= 0 || low.endsWith("shes") || low.endsWith("ches");
                if (!said) groups.remove(groups.size() - 1);
            }
        }
        if (groups.size() <= 1) {
            out.add(word);
            return out;
        }
        List<Integer> cuts = new ArrayList<>();
        for (int g = 1; g < groups.size(); g++) {
            int from = groups.get(g - 1)[1];
            int to = groups.get(g)[0];
            int consonants = to - from;
            int cut;
            if (consonants <= 1) {
                cut = from;
            } else {
                // Give the next syllable the longest ending of the cluster it may start with.
                cut = to - 1;
                for (int k = Math.min(3, consonants); k >= 2; k--) {
                    if (isOnset(low.substring(to - k, to))) {
                        cut = to - k;
                        break;
                    }
                }
                // A final "-le" takes the consonant before it with it: ta-ble, lit-tle.
                if (g == groups.size() - 1 && leEnding) cut = to - 2;
            }
            cuts.add(cut);
        }
        int prev = 0;
        for (int i = 0; i < cuts.size(); i++) {
            int cut = a + cuts.get(i);
            out.add(word.substring(prev, cut));
            prev = cut;
        }
        out.add(word.substring(prev));
        return out;
    }

    private static boolean isOnset(String s) {
        for (String o : ONSETS) if (o.equals(s)) return true;
        return false;
    }

    private static boolean latin(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetter(c) && c > 0x24F) return false;
        }
        return true;
    }
}
