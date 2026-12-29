# SBRA-Speedrun-Mod

SchoolBoy Runaway speedrun/practice mod (BepInEx plugin `SchoolBoyMod.dll`,
originally by ybivaett). The full game copy with the mod installed lives in
[`SBRA/`](SBRA/).

## v3.0.2 — instant restart

Pressing the restart hotkey (T by default) now restarts **instantly**: the
level (`Level_A`) loads right away — no Loading scene, no long loading bar,
no main menu — and the game goes straight into the **normal default intro
cutscene**, exactly like starting the game normally (the one you can skip by
pressing twice at the bottom of the screen).

How it works: the restart resets `Time.timeScale` to 1, leaves a marker on
the game's `SessionManager`, and loads `Level_A` synchronously via
`SceneManager.LoadScene`. As soon as the fresh scene's `GameManager` is
found, the mod triggers `PressToStart` — the same call the menu "Continue"
button makes — and clears the marker. Everything else in the mod is
unchanged.

> Note: v3.0.1 instead routed restarts through the Loading scene into the
> dream wake-up animation. That was replaced in v3.0.2 because of the long
> loading bar and the wake-up cutscene.

The patch is applied to the compiled 3.0.0 DLL by
[`tools/patch_instant_restart.py`](tools/patch_instant_restart.py)
(reproducible, byte-exact).

## Install

Download the release zip, unzip it into your
`C:\Program Files (x86)\steam\steamapps\common\SchoolBoy Runaway` folder and
choose "replace all" when asked. Your existing `BepInEx/config` (settings,
personal bests, presets) is not touched by the update. Launch the game and
open the mod menu with your configured key (F1 by default).
