// Tests for HookFinder: telling a song's hooks from its verses.
using System.Collections.Generic;
using YARG.Gameplay.VocalBattle;

namespace VocalsTests
{
    public static class HookTests
    {
        public static void Run()
        {
            // Verse, hook, verse, hook, with a short ad-lib and a changed hook line
            var texts = new List<string>
            {
                "I been up all night thinking", "Running through the city lights", "Yeah",
                "Say my name, say my name", "When no one is around you", "Say my name, say my name",
                "Second verse is something new", "Nothing here comes back again", "Uh",
                "Say my name, say my name", "If somebody's watching you", "Say my name, say my name",
            };
            var sung = new List<bool>();
            foreach (var t in texts) sung.Add(true);
            bool[] hook = HookFinder.Hooks(texts, sung, null);
            bool[] want = { false, false, false, true, true, true, false, false, false, true, true, true };
            bool right = true;
            for (int i = 0; i < want.Length; i++) right &= hook[i] == want[i];
            Program.Check(right, "hooks are the lines that come round again, a changed line between them included, ad-libs with their verse");

            // A verse that borrows one line of the hook stays a verse
            var borrowed = new List<string>
            {
                "Say my name, say my name", "Say my name, say my name",
                "Walking down the road alone", "Thinking of the things you said", "Say my name, say my name",
                "Nobody else can hear me", "Counting every step I take",
                "Say my name, say my name", "Say my name, say my name",
            };
            var all = new List<bool>();
            foreach (var t in borrowed) all.Add(true);
            bool[] b = HookFinder.Hooks(borrowed, all, null);
            Program.Check(b[0] && b[1] && !b[2] && !b[3] && !b[4] && !b[5] && !b[6] && b[7] && b[8], "one hook line alone inside a verse stays verse");

            // Section names from the chart win
            var names = new List<string> { "verse_1", "verse_1", "chorus_1", "chorus_1", "prechorus", "verse_2" };
            var lines = new List<string> { "a b c d e f g h", "i j k l m n o p", "q r s t u v w x", "y z a b c d e f", "g h i j k l m n", "o p q r s t u v" };
            var six = new List<bool> { true, true, true, true, true, true };
            bool[] n = HookFinder.Hooks(lines, six, names);
            Program.Check(!n[0] && !n[1] && n[2] && n[3] && !n[4] && !n[5], "a chart's chorus sections are its hooks, pre-chorus is not");

            // Nothing repeats: no hook
            var once = new List<string> { "one line of words", "another line here", "and a third one now", "the last of them all" };
            bool[] none = HookFinder.Hooks(once, new List<bool> { true, true, true, true }, null);
            Program.Check(!none[0] && !none[1] && !none[2] && !none[3], "a song where nothing comes round again has no hook");

            Program.Check(HookFinder.Wants(VocalSection.Hooks, true) && !HookFinder.Wants(VocalSection.Hooks, false)
                && HookFinder.Wants(VocalSection.Verses, false) && HookFinder.Wants(VocalSection.Whole, false), "who sings which line");
        }
    }
}
