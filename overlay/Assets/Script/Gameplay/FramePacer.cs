// YARG Resurrected - keeps the frame rate steady during a song on phones, most of all with several players.
using System;
using UnityEngine;
using YARG.Core.Logging;
using YARG.Settings;

namespace YARG.Gameplay
{
    /// <summary>
    /// A rhythm game looks smoother at a steady 60 frames a second than at a rate jumping between
    /// 70 and 120. Phones with 90 or 120 Hz screens run the game at the screen's rate (see the FPS
    /// cap setting), which one highway holds easily; two to four highways, singers' pitch
    /// tracking and a warm phone often can't, and every missed frame is a visible hitch.
    ///
    /// During a song this watches how long frames take. When too many take longer than the rate
    /// asks for, the rate steps down to the next even share of the screen's rate that is still
    /// smooth (120 to 60; a 90 Hz screen has none, 45 being too few), and stays there for the
    /// rest of the song: a steady rate, never one that goes up and down. Three or more players on a fast screen start at half
    /// the screen's rate straight away. The setting's own rate comes back when the song ends.
    /// </summary>
    public sealed class FramePacer : MonoBehaviour
    {
        /// <summary>Never step down below this many frames a second.</summary>
        public const int LOWEST_RATE = 55;

        /// <summary>A frame this many times longer than the rate asks for is a missed frame.</summary>
        public const float LATE_FACTOR = 1.3f;

        /// <summary>Seconds of frames judged at a time.</summary>
        public const float WINDOW = 3f;

        /// <summary>More than this share of late frames in a window: step down.</summary>
        public const float LATE_SHARE = 0.12f;

        private GameManager _gameManager;
        private int _refresh;
        private int _rate;
        private float _windowStart;
        private int _frames;
        private int _late;
        private float _settleUntil;

        /// <summary>Starts pacing a song (called once its players exist).</summary>
        public static void Begin(GameManager gameManager, int players)
        {
            try
            {
                if (gameManager == null || !Application.isMobilePlatform)
                {
                    return;
                }

                var pacer = gameManager.gameObject.AddComponent<FramePacer>();
                pacer.Setup(gameManager, players);
            }
            catch (Exception e)
            {
                YargLogger.LogException(e, "Couldn't start frame pacing");
            }
        }

        private void Setup(GameManager gameManager, int players)
        {
            _gameManager = gameManager;
            _refresh = Mathf.RoundToInt((float) Screen.currentResolution.refreshRateRatio.value);
            _rate = Application.targetFrameRate;
            if (_refresh <= 0 || _rate <= 0)
            {
                // Uncapped, or the screen doesn't say: nothing to pace against
                enabled = false;
                return;
            }

            if (players >= 3 && StepDown(_rate) > 0)
            {
                SetRate(StepDown(_rate), players + " players");
            }

            Restart(Time.unscaledTime + 2f);
        }

        /// <summary>The next rate below <paramref name="rate"/> that divides the screen's evenly, or 0 for none.</summary>
        public static int NextRate(int refresh, int rate)
        {
            for (int divisor = 1; divisor <= 4; divisor++)
            {
                int candidate = refresh / divisor;
                if (candidate < rate && candidate >= LOWEST_RATE && refresh % divisor == 0)
                {
                    return candidate;
                }
            }
            return 0;
        }

        private int StepDown(int rate) => NextRate(_refresh, rate);

        private void Restart(float settleUntil)
        {
            _settleUntil = settleUntil;
            _windowStart = Time.unscaledTime;
            _frames = 0;
            _late = 0;
        }

        private void Update()
        {
            float now = Time.unscaledTime;
            if (_gameManager == null || _gameManager.Paused || now < _settleUntil)
            {
                // (Loading, a pause, or just after a change: not representative frames)
                if (now >= _settleUntil) Restart(now);
                return;
            }

            _frames++;
            if (Time.unscaledDeltaTime > LATE_FACTOR / _rate)
            {
                _late++;
            }

            if (now - _windowStart < WINDOW)
            {
                return;
            }

            if (_frames > 0 && (float) _late / _frames > LATE_SHARE)
            {
                int lower = StepDown(_rate);
                if (lower > 0)
                {
                    SetRate(lower, string.Format("{0} of {1} frames late at {2} fps", _late, _frames, _rate));
                }
                else
                {
                    // As low as it goes: stop judging
                    enabled = false;
                    return;
                }
            }

            Restart(now + 1f);
        }

        private void SetRate(int rate, string why)
        {
            YargLogger.LogFormatInfo("Frame pacing: {0} fps for a steady picture ({1})", rate, why);
            _rate = rate;
            Application.targetFrameRate = rate;
        }

        private void OnDestroy()
        {
            try
            {
                // The FPS cap setting's own rate again (it matches the screen on phones)
                SettingsManager.Settings?.FpsCap.ForceInvokeCallback();
            }
            catch (Exception)
            {
                // Leaving the song must never fail over this
            }
        }
    }
}
