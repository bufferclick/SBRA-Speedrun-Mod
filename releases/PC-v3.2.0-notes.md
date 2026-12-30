**v3.2.0 — pick your restart method, record your runs, wipe and start fresh**

Two files in this release, both drop-in over the game folder (extract → copy all contents →
paste → replace):

* `SBRA-Speedrun-Mod-v3.2.0.zip` — the mod itself (~20 KB). Always download this one.
* `SBRA-ffmpeg-win64.zip` — only needed for the run recorder, and only once (~90 MB).

---

## 1. A Restart card with every method, so you can test them all

Settings tab → new **Restart** card:

```
Restart
Restart method (test them, then read the log)
[ AUTO ] [ PRELOAD ] [ ASYNC ]
[ SYNC ] [ GAME   ] [ SOFT  ]
```

Press the restart key once per button, and each attempt logs its measured breakdown. One line
per restart, in `BepInEx/LogOutput.log`:

```
Restart timing: scene activated in 2.11 s, GameManager.Start at 2.19 s, StartGame at 2.20 s, playable at 2.72 s after the key (preloaded scene)
```

| method | what it does | expected |
| --- | --- | --- |
| `auto` | staged copy if one is ready, otherwise a plain load | best default |
| `preload` | only the copy that was loaded in the background; logs why if none is ready | fastest real restart if Unity cooperates |
| `async` | `LoadSceneAsync` on key press — loading is spread over frames instead of one block | same total time, less of a hard freeze |
| `sync` | `SceneManager.LoadScene` — what earlier builds did | baseline |
| `game` | the game's own restart (its loading bar) | for comparison, should be the slowest |
| `soft` | **no level load at all**: player back to where the run started, timer reset, control handed back | instant, but items, doors and evidence are NOT respawned — a practice reset |

`soft` is the "is it even possible" answer: if it feels right for route practice, it is the only
option that is genuinely free, because it never touches the scene. Everything except `soft` and
`game` is a full, valid level reload.

Send me the six lines and the restart problem becomes a numbers game instead of a guess.

## 2. Run recorder (Option A) — Recover card

Settings tab → **Runs / recover** card:

* `OFF - record every run` button turns capture on (it stays off until you tick it, so the mod
  never spawns a process behind your back).
* When a run starts (`GameManager.StartGame`), the plugin launches `ffmpeg.exe` capturing the
  game window at 60 fps; when you restart, leave the level or quit, it closes the file properly
  (sends `q` over stdin, so the mp4 index is written — killing it would corrupt the clip).
* Files land in `BepInEx/SBRA/Runs/` named `run-<date>_<length>.mp4`. Only the **3 newest**
  survive; `keep` on a clip protects it from the rotation, `delete` removes it, `Open runs folder`
  shows them all.
* The card prints the resolved ffmpeg path so you can see immediately if it is missing.

**Stripped for memory, without touching quality.** The encoder settings are
`-preset veryfast -tune zerolatency -crf 19 -profile:v high -pix_fmt yuv420p` plus
`-x264-params rc-lookahead=0:ref=2:mbtree=0`, `-max_muxing_queue_size 512`, no scaling filter and
no audio unless you configure a device. `zerolatency` + `rc-lookahead=0` is the big one: x264
keeps ~1 frame in flight instead of queueing 2–3 seconds of frames, and `ref=2` shrinks the
reference pools — quality is decided by `-crf`, and 19 is visually lossless for game footage, so
the memory savings cost nothing you can see. `gdigrab -i title=...` captures only the window
rectangle rather than the desktop, which removes a whole-screen staging buffer. A 25-minute hard
cap per clip stops a forgotten recording from filling the disk.

Settings live in `[Recorder]` in `BepInEx/config/sbra.speedrun.extras.cfg`: `ffmpeg path`
(default `BepInEx/tools/ffmpeg.exe`), `window title` (default `SchoolBoy Runaway` — a wrong title
yields an empty file, which is the one thing to check if the clips are 0 bytes), `fps`,
`quality crf`, `audio device` (empty = silent), `keep runs`, `max minutes per run`.

## 3. Mod data card: reset, and a confirmed wipe

* **Reset plugin settings** — deletes this plugin's own config, back to defaults immediately.
* **Wipe all speedrun mod data...** — two-step confirmation (`YES, wipe it` / `cancel`, and the
  offer expires after 12 s). It moves the speedrun tool's configs, presets and records
  (`schoolboy.practice.speedrun.tools.cfg`, the `SchoolBoyPracticeSpeedrunTools` /
  `SchoolBoySpeedrunTool` folders, plus this plugin's config) into
  `BepInEx/SBRA/config-backup-<date>/` and then removes them, so the next start is a clean
  install. Nothing is destroyed outright — that folder is your undo.

## 4. About your bobbing still being off

Not hardcoded to your machine, but your config file *was*: v3.1.0 wrote
`Disable view bobbing = true` when you ticked it, and a later default change does not rewrite a
value that is already in the file. So either untick the checkbox, or use **Reset plugin settings**
above. And if the box is unticked but the camera is still dead-still *in the current level*, press
`T` once — an earlier build zeroed the bob amplitudes without remembering the originals, and only
a fresh level instance gets them back. The plugin warns about this in the log now.

## 5. UI

The checkbox was 26 px and drawn by the default IMGUI skin, which is why you could barely see it.
It is now a 34 px box: dark fill, bright border, and a white tick drawn as filled rectangles so it
does not depend on any font. Clicking the label or the box both toggle it. The whole group of cards
moved from the bottom of Settings to directly under **Controls** — the Controls card is recognised
by the key rows inside it, so this holds even if the mod's card order changes.
