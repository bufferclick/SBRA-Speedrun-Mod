**v3.1.1 — the three things from your playtest**

Download `SBRA-Speedrun-Mod-v3.1.1.zip`, extract, copy **all** contents, paste into your
`SchoolBoy Runaway` folder, **replace**. Same drop-in install as before.

### 1. The menu row now reads the way you expect

Settings tab → **Camera** card:

```
View bobbing        [ Enabled / Disabled ]
```

It describes the camera instead of the option, so when the bobbing is gone it says
**Disabled** (before, "Disable view bobbing: Enabled" read like the bobbing was on). The
setting file keeps its old name, so nothing you configured is lost. Russian: «Покачивание
камеры».

### 2. `T` no longer stalls for ~3 seconds

The pause you felt was Unity building the level scene at the moment you pressed the key —
skipping the loading screen did not remove that work, it just moved it. So the mod now does
the work **while you run**: a couple of seconds into a run it loads a copy of `Level_A` in
the background, parks it at 90%, and your restart key simply opens the gate on it.

It costs some extra RAM. If you would rather not, set
`Preload level in background = false` in `BepInEx/config/sbra.speedrun.extras.cfg`.
Either way the log now prints the measured time, e.g.
`Instant restart: 'Level_A' became the active scene 0.4 s after the key was pressed.`

### 3. Leaving to the main menu works again

This was a real bug: the game's pause-menu "leave to menu" button calls the same
`GameManager.RestartGame` method I was diverting, so exiting threw you into a fresh run.
Now only the **mod's restart hotkey** takes the instant path — every other caller keeps the
original behaviour and lands on the menu like before.

<details>
<summary>What is still in here from v3.1.0</summary>

* **View bobbing switch** in the mod menu (Settings tab), EN/RU, applied mid-run and
  reversible mid-run — the original head-bob amplitudes are remembered and restored.
* **Instant restart** on your restart hotkey: no loading bar, no menu, no wake-up intro,
  same difficulty / practice mode / item preset / gate code.
* Ships as a single extra plugin file, `BepInEx/plugins/SBRA.SpeedrunExtras.dll`. No game
  file and no byte of `SchoolBoyMod.dll` is patched or replaced; every hook falls back to
  the original code if it cannot attach. Uninstall = delete that one DLL.

</details>

**Requires:** Windows build with BepInEx 5 and Schoolboy Speedrun Tool 3.0.0 or newer.
