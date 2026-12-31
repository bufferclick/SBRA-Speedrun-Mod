package com.sbramod;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.graphics.Typeface;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The PC speedrun tool's black & white look, rebuilt with plain framework
 * views so it renders inside the Unity player activity (and inside the CI
 * UI-preview activity, which has no game to talk to).
 *
 * Everything is monochrome: near-black fills, grey hairlines, white text and
 * white highlight. No plugin-owned accent colours, exactly like the PC menu
 * after the "restyle tool theme" pass.
 */
public final class PcStyle {

    /** Panel/window fill. */
    public static final int PANEL = 0xFF08080A;
    /** Card fill (the tool's BeginCard rectangle). */
    public static final int CARD = 0xFF111114;
    /** Card / control outline. */
    public static final int OUTLINE = 0xFF4C4C52;
    /** Bright outline: focused / active. */
    public static final int ACTIVE = 0xFFFFFFFF;
    /** Field fill (text entries). */
    public static final int FIELD = 0xFF16161A;
    /** Body text. */
    public static final int TEXT = 0xFFF2F2F3;
    /** Secondary text. */
    public static final int DIM = 0xFF9C9CA4;
    /** Disabled / hairline text. */
    public static final int FAINT = 0xFF6A6A72;

    private PcStyle() { }

    static float dp(Context c, float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics());
    }

    // ---------- shapes ----------

    static GradientDrawable rect(int fill, float radiusDp, int strokeColor, float strokeWidthDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radiusDp);
        if (strokeWidthDp > 0f) {
            d.setStroke((int) Math.max(1f, strokeWidthDp), strokeColor);
        }
        return d;
    }

    /** The window: black fill, one white hairline, square corners. */
    static Drawable panelBackground(Context c) {
        return rect(PANEL, dp(c, 2f), ACTIVE, dp(c, 2f));
    }

    /** A card inside the window. */
    static Drawable cardBackground(Context c) {
        return rect(CARD, dp(c, 2f), OUTLINE, dp(c, 1f));
    }

    /** Pressable row: grey hairline box, white box when pressed. */
    static Drawable buttonBackground(Context c) {
        float r = dp(c, 2f);
        float w = dp(c, 1f);
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, rect(0xFF2A2A30, r, ACTIVE, w));
        s.addState(new int[]{android.R.attr.state_focused}, rect(0xFF222228, r, ACTIVE, w));
        s.addState(new int[]{}, rect(0xFF1C1C21, r, OUTLINE, w));
        return s;
    }

    /** Tab strip button: white fill + black text when active (like DrawTab). */
    static Drawable tabBackground(Context c, boolean active) {
        float r = dp(c, 2f);
        if (active) return rect(ACTIVE, r, ACTIVE, dp(c, 1f));
        return rect(0xFF14141A, r, OUTLINE, dp(c, 1f));
    }

    /** Text-entry field: dark fill, white hairline when focused. */
    static Drawable fieldBackground(Context c) {
        float r = dp(c, 2f);
        float w = dp(c, 1f);
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, rect(FIELD, r, ACTIVE, w));
        s.addState(new int[]{}, rect(FIELD, r, OUTLINE, w));
        return s;
    }

    // ---------- widgets ----------

    static Button button(Context c, String text, float textSizeSp) {
        Button b = new Button(c);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(textSizeSp);
        b.setTextColor(TEXT);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setStateListAnimator(null);
        b.setPadding((int) dp(c, 12f), (int) dp(c, 7f), (int) dp(c, 12f), (int) dp(c, 7f));
        b.setBackground(buttonBackground(c));
        return b;
    }

    /** Primary action (white fill, black text) — the tool's "active" style. */
    static Button primaryButton(Context c, String text, float textSizeSp) {
        Button b = button(c, text, textSizeSp);
        float r = dp(c, 2f);
        float w = dp(c, 1f);
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, rect(0xFFD8D8D8, r, ACTIVE, w));
        s.addState(new int[]{}, rect(ACTIVE, r, ACTIVE, w));
        b.setBackground(s);
        b.setTextColor(Color.BLACK);
        return b;
    }

    static TextView label(Context c, String text, float sizeSp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextColor(color);
        t.setTextSize(sizeSp);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }

    /** Card title (the tool's BeginCard header). */
    static TextView cardTitle(Context c, String text) {
        TextView t = label(c, text, 13f, ACTIVE, true);
        t.setPadding(0, 0, 0, (int) dp(c, 4f));
        return t;
    }

    /** Small grey helper line under a control. */
    static TextView note(Context c, String text) {
        TextView t = label(c, text, 11f, DIM, false);
        t.setPadding(0, (int) dp(c, 2f), 0, (int) dp(c, 2f));
        return t;
    }

    /** Monospaced readout (timers, JSON). */
    static TextView mono(Context c, String text, float sizeSp, int color) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextColor(color);
        t.setTextSize(sizeSp);
        t.setTypeface(Typeface.MONOSPACE);
        return t;
    }

    /** A card: rounded-less dark box with a title, returns the content box. */
    static LinearLayout card(LinearLayout parent, Context c, String title) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(cardBackground(c));
        int pad = (int) dp(c, 10f);
        box.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) dp(c, 8f);
        box.setLayoutParams(lp);
        if (title != null && title.length() > 0) box.addView(cardTitle(c, title));
        parent.addView(box);
        return box;
    }

    /** A checkbox that looks like the PC menu's square toggle. */
    static CheckBox check(Context c, String label, boolean checked) {
        CheckBox cb = new CheckBox(c);
        cb.setText(label);
        cb.setTextColor(TEXT);
        cb.setTextSize(13f);
        SquareBoxDrawable box = new SquareBoxDrawable(c);
        cb.setButtonDrawable(box);
        cb.setTag(box);
        // Set the box before the button: a bare Drawable is not reliably pushed
        // a checked state by CompoundButton (isStateful() alone was not enough
        // on API 35 — every toggle painted an empty box), so drive it directly.
        box.setChecked(checked);
        cb.setChecked(checked);
        cb.setPadding((int) dp(c, 32f), (int) dp(c, 6f), 0, (int) dp(c, 6f));
        cb.setMinHeight(0);
        return cb;
    }

    /**
     * Toggle wired to a SharedPreferences key. The box is refreshed explicitly
     * as well as through the drawable state, so it cannot desync.
     */
    static CheckBox toggle(final Context c, LinearLayout parent, String label,
                           final SharedPreferences prefs, final String key, boolean def,
                           final Checked onChange) {
        final CheckBox cb = check(c, label, prefs == null ? def : prefs.getBoolean(key, def));
        cb.setOnCheckedChangeListener((v, isChecked) -> {
            SquareBoxDrawable box = (SquareBoxDrawable) v.getTag();
            if (box != null) box.setChecked(isChecked);
            v.refreshDrawableState();
            if (prefs != null) prefs.edit().putBoolean(key, isChecked).apply();
            android.util.Log.i("SBRA-MOD", "toggle " + key + "=" + isChecked);
            if (onChange != null) onChange.onChecked(isChecked);
        });
        LinearLayout.LayoutParams lp = wrap();
        lp.topMargin = (int) dp(c, 2f);
        cb.setLayoutParams(lp);
        parent.addView(cb);
        return cb;
    }

    /** Sync a toggle created by {@link #toggle} with a preference changed elsewhere. */
    static void sync(CheckBox cb, SharedPreferences prefs, String key, boolean def) {
        if (cb == null || prefs == null) return;
        boolean want = prefs.getBoolean(key, def);
        if (cb.isChecked() != want) {
            cb.setChecked(want);
            SquareBoxDrawable box = (SquareBoxDrawable) cb.getTag();
            if (box != null) box.setChecked(want);
        }
    }

    interface Checked {
        void onChecked(boolean checked);
    }

    /** A text entry styled like the tool's GUI.TextField. */
    static EditText field(Context c, String hint, float sizeSp, boolean monospace) {
        EditText e = new EditText(c);
        e.setTextColor(TEXT);
        e.setHintTextColor(FAINT);
        e.setTextSize(sizeSp);
        if (hint != null) e.setHint(hint);
        if (monospace) e.setTypeface(Typeface.MONOSPACE);
        e.setBackground(fieldBackground(c));
        int pad = (int) dp(c, 8f);
        e.setPadding(pad, pad, pad, pad);
        return e;
    }

    static LinearLayout row(LinearLayout parent, Context c) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) dp(c, 6f);
        r.setLayoutParams(lp);
        parent.addView(r);
        return r;
    }

    static LinearLayout.LayoutParams fill(float weight) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
    }

    static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** White square checkbox that fills in when checked, like the PC toggle. */
    static final class SquareBoxDrawable extends Drawable {
        private final Paint box = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path tick = new Path();
        private final float stroke;
        private final float size;
        private boolean checked;

        SquareBoxDrawable(Context c) {
            stroke = dp(c, 1.6f);
            size = dp(c, 20f);
            box.setStyle(Paint.Style.STROKE);
            box.setStrokeWidth(stroke);
            box.setColor(OUTLINE);
            // The checked box is a solid white square: without the fill paint
            // being initialised here it stayed the default black and a checked
            // toggle looked identical to an unchecked one on the black panel.
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(ACTIVE);
            mark.setStyle(Paint.Style.STROKE);
            mark.setStrokeWidth(dp(c, 2.2f));
            mark.setColor(Color.BLACK);
            mark.setStrokeCap(Paint.Cap.ROUND);
            mark.setStrokeJoin(Paint.Join.ROUND);
        }

        /**
         * Without this the framework never forwards the checked state (Drawable
         * reports itself as state-less by default), so a toggle created already
         * switched-on would still paint an empty box.
         */
        @Override
        public boolean isStateful() {
            return true;
        }

        @Override
        protected boolean onStateChange(int[] stateSet) {
            boolean now = false;
            for (int s : stateSet) {
                if (s == android.R.attr.state_checked) now = true;
            }
            if (now != checked) {
                checked = now;
                invalidateSelf();
                return true;
            }
            return false;
        }

        @Override
        public void setAlpha(int alpha) {
            box.setAlpha(alpha); fill.setAlpha(alpha); mark.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(android.graphics.ColorFilter cf) {
            box.setColorFilter(cf); fill.setColorFilter(cf); mark.setColorFilter(cf);
        }

        @Override
        public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }

        @Override
        public int getIntrinsicWidth() { return (int) (size + stroke * 2); }

        @Override
        public int getIntrinsicHeight() { return (int) (size + stroke * 2); }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            float s = Math.min(b.width(), b.height());
            if (s <= 0f) s = size;
            float cx = b.centerX(), cy = b.centerY();
            float half = s / 2f;
            float l = cx - half, t = cy - half, r = cx + half, bt = cy + half;
            if (checked) {
                // Solid white box with a dark tick — the PC toggle. A stroke-only
                // "checked" box was invisible on the black panel.
                canvas.drawRect(l, t, r, bt, fill);
                box.setColor(ACTIVE);
                canvas.drawRect(l, t, r, bt, box);
                float pad = s * 0.26f;
                tick.rewind();
                tick.moveTo(l + pad, cy + s * 0.04f);
                tick.lineTo(cx - s * 0.03f, bt - pad);
                tick.lineTo(r - pad, t + pad * 0.8f);
                canvas.drawPath(tick, mark);
            } else {
                box.setColor(OUTLINE);
                canvas.drawRect(l, t, r, bt, box);
            }
        }

        void setChecked(boolean isChecked) {
            if (checked != isChecked) {
                checked = isChecked;
                invalidateSelf();
            }
        }
    }
}
