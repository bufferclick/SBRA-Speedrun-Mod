# SBRA Mobile Mod (Android / IL2CPP port)

Mobile port of the Schoolboy Speedrun Tool. The Android game is a Unity
IL2CPP build, so instead of BepInEx/Harmony (PC, Mono) the port is:

- `java/com/sbramod/ModMenu.java` — touch overlay injected into the APK:
  - **MOD button** shown only in the main menu / pause menu; opens the
    centered mod panel (practice, timer, in-game buttons, FPS 240,
    preset, Restart now, Close).
  - **In-game buttons** (timer + Restart) while playing; drag them
    anywhere — positions persist in SharedPreferences.
  - Polls the native library for game state (menu/pause/in-game/dead/
    endings), drives the run timer + best time, practice auto-restart.
- `native/mod.cpp` — `libsbramod.so` bridge to the IL2CPP runtime:
  finds `GameManager`/`SessionManager` by name, reads menu fields,
  instant restart (`timeScale=1` + marker + `SceneManager.LoadScene("Level_A")`
  + `PressToStart()` on the fresh scene), `Application.targetFrameRate`.

Build/sign is done by `.github/workflows/build-sbramobile-mod.yml`:
checkout with LFS splits → merge splits into one APK → patch
`UnityPlayerActivity.onCreate` to attach the overlay → add overlay dex
(`classesN.dex`) + `libsbramod.so` → zipalign → sign → GitHub Release.
