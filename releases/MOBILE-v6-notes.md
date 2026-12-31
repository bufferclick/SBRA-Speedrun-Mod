# SBRA Mobile Mod v6 — the SRC circle menu

Same speedrun tool as the PC build, on Android. Two APKs below.

## Download

| File | What it is |
| --- | --- |
| `SBRA-Speedrun-Mod-Mobile-v6.apk` | The modded game. Install this. ~258 MB. |
| `sbra-ui-preview.apk` | The mod menu with no game attached. Opens straight into the overlay so you can look at the UI, resize-test it, or screenshot it — nothing it taps will affect a run. Small, safe to install on any device. |

**Bundle ID:** `com.sbramobile.schoolboy.runaway`, so the modded game installs **alongside** the stock game. Saves and settings are separate.
**App name:** SBRA.

Uninstall the previous mod build first (every CI build signs with a fresh key), then open the APK and allow installs from that source.

## What changed for the menu button

* The entry button is now a **black circle with a white outline and the letters `SRC` centred in it** — drawn in code, no PNG asset, so it stays crisp at any size and the APK is ~700 KB smaller.
* It is **draggable** (long-press and move; the position is remembered, same as the timer and Restart buttons), and **Reset button positions** in the Settings tab puts everything back.
* Visibility rule is strict: the circle appears **only in the main menu and in the pause menu**. During gameplay it is gone, and the panel closes itself if it was open when a run starts, so nothing ever sits on top of the level.
* If the IL2CPP bridge never answers on some odd device, the circle still shows after ~20 s rather than the mod becoming invisible.

## The panel

Scaled-down copy of the PC window: black panel with a white hairline, title plus `v3.3.0 · mobile b6 · bridge state` in the header, and the tab strip underneath.

Tabs: **Run · Controls · Presets · Practice · Settings**

* **Run** — live timer read-out, Restart now, restart-and-apply-preset.
* **Controls** — overlay toggles (run timer, in-game restart button, SRC button) and game toggles (view bobbing off, 240 fps unlock, ads off).
* **Presets** — the item-preset list (Random, VarA–VarE, your custom presets), capture-current-layout, the JSON editor in the same format as PC, and per-item position editing.
* **Practice** — auto-restart when caught, restart again after finishing, and how splits are stored.
* **Settings** — mod data card (version, bridge state), reset button positions, clear best time, erase all mod data.

Destructive actions need a **second tap on the same button** within 4 s, exactly like the PC menu.

Run recordings (ffmpeg capture) stay on PC — Android has no equivalent without a screen-capture permission prompt per run, so there is deliberately no Recordings tab here.

## CI proof

The workflow boots an Android emulator (API 35, x86_64, 1280x720) in the same job as the build and drives the menu with real coordinates that the overlay itself logs to logcat (`SBRA-MOD: tap menu_button x y`, `tap tab Controls x y`, `tap ctl erase-all-mod-data x y`, `rect ctl <name> x0 y0 x1 y1`) — nothing is hardcoded, so the taps are aimed at where the widgets actually ended up. Everything below is attached to this release and committed under `emutest/`.

* `01-src-button.png` — the SRC circle alone, before any panel exists.
* `panel-Run.png`, `panel-Controls.png`, `panel-Presets.png`, `panel-Practice.png`, `panel-Settings.png` — one shot per tab.
* `panel-controls-ticked.png` + `toggle-proof.txt` — the box is tapped and the pixels are measured, not eyeballed: `PIXEL PASS: checked box has 310 bright pixels vs 79 unchecked`. A checked box is a solid white square with a dark tick, an unchecked one is a dim outline.
* `panel-settings-confirm.png` / `panel-settings-erased.png` — the two-tap confirm state, and the panel after the wipe.
* `panel-landscape.png` — the same panel after a cold start in landscape, so the tab strip and the 620 dp panel are proven to fit both ways (`panel bounds 330 50 950 669`).
* `menu-tour.mp4` — screen recording of the whole tab tour.
* `focus.txt` / `shots.txt` — which window had focus at each capture, and which shots were **skipped** because it did not. Screenshots of the launcher are never passed off as game frames.

**The in-game frames are absent on purpose.** The mod does load inside the real APK — `logcat-game.txt` shows `resolved GameManager=… SessionManager=…`, the panel being built and every tab tap landing — but arm64 Unity under the emulator's `libndk_translation.so` dies about 2 seconds after launch on this image, before it paints a single frame (`game-timeline.txt`: `t=1s pid=4928`, `t=2s pid=DEAD`). Rather than ship a screenshot of the Android home screen as "proof", `game-status.txt` states the count (`In-game screenshots taken: 0`) and the logcat is committed as the evidence. On a real device the overlay is attached to the same activity the CI installs and boots; the UI itself is fully proven by the preview APK shots above.

## Everything still in from v5

Merged split APKs with the Play split requirements stripped (installs standalone), `UnityPlayerActivity` patched to attach the overlay, native IL2CPP bridge injected lazily so startup does not race Unity, instant restart through the game's own `needSkipMenu` path (no loading bar, no intro cutscene), all ads disabled, view-bobbing toggle, 240 fps unlock, PC-format presets.
