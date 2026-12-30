# SBRA-Speedrun-Mod

Speedrun tooling for **SchoolBoy Runaway** (SBRA) — PC (BepInEx) and Android.

## PC — Schoolboy Speedrun Tool extras

Latest release: **[v3.2.0 — selectable restart methods, run recorder, config wipe](https://github.com/bufferclick/SBRA-Speedrun-Mod/releases/tag/v3.2.0-restart-methods-run-recorder)**
([direct download](https://github.com/bufferclick/SBRA-Speedrun-Mod/releases/download/v3.2.0-restart-methods-run-recorder/SBRA-Speedrun-Mod-v3.2.0.zip))

### Install

1. Download `SBRA-Speedrun-Mod-v3.2.0.zip` from the release.
2. Extract it anywhere.
3. Copy **all** contents of the extracted folder.
4. Paste them into your `SchoolBoy Runaway` folder (the one with `SchoolBoy Runaway.exe`), choose **replace**.
5. Start the game. Menu is `F2`, restart is `T` (your own binds are kept).

The archive's root mirrors the game folder, so "replace all" is the whole install — no config
editing, no per-file steps. Only `BepInEx/plugins/SBRA.SpeedrunExtras.dll` is added; game files,
your configs, presets and records are untouched.

### What it does

* **Disable view bobbing checkbox** in the mod menu: **Settings** tab → **Camera** card, drawn right
  under the tool's Controls card. Off by default = vanilla camera.
* **Restart methods** (`Restart` card): `auto`, `preload`, `async`, `sync`, `game`, `soft` — so the
  fastest one for a given machine can be found by testing, each one logging its measured time.
* **Run recorder** (`Runs / recover` card): ffmpeg window capture at 60 fps started on run begin and
  closed on restart/leave/quit, 3 newest clips kept in `BepInEx/SBRA/Runs/`, `keep` to protect one.
  It zeroes `HeadBob.BobHeight` / `BobSideMovement` / `BobSwayAngle` before the camera head applies
  them, so the view stops bobbing while walking/running (look controls, jump-land spring and the
  mirror-world camera all still behave normally). Applies instantly, mid-run, and is remembered.
* **Instant restart** — your restart hotkey reloads the level directly: no loading bar, no main
  menu, no wake-up intro, same difficulty / practice mode / preset / gate code. Works with any
  installed version of the speedrun tool (3.0.0+).

### Layout

| Path | |
| --- | --- |
| `pcmod/src/SpeedrunExtras.cs` | the plugin (Harmony only — no IL patching) |
| `pcmod/SBRA.SpeedrunExtras.csproj` | netstandard2.1 build (see the comment about CS0012 / CS1705 before changing it) |
| `pcmod/refs/` | reference assemblies taken from the game's own folder, compile-time only |
| `pcmod/package/` | `README.txt` + `INSTALL.txt` shipped inside the zip |
| `pcmod/dist/` | built DLL, committed by CI |
| `.github/workflows/build-pc-extras.yml` | builds, verifies, packages the overlay zip and publishes the release |
| `releases/` | release notes |

Rebuild: push a change under `pcmod/**` (or run *Build and publish PC mod (SpeedrunExtras)*
from the Actions tab) — CI compiles the DLL and republishes the release asset.
