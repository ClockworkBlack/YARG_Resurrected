using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using YARG.Core;
using YARG.Core.Chart;
using YARG.Gameplay;

namespace VocalsTests
{
    public static class Program
    {
        private static int _failures;

        private static void Check(bool ok, string what)
        {
            if (!ok)
            {
                _failures++;
                Console.WriteLine("  FAIL: " + what);
            }
        }

        public static int Main(string[] args)
        {
            if (args.Length < 1)
            {
                Console.WriteLine("usage: VocalsTests <song folder written by the converter's CoreTest sample>");
                return 2;
            }
            string dir = args[0];
            var expected = ReadExpected(Path.Combine(dir, "expected.txt"));

            Console.WriteLine("Converter song read by YARG.Core");
            var chart = SongChart.FromFile(ParseSettings.Default, Path.Combine(dir, "notes.mid"));
            Vocals(chart, expected);
            Guitar(chart, expected);

            Console.WriteLine("Sing as (Song Setup)");
            SingAs(dir, expected);
            Harmonies(dir);
            Parsing();

            if (_failures > 0)
            {
                Console.WriteLine($"FAILED: {_failures} check(s)");
                return 1;
            }
            Console.WriteLine("All checks passed");
            return 0;
        }

        private static Dictionary<string, string[]> ReadExpected(string path)
        {
            var d = new Dictionary<string, string[]>();
            foreach (string line in File.ReadAllLines(path))
            {
                var f = line.Split(' ');
                if (f.Length < 2) continue;
                string key = f[0] == "singer" ? "singer " + f[1] : f[0];
                d[key] = f.Skip(f[0] == "singer" ? 2 : 1).ToArray();
            }
            return d;
        }

        private static int Int(Dictionary<string, string[]> e, string key, int index = 0) => int.Parse(e[key][index]);

        private static List<VocalsPhrase> Sung(VocalsPart part) => part.NotePhrases.Where(p => p.PhraseParentNote.ChildNotes.Count > 0).ToList();

        /// <summary>Every vocal note in the phrases, pitch slides (children of a note) included.</summary>
        private static List<VocalNote> AllNotes(IEnumerable<VocalsPhrase> phrases)
        {
            var list = new List<VocalNote>();
            foreach (var p in phrases)
            {
                foreach (var n in p.PhraseParentNote.ChildNotes)
                {
                    list.Add(n);
                    list.AddRange(n.ChildNotes);
                }
            }
            return list;
        }

        private static void Vocals(SongChart chart, Dictionary<string, string[]> e)
        {
            Check(chart.Vocals.Parts.Count == 1, "one solo vocals part");
            var solo = chart.Vocals.Parts[0];
            var phrases = Sung(solo);
            var notes = AllNotes(phrases);
            int slides = phrases.Sum(p => p.PhraseParentNote.ChildNotes.Sum(n => n.ChildNotes.Count));
            int spoken = notes.Count(n => n.IsNonPitched);
            Console.WriteLine($"  vocals: {phrases.Count} lines, {notes.Count} notes ({spoken} spoken, {slides} slides)");
            Check(phrases.Count == Int(e, "phrases"), $"every line is a phrase ({phrases.Count} vs {Int(e, "phrases")})");
            Check(notes.Count == Int(e, "notes"), $"every note read ({notes.Count} vs {Int(e, "notes")})");
            Check(spoken == Int(e, "spoken"), $"spoken (rap) notes read as non-pitched ({spoken} vs {Int(e, "spoken")})");
            Check(slides == Int(e, "slides"), $"runs read as pitch slides ({slides} vs {Int(e, "slides")})");
            foreach (var n in notes.Where(n => !n.IsNonPitched)) Check(n.Pitch >= 36 && n.Pitch <= 84, "pitch in range " + n.Pitch);

            // Lyrics: shown text has no chart symbols left in it, and every phrase has words.
            foreach (var p in phrases)
            {
                Check(p.Lyrics.Count > 0, "phrase at " + p.Tick + " has lyrics");
                foreach (var l in p.Lyrics) Check(l.Text.IndexOfAny(new[] { '#', '^', '[', ']', '"' }) < 0, "clean lyric '" + l.Text + "'");
            }
            Check(solo.StaticLyricPhrases.Count >= phrases.Count, "lyric bar has every line");
            // Phrases do not run on into the next one.
            for (int i = 1; i < phrases.Count; i++) Check(phrases[i - 1].TickEnd <= phrases[i].Tick, "phrases do not overlap at " + phrases[i].Tick);

            int singers = e.Keys.Count(k => k.StartsWith("singer "));
            Check(chart.Harmony.Parts.Count == singers, $"a harmony part per singer ({chart.Harmony.Parts.Count})");
            for (int k = 1; k <= Math.Min(singers, chart.Harmony.Parts.Count); k++)
            {
                var part = chart.Harmony.Parts[k - 1];
                int lines = Sung(part).Count, own = AllNotes(Sung(part)).Count;
                Console.WriteLine($"  harmony {k} ({e["singer " + k][2]}): {lines} lines, {own} notes");
                Check(lines == Int(e, "singer " + k, 0), $"harmony {k} has its singer's lines");
                Check(own == Int(e, "singer " + k, 1), $"harmony {k} has its singer's notes");
            }
        }

        private static void Guitar(SongChart chart, Dictionary<string, string[]> e)
        {
            var expert = chart.FiveFretGuitar.GetDifficulty(Difficulty.Expert).Notes;
            int hopos = expert.Count(n => n.IsHopo);
            Console.WriteLine($"  guitar: {expert.Count} Expert notes, {hopos} hammer-ons, {expert.Count(n => n.IsTap)} taps");
            Check(expert.Count == Int(e, "expert", 0), "Expert notes all read");
            Check(hopos == Int(e, "expert", 1), "hammer-ons exactly where the converter put them");
            Check(expert.All(n => !n.IsTap), "no taps");
            foreach (var d in new[] { Difficulty.Easy, Difficulty.Medium })
            {
                Check(chart.FiveFretGuitar.GetDifficulty(d).Notes.All(n => n.IsStrum), d + " is all strummed");
            }
        }

        private static void SingAs(string dir, Dictionary<string, string[]> e)
        {
            var parts = VocalistParts.ForSong(dir, 3);
            Check(parts != null && !parts.FromHarmony, "singers read from vocalists.txt");
            if (parts == null) return;
            int singers = e.Keys.Count(k => k.StartsWith("singer "));
            Check(parts.Count == singers, "every singer offered");
            Check(parts.Label(0) == "Everyone", "choice 0 is everyone");
            for (int k = 1; k <= parts.Count; k++)
            {
                Check(parts.Label(k) == e["singer " + k][2], $"singer {k} is {e["singer " + k][2]} ({parts.Label(k)})");
                var chart = SongChart.FromFile(ParseSettings.Default, Path.Combine(dir, "notes.mid"));
                bool changed = parts.Apply(chart, k);
                var solo = chart.Vocals.Parts[0];
                int lines = Sung(solo).Count, notes = AllNotes(Sung(solo)).Count;
                Console.WriteLine($"  singing as {parts.Label(k)}: {lines} lines, {notes} notes");
                Check(changed && chart.Vocals.Parts.Count == 1 && !solo.IsHarmony, "solo part replaced");
                Check(lines == Int(e, "singer " + k, 0), $"only {parts.Label(k)}'s lines (and everyone's) to sing");
                Check(notes == Int(e, "singer " + k, 1), $"with all of their notes");
                Check(solo.StaticLyricPhrases.Count == Sung(solo).Count, "lyric bar matches");
                // Star Power only where the singer still sings.
                foreach (var sp in solo.OtherPhrases.Where(p => p.Type == PhraseType.StarPower))
                {
                    Check(solo.NotePhrases.Any(p => p.Tick < sp.TickEnd && p.TickEnd > sp.Tick), "Star Power phrase has notes");
                }
            }
            var whole = SongChart.FromFile(ParseSettings.Default, Path.Combine(dir, "notes.mid"));
            int before = Sung(whole.Vocals.Parts[0]).Count;
            Check(!parts.Apply(whole, 0) && Sung(whole.Vocals.Parts[0]).Count == before, "everyone leaves the chart alone");
        }

        private static void Harmonies(string dir)
        {
            // A song with harmonies but no vocalists.txt: its harmony parts are the choices.
            string empty = Path.Combine(Path.GetTempPath(), "vocals-tests-" + Guid.NewGuid().ToString("N"));
            Directory.CreateDirectory(empty);
            try
            {
                var parts = VocalistParts.ForSong(empty, 3);
                Check(parts != null && parts.FromHarmony && parts.Count == 3 && parts.Label(2) == "Harmony 2", "harmony parts offered");
                Check(VocalistParts.ForSong(empty, 1) == null, "nothing to choose with one part");
                if (parts == null) return;
                var chart = SongChart.FromFile(ParseSettings.Default, Path.Combine(dir, "notes.mid"));
                int harm2 = AllNotes(Sung(chart.Harmony.Parts[1])).Count;
                Check(parts.Apply(chart, 2), "harmony 2 applied");
                Check(AllNotes(Sung(chart.Vocals.Parts[0])).Count == harm2 && !chart.Vocals.Parts[0].IsHarmony, "harmony 2 sung on the solo track");
            }
            finally
            {
                Directory.Delete(empty, true);
            }
        }

        private static void Parsing()
        {
            Check(VocalistParts.Parse(new StringReader("name 1 = Solo\nphrase = 0 100 1\n")) == null, "one singer is no choice");
            Check(VocalistParts.Parse(new StringReader("garbage\n= = =\nname x = A\n")) == null, "garbage ignored");
            Check(VocalistParts.Parse(new StringReader("name 1 = A\nname 3 = C\n")) == null, "gaps in numbering refused");
            var p = VocalistParts.Parse(new StringReader("# c\nname 1 = A\nname 2 = B\nphrase = 100 200 2\nphrase = 300 400 all\nphrase = 500 600 1 2\nphrase = bad\n"));
            Check(p != null && p.Count == 2, "two singers");
            if (p == null) return;
            Check(!p.Sings(1, 100) && p.Sings(2, 150), "B's line");
            Check(p.Sings(1, 300) && p.Sings(2, 300), "everyone's line");
            Check(p.Sings(1, 500) && p.Sings(2, 500), "duet line");
            Check(p.Sings(1, 50) && p.Sings(1, 250), "unlisted ticks are everyone's");
        }
    }
}
