# SBRA Mobile Mod (Android / IL2CPP port)

Mobile port of the Schoolboy Speedrun Tool. The Android game is a Unity
IL2CPP build, so instead of BepInEx/Harmony (PC, Mono) the port is:

## Java overlay (`java/com/sbramod/`)

* `MenuCircleButton.java` — the menu entry: **a black circle, white outline,
  the letters `SRC` centred**. Drawn in code (no PNG), so it is sharp at any
  size. Draggable through the normal overlay drag handling; position persists.
* `SpeedrunMenuPanel.java` — the mod menu itself: a scaled-down copy of the PC
  window (black panel, white hairline, title + version header, tab strip) with
  tabs **Run · Controls · Presets · Practice · Settings**, cards instead of raw
  rows, and the preset editor (Random / VarA–VarE / custom JSON in the PC
  format, capture-layout, per-item position editing). Destructive actions
  (clear best time, erase all mod data) need a second tap, like on PC.
  It talks to the game only through its `Host` interface.
* `PcStyle.java` — the PC tool's black & white palette as framework drawables
  and widget factories (cards, tab buttons, square checkboxes, fields).
* `ModMenu.java` — implements `SpeedrunMenuPanel.Host`, owns the native
  declarations (`mod.cpp` exports `Java_com_sbramod_ModMenu_*`, so these must
  stay on this class), the draggable in-game timer/Restart buttons and the
  200 ms state poll:
  * the SRC circle is visible **only in the main menu or the pause menu**,
    never during gameplay, and the panel closes itself if a run starts;
    if the bridge stays silent for 20 s the circle is shown anyway, so the
    mod can never become unreachable;
  * run timer + best/last, practice auto-restart (and optional restart after
    finishing), preset application on fresh-scene edges, view-bob and ad
    suppression re-applied ~1 Hz, 240 fps unlock;
  * logs its own geometry to logcat under `SBRA-MOD` (`tap menu_button x y`,
    `tap tab <Name> x y`, `tap ctl <slug> x y`) — CI taps those instead of
    guessing, and `panel tab=`/`state bits=` lines make the screenshots
    reviewable.

## Native bridge (`native/mod.cpp`)

`libsbramod.so`: finds `GameManager`/`SessionManager` by name, reads menu
fields, instant restart (`timeScale=1` + `SessionManager.needSkipMenu=true` +
`SceneManager.LoadScene("Level_A")` — the fresh scene's `GameManager.Start()`
invokes `StartGame()` itself: no loading bar, no menu, no intro cutscene),
`Application.targetFrameRate`, preset apply/capture (`RandomSpawn` /
`LocalSpawn` + PC-compatible `StableKey`), view-bob amplitudes (`HeadBob`),
ad suppression (`Ads.AdsManager` interval + house-promo `AdsCustomUnit` /
banners).

## UI preview harness (`preview/`)

`sbra-ui-preview.apk` hosts the same panel and circle with a stub `Host`
(no game, no `libsbramod.so`). It exists because arm64 Unity under the
x86_64 emulator's ARM translation is slow and sometimes crashes for
emulator-only reasons — the harness renders the *identical* menu on a plain
x86_64 image, so the UI is always verifiable. Intent extras: `--es tab
Controls`, `--ez button true` (circle only).

## Pipeline (`pipeline/`)

| Script | Role |
| --- | --- |
| `inspect_apks.py` | dumps what the base/split APKs contain (CI log) |
| `patch_dex.py` | baksmali → hook `UnityPlayerActivity.onCreate` → `ModMenu.attach(this)` |
| `merge_apk.py` | merges splits, injects patched dex + overlay dex + `.so` |
| `fix_manifest.py` | drops the Play split requirements so it installs standalone |
| `rename_package.py` | `com.LinkedSquad.SchoolBoyRunaway` → `com.sbramobile.schoolboy.runaway` |
| `rename_app_label.py` | app name → **SBRA** |
| `parse_taps.py` | reads `tap ... x y` lines out of a logcat dump for the emulator test |
| `png_probe.py` | counts bright pixels inside a rect of a screenshot (pure stdlib PNG decoder, no Pillow) — the checkbox assertion |

## Checking the UI without a device

There is no JDK in the sandbox, so a javac error costs a 7 minute CI round trip.
Two fast gates before pushing:

```
# (CI is the real compiler: javac against android.jar in the build job)
python3 mobilemod/tools/javacheck.py mobilemod/java/com/sbramod/*.java mobilemod/preview/java/com/sbramod/preview/*.java
```

`mobilemod/tools/javacheck.py` flags identifiers that are *used as values* but never
declared in the file — the one javac class a textual review keeps missing (a
local whose declaration line got dropped by a patch that anchored on the wrong
indentation). It ignores qualified member access and short locals, so it is a
smoke gate, not a compiler.

In the workflow, two rules keep the evidence honest:

* `A() { adb "$@" </dev/null; }` — bare `adb` inside a `while read` loop eats the
  loop's stdin and the tab tour stops after one tab.
* `shot <package> <file>` — a capture happens only when `dumpsys window` reports
  that package focused, otherwise the file is recorded as skipped in `shots.txt`.
  A launcher screenshot otherwise looks exactly like a screenshot of a dead game.

Build, sign and verification are done by
`.github/workflows/build-sbramobile-mod.yml`: checkout with LFS splits → merge
splits into one APK → patch `UnityPlayerActivity.onCreate` → add overlay dex +
`libsbramod.so` → zipalign → sign → build the preview APK → boot an emulator →
install both, screenshot every tab, screen-record a tab tour, drive the real
game overlay from logcat coordinates → upload `ui/` as an artifact, attach the
screenshots/video to the release and copy them into `emutest/`.
