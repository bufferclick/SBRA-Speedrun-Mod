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

## What I need from you

1. **A or B?** (A is the one that matches "download these runs as .mp4 60fps".)
2. For A: your exact **window title** (`SchoolBoy Runaway`?) and your resolution — `gdigrab`
   grabs a window by title, and a wrong title silently yields an empty file.
3. For A: OK to add ~90 MB `ffmpeg.exe` to the release zip, or do you already have ffmpeg and want
   `Recorder/ffmpeg path` to point at it?
4. Is recording *always* wanted, or should it start with a key (e.g. `F9` toggles "record my runs")?
   Always-on capture is the part most likely to cost frames.

Interim answer while you decide, if you want recordings tonight: OBS's **Replay Buffer** set to
"save last 3" plus a hotkey is the same feature, and it is the only 60 fps capture path that is
already guaranteed to work on your machine.
