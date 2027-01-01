package com.sbramod;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Mobile overlay for the Schoolboy Speedrun Tool (port of the PC mod).
 *
 * - A black circle button with a white outline reading "SRC". It is ONLY
 *   visible in the main menu or the pause menu, never during gameplay, it is
 *   draggable and its position is remembered.
 * - Tapping it opens {@link SpeedrunMenuPanel}: the PC menu's window chrome and
 *   tabs, scaled down to the phone screen.
 * - While playing: on-screen timer + Restart, freely draggable.
 *
 * Game state comes from the native library (libsbramod.so), which reads the
 * IL2CPP game objects. The native methods must stay declared on this class:
 * mod.cpp exports Java_com_sbramod_ModMenu_*.
 */
public class ModMenu implements SpeedrunMenuPanel.Host {

    private static final String TAG = "SBRA-MOD";

    /** Keep in step with the PC companion plugin (pcmod/src/SpeedrunExtras.cs). */
    // Read by the preview harness too: the header line is the player's "is my mod
    // loaded, which build" indicator, so it must not be duplicated anywhere.
    public static final String MOD_VERSION = "3.3.0";
    public static final int MOBILE_BUILD = 9;

    // UI state bits returned by nativeGetUiState()
    private static final int BIT_MENU_MAIN = 1;
    private static final int BIT_PAUSE = 2;
    private static final int BIT_STARTED = 4;
    private static final int BIT_DEAD = 8;
    private static final int BIT_ENDINGS = 16;

    /**
     * Last few lines of what the mod did, kept so the menu can show them: a phone
     * user cannot run adb logcat, but they can screenshot the Settings tab or send
     * the file in Android/data/<pkg>/files/sbramod-log.txt. Native SIGSEGVs are not
     * catchable, so the tail doubles as the "last thing before the crash" record.
     */
    private static final java.util.ArrayDeque<String> LOG = new java.util.ArrayDeque<>();
    private static int logSeq = 0;
    private static java.io.File logFile;

    static void logm(String msg) {
        Log.i(TAG, msg);
        synchronized (LOG) {
            LOG.addLast(String.format(java.util.Locale.ROOT, "%02d %s", ++logSeq, msg));
            while (LOG.size() > 60) LOG.pollFirst();
        }
        flushLog();
    }

    /** Append the log to the on-device file (best effort, never throws). */
    private static void flushLog() {
        java.io.File f = logFile;
        if (f == null) return;
        try (java.io.PrintWriter pw = new java.io.PrintWriter(f)) {
            synchronized (LOG) {
                for (String line : LOG) pw.println(line);
            }
        } catch (Throwable ignored) {
        }
    }

    static String recentLog(int lines) {
        StringBuilder sb = new StringBuilder();
        synchronized (LOG) {
            int skip = Math.max(0, LOG.size() - lines);
            int i = 0;
            for (String line : LOG) {
                if (i++ < skip) continue;
                sb.append(line).append('\n');
            }
        }
        return sb.toString().trim();
    }

    private static boolean nativeLoaded = false;
    private static boolean nativeLoadAttempted = false;

    /**
     * Load the native library lazily (first poll, ~1.5s after launch) instead
     * of from <clinit> during Activity.onCreate. Loading there raced Unity's
     * own native/IL2CPP startup and could kill the process before the menu.
     */
    /** Why the bridge is missing, so the panel can say something useful. */
    private static String nativeLoadNote = "not attempted";

    private static void ensureNativeLoaded() {
        if (nativeLoaded || nativeLoadAttempted) return;
        nativeLoadAttempted = true;
        String err = "";
        try {
            System.loadLibrary("sbramod");
            nativeLoaded = true;
            nativeLoadNote = "loadLibrary";
            return;
        } catch (Throwable t) {
            err = t.toString();
        }
        // loadLibrary relies on the linker's namespace for the APK's lib dir. On a
        // 16 KB-page device (Android 15/16) an embedded .so that is only 4 KB
        // aligned fails here even though the file is present, so retry by absolute
        // path from the installed native library dir before giving up.
        try {
            ModMenu self = instance;
            if (self != null) {
                String dir = self.activity.getApplicationInfo().nativeLibraryDir;
                String path = dir + "/libsbramod.so";
                if (new java.io.File(path).canRead()) {
                    System.load(path);
                    nativeLoaded = true;
                    nativeLoadNote = "System.load(" + path + ")";
                    logm("native bridge loaded by path after loadLibrary failed: " + err);
                    return;
                }
            }
        } catch (Throwable t2) {
            err = err + " / path: " + t2;
        }
        nativeLoaded = false;
        nativeLoadNote = err;
        logm("WARN native bridge did NOT load: " + err);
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
    private MenuCircleButton menuButton;
    private Button restartButton;
    private TextView timerLabel;
    private View panelScrim;
    private SpeedrunMenuPanel panel;

    private boolean lastNoBobSent = false;
    private boolean lastAdsSent = false;
    private boolean lastEditLogged = false;
    private long lastBobMs = 0;
    private long lastAdsMs = 0;
    private long lastStateLogMs = 0;
    private boolean prevInMainMenuState = false;

    private boolean panelOpen = false;
    private boolean fpsApplied = false;
    private boolean timerRunning = false;
    private boolean runEnded = false;
    private boolean prevInGame = false;
    private boolean prevDead = false;
    private boolean prevEndings = false;
    private boolean menuButtonShown = false;
    private boolean buildScheduled = false;
    private boolean overlayBuilt = false;
    private boolean bridgeGaveUp = false;
    private boolean bridgeReady = false;
    private long lastReadyProbeMs = 0;
    /**
     * True once the bridge has reported *anything* about the scene. The whole
     * visibility rule below hangs on this: hiding the menu entry needs positive
     * proof of gameplay, never the absence of an answer.
     */
    private boolean stateEverSeen = false;
    private int lastStateBits = 0;
    private long hiddenSinceMs = 0;
    private long builtAtMs = 0;
    private long runStartMs = 0;

    private ModMenu(Activity activity) {
        this.activity = activity;
        this.prefs = activity.getSharedPreferences("sbramod", Context.MODE_PRIVATE);
    }

    /**
     * Emergency off switch that works without the menu ever appearing: create the
     * file Android/data/com.sbramobile.schoolboy.runaway/files/sbramod.off (any
     * file manager can do it, no cable needed) and the mod does absolutely nothing
     * — no overlay, no System.loadLibrary, no IL2CPP call. That leaves a build
     * whose only difference from the store APK is the merged splits and the
     * signature, which is how you tell "the mod crashes the game" apart from
     * "the repackaged APK cannot run".
     */
    private static boolean switchedOff(Activity a) {
        try {
            java.io.File dir = a.getExternalFilesDir(null);
            return dir != null && new java.io.File(dir, "sbramod.off").exists();
        } catch (Throwable t) {
            return false;
        }
    }

    /** Called from UnityPlayerActivity.onCreate (patched in by the build pipeline). */
    public static void attach(Activity activity) {
        if (switchedOff(activity)) {
            Log.w(TAG, "sbramod.off present — mod disabled, the game runs untouched");
            return;
        }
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
                    // Safe mode: never even dlopen the bridge. Loading libil2cpp
                    // symbols is itself native traffic, and the point of safe mode
                    // is a build that cannot fault inside the game.
                    if (!self.prefs.getBoolean("safe_mode", true)) ensureNativeLoaded();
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

    private void buildAndShow() {
        overlayBuilt = true;
        builtAtMs = SystemClock.elapsedRealtime();
        try {
            java.io.File dir = activity.getExternalFilesDir(null);
            if (dir != null) logFile = new java.io.File(dir, "sbramod-log.txt");
        } catch (Throwable ignored) {
        }
        // A Java-level crash would otherwise vanish; a native one still leaves the
        // file tail above it.
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                logm("UNCAUGHT " + e.getClass().getSimpleName() + ": " + e.getMessage());
                flushLog();
            } catch (Throwable ignored) {
            }
        });
        logm("overlay built pid=" + android.os.Process.myPid());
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

        // --- SRC circle: black fill, white outline, draggable, menus only ---
        menuButton = new MenuCircleButton(activity);
        menuButton.setLabel("SRC");
        menuButton.setOnClickListener(v -> setPanelOpen(true));
        menuButton.setVisibility(View.GONE);
        attachDraggable(menuButton, "menu_pos", Gravity.TOP | Gravity.END, (int) dp(16), (int) dp(16));
        FrameLayout.LayoutParams mlp = (FrameLayout.LayoutParams) menuButton.getLayoutParams();
        // 66 dp was a big black disc sitting over the game's own menu. The view
        // stays 52 dp so the tap target is still comfortable, while
        // MenuCircleButton draws the disc inside that box (~44 dp visual).
        mlp.width = mlp.height = (int) dp(52);
        menuButton.setLayoutParams(mlp);

        // Dim the scene and swallow taps while the menu is up, like the PC window.
        panelScrim = new View(activity);
        panelScrim.setBackgroundColor(0x99000000);
        panelScrim.setClickable(true);
        panelScrim.setOnClickListener(v -> setPanelOpen(false));
        panelScrim.setVisibility(View.GONE);
        root.addView(panelScrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        panel = new SpeedrunMenuPanel(activity, this);
        panel.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER));
        panel.setVisibility(View.GONE);
        root.addView(panel);
        SpeedrunMenuPanel.fit(root, panel, 0.94f, 0.86f, 620f);

        // position anything with saved coords once sizes are known
        root.post(() -> {
            applySavedPos(timerLabel, "timer_pos");
            applySavedPos(restartButton, "restart_pos");
            applySavedPos(menuButton, "menu_pos");
            logm("overlay built screen=" + root.getWidth() + "x" + root.getHeight()
                    + " density=" + activity.getResources().getDisplayMetrics().density);
            // CI / debugging escape hatches, only when explicitly asked for:
            //   --ez sbra_menu_always true   show the SRC circle regardless of game state
            //   --ez sbra_open_menu  true    open the panel straight away
            android.content.Intent in = activity.getIntent();
            if (in != null && in.getBooleanExtra("sbra_menu_always", false)) {
                bridgeGaveUp = true;
                logm("sbra_menu_always: showing the SRC button without the bridge");
            }
            if (in != null && in.getBooleanExtra("sbra_open_menu", false)) {
                setPanelOpen(true);
                logm("sbra_open_menu: panel forced open");
            }
        });

        handler.post(pollRunnable);
    }

    private android.graphics.drawable.GradientDrawable roundRect(int argb) {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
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
                            logButtonBounds();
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
        // Positions are saved in the *pixels of the screen that saved them*: a
        // phone that was rotated, a different device, or coords from an earlier
        // build can put the button outside the window, which is indistinguishable
        // from "the mod is not loaded". Keep it on screen.
        int maxX = Math.max(0, root.getWidth() - v.getWidth());
        int maxY = Math.max(0, root.getHeight() - v.getHeight());
        int cx = (int) clamp(x, 0, maxX);
        int cy = (int) clamp(y, 0, maxY);
        if (cx != x || cy != y) {
            logm("clamped " + prefKey + " from " + x + "," + y + " to " + cx + "," + cy
                    + " (screen " + root.getWidth() + "x" + root.getHeight() + ")");
        }
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) v.getLayoutParams();
        p.leftMargin = cx;
        p.topMargin = cy;
        v.setLayoutParams(p);
    }

    /** Log the SRC button centre in raw pixels so CI can tap it blind. */
    static void logButtonBounds() {
        ModMenu self = instance;
        if (self == null || self.menuButton == null || self.menuButton.getVisibility() != View.VISIBLE) return;
        MenuCircleButton b = self.menuButton;
        int[] loc = new int[2];
        b.getLocationOnScreen(loc);
        logm("tap menu_button " + (loc[0] + b.getWidth() / 2)
                + " " + (loc[1] + b.getHeight() / 2) + " size=" + b.getWidth());
    }

    private void setPanelOpen(boolean open) {
        if (panel == null) return;
        panelOpen = open;
        panel.setVisibility(open ? View.VISIBLE : View.GONE);
        panelScrim.setVisibility(open ? View.VISIBLE : View.GONE);
        // The circle is always hidden here; the poll brings it back only while
        // the player is in the main menu or the pause menu, never in a run.
        menuButton.setVisibility(View.GONE);
        menuButtonShown = true;
        logm("panel " + (open ? "open tab=" + panel.tabName() : "closed"));
        if (open) {
            refreshStatus();
            panel.post(() -> panel.logTaps());
        }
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

    private void refreshStatus() {
        if (panel != null) panel.refresh();
    }

    // ---------- SpeedrunMenuPanel.Host ----------

    @Override
    public SharedPreferences prefs() {
        return prefs;
    }

    @Override
    public void restart(boolean fromPractice) {
        doRestart(fromPractice);
    }

    @Override
    public String capturePresetJson() {
        return nCapture();
    }

    @Override
    public void presetChanged(String selected, String customJson) {
        nApplyPreset(selected, customJson);
    }

    @Override
    public String statusLine() {
        long shownMs = timerRunning ? (SystemClock.elapsedRealtime() - runStartMs)
                : prefs.getLong("last_ms", -1);
        String timeText = shownMs >= 0 ? formatTime(shownMs) : "0:00.000";
        long best = prefs.getLong("best_ms", -1);
        long last = prefs.getLong("last_ms", -1);
        return "Time: " + timeText
                + "   Best: " + (best >= 0 ? formatTime(best) : "—")
                + "   Last: " + (last >= 0 ? formatTime(last) : "—");
    }

    @Override
    public String recentLog() {
        return recentLog(12);
    }

    @Override
    public String versionLine() {
        String bridge;
        if (prefs.getBoolean("safe_mode", true)) bridge = "safe mode, game untouched";
        else if (!nativeLoaded) {
            String note = nativeLoadNote;
            if (note.length() > 70) note = note.substring(0, 70) + "…";
            bridge = "no native bridge: " + note;
        }
        else if (!bridgeReady) bridge = "bridge waiting";
        else if (!stateEverSeen) bridge = "bridge ok, scene unreadable";
        else bridge = "bridge ok";
        return "v" + MOD_VERSION + " · mobile b" + MOBILE_BUILD + " · " + bridge;
    }

    @Override
    public void resetLayout() {
        prefs.edit()
                .remove("force_visible")
                .remove("menu_pos_x").remove("menu_pos_y")
                .remove("timer_pos_x").remove("timer_pos_y")
                .remove("restart_pos_x").remove("restart_pos_y")
                .apply();
        if (menuButton != null) {
            FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) menuButton.getLayoutParams();
            p.gravity = Gravity.TOP | Gravity.END;
            p.leftMargin = p.rightMargin = (int) dp(16);
            p.topMargin = p.bottomMargin = (int) dp(16);
            menuButton.setLayoutParams(p);
        }
        if (timerLabel != null) {
            FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) timerLabel.getLayoutParams();
            p.gravity = Gravity.TOP | Gravity.START;
            p.leftMargin = p.rightMargin = (int) dp(16);
            p.topMargin = p.bottomMargin = (int) dp(16);
            timerLabel.setLayoutParams(p);
        }
        if (restartButton != null) {
            FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) restartButton.getLayoutParams();
            p.gravity = Gravity.BOTTOM | Gravity.END;
            p.leftMargin = p.rightMargin = (int) dp(20);
            p.topMargin = p.bottomMargin = (int) dp(24);
            restartButton.setLayoutParams(p);
        }
    }

    @Override
    public void toast(String text) {
        if (text == null || text.length() == 0) return;
        try {
            Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) { }
    }

    @Override
    public void closePanel() {
        setPanelOpen(false);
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

    /** First IL2CPP call is deferred: probing during domain load is a crash. */
    private static final long NATIVE_GRACE_MS = 6000;

    private void pollOnce() {
        // If something removed our overlay from the window (activity recreated,
        // Unity rebuilding its decor, an ad SDK reparenting views) put it back.
        // Without this the mod silently disappears mid-session.
        if (root != null && root.getParent() == null && !activity.isFinishing()
                && !activity.isDestroyed()) {
            try {
                ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
                decor.addView(root);
                logm("WARN overlay was detached from the window — re-attached");
            } catch (Throwable ignored) {
            }
        }
        // Safe mode used to leave nState() running, and nState() walks the whole
        // object graph inside libil2cpp: reading can crash exactly as well as
        // writing. So safe mode means NO native traffic, and the first probe waits
        // for the game's own loading to finish.
        long nowMs = SystemClock.elapsedRealtime();
        boolean nativeAllowed = !prefs.getBoolean("safe_mode", true);
        boolean pastGrace = builtAtMs > 0 && nowMs - builtAtMs > NATIVE_GRACE_MS;
        int st = (nativeAllowed && pastGrace) ? nState() : 0;
        if (nativeAllowed && !bridgeReady && nowMs - lastReadyProbeMs > 1000) {
            lastReadyProbeMs = nowMs;
            bridgeReady = nIsReady();
        }
        boolean menuMain = (st & BIT_MENU_MAIN) != 0;
        boolean pause = (st & BIT_PAUSE) != 0;
        boolean started = (st & BIT_STARTED) != 0;
        boolean dead = (st & BIT_DEAD) != 0;
        boolean endings = (st & BIT_ENDINGS) != 0;

        boolean inMainMenu = menuMain && !started;
        boolean inGame = started && !menuMain && !pause && !endings && !dead;
        if (st != 0) stateEverSeen = true;
        lastStateBits = st;

        // The SRC circle belongs to the menus only: main menu or pause menu.
        //
        // But hiding it must require POSITIVE proof of gameplay. The previous
        // rule ("show only when inMainMenu || pause") made the whole mod vanish
        // on any device where the bridge reports ready while the scene fields
        // never resolve to a bit (obfuscated build, ad-SDK activity on top,
        // GameManager found but its UI fields are null): bits stayed 0 forever,
        // nIsReady() stayed true, so neither the rule nor the 20 s give-up ever
        // let the button appear. An unreachable menu looks exactly like a mod
        // that was never installed.
        //
        // So: state known -> honour the menu-only rule strictly. State unknown
        // -> keep the entry visible, unless the player turned it off.
        boolean stateKnown = stateEverSeen;
        if (!bridgeGaveUp && builtAtMs > 0 && nowMs - builtAtMs > 6000 && !stateKnown) {
            bridgeGaveUp = true;   // the header says so, and the circle stays up
            logm("no scene state after 6s (ready=" + bridgeReady + ") — showing the SRC button regardless");
        }
        boolean forceVisible = prefs.getBoolean("force_visible", true);
        boolean showMenuButton = !panelOpen && prefs.getBoolean("menu_button", true);
        if (stateKnown) {
            showMenuButton = showMenuButton && (inMainMenu || pause);
        } else {
            showMenuButton = showMenuButton && (forceVisible || bridgeGaveUp);
        }
        // Dead-man: never let the entry be hidden for a long stretch without the
        // player having been able to reach it. If it has been invisible for 15 s
        // and the panel is closed, bring it back and say why.
        if (!showMenuButton && !panelOpen) {
            if (hiddenSinceMs == 0) hiddenSinceMs = nowMs;
            if (nowMs - hiddenSinceMs > 15000 && !bridgeGaveUp) {
                bridgeGaveUp = true;
                showMenuButton = true;
                logm("WARN SRC button hidden 15s straight (bits=0x" + Integer.toHexString(st)
                        + ") — forcing it visible so the mod stays reachable");
            }
        } else {
            hiddenSinceMs = 0;
        }
        if (showMenuButton != menuButtonShown) {
            menuButtonShown = showMenuButton;
            menuButton.setVisibility(showMenuButton ? View.VISIBLE : View.GONE);
            // Log on the next layout pass: right here the view has just become
            // visible and still reports 0x0, which made CI tap the top-left corner.
            if (showMenuButton) menuButton.post(ModMenu::logButtonBounds);
            logm("menu_button " + (showMenuButton ? "shown" : "hidden")
                    + " (menu=" + inMainMenu + " pause=" + pause + " ingame=" + inGame + ")");
        }

        // Never let the panel hang over gameplay — again only on proof.
        if (panelOpen && inGame && stateKnown) setPanelOpen(false);

        boolean showIngame = !panelOpen && inGame && prefs.getBoolean("ingame_buttons", true);
        restartButton.setVisibility(showIngame ? View.VISIBLE : View.GONE);

        boolean showTimer = showIngame && prefs.getBoolean("timer_enabled", true);
        timerLabel.setVisibility(showTimer ? View.VISIBLE : View.GONE);

        // Safe mode: the overlay exists, the menu works, but nothing is ever
        // written into the game. If a device crashes a few seconds after the
        // loading screen, this separates "the mod is broken" from "one feature is
        // broken", without reinstalling anything.
        // Default must match the Controls toggle (true): an absent pref means a
        // fresh install, and a fresh install must not modify the game at all.
        boolean safeMode = prefs.getBoolean("safe_mode", true);
        // These three features call into libil2cpp every second (findObjectsOfTypeAll
        // plus method invokes on ad-SDK and scene objects). On a real device that runs
        // against partially constructed / mid-teardown objects, which is the shape of
        // crash report we get: the game boots, ~2-5 s later it is gone. So they only
        // run when the bridge can actually read the scene (stateEverSeen) and at 2 Hz
        // instead of 1 Hz, and never while the game state is unreadable.
        boolean gameEditsAllowed = !safeMode && stateEverSeen;
        if (!gameEditsAllowed && (lastNoBobSent || lastAdsSent || lastEditLogged != safeMode)) {
            lastEditLogged = safeMode;
            logm("game edits paused (safe=" + safeMode + " stateKnown=" + stateEverSeen + ")");
        }

        // View-bobbing toggle (native zeroes HeadBob amplitudes; resend ~2Hz
        // so freshly loaded scenes get zeroed too, restore once when turned off).
        boolean noBob = gameEditsAllowed && prefs.getBoolean("no_bob", false);
        if (noBob && nowMs - lastBobMs > 1000) {
            if (nNoBob(true)) { lastBobMs = nowMs; lastNoBobSent = true; }
        }
        if (!noBob && lastNoBobSent) {
            nNoBob(false);
            lastNoBobSent = false;
        }

        // Ads suppression (house promo / interstitial / banner) ~1Hz.
        if (gameEditsAllowed && prefs.getBoolean("no_ads", true) && nowMs - lastAdsMs > 500) {
            nSuppressAds();
            lastAdsSent = true;
            lastAdsMs = nowMs;
        }

        // Apply the selected item preset on fresh-scene edges (native applies
        // once per scene: main-menu appearance or run start).
        if ((inMainMenu && !prevInMainMenuState) || (inGame && !prevInGame)) {
            nApplyPreset(prefs.getString("selected_preset", "VarA"), currentCustomJson());
        }

        // FPS unlock once native side is ready.
        if (!fpsApplied && gameEditsAllowed && prefs.getBoolean("fps240", true) && bridgeReady) {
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

        boolean practice = prefs.getBoolean("practice", false);
        // Practice: auto instant-restart on catch/death.
        if (practice && dead && !prevDead && (started || prevInGame)) {
            doRestart(true);
        }
        // Optionally chain straight into the next attempt after finishing.
        if (practice && prefs.getBoolean("practice_auto_next", false)
                && endings && !prevEndings && !timerRunning) {
            doRestart(true);
        }
        prevDead = dead;
        prevEndings = endings;

        // Timer texts.
        long shownMs = timerRunning ? (SystemClock.elapsedRealtime() - runStartMs)
                : prefs.getLong("last_ms", -1);
        timerLabel.setText(shownMs >= 0 ? formatTime(shownMs) : "0:00.000");

        if (panelOpen) refreshStatus();

        if (nowMs - lastStateLogMs > 5000) {
            lastStateLogMs = nowMs;
            logm("state bits=" + st + " menu=" + inMainMenu + " pause=" + pause
                    + " ingame=" + inGame + " dead=" + dead + " endings=" + endings
                    + " bridge=" + (!nativeLoaded ? "none" : (bridgeReady ? "ok" : "waiting"))
                    + " marker=" + (nativeLoaded && nCheckMarker()));
        }
    }

    private String currentCustomJson() {
        String sel = prefs.getString("selected_preset", "VarA");
        if (sel != null && sel.startsWith("custom:")) {
            return prefs.getString("custom_preset_" + sel.substring("custom:".length()), "");
        }
        return "";
    }

    static String formatTime(long ms) {
        long minutes = ms / 60000;
        long seconds = (ms / 1000) % 60;
        long millis = ms % 1000;
        return String.format("%d:%02d.%03d", minutes, seconds, millis);
    }
}
