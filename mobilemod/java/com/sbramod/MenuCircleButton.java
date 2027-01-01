package com.sbramod;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;

/**
 * The mod-menu entry button: a black circle with a white outline and the
 * letters "SRC" centred inside it. Draggable (the drag handling lives in
 * {@link ModMenu}, same as the other overlay buttons) and shown only in the
 * main menu / pause menu.
 */
public class MenuCircleButton extends View {

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;

    private String label = "SRC";
    private float ringWidth;

    public MenuCircleButton(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        ringWidth = 2.0f * density;

        fill.setStyle(Paint.Style.FILL);
        fill.setColor(Color.BLACK);

        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(ringWidth);
        ring.setColor(Color.WHITE);

        glow.setStyle(Paint.Style.FILL);
        glow.setColor(0x66000000);

        text.setStyle(Paint.Style.FILL);
        text.setColor(Color.WHITE);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.DEFAULT_BOLD);

        setClickable(true);
        setFocusable(false);
        setContentDescription("SRC speedrun menu");
        setBackgroundColor(Color.TRANSPARENT);
    }

    public void setLabel(String value) {
        label = value == null ? "" : value;
        invalidate();
    }

    public String getLabel() {
        return label;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0f || h <= 0f) return;

        float cx = w / 2f;
        float cy = h / 2f;
        // Draw the disc smaller than the view box: the extra ring of pixels stays
        // as touch area, so the button reads small without becoming hard to hit.
        float r = Math.min(w, h) * 0.42f - ringWidth / 2f;
        if (r <= 0f) return;

        // Soft drop shadow so the black circle stays visible on dark scenes.
        glow.setColor(isPressed() ? 0x80000000 : 0x59000000);
        canvas.drawCircle(cx, cy + 1.5f * density, r + ringWidth, glow);

        fill.setColor(isPressed() ? 0xFF17171B : Color.BLACK);
        canvas.drawCircle(cx, cy, r, fill);
        canvas.drawCircle(cx, cy, r, ring);

        float size = Math.min(w, h) * (label.length() > 4 ? 0.20f : 0.30f);
        text.setTextSize(size);
        Paint.FontMetrics fm = text.getFontMetrics();
        float baseline = cy - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(label, cx, baseline, text);
    }
}
