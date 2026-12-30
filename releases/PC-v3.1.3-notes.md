**v3.1.3 — "Disable view bobbing" is a checkbox now, and off by default**

Download `SBRA-Speedrun-Mod-v3.1.3.zip` → extract → copy all contents → paste into the game
folder → replace.

### 1. Settings tab, Camera card: a real checkbox

```
Camera
Disable view bobbing                            ☐
```

Tick it → the camera stops bobbing. Untick it → the bobbing comes back. The box shows its own
state, so the row can no longer read as the opposite of what it does (that was the "Enabled"
confusion in v3.1.0 — the tool's switch widget prints the word for the *value*, which reads badly
next to a "Disable…" label). Russian label: «Отключить покачивание камеры».

### 2. View bobbing is enabled by default

A fresh install leaves the camera behaving like the vanilla game — you have to tick the box to
lose the bobbing. **Your own config still has it ticked from testing**, so untick the box once
(or delete `BepInEx/config/sbra.speedrun.extras.cfg` to start from defaults).

### 3. `T` restarts even when the tool says it cannot

You described pressing `T` right after beating the game. In that state (end screen / death /
intro) the speedrun tool's own `CanRestart` check refuses the restart, which meant your key fell
back to the game's normal restart — the loading bar and the couple of seconds you saw. The hotkey
now restarts the level regardless of that check, and logs it:

```
Restart note: the speedrun tool reported that a restart is not possible in this state; restarting the level anyway.
```

### 4. Please send the timing lines (I could not open sbratest1.mp4)

Your recording is stored as Git LFS and this sandbox cannot reach the LFS object host, so I have
not been able to look at it. v3.1.2 logs the restart phase-by-phase instead — press `T` once,
quit, and paste this from the game folder:

```
findstr /C:"Restart timing" /C:"Level preload" BepInEx\LogOutput.log
```

That says whether the wait is Unity building the level scene, or the game's own start sequence,
and those need different fixes.

### 5. Run recorder: design written up, waiting on one decision

`pcmod/docs/RUN-RECORDER.md` in the repo has the plan. Short version: a mod cannot encode mp4 by
itself — Unity has no encoder, and pulling 1080p frames to RAM at 60 fps is ~500 MB/s of raw data.
The workable version is the menu driving `ffmpeg.exe` (bundled in the zip, ~90 MB) so it can save
the last 3 runs into a **Recover** tab as real .mp4 at 60 fps. Answer the four questions in that
file and I'll build it.
