using System;
using System.Collections;
using System.Collections.Generic;
using System.Reflection;
using BepInEx.Logging;
using HarmonyLib;
using UnityEngine;

namespace SbraSpeedrunExtras
{
    /// <summary>
    /// The look of everything this plugin draws, and of the speedrun tool's menu once the plugin
    /// has been through it: flat rectangles, one ink colour, one hairline, no gradients, no
    /// rounded corners, no drop shadow.
    ///
    /// Two jobs, deliberately kept apart.
    ///
    ///  - Build the widgets the plugin draws itself. Those are built from scratch so they cannot
    ///    inherit a tint or a texture from the tool's skin, which is what made the v3.2.1 panels
    ///    look like leftover grey dialog boxes.
    ///
    ///  - Restyle the tool's own menu. That is done by changing the *colour values* the tool feeds
    ///    into its own texture and style factories, and by forcing its corner radius to zero. The
    ///    tool keeps building its own styles, so its padding, fonts, scroll sizes and key capture
    ///    stay exactly as they are: only the palette and the corners change.
    /// </summary>
    internal static class MenuSkin
    {
        // ---------------------------------------------------------------- palette
        //
        // All grey on purpose. The steps are chosen so the tool's own hierarchy (primary,
        // secondary and muted text; surface and elevated panels) survives as steps of grey rather
        // than as colours.

        internal static readonly Color Ink = new Color(1f, 1f, 1f, 1f);
        internal static readonly Color InkDim = new Color(0.74f, 0.74f, 0.74f, 1f);
        internal static readonly Color InkMuted = new Color(0.52f, 0.52f, 0.52f, 1f);
        internal static readonly Color InkInverted = new Color(0f, 0f, 0f, 1f);

        internal static readonly Color Window = new Color(0.031f, 0.031f, 0.031f, 1f);
        internal static readonly Color CardFill = new Color(0.055f, 0.055f, 0.055f, 1f);
        internal static readonly Color Inset = new Color(0.094f, 0.094f, 0.094f, 1f);
        internal static readonly Color Elevated = new Color(0.145f, 0.145f, 0.145f, 1f);
        internal static readonly Color Hairline = new Color(0.235f, 0.235f, 0.235f, 1f);
        internal static readonly Color HairlineStrong = new Color(0.62f, 0.62f, 0.62f, 1f);
        internal static readonly Color Clear = new Color(0f, 0f, 0f, 0f);

        /// <summary>The colour fields the tool reads when it builds its textures and styles.</summary>
        static readonly string[][] ColorFields =
        {
            new[] { "_background", "window" },
            new[] { "_surface", "card" },
            new[] { "_elevated", "inset" },
            new[] { "_elevatedHover", "elevated" },
            new[] { "_accent", "accent" },
            new[] { "_accentHover", "accentHover" },
            new[] { "_primaryText", "ink" },
            new[] { "_secondaryText", "dim" },
            new[] { "_muted", "muted" },
        };

        internal static Color Palette(string role)
        {
            switch (role)
            {
                case "window": return Window;
                case "card": return CardFill;
                case "inset": return Inset;
                case "elevated": return Elevated;
                case "accent": return Ink;                       // white is the only accent there is
                case "accentHover": return new Color(0.86f, 0.86f, 0.86f, 1f);
                case "ink": return Ink;
                case "dim": return InkDim;
                case "muted": return InkMuted;
                default: return Ink;
            }
        }

        /// <summary>
        /// Grey of the same weight, lifted slightly so that text the tool dimmed stays readable on
        /// a near black panel.
        /// </summary>
        internal static Color Grey(Color c)
        {
            float l = 0.2126f * c.r + 0.7152f * c.g + 0.0722f * c.b;
            l = Mathf.Clamp(l * 1.06f + 0.07f, 0f, 1f);
            return new Color(l, l, l, c.a);
        }

        // ---------------------------------------------------------------- textures

        static readonly Dictionary<string, Texture2D> Textures = new Dictionary<string, Texture2D>();

        static Texture2D Cached(string key)
        {
            Texture2D found;
            return Textures.TryGetValue(key, out found) && found != null ? found : null;
        }

        static Texture2D Remember(string key, Texture2D texture)
        {
            texture.hideFlags = HideFlags.DontSave;
            Textures[key] = texture;
            return texture;
        }

        /// <summary>A single pixel of colour. A style stretches this over any rectangle.</summary>
        internal static Texture2D Fill(Color color)
        {
            string key = "fill:" + ToHex(color);
            Texture2D found = Cached(key);
            if (found != null) return found;
            Texture2D t = new Texture2D(1, 1, TextureFormat.RGBA32, false);
            t.name = "SbraExtras_fill";
            t.filterMode = FilterMode.Bilinear;
            t.wrapMode = TextureWrapMode.Clamp;
            t.SetPixel(0, 0, color);
            t.Apply();
            return Remember(key, t);
        }

        /// <summary>
        /// A 3x3 nine slice: one pixel of line colour all the way round, fill in the middle. With
        /// a style border of 1 it draws a rectangle with a real hairline edge, which is most of the
        /// look: sharp corners, thin lines, nothing rounded.
        /// </summary>
        internal static Texture2D Panel(Color fill, Color line)
        {
            string key = "panel:" + ToHex(fill) + "/" + ToHex(line);
            Texture2D found = Cached(key);
            if (found != null) return found;
            Texture2D t = new Texture2D(3, 3, TextureFormat.RGBA32, false);
            t.name = "SbraExtras_panel";
            t.filterMode = FilterMode.Bilinear;
            t.wrapMode = TextureWrapMode.Clamp;
            for (int x = 0; x < 3; x++)
                for (int y = 0; y < 3; y++)
                    t.SetPixel(x, y, (x == 0 || y == 0 || x == 2 || y == 2) ? line : fill);
            t.Apply();
            return Remember(key, t);
        }

        /// <summary>Replaces a generated texture with a transparent one (used for the drop shadow).</summary>
        internal static Texture2D Invisible()
        {
            Texture2D found = Cached("clear");
            if (found != null) return found;
            Texture2D t = new Texture2D(1, 1, TextureFormat.RGBA32, false);
            t.name = "SbraExtras_clear";
            t.filterMode = FilterMode.Bilinear;
            t.wrapMode = TextureWrapMode.Clamp;
            t.SetPixel(0, 0, Clear);
            t.Apply();
            return Remember("clear", t);
        }

        static string ToHex(Color c)
        {
            int r = Mathf.Clamp((int)(c.r * 255), 0, 255);
            int g = Mathf.Clamp((int)(c.g * 255), 0, 255);
            int b = Mathf.Clamp((int)(c.b * 255), 0, 255);
            int a = Mathf.Clamp((int)(c.a * 255), 0, 255);
            return ((r << 24) | (g << 16) | (b << 8) | a).ToString("x8");
        }

        // ---------------------------------------------------------------- the plugin's widgets

        static GUIStyle _card, _title, _text, _dim, _button, _buttonOn, _boxOff, _boxOn, _mark, _rule;

        // Font sizes only, never a Font: UnityEngine.Font lives in UnityEngine.TextRenderingModule,
        // which this project deliberately does not reference, and every style built here is copied
        // from the current skin anyway - so it already carries the font Unity picked, Cyrillic
        // included. Choosing a face here would only risk a panel in a font that cannot spell Russian.
        const int SizeTitle = 15;
        const int SizeText = 13;
        const int SizeSmall = 12;

        static GUIStyle FromSkin(bool box)
        {
            try
            {
                if (GUI.skin != null)
                {
                    GUIStyle seed = box ? GUI.skin.box : GUI.skin.label;
                    if (seed != null) return new GUIStyle(seed);
                }
            }
            catch { }
            return new GUIStyle();
        }

        static void UseSize(GUIStyle s, int size)
        {
            if (size > 0) s.fontSize = size;
        }

        static GUIStyle Plain(int size, Color color)
        {
            GUIStyle s = FromSkin(false);
            s.normal.background = null;
            s.hover.background = null;
            s.active.background = null;
            s.normal.textColor = color;
            s.hover.textColor = color;
            s.active.textColor = color;
            s.padding = new RectOffset(0, 0, 0, 0);
            s.margin = new RectOffset(0, 0, 0, 0);
            s.wordWrap = true;
            s.richText = false;
            UseSize(s, size);
            return s;
        }

        static GUIStyle Bordered(Color fill, Color line, int padX, int padY)
        {
            GUIStyle s = FromSkin(true);
            s.normal.background = Panel(fill, line);
            s.normal.textColor = Ink;
            s.hover.textColor = Ink;
            s.active.textColor = Ink;
            s.border = new RectOffset(1, 1, 1, 1);
            s.padding = new RectOffset(padX, padX, padY, padY);
            s.margin = new RectOffset(0, 0, 0, 0);
            s.wordWrap = false;
            s.richText = false;
            UseSize(s, SizeText);
            return s;
        }

        /// <summary>One card: a near black rectangle with a hairline edge.</summary>
        internal static GUIStyle Card()
        {
            if (_card == null) _card = Bordered(CardFill, Hairline, 12, 10);
            return _card;
        }

        internal static GUIStyle Title()
        {
            if (_title == null)
            {
                _title = Plain(SizeTitle, Ink);
                _title.wordWrap = false;
            }
            return _title;
        }

        internal static GUIStyle Text()
        {
            if (_text == null) _text = Plain(SizeText, Ink);
            return _text;
        }

        internal static GUIStyle Dim()
        {
            if (_dim == null) _dim = Plain(SizeSmall, InkMuted);
            return _dim;
        }

        internal static GUIStyle Button(bool selected)
        {
            if (selected)
            {
                if (_buttonOn == null)
                {
                    _buttonOn = Bordered(Ink, Ink, 8, 6);
                    _buttonOn.normal.textColor = InkInverted;
                    _buttonOn.hover.textColor = InkInverted;
                    _buttonOn.active.textColor = InkInverted;
                }
                return _buttonOn;
            }
            if (_button == null)
            {
                _button = Bordered(Inset, Hairline, 8, 6);
                _button.hover.background = Panel(Elevated, HairlineStrong);
                _button.active.background = Panel(Ink, Ink);
                _button.active.textColor = InkInverted;
            }
            return _button;
        }

        /// <summary>
        /// The tick box. Ticked it is a solid white square, unticked a dark one with a bright edge,
        /// and the mark inside a ticked box is drawn as a small black square. Square, flat, and the
        /// size is set by the caller, so it cannot come out illegibly small.
        /// </summary>
        internal static GUIStyle Checkbox(bool on)
        {
            if (on)
            {
                if (_boxOn == null) _boxOn = Bordered(Ink, Ink, 0, 0);
                return _boxOn;
            }
            if (_boxOff == null) _boxOff = Bordered(Window, HairlineStrong, 0, 0);
            return _boxOff;
        }

        internal static GUIStyle Mark()
        {
            if (_mark == null) _mark = Bordered(InkInverted, InkInverted, 0, 0);
            return _mark;
        }

        /// <summary>A one pixel rule between groups of controls.</summary>
        internal static GUIStyle Rule()
        {
            if (_rule == null)
            {
                _rule = FromSkin(true);
                _rule.normal.background = Fill(Hairline);
                _rule.border = new RectOffset(0, 0, 0, 0);
                _rule.padding = new RectOffset(0, 0, 0, 0);
                _rule.margin = new RectOffset(0, 0, 0, 6);
            }
            return _rule;
        }

        // ---------------------------------------------------------------- restyling their menu

        /// <summary>
        /// Forces the tool's palette to grey scale. Called after the tool applies a theme or builds
        /// its styles, since both write these fields back.
        /// </summary>
        internal static bool ApplyPalette(object menu, ManualLogSource log)
        {
            if (menu == null) return false;
            Type type = menu.GetType();
            int changed = 0;
            for (int i = 0; i < ColorFields.Length; i++)
            {
                try
                {
                    FieldInfo field = AccessTools.DeclaredField(type, ColorFields[i][0]);
                    if (field == null || field.FieldType != typeof(Color)) continue;
                    Color wanted = Palette(ColorFields[i][1]);
                    if (!Equals(field.GetValue(menu), wanted))
                    {
                        field.SetValue(menu, wanted);
                        changed++;
                    }
                }
                catch { }
            }
            if (changed > 0 && log != null)
                log.LogDebug("Palette forced to grey scale (" + changed + " colour(s)).");
            return changed > 0;
        }

        // The tool's theme picker offers five named themes plus a custom one. Their colours are
        // what the swatch buttons show, so the definitions themselves are taken to grey scale once,
        // which keeps the picker working and honest without reintroducing a colour anywhere.
        static readonly HashSet<object> SeenThemes = new HashSet<object>();
        static int _nextThemeScan;

        internal static void GreyThemes(int frame)
        {
            if (frame < _nextThemeScan) return;
            _nextThemeScan = frame + 180;
            try
            {
                Type catalog = AccessTools.TypeByName("SchoolBoyPracticeSpeedrunTools.AppearanceCatalog");
                Type definition = AccessTools.TypeByName("SchoolBoyPracticeSpeedrunTools.ThemeDefinition");
                if (catalog == null || definition == null) return;
                foreach (FieldInfo field in catalog.GetFields(BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic))
                {
                    object value;
                    try { value = field.GetValue(null); } catch { continue; }
                    if (value == null) continue;
                    foreach (object item in AsItems(value))
                    {
                        if (item == null || !definition.IsInstanceOfType(item)) continue;
                        if (!SeenThemes.Add(item)) continue;
                        GreyField(item, "<Background>k__BackingField", Window);
                        GreyField(item, "<Surface>k__BackingField", CardFill);
                        GreyField(item, "<Accent>k__BackingField", Ink);
                        GreyField(item, "<Text>k__BackingField", Ink);
                    }
                }
            }
            catch { }
        }

        static IEnumerable AsItems(object value)
        {
            if (value is string) return new object[0];
            IEnumerable sequence = value as IEnumerable;
            return sequence ?? new[] { value };
        }

        static void GreyField(object target, string fieldName, Color color)
        {
            try
            {
                FieldInfo field = AccessTools.DeclaredField(target.GetType(), fieldName);
                if (field != null && field.FieldType == typeof(Color)) field.SetValue(target, color);
            }
            catch { }
        }

        /// <summary>
        /// Text colours the tool asks its Label factory for, taken back to grey. Sizes, fonts and
        /// anchors are left exactly as the tool chose them.
        /// </summary>
        internal static void GreyText(GUIStyle style, Color wanted)
        {
            if (style == null) return;
            Color grey = Grey(wanted);
            try
            {
                if (style.normal != null) style.normal.textColor = grey;
                if (style.hover != null) style.hover.textColor = grey;
                if (style.active != null) style.active.textColor = grey;
                if (style.focused != null) style.focused.textColor = grey;
                if (style.onNormal != null) style.onNormal.textColor = grey;
            }
            catch { }
        }
    }
}
