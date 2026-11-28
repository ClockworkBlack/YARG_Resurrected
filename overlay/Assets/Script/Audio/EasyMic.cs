// YARG Resurrected - a singer gets a microphone without having to go and find one.
using System;
using System.Collections.Generic;
using YARG.Core;
using YARG.Core.Audio;
using YARG.Core.Logging;
using YARG.Menu.Persistent;
using YARG.Player;

namespace YARG.Audio
{
    /// <summary>
    /// To sing, a player needs a microphone in their profile. That used to mean opening a list of
    /// every controller and microphone and picking one. Now a singer without a microphone is given
    /// the best one nobody else is using: the phone's own on a phone, the computer's first on a
    /// computer. It can still be changed (the Microphone row on the screen before a song).
    ///
    /// The same on every system: the list of microphones comes from the game's sound library
    /// (Windows, macOS, Linux, Android), plus Android's own list on a phone.
    /// </summary>
    public static class EasyMic
    {
        // Not real microphones: what the computer is playing, fed back in
        private static readonly string[] NotAMic = { "monitor of", "stereo mix", "what u hear", "loopback", "wave out" };

        /// <summary>The microphones nobody is singing into, the best first. Phones joined over Wi-Fi are not here: each belongs to its own player.</summary>
        public static List<(int id, string name)> Free(YargPlayer forPlayer)
        {
            var free = new List<(int id, string name)>();
            try
            {
                var taken = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                foreach (var other in PlayerContainer.Players)
                {
                    if (other != forPlayer && other.Bindings?.Microphone != null)
                    {
                        taken.Add(other.Bindings.Microphone.DisplayName);
                    }
                }

                foreach (var mic in GlobalAudioHandler.GetAllInputDevices())
                {
                    if (!YARG.Remote.RemoteMics.IsRemoteId(mic.id) || AndroidMics.IsAndroidId(mic.id))
                    {
                        if (!taken.Contains(mic.name))
                        {
                            free.Add(mic);
                        }
                    }
                }

                free.Sort((a, b) => Rank(a.name).CompareTo(Rank(b.name)));

                // What isn't a microphone is only listed when there is nothing else
                if (free.Count > 0 && Rank(free[0].name) < 8)
                {
                    free.RemoveAll(m => Rank(m.name) >= 8);
                }
            }
            catch (Exception e)
            {
                YargLogger.LogException(e, "Couldn't list the microphones");
            }
            return free;
        }

        /// <summary>Lower is better. (For tests.)</summary>
        public static int Rank(string name)
        {
            string lower = (name ?? string.Empty).ToLowerInvariant();
            foreach (string not in NotAMic)
            {
                if (lower.Contains(not))
                {
                    return 9;
                }
            }

            // Linux lists its sound system's own parts next to the microphones
            if (lower.Contains("plugin") || lower.Contains("jack audio connection") || lower.Contains("open sound system"))
            {
                return 8;
            }

            // A microphone plugged in for the purpose, then a headset, then whatever is built in
            if (lower.Contains("usb")) return 0;
            if (lower.Contains("headset")) return 1;
            if (lower.Contains("this phone")) return 2;
            return 3;
        }

        /// <summary>
        /// Gives a singer who has no microphone the best free one. True when they have one afterwards.
        /// </summary>
        public static bool TryGive(YargPlayer player, bool toast)
        {
            try
            {
                if (player == null || !player.IsMissingMicrophone)
                {
                    return player != null && player.Bindings?.Microphone != null;
                }

                foreach (var mic in Free(player))
                {
                    if (Rank(mic.name) >= 8)
                    {
                        break;
                    }

                    var device = GlobalAudioHandler.CreateInputDevice(mic.id, mic.name);
                    if (device == null)
                    {
                        continue;
                    }

                    player.Bindings.AddMicrophone(device);
                    YargLogger.LogInfo("Microphone for " + player.Profile.Name + ": " + mic.name + " (picked by the game)");
                    if (toast)
                    {
                        ToastManager.ToastSuccess(player.Profile.Name + " sings into: " + mic.name);
                    }
                    return true;
                }
            }
            catch (Exception e)
            {
                YargLogger.LogException(e, "Couldn't give the singer a microphone");
            }
            return false;
        }

        /// <summary>Changes a singer's microphone to this one. False when it couldn't be opened (the old one is kept).</summary>
        public static bool Use(YargPlayer player, int id, string name)
        {
            try
            {
                var device = GlobalAudioHandler.CreateInputDevice(id, name);
                if (device == null)
                {
                    return false;
                }

                player.Bindings.RemoveMicrophone();
                player.Bindings.AddMicrophone(device);
                return true;
            }
            catch (Exception e)
            {
                YargLogger.LogException(e, "Couldn't change the microphone");
                return false;
            }
        }

        // The instrument a profile played before it was switched to singing on the screen before a song
        private static readonly Dictionary<Guid, GameMode> _before = new();

        public static void RememberMode(Guid profile, GameMode mode) => _before[profile] = mode;

        public static GameMode ModeBefore(Guid profile) =>
            _before.TryGetValue(profile, out var mode) ? mode : GameMode.FiveFretGuitar;
    }
}
