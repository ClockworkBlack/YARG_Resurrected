// YARG Resurrected - tells a song's hooks (choruses) from its verses, to sing only one or the other.
using System;
using System.Collections.Generic;
using System.Text;

namespace YARG.Gameplay.VocalBattle
{
    /// <summary>Which lines of a song a singer takes on.</summary>
    public enum VocalSection
    {
        /// <summary>Every line.</summary>
        Whole,
        /// <summary>The hooks: choruses, refrains, the lines that come round again.</summary>
        Hooks,
        /// <summary>Everything else: the verses (the "solos"), bridges, intros, ad-libs.</summary>
        Verses
    }

    /// <summary>
    /// Finds which lines of a song are its hook.
    ///
    /// A chart that names its sections ("[section chorus_1]", as Rock Band charts do) says so
    /// itself, and is believed. Otherwise the hook is what comes round again: a line whose words
    /// are sung again elsewhere in the song, with another such line one or two lines away (one
    /// repeated line alone is a verse borrowing a phrase, not a hook). A line between two hook lines is hook too, and a
    /// short line ("yeah", "uh") goes with the lines around it.
    /// </summary>
    public static class HookFinder
    {
        /// <summary>Fewer letters than this is too short to tell a hook by.</summary>
        public const int SHORTEST_KEY = 8;

        /// <summary>
        /// Which lines are hook.
        /// </summary>
        /// <param name="texts">The words of each line, in order.</param>
        /// <param name="sung">False for a line with nothing to sing: it goes with the line before it.</param>
        /// <param name="sectionNames">The name of the practice section each line starts in, or null.</param>
        public static bool[] Hooks(IReadOnlyList<string> texts, IReadOnlyList<bool> sung, IReadOnlyList<string> sectionNames)
        {
            int n = texts.Count;
            var hook = new bool[n];

            // The chart's own section names
            if (sectionNames != null && sectionNames.Count == n)
            {
                bool named = false;
                for (int i = 0; i < n; i++)
                {
                    hook[i] = IsHookName(sectionNames[i]);
                    named |= hook[i] && sung[i];
                }
                if (named)
                {
                    FollowSung(hook, sung);
                    return hook;
                }
                Array.Clear(hook, 0, n);
            }

            // Lines sung more than once
            var keys = new string[n];
            var count = new Dictionary<string, int>();
            for (int i = 0; i < n; i++)
            {
                keys[i] = sung[i] ? Key(texts[i]) : string.Empty;
                if (keys[i].Length >= SHORTEST_KEY)
                {
                    count.TryGetValue(keys[i], out int c);
                    count[keys[i]] = c + 1;
                }
            }

            // In the order they are sung, lines with words long enough to judge
            var order = new List<int>();
            for (int i = 0; i < n; i++)
            {
                if (sung[i] && keys[i].Length >= SHORTEST_KEY) order.Add(i);
            }

            var repeated = new bool[order.Count];
            for (int k = 0; k < order.Count; k++)
            {
                repeated[k] = count[keys[order[k]]] >= 2;
            }

            // A repeated line with another one or two lines away: the hook (a chorus often
            // alternates its title line with a line that changes)
            for (int k = 0; k < order.Count; k++)
            {
                bool near = false;
                for (int d = 1; d <= 2; d++)
                {
                    near |= k - d >= 0 && repeated[k - d];
                    near |= k + d < order.Count && repeated[k + d];
                }
                hook[order[k]] = repeated[k] && near;
            }

            // A line between hook lines is hook (a chorus with one line that changes each time)
            for (int k = 1; k + 1 < order.Count; k++)
            {
                if (!hook[order[k]] && hook[order[k - 1]] && hook[order[k + 1]]) hook[order[k]] = true;
            }

            // Short lines go with the line before them (or, at the start, the line after)
            int last = -1;
            for (int i = 0; i < n; i++)
            {
                if (sung[i] && keys[i].Length >= SHORTEST_KEY)
                {
                    last = i;
                    continue;
                }
                if (last >= 0)
                {
                    hook[i] = hook[last];
                }
                else
                {
                    int next = order.Count > 0 ? order[0] : -1;
                    hook[i] = next >= 0 && hook[next];
                }
            }

            return hook;
        }

        /// <summary>"chorus_1", "Hook 2", "refrain", "Chorus (Destiny's Child)" but not "pre-chorus".</summary>
        public static bool IsHookName(string name)
        {
            if (string.IsNullOrEmpty(name))
            {
                return false;
            }

            string s = name.ToLowerInvariant();
            if (s.Contains("pre-chorus") || s.Contains("prechorus") || s.Contains("pre chorus") || s.Contains("pre_chorus"))
            {
                return false;
            }
            return s.Contains("chorus") || s.Contains("hook") || s.Contains("refrain");
        }

        /// <summary>The letters and digits of a line, in lower case: the same words sung again give the same key.</summary>
        public static string Key(string text)
        {
            if (string.IsNullOrEmpty(text))
            {
                return string.Empty;
            }

            var sb = new StringBuilder(text.Length);
            foreach (char c in text)
            {
                if (char.IsLetterOrDigit(c)) sb.Append(char.ToLowerInvariant(c));
            }
            return sb.ToString();
        }

        /// <summary>Lines with nothing to sing take the label of the sung line before them.</summary>
        private static void FollowSung(bool[] hook, IReadOnlyList<bool> sung)
        {
            int last = -1;
            for (int i = 0; i < hook.Length; i++)
            {
                if (sung[i])
                {
                    last = i;
                }
                else if (last >= 0)
                {
                    hook[i] = hook[last];
                }
            }
        }

        /// <summary>Whether a line belongs to a singer who chose <paramref name="section"/>.</summary>
        public static bool Wants(VocalSection section, bool isHook)
        {
            return section == VocalSection.Whole || (section == VocalSection.Hooks) == isHook;
        }
    }
}
