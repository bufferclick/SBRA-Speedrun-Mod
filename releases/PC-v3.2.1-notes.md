**v3.2.1 — your version number is now in the header, and the cards are visible again**

v3.2.0 shipped a menu that showed nothing. That is my bug, and it is fixed here — plus the
version line in the header now says **v3.2.1** instead of the tool's own `3.0.3`, so you can tell
in one glance whether the plugin is actually running.

Same install as always: extract, select **all** contents, paste into the game folder, replace.

---

## Why v3.2.0 showed nothing

Two of my own mistakes, both found by disassembling the tool instead of guessing:

1. **The card position relied on a hook that cannot exist.** I moved the cards to fire when the
   Controls card closes, by patching the tool's `EndCard`. Its whole body is
   `GUILayout.EndVertical(); ret` — **6 bytes**. Harmony needs room to write a jump, so patching it
   fails. That path silently never ran.
2. **The fallback behind it was gated on the flag that same path sets.** So instead of drawing the
   cards somewhere else, nothing drew at all. Worse, closing a card was done by calling the tool's
   `EndCard` on a *null* target — it is an instance method, so that call threw, which left a layout
   group open on every frame. Four leaked groups per frame is exactly the condition that makes
   IMGUI give up on the window: not one missing row, but nothing rendering.

Fixed by:

* Positioning the cards on the tool's `BeginCard` instead — the second card of the settings pass
  opens directly under **Controls**, which is the position you asked for, and that method is
  patchable.
* Three independent draw positions (under Controls → bottom of Settings → before Appearance), so
  one broken hook can no longer mean "invisible".
* A once-per-frame latch keyed to Unity's frame counter rather than to one particular hook.
* Every card now closes its layout group in a `finally`, and `EndCard` is invoked on the real menu
  instance, so the groups balance.
* A last-resort **side panel**: if none of the menu's drawing can be reached, the same four cards
  are drawn in a panel at the left of the screen while the menu is open. Ugly, but never empty.
* Every hook result is now reported **in the menu** (Mod data card) instead of only in a log file
  nobody reads.

## The version line

The header is drawn as `Loc.F("Version", "3.0.3")`, so a prefix on that one key replaces the
argument: `Version v3.2.1`. Nothing else in the tool's text is touched. If the header ever shows
`v3.2.1 [cards!]`, the plugin is loaded but the cards could not be placed — which is the one thing
I need to know, and now you can see it without opening a log.

## Everything else from v3.2.0 is unchanged

* **Restart card** — `AUTO PRELOAD ASYNC SYNC GAME SOFT`, each press logging its measured
  breakdown (`Restart timing: scene activated in … (method)`), so the fastest method for your
  machine is chosen by numbers rather than by feel. `SOFT` never loads the level at all (instant,
  but items/doors/evidence are not respawned).
* **Runs / recover card** — ffmpeg window capture at 60 fps, started when a run begins and closed
  properly on restart / leaving the level / quitting; `run-<date>_<length>.mp4` in
  `BepInEx/SBRA/Runs`, newest 3 kept, `keep` protects one. Memory stays low (`zerolatency`,
  `rc-lookahead=0`, `ref=2`, `mbtree=0`, no scaling filter, bounded muxing queue, window-only grab,
  silent unless you name an audio device) without touching `-crf 19`. Needs the
  `SBRA-ffmpeg-win64.zip` asset extracted over the game folder once.
* **Mod data card** — reset the plugin's settings, and a two-step confirmed wipe that *moves* the
  speedrun tool's configs/presets/records to `BepInEx/SBRA/config-backup-<date>/` before removing
  them, so a fresh install still has an undo.
* The bobbing box is a 34 px square with a bright border and a drawn tick — not the tiny IMGUI
  toggle. Click the label or the box.

## When you have it running

The **Mod data** card ends with two lines. Read me those (or send a screenshot of the Settings tab):

```
status: cards ok: under Controls | controls card seen | menu open
hooks: Draw:ok, DrawWindow:ok, BeginCard:ok, DrawKeyRow:ok, F:ok, ...
```

and the six `Restart timing:` lines from `BepInEx/LogOutput.log` — one per restart method.
