# SBRA Mobile Mod (Android / IL2CPP port)

Mobile port of the Schoolboy Speedrun Tool. The Android game is a Unity
IL2CPP build, so instead of BepInEx/Harmony (PC, Mono) the port is:

- `java/com/sbramod/ModMenu.java` — touch overlay injected into the APK:
  - **Menu icon button** (PNG from `assets/menu_icon.png`, shipped as
    `assets/sbramod/menu_icon.png`) shown only in the main menu / pause menu;
    opens the centered mod panel. Draggable — position persists (same for the
    in-game Restart button and timer).
  - Panel mirrors the PC mod: practice, timer, in-game buttons, **disable
    view bobbing**, FPS 240 unlock, **item presets** (Random / VarA–VarE /
    custom JSON — same JSON format as PC, with a JSON editor, capture-layout
    and per-item position editing), Restart now, Close.
  - Polls the native library for game state (menu/pause/in-game/dead/
    endings), drives the run timer + best time, practice auto-restart,
    preset application on fresh-scene edges, bob/ads toggles ~1 Hz.
- `native/mod.cpp` — `libsbramod.so` bridge to the IL2CPP runtime:
  finds `GameManager`/`SessionManager` by name, reads menu fields,
  instant restart (`timeScale=1` + `SessionManager.needSkipMenu=true` +
  `SceneManager.LoadScene("Level_A")` — the fresh scene's
  `GameManager.Start()` then invokes `StartGame()` itself: no loading bar,
  no menu, no intro cutscene), `Application.targetFrameRate`, preset
  apply/capture (`RandomSpawn`/`LocalRandomSpawn` + PC-compatible
  `StableKey`), view-bob amplitudes (`HeadBob`), ad suppression
  (`Ads.AdsManager` interval + house-promo `AdsCustomUnit` / banners).

Build/sign is done by `.github/workflows/build-sbramobile-mod.yml`:
checkout with LFS splits → merge splits into one APK → patch
`UnityPlayerActivity.onCreate` to attach the overlay → add overlay dex
(`classesN.dex`) + `libsbramod.so` → zipalign → sign → GitHub Release.
