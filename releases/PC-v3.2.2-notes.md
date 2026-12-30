**v3.2.2 — flat black and white interface, and our cards go *inside* the menu**

Two things in this one: the v3.2.1 bug you found, and the redesign you asked for.
Same install as always — extract, select **all**, paste into the game folder, replace.

---

## 1. Why the panel was floating on the left, and why Settings went to pieces

You saw exactly the two symptoms of one bug. In v3.2.1 the cards were opened and closed by calling
the tool's *private* `BeginCard` / `EndCard` through reflection. When one of those calls fails (and
in your case it did — the exception is why the header said `[cards!]`), the vertical layout group
the tool opened is never closed. IMGUI then keeps stacking a group per frame, and the only two
outcomes are "my widgets are gone" and "your tab is mis-drawn" — which is precisely what you got:
the panel appeared on the other tabs, and opening Settings swallowed the panel and made that tab
look broken.

Fixed by not calling those methods at all. The plugin now draws its own cards with its own styles —
one `BeginVertical` / `EndVertical` pair, closed in a `finally` — so there is nothing to leave open.
Your layout, your scroll view, your key-capture rows: untouched.

The floating panel is now emergency-only: it appears *only* if the Settings tab was opened and none
of the in-menu positions took, and never over the other tabs.

## 2. Black and white, square corners, no gradients

Not a reskin layered on top. The tool builds its own look from four private helpers, so those
inputs are what gets changed:

* **corner radius → 0** on the helper that generates every texture in that menu (cards, buttons,
  rows, the switch, the scrollbar thumbs). One input, and the entire interface becomes rectangles.
* **the palette fields → grey scale**: background, surface, elevated, accent, accent-hover, primary,
  secondary and muted text. The tool's own emphasis hierarchy survives as three steps of grey, so
  nothing is flattened into illegibility.
* **text colours from its `Label`/`Button` factories → grey**, at the same sizes and fonts.
* **the five theme definitions → grey** too, so the theme picker isn't the last purple thing left.
* **the drop shadow → removed** (empty texture), because a blurred card floating over the game is
  exactly the look you called out.

What this deliberately does **not** touch: layout, padding, sizes, fonts, the scroll view, UI
scale, key capture. Rewriting the tool's drawing code would mean patching its DLL, and the rule on
this mod has been that neither DLL is ever modified — deleting `SBRA.SpeedrunExtras.dll` still
leaves the menu exactly as ybivaett shipped it, colours included.

The design, for the record: near-black panels (`#0E0E0E`), one pixel hairlines (`#3C3C3C`), white
ink dimmed to `#BDBDBD` and `#858585`, white as the only accent. A selected or pressed control
inverts (white field, black text) instead of glowing. There is no red anywhere: the destructive
button — *YES, wipe it* — is the only inverted one on screen, which is why it can't be mistaken for
*cancel*.

## 3. Our own widgets, drawn from scratch

The cards are a card: a rectangle with a hairline, a title, a rule, then the controls.

* **Camera** — a 30 px square with a bright edge, filled white with a small black mark when ticked.
  Sized in code, not inherited from a skin, which is what made the first version a 26 px smudge.
* **Restart** — six square buttons; the active method is the inverted one. `AUTO PRELOAD ASYNC
  SYNC GAME SOFT`, each press logging its own measured breakdown.
* **Runs / recover** — the recorder switch, the resolved ffmpeg path, and the saved clips with
  `keep` / `delete` / `Open runs folder`.
* **Mod data** — reset settings, and the confirmed wipe, ending in the two lines I need from you:

```
status: cards ok: under Controls | controls card seen | menu open
hooks: Draw:ok, DrawWindow:ok, BeginCard:ok, DrawKeyRow:ok, skin:square+grey+palette, F:ok, ...
```

The header still shows our build: `Version v3.2.2`. If it shows `3.0.3` the plugin is not loading;
if it shows `v3.2.2 [cards!]` the cards could not be placed — both are worth telling me about.

## 4. Unchanged from v3.2.0/3.2.1

Recorder (ffmpeg window capture at 60 fps, newest 3 clips, `keep`, memory-frugal x264 flags),
restart methods and their timing log, the confirmed wipe, and the bobbing switch taking effect
mid-run. `SBRA-ffmpeg-win64.zip` is unchanged — no need to download it again if you already
unpacked it.
