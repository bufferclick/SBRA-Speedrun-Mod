# SBRA Mobile Mod v7 — the menu that is always reachable

Same speedrun tool as the PC build, on Android. Two APKs below.

## Download

| File | What it is |
| --- | --- |
| `SBRA-Speedrun-Mod-Mobile-v7.apk` | The modded game. Install this. ~258 MB. |
| `sbra-ui-preview.apk` | The mod menu with no game attached. Opens straight into the overlay so you can look at the UI, resize-test it, or screenshot it — nothing it taps will affect a run. Small, safe to install on any device. |

**Bundle ID:** `com.sbramobile.schoolboy.runaway`, so the modded game installs **alongside** the stock game. Saves and settings are separate.
**App name:** SBRA.

Uninstall the previous mod build first (every CI build signs with a fresh key), then open the APK and allow installs from that source.

## b9 — the mod can now be turned fully off, and CI tests two unmodded control builds

Reported again: open the app → loading screen → it closes. b8's safe mode still loaded
`libsbramod.so` and still *read* the game every 200 ms, and reading walks libil2cpp's
object graph — that can crash just as well as writing. So:

* **Safe mode now means no native traffic at all**: the library is not loaded, `nativeIsReady`
  is not called, and the first scene read is deferred 6 s past the overlay build.
* **Off switch without the menu**: create the file
  `Android/data/com.sbramobile.schoolboy.runaway/files/sbramod.off` (any file manager, no
  cable) and the mod does nothing whatsoever — no overlay, no `loadLibrary`. If the game
  still closes with that file present, the mod is not what closes it.
* CI now builds two extra APKs for exactly that question and boots them on the emulator:
  `STOCK` (splits merged and re-signed, original bundle id, nothing renamed, no mod) and
  `CONTROL` (same, but renamed to `com.sbramobile.schoolboy.runaway`, still no mod). The
  crash buffer, fatal-signal lines and tombstones are captured for each. Those APKs are not
  published — they exist only as test evidence in `emutest/`.

## b8 — crash isolation and a smaller button

Reported: *the game loads, then crashes*. Two changes for that, plus the size request.

* **Safe mode is now the default** (Controls → *Safe mode (do not modify the game)*). The overlay and the whole menu still work, but the mod writes **nothing** into the game: no ad suppression, no view-bobbing zeroing, no 240 fps unlock. Turn it off and enable one option at a time to find what your device dislikes — the crash only needs one of them.
* The ad-suppression call ran once per second against partially constructed ad-SDK objects (`findObjectsOfTypeAll` + invokes). It now runs at 2 Hz, and only after the bridge has actually read the scene once, so the mod stops touching the game while it is still booting or tearing a scene down.
* **The SRC circle is smaller**: 66 dp → 52 dp box with the disc drawn inside it, so it covers roughly a third less screen but stays as easy to hit. The white ring is thinner too.
* **The menu now shows its own log.** Settings → About lists what the mod did, and the same lines are written to `Android/data/com.sbramobile.schoolboy.runaway/files/sbramod-log.txt`. Java-side crashes are also recorded there. If the game still closes on you, send that file (or a screenshot of the About card) — a native crash cannot be caught, so the last lines of that file are the crash report.

## b7 — why the menu was missing on phones, fixed

If you installed v6 and saw **no SRC button in the game**, this was the bug: the button was only drawn when the IL2CPP bridge positively reported *"main menu"* or *"paused"*. On a device where the bridge says it is ready but the game's scene fields never resolve (different build, ad-SDK activity on top, obfuscated field order), the state stayed empty and the button stayed hidden **forever** — the mod was loaded and invisible.

b7 changes the rule to *"hiding requires proof of gameplay"*:

* state readable → exactly as designed: circle in the main menu and the pause menu only, gone during runs;
* state **not** readable → the circle stays visible so you can always open the menu (new Controls toggle **"Show SRC button when the game state can't be read"**, on by default);
* if the circle has been hidden for 15 s straight while the panel is closed, it forces itself back and logs why — the mod can no longer become unreachable;
* dragged button positions are now clamped to the current screen, so a position saved on another device, before a rotation, or by an older build can't park the button off-screen;
* if the game tears the overlay off the window, it is re-attached on the next poll;
* the header line now says `bridge ok, scene unreadable` when the bridge loads but cannot read the scene — that tells us which case you are in.

**Please uninstall the previous mod build before installing b7** (different signing key, and stale saved button positions from v5/v6).

## What changed for the menu button

* The entry button is now a **black circle with a white outline and the letters `SRC` centred in it** — drawn in code, no PNG asset, so it stays crisp at any size and the APK is ~700 KB smaller.
* It is **draggable** (long-press and move; the position is remembered, same as the timer and Restart buttons), and **Reset button positions** in the Settings tab puts everything back.
* Visibility rule is strict: the circle appears **only in the main menu and in the pause menu**. During gameplay it is gone, and the panel closes itself if it was open when a run starts, so nothing ever sits on top of the level.
* If the IL2CPP bridge never answers on some odd device, the circle still shows after ~20 s rather than the mod becoming invisible.

## The panel

Scaled-down copy of the PC window: black panel with a white hairline, title plus `v3.3.0 · mobile b7 · bridge state` in the header, and the tab strip underneath.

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

### Correction (b9): the earlier "Unity never paints a frame on this emulator" claim was wrong

It came from a broken measurement — the test asked `pidof` once per second right
after `am start`, which races the fork, so it printed `t=2s pid=DEAD` and I
believed it. The probe now retries three times per tick, and with that fixed the
same build was **alive at t=30 s with no fatal signal in the log**, and
`game-live-1.png` shows the game actually rendering (its own `Huh!?` intro text
and loading bar) **with the SRC circle drawn over it**. Survival, measured the same
way for all three apks: `STOCK` 20 s, `CONTROL` 24 s, `MODDED b9` 30 s
(`stock-timeline.txt`, `control-timeline.txt`, `modded-timeline.txt`).

What that means for the crash you are seeing on your phone: the emulator cannot
reproduce it. So b9 ships the two things that let you settle it without tooling:

1. **Install b9 and try it.** Safe mode is on, which now means *zero* native
   traffic — the library is not even loaded — so if b9 runs where b7/b8 closed,
   the IL2CPP scene reads were what killed it.
2. **Install `SBRA-Mobile-CONTROL.apk`** (same merged splits, same bundle id
   `com.sbramobile.schoolboy.runaway`, same signature, **no mod inside at all**).
   If that also goes loading screen → close, the repackaging is the problem, not
   the mod, and the fix is a different install route rather than different code.
   Uninstall it before installing the modded apk — they share a bundle id.

## Everything still in from v5

Merged split APKs with the Play split requirements stripped (installs standalone), `UnityPlayerActivity` patched to attach the overlay, native IL2CPP bridge injected lazily so startup does not race Unity, instant restart through the game's own `needSkipMenu` path (no loading bar, no intro cutscene), all ads disabled, view-bobbing toggle, 240 fps unlock, PC-format presets.
