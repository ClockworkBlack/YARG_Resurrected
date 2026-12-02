# YARG Converter

Companion Android app for YARG Resurrected. Pick an **MP3, WAV or FLAC** and it writes a
ready-to-play song folder into `Internal storage/YARG/songs/Converted/<Artist - Title>/`:

| File | What it is |
|---|---|
| `notes.mid` | Tempo map, 5-fret guitar and bass on Easy / Medium / Hard / Expert, Star Power, practice sections, and, when lyrics were added, a singable vocals part (plus one harmony part per singer when the lyrics name two or three singers) |
| `vocalists.txt` | Who sings which line, when the lyrics name several singers. The game's **Song Setup > Sing as** reads it |
| `song.ini` | Title, artist, album, year, genre, length, preview point, difficulty rating |
| `song.mp3` / `.wav` / `.ogg` / `.opus` | The audio. MP3, WAV, OGG and OPUS are copied as they are; FLAC and anything else is saved as WAV |
| `album.jpg` / `.png` | Cover art, when the audio file has one embedded |
| `lyrics.lrc` | The timed lyrics that were used (handy if you convert again) |

Everything runs on the phone. The only things that go online are the optional lyrics lookup and
the one-time download of the instrument-separation model.

## Using it

1. Install the APK from this repo's **Releases** (`YARG Converter build N`).
2. **Choose audio file** (or use *Share* / *Open with* from a file manager). Title and artist are filled in from the file's tags; fix them if needed.
3. Lyrics, any of:
   - **Find online** searches [LRCLIB](https://lrclib.net) for time-synced lyrics by title and artist.
   - **Open .lrc** loads a lyrics file you already have.
   - **Paste** lyrics into the box. If they have no `[mm:ss.xx]` times, press **Tap to sync**: the song plays and you tap once as each line starts.

   To let players choose which singer to sing as, say who sings each part: put a header line
   such as `[Verse 1: Beyoncé]`, `[Chorus: Kelly & Michelle]` or `[Chorus]` (everyone) above it,
   or start lines with `Name:`. Headers survive Tap to sync. Lines credited to the band itself
   (the artist name) count as everyone's.
4. **Split into instruments** (optional, recommended). Press *Download the separation model*
   once (136 MB, Wi-Fi recommended; it resumes if interrupted). With the box ticked, the app
   first separates the song into guitar, bass, drums, vocals, piano and "other", makes the
   guitar chart from the guitar alone, and adds a bass chart. Expect it to take a few minutes per
   song (not yet timed on a phone), so keep the screen open.
5. **Convert and add to YARG**. The first time, Android asks for "All files access" so the app can write into the YARG folder.
6. Add the song to the game (next section).

## Adding a converted song to YARG

The converter already puts the song where YARG looks for songs, so there is nothing to copy or
unzip. YARG just has to scan for it once.

**Once per install of YARG Resurrected**

1. Open YARG and allow **All files access** when Android asks (or later: Android **Settings >
   Apps > YARG > Permissions > Files and media > Allow management of all files**). Without it the
   game can't see `Internal storage/YARG/songs`, where the converter writes.
2. Check the folder is in the game's list: **Settings > Songs**. `/storage/emulated/0/YARG/songs`
   should be listed under song folders (YARG Resurrected adds it by itself). If it isn't, press
   **Add Folder** and pick `Internal storage > YARG > songs`. Don't add the `Converted` folder on
   its own: subfolders are scanned anyway, and adding it twice shows every song twice.

**After every conversion**

1. Wait for the converter's **Done** message. It shows where the song was saved:
   `Internal storage/YARG/songs/Converted/<Artist - Title>/`.
2. Open YARG (if it was already open, it won't notice the new song by itself).
3. Scan, either way:
   - **Settings > Songs > Scan Songs**, or
   - in the music library (**Quickplay**), open **More Options** (orange button / LB on a
     gamepad) and choose **Scan Songs**.
4. Find the song: in the music library press **Search** and type the title, or sort by
   **Charter** and look under **YARG Converter (auto)**, where all converted songs are grouped.
5. Pick a profile and difficulty and play. Guitar and bass charts are in the song on
   Easy / Medium / Hard / Expert; vocals only if lyrics were added. For a song with several
   named singers, tap **SONG SETUP** on the difficulty screen and press **Sing as** to sing one
   singer's lines (see the main README).

**Doing it from a computer, or moving songs to another phone**

Copy the whole song folder (the one with `notes.mid`, `song.ini` and the audio in it) into
`Internal storage/YARG/songs/` on the phone, keeping the folder together, then scan as above.
A folder with only some of the files won't show up.

**If the song doesn't show up**

- Scan again after the converter says **Done**; a scan that ran before then won't have it.
- Check the folder in a file manager: it must contain `notes.mid`, `song.ini` and a `song.*`
  audio file. If it is empty, the conversion was cancelled: convert again.
- If a scan ends with a **"Some Songs Could Not Be Scanned"** message, it lists the songs it
  couldn't read and why.
- If YARG lost All files access (Android can take it away after an update or reinstall), give it
  back as in step 1 above and scan again.
- Converting the same song again replaces the old folder; scan again to see the new chart.

## How the charts are made

With **Split into instruments** on, a neural network (HT-Demucs) first separates the recording
into six instruments. Tempo and beats are still taken from the full mix, where the drums are;
the guitar chart is made from the separated guitar (or, in a song with little guitar, from
guitar, keys and other pitched instruments together), and the bass chart from the separated
bass. Without it, everything below is done on the full mix and there is no bass chart.

The app listens about 86 times a second and works in five steps.

1. **Beats and measures.** It finds the overall tempo, then follows the local tempo every two
   seconds so songs that speed up or slow down stay locked. Each beat is nudged onto the nearest
   note start, bass hits and chord changes say which beat is the "one", and it tells 4/4 from 3/4.
2. **Note starts.** Every moment where new sound arrives is split into *pitched* sound (guitar,
   bass, voice, keys) and *noisy bursts* (drums). Pitched starts count fully; bare drum hits
   count less, so the chart leans towards the instruments rather than the drum kit.
3. **What each note is.** For each pitched start it reads the pitch of the new sound and takes a
   "fingerprint" of it. Starts with the same fingerprint are the same note or chord played
   again.
4. **Frets.** Within each four-measure phrase the distinct sounds are lined up from lowest to
   highest and spread over the frets. The same sound always gets the same fret, higher sounds
   get higher frets, low thick sounds become chords, and drum hits between strums repeat the
   fret before them. Notes that keep ringing become sustains.
5. **Repeats and difficulties.** Measures that repeat in the music (same rhythm, same notes) are
   pooled, so a riff played eight times gets one pattern decided by all eight hearings, and a
   verse that comes round again gets the same chart. Expert is written first; Hard, Medium and
   Easy are thinned-out versions of it (eighths, quarters, half notes, adapting to the song's
   speed) on 5, 4 and 3 frets.

The **How many notes** choice (Fewer / Standard / More) moves the bar for how strong a sound
has to be to become a note.

**Playable on every level.** After the notes are chosen, notes too close together for a level
are thinned out by real time, not by grid position, so a slow song read at double tempo is
not crammed: at least 95 ms apart on Expert (140 ms for the same fret twice), 130 ms on Hard,
200 ms on Medium, 300 ms on Easy. Every note is marked as strummed or as a hammer-on, so the
game never guesses: hammer-ons only on Hard and Expert, only for a single note on a new fret
that comes quickly (within 150-170 ms) after a note without a sustain. Everything else is
strummed. Hi-hats ticking away in sixteenths (trap hats in R&B, say) need to be much stronger
than a pitched sound to become a note, at every grid position.

These are machine-made charts. Made from the full mix, expect them to follow the song's rhythm
and harmony rather than exactly what the guitarist plays; made from the separated guitar they
follow the guitar itself, as far as the separation got it right.

### Vocals and lyrics

The lyrics become a vocals part you can sing, not just words on the screen.

- **With Split into instruments on**, the separated vocals are listened to. The whole lyrics
  file is first moved as one if it was timed early or late (up to 2 s). Each line then starts
  where the voice comes in near its time and ends where the singing of it stops, so a line
  never runs on past its singing or into the next line. Words are split into syllables
  ("ba-by"), and the syllables of a line are lined up with the new sounds the voice makes, all
  at once, so one missed sound does not push the rest of the line out of step. Each note
  takes the sung pitch; a syllable that moves to another note and holds it becomes a slide.
  Lines delivered faster than about 5.5 syllables a second, or with no clear pitch, are rap
  or speech: spoken notes, scored on timing only.
- **Without it**, each line is paced at singing speed (about 0.4 s a syllable, never faster
  than the time to the next line allows), as spoken notes.
- Lines timed after the song ends (lyrics for a longer version) are left out. Word times in
  an enhanced `.lrc` (`<mm:ss.xx>` before words) are used as they are.
- **Singers.** When the lyrics name two or three singers, the song also gets a harmony part
  per singer (their lines plus the lines everyone sings) and a `vocalists.txt`, which the
  game's Song Setup uses to offer **Sing as: <name>**.

### The separation model

- **HT-Demucs 6-stem** (Demucs v4 by Meta AI, MIT licence): drums, bass, other, vocals, guitar, piano.
- The app uses an ONNX conversion published by a third party on Hugging Face
  (`StemSplitio/htdemucs-6s-onnx`, file `htdemucs_6s_fp16weights.onnx`), not a file from Meta
  directly. The download is pinned to one exact revision and verified against a fixed SHA-256,
  so the app only runs the file that the automated build tests.
- It runs on the phone through ONNX Runtime (Microsoft, MIT licence). It needs about 1 GB of
  memory while it runs. If it fails for any reason the app falls back to full-mix charts.
- Only measurements of the separated instruments are kept. The separated audio is not saved.

## How it is checked

`core-test/` builds synthetic "band" recordings (drums, bass, distorted rhythm guitar, lead
with vibrato, verses and choruses that repeat, tempo drift, a waltz, a busy mix with singing)
where every guitar note, beat and downbeat is known, and scores the charts against them.
Typical scores on the 4/4 songs:

| | First version | Now |
|---|---|---|
| Same note gets the same fret | 21-29% | 92-100% |
| Fret moves the way the pitch moves | 52-65% right, 24-31% wrong | 77-84% right, 0-2% wrong |
| Repeated sections get the same chart | 27-68% | 94-100% |
| Chords charted as chords | 20-24% | 98-100% |
| Waltz: measures start on the "one" | 23% (assumed 4/4) | 100% |
| Beat grid, worst error | 9-26 ms | 16-23 ms (about the same) |

"Right" is below 100% mostly because five frets cannot give every pitch its own position;
neighbouring pitches share a fret rather than going the wrong way.

For separation, three things are checked on every build:

1. **The plumbing**, with a stand-in model: cutting a song into overlapping segments and joining
   the results gives back every sample exactly once, aligned with the original.
2. **Charting from perfectly separated instruments** (the test song's true guitar and bass
   tracks): the guitar chart then contains guitar notes only (0% stray notes, against 10-11%
   from the full mix), and the bass chart follows the bass (every bass note charted, frets
   move the right way 93-96% of the time, 0% the wrong way).
3. **The real model** (`model-test/`), downloaded and run through the app's own code on a
   desktop JVM in GitHub Actions:
   - on the synthetic song, drums and bass come out in the right stems (94% and 109% of their
     level) and the six stems add back up to the mix (-22 dB difference). The synthetic
     "guitar" is not recognised as a guitar by the model, so this song cannot grade guitar
     separation;
   - on a real recording ("Sax, Rock, and Roll" by Kevin MacLeod, CC BY-SA 3.0, which the
     composer lists at 128 BPM with kit, bass, electric guitar and horns): tempo found
     128.0 BPM in 4/4; the guitar stem carries 57% of the separated sound, drums 30%, bass 10%;
     the guitar chart is made from the separated guitar; separation took between 0.45 and 0.75
     times the song's length on a 4-core build machine, depending on the run. There are no "right answers" for this song, so this shows
     the whole chain working on real music, not how good the chart feels to play. The resulting
     song folder is attached to each build as the `sample-song` artifact.

**Vocals** (`core-test/VocalTest.java`): a synthetic singer with known syllables, notes, runs
and a rapped line, sung by three named singers, with a lyrics file whose line times are off by
-0.2 to +0.1 s (and, in two runs, 0.45 s late or 0.3 s early all through, one with reverb and
leaked drums and keys as a real separation leaves). Every run: median syllable start error
6-7 ms, 100% within 80 ms, every line ends within 0.2 s of where its singing ends and none
runs on, 100% of sung notes within a semitone, 6 of 6 runs found as slides, the rap line spoken.
Without separated vocals, lines are paced at about 0.47 s a syllable and stop before the next.

**Slow R&B** (`SynthBand.rnb`): half-time drums at 138 and 72 BPM, trap hi-hats in sixteenths
with thirty-second rolls, a gliding 808, electric piano and a soft fingerpicked guitar. 98-100%
of guitar notes charted, on average 1-11 ms from the guitar (no lag), 0-3% of notes from the
drums or 808, no notes closer than each level allows, hammer-ons only where they can be played.

**In the game's own reader** (`tests/VocalsTests`, run in the converter build): a sample song
written by the converter is loaded with YARG.Core: every vocal line, note, slide, spoken note,
harmony part, Expert note and hammer-on is read back exactly as written, and Sing as leaves each
singer exactly their own lines.

## Building

GitHub Actions builds it (`.github/workflows/converter.yml`) on every change under `converter/`.
Pushes to `main` also publish the APK as a release.

The chart engine is plain Java with no Android in it (`app/src/main/java/.../core`) and has its own checks:

```
cd converter/core-test
javac -d out $(find ../app/src/main/java -path '*core*' -name '*.java') *.java
java -cp out CoreTest      # pass/fail checks
java -cp out ChartEval     # score table for every test song
```

The real-model checks need the model file and the ONNX Runtime jar; see the `model` job in
`.github/workflows/converter.yml` for the exact commands.

See [PENDING.md](PENDING.md) for what is planned next.
