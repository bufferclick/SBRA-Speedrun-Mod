package com.sbramod;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Mobile overlay for the Schoolboy Speedrun Tool (port of the PC mod).
 *
 * - A "MOD" button that is ONLY visible in the main menu or the pause menu.
 *   Pressing it opens the mod panel in the middle of the screen.
 * - On-screen buttons while playing in game (timer + Restart), freely
 *   draggable and their positions are remembered.
 *
 * Game state comes from the native library (libsbramod.so), which reads the
 * IL2CPP game objects. Everything here is plain framework views so it works
 * inside the Unity player activity.
 */
public class ModMenu {

    // UI state bits returned by nativeGetUiState()
    private static final int BIT_MENU_MAIN = 1;
    private static final int BIT_PAUSE = 2;
    private static final int BIT_STARTED = 4;
    private static final int BIT_DEAD = 8;
    private static final int BIT_ENDINGS = 16;

    private static boolean nativeLoaded = false;
    private static boolean nativeLoadAttempted = false;

    /**
     * Load the native library lazily (first poll, ~1.5s after launch) instead
     * of from <clinit> during Activity.onCreate. Loading there raced Unity's
     * own native/IL2CPP startup and could kill the process before the menu.
     */
    private static void ensureNativeLoaded() {
        if (nativeLoaded || nativeLoadAttempted) return;
        nativeLoadAttempted = true;
        try {
            System.loadLibrary("sbramod");
            nativeLoaded = true;
        } catch (Throwable t) {
            nativeLoaded = false;
        }
    }

    private static native boolean nativeIsReady();
    private static native int nativeGetUiState();
    private static native boolean nativeRestart();
    private static native boolean nativeCheckMarker();
    private static native boolean nativeSetTargetFps(int fps);
    private static native String nativeCapturePresetJson();
    private static native boolean nativeApplyPreset(String selected, String customJson);
    private static native boolean nativeSetNoBob(boolean on);
    private static native void nativeSuppressAds();

    private static boolean nIsReady() {
        ensureNativeLoaded();
        if (!nativeLoaded) return false;
        try { return nativeIsReady(); } catch (Throwable t) { return false; }
    }

    private static int nState() {
        ensureNativeLoaded();
        if (!nativeLoaded) return 0;
        try { return nativeGetUiState(); } catch (Throwable t) { return 0; }
    }

    private static boolean nRestart() {
        ensureNativeLoaded();
        if (!nativeLoaded) return false;
        try { return nativeRestart(); } catch (Throwable t) { return false; }
    }

    private static boolean nCheckMarker() {
        ensureNativeLoaded();
        if (!nativeLoaded) return false;
        try { return nativeCheckMarker(); } catch (Throwable t) { return false; }
    }

    private static boolean nSetFps(int fps) {
        ensureNativeLoaded();
        if (!nativeLoaded) return false;
        try { return nativeSetTargetFps(fps); } catch (Throwable t) { return false; }
    }

    private static String nCapture() {
        ensureNativeLoaded();
        if (!nativeLoaded) return null;
        try { return nativeCapturePresetJson(); } catch (Throwable t) { return null; }
    }

    private static boolean nApplyPreset(String selected, String customJson) {
        ensureNativeLoaded();
        if (!nativeLoaded) return false;
        try { return nativeApplyPreset(selected, customJson == null ? "" : customJson); }
        catch (Throwable t) { return false; }
    }

    private static boolean nNoBob(boolean on) {
        ensureNativeLoaded();
        if (!nativeLoaded) return false;
        try { return nativeSetNoBob(on); } catch (Throwable t) { return false; }
    }

    private static void nSuppressAds() {
        ensureNativeLoaded();
        if (!nativeLoaded) return;
        try { nativeSuppressAds(); } catch (Throwable ignored) { }
    }

    // ---------- instance ----------

    private static ModMenu instance;

    private final Activity activity;
    private final SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private ViewGroup root;
    private ImageView menuButton;
    private Button restartButton;
    private TextView timerLabel;
    private TextView panelTimerLabel;
    private LinearLayout panel;

    // preset editor widgets
    private Spinner presetSpinner;
    private EditText presetNameField;
    private EditText presetJsonField;
    private TextView presetStatus;
    private LinearLayout positionsBox;
    private boolean positionsOpen = false;

    private boolean lastNoBobSent = false;
    private long lastBobMs = 0;
    private long lastAdsMs = 0;
    private boolean prevInMainMenuState = false;

    private boolean panelOpen = false;
    private boolean fpsApplied = false;
    private boolean timerRunning = false;
    private boolean runEnded = false;
    private boolean prevInGame = false;
    private boolean prevDead = false;
    private boolean buildScheduled = false;
    private boolean overlayBuilt = false;
    private long runStartMs = 0;

    private ModMenu(Activity activity) {
        this.activity = activity;
        this.prefs = activity.getSharedPreferences("sbramod", Context.MODE_PRIVATE);
    }

    /** Called from UnityPlayerActivity.onCreate (patched in by the build pipeline). */
    public static void attach(Activity activity) {
        try {
            if (instance != null && instance.activity == activity
                    && (instance.buildScheduled || instance.overlayBuilt)) {
                return;
            }
            final ModMenu self = new ModMenu(activity);
            instance = self;
            self.buildScheduled = true;
            // Delay until Unity has created its player view and IL2CPP is up.
            // Building/loading the native bridge during onCreate raced Unity
            // startup and crashed the game instantly on launch.
            Runnable build = () -> {
                self.buildScheduled = false;
                if (activity.isFinishing() || activity.isDestroyed()) return;
                try {
                    ensureNativeLoaded();
                    self.buildAndShow();
                } catch (Throwable t) {
                    try {
                        Toast.makeText(activity, "SBRA Mod failed to start: " + t.getMessage(), Toast.LENGTH_LONG).show();
                    } catch (Throwable ignored) { }
                }
            };
            if (activity.getWindow() != null) {
                activity.getWindow().getDecorView().postDelayed(build, 1500);
            } else {
                new Handler(Looper.getMainLooper()).postDelayed(build, 1500);
            }
        } catch (Throwable t) {
            // Never break the game because of the overlay.
            try {
                Toast.makeText(activity, "SBRA Mod failed to start: " + t.getMessage(), Toast.LENGTH_LONG).show();
            } catch (Throwable ignored) { }
        }
    }

    private float dp(float v) {
        return v * activity.getResources().getDisplayMetrics().density;
    }

    private Bitmap loadMenuIcon() {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            InputStream is = activity.getAssets().open("sbramod/menu_icon.png");
            BitmapFactory.decodeStream(is, null, bounds);
            is.close();
            int sample = 1;
            while (bounds.outWidth / (sample * 2) >= 256
                    && bounds.outHeight / (sample * 2) >= 256) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            is = activity.getAssets().open("sbramod/menu_icon.png");
            Bitmap bmp = BitmapFactory.decodeStream(is, null, opts);
            is.close();
            return bmp;
        } catch (Throwable t) {
            return null;
        }
    }

    private void buildAndShow() {
        overlayBuilt = true;
        ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
        root = new FrameLayout(activity);
        root.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.setClickable(false);
        decor.addView(root);

        // --- in-game timer label (draggable) ---
        timerLabel = new TextView(activity);
        timerLabel.setText("0:00.000");
        timerLabel.setTextColor(Color.WHITE);
        timerLabel.setTextSize(18);
        timerLabel.setPadding((int) dp(10), (int) dp(6), (int) dp(10), (int) dp(6));
        timerLabel.setBackground(roundRect(0xAA000000));
        timerLabel.setVisibility(View.GONE);
        attachDraggable(timerLabel, "timer_pos", Gravity.TOP | Gravity.START, (int) dp(16), (int) dp(16));

        // --- in-game Restart button (draggable) ---
        restartButton = new Button(activity);
        restartButton.setText("Restart");
        restartButton.setAllCaps(false);
        restartButton.setOnClickListener(v -> doRestart(false));
        restartButton.setVisibility(View.GONE);
        attachDraggable(restartButton, "restart_pos", Gravity.BOTTOM | Gravity.END, (int) dp(20), (int) dp(24));

        // --- menu icon button (PNG): only in main menu / pause; draggable, remembered ---
        menuButton = new ImageView(activity);
        Bitmap icon = loadMenuIcon();
        if (icon != null) menuButton.setImageBitmap(icon);
        menuButton.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (icon == null) menuButton.setBackground(roundRect(0xF21C2126));
        menuButton.setOnClickListener(v -> setPanelOpen(true));
        menuButton.setVisibility(View.GONE);
        menuButton.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        menuButton.setClipToOutline(true);
        attachDraggable(menuButton, "menu_pos", Gravity.TOP | Gravity.END, (int) dp(16), (int) dp(16));
        FrameLayout.LayoutParams mlp = (FrameLayout.LayoutParams) menuButton.getLayoutParams();
        mlp.width = mlp.height = (int) dp(62);
        menuButton.setLayoutParams(mlp);

        buildPanel();

        // position anything with saved coords once sizes are known
        root.post(() -> {
            applySavedPos(timerLabel, "timer_pos");
            applySavedPos(restartButton, "restart_pos");
            applySavedPos(menuButton, "menu_pos");
        });

        handler.post(pollRunnable);
    }

    private GradientDrawable roundRect(int argb) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(argb);
        d.setCornerRadius(dp(10));
        return d;
    }

    // ---------- draggable buttons ----------

    private void attachDraggable(View view, String prefKey, int gravity, int marginX, int marginY) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = gravity;
        lp.setMargins(marginX, marginY, marginX, marginY);
        view.setLayoutParams(lp);
        root.addView(view);

        view.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX, downRawY, startX, startY;
            private boolean dragging;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = e.getRawX();
                        downRawY = e.getRawY();
                        startX = v.getX();
                        startY = v.getY();
                        dragging = false;
                        return false; // let click handling work too
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downRawX;
                        float dy = e.getRawY() - downRawY;
                        if (!dragging && Math.hypot(dx, dy) > dp(12)) {
                            dragging = true;
                            toTopLeft(v);
                        }
                        if (dragging) {
                            float nx = clamp(startX + dx, 0, root.getWidth() - v.getWidth());
                            float ny = clamp(startY + dy, 0, root.getHeight() - v.getHeight());
                            FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) v.getLayoutParams();
                            p.leftMargin = (int) nx;
                            p.topMargin = (int) ny;
                            v.setLayoutParams(p);
                            return true;
                        }
                        return false;
                    case MotionEvent.ACTION_UP:
                        if (dragging) {
                            prefs.edit()
                                    .putInt(prefKey + "_x", (int) v.getX())
                                    .putInt(prefKey + "_y", (int) v.getY())
                                    .apply();
                            return true;
                        }
                        return false;
                    default:
                        return false;
                }
            }
        });
    }

    private float clamp(float v, float min, float max) {
        return v < min ? min : (v > max ? max : v);
    }

    private void toTopLeft(View v) {
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) v.getLayoutParams();
        if (p.gravity != (Gravity.TOP | Gravity.LEFT)) {
            p.gravity = Gravity.TOP | Gravity.LEFT;
            p.leftMargin = (int) v.getX();
            p.topMargin = (int) v.getY();
            p.rightMargin = 0;
            p.bottomMargin = 0;
            v.setLayoutParams(p);
        }
    }

    private void applySavedPos(View v, String prefKey) {
        int x = prefs.getInt(prefKey + "_x", -1);
        int y = prefs.getInt(prefKey + "_y", -1);
        if (x < 0 || y < 0) return;
        toTopLeft(v);
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) v.getLayoutParams();
        p.leftMargin = x;
        p.topMargin = y;
        v.setLayoutParams(p);
    }

    // ---------- mod panel (centered) ----------

    private void buildPanel() {
        panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(roundRect(0xF21C2126));
        panel.setPadding((int) dp(18), (int) dp(14), (int) dp(18), (int) dp(14));
        panel.setClickable(true);

        TextView title = new TextView(activity);
        title.setText("Schoolboy Speedrun Tool — Mobile");
        title.setTextColor(Color.WHITE);
        title.setTextSize(19);
        title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
        panel.addView(title);

        panelTimerLabel = new TextView(activity);
        panelTimerLabel.setTextColor(0xFF9FD0FF);
        panelTimerLabel.setTextSize(15);
        panelTimerLabel.setPadding(0, (int) dp(4), 0, 0);
        panel.addView(panelTimerLabel);

        ScrollView scroll = new ScrollView(activity);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollLp.topMargin = (int) dp(8);
        scroll.setLayoutParams(scrollLp);
        panel.addView(scroll);

        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content);

        addSwitch(content, "Practice mode (auto-restart on catch)", "practice", false, null);
        addSwitch(content, "Show timer", "timer_enabled", true, null);
        addSwitch(content, "Show in-game buttons", "ingame_buttons", true, null);
        addSwitch(content, "Disable view bobbing", "no_bob", false, checked -> { lastNoBobSent = false; });
        addSwitch(content, "Unlock FPS (240)", "fps240", true, checked -> {
            if (checked) {
                fpsApplied = false; // poll applies it once the native side is ready
            } else {
                nSetFps(-1);
                fpsApplied = true;
            }
        });

        sectionLabel(content, "Item Presets");
        presetSpinner = new Spinner(activity);
        presetSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                String sel = String.valueOf(parent.getItemAtPosition(pos));
                prefs.edit().putString("selected_preset", sel).apply();
                if (sel.startsWith("custom:") && presetNameField != null && presetJsonField != null) {
                    String name = sel.substring("custom:".length());
                    presetNameField.setText(name);
                    presetJsonField.setText(prefs.getString("custom_preset_" + name, templateJson(name, "VarA")));
                }
                setPresetStatus("Selected: " + sel + " (applies on next restart / level load)");
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        });
        content.addView(presetSpinner);
        refreshPresetEntries();

        sectionLabel(content, "Preset Editor");
        presetNameField = new EditText(activity);
        presetNameField.setHint("Preset name");
        presetNameField.setSingleLine(true);
        presetNameField.setTextColor(Color.WHITE);
        presetNameField.setHintTextColor(0xFF888888);
        content.addView(presetNameField);

        presetJsonField = new EditText(activity);
        presetJsonField.setTextColor(Color.WHITE);
        presetJsonField.setTextSize(12);
        presetJsonField.setTypeface(Typeface.MONOSPACE);
        presetJsonField.setGravity(Gravity.TOP | Gravity.START);
        presetJsonField.setMinLines(6);
        String initSel = currentSelectedPreset();
        if (initSel.startsWith("custom:")) {
            String nm = initSel.substring("custom:".length());
            presetNameField.setText(nm);
            presetJsonField.setText(prefs.getString("custom_preset_" + nm, templateJson(nm, "VarA")));
        } else {
            presetNameField.setText("MyPreset");
            presetJsonField.setText(templateJson("MyPreset", initSel.startsWith("Var") ? initSel : "VarA"));
        }
        content.addView(presetJsonField);

        smallNote(content, "Global variation (used when a spawner has no custom entry)");
        Spinner gvSpinner = new Spinner(activity);
        ArrayAdapter<String> gvAdapter = new ArrayAdapter<>(activity,
                android.R.layout.simple_spinner_item,
                new String[]{"VarA", "VarB", "VarC", "VarD", "VarE"});
        gvAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        gvSpinner.setAdapter(gvAdapter);
        gvSpinner.setSelection(Math.max(0, gvAdapter.getPosition(initSel.startsWith("Var") ? initSel : "VarA")));
        gvSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                updateJsonGlobalVariation(String.valueOf(parent.getItemAtPosition(pos)));
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        });
        content.addView(gvSpinner);

        LinearLayout presetRow = new LinearLayout(activity);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        Button captureBtn = new Button(activity);
        captureBtn.setText("Capture layout");
        captureBtn.setAllCaps(false);
        captureBtn.setOnClickListener(v -> {
            String json = nCapture();
            if (json != null && json.length() > 0) {
                presetJsonField.setText(json);
                rebuildPositionsEditor();
                setPresetStatus("Captured current scene layout.");
            } else {
                setPresetStatus("Capture failed — pause during a run, then capture.");
            }
        });
        Button saveBtn = new Button(activity);
        saveBtn.setText("Save JSON preset");
        saveBtn.setAllCaps(false);
        saveBtn.setOnClickListener(v -> savePresetFromEditor());
        LinearLayout.LayoutParams capLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        presetRow.addView(captureBtn, capLp);
        presetRow.addView(saveBtn, saveLp);
        content.addView(presetRow);

        Button posToggle = new Button(activity);
        posToggle.setText("Edit item positions");
        posToggle.setAllCaps(false);
        posToggle.setOnClickListener(v -> { positionsOpen = !positionsOpen; rebuildPositionsEditor(); });
        content.addView(posToggle);
        positionsBox = new LinearLayout(activity);
        positionsBox.setOrientation(LinearLayout.VERTICAL);
        positionsBox.setVisibility(View.GONE);
        content.addView(positionsBox);

        presetStatus = smallNote(content, "Same JSON format as PC presets.");
        smallNote(content, "Preset and position changes apply on the next restart / level load. Ads are disabled in this build.");

        Button restartNow = new Button(activity);
        restartNow.setText("Restart now");
        restartNow.setAllCaps(false);
        restartNow.setOnClickListener(v -> doRestart(false));
        LinearLayout.LayoutParams rnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rnLp.topMargin = (int) dp(14);
        restartNow.setLayoutParams(rnLp);
        content.addView(restartNow);

        Button close = new Button(activity);
        close.setText("Close");
        close.setAllCaps(false);
        close.setOnClickListener(v -> setPanelOpen(false));
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        closeLp.topMargin = (int) dp(8);
        close.setLayoutParams(closeLp);
        panel.addView(close);

        int w = Math.min((int) (activity.getResources().getDisplayMetrics().widthPixels * 0.92f), (int) dp(560));
        int h = (int) (activity.getResources().getDisplayMetrics().heightPixels * 0.82f);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h);
        lp.gravity = Gravity.CENTER;
        panel.setLayoutParams(lp);
        panel.setVisibility(View.GONE);
        root.addView(panel);
    }

    private TextView sectionLabel(LinearLayout parent, String text) {
        TextView t = new TextView(activity);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(15);
        t.setPadding(0, (int) dp(12), 0, (int) dp(4));
        parent.addView(t);
        return t;
    }

    private TextView smallNote(LinearLayout parent, String text) {
        TextView t = new TextView(activity);
        t.setText(text);
        t.setTextColor(0xFFAAAAAA);
        t.setTextSize(12);
        parent.addView(t);
        return t;
    }

    // ---------- presets (same model/JSON as the PC mod) ----------

    private String currentSelectedPreset() {
        String sel = prefs.getString("selected_preset", null);
        if (sel == null) sel = prefs.getString("preset", "VarA"); // migrate v4 key
        if (sel == null || sel.isEmpty()) sel = "VarA";
        return sel;
    }

    private String currentCustomJson() {
        String sel = currentSelectedPreset();
        if (sel.startsWith("custom:")) {
            return prefs.getString("custom_preset_" + sel.substring("custom:".length()), "");
        }
        return "";
    }

    private List<String> buildPresetEntries() {
        List<String> list = new ArrayList<>();
        list.add("Random");
        list.add("VarA"); list.add("VarB"); list.add("VarC"); list.add("VarD"); list.add("VarE");
        List<String> customs = new ArrayList<>();
        for (String k : prefs.getAll().keySet()) {
            if (k.startsWith("custom_preset_")) customs.add(k.substring("custom_preset_".length()));
        }
        Collections.sort(customs);
        for (String c : customs) list.add("custom:" + c);
        return list;
    }

    private void refreshPresetEntries() {
        if (presetSpinner == null) return;
        List<String> entries = buildPresetEntries();
        ArrayAdapter<String> ad = new ArrayAdapter<>(activity,
                android.R.layout.simple_spinner_item, entries);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        presetSpinner.setAdapter(ad);
        int pos = entries.indexOf(currentSelectedPreset());
        presetSpinner.setSelection(Math.max(0, pos));
    }

    private String templateJson(String name, String globalVar) {
        return "{\n"
                + "  \"formatVersion\": 1,\n"
                + "  \"name\": \"" + name + "\",\n"
                + "  \"scene\": \"\",\n"
                + "  \"globalVariation\": \"" + globalVar + "\",\n"
                + "  \"randomSpawns\": [],\n"
                + "  \"localSpawns\": []\n"
                + "}";
    }

    private void setPresetStatus(String s) {
        if (presetStatus != null) presetStatus.setText(s);
    }

    private void updateJsonGlobalVariation(String v) {
        if (presetJsonField == null) return;
        try {
            JSONObject root = new JSONObject(presetJsonField.getText().toString());
            if (!v.equals(root.optString("globalVariation", ""))) {
                root.put("globalVariation", v);
                presetJsonField.setText(root.toString(2));
            }
        } catch (Exception ignored) { }
    }

    private void savePresetFromEditor() {
        if (presetJsonField == null) return;
        String jsonText = presetJsonField.getText().toString().trim();
        String name = presetNameField != null ? presetNameField.getText().toString().trim() : "";
        try {
            JSONObject root = new JSONObject(jsonText);
            if (name.isEmpty()) name = root.optString("name", "");
            if (name.isEmpty()) {
                setPresetStatus("Enter a preset name.");
                return;
            }
            root.put("name", name);
            if (!root.has("formatVersion")) root.put("formatVersion", 1);
            if (!root.has("scene")) root.put("scene", "");
            if (!root.has("globalVariation")) root.put("globalVariation", "VarA");
            if (!root.has("randomSpawns")) root.put("randomSpawns", new JSONArray());
            if (!root.has("localSpawns")) root.put("localSpawns", new JSONArray());
            String clean = root.toString(2);
            prefs.edit()
                    .putString("custom_preset_" + name, clean)
                    .putString("selected_preset", "custom:" + name)
                    .apply();
            presetJsonField.setText(clean);
            refreshPresetEntries();
            rebuildPositionsEditor();
            setPresetStatus("Saved preset '" + name + "'. Applies on next restart.");
        } catch (Exception e) {
            setPresetStatus("Invalid JSON: " + e.getMessage());
        }
    }

    private void writeJsonBack(JSONObject root) {
        try {
            if (presetJsonField != null) presetJsonField.setText(root.toString(2));
        } catch (Exception ignored) { }
    }

    private Button smallStepButton(String text) {
        Button b = new Button(activity);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding((int) dp(8), 0, (int) dp(8), 0);
        return b;
    }

    private void addPositionRows(JSONObject root, String arrKey, String label) {
        JSONArray arr = root.optJSONArray(arrKey);
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject entry = arr.optJSONObject(i);
            if (entry == null) continue;
            final JSONObject entryF = entry;
            String key = entry.optString("key", "");
            int idx = entry.optInt("index", 0);

            String shortKey = key;
            int hash = shortKey.indexOf('#');
            if (hash >= 0) shortKey = shortKey.substring(0, hash);
            int slash = shortKey.lastIndexOf('/');
            if (slash >= 0) shortKey = shortKey.substring(slash + 1);

            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);

            TextView nameTv = new TextView(activity);
            nameTv.setText(label + " " + shortKey + "  ");
            nameTv.setTextColor(Color.WHITE);
            nameTv.setTextSize(12);

            final TextView idxTv = new TextView(activity);
            idxTv.setText(String.valueOf(idx));
            idxTv.setTextColor(0xFF9FD0FF);
            idxTv.setTextSize(15);
            idxTv.setPadding((int) dp(8), 0, (int) dp(8), 0);
            idxTv.setMinWidth((int) dp(36));
            idxTv.setGravity(Gravity.CENTER);

            Button minus = smallStepButton("−");
            Button plus = smallStepButton("+");
            minus.setOnClickListener(v -> {
                int cur = parseIdx(idxTv);
                int ni = Math.max(0, cur - 1);
                try { entryF.put("index", ni); } catch (Exception ignored) { }
                idxTv.setText(String.valueOf(ni));
                writeJsonBack(root);
            });
            plus.setOnClickListener(v -> {
                int cur = parseIdx(idxTv);
                int ni = cur + 1;
                try { entryF.put("index", ni); } catch (Exception ignored) { }
                idxTv.setText(String.valueOf(ni));
                writeJsonBack(root);
            });

            row.addView(nameTv);
            row.addView(idxTv);
            row.addView(minus);
            row.addView(plus);
            positionsBox.addView(row);
        }
    }

    private int parseIdx(TextView tv) {
        try { return Integer.parseInt(tv.getText().toString().trim()); }
        catch (Exception e) { return 0; }
    }

    private void rebuildPositionsEditor() {
        if (positionsBox == null || presetJsonField == null) return;
        positionsBox.removeAllViews();
        if (!positionsOpen) {
            positionsBox.setVisibility(View.GONE);
            return;
        }
        positionsBox.setVisibility(View.VISIBLE);
        try {
            JSONObject root = new JSONObject(presetJsonField.getText().toString());
            addPositionRows(root, "randomSpawns", "RND");
            addPositionRows(root, "localSpawns", "LOC");
            if (positionsBox.getChildCount() == 0) {
                TextView t = new TextView(activity);
                t.setText("No spawn entries — tap Capture layout first.");
                t.setTextColor(0xFFAAAAAA);
                t.setTextSize(12);
                positionsBox.addView(t);
            }
        } catch (Exception e) {
            setPresetStatus("Cannot parse JSON for positions: " + e.getMessage());
        }
    }

    private interface CheckedListener {
        void onChecked(boolean checked);
    }

    private void addSwitch(LinearLayout parent, String label, String prefKey, boolean def, CheckedListener listener) {
        Switch sw = new Switch(activity);
        sw.setText(label);
        sw.setTextColor(Color.WHITE);
        sw.setTextSize(15);
        sw.setChecked(prefs.getBoolean(prefKey, def));
        sw.setOnCheckedChangeListener((button, checked) -> {
            prefs.edit().putBoolean(prefKey, checked).apply();
            if (listener != null) listener.onChecked(checked);
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) dp(6);
        sw.setLayoutParams(lp);
        parent.addView(sw);
    }

    private void setPanelOpen(boolean open) {
        panelOpen = open;
        panel.setVisibility(open ? View.VISIBLE : View.GONE);
    }

    // ---------- actions ----------

    private void doRestart(boolean fromPractice) {
        timerRunning = false;
        runEnded = false;
        if (nRestart()) {
            Toast.makeText(activity, fromPractice ? "Practice: restarting…" : "Restarting…", Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(activity, "Restart unavailable right now", Toast.LENGTH_SHORT).show();
        }
    }

    // ---------- polling ----------

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            try {
                pollOnce();
            } catch (Throwable ignored) {
            }
            handler.postDelayed(this, 200);
        }
    };

    private void pollOnce() {
        int st = nState();
        boolean menuMain = (st & BIT_MENU_MAIN) != 0;
        boolean pause = (st & BIT_PAUSE) != 0;
        boolean started = (st & BIT_STARTED) != 0;
        boolean dead = (st & BIT_DEAD) != 0;
        boolean endings = (st & BIT_ENDINGS) != 0;

        boolean inMainMenu = menuMain && !started;
        boolean showMenuButton = !panelOpen && (inMainMenu || pause);
        boolean inGame = started && !menuMain && !pause && !endings && !dead;

        menuButton.setVisibility(showMenuButton ? View.VISIBLE : View.GONE);

        boolean showIngame = !panelOpen && inGame && prefs.getBoolean("ingame_buttons", true);
        restartButton.setVisibility(showIngame ? View.VISIBLE : View.GONE);

        boolean showTimer = showIngame && prefs.getBoolean("timer_enabled", true);
        timerLabel.setVisibility(showTimer ? View.VISIBLE : View.GONE);

        // View-bobbing toggle (native zeroes HeadBob amplitudes; resend ~1Hz
        // so freshly loaded scenes get zeroed too, restore once when turned off).
        boolean noBob = prefs.getBoolean("no_bob", false);
        long nowMs = SystemClock.elapsedRealtime();
        if (noBob && nowMs - lastBobMs > 1000) {
            if (nNoBob(true)) { lastBobMs = nowMs; lastNoBobSent = true; }
        }
        if (!noBob && lastNoBobSent) {
            nNoBob(false);
            lastNoBobSent = false;
        }

        // Ads suppression (house promo / interstitial / banner) ~1Hz.
        if (nowMs - lastAdsMs > 1000) {
            nSuppressAds();
            lastAdsMs = nowMs;
        }

        // Apply the selected item preset on fresh-scene edges (native applies
        // once per scene: main-menu appearance or run start).
        if ((inMainMenu && !prevInMainMenuState) || (inGame && !prevInGame)) {
            nApplyPreset(currentSelectedPreset(), currentCustomJson());
        }

        // FPS unlock once native side is ready.
        if (!fpsApplied && prefs.getBoolean("fps240", true) && nIsReady()) {
            if (nSetFps(240)) fpsApplied = true;
        }

        // Timer start/stop + PB.
        if (inGame && !prevInGame && !timerRunning && !runEnded) {
            timerRunning = true;
            runStartMs = SystemClock.elapsedRealtime();
        }
        if (endings && timerRunning) {
            long ms = SystemClock.elapsedRealtime() - runStartMs;
            timerRunning = false;
            runEnded = true;
            long best = prefs.getLong("best_ms", Long.MAX_VALUE);
            prefs.edit()
                    .putLong("last_ms", ms)
                    .putLong("best_ms", Math.min(best, ms))
                    .apply();
        }
        if (inMainMenu) {
            runEnded = false;
            timerRunning = false;
        }
        prevInGame = inGame;
        prevInMainMenuState = inMainMenu;

        // Practice: auto instant-restart on catch/death.
        if (prefs.getBoolean("practice", false) && dead && !prevDead && (started || prevInGame)) {
            doRestart(true);
        }
        prevDead = dead;

        // Timer texts.
        long shownMs = timerRunning ? (SystemClock.elapsedRealtime() - runStartMs)
                : prefs.getLong("last_ms", -1);
        String timeText = shownMs >= 0 ? formatTime(shownMs) : "0:00.000";
        timerLabel.setText(timeText);

        long best = prefs.getLong("best_ms", -1);
        long last = prefs.getLong("last_ms", -1);
        panelTimerLabel.setText("Time: " + timeText
                + "   Best: " + (best >= 0 ? formatTime(best) : "—")
                + "   Last: " + (last >= 0 ? formatTime(last) : "—"));
    }

    static String formatTime(long ms) {
        long minutes = ms / 60000;
        long seconds = (ms / 1000) % 60;
        long millis = ms % 1000;
        return String.format("%d:%02d.%03d", minutes, seconds, millis);
    }
}
