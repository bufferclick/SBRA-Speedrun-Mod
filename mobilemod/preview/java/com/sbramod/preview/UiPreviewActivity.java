package com.sbramod.preview;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.Toast;

import com.sbramod.MenuCircleButton;
import com.sbramod.SpeedrunMenuPanel;

/**
 * Standalone host for the mobile speedrun menu: no game, no IL2CPP bridge.
 *
 * It renders the exact overlay the game build shows — the black "SRC" circle
 * and the scaled-down PC menu — so GitHub Actions can screenshot and screen
 * record the UI on a plain x86_64 emulator, without having to boot SchoolBoy
 * Runaway through ARM binary translation (which is slow and can crash for
 * emulator-only reasons).
 *
 * Intent extras:
 *   --es tab Run|Controls|Presets|Practice|Settings   preselect a tab
 *   --ez button true                                  show only the circle button
 */
public class UiPreviewActivity extends Activity implements SpeedrunMenuPanel.Host {

    private SpeedrunMenuPanel panel;
    private MenuCircleButton circle;
    private View scrim;

    private float dp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF1E2429); // a bright-ish scene behind the overlay
        setContentView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // --es orientation landscape|portrait, so CI can prove the menu fits
        // both ways (the game itself is landscape-only).
        String orientation = getIntent().getStringExtra("orientation");
        if ("landscape".equals(orientation)) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        } else if ("portrait".equals(orientation)) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        }

        boolean buttonOnly = getIntent().getBooleanExtra("button", false);

        scrim = new View(this);
        scrim.setBackgroundColor(0x99000000);
        scrim.setClickable(true);
        scrim.setOnClickListener(v -> setPanelVisible(false));
        scrim.setVisibility(buttonOnly ? View.GONE : View.VISIBLE);
        root.addView(scrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        panel = new SpeedrunMenuPanel(this, this);
        panel.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER));
        panel.setVisibility(buttonOnly ? View.GONE : View.VISIBLE);
        root.addView(panel);
        SpeedrunMenuPanel.fit(root, panel, 0.94f, 0.86f, 620f);

        circle = new MenuCircleButton(this);
        circle.setLabel("SRC");
        circle.setOnClickListener(v -> setPanelVisible(panel.getVisibility() != View.VISIBLE));
        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(
                (int) dp(66), (int) dp(66));
        cl.gravity = Gravity.TOP | Gravity.END;
        cl.setMargins((int) dp(16), (int) dp(16), (int) dp(16), (int) dp(16));
        root.addView(circle, cl);

        if (!buttonOnly) {
            String tab = getIntent().getStringExtra("tab");
            if (tab != null) panel.selectTabByName(tab);
        }

        root.post(() -> {
            panel.logTaps();
            int[] loc = new int[2];
            circle.getLocationOnScreen(loc);
            android.util.Log.i("SBRA-MOD", "preview ready tab=" + panel.tabName()
                    + " button=" + buttonOnly);
            android.util.Log.i("SBRA-MOD", "tap menu_button "
                    + (loc[0] + circle.getWidth() / 2) + " " + (loc[1] + circle.getHeight() / 2));
        });
    }

    // ---------- Host: everything works locally, there is simply no game ----------

    @Override
    public SharedPreferences prefs() {
        return getSharedPreferences("sbramod", MODE_PRIVATE);
    }

    @Override
    public void restart(boolean fromPractice) {
        Toast.makeText(this, "Restart requested (no game in the preview build)", Toast.LENGTH_SHORT).show();
    }

    @Override
    public String capturePresetJson() {
        return "{\n  \"formatVersion\": 1,\n  \"name\": \"MyPreset\",\n  \"scene\": \"\",\n"
                + "  \"globalVariation\": \"VarA\",\n"
                + "  \"randomSpawns\": [\n"
                + "    { \"key\": \"Props/Crate#1\", \"index\": 2 },\n"
                + "    { \"key\": \"Props/Bin#3\", \"index\": 0 }\n"
                + "  ],\n"
                + "  \"localSpawns\": []\n}";
    }

    @Override
    public void presetChanged(String selected, String customJson) {
        Toast.makeText(this, "Preset: " + selected, Toast.LENGTH_SHORT).show();
    }

    @Override
    public String statusLine() {
        return "Time: 0:12.481   Best: 0:11.902   Last: 0:12.481";
    }

    @Override
    @Override
    public String recentLog() {
        // No native side here: the preview exists to check the layout, and the
        // About card must still show that the accessor works.
        return "preview build\nno native bridge attached";
    }

    public String versionLine() {
        return "v" + com.sbramod.ModMenu.MOD_VERSION + " · mobile b" + com.sbramod.ModMenu.MOBILE_BUILD
                + " · preview (no native bridge)";
    }

    @Override
    public void resetLayout() {
        Toast.makeText(this, "Button positions reset", Toast.LENGTH_SHORT).show();
    }

    @Override
    public void toast(String text) {
        if (text != null && text.length() > 0) {
            Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void closePanel() {
        setPanelVisible(false);
    }

    private void setPanelVisible(boolean visible) {
        panel.setVisibility(visible ? View.VISIBLE : View.GONE);
        scrim.setVisibility(visible ? View.VISIBLE : View.GONE);
    }
}
