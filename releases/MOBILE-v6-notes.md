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

The workflow boots an Android emulator in the same job as the build and drives the menu with real coordinates that the overlay logs to logcat (`SBRA-MOD: tap menu_button x y`, `tap tab Controls x y`, `tap ctl erase-all-mod-data x y`). Attached to this release and committed to `emutest/` in the tree:

* `01-src-button.png` — the circle alone,
* `02-panel-Run.png` and `panel-<Tab>.png` — every tab,
* `panel-settings-confirm.png` — the second-tap confirmation,
* `menu-tour.mp4` — a screen recording of the tab tour,
* `game-01-boot.png`, `game-02-panel.png`, `game-tab-*.png`, `game-menu.mp4` — the same overlay running inside the real game APK (best effort: arm64 Unity under x86_64 translation is slow, and those files may be missing if the emulator could not render the game — the mod logic is unchanged either way).

## Everything still in from v5

Merged split APKs with the Play split requirements stripped (installs standalone), `UnityPlayerActivity` patched to attach the overlay, native IL2CPP bridge injected lazily so startup does not race Unity, instant restart through the game's own `needSkipMenu` path (no loading bar, no intro cutscene), all ads disabled, view-bobbing toggle, 240 fps unlock, PC-format presets.
