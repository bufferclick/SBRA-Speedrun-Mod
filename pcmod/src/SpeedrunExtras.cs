using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Reflection;
using BepInEx;
using BepInEx.Configuration;
using HarmonyLib;
using UnityEngine;
using UnityEngine.SceneManagement;

namespace SbraSpeedrunExtras
{
    /// <summary>
    /// Companion plugin for the "Schoolboy Speedrun Tool" (SchoolBoyMod.dll) by ybivaett.
    ///
    /// It adds two things without touching a single byte of the game files or of the
    /// mod author's DLL — everything is done with Harmony at runtime:
    ///
    ///  1. "Disable view bobbing" — a real toggle inside the mod menu, on the Settings
    ///     tab, drawn with the mod's own card/switch widgets and following its EN/RU
    ///     localisation. While it is on, the head-bob amplitudes (HeadBob.BobHeight,
    ///     BobSideMovement, BobSwayAngle) are zeroed right before FP_Head.LateUpdate /
    ///     MetelFP_Head.LateUpdate reads them, so the camera stops bobbing while
    ///     walking/running. Jump-land spring and the look controls are untouched.
    ///
    ///  2. Instant restart — the mod's restart hotkey (and the game's own restart
    ///     button) now reloads the level straight away: no "Loading" progress bar,
    ///     no main menu and no wake-up intro. It reproduces what the game's own
    ///     GameManager.RestartGame does, but instead of LoadScene("Loading") it sets
    ///     the game's own SessionManager.needSkipMenu / needWakeUp flags and loads the
    ///     level scene directly. GameManager.Start sees needSkipMenu and calls
    ///     StartGame() itself, so the attempt begins immediately. Nothing that defines
    ///     the run (difficulty, practice mode, item preset, gate code) is modified, so
    ///     the restart happens on the same difficulty.
    ///
    /// If anything goes wrong the original game/mod code runs instead, so the worst
    /// case is the old (slower) restart, never a broken one.
    /// </summary>
    [BepInPlugin(PluginGuid, PluginName, PluginVersion)]
    [BepInDependency(ModGuid, BepInDependency.DependencyFlags.SoftDependency)]
    public class SpeedrunExtrasPlugin : BaseUnityPlugin
    {
        public const string PluginGuid = "sbra.speedrun.extras";
        public const string PluginName = "SBRA Speedrun Extras";
        public const string PluginVersion = "1.7.0";

        /// <summary>
        /// The mod pack version, shown in the speedrun tool's header in place of its own version
        /// string so the player can tell at a glance which build is actually loaded.
        /// </summary>
        public const string ModPackVersion = "3.3.0";

        /// <summary>GUID of the "Schoolboy Speedrun Tool" mod menu.</summary>
        public const string ModGuid = "schoolboy.practice.speedrun.tools";

        private const string MenuTypeName = "SchoolBoyPracticeSpeedrunTools.ModMenu";
        private const string GameStateTypeName = "SchoolBoyPracticeSpeedrunTools.GameStateService";
        private const string GameManagerTypeName = "LinkedSquad.PlayerControls.GameManager";
        private const string LocTypeName = "SchoolBoyPracticeSpeedrunTools.Loc";
        private const string SessionManagerTypeName = "SessionManager";
        private const string LegacyViewBobTypeName = "SbraViewBob.ViewBobPlugin";

        private const string CardKey = "SbraExtrasCamera";
        private const string ToggleKey = "SbraExtrasViewBobbing";

        private const BindingFlags All = BindingFlags.Instance | BindingFlags.Static
                                         | BindingFlags.Public | BindingFlags.NonPublic;

        public static SpeedrunExtrasPlugin Instance;

        // ---------------------------------------------------------------- config

        public ConfigEntry<bool> DisableViewBobbing;
        public ConfigEntry<bool> RestyleMenu;
        public ConfigEntry<bool> InstantRestart;
        public ConfigEntry<string> RestartScene;
        public ConfigEntry<bool> PreloadLevel;
        public ConfigEntry<string> RestartMethod;

        public ConfigEntry<bool> RecorderEnabled;
        public ConfigEntry<string> RecorderFfmpeg;
        public ConfigEntry<string> RecorderWindow;
        public ConfigEntry<string> RecorderAudio;
        public ConfigEntry<int> RecorderFps;
        public ConfigEntry<int> RecorderCrf;
        public ConfigEntry<int> RecorderKeep;
        public ConfigEntry<int> RecorderMaxMinutes;

        // ---------------------------------------------------------------- state

        private Harmony _harmony;
        private bool _menuHooked;
        private bool _versionHooked;
        private bool _skinHooks;
        private bool _tabPostOk;
        private bool _restartHooked;
        private bool _bobHooked;
        private bool _legacyHooked;
        private float _nextAttempt;
        internal float _lastRestartAt = -100f;

        // Only the mod's own restart hotkey may take the instant path. The game's UI wires
        // several of its buttons (including "leave to main menu") to GameManager.RestartGame
        // through UnityEvents, so that method must keep its original behaviour unless we are
        // inside a restart this plugin itself asked for.
        private float _restartIntentUntil = -100f;

        // background preload of the level scene, see Restart/Preload level in background
        private AsyncOperation _preload;
        private string _preloadedScene;
        private float _levelEnteredAt = -100f;
        private float _nextPreloadAttempt;
        private float _restartIssuedAt = -100f;
        private string _restartTargetScene;

        // where the time of one restart goes, measured in seconds after the key press
        private float _phaseActivated = -1f;
        private float _phaseStart = -1f;
        private float _phaseStartGame = -1f;
        private float _phasePlayable = -1f;
        private bool _usedPreload;
        private bool _timingHooked;
        private float _nextPlayableCheck;
        private string _preloadReason;
        private bool _preloadReadyLogged;
        private float _preloadStagedAt;

        private RunRecorder _recorder;
        private Vector3 _runStartPosition;
        private Quaternion _runStartRotation;
        private bool _haveRunStartPosition;
        private bool _recorderCheckedOnce;

        // where in the settings tab the extra cards get drawn
        private bool _cardHooks;
        private bool _inSettings;
        private bool _cardsDrawn;
        private object _menu;
        private int _menuDrawnFrame;
        private int _hookAttempts;
        private string _hookReport = "not hooked yet";
        private readonly List<string> _hookResults = new List<string>();

        private bool _settingsSeen;
        private bool _recTab;
        private int _tabSaved;
        private FieldInfo _tabField;
        private FieldInfo _tabStyleField;
        private FieldInfo _tabActiveField;
        private FieldInfo _textEntryField;
        private List<RunClip> _clipCache;
        private string _clipCacheFolder;
        private float _clipCacheAt;
        private string _ffmpegPath;
        private float _ffmpegPathAt;
        private string _ffmpegPathFor = "";
        private bool _cardOpen;

        // wipe confirmation
        private int _wipeArmed;
        private float _wipeArmUntil;
        private string _wipeStatus;

        // mod-menu widgets, resolved by reflection
        private MethodInfo _locText;
        private MethodInfo _locCurrentGet;
        private FieldInfo _locStrings;
        private bool _locKeysRegistered;

        // game objects needed for the restart
        private Type _sessionManagerType;
        private Type _gameManagerType;
        private readonly HashSet<string> _loggedProblems = new HashSet<string>();
        private int _bobFailures;

        private void Awake()
        {
            Instance = this;

            // Normal camera behaviour first: the box has to be ticked to lose the bobbing.
            bool bobDefault = false;
            DisableViewBobbing = Config.Bind("Camera", "Disable view bobbing", bobDefault,
                "Tick to stop the camera from bobbing while walking and running. " +
                "Also available as a checkbox in the mod menu, Settings tab.");
            InstantRestart = Config.Bind("Restart", "Instant restart", true,
                "The restart hotkey loads the level immediately: no loading bar, no main " +
                "menu, no intro cutscene. Same difficulty, same run settings.");
            RestartScene = Config.Bind("Restart", "Restart scene", "Level_A",
                "Scene loaded by the instant restart. The game's own loading screen always " +
                "returns to Level_A. Use 'current' to reload whatever scene you are in.");
            if (ReadLegacyViewBobSetting())
            {
                Logger.LogInfo("Note: the older standalone SBRA.ViewBob.dll had the bobbing " +
                               "switched off. Bobbing now starts enabled as in the vanilla game; " +
                               "use the checkbox in the mod menu to switch it off again.");
            }

            PreloadLevel = Config.Bind("Restart", "Preload level in background", true,
                "Keeps a copy of the level scene already loaded in the background while you " +
                "play, so restarting only has to switch to it instead of loading the house from " +
                "scratch - that is what removes the multi-second pause on the restart key. " +
                "Costs some extra memory. Set to false if restarts ever behave oddly.");
            RestartMethod = Config.Bind("Restart", "Restart method", "auto",
                "Which way of restarting the key uses, so the fastest one for this machine can be " +
                "picked by testing them all. auto = the staged copy if one is ready, otherwise a " +
                "plain load; preload = only the staged copy; async = LoadSceneAsync; sync = " +
                "SceneManager.LoadScene; game = the game's own restart with its loading bar, for " +
                "comparison; soft = no level load at all (player back to the start of the run, " +
                "timer reset) which is instant but does NOT respawn items, doors or evidence.");

            RecorderEnabled = Config.Bind("Recorder", "Enabled", false,
                "Records every run with an external ffmpeg capture and keeps the newest clips in " +
                "BepInEx/SBRA/Runs. It starts when a run starts and closes when you restart, leave " +
                "the level or quit the game.");
            RecorderFfmpeg = Config.Bind("Recorder", "ffmpeg path", "BepInEx/tools/ffmpeg.exe",
                "Path to ffmpeg.exe, relative to the game folder or absolute. The release archive " +
                "bundles it there; point this at your own copy to save the disk space.");
            RecorderWindow = Config.Bind("Recorder", "window title", "SchoolBoy Runaway",
                "gdigrab grabs the window with this title. A wrong title silently produces an empty " +
                "file, so the Recover card prints the window titles the plugin can see.");
            RecorderAudio = Config.Bind("Recorder", "audio device", "",
                "Optional dshow audio device name. Left empty the recording is silent, which uses " +
                "less CPU, less memory and one less thing that can fail.");
            RestyleMenu = Config.Bind("Menu", "restyle tool theme", true,
                "Take the speedrun tool's theme to grey scale and square off its corners. Set to " +
                "false to leave the menu looking exactly as the mod ships it - everything else " +
                "in this plugin keeps working.");
            RecorderFps = Config.Bind("Recorder", "fps", 60,
                "Frame rate written into the file.");
            RecorderCrf = Config.Bind("Recorder", "quality crf", 19,
                "x264 constant rate factor: lower is better and bigger. 17-19 is visually lossless " +
                "for game footage; 23 is the ffmpeg default.");
            RecorderKeep = Config.Bind("Recorder", "keep runs", 3,
                "How many recordings to keep. Clips marked keep in the Recover card survive it.");
            RecorderMaxMinutes = Config.Bind("Recorder", "max minutes per run", 25,
                "Hard cap, so a forgotten recording cannot fill the disk.");

            _recorder = new RunRecorder(Path.Combine(Paths.BepInExRootPath, "SBRA", "Runs"));

            try { SceneManager.activeSceneChanged += OnActiveSceneChanged; } catch { }
            try { Application.quitting += OnGameQuitting; } catch { }

            _harmony = new Harmony(PluginGuid);

            TryHookEverything();
            if (!IsComplete)
            {
                _nextAttempt = Time.realtimeSinceStartup + 1f;
                AppDomain.CurrentDomain.AssemblyLoad += OnAssemblyLoad;
            }

            Logger.LogInfo(PluginName + " " + PluginVersion + " loaded. " +
                           "View bobbing: " + (DisableViewBobbing.Value ? "disabled" : "enabled") +
                           " | instant restart: " + (InstantRestart.Value ? "on" : "off") + ".");
        }

        private void OnAssemblyLoad(object sender, AssemblyLoadEventArgs args)
        {
            if (!IsComplete) _nextAttempt = 0f;
        }

        private bool IsComplete
        {
            get { return _menuHooked && _restartHooked && _bobHooked; }
        }

        private void Update()
        {
            try { MaintainPreload(); } catch (Exception e) { LogProblem("preload", e); }
            try { PollPlayablePhase(); } catch (Exception e) { LogProblem("restart timing", e); }

            if (IsComplete) return;
            if (Time.realtimeSinceStartup < _nextAttempt) return;
            _nextAttempt = Time.realtimeSinceStartup + 3f;
            TryHookEverything();
        }

        /// <summary>
        /// Tells us whether Unity really parks the background load at 90% while the same scene
        /// is still being played - the whole instant-restart idea depends on it.
        /// </summary>
        private void ReportPreloadProgress()
        {
            if (_preloadReadyLogged) return;
            AsyncOperation op = _preload;
            if (op == null) return;
            float progress = op.progress;
            float waiting = Time.realtimeSinceStartup - _preloadStagedAt;
            if (progress >= 0.9f || op.isDone)
            {
                _preloadReadyLogged = true;
                Logger.LogInfo("Level preload ready at " + (progress * 100f).ToString("0") + "% after " +
                               waiting.ToString("0.0") + " s - the next restart only has to activate it.");
                return;
            }
            if (waiting > 15f)
            {
                _preloadReadyLogged = true;
                _preloadReason = "the background load stalled at " + (progress * 100f).ToString("0") + "%";
                Logger.LogWarning("Level preload stalled at " + (progress * 100f).ToString("0") +
                                  "% after " + waiting.ToString("0.0") + " s. Unity is not finishing a " +
                                  "background load of the scene that is currently playing, so restarts " +
                                  "will keep loading the level on key press. Set " +
                                  "'Preload level in background = false' to stop the extra work.");
            }
        }

        private void OnActiveSceneChanged(UnityEngine.SceneManagement.Scene from,
                                          UnityEngine.SceneManagement.Scene to)
        {
            _levelEnteredAt = Time.realtimeSinceStartup;

            if (_recorder != null && _recorder.IsRecording &&
                !string.Equals(to.name, ResolveRestartScene(), StringComparison.OrdinalIgnoreCase))
            {
                string file = _recorder.StopCurrent();
                if (!string.IsNullOrEmpty(file)) Logger.LogInfo("Run recorder: saved " + file);
                _recorder.Rotate(RecorderKeep.Value);
            }

            if (_restartIssuedAt > 0f && _phaseActivated < 0f &&
                (string.IsNullOrEmpty(_restartTargetScene) ||
                 string.Equals(to.name, _restartTargetScene, StringComparison.OrdinalIgnoreCase)))
            {
                _phaseActivated = SinceIssue();
                _restartTargetScene = null;
            }
        }

        private float SinceIssue()
        {
            if (_restartIssuedAt <= 0f) return -1f;
            return Time.realtimeSinceStartup - _restartIssuedAt;
        }

        internal void NoteGameManagerStartPhase()
        {
            float t = SinceIssue();
            if (t >= 0f && _phaseStart < 0f) _phaseStart = t;
        }

        internal void OnRunStarted()
        {
            object manager = FindGameManager();
            if (manager == null) return;

            Transform player;
            if (TryGetPlayerTransform(manager, out player) && player != null)
            {
                _runStartPosition = player.position;
                _runStartRotation = player.rotation;
                _haveRunStartPosition = true;
            }

            if (!RecorderEnabled.Value) return;

            string ffmpeg = ResolveFfmpegPath();
            if (ffmpeg == null)
            {
                if (!_recorderCheckedOnce)
                {
                    _recorderCheckedOnce = true;
                    Logger.LogWarning("Run recorder is on but ffmpeg was not found at '" +
                                      RecorderFfmpeg.Value + "'. Put ffmpeg.exe in BepInEx/tools/ " +
                                      "or point the Recorder/ffmpeg path setting at your own copy.");
                }
                return;
            }

            int seconds = RecorderMaxMinutes.Value > 0 ? RecorderMaxMinutes.Value * 60 : 0;
            _recorder.StartNewRun(ffmpeg, RecorderWindow.Value, (RecorderAudio.Value ?? "").Trim(),
                                  RecorderFps.Value, RecorderCrf.Value, seconds, "run");
            if (!string.IsNullOrEmpty(_recorder.LastError))
                Logger.LogWarning("Run recorder: " + _recorder.LastError);
            else
            {
                Logger.LogInfo("Run recorder: capturing the game window at " + RecorderFps.Value +
                               " fps (crf " + RecorderCrf.Value + ", audio " +
                               (string.IsNullOrEmpty(RecorderAudio.Value) ? "off" : "on") + ").");
                int removed = _recorder.Rotate(RecorderKeep.Value);
                if (removed > 0) Logger.LogInfo("Run recorder: removed " + removed + " older clip(s).");
            }
        }

        internal void NoteStartGamePhase()
        {
            float t = SinceIssue();
            if (t >= 0f && _phaseStartGame < 0f) _phaseStartGame = t;
        }

        /// <summary>
        /// Finishes the measurement once the game says the run has started, so the log shows
        /// how the time of one restart is split between Unity building the level and the game's
        /// own start sequence.
        /// </summary>
        private void PollPlayablePhase()
        {
            if (_restartIssuedAt <= 0f || _phasePlayable >= 0f) return;
            float now = SinceIssue();
            if (now > 25f)
            {
                _restartIssuedAt = -100f;
                ReportRestartTiming("no 'game started' signal within 25 s");
                return;
            }
            if (now < _nextPlayableCheck) return;
            _nextPlayableCheck = now + 0.1f;

            object manager = FindGameManager();
            if (manager == null) return;
            try
            {
                FieldInfo flag = AccessTools.Field(manager.GetType(), "isGameStarted");
                if (flag == null) return;
                if (!(flag.GetValue(manager) is bool) || !(bool)flag.GetValue(manager)) return;
            }
            catch (Exception e)
            {
                LogProblem("isGameStarted", e);
                return;
            }
            _phasePlayable = SinceIssue();
            _restartIssuedAt = -100f;
            ReportRestartTiming(null);
        }

        private void ReportRestartTiming(string problem)
        {
            Logger.LogInfo("Restart timing: " +
                           "scene activated in " + Num(_phaseActivated) + ", " +
                           "GameManager.Start at " + Num(_phaseStart) + ", " +
                           "StartGame at " + Num(_phaseStartGame) + ", " +
                           "playable at " + Num(_phasePlayable) + " s after the key (" +
                           (_usedPreload ? "switched to the preloaded scene" : "full scene load") + ")" +
                           (problem == null ? "." : " - " + problem + "."));
            if (_phaseActivated >= 0.6f)
            {
                Logger.LogInfo("Restart timing: most of the wait was Unity building the level scene " +
                               "itself, before any mod code runs.");
            }
        }

        private static string Num(float seconds)
        {
            return seconds < 0f ? "n/a" : seconds.ToString("0.00");
        }

        /// <summary>
        /// Keeps exactly one copy of the level scene loaded in the background and waiting to be
        /// activated. The operation stops at 90% (Unity holds it there while allowSceneActivation
        /// is false) and the restart just opens the gate, so no loading work happens then.
        /// </summary>
        private void MaintainPreload()
        {
            if (!PreloadLevel.Value || !InstantRestart.Value)
            {
                _preload = null;
                _preloadedScene = null;
                _preloadReason = "preloading is switched off in the config";
                return;
            }

            string current;
            try { current = SceneManager.GetActiveScene().name; }
            catch { return; }
            string target = ResolveRestartScene();
            if (string.IsNullOrEmpty(target) ||
                !string.Equals(current, target, StringComparison.OrdinalIgnoreCase))
            {
                // sitting in a menu or in another level: nothing worth staging
                _preload = null;
                _preloadedScene = null;
                _preloadReason = "the active scene is '" + current + "', not the restart target";
                return;
            }

            if (_preload != null && _preloadedScene == target)
            {
                ReportPreloadProgress();
                return;                                             // already staged
            }
            if (Time.realtimeSinceStartup - _levelEnteredAt < 2f) return; // let the level settle
            if (_restartIssuedAt > 0f) return;
            if (Time.realtimeSinceStartup < _nextPreloadAttempt) return;  // backed off

            try
            {
                AsyncOperation op = SceneManager.LoadSceneAsync(target);
                if (op == null) return;
                op.allowSceneActivation = false;
                _preload = op;
                _preloadedScene = target;
                _preloadReason = "staged for '" + target + "'";
                _preloadReadyLogged = false;
                _preloadStagedAt = Time.realtimeSinceStartup;
                LogOnce("preload-staged", "Level '" + target + "' is preloaded in the background; " +
                        "restarts now switch into it instead of loading it.");
            }
            catch (Exception e)
            {
                // Most likely this Unity build refuses a second load of the scene that is
                // already active. Stop trying for a while and restart the slow way.
                _preload = null;
                _preloadedScene = null;
                _nextPreloadAttempt = Time.realtimeSinceStartup + 60f;
                _preloadReason = "Unity refused the background load (" + e.Message + ")";
                LogOnce("preload-refused", "Restart note: the level could not be preloaded in the " +
                        "background - " + e.Message + ". Restarts will load the level on key press.");
            }
        }

        private void OnDestroy()
        {
            try
            {
                AppDomain.CurrentDomain.AssemblyLoad -= OnAssemblyLoad;
                try { Application.quitting -= OnGameQuitting; } catch { }
                try { if (_recorder != null) _recorder.Shutdown(); } catch { }
                // UnpatchSelf() - UnpatchAll(string) is obsolete-as-error in Harmony 2.x.
                if (_harmony != null) _harmony.UnpatchSelf();
            }
            catch (Exception e)
            {
                LogProblem("unpatch", e);
            }
        }

        // ------------------------------------------------------------- patching

        private void TryHookEverything()
        {
            if (!_menuHooked && _hookAttempts < 4)
            {
                _hookAttempts++;
                _hookResults.Clear();
                // ModMenu.Draw is the menu's per-frame entry point: it hands over the instance,
                // shows that the menu is open, and is where the once-per-frame flag is cleared.
                // DrawAppearance is the position that has worked on every tool version so far.
                bool draw = AddPrefix(MenuTypeName, "Draw", "MenuDrawPrefix");
                bool window = AddPrefix(MenuTypeName, "DrawWindow", "MenuWindowPrefix");
                bool appearance = AddPrefix(MenuTypeName, "DrawAppearance", "SettingsPassFallback");
                bool settingsPre = AddPrefix(MenuTypeName, "DrawSettings", "SettingsPassPrefix");

                // The look: only the corner radius, plus the recordings tab. Everything else about
                // the palette is done through the tool's own theme objects, once, instead of being
                // re-forced every time the tool writes its colours back - see SkinPostfix.
                bool roundedPre = AddPrefix(MenuTypeName, "Rounded", "RoundedPrefix");
                bool roundedPost = AddPostfix(MenuTypeName, "Rounded", "RoundedPostfix");
                bool theme = AddPrefix(MenuTypeName, "ApplyTheme", "ThemePrefix");
                bool tabRowPre = AddPrefix(MenuTypeName, "DrawTab", "TabRowPrefix");
                bool tabRowPost = AddPostfix(MenuTypeName, "DrawTab", "TabRowPostfix");
                bool settingsBody = AddPrefix(MenuTypeName, "DrawSettings", "RecordingsBodyPrefix");
                _tabPostOk = tabRowPost;   // the prefix that parks the tab index depends on this one
                _skinHooks = roundedPre && theme && tabRowPre && tabRowPost;
                _hookResults.Add("square:" + (roundedPre ? "yes" : "no")
                                 + " recordings-tab:" + (tabRowPost && settingsBody ? "yes" : "no"));

                _menuHooked = draw || window || appearance || settingsPre;
                _hookReport = _hookResults.Count == 0 ? "nothing attempted" : string.Join(", ", _hookResults.ToArray());
                Logger.LogInfo("Menu hooks - " + _hookReport);
            }
            // The header version line is its own hook: if only this one lands, the version in the
            // title still proves the plugin is loaded and tells which build it is.
            if (!_versionHooked && _hookAttempts < 4)
                _versionHooked = AddPrefix(LocTypeName, "F", "MenuVersionPrefix");
            if (!_restartHooked)
            {
                // Both entry points are hooked so that it works whichever version of the
                // speedrun tool is installed: the mod's GameStateService.TryRestart (its
                // hotkey) and the game's own GameManager.RestartGame (its restart button).
                bool a = AddPrefix(GameStateTypeName, "TryRestart", "TryRestartPrefix");
                bool b = AddPrefix(GameManagerTypeName, "RestartGame", "RestartGamePrefix");
                _restartHooked = a || b;
            }
            if (!_bobHooked)
            {
                bool a = AddPrefix("LinkedSquad.PlayerControls.FP_Head", "LateUpdate", "HeadBobPrefix");
                bool b = AddPrefix("Metel.PlayerControls.MetelFP_Head", "LateUpdate", "HeadBobPrefix");
                _bobHooked = a || b;
            }
            if (!_legacyHooked)
            {
                // Earlier releases shipped a separate SBRA.ViewBob.dll with its own hotkey.
                // Neutralise it if it is still in the plugins folder, so the switch in the
                // mod menu is the single source of truth.
                _legacyHooked = AddPrefix(LegacyViewBobTypeName, "Update", "AlwaysFalse");
            }
            if (!_timingHooked)
            {
                // Read-only postfixes used to measure the restart. Deliberately not part of
                // IsComplete: the plugin works fine without them.
                bool a = AddPostfix(GameManagerTypeName, "Start", "RestartTimingPostfix");
                bool b = AddPostfix(GameManagerTypeName, "StartGame", "StartGameTimingPostfix");
                _timingHooked = a && b;
            }
            if (IsComplete)
            {
                try { AppDomain.CurrentDomain.AssemblyLoad -= OnAssemblyLoad; } catch { }
            }
        }

        private bool AddPostfix(string typeName, string methodName, string patchName)
        {
            return AddHook(typeName, methodName, patchName, false);
        }

        private bool AddPrefix(string typeName, string methodName, string patchName)
        {
            return AddHook(typeName, methodName, patchName, true);
        }

        private bool AddHook(string typeName, string methodName, string patchName, bool asPrefix)
        {
            try
            {
                Type t = AccessTools.TypeByName(typeName);
                if (t == null) { NoteHook(methodName, "type missing"); return false; }
                MethodBase target = AccessTools.DeclaredMethod(t, methodName);
                if (target == null) target = AccessTools.Method(t, methodName);
                if (target == null)
                {
                    NoteHook(methodName, "missing");
                    LogProblem("method " + typeName + "." + methodName);
                    return false;
                }
                MethodInfo patch = AccessTools.DeclaredMethod(typeof(Hooks), patchName);
                if (patch == null) { NoteHook(methodName, "patch missing"); return false; }
                HarmonyMethod handle = new HarmonyMethod(patch);
                if (asPrefix) _harmony.Patch(target, prefix: handle);
                else _harmony.Patch(target, postfix: handle);
                NoteHook(methodName, "ok");
                Logger.LogInfo("Hooked " + typeName + "." + methodName + " (" + patchName + ").");
                return true;
            }
            catch (Exception e)
            {
                // Most often this means the method is too small for Harmony to patch (the tool's
                // EndCard is 6 bytes). Reported in the menu's status line, never retried.
                NoteHook(methodName, "refused");
                LogProblem("hook " + typeName + "." + methodName, e);
                return true;    // do not keep retrying a method that explodes
            }
        }

        private void NoteHook(string methodName, string outcome)
        {
            if (_hookResults.Count < 24) _hookResults.Add(methodName + ":" + outcome);
        }

        // ---------------------------------------------------------- settings row

        /// <summary>
        /// Draws the plugin's cards in the settings tab, immediately after the tool's Controls
        /// card: Camera, Restart, Recorder/Recover and Mod data. Called from the EndCard postfix
        /// described in TryHookEverything, so the widgets are laid out inside the tab's own
        /// vertical group and pick up its theme, scale and language.
        /// </summary>
        internal void DrawSettingsCards(object menu)
        {
            if (menu == null) menu = _menu;
            if (menu == null) return;
            try
            {
                ResolveMenuWidgets(menu.GetType());
                RegisterLocalisation();
            }
            catch (Exception e)
            {
                LogProblem("menu widgets", e);
                return;
            }

            // The tool paints its window with GUI.color set to its own theme, and IMGUI multiplies
            // that into every widget drawn inside it - which is what made the earlier panels look
            // like leftover grey dialog boxes. Our own colours are absolute.
            Color remembered = GUI.color;
            Color rememberedContent = GUI.contentColor;
            GUI.color = Color.white;
            GUI.contentColor = Color.white;
            try
            {
                DrawCard(menu, CardKey, DrawCameraCardBody);
                DrawCard(menu, "SbraExtrasRestart", DrawRestartCardBody);
                DrawCard(menu, "SbraExtrasData", DrawDataCardBody);
            }
            finally
            {
                GUI.color = remembered;
                GUI.contentColor = rememberedContent;
            }
        }

        /// <summary>
        /// The body of the Recordings tab. Kept separate from the settings cards on purpose: the
        /// player asked for recordings to live on a tab of its own, not mixed into the settings list.
        /// </summary>
        internal void DrawRecordingCard(object menu)
        {
            if (menu == null) menu = _menu;
            if (menu == null) return;
            try
            {
                ResolveMenuWidgets(menu.GetType());
                RegisterLocalisation();
            }
            catch (Exception e)
            {
                LogProblem("menu widgets", e);
                return;
            }

            Color remembered = GUI.color;
            Color rememberedContent = GUI.contentColor;
            GUI.color = Color.white;
            GUI.contentColor = Color.white;
            try { DrawCard(menu, "SbraExtrasRecordings", DrawRecorderCardBody); }
            finally
            {
                GUI.color = remembered;
                GUI.contentColor = rememberedContent;
            }
        }

        /// <summary>
        /// One card, drawn with its close guaranteed. An unbalanced BeginVertical/EndVertical in
        /// IMGUI does not just spoil one row, it breaks the whole window for the rest of the
        /// frame, so the finally block here is the difference between "the settings look odd" and
        /// "nothing of ours is visible at all".
        /// </summary>
        private void DrawCard(object menu, string titleKey, Action body)
        {
            _cardOpen = false;
            BeginBlock(menu, titleKey);
            try { body(); }
            catch (Exception e) { LogProblem(titleKey + " card", e); GUILayout.Label("(error - see LogOutput.log)"); }
            finally { EndBlock(); }
        }

        /// <summary>
        /// Opens one card of our own: a near black rectangle with a hairline edge, drawn with our
        /// own GUIStyle. Deliberately not the tool's BeginCard - the tool's private widget methods
        /// have signatures this build cannot check, and a failed call used to leave a layout group
        /// open on every frame, which is how v3.2.0 ended up drawing nothing at all.
        /// </summary>
        private void BeginBlock(object menu, string titleKey)
        {
            GUILayout.BeginVertical(MenuSkin.Card());
            GUILayout.Label(Text(titleKey), MenuSkin.Title());
            GUILayout.Space(2f);
            GUILayout.Box(GUIContent.none, MenuSkin.Rule(), GUILayout.Height(1f), GUILayout.ExpandWidth(true));
            GUILayout.Space(8f);
            _cardOpen = true;
        }

        private void EndBlock()
        {
            if (!_cardOpen) return;
            _cardOpen = false;
            GUILayout.Space(2f);
            GUILayout.EndVertical();
            GUILayout.Space(8f);
        }

        // ---------------------------------------------------------- camera card

        private void DrawCameraCardBody()
        {
            bool current = DisableViewBobbing.Value;
            bool next = DrawBigCheckboxRow(Text(ToggleKey), current);
            if (next != current)
            {
                DisableViewBobbing.Value = next;
                try { Config.Save(); } catch { }
                Logger.LogInfo("View bobbing " + (next ? "disabled" : "enabled") + " from the mod menu.");
                if (!next && _bobSnapshots.Count == 0 && _bobFailures == 0)
                {
                    Logger.LogWarning("View bobbing re-enabled. If the camera is still still, press " +
                                      "the restart key once: an older build may have left the bob " +
                                      "values at zero for this level instance.");
                }
            }
        }

        /// <summary>
        /// The bobbing switch: a 30 px square with a bright edge, filled white when ticked with a
        /// small black square inside it. Flat and square like the rest of the design, sized in code
        /// rather than taken from whatever the skin happens to draw, which is what made the earlier
        /// version a 26 px smudge. Clicking the label or the box both toggle it.
        /// </summary>
        private bool DrawBigCheckboxRow(string label, bool value)
        {
            const float box = 30f;
            bool result = value;

            GUILayout.BeginHorizontal();

            GUILayout.Label(label, MenuSkin.Text(), GUILayout.ExpandWidth(true), GUILayout.MinHeight(box));
            Rect labelRect = GUILayoutUtility.GetLastRect();

            GUILayout.FlexibleSpace();
            GUILayout.Box(GUIContent.none, MenuSkin.Checkbox(value), GUILayout.Width(box), GUILayout.Height(box));
            Rect rect = GUILayoutUtility.GetLastRect();

            if (value)
                GUI.Box(new Rect(rect.x + 8f, rect.y + 8f, rect.width - 16f, rect.height - 16f),
                        GUIContent.none, MenuSkin.Mark());

            Event e = Event.current;
            if (e != null && e.type == EventType.MouseDown && e.button == 0 &&
                (rect.Contains(e.mousePosition) || labelRect.Contains(e.mousePosition)))
            {
                result = !value;
                e.Use();
            }

            GUILayout.EndHorizontal();
            GUILayout.Space(2f);
            return result;
        }

        // ---------------------------------------------------------- restart card

        private static readonly string[] RestartMethods =
        {
            "auto", "preload", "async", "sync", "game", "soft"
        };

        private void DrawRestartCardBody()
        {

            GUILayout.Label(Text("SbraExtrasRestartMethod"));
            string active = (RestartMethod.Value ?? "auto").Trim().ToLowerInvariant();

            for (int row = 0; row < 2; row++)
            {
                GUILayout.BeginHorizontal();
                for (int i = row * 3; i < row * 3 + 3 && i < RestartMethods.Length; i++)
                {
                    string method = RestartMethods[i];
                    bool isActive = method == active;
                    GUILayout.Space(4f);
                    if (GUILayout.Button(method.ToUpperInvariant(), MenuSkin.Button(isActive),
                                         GUILayout.Height(30f), GUILayout.ExpandWidth(true)))
                    {
                        RestartMethod.Value = method;
                        try { Config.Save(); } catch { }
                        Logger.LogInfo("Restart method set to '" + method + "'.");
                    }
                }
                GUILayout.EndHorizontal();
                GUILayout.Space(4f);
            }

            GUILayout.Label(Text("SbraExtrasRestartHint"), MenuSkin.Dim());
            GUILayout.Label("current: " + (string.IsNullOrEmpty(active) ? "auto" : active), MenuSkin.Dim());
        }

        // --------------------------------------------------------- recorder card

        private void DrawRecorderCardBody()
        {

            string label = (RecorderEnabled.Value ? Text("SbraExtrasOn") : Text("SbraExtrasOff"))
                           + " - " + Text("SbraExtrasRecordRuns");
            if (GUILayout.Button(label, MenuSkin.Button(RecorderEnabled.Value), GUILayout.Height(30f)))
            {
                RecorderEnabled.Value = !RecorderEnabled.Value;
                try { Config.Save(); } catch { }
                if (!RecorderEnabled.Value) _recorder.Shutdown();
                Logger.LogInfo("Run recorder " + (RecorderEnabled.Value ? "enabled." : "disabled."));
                _recorderCheckedOnce = false;
            }

            string ffmpeg = CachedFfmpeg();
            GUILayout.Label("ffmpeg: " + (ffmpeg == null ? "NOT FOUND - " + RecorderFfmpeg.Value : ffmpeg), MenuSkin.Dim());
            if (_recorder != null && _recorder.IsRecording) GUILayout.Label(Text("SbraExtrasRecording") + " " + _recorder.LastError, MenuSkin.Text());
            if (!RecorderEnabled.Value) GUILayout.Label(Text("SbraExtrasRecorderHint"), MenuSkin.Dim());

            List<RunClip> clips = CachedClips();
            if (clips == null) return;

            if (clips.Count == 0) GUILayout.Label(Text("SbraExtrasNoRuns"), MenuSkin.Dim());
            int shown = 0;
            foreach (RunClip clip in clips)
            {
                if (shown++ >= 5) break;
                GUILayout.BeginHorizontal();
                string name = clip.Name;
                if (name.Length > 34) name = name.Substring(0, 33) + "...";
                GUILayout.Label((clip.Protected ? "* " : "  ") + name + "   " + clip.DateText + "   " + clip.SizeText,
                                MenuSkin.Text(), GUILayout.ExpandWidth(true));
                if (GUILayout.Button(clip.Protected ? Text("SbraExtrasKeepOn") : Text("SbraExtrasKeep"),
                                     MenuSkin.Button(clip.Protected), GUILayout.Width(74f), GUILayout.Height(26f)))
                {
                    _recorder.SetProtected(clip.Path, !clip.Protected);
                    _clipCacheAt = 0f;      // ask the disk again next frame
                }
                if (GUILayout.Button(Text("SbraExtrasDelete"), MenuSkin.Button(false),
                                     GUILayout.Width(64f), GUILayout.Height(26f)))
                {
                    _recorder.Delete(clip.Path);
                    _clipCacheAt = 0f;
                }
                GUILayout.EndHorizontal();
            }

            if (GUILayout.Button(Text("SbraExtrasOpenFolder"), MenuSkin.Button(false), GUILayout.Height(30f))) OpenRunsFolder();
            GUILayout.Label(Text("SbraExtrasRecordingsHint"), MenuSkin.Dim());
            if (_recorder != null && !string.IsNullOrEmpty(_recorder.LastError))
                GUILayout.Label(Text("SbraExtrasNote") + _recorder.LastError, MenuSkin.Dim());
        }

        private void OpenRunsFolder()
        {
            try
            {
                Directory.CreateDirectory(_recorder.Folder);
                Process.Start("explorer.exe", _recorder.Folder);
            }
            catch (Exception e) { LogProblem("open folder", e); }
        }

        // ------------------------------------------------------------- data card

        private void DrawDataCardBody()
        {

            if (!string.IsNullOrEmpty(_wipeStatus)) GUILayout.Label(_wipeStatus, MenuSkin.Text());

            GUILayout.Label("status: " + (_menu != null ? "menu found" : "no menu")
                             , MenuSkin.Dim());
            GUILayout.Label("hooks: " + _hookReport, MenuSkin.Dim());

            GUILayout.BeginHorizontal();
            if (GUILayout.Button(Text("SbraExtrasResetMine"), MenuSkin.Button(false), GUILayout.Height(30f))) ResetMySettings();
            GUILayout.Space(6f);
            if (GUILayout.Button(Text("SbraExtrasWipe"), MenuSkin.Button(false), GUILayout.Height(30f)))
            {
                _wipeArmed = 1;
                _wipeArmUntil = Time.realtimeSinceStartup + 12f;
            }
            GUILayout.EndHorizontal();
            GUILayout.Space(4f);

            if (_wipeArmed == 1 && Time.realtimeSinceStartup < _wipeArmUntil)
            {
                GUILayout.Box(GUIContent.none, MenuSkin.Rule(), GUILayout.Height(1f), GUILayout.ExpandWidth(true));
                GUILayout.Space(6f);
                GUILayout.Label(Text("SbraExtrasWipeAsk"), MenuSkin.Text());
                GUILayout.BeginHorizontal();
                // No red anywhere: in a one colour design a destructive action is marked by
                // inverting it, so the button that destroys something is the only bright one on
                // the screen, and cancel stays quiet next to it.
                if (GUILayout.Button(Text("SbraExtrasWipeYes"), MenuSkin.Button(true), GUILayout.Height(30f)))
                {
                    _wipeArmed = 2;
                    WipeAllModData();
                    _wipeArmed = 0;
                }
                GUILayout.Space(6f);
                if (GUILayout.Button(Text("SbraExtrasCancel"), MenuSkin.Button(false), GUILayout.Height(30f))) _wipeArmed = 0;
                GUILayout.EndHorizontal();
            }
            else if (_wipeArmed == 1)
            {
                _wipeArmed = 0;      // confirmation timed out
            }
        }

        private void ResetMySettings()
        {
            try
            {
                string file = Path.Combine(Paths.ConfigPath, PluginGuid + ".cfg");
                if (File.Exists(file)) File.Delete(file);
                DisableViewBobbing.Value = false;
                InstantRestart.Value = true;
                RestartScene.Value = "Level_A";
                PreloadLevel.Value = true;
                RestartMethod.Value = "auto";
                _wipeStatus = Text("SbraExtrasWipedMine");
                Logger.LogInfo("Plugin settings reset to defaults and the config file deleted.");
            }
            catch (Exception e)
            {
                _wipeStatus = Text("SbraExtrasWipedFailed") + e.Message;
                LogProblem("reset settings", e);
            }
        }

        /// <summary>
        /// Backs the speedrun tool's own config up first, then removes it so the next start is a
        /// clean install. Backed up rather than destroyed, because that file also holds presets
        /// and personal bests.
        /// </summary>
        private void WipeAllModData()
        {
            int moved = 0;
            string stamp = DateTime.Now.ToString("yyyyMMdd-HHmmss", CultureInfo.InvariantCulture);
            string backup = Path.Combine(Paths.BepInExRootPath, "SBRA", "config-backup-" + stamp);
            try
            {
                Directory.CreateDirectory(backup);
                string[] names =
                {
                    "schoolboy.practice.speedrun.tools.cfg",
                    PluginGuid + ".cfg",
                    "sbra.viewbob.cfg",
                    "SchoolBoyPracticeSpeedrunTools",
                    "SchoolBoySpeedrunTool"
                };
                foreach (string name in names)
                {
                    string source = Path.Combine(Paths.ConfigPath, name);
                    if (Directory.Exists(source))
                    {
                        Directory.Move(source, Path.Combine(backup, name));
                        moved++;
                    }
                    else if (File.Exists(source))
                    {
                        File.Move(source, Path.Combine(backup, name));
                        moved++;
                    }
                }
                ResetMySettings();
                _wipeStatus = Text("SbraExtrasWipedOk") + " " + moved + " -> " + backup;
                Logger.LogInfo("Speedrun mod data moved to " + backup + " (" + moved +
                               " items). Start the game again for a completely fresh install.");
            }
            catch (Exception e)
            {
                _wipeStatus = Text("SbraExtrasWipedFailed") + e.Message;
                LogProblem("wipe", e);
            }
        }

        private void ResolveMenuWidgets(Type menuType)
        {
            if (_locText == null)
            {
                Type loc = AccessTools.TypeByName(LocTypeName);
                if (loc != null)
                {
                    _locText = AccessTools.DeclaredMethod(loc, "T");
                    _locCurrentGet = AccessTools.PropertyGetter(loc, "Current");
                    _locStrings = AccessTools.DeclaredField(loc, "Strings");
                }
            }
        }

        /// <summary>[english, russian] for every label this plugin draws.</summary>
        private static readonly string[][] UiText =
        {
            new[] { CardKey, "Camera", "Камера" },
            new[] { ToggleKey, "Disable view bobbing", "Отключить покачивание камеры" },
            new[] { "SbraExtrasRestart", "Restart", "Рестарт" },
            new[] { "SbraExtrasRestartMethod", "Restart method (test them, then read the log)", "Способ рестарта (протестируйте и читайте лог)" },
            new[] { "SbraExtrasRestartHint", "Press the restart key once per method - each one logs its measured time.", "Нажмите клавишу рестарта по разу на каждый способ - в логе будет замеренное время." },
            new[] { "SbraExtrasRecover", "Runs / recover", "Забеги / восстановление" },
            new[] { "SbraExtrasRecordings", "Recordings", "Записи" },
            new[] { "SbraExtrasRecordingsHint", "Recordings are made to BepInEx/SBRA/Runs. Mark one keep so the cleanup leaves it alone.", "Записи сохраняются в BepInEx/SBRA/Runs. Отметьте keep, чтобы очистка их не трогала." },
            new[] { "SbraExtrasData", "Mod data", "Данные мода" },
            new[] { "SbraExtrasOn", "ON", "ВКЛ" },
            new[] { "SbraExtrasOff", "OFF", "ВЫКЛ" },
            new[] { "SbraExtrasRecordRuns", "record every run", "записывать каждый забег" },
            new[] { "SbraExtrasRecording", "Recording", "Идёт запись" },
            new[] { "SbraExtrasRecorderHint", "Off: no capture process is started and nothing is written.", "Выключено: запись не запускается." },
            new[] { "SbraExtrasNoRuns", "No saved runs yet.", "Сохранённых забегов пока нет." },
            new[] { "SbraExtrasKeep", "keep", "хранить" },
            new[] { "SbraExtrasKeepOn", "kept", "оставлен" },
            new[] { "SbraExtrasDelete", "delete", "удалить" },
            new[] { "SbraExtrasOpenFolder", "Open runs folder", "Открыть папку с записями" },
            new[] { "SbraExtrasNote", "note: ", "примечание: " },
            new[] { "SbraExtrasResetMine", "Reset plugin settings", "Сбросить настройки плагина" },
            new[] { "SbraExtrasWipe", "Wipe all speedrun mod data...", "Стереть все данные мода..." },
            new[] { "SbraExtrasWipeAsk", "The mod's configs, presets and records are moved to a backup folder first, then rebuilt from scratch. Sure?", "Конфиги, пресеты и рекорды мода сначала попадут в резервную копию, потом всё с нуля. Уверены?" },
            new[] { "SbraExtrasWipeYes", "YES, wipe it", "ДА, СТЕРЕТЬ" },
            new[] { "SbraExtrasCancel", "cancel", "отмена" },
            new[] { "SbraExtrasWipedOk", "Mod data backed up and cleared. Start the game again for a fresh install.", "Данные мода скопированы и удалены. Перезапустите игру для чистой установки." },
            new[] { "SbraExtrasWipedMine", "Plugin settings reset to defaults.", "Настройки плагина сброшены." },
            new[] { "SbraExtrasWipedFailed", "Could not do that: ", "Не удалось: " },
        };

        /// <summary>
        /// The menu's widgets take localisation keys, so add ours to the mod's own string
        /// table. Values are [English, Russian], matching the mod's ModLanguage order.
        /// </summary>
        private void RegisterLocalisation()
        {
            if (_locKeysRegistered || _locStrings == null) return;
            IDictionary<string, string[]> strings = _locStrings.GetValue(null) as IDictionary<string, string[]>;
            if (strings == null) return;
            for (int i = 0; i < UiText.Length; i++)
            {
                string key = UiText[i][0];
                if (!strings.ContainsKey(key)) strings[key] = new[] { UiText[i][1], UiText[i][2] };
            }
            _locKeysRegistered = true;
        }

        private static readonly Dictionary<string, string[]> FallbackText = BuildFallbackText();

        /// <summary>Used when the menu cannot be reached at all, so nothing falls back to "[key]".</summary>
        private static Dictionary<string, string[]> BuildFallbackText()
        {
            Dictionary<string, string[]> table = new Dictionary<string, string[]>();
            for (int i = 0; i < UiText.Length; i++) table[UiText[i][0]] = new[] { UiText[i][1], UiText[i][2] };
            return table;
        }

        private string Text(string key)
        {
            if (_locText != null)
            {
                try
                {
                    object t = _locText.Invoke(null, new object[] { key });
                    string s = t as string;
                    if (!string.IsNullOrEmpty(s) && s != "[" + key + "]") return s;
                }
                catch (Exception e)
                {
                    LogProblem("localisation", e);
                }
            }
            int language = 0;
            if (_locCurrentGet != null)
            {
                try
                {
                    object cur = _locCurrentGet.Invoke(null, null);
                    if (cur != null) language = Convert.ToInt32(cur);
                }
                catch { }
            }
            string[] pair;
            if (FallbackText.TryGetValue(key, out pair) && language >= 0 && language < pair.Length)
                return pair[language];
            return key;
        }

        // -------------------------------------------------------- view bobbing

        /// <summary>
        /// Applies the current state of the "Disable view bobbing" switch to one camera head.
        /// Called from a prefix on LateUpdate, i.e. before the game reads the amplitudes.
        /// </summary>
        internal void ApplyHeadBob(object headScript, bool disable)
        {
            if (headScript == null) return;
            if (_bobFailures > 20) return;
            try
            {
                BobAccess access;
                Type type = headScript.GetType();
                if (!_bobAccess.TryGetValue(type, out access))
                {
                    access = BobAccess.Build(type);
                    _bobAccess[type] = access;
                }
                if (access == null)
                {
                    _bobFailures++;
                    LogProblem("head bob fields on " + type.FullName);
                    return;
                }
                int change = access.Apply(headScript, disable, _bobSnapshots);
                if (change == 1 && !_loggedBobOff)
                {
                    _loggedBobOff = true;
                    Logger.LogInfo("View bobbing off: the head-bob amplitudes are saved so the "
                                   + "switch can put them back without reloading the level.");
                }
                else if (change == 2)
                {
                    Logger.LogInfo("View bobbing restored.");
                }
            }
            catch (Exception e)
            {
                _bobFailures++;
                LogProblem("head bob", e);
            }
        }

        private readonly Dictionary<Type, BobAccess> _bobAccess = new Dictionary<Type, BobAccess>();

        /// <summary>
        /// The original amplitudes, per camera head. Nothing in the game writes BobHeight /
        /// BobSideMovement / BobSwayAngle after the scene loads, so simply stopping the
        /// zeroing would leave the camera permanently still: the switch has to put the values
        /// back itself for "off" to take effect mid-run.
        /// </summary>
        private readonly Dictionary<int, BobSnapshot> _bobSnapshots = new Dictionary<int, BobSnapshot>();

        private bool _loggedBobOff;

        /// <summary>Field handles for one camera-head script (FP_Head / MetelFP_Head).</summary>
        private sealed class BobAccess
        {
            private readonly FieldInfo _head;
            private readonly FieldInfo _height;
            private readonly FieldInfo _side;
            private readonly FieldInfo _sway;

            private BobAccess(FieldInfo head, FieldInfo height, FieldInfo side, FieldInfo sway)
            {
                _head = head;
                _height = height;
                _side = side;
                _sway = sway;
            }

            public static BobAccess Build(Type headScriptType)
            {
                FieldInfo head = AccessTools.DeclaredField(headScriptType, "headBob");
                if (head == null) return null;
                Type bobType = head.FieldType;
                FieldInfo height = bobType.GetField("BobHeight", All);
                FieldInfo side = bobType.GetField("BobSideMovement", All);
                FieldInfo sway = bobType.GetField("BobSwayAngle", All);
                if (height == null || side == null || sway == null) return null;
                if (height.FieldType != typeof(float) || side.FieldType != typeof(float)
                    || sway.FieldType != typeof(float)) return null;
                return new BobAccess(head, height, side, sway);
            }

            /// <returns>0 nothing changed, 1 bobbing was just switched off, 2 it was restored.</returns>
            public int Apply(object headScript, bool disable, Dictionary<int, BobSnapshot> snapshots)
            {
                object raw = _head.GetValue(headScript);
                UnityEngine.Object bob = raw as UnityEngine.Object;
                // Unity's == overload reports true here for a missing *and* for a destroyed
                // component, which is exactly what we want to skip.
                if (bob == null) return 0;

                int id = ((UnityEngine.Object)headScript).GetInstanceID();
                float height = (float)_height.GetValue(bob);
                float side = (float)_side.GetValue(bob);
                float sway = (float)_sway.GetValue(bob);
                bool moving = height != 0f || side != 0f || sway != 0f;

                if (!disable)
                {
                    BobSnapshot saved;
                    if (snapshots.TryGetValue(id, out saved) && ReferenceEquals(saved.Bob, bob))
                    {
                        _height.SetValue(bob, saved.Values[0]);
                        _side.SetValue(bob, saved.Values[1]);
                        _sway.SetValue(bob, saved.Values[2]);
                        snapshots.Remove(id);
                        return 2;
                    }
                    return 0;
                }

                if (!moving)
                {
                    // Already still: either we zeroed it earlier this run, or something else
                    // did. Either way there is nothing to remember, so do not latch the zeros
                    // as if they were the game's own amplitudes.
                    return 0;
                }

                BobSnapshot known;
                if (!snapshots.TryGetValue(id, out known) || !ReferenceEquals(known.Bob, bob))
                {
                    if (snapshots.Count > 32) PruneDead(snapshots);
                    snapshots[id] = new BobSnapshot(bob, height, side, sway);
                }
                _height.SetValue(bob, 0f);
                _side.SetValue(bob, 0f);
                _sway.SetValue(bob, 0f);
                return 1;
            }

            /// <summary>Drop camera heads that no longer exist (scene reloads recycle instance ids).</summary>
            private static void PruneDead(Dictionary<int, BobSnapshot> snapshots)
            {
                List<int> dead = new List<int>();
                foreach (KeyValuePair<int, BobSnapshot> pair in snapshots)
                {
                    UnityEngine.Object o = pair.Value.Bob;
                    if (o == null) dead.Add(pair.Key);
                }
                for (int i = 0; i < dead.Count; i++) snapshots.Remove(dead[i]);
                if (snapshots.Count > 64) snapshots.Clear();
            }
        }

        /// <summary>One camera head's untouched head-bob amplitudes.</summary>
        private sealed class BobSnapshot
        {
            public readonly UnityEngine.Object Bob;
            public readonly float[] Values;

            public BobSnapshot(UnityEngine.Object bob, float height, float side, float sway)
            {
                Bob = bob;
                Values = new[] { height, side, sway };
            }
        }

        // ------------------------------------------------------------- restart

        /// <summary>
        /// Reloads the level the way GameManager.RestartGame does, but directly and with the
        /// game's own "skip the menu" flags. Returns true when the reload was issued.
        /// </summary>
        internal bool DoInstantRestart(object gameManager)
        {
            string scene = ResolveRestartScene();
            if (string.IsNullOrEmpty(scene)) return false;
            if (gameManager == null) gameManager = FindGameManager();

            try
            {
                try { AudioListener.pause = false; } catch { }
                try { Time.timeScale = 1f; } catch { }

                // the rest of the game's own restart bookkeeping, best effort
                InvokeVoid(gameManager, "CursorController", new object[] { true });   // it takes a bool
                SetMixer(gameManager, "Street");
                SetMixer(gameManager, "UnderWaterOff");

                object session = GetSessionManager();
                if (session == null)
                {
                    // Without the game's own flags the reloaded level would open on the
                    // main menu, which is not a restart - let the original code handle it.
                    Logger.LogWarning("Instant restart unavailable: the game's SessionManager " +
                                      "could not be found. Using the game's own restart.");
                    return false;
                }
                SetField(session, "currentRestartLevel", scene);
                SetField(session, "needWakeUp", false);
                SetField(session, "needSkipMenu", true);

                _restartIssuedAt = Time.realtimeSinceStartup;
                _restartTargetScene = scene;
                _phaseActivated = -1f;
                _phaseStart = -1f;
                _phaseStartGame = -1f;
                _phasePlayable = -1f;
                _nextPlayableCheck = 0f;

                string method = (RestartMethod.Value ?? "auto").Trim().ToLowerInvariant();
                if (method == "game")
                {
                    // the player asked to compare against the stock behaviour
                    return false;
                }
                if (method == "soft")
                {
                    if (SoftReset(gameManager)) return true;
                    Logger.LogWarning("Soft reset is not available yet (the player's start " +
                                      "position has not been recorded); loading the level instead.");
                    method = "sync";
                }

                AsyncOperation staged = _preload;
                _preload = null;
                _preloadedScene = null;

                if (method == "async")
                {
                    AsyncOperation op = SceneManager.LoadSceneAsync(scene);
                    if (op != null)
                    {
                        _lastRestartAt = Time.unscaledTime;
                        Logger.LogInfo("Instant restart: async load of '" + scene + "' started.");
                        return true;
                    }
                    method = "sync";
                }

                if (method == "sync") staged = null;    // deliberately ignore the staged copy

                if (staged != null)
                {
                    // The house is already loaded and waiting: open the gate. If it had not
                    // finished loading yet this simply behaves like a normal async load.
                    try
                    {
                        staged.allowSceneActivation = true;
                        _usedPreload = true;
                        _lastRestartAt = Time.unscaledTime;
                        Logger.LogInfo("Instant restart: switched to the preloaded '" + scene + "' at " +
                                       (staged.progress * 100f).ToString("0") + "% of its load " +
                                       "(no loading screen, no menu, no intro).");
                        return true;
                    }
                    catch (Exception e)
                    {
                        LogProblem("activating the preloaded level", e);
                    }
                }

                _usedPreload = false;
                SceneManager.LoadScene(scene);
                _lastRestartAt = Time.unscaledTime;
                Logger.LogInfo("Instant restart: loaded '" + scene + "' directly " +
                               "(no loading screen, no menu, no intro). Reason no preloaded copy " +
                               "was used: " + (_preloadReason ?? "none staged") + ".");
                return true;
            }
            catch (Exception e)
            {
                Logger.LogError("Instant restart failed, using the game's own restart instead: " + e.Message);
                return false;
            }
        }

        /// <summary>
        /// The only restart that is truly free: no scene is touched at all. The player is put
        /// back where the run started, the attempt timer is reset and control is handed back.
        /// Everything the level already gave away (taken items, opened doors, evidence) stays
        /// as it is, which is why this is offered as a method to test rather than the default.
        /// </summary>
        private bool SoftReset(object gameManager)
        {
            if (!TryGetPlayerTransform(gameManager, out Transform player)) return false;
            if (!_haveRunStartPosition) return false;
            try
            {
                player.position = _runStartPosition;
                player.rotation = _runStartRotation;

                try { Time.timeScale = 1f; } catch { }
                try { AudioListener.pause = false; } catch { }
                InvokeVoid(gameManager, "CursorController", new object[] { true });   // it takes a bool

                InvokeMember(gameManager, "gameTimer", new[] { "ResetTimer", "StartTimer" });

                // the game's own "run is live" tail, minus the 0.5 s delay it normally waits
                InvokeVoid(gameManager, "CancelInvoke", new object[] { "GameStarted" });
                InvokeVoid(gameManager, "StartGame", null);
                if (!InvokeVoid(gameManager, "SetGameStarted", new object[] { true }))
                {
                    try { SetField(gameManager, "isGameStarted", true); } catch { }
                }

                _lastRestartAt = Time.unscaledTime;
                Logger.LogInfo("Soft reset: player returned to the start of the run and the timer " +
                               "was reset without loading the level (no items or doors respawned).");
                return true;
            }
            catch (Exception e)
            {
                Logger.LogError("Soft reset failed: " + e.Message);
                return false;
            }
        }

        private bool TryGetPlayerTransform(object gameManager, out Transform player)
        {
            player = null;
            if (gameManager == null) gameManager = FindGameManager();
            if (gameManager == null) return false;
            try
            {
                FieldInfo field = AccessTools.Field(gameManager.GetType(), "andrew");
                if (field == null) return false;
                Component component = field.GetValue(gameManager) as Component;
                if (component == null) return false;
                player = component.transform;
                return player != null;
            }
            catch (Exception e)
            {
                LogProblem("player transform", e);
                return false;
            }
        }

        private void InvokeMember(object target, string fieldName, string[] methodNames)
        {
            if (target == null) return;
            try
            {
                FieldInfo field = AccessTools.Field(target.GetType(), fieldName);
                if (field == null) return;
                object value = field.GetValue(target);
                if (value == null) return;
                foreach (string name in methodNames) InvokeVoid(value, name, null);
            }
            catch (Exception e) { LogProblem(fieldName, e); }
        }

        /// <summary>
        /// The clip list is a directory scan, and this is called from IMGUI - which runs several
        /// times per frame, for the layout pass and the repaint pass. Scanning the disk on every one
        /// of those is how the menu stutters, so the result is kept for a second and a half and
        /// invalidated by the buttons that change it.
        /// </summary>
        private List<RunClip> CachedClips()
        {
            if (_recorder == null) return null;
            float now = Time.realtimeSinceStartup;
            if (_clipCache != null && _clipCacheFolder == _recorder.Folder && now - _clipCacheAt < 1.5f)
                return _clipCache;
            _clipCacheFolder = _recorder.Folder;
            _clipCacheAt = now;
            _clipCache = _recorder.ListClips();
            return _clipCache;
        }

        /// <summary>The same for the ffmpeg lookup: four File.Exists calls are not per-frame work.</summary>
        private string CachedFfmpeg()
        {
            string configured = RecorderFfmpeg.Value ?? "";
            float now = Time.realtimeSinceStartup;
            if (configured == _ffmpegPathFor && now - _ffmpegPathAt < 5f) return _ffmpegPath;
            _ffmpegPathFor = configured;
            _ffmpegPathAt = now;
            _ffmpegPath = ResolveFfmpegPath();
            return _ffmpegPath;
        }

        // ---------------------------------------------------- the tool's tab index

        /// <summary>
        /// The recordings tab borrows the settings tab, so the tool's own tab index has to be read
        /// and written. These are the only places the plugin touches the tool's fields, and they are
        /// all int/StyleGUI reads with no method calls.
        /// </summary>
        private void CacheTabFields(object menu)
        {
            if (menu == null) return;
            Type t = menu.GetType();
            if (_tabField == null) _tabField = AccessTools.DeclaredField(t, "_tab");
            if (_tabStyleField == null) _tabStyleField = AccessTools.DeclaredField(t, "_tabStyle");
            if (_tabActiveField == null) _tabActiveField = AccessTools.DeclaredField(t, "_tabActiveStyle");
            if (_textEntryField == null) _textEntryField = AccessTools.DeclaredField(t, "_textEntryActive");
        }

        private int ReadInt(object menu)
        {
            try { return _tabField == null ? 4 : Convert.ToInt32(_tabField.GetValue(menu)); }
            catch { return 4; }
        }

        private void WriteInt(object menu, int value)
        {
            try { if (_tabField != null) _tabField.SetValue(menu, value); } catch { }
        }

        private GUIStyle TabStyle(object menu, bool active)
        {
            if (active)
            {
                try
                {
                    object s = _tabActiveField != null ? _tabActiveField.GetValue(menu) : null;
                    if (s is GUIStyle) return (GUIStyle)s;
                }
                catch { }
                return MenuSkin.Button(true);
            }
            try
            {
                object s = _tabStyleField != null ? _tabStyleField.GetValue(menu) : null;
                if (s is GUIStyle) return (GUIStyle)s;
            }
            catch { }
            return MenuSkin.Button(false);
        }

        private string ResolveFfmpegPath()
        {
            string configured = (RecorderFfmpeg.Value ?? "").Trim();
            if (configured.Length == 0) return null;
            try
            {
                if (Path.IsPathRooted(configured)) return File.Exists(configured) ? configured : null;
                string root = Paths.BepInExRootPath;
                string gameRoot = root == null ? null : Path.GetFullPath(Path.Combine(root, ".."));
                string[] candidates =
                {
                    Path.Combine(root ?? "", configured),
                    Path.Combine(gameRoot ?? "", configured),
                    Path.Combine(AppContext.BaseDirectory ?? "", configured),
                    configured
                };
                foreach (string candidate in candidates)
                {
                    try { if (!string.IsNullOrEmpty(candidate) && File.Exists(candidate)) return candidate; }
                    catch { }
                }
            }
            catch (Exception e) { LogProblem("ffmpeg path", e); }
            return null;
        }

        private void OnGameQuitting()
        {
            try { _recorder.Shutdown(); } catch { }
        }

        private string ResolveRestartScene()
        {
            string configured = RestartScene.Value == null ? "" : RestartScene.Value.Trim();
            if (configured.Length == 0) return "Level_A";
            if (string.Equals(configured, "current", StringComparison.OrdinalIgnoreCase))
            {
                try
                {
                    string name = SceneManager.GetActiveScene().name;
                    if (!string.IsNullOrEmpty(name) && name != "Loading") return name;
                }
                catch (Exception e)
                {
                    LogProblem("active scene", e);
                }
                return "Level_A";
            }
            return configured;
        }

        private object FindGameManager()
        {
            try
            {
                if (_gameManagerType == null)
                {
                    _gameManagerType = AccessTools.TypeByName(GameManagerTypeName);
                    if (_gameManagerType == null) return null;
                }
                return UnityEngine.Object.FindObjectOfType(_gameManagerType);
            }
            catch (Exception e)
            {
                LogProblem("game manager lookup", e);
                return null;
            }
        }

        private object GetSessionManager()
        {
            try
            {
                if (_sessionManagerType == null)
                {
                    // The flag that makes the level start without the menu lives on the
                    // game's SessionManager. Refuse to guess: only accept a type that
                    // actually declares needSkipMenu, so a name clash can never send us
                    // down a restart that lands in the main menu.
                    foreach (Type candidate in CandidateTypes(SessionManagerTypeName))
                    {
                        if (AccessTools.Field(candidate, "needSkipMenu") != null)
                        {
                            _sessionManagerType = candidate;
                            break;
                        }
                    }
                    if (_sessionManagerType == null)
                    {
                        LogProblem("SessionManager.needSkipMenu");
                        return null;
                    }
                }
                PropertyInfo instance = _sessionManagerType.GetProperty("Instance", All);
                if (instance != null)
                {
                    object value = instance.GetValue(null, null);
                    if (value != null) return value;
                }
                return UnityEngine.Object.FindObjectOfType(_sessionManagerType);
            }
            catch (Exception e)
            {
                LogProblem("session manager lookup", e);
                return null;
            }
        }

        /// <summary>The named type plus, as a fallback, every loaded type with that name.</summary>
        private static IEnumerable<Type> CandidateTypes(string name)
        {
            Type first = null;
            try { first = AccessTools.TypeByName(name); } catch { }
            if (first != null) yield return first;
            Assembly[] assemblies;
            try { assemblies = AppDomain.CurrentDomain.GetAssemblies(); }
            catch { yield break; }
            foreach (Assembly assembly in assemblies)
            {
                Type[] types;
                try { types = assembly.GetTypes(); }
                catch { continue; }
                foreach (Type type in types)
                {
                    if (type == null || type == first) continue;
                    if (type.FullName == name || type.Name == name) yield return type;
                }
            }
        }

        /// <summary>Calls a method by name, returning false when it is missing or failed.</summary>
        private bool InvokeVoid(object target, string methodName, object[] args)
        {
            if (target == null) return false;
            try
            {
                MethodBase method = AccessTools.Method(target.GetType(), methodName);
                if (method == null) return false;
                method.Invoke(target, args);
                return true;
            }
            catch (Exception e)
            {
                LogProblem(methodName, e);
                return false;
            }
        }

        private void SetMixer(object gameManager, string audioKey)
        {
            if (gameManager == null) return;
            try
            {
                FieldInfo field = AccessTools.Field(gameManager.GetType(), "mixerAudio");
                if (field == null) return;
                object mixer = field.GetValue(gameManager);
                if (mixer == null) return;
                MethodBase method = AccessTools.Method(mixer.GetType(), "SetAudioData",
                    new[] { typeof(string) });
                if (method == null) return;
                method.Invoke(mixer, new object[] { audioKey });
            }
            catch (Exception e)
            {
                LogProblem("mixer audio " + audioKey, e);
            }
        }

        private static void SetField(object target, string fieldName, object value)
        {
            if (target == null) return;
            FieldInfo field = AccessTools.Field(target.GetType(), fieldName);
            if (field == null) return;
            field.SetValue(target, value);
        }

        /// <summary>
        /// Picks up the setting from the earlier standalone SBRA.ViewBob plugin so that
        /// upgrading keeps the player's choice instead of silently turning bobbing back on.
        /// </summary>
        private bool ReadLegacyViewBobSetting()
        {
            try
            {
                string file = Path.Combine(Paths.ConfigPath, "sbra.viewbob.cfg");
                if (!File.Exists(file)) return false;
                foreach (string raw in File.ReadAllLines(file))
                {
                    string line = raw.Trim();
                    if (!line.StartsWith("DisableViewBobbing", StringComparison.OrdinalIgnoreCase)) continue;
                    int equals = line.IndexOf('=');
                    if (equals < 0) continue;
                    string value = line.Substring(equals + 1).Trim();
                    return value.Equals("true", StringComparison.OrdinalIgnoreCase) || value == "1";
                }
            }
            catch (Exception e)
            {
                LogProblem("legacy config", e);
            }
            return false;
        }

        private void LogOnce(string key, string message)
        {
            if (_loggedProblems.Add(key)) Logger.LogInfo(message);
        }

        private void LogProblem(string what, Exception e)
        {
            if (_loggedProblems.Add(what))
                Logger.LogInfo("[SBRA Extras] " + what + ": " + e.Message);
        }

        private void LogProblem(string what)
        {
            if (_loggedProblems.Add(what))
                Logger.LogInfo("[SBRA Extras] " + what + " not found - feature unavailable until the mod menu is present.");
        }

        // ---------------------------------------------------------------- hooks

        /// <summary>Harmony prefix methods. All are static and never throw.</summary>
        internal static class Hooks
        {
            // ---------- placement of the extra cards ----------

            /// <summary>
            /// Prefix on ModMenu.Draw, the method that draws the whole window once per frame while
            /// the menu is open. It anchors the once-per-frame flag, says that the menu is open, and
            /// hands over the instance: BeginCard and EndCard are instance methods, and EndCard in
            /// particular cannot be invoked on a null target.
            /// </summary>
            public static void MenuDrawPrefix(object __instance)
            {
                var p = Instance;
                if (p == null) return;
                if (__instance != null) p._menu = __instance;
            }

            /// <summary>
            /// Prefix on ModMenu.DrawWindow, which only runs while the window is on screen: the
            /// signal the side-panel fallback uses to know the menu is actually open.
            /// </summary>
            public static void MenuWindowPrefix(object __instance)
            {
                var p = Instance;
                if (p == null) return;
                if (__instance != null) p._menu = __instance;
                p._menuDrawnFrame = Time.frameCount;
            }

            /// <summary>
            /// Prefix on Loc.F(key, args). The tool's header is drawn as Loc.F("Version", "3.0.3"),
            /// so that argument is where our own version can be substituted. Only the "Version" key
            /// is touched; every other formatted string in the menu passes straight through. This is
            /// also the visible proof of which build is loaded, which is what v3.2.0 was missing.
            /// </summary>
            public static bool MenuVersionPrefix([HarmonyArgument(0)] string key,
                                                 [HarmonyArgument(1)] object[] args)
            {
                var p = Instance;
                if (p == null || args == null || args.Length == 0) return true;
                string value = args[0] as string;
                if (value == null) return true;

                // Matched by key, and also by shape: if a future tool build renames the key, a
                // bare "x.y.z" argument is still only ever the header's version.
                if (key != "Version" && !LooksLikeVersion(value)) return true;

                // Terse, because the header is a small grey label; the full explanation is in the
                // Mod data card's "status:" line and in LogOutput.log.
                args[0] = "v" + ModPackVersion;
                return true;
            }

            /// <summary>True for "3.0.3" / "3.0", and for nothing else the menu formats.</summary>
            private static bool LooksLikeVersion(string value)
            {
                if (string.IsNullOrEmpty(value) || value.Length > 8) return false;
                int dots = 0;
                for (int i = 0; i < value.Length; i++)
                {
                    char c = value[i];
                    if (c == '.') { dots++; continue; }
                    if (c < '0' || c > '9') return false;
                }
                return dots >= 1;
            }

            // ---------- the look, and the recordings tab ----------

            /// <summary>
            /// Prefix on the tool's Rounded(name, color, radius). Every panel, button, row, switch
            /// and thumb in that menu is drawn from a texture this one method generates, so asking
            /// it for a radius of zero turns the whole interface into rectangles. It changes nothing
            /// about layout, and the tool keeps its own texture cache keyed by name, so there is no
            /// rebuild loop.
            /// </summary>
            public static void RoundedPrefix([HarmonyArgument(2)] ref int radius)
            {
                var p = Instance;
                if (p == null || !p.RestyleMenu.Value) return;
                radius = 0;
            }

            /// <summary>The window's blurred drop shadow becomes an empty texture.</summary>
            public static void RoundedPostfix([HarmonyArgument(0)] string name, ref Texture2D __result)
            {
                var p = Instance;
                if (p == null || !p.RestyleMenu.Value) return;
                if (name == null || !name.ToLowerInvariant().Contains("shadow")) return;
                __result = MenuSkin.Invisible();
            }

            /// <summary>
            /// Prefix on ApplyTheme(theme): the theme's colours are taken to grey scale *before* the
            /// tool applies them. Greyed once, the theme object then keeps producing the same values,
            /// so this settles instead of fighting the tool every time it writes its palette back -
            /// which is what made the interface rebuild its textures and stutter once a second.
            /// </summary>
            public static void ThemePrefix(object __0)
            {
                var p = Instance;
                if (p == null || !p.RestyleMenu.Value) return;
                try { MenuSkin.GreyTheme(__0); } catch { }
            }

            /// <summary>
            /// Prefix on DrawTab(index, key). While the last tab button is being drawn the menu's tab
            /// index is parked out of range on purpose, so no button renders as active; TabRowPostfix
            /// puts it back before the tool reaches its scroll view, which is indexed by that number.
            /// </summary>
            public static void TabRowPrefix(object __instance, int index)
            {
                var p = Instance;
                if (p == null || index != 4 || !p._tabPostOk) return;   // never park without the restore
                p.CacheTabFields(__instance);
                p._tabSaved = p.ReadInt(__instance);
                p.WriteInt(__instance, -1);
            }

            /// <summary>
            /// Postfix on DrawTab: after the tool's own five buttons, one more is drawn in the same
            /// row - Recordings. It is not a real tab index (the tool's scroll positions are stored
            /// per index, and an unknown one would throw), it is the settings tab with its contents
            /// swapped by RecordingsBodyPrefix.
            /// </summary>
            public static void TabRowPostfix(object __instance, int index)
            {
                var p = Instance;
                if (p == null) return;

                if (index != 4)
                {
                    // Any other tab taken: the recordings view is no longer showing.
                    if (p._recTab && p.ReadInt(__instance) != 4) p._recTab = false;
                    return;
                }

                bool mine = p._recTab;
                bool clicked = false;
                try
                {
                    GUIStyle style = p.TabStyle(__instance, mine);
                    GUILayout.Space(6f);
                    clicked = GUILayout.Button(p.Text("SbraExtrasRecordings"), style, GUILayout.Height(42f));
                    if (clicked) p._recTab = !mine;
                }
                catch (Exception e) { p.LogProblem("recordings tab", e); }
                finally
                {
                    // Whatever happened above, the tab index goes back. Leaving it parked would make
                    // the tool index its per-tab scroll position out of range every frame.
                    p.WriteInt(__instance, clicked && p._recTab ? 4 : p._tabSaved);
                }

            }

            /// <summary>
            /// Prefix on DrawSettings: while the Recordings tab is the one the player picked, the
            /// settings contents are replaced by the recordings list. Their drawing is skipped whole,
            /// so no card of theirs is left half open.
            /// </summary>
            public static bool RecordingsBodyPrefix(object __instance)
            {
                var p = Instance;
                if (p == null || !p._recTab) return true;
                p._menu = __instance;
                p.DrawRecordingCard(__instance);
                return false;
            }

            // ---------- where the plugin's own cards go ----------

            public static void SettingsPassPrefix(object __instance)
            {
                var p = Instance;
                if (p == null) return;
                if (__instance != null) p._menu = __instance;
                p._inSettings = true;
            }

            /// <summary>
            /// The plugin's cards go here, just before the appearance card: inside the settings tab's
            /// own scroll view, which is where v3.1.x drew them and the one position that has worked
            /// on every version of the tool. One position, drawn on every IMGUI pass, so the layout
            /// and repaint passes always make the same calls.
            /// </summary>
            public static void SettingsPassFallback(object __instance)
            {
                var p = Instance;
                if (p == null || p._recTab) return;
                if (__instance != null) p._menu = __instance;
                try { p.DrawSettingsCards(__instance); p._cardsDrawn = true; }
                catch (Exception e) { p.LogProblem("cards", e); }
            }

            /// <summary>Prefix on GameStateService.TryRestart - the mod's restart hotkey.</summary>
            public static bool TryRestartPrefix(object __instance, ref bool __result)
            {
                var p = Instance;
                if (p == null || !p.InstantRestart.Value) return true;
                if (Time.unscaledTime - p._lastRestartAt < 0.5f)
                {
                    __result = true;
                    return false;
                }
                if (!CanRestart(__instance))
                {
                    // Beaten the game, died on the end screen, mid-intro - the tool refuses the
                    // restart in those states, but reloading the level still works, and the key
                    // is supposed to mean "put me back at the start". DoInstantRestart checks
                    // everything it needs by itself and returns false if it cannot.
                    p.LogOnce("canrestart", "Restart note: the speedrun tool reported that a " +
                                "restart is not possible in this state; restarting the level anyway.");
                }

                // Declare the intent first: if the mod then reaches the game's own RestartGame
                // (older versions of the tool do exactly that) the prefix there is allowed to
                // take the instant path too.
                p._restartIntentUntil = Time.unscaledTime + 3f;

                object manager = ReadField(__instance, "_manager");
                if (manager == null) manager = p.FindGameManager();
                if (manager == null) return true;

                if (p.DoInstantRestart(manager))
                {
                    __result = true;
                    p._restartIntentUntil = -100f;
                    return false;
                }
                p._restartIntentUntil = -100f;
                return true;
            }

            /// <summary>
            /// Prefix on GameManager.RestartGame. The game calls this method for more than one
            /// reason - the pause menu's "leave to the main menu" button runs it as well - so it
            /// is only diverted while the mod's restart hotkey is in flight. Any other caller
            /// keeps the original behaviour and ends up in the menu like before.
            /// </summary>
            public static bool RestartGamePrefix(object __instance)
            {
                var p = Instance;
                if (p == null || !p.InstantRestart.Value) return true;
                if (Time.unscaledTime > p._restartIntentUntil) return true;   // not our restart
                p._restartIntentUntil = -100f;
                if (Time.unscaledTime - p._lastRestartAt < 0.5f) return false;
                if (p.DoInstantRestart(__instance)) return false;
                return true;
            }

            /// <summary>
            /// Prefix on FP_Head.LateUpdate / MetelFP_Head.LateUpdate. Runs in both states:
            /// zeroing the amplitudes while the switch is on, putting them back the frame
            /// after it is turned off so bobbing returns without reloading the level.
            /// </summary>
            public static void HeadBobPrefix(object __instance)
            {
                var p = Instance;
                if (p == null) return;
                p.ApplyHeadBob(__instance, p.DisableViewBobbing.Value);
            }

            /// <summary>Postfix on GameManager.Start, for the restart timing log.</summary>
            public static void RestartTimingPostfix()
            {
                var p = Instance;
                if (p == null) return;
                try { p.NoteGameManagerStartPhase(); } catch { }
            }

            /// <summary>Postfix on GameManager.StartGame, for the restart timing log.</summary>
            public static void StartGameTimingPostfix()
            {
                var p = Instance;
                if (p == null) return;
                try { p.NoteStartGamePhase(); } catch { }
                try { p.OnRunStarted(); } catch { }
            }

            /// <summary>Prefix that switches a method off (used for the legacy plugin).</summary>
            public static bool AlwaysFalse()
            {
                return false;
            }

            private static bool CanRestart(object stateService)
            {
                if (stateService == null) return true;
                try
                {
                    MethodInfo getter = AccessTools.PropertyGetter(stateService.GetType(), "CanRestart");
                    if (getter == null) return true;
                    object value = getter.Invoke(stateService, null);
                    return !(value is bool) || (bool)value;
                }
                catch
                {
                    return true;
                }
            }

            private static object ReadField(object target, string fieldName)
            {
                if (target == null) return null;
                try
                {
                    FieldInfo field = AccessTools.Field(target.GetType(), fieldName);
                    return field == null ? null : field.GetValue(target);
                }
                catch
                {
                    return null;
                }
            }
        }
    }
}
