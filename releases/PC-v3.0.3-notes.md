**v3.0.3 — truly instant restart + view-bobbing toggle**

- **Restart is now instant and crash-free:** uses the game's own `needSkipMenu` flag — the level loads directly with no loading bar, no main menu and no intro cutscene, and `GameManager.StartGame()` runs on the fresh scene. The old marker + `PressToStart` flow (slow, could hang/crash) is gone.
- **Disable view bobbing:** new bundled plugin `SBRA.ViewBob.dll` — enable in `BepInEx/config/sbra.viewbob.cfg` (`DisableViewBobbing = true`) or toggle in-game with `B`. No more camera sickness while walking/running.

Install: unzip into the game folder (overwrite), keep both DLLs in `BepInEx/plugins/`.
