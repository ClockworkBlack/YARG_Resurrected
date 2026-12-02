// "Sing as": lets a vocals player take one singer's lines of a song with several singers.
//
// Songs made by YARG Converter carry a vocalists.txt next to notes.mid that names the singers
// and says who sings each vocal phrase. Other songs with harmonies can be sung as one of their
// harmony parts on the solo vocals track. Nothing here depends on Unity, so it is tested
// against YARG.Core alone (tests/VocalsTests).

using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using YARG.Core;
using YARG.Core.Chart;

namespace YARG.Gameplay
{
    public sealed class VocalistParts
    {
        public const string FILE_NAME = "vocalists.txt";

        /// <summary>The singers (or harmony parts) a player can choose, in order. Choice 0 is everyone.</summary>
        public readonly List<string> Names = new();

        /// <summary>True when the choices are the song's harmony parts rather than named singers.</summary>
        public bool FromHarmony { get; private set; }

        private struct Line
        {
            public uint Start;
            public uint End;
            public bool Everyone;
            public HashSet<int> Singers;
        }

        private readonly List<Line> _lines = new();

        public int Count => Names.Count;

        /// <summary>"Everyone" for choice 0, otherwise the singer's name.</summary>
        public string Label(int choice)
        {
            return choice <= 0 || choice > Names.Count ? "Everyone" : Names[choice - 1];
        }

        /// <summary>
        /// The choices for a song: the named singers from its vocalists.txt, or else its harmony
        /// parts when it has more than one. Null when there is nothing to choose.
        /// </summary>
        public static VocalistParts ForSong(string songFolder, int harmonyParts)
        {
            try
            {
                if (!string.IsNullOrEmpty(songFolder) && Directory.Exists(songFolder))
                {
                    string path = Path.Combine(songFolder, FILE_NAME);
                    if (File.Exists(path))
                    {
                        using var reader = new StreamReader(path);
                        var parts = Parse(reader);
                        if (parts != null) return parts;
                    }
                }
            }
            catch (Exception)
            {
                // An unreadable file just means no named singers.
            }

            return harmonyParts >= 2 ? Harmonies(harmonyParts) : null;
        }

        /// <summary>Harmony parts as choices: "Harmony 1", "Harmony 2", ...</summary>
        public static VocalistParts Harmonies(int count)
        {
            var parts = new VocalistParts { FromHarmony = true };
            for (int i = 1; i <= count; i++) parts.Names.Add("Harmony " + i);
            return parts;
        }

        /// <summary>Reads a vocalists.txt. Null when it names fewer than two singers.</summary>
        public static VocalistParts Parse(TextReader reader)
        {
            var names = new SortedDictionary<int, string>();
            var parts = new VocalistParts();
            string raw;
            while ((raw = reader.ReadLine()) != null)
            {
                string s = raw.Trim();
                if (s.Length == 0 || s[0] == '#') continue;
                int eq = s.IndexOf('=');
                if (eq < 0) continue;
                string key = s.Substring(0, eq).Trim().ToLowerInvariant();
                string value = s.Substring(eq + 1).Trim();
                if (key.StartsWith("name "))
                {
                    if (int.TryParse(key.Substring(5).Trim(), NumberStyles.Integer, CultureInfo.InvariantCulture, out int n)
                        && n >= 1 && n <= 16 && value.Length > 0)
                    {
                        names[n] = value;
                    }
                }
                else if (key == "phrase")
                {
                    string[] f = value.Split(new[] { ' ', '\t' }, StringSplitOptions.RemoveEmptyEntries);
                    if (f.Length < 3
                        || !uint.TryParse(f[0], NumberStyles.Integer, CultureInfo.InvariantCulture, out uint start)
                        || !uint.TryParse(f[1], NumberStyles.Integer, CultureInfo.InvariantCulture, out uint end))
                    {
                        continue;
                    }

                    var line = new Line { Start = start, End = Math.Max(end, start + 1), Singers = new HashSet<int>() };
                    for (int i = 2; i < f.Length; i++)
                    {
                        if (f[i].Equals("all", StringComparison.OrdinalIgnoreCase)) line.Everyone = true;
                        else if (int.TryParse(f[i], NumberStyles.Integer, CultureInfo.InvariantCulture, out int who)) line.Singers.Add(who);
                    }
                    if (line.Singers.Count == 0) line.Everyone = true;
                    parts._lines.Add(line);
                }
            }

            // Singers are numbered from 1 with no gaps; anything else is not ours to guess at.
            int expect = 1;
            foreach (var kv in names)
            {
                if (kv.Key != expect++) return null;
                parts.Names.Add(kv.Value);
            }
            if (parts.Names.Count < 2) return null;
            parts._lines.Sort((a, b) => a.Start.CompareTo(b.Start));
            return parts;
        }

        /// <summary>Whether singer number <paramref name="choice"/> (from 1) sings the phrase starting at <paramref name="tick"/>.</summary>
        public bool Sings(int choice, uint tick)
        {
            foreach (var line in _lines)
            {
                if (tick < line.Start) break;
                if (tick < line.End) return line.Everyone || line.Singers.Contains(choice);
            }

            // A phrase the file does not mention is everyone's.
            return true;
        }

        /// <summary>
        /// Rewrites the chart's solo vocals for one singer: only that singer's lines (and the
        /// lines everyone sings) are left to sing. With harmony parts as the choices, the chosen
        /// harmony becomes the solo part. Choice 0 (everyone) leaves the chart as it is.
        /// </summary>
        /// <returns>True when the vocals were changed.</returns>
        public bool Apply(SongChart chart, int choice)
        {
            if (chart == null || choice <= 0 || choice > Names.Count) return false;

            VocalsPart source;
            if (FromHarmony)
            {
                if (chart.Harmony == null || choice > chart.Harmony.Parts.Count) return false;
                source = chart.Harmony.Parts[choice - 1];
            }
            else
            {
                if (chart.Vocals == null || chart.Vocals.Parts.Count == 0) return false;
                source = chart.Vocals.Parts[0];
            }
            if (source == null || source.NotePhrases.Count == 0) return false;

            var notes = new List<VocalsPhrase>();
            foreach (var phrase in source.NotePhrases)
            {
                if (FromHarmony || Sings(choice, phrase.Tick)) notes.Add(phrase.Clone());
            }
            var lyrics = new List<VocalsPhrase>();
            foreach (var phrase in source.StaticLyricPhrases)
            {
                if (FromHarmony || Sings(choice, phrase.Tick)) lyrics.Add(phrase.Clone());
            }
            if (notes.Count == 0) return false;

            // Star Power and other phrase markers only where this singer still sings.
            var other = new List<Phrase>();
            foreach (var phrase in source.OtherPhrases)
            {
                if (FromHarmony || phrase.Type != PhraseType.StarPower || Overlaps(notes, phrase.Tick, phrase.Tick + phrase.TickLength))
                {
                    other.Add(phrase.Clone());
                }
            }
            var text = new List<TextEvent>();
            foreach (var ev in source.TextEvents) text.Add(ev.Clone());

            var part = new VocalsPart(false, notes, lyrics, other, text);
            var old = chart.Vocals;
            var rangeShifts = old != null ? new List<VocalsRangeShift>(old.RangeShifts) : new List<VocalsRangeShift>();
            chart.Vocals = old != null
                ? new VocalsTrack(Instrument.Vocals, new List<VocalsPart> { part }, rangeShifts, old.Animations)
                : new VocalsTrack(Instrument.Vocals, new List<VocalsPart> { part }, rangeShifts);
            return true;
        }

        private static bool Overlaps(List<VocalsPhrase> phrases, uint start, uint end)
        {
            foreach (var p in phrases)
            {
                if (p.Tick < end && p.Tick + p.TickLength > start) return true;
            }
            return false;
        }
    }
}
