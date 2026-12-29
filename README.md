# SBRA-Speedrun-Mod

SchoolBoy Runaway speedrun/practice mod (BepInEx plugin `SchoolBoyMod.dll`,
originally by ybivaett). The full game copy with the mod installed lives in
[`SBRA/`](SBRA/).

## v3.0.1 — instant restart

Pressing the restart hotkey (or the mod's restart) now restarts **instantly**:
the game reloads the level and goes straight into the intro (wake-up)
cutscene — no main menu, no pressing "Continue" again.

How it works: before calling the game's `RestartGame()`, the mod sets
`SessionManager.needWakeUp = true` (the game's own respawn flag). After the
reload, `GameManager.Start` sees the flag and plays the intro cutscene
immediately instead of showing the main menu. Everything else in the mod is
unchanged.

The patch is applied to the compiled 3.0.0 DLL by
[`tools/patch_instant_restart.py`](tools/patch_instant_restart.py)
(reproducible, byte-exact).

## Install

Download the release zip, unzip it into your
`...\steamapps\common\SchoolBoy Runaway` folder and replace files when asked.
Your existing `BepInEx/config` (settings, personal bests, presets) is not
touched by the update. Launch the game and open the mod menu with your
configured key (F1 by default).
