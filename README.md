# SBRA-Speedrun-Mod

Speedrun tooling for **SchoolBoy Runaway** (SBRA) — PC (BepInEx) and Android.

## PC — Schoolboy Speedrun Tool extras

Latest release: **[v3.3.0 — Recordings tab, no stutter](https://github.com/bufferclick/SBRA-Speedrun-Mod/releases/tag/v3.3.0-recordings-tab-no-stutter)**
([direct download](https://github.com/bufferclick/SBRA-Speedrun-Mod/releases/download/v3.3.0-recordings-tab-no-stutter/SBRA-Speedrun-Mod-v3.3.0.zip))

### Install

1. Download `SBRA-Speedrun-Mod-v3.3.0.zip` from the release.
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
| `mobilemod/` | Android overlay (Java views + `native/mod.cpp` IL2CPP bridge) and the APK pipeline |
| `SBRAmobile/` | the game APKs the mobile build starts from (base APK in git, splits in LFS) |
| `.github/workflows/build-sbramobile-mod.yml` | builds the mobile APK **and** verifies the menu on an emulator |
| `releases/` | release notes |

Rebuild: push a change under `pcmod/**` (or run *Build and publish PC mod (SpeedrunExtras)*
from the Actions tab) — CI compiles the DLL and republishes the release asset.

## Android — the same menu on mobile

Latest release: **[SBRA Mobile Mod v6](https://github.com/bufferclick/SBRA-Speedrun-Mod/releases/tag/sbramobile-mod-v7)**

* The mod entry is a **black circle with a white outline reading `SRC`**. Drag it anywhere; the
  position is remembered. With the game state readable it appears **only in the main menu and the
  pause menu** — never during gameplay, and the panel closes itself if a run starts. If a device
  cannot report its scene state, the circle stays visible instead of the mod becoming unreachable
  (toggle in Controls).
* Tapping it opens the **PC menu scaled down**: black panel, white hairline, title + version
  header, tab strip **Run · Controls · Presets · Practice · Settings**, cards, square checkboxes,
  the same preset JSON format as PC, and second-tap confirmation on destructive actions.
* Instant restart, practice auto-restart, view-bobbing off, 240 fps unlock, ads off.
* Install `SBRA-Speedrun-Mod-Mobile-v7.apk` (bundle id `com.sbramobile.schoolboy.runaway`, so it
  sits next to the stock game). `sbra-ui-preview.apk` is the same menu with no game attached.
* Rebuild + proof: push a change under `mobilemod/**` — CI builds both APKs, boots an emulator,
  taps the overlay using the coordinates it logs to logcat, and attaches screenshots plus a
  screen recording (`menu-tour.mp4`) to the release and to `emutest/`.
