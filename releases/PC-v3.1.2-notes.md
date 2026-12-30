**v3.1.2 — the restart is now measured, because the mod is not what is slow**

Download `SBRA-Speedrun-Mod-v3.1.2.zip` → extract → copy all contents → paste into the game
folder → replace.

### Why this release does not "rewrite it in Rust"

The wait is not inside the plugin. The plugin's own work on a restart is a handful of field
writes and one `LoadScene` call — microseconds. Everything after that key press is Unity's
own scene pipeline: unloading `Level_A`, deserialising it, instantiating thousands of objects
and running their `Awake`/`OnEnable`. That happens in the compiled C++ engine, below the
managed layer, and no plugin language can shorten it — C#, C++, Rust or an IL patch all wait
for exactly the same scene load.

What *can* be fast is skipping the load entirely, and the only two ways to do that are the two
this mod uses or tries:

1. **Preload** (v3.1.1, `Preload level in background = true`): the level is loaded while you
   run, so the restart only activates it. This works only if Unity actually finishes a
   background load of the scene you are standing in — which is what this release now reports.
2. **Never reload** — reset the player, the timer and the AI in place. That is truly instant,
   but it does not respawn taken items, opened doors or collected evidence, so a "restart"
   this way is a practice reset rather than a valid run. I will build it if the numbers show
   the load itself is the wall.

### What is new

Every restart now prints one line that splits the wait into phases, e.g.

```
Restart timing: scene activated in 2.11 s, GameManager.Start at 2.19 s, StartGame at 2.20 s,
playable at 2.72 s after the key (full scene load). Reason no preloaded copy was used: ...
```

plus one line telling you whether the background preload actually reached 90%:

```
Level preload ready at 90% after 1.8 s - the next restart only has to activate it.
```

or, if Unity refuses to build a second copy of the live scene:

```
Level preload stalled at 42% after 15.0 s. ...
```

**Please press `T` once, quit, and paste those two lines from `BepInEx/LogOutput.log`.** They
tell us exactly which of the three cases you are in, and each has a different fix:

| The log says | What it means | What I can do |
| --- | --- | --- |
| `switched to the preloaded scene`, still slow | activation is the expensive part | an in-place reset (instant, practice-only) |
| `stalled at X%` / `none staged` | Unity won't pre-load the live scene | drop the preload, add the in-place reset |
| `scene activated in 0.3 s` but `playable at 3 s` | the game's own start sequence is the wait | skip those delays on instant restarts |

### Also in this build

* `View bobbing` row wording, `Disabled` when the bobbing is off (v3.1.1).
* Only the restart hotkey takes the instant path — the pause menu's *leave to main menu*
  still goes to the menu (v3.1.1).
* Nothing is patched: one added DLL, no game file and no byte of `SchoolBoyMod.dll` changes.
