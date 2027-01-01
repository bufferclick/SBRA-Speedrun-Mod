package com.sbramod;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The mobile copy of the PC speedrun menu: same window chrome (black panel,
 * white hairline, title + version in the header, a tab row under it) and the
 * same tab names, scaled down to a phone screen. Every row is a real framework
 * view so text entry, spinners and scrolling behave natively.
 *
 * The panel talks to the game through {@link Host}; the CI UI-preview activity
 * passes a host that only keeps preferences, which is what lets the menu be
 * screenshotted and recorded without booting the game.
 */
public class SpeedrunMenuPanel extends LinearLayout {

    private static final String TAG = "SBRA-MOD";

    /** Matches the PC tool's tab strip (minus the ffmpeg-only Recordings tab). */
    static final String[] TABS = {"Run", "Controls", "Presets", "Practice", "Settings"};

    /** Everything the panel needs from the game (or from the preview harness). */
    public interface Host {
        SharedPreferences prefs();

        void restart(boolean fromPractice);

        /** Current item layout as preset JSON, or null when no scene is loaded. */
        String capturePresetJson();

        /** Called whenever the selected preset / custom JSON changes. */
        void presetChanged(String selected, String customJson);

        /** One line of run status: times, best, last. */
        String statusLine();

        /** Version + bridge state, shown in the header and the info card. */
        String versionLine();

        /**
         * The mod's own recent log lines. A phone user has no adb, so the menu is
         * the only place a crash report can be read from; the same lines are also
         * written to Android/data/<package>/files/sbramod-log.txt.
         */
        String recentLog();

        /** Forget the saved drag positions of the overlay buttons. */
        void resetLayout();

        void toast(String text);

        /** Hide the panel (× button / Close). */
        void closePanel();
    }

    private final Context ctx;
    private final SharedPreferences prefs;
    private final Host host;

    private final Button[] tabButtons = new Button[TABS.length];
    private final LinearLayout[] bodies = new LinearLayout[TABS.length];
    private final FrameLayout bodyStack;
    private TextView versionText;
    private TextView statusBar;
    private TextView runTime;
    private TextView infoText;
    private TextView splitsText;
    private Button bestButton;
    private Button wipeButton;
    private String pendingKey;

    // Presets tab
    private Spinner presetSpinner;
    private Spinner globalVariationSpinner;
    private EditText presetNameField;
    private EditText presetJsonField;
    private TextView presetStatus;
    private LinearLayout positionsBox;
    private boolean positionsOpen;

    private int tab;

    public SpeedrunMenuPanel(Context c, Host h) {
        super(c);
        ctx = c;
        host = h;
        prefs = h.prefs();

        setOrientation(VERTICAL);
        setBackground(PcStyle.panelBackground(c));
        int pad = (int) PcStyle.dp(c, 12f);
        setPadding(pad, pad, pad, pad);
        setClickable(true);

        buildHeader();
        buildTabRow();

        ScrollView scroll = new ScrollView(c);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollLp.topMargin = (int) PcStyle.dp(c, 8f);
        scroll.setLayoutParams(scrollLp);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        bodyStack = new FrameLayout(c);
        scroll.addView(bodyStack);
        addView(scroll);

        for (int i = 0; i < TABS.length; i++) {
            LinearLayout body = new LinearLayout(c);
            body.setOrientation(VERTICAL);
            body.setVisibility(i == 0 ? VISIBLE : GONE);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bodyStack.addView(body, lp);
            bodies[i] = body;
        }

        buildRunTab(bodies[0]);
        buildControlsTab(bodies[1]);
        buildPresetsTab(bodies[2]);
        buildPracticeTab(bodies[3]);
        buildSettingsTab(bodies[4]);

        selectTab(0);
        refresh();
    }

    // ---------- chrome ----------

    private void buildHeader() {
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        addView(header, PcStyle.wrap());

        TextView title = PcStyle.label(ctx, "Schoolboy Speedrun Tool", 14f, PcStyle.TEXT, true);
        header.addView(title, PcStyle.fill(1f));

        // The version in the header is the "is my mod loaded" indicator,
        // exactly as on PC.
        versionText = PcStyle.mono(ctx, host.versionLine(), 11f, PcStyle.DIM);
        LinearLayout.LayoutParams vl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vl.rightMargin = (int) PcStyle.dp(ctx, 8f);
        header.addView(versionText, vl);

        Button close = PcStyle.button(ctx, "\u00d7", 15f);
        close.setPadding((int) PcStyle.dp(ctx, 10f), 0, (int) PcStyle.dp(ctx, 10f), 0);
        close.setOnClickListener(v -> host.closePanel());
        header.addView(close);

        View divider = new View(ctx);
        divider.setBackgroundColor(PcStyle.OUTLINE);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) Math.max(1f, PcStyle.dp(ctx, 1f)));
        dl.topMargin = (int) PcStyle.dp(ctx, 8f);
        addView(divider, dl);
    }

    private void buildTabRow() {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) PcStyle.dp(ctx, 8f);
        row.setLayoutParams(lp);
        for (int i = 0; i < TABS.length; i++) {
            final int index = i;
            Button b = PcStyle.button(ctx, TABS[i], 12f);
            LinearLayout.LayoutParams blp = PcStyle.fill(1f);
            if (i > 0) blp.leftMargin = (int) PcStyle.dp(ctx, 4f);
            b.setLayoutParams(blp);
            b.setPadding(0, (int) PcStyle.dp(ctx, 6f), 0, (int) PcStyle.dp(ctx, 6f));
            b.setSingleLine(true);
            b.setOnClickListener(v -> selectTab(index));
            row.addView(b);
            tabButtons[i] = b;
        }
        addView(row);

        statusBar = PcStyle.mono(ctx, host.statusLine(), 11f, PcStyle.DIM);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sl.topMargin = (int) PcStyle.dp(ctx, 6f);
        statusBar.setLayoutParams(sl);
        addView(statusBar);
    }

    void selectTab(int index) {
        if (index < 0 || index >= TABS.length) return;
        tab = index;
        for (int i = 0; i < TABS.length; i++) {
            boolean active = i == index;
            tabButtons[i].setBackground(PcStyle.tabBackground(ctx, active));
            tabButtons[i].setTextColor(active ? 0xFF000000 : PcStyle.TEXT);
            bodies[i].setVisibility(active ? VISIBLE : GONE);
        }
        Log.i(TAG, "panel tab=" + TABS[index]);
        post(this::logControls);
    }

    int currentTab() {
        return tab;
    }


    // ---------- Run ----------

    private void buildRunTab(LinearLayout body) {
        LinearLayout card = PcStyle.card(body, ctx, "Run");
        runTime = PcStyle.mono(ctx, "0:00.000", 26f, PcStyle.TEXT);
        runTime.setGravity(Gravity.CENTER);
        int vpad = (int) PcStyle.dp(ctx, 6f);
        runTime.setPadding(0, vpad, 0, vpad);
        card.addView(runTime);
        card.addView(PcStyle.note(ctx, "Timer runs from the moment you start moving and stops at the finish."));

        Button restart = PcStyle.primaryButton(ctx, "Restart now", 13f);
        LinearLayout.LayoutParams rl = PcStyle.wrap();
        rl.topMargin = (int) PcStyle.dp(ctx, 8f);
        restart.setLayoutParams(rl);
        restart.setOnClickListener(v -> {
            host.restart(false);
            refresh();
        });
        card.addView(restart);

        LinearLayout second = PcStyle.row(card, ctx);
        Button preset = PcStyle.button(ctx, "Restart with this preset", 12f);
        preset.setOnClickListener(v -> {
            host.presetChanged(currentSelected(), jsonOrEmpty());
            host.restart(false);
            setPresetStatus("Preset applied — restarting.");
        });
        second.addView(preset, PcStyle.fill(1f));
    }

    // ---------- Controls ----------

    private void buildControlsTab(LinearLayout body) {
        LinearLayout card = PcStyle.card(body, ctx, "Overlay");
        PcStyle.toggle(ctx, card, "Show run timer", prefs, "timer_enabled", true, null);
        PcStyle.toggle(ctx, card, "Show in-game restart button", prefs, "ingame_buttons", true, null);
        PcStyle.toggle(ctx, card, "SRC button visible in menus", prefs, "menu_button", true, null);
        PcStyle.toggle(ctx, card, "Show SRC button when the game state can't be read",
                prefs, "force_visible", true, null);
        card.addView(PcStyle.note(ctx,
                "Drag any overlay button where you want — the position is remembered. "
              + "The last option keeps the menu reachable on devices where the game's "
              + "scene state cannot be read; turn it off once the header says 'bridge ok' "
              + "and you want the button hidden during runs only."));

        LinearLayout card2 = PcStyle.card(body, ctx, "Game");
        PcStyle.toggle(ctx, card2, "Safe mode (do not modify the game)", prefs, "safe_mode", true, null);
        card2.addView(PcStyle.note(ctx,
                "On by default since b8: the overlay and the menu work, but nothing is written "
              + "into the game. If the game crashes a few seconds after the loading screen, leave "
              + "this on and turn the options below on one at a time to find the one your device "
              + "does not like. The Settings tab shows what the mod did last."));
        PcStyle.toggle(ctx, card2, "Disable view bobbing", prefs, "no_bob", false, null);
        PcStyle.toggle(ctx, card2, "Unlock frame rate (240)", prefs, "fps240", true, null);
        PcStyle.toggle(ctx, card2, "Disable ads", prefs, "no_ads", true, null);
        card2.addView(PcStyle.note(ctx,
                "Bobbing and ad suppression are re-applied once per second so freshly loaded scenes are covered."));
    }

    // ---------- Presets ----------

    private void buildPresetsTab(LinearLayout body) {
        LinearLayout card = PcStyle.card(body, ctx, "Item presets");
        presetSpinner = new Spinner(ctx);
        presetSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                String sel = String.valueOf(parent.getItemAtPosition(pos));
                prefs.edit().putString("selected_preset", sel).apply();
                if (sel.startsWith("custom:") && presetNameField != null && presetJsonField != null) {
                    String name = sel.substring("custom:".length());
                    presetNameField.setText(name);
                    presetJsonField.setText(prefs.getString("custom_preset_" + name, templateJson(name, "VarA")));
                    rebuildPositionsEditor();
                }
                setPresetStatus("Selected: " + sel + " (applies on the next restart)");
                host.presetChanged(sel, jsonOrEmpty());
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        });
        card.addView(presetSpinner);

        LinearLayout btnRow = PcStyle.row(card, ctx);
        Button capture = PcStyle.button(ctx, "Capture layout", 12f);
        capture.setOnClickListener(v -> {
            String json = host.capturePresetJson();
            if (json != null && json.length() > 0) {
                presetJsonField.setText(json);
                rebuildPositionsEditor();
                setPresetStatus("Captured the current scene layout.");
            } else {
                setPresetStatus("Capture failed — pause during a run, then capture.");
            }
        });
        Button save = PcStyle.button(ctx, "Save JSON preset", 12f);
        save.setOnClickListener(v -> savePresetFromEditor());
        btnRow.addView(capture, PcStyle.fill(1f));
        btnRow.addView(save, PcStyle.fill(1f));

        presetStatus = PcStyle.note(ctx, "Same JSON format as the PC presets.");
        card.addView(presetStatus);

        LinearLayout editor = PcStyle.card(body, ctx, "Preset editor");
        presetNameField = PcStyle.field(ctx, "Preset name", 13f, false);
        presetNameField.setSingleLine(true);
        editor.addView(presetNameField);

        globalVariationSpinner = new Spinner(ctx);
        ArrayAdapter<String> gvAdapter = new ArrayAdapter<>(ctx,
                android.R.layout.simple_spinner_item,
                new String[]{"VarA", "VarB", "VarC", "VarD", "VarE", "Random"});
        gvAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        globalVariationSpinner.setAdapter(gvAdapter);
        globalVariationSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                updateJsonGlobalVariation(String.valueOf(parent.getItemAtPosition(pos)));
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        });
        editor.addView(PcStyle.note(ctx, "Global variation (used when a spawner has no custom entry)"));
        editor.addView(globalVariationSpinner);

        presetJsonField = PcStyle.field(ctx, "{ }", 11f, true);
        presetJsonField.setMinLines(6);
        presetJsonField.setGravity(Gravity.TOP | Gravity.START);
        LinearLayout.LayoutParams jl = PcStyle.wrap();
        jl.topMargin = (int) PcStyle.dp(ctx, 6f);
        presetJsonField.setLayoutParams(jl);
        editor.addView(presetJsonField);

        String initSel = currentSelected();
        if (initSel.startsWith("custom:")) {
            String nm = initSel.substring("custom:".length());
            presetNameField.setText(nm);
            presetJsonField.setText(prefs.getString("custom_preset_" + nm, templateJson(nm, "VarA")));
        } else {
            presetNameField.setText("MyPreset");
            presetJsonField.setText(templateJson("MyPreset", initSel.startsWith("Var") ? initSel : "VarA"));
        }

        Button positionsToggle = PcStyle.button(ctx, "Edit item positions", 12f);
        positionsToggle.setOnClickListener(v -> {
            positionsOpen = !positionsOpen;
            rebuildPositionsEditor();
        });
        LinearLayout.LayoutParams pl = PcStyle.wrap();
        pl.topMargin = (int) PcStyle.dp(ctx, 8f);
        positionsToggle.setLayoutParams(pl);
        editor.addView(positionsToggle);

        positionsBox = new LinearLayout(ctx);
        positionsBox.setOrientation(VERTICAL);
        positionsBox.setVisibility(GONE);
        editor.addView(positionsBox);

        refreshPresetEntries();
    }

    // ---------- Practice ----------

    private void buildPracticeTab(LinearLayout body) {
        LinearLayout card = PcStyle.card(body, ctx, "Practice mode");
        PcStyle.toggle(ctx, card, "Auto-restart when caught", prefs, "practice", false, null);
        PcStyle.toggle(ctx, card, "Restart again after finishing", prefs, "practice_auto_next", false, null);
        card.addView(PcStyle.note(ctx,
                "A practice restart keeps the same difficulty, preset and gate code — it goes straight back into the run, no loading bar and no intro."));

        LinearLayout card2 = PcStyle.card(body, ctx, "Splits");
        splitsText = PcStyle.mono(ctx, "Best: —   Last: —", 13f, PcStyle.TEXT);
        card2.addView(splitsText);
        card2.addView(PcStyle.note(ctx, "Best is kept on this device. Clearing mod data in Settings wipes it."));
    }

    // ---------- Settings ----------

    private void buildSettingsTab(LinearLayout body) {
        LinearLayout card = PcStyle.card(body, ctx, "Mod data");
        infoText = PcStyle.mono(ctx, "…", 12f, PcStyle.DIM);
        card.addView(infoText);

        Button resetPos = PcStyle.button(ctx, "Reset button positions", 12f);
        resetPos.setOnClickListener(v -> {
            host.resetLayout();
            host.toast("Overlay positions reset.");
        });
        LinearLayout.LayoutParams rl = PcStyle.wrap();
        rl.topMargin = (int) PcStyle.dp(ctx, 8f);
        resetPos.setLayoutParams(rl);
        card.addView(resetPos);

        bestButton = PcStyle.button(ctx, "Clear best time", 12f);
        armConfirm(bestButton, "best", "Clear best time", "clear best time?");
        LinearLayout.LayoutParams bl = PcStyle.wrap();
        bl.topMargin = (int) PcStyle.dp(ctx, 6f);
        bestButton.setLayoutParams(bl);
        card.addView(bestButton);

        wipeButton = PcStyle.button(ctx, "Erase all mod data", 12f);
        armConfirm(wipeButton, "all", "Erase all mod data", "erase ALL mod data?");
        LinearLayout.LayoutParams wl = PcStyle.wrap();
        wl.topMargin = (int) PcStyle.dp(ctx, 6f);
        wipeButton.setLayoutParams(wl);
        card.addView(wipeButton);

        LinearLayout card2 = PcStyle.card(body, ctx, "About");
        card2.addView(PcStyle.note(ctx,
                "Mobile port of the PC Schoolboy Speedrun Tool. The menu, presets and restart behaviour match the PC build; run recordings (ffmpeg) stay on PC."));
        // What the mod has been doing, on screen: the only crash report a phone
        // user can produce without a cable.
        String recent = host.recentLog();
        if (recent != null && !recent.isEmpty()) {
            card2.addView(PcStyle.mono(ctx, recent, 9f, PcStyle.DIM));
            card2.addView(PcStyle.note(ctx,
                    "Same text in a file: Android/data/<game package>/files/sbramod-log.txt"));
        }
    }

    /**
     * Destructive actions need a second tap on the same button, the same rule
     * as the PC menu. Any other arming cancels a pending confirmation.
     */
    private void armConfirm(final Button b, final String key, final String label, final String question) {
        b.setOnClickListener(v -> {
            if (key.equals(pendingKey)) {
                pendingKey = null;
                b.setText(label);
                runDestructive(key);
                return;
            }
            disarm();
            pendingKey = key;
            b.setText("Tap again: " + question);
            postDelayed(() -> {
                if (key.equals(pendingKey)) {
                    pendingKey = null;
                    b.setText(label);
                }
            }, 4000);
        });
    }

    private void disarm() {
        pendingKey = null;
        if (bestButton != null) bestButton.setText("Clear best time");
        if (wipeButton != null) wipeButton.setText("Erase all mod data");
    }

    private void runDestructive(String key) {
        if ("all".equals(key)) {
            SharedPreferences.Editor e = prefs.edit();
            for (String k : new ArrayList<>(prefs.getAll().keySet())) e.remove(k);
            e.apply();
            host.resetLayout();
            refreshPresetEntries();
            host.toast("Mod data erased.");
        } else {
            prefs.edit().remove("best_ms").remove("last_ms").apply();
            host.toast("Best time cleared.");
        }
        refresh();
    }

    // ---------- preset model ----------

    private String currentSelected() {
        String sel = prefs.getString("selected_preset", null);
        if (sel == null) sel = prefs.getString("preset", "VarA");
        if (sel == null || sel.isEmpty()) sel = "VarA";
        return sel;
    }

    private String jsonOrEmpty() {
        String sel = currentSelected();
        if (sel.startsWith("custom:")) {
            return prefs.getString("custom_preset_" + sel.substring("custom:".length()), "");
        }
        return "";
    }

    private List<String> buildPresetEntries() {
        List<String> list = new ArrayList<>();
        list.add("Random");
        list.add("VarA");
        list.add("VarB");
        list.add("VarC");
        list.add("VarD");
        list.add("VarE");
        List<String> customs = new ArrayList<>();
        for (String k : prefs.getAll().keySet()) {
            if (k.startsWith("custom_preset_")) customs.add(k.substring("custom_preset_".length()));
        }
        Collections.sort(customs);
        for (String x : customs) list.add("custom:" + x);
        return list;
    }

    private void refreshPresetEntries() {
        if (presetSpinner == null) return;
        List<String> entries = buildPresetEntries();
        ArrayAdapter<String> ad = new ArrayAdapter<>(ctx,
                android.R.layout.simple_spinner_item, entries);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        presetSpinner.setAdapter(ad);
        presetSpinner.setSelection(Math.max(0, entries.indexOf(currentSelected())));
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
            host.presetChanged("custom:" + name, clean);
        } catch (Exception e) {
            setPresetStatus("Invalid JSON: " + e.getMessage());
        }
    }

    private void writeJsonBack(JSONObject root) {
        try {
            if (presetJsonField != null) presetJsonField.setText(root.toString(2));
        } catch (Exception ignored) { }
    }

    private Button stepButton(String text) {
        Button b = PcStyle.button(ctx, text, 12f);
        b.setPadding((int) PcStyle.dp(ctx, 10f), 0, (int) PcStyle.dp(ctx, 10f), 0);
        return b;
    }

    private int parseIdx(TextView tv) {
        try {
            return Integer.parseInt(tv.getText().toString().trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private void addPositionRows(final JSONObject root, String arrKey, String label) {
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

            LinearLayout row = PcStyle.row(positionsBox, ctx);
            TextView nameTv = PcStyle.label(ctx, label + " " + shortKey, 11f, PcStyle.TEXT, false);
            nameTv.setMaxWidth((int) PcStyle.dp(ctx, 150f));
            nameTv.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            nameTv.setSingleLine(true);

            final TextView idxTv = PcStyle.mono(ctx, String.valueOf(idx), 14f, PcStyle.TEXT);
            idxTv.setGravity(Gravity.CENTER);
            idxTv.setMinWidth((int) PcStyle.dp(ctx, 34f));

            Button minus = stepButton("−");
            Button plus = stepButton("+");
            minus.setOnClickListener(v -> {
                int ni = Math.max(0, parseIdx(idxTv) - 1);
                try {
                    entryF.put("index", ni);
                } catch (Exception ignored) { }
                idxTv.setText(String.valueOf(ni));
                writeJsonBack(root);
            });
            plus.setOnClickListener(v -> {
                int ni = parseIdx(idxTv) + 1;
                try {
                    entryF.put("index", ni);
                } catch (Exception ignored) { }
                idxTv.setText(String.valueOf(ni));
                writeJsonBack(root);
            });

            row.addView(nameTv, PcStyle.fill(1f));
            row.addView(idxTv);
            row.addView(minus);
            row.addView(plus);
            positionsBox.addView(row);
        }
    }

    private void rebuildPositionsEditor() {
        if (positionsBox == null || presetJsonField == null) return;
        positionsBox.removeAllViews();
        if (!positionsOpen) {
            positionsBox.setVisibility(GONE);
            return;
        }
        positionsBox.setVisibility(VISIBLE);
        try {
            JSONObject root = new JSONObject(presetJsonField.getText().toString());
            addPositionRows(root, "randomSpawns", "RND");
            addPositionRows(root, "localSpawns", "LOC");
            if (positionsBox.getChildCount() == 0) {
                positionsBox.addView(PcStyle.note(ctx, "No spawn entries — tap Capture layout first."));
            }
        } catch (Exception e) {
            setPresetStatus("Cannot parse JSON for positions: " + e.getMessage());
        }
    }

    // ---------- live updates ----------

    /** Called from the overlay poll: refresh the read-outs and sync toggles. */
    public void refresh() {
        String status = host.statusLine();
        if (status != null && status.length() > 0) {
            String time = pick(status, "Time: ");
            String best = pick(status, "Best: ");
            String last = pick(status, "Last: ");
            if (statusBar != null) statusBar.setText("Time " + time + "   Best " + best + "   Last " + last);
            if (runTime != null) runTime.setText(time);
            if (splitsText != null) splitsText.setText("Best  " + best + "     Last  " + last);
        }
        if (versionText != null) versionText.setText(host.versionLine());
        if (infoText != null) infoText.setText(host.versionLine());
    }

    /** Pull one value out of the host's "Time: x   Best: y   Last: z" line. */
    private static String pick(String line, String key) {
        int i = line.indexOf(key);
        if (i < 0) return "\u2014";
        int j = line.indexOf("   ", i + key.length());
        return (j < 0 ? line.substring(i + key.length()) : line.substring(i + key.length(), j)).trim();
    }

    /** Which tab body is showing (used by the CI harness). */
    public String tabName() {
        return TABS[tab];
    }

    /** Select a tab by name, for the CI harness. */
    public boolean selectTabByName(String name) {
        for (int i = 0; i < TABS.length; i++) {
            if (TABS[i].equalsIgnoreCase(name)) {
                selectTab(i);
                return true;
            }
        }
        return false;
    }

    /**
     * Log every tappable coordinate in raw screen pixels so the GitHub Actions
     * emulator test can drive the menu without guessing positions.
     */
    public void logTaps() {
        int[] loc = new int[2];
        for (int i = 0; i < tabButtons.length; i++) {
            Button b = tabButtons[i];
            b.getLocationOnScreen(loc);
            Log.i(TAG, "tap tab " + TABS[i] + " "
                    + (loc[0] + b.getWidth() / 2) + " " + (loc[1] + b.getHeight() / 2));
        }
        getLocationOnScreen(loc);
        Log.i(TAG, "panel bounds " + loc[0] + " " + loc[1] + " "
                + (loc[0] + getWidth()) + " " + (loc[1] + getHeight()));
        logControls();
    }

    /**
     * Log the centre of every visible control in the current tab, named by a
     * slug of its label ("tap ctl erase-all-mod-data 360 980"). The CI test
     * taps real coordinates instead of guessing them.
     */
    public void logControls() {
        logControlsIn(this, 0);
    }

    private void logControlsIn(View v, int depth) {
        if (depth > 8 || v.getVisibility() != VISIBLE || !v.isEnabled()) return;
        if (v instanceof Button) {
            String name = slug(((Button) v).getText().toString().trim());
            if (name.length() > 1) {
                int[] p = new int[2];
                v.getLocationOnScreen(p);
                Log.i(TAG, "tap ctl " + name + " "
                        + (p[0] + v.getWidth() / 2) + " " + (p[1] + v.getHeight() / 2));
                // Full rect too: CI measures the pixels inside the toggle's box
                // to prove the checked state is actually painted.
                Log.i(TAG, "rect ctl " + name + " " + p[0] + " " + p[1] + " "
                        + (p[0] + v.getWidth()) + " " + (p[1] + v.getHeight()));
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                logControlsIn(g.getChildAt(i), depth + 1);
            }
        }
    }

    private static String slug(String text) {
        return text.toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
    }

    void setRunningTime(String text) {
        if (runTime != null) runTime.setText(text);
    }

    /**
     * Size a child to a fraction of its host and keep it centred. Re-applied on
     * every re-layout, so rotating the phone (the game is landscape, the AVD is
     * portrait) cannot leave the panel taller than the screen.
     */
    public static void fit(final ViewGroup host, final View child,
                           final float widthRatio, final float heightRatio, final float maxWidthDp) {
        Runnable apply = () -> {
            int w = host.getWidth();
            int h = host.getHeight();
            if (w <= 0 || h <= 0) return;
            ViewGroup.LayoutParams raw = child.getLayoutParams();
            if (!(raw instanceof FrameLayout.LayoutParams)) return;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) raw;
            float density = host.getContext().getResources().getDisplayMetrics().density;
            int pw = Math.min((int) (w * widthRatio), (int) (maxWidthDp * density));
            int ph = (int) (h * heightRatio);
            if (lp.width != pw || lp.height != ph) {
                lp.width = pw;
                lp.height = ph;
                lp.gravity = Gravity.CENTER;
                child.setLayoutParams(lp);
            }
        };
        host.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> apply.run());
        host.post(apply);
    }
}
