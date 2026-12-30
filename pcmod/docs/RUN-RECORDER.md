# Run recorder — design and the one thing that decides it

Asked for: every run recorded automatically, a new run drops the oldest, the mod menu keeps a
**Recover** tab with the last 3 runs, and each one downloadable as **.mp4 at 60 fps**.

The storage/retention/menu half is straightforward. The **encoding** half is not something a
BepInEx plugin can do by itself, and that single constraint picks the design.

## Why the plugin cannot produce the mp4 on its own

* Unity has no video *encoder*. `UnityEngine.Video.VideoPlayer` only plays video back.
* The only in-engine way to get pixels to disk is `Texture2D.ReadPixels` / `AsyncGPUReadback`
  into `Texture2D` → PNG. At 1920×1080 that is ~8 MB of raw RGBA per frame, ~500 MB/s at 60 fps,
  and PNG encoding alone would drop the game to well under 10 fps. There is no path from there to
  H.264 in managed code.
* So the encoder has to be a separate process. That is what every capture tool does (OBS,
  ShadowPlay, RTSS) — none of them is a game mod.

## Option A — the plugin drives `ffmpeg.exe` (real .mp4, closest to what you asked for)

The mod menu's run-start detection launches a capture process and stops it when a new run starts,
the run ends, or the game quits.

```
ffmpeg -f gdigrab -framerate 60 -i title="SchoolBoy Runaway" \
       -c:v libx264 -preset veryfast -crf 20 -pix_fmt yuv420p -movflags +faststart \
       runs/2026-12-30_20-41-07_1-12-345.mp4
```

* **Menu**: new **Recover** tab — for each of the last 3 runs: date, final split, file size,
  and buttons `Open folder`, `Keep` (protects it from the 3-run rotation), `Delete`.
* **Retention**: after each stop, keep the 3 newest unprotected files in `BepInEx/SBRA/Runs/`.
* **Zip**: `ffmpeg.exe` (static build, ~90 MB) ships in the overlay archive under
  `BepInEx/tools/ffmpeg.exe`, with `Recorder/ffmpeg path` to point at your own instead.
* **Costs**: ~5-10% CPU while capturing, a folder that grows (bounded by the 3-run rule), and
  `gdigrab` frames can dip below 60 on a busy GPU. 60 fps is requested and written as 60 fps CFR.
* **Failure modes I cannot test from here**: window-title matching (needs the exact title, so
  `Recorder/window title` is configurable and the plugin logs the titles it can see), and the
  process not exiting cleanly when the game is Alt+F4'd (handled with a kill on shutdown plus a
  `-t` hard cap).

## Option B — ghost recorder (instant, tiny, but no video)

Record at 60 Hz into a few hundred KB per run: every key/mouse event with timestamps, player
position/rotation, timer state, difficulty, preset, gate code, splits. Same Recover tab, same
3-run rotation, plus split comparison between runs. Truly free at runtime, nothing to download.
No .mp4 — the route can be replayed/analysed, not watched.

## What shipped (v3.2.0)

Option A, in a **Runs / recover** card that now sits under the Controls card in the mod menu.
(v3.3.0 moved this off the settings list and onto its own **Recordings** tab in the top row, at the
player's request; everything below is otherwise as shipped.)

* One button turns recording on/off (`[Recorder] Enabled`, default **off**, so the mod never
  spawns a process the player did not ask for).
* `RunRecorder.StartNewRun` is called from the `GameManager.StartGame` postfix; `StopCurrent`
  from the restart path, from the level-change handler and from `Application.quitting`.
* Clip names `run-yyyyMMdd-HHmmss_3m42s.mp4`; the newest 3 survive, a `.keep` marker file
  protects one, and the card lists the last 5 with `keep` / `delete` / `Open runs folder`.
* ffmpeg is resolved from `BepInEx/tools/ffmpeg.exe` (also tried against the game root and the
  plugin directory); the card prints the resolved path or `NOT FOUND - <setting>` so a missing
  binary is visible instead of silent.
* ffmpeg ships as its **own release asset** (`SBRA-ffmpeg-win64.zip`, 68 MB, unpacking to
  `BepInEx/tools/ffmpeg.exe`) which keeps the plugin zip at ~28 KB and the install flow
  unchanged: extract, copy all contents, paste, replace.
* A wrong capture title produces a 0-byte file rather than an error, so the title is a setting
  (`[Recorder] window title`, default `SchoolBoy Runaway`).

Memory frugality, per flag, and why it costs no quality: `-tune zerolatency` with
`rc-lookahead=0` (x264 holds ~1 frame instead of queueing seconds of frames), `ref=2` (smaller
reference and motion-vector pools), `mbtree=0` (no strength map for a whole GOP), no `-vf scale`
(the capture is already the window size, so there is no resampling buffer), `-max_muxing_queue_size
512` (bounded packet queue), `gdigrab -i title=` instead of `:desktop` (only the window rectangle
is staged), no audio track unless a dshow device is named, and a 25-minute `-t` cap per clip so a
forgotten recording cannot fill the disk. Quality is set by `-crf 19` (`[Recorder] quality crf`),
which is visually lossless for gameplay and is untouched by every one of those choices.
