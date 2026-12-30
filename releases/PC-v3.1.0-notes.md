**v3.1.0 — view-bobbing switch in the mod menu + genuinely instant restart**

Download `SBRA-Speedrun-Mod-v3.1.0.zip`, extract it, copy **all** contents, paste into your
`SchoolBoy Runaway` folder, choose **replace**. That's it.

## 1. `Disable view bobbing` is now a switch in the mod menu

Mod menu → **Settings** tab → new **Camera** card → **Disable view bobbing** switch.

* Drawn with the speedrun tool's own card + toggle widgets, so it follows your theme,
  UI scale and the EN/RU language of the menu.
* Takes effect immediately, mid-run, and is remembered in `BepInEx/config/sbra.speedrun.extras.cfg`.
* It zeroes the head-bob amplitudes (up/down bob, side sway, roll tilt) right before the
  game applies them, for both `FP_Head` and the mirror-world `MetelFP_Head`. Looking around,
  the jump/land spring and every other camera effect stay untouched.
* Switching it back **off** also works mid-run: the plugin remembers each head's original
  amplitudes when it switches them off and puts those exact values back, so you do not have
  to reload the level to get the bobbing again.

No more separate `SBRA.ViewBob.dll`, config file or `B` hotkey. If that old plugin is still
in your plugins folder this release switches it off automatically and carries over its setting.

## 2. Your restart hotkey now restarts instantly

Press your restart bind (yours is `T`) during a run: the level reloads **directly** — no
loading bar, no main menu, no wake-up intro, no "press to start". Same difficulty, same
practice mode, same item preset, same gate code: the restart only re-enters the level.

Under the hood it reproduces the game's own `GameManager.RestartGame` bookkeeping
(timeScale, audio listener, cursor, mixer state) and then uses the game's own
`SessionManager.needSkipMenu` / `needWakeUp` flags before loading `Level_A`, so
`GameManager.Start()` starts the attempt for you. It works for the mod's hotkey **and**
for the game's own restart button, whichever version of the speedrun tool you have
installed — including the previously released v3.0.3 build.

## Nothing is patched, nothing is overwritten

This release ships **one** plugin file, `BepInEx/plugins/SBRA.SpeedrunExtras.dll`.
The game files and the mod author's `SchoolBoyMod.dll` are left byte-for-byte untouched —
the changes are attached at runtime with Harmony. Your config, presets and personal bests
are kept (the archive contains no config files). Uninstall = delete that one DLL.

**Install:** extract → copy all contents → paste into the game folder → replace all → play.
Requires the Windows build with BepInEx 5 and Schoolboy Speedrun Tool (3.0.0 or newer).
