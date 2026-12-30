# SBRA Speedrun Extras

**Version:** 1.7.0 (mod pack v3.3.0)
**Game:** SchoolBoy Runaway, Windows x64 (Unity 2022.3 + BepInEx 5.4.23)
**Works together with:** Schoolboy Speedrun Tool by ybivaett (`BepInEx/plugins/SchoolBoyMod.dll`)
**Installs as:** `BepInEx/plugins/SBRA.SpeedrunExtras.dll`

Practice-run additions for the mod menu: a view-bobbing switch, six restart methods, a run
recorder, and a flat black and white look for the whole menu.

Nothing here edits the game or the speedrun tool. Everything - the behaviour and the look - is
attached at runtime with Harmony, so both original DLLs stay byte for byte as they shipped, and
deleting this one file undoes all of it.

## How to tell it is installed

The version line at the top right of the mod menu reads **v3.3.0** instead of the tool's own
3.0.3. If it still shows 3.0.3, this plugin is not being loaded (check that
BepInEx/plugins/SBRA.SpeedrunExtras.dll is there and that the game was restarted).

## Design

Turn it all off with `[Menu] restyle tool theme = false` in
BepInEx/config/sbra.speedrun.extras.cfg and the menu looks exactly as the mod ships it; every
other feature keeps working.

Flat black and white: one ink colour (white, dimmed to two greys), near black panels, one pixel
hairlines, square corners everywhere, no gradients and no drop shadow. The plugin does not redraw
the tool's window - it changes the values the tool itself uses: its corner radius is set to zero,
its palette fields are forced to grey scale, its text colours are taken back to grey, and its theme
definitions are greyed so the theme picker is not the one coloured thing left. Layout, padding,
fonts, sizes and hotkey capture are untouched, because they are still the tool's own code.

Everything the plugin draws itself is built from scratch in the same language: a card is a near
black rectangle with a one pixel edge, a button is an inset rectangle that inverts to white when
pressed or selected, the tick box is a flat square with a flat mark inside, and a destructive action
is marked by being the only inverted (bright) button on screen rather than by being red.

## What's new

Mod menu -> **Settings** tab: **Camera** (bobbing), **Restart** (the six restart methods) and
**Mod data** (reset, and a confirmed wipe), drawn inside the settings list in the tool's own scroll
view. The top row has one extra tab, **Recordings**, for the recorder and the saved clips.

Nothing of this plugin is drawn outside those two places - no panel over the game, no label on any
other tab. The Mod data card carries a `status:` and a `hooks:` line: the fastest way to describe
a problem is to read those two lines to me.

### 1. A "disable view bobbing" checkbox in the mod menu

Mod menu -> **Settings** tab -> **Camera** card:

    Camera
    Disable view bobbing                     [X]     <- a 34 px box

Tick the box and the camera stops bobbing; untick it and the bobbing returns. It is a
checkbox rather than a text switch precisely so the row cannot read as the opposite of
what it is doing, and view bobbing is **on** (vanilla behaviour) after a fresh install.

It uses the mod's own card and switch widgets, so it matches the theme, the UI scale and
the Russian / English language of the menu (Russian label: «Покачивание камеры»). Flipping it takes effect immediately, mid-run, and the choice is saved to
`BepInEx/config/sbra.speedrun.extras.cfg`.

What it does: right before the game applies head movement each frame, the bobbing
amplitudes of the player's head component are set to zero - vertical bob, side-to-side
sway and the roll tilt. Everything else about the camera keeps working: looking around,
footstep sway timing, the jump/land spring, and the water/tilt effects. Turning the switch
off restores the bobbing instantly, mid-run: the plugin remembers each head's original
amplitudes the first time it switches them off and puts those exact values back, so no
level reload is needed to get the sway again.

Both head scripts are covered (`FP_Head` and the mirror-world `MetelFP_Head`).

### 2. The restart hotkey is actually instant

Your restart key used to run the game's own restart, which opens the **Loading** screen,
lands on the main menu and then plays the wake-up intro before you can move.

Now, when you press your restart hotkey (or click the game's own restart button), the mod:

1. unpauses audio, sets `Time.timeScale = 1`, restores the cursor and the audio state
   exactly like the game's own restart does;
2. sets the game's own `SessionManager.needSkipMenu = true` and `needWakeUp = false`
   flags - the flags the developers use to start gameplay directly;
3. switches to the level scene **directly**, skipping the Loading screen entirely.

About the pause you still feel the first time: a Unity scene has to be built before it can
be shown, and that work - not the loading screen - was the bulk of the delay. So the mod now
does that work *while you are running*: a couple of seconds after a run starts it loads a
second copy of the level in the background and parks it at 90%, and your restart key just
opens the gate on it. That is why the restart no longer stalls. It costs some extra RAM;
`Preload level in background = false` in the config goes back to loading on key press.

Every restart also logs where the seconds went, so a slow restart can be told apart from a
slow level load:

    [Info] Restart timing: scene activated in 2.11 s, GameManager.Start at 2.19 s,
           StartGame at 2.20 s, playable at 2.72 s after the key (full scene load). ...
    [Info] Level preload ready at 90% after 1.8 s - the next restart only has to activate it.

That pipeline runs inside Unity's own scene loader, below any managed code, so a rewrite of
this plugin in another language cannot make it faster - only skipping the level load can.

`GameManager.Start()` sees `needSkipMenu` and calls `StartGame()` itself one frame later,
so you are back in control as soon as the level is ready. There is no loading bar, no
menu, no "press to start" and no intro cutscene.

Only your restart hotkey takes this path. The game's own UI also calls its restart method -
that is how "leave to the main menu" works - so those buttons keep their original behaviour
and still land on the menu instead of dropping you into a new run.

Same difficulty, same everything else: the restart never touches the difficulty setting,
practice mode, the item preset or the gate code - the speedrun tool re-applies its run
settings to the fresh scene exactly as before.

### Also handled

* If the older standalone `SBRA.ViewBob.dll` (v3.0.3) is still in your plugins folder, it
  is switched off automatically so that the menu switch is the only control, and its old
  `DisableViewBobbing = true` setting is carried over into the new one. You can then
  delete `BepInEx/plugins/SBRA.ViewBob.dll` whenever you like.
* If the switch cannot be attached (for example the speedrun tool is missing or updated
  to something unrecognised), the plugin logs a note and does nothing else - the game and
  the menu keep behaving normally.
* If the instant restart cannot be prepared safely, the plugin falls back to the game's
  original restart instead of half-doing it.

## Options

`BepInEx/config/sbra.speedrun.extras.cfg` (created on the first run; edit while the game
is closed):

    [Camera]
    Disable view bobbing = false      # the checkbox in the menu; false = vanilla camera

    [Restart]
    Instant restart = true            # false = go back to the game's own restart
    Restart scene = Level_A           # scene the instant restart loads.
                                      # "current" = reload whatever scene you are in.
    Preload level in background = true  # keep the level loaded so the restart is instant.
                                      # false = load it when you press the key (short pause,
                                      # less memory).

The game's own restart always returns to `Level_A` (its loading screen hard-codes that),
so `Level_A` is the default here too.

## Install / update

Extract the archive into the game folder and accept the replacement. See INSTALL.txt.
Settings, presets and personal bests in `BepInEx/config/` are never overwritten by this
archive, because it contains none of them.

## Troubleshooting

Open `BepInEx/LogOutput.log` and search for `SBRA Speedrun Extras`:

* `Hooked ... .TryRestart` / `Hooked ... .RestartGame` - instant restart is active.
* `Hooked ... .ModMenu.DrawAppearance` - the switch is in the menu.
* `Hooked ... .FP_Head.LateUpdate` - view bobbing control is active.
* `Level 'Level_A' is preloaded in the background` - instant restarts skip the load.
* `Instant restart: switched to the preloaded 'Level_A'` / `loaded 'Level_A' directly` -
  printed every time you press the key.
* `Instant restart: 'Level_A' became the active scene 0.42 s after the key was pressed.` -
  the actual measured restart time, so you can see what the switch changed.

If the hooks are missing, check that `BepInEx/plugins/SchoolBoyMod.dll` is present and
that the game is up to date; the plugin retries on its own for the first few seconds
while the game is still loading assemblies.

Please attach `BepInEx/LogOutput.log` when reporting a problem.

## Uninstall

Delete `BepInEx/plugins/SBRA.SpeedrunExtras.dll` (and optionally
`BepInEx/config/sbra.speedrun.extras.cfg`). No game or mod file was modified, so there is
nothing else to restore.

## Credits

* Mod menu, practice mode, timer, presets, gate code and the restart hotkey:
  **ybivaett** - "Schoolboy Speedrun Tool" 3.0.0 (unmodified, and it stays unmodified).
* This add-on: built for the SBRA speedrun community. Unofficial fan project, not
  affiliated with the developers or the publisher of SchoolBoy Runaway.
