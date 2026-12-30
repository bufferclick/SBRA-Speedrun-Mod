using System;
using System.Collections.Generic;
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
        public const string PluginVersion = "1.0.0";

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
        public ConfigEntry<bool> InstantRestart;
        public ConfigEntry<string> RestartScene;

        // ---------------------------------------------------------------- state

        private Harmony _harmony;
        private bool _menuHooked;
        private bool _restartHooked;
        private bool _bobHooked;
        private bool _legacyHooked;
        private float _nextAttempt;
        internal float _lastRestartAt = -100f;

        // mod-menu widgets, resolved by reflection
        private MethodInfo _beginCard;
        private MethodInfo _drawToggle;
        private MethodInfo _endCard;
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

            bool bobDefault = ReadLegacyViewBobSetting();
            DisableViewBobbing = Config.Bind("Camera", "Disable view bobbing", bobDefault,
                "Stops the camera from bobbing while walking and running. " +
                "Also available as a switch in the mod menu, Settings tab.");
            InstantRestart = Config.Bind("Restart", "Instant restart", true,
                "The restart hotkey loads the level immediately: no loading bar, no main " +
                "menu, no intro cutscene. Same difficulty, same run settings.");
            RestartScene = Config.Bind("Restart", "Restart scene", "Level_A",
                "Scene loaded by the instant restart. The game's own loading screen always " +
                "returns to Level_A. Use 'current' to reload whatever scene you are in.");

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
            if (IsComplete) return;
            if (Time.realtimeSinceStartup < _nextAttempt) return;
            _nextAttempt = Time.realtimeSinceStartup + 3f;
            TryHookEverything();
        }

        private void OnDestroy()
        {
            try
            {
                AppDomain.CurrentDomain.AssemblyLoad -= OnAssemblyLoad;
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
            if (!_menuHooked) _menuHooked = AddPrefix(MenuTypeName, "DrawAppearance", "DrawSettingsCardPrefix");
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
            if (IsComplete)
            {
                try { AppDomain.CurrentDomain.AssemblyLoad -= OnAssemblyLoad; } catch { }
            }
        }

        private bool AddPrefix(string typeName, string methodName, string patchName)
        {
            try
            {
                Type t = AccessTools.TypeByName(typeName);
                if (t == null) return false;
                MethodBase target = AccessTools.DeclaredMethod(t, methodName);
                if (target == null) target = AccessTools.Method(t, methodName);
                if (target == null)
                {
                    LogProblem("method " + typeName + "." + methodName);
                    return false;
                }
                MethodInfo patch = AccessTools.DeclaredMethod(typeof(Hooks), patchName);
                if (patch == null) return false;
                _harmony.Patch(target, prefix: new HarmonyMethod(patch));
                Logger.LogInfo("Hooked " + typeName + "." + methodName + " (" + patchName + ").");
                return true;
            }
            catch (Exception e)
            {
                LogProblem("hook " + typeName + "." + methodName, e);
                return true;    // do not keep retrying a method that explodes
            }
        }

        // ---------------------------------------------------------- settings row

        /// <summary>
        /// Called from a prefix on ModMenu.DrawAppearance, which the settings tab invokes
        /// between the "Interface" card and the "Appearance" card. That is inside the tab's
        /// vertical layout group, so drawing a card here makes it part of the menu.
        /// </summary>
        internal void DrawCameraCard(object menu)
        {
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

            bool began = false;
            try
            {
                if (_beginCard != null)
                {
                    _beginCard.Invoke(menu, new object[] { CardKey });
                    began = true;
                }
                else
                {
                    GUILayout.BeginVertical();
                    began = true;
                    GUILayout.Label(Text(CardKey));
                    GUILayout.Space(8f);
                }

                bool current = DisableViewBobbing.Value;
                bool next = current;

                if (_drawToggle != null && _locKeysRegistered)
                {
                    object result = _drawToggle.Invoke(menu, new object[] { ToggleKey, current, true });
                    if (result is bool flagged) next = flagged;
                }
                else
                {
                    next = DrawFallbackToggle(current);
                }

                if (next != current)
                {
                    DisableViewBobbing.Value = next;
                    try { Config.Save(); } catch { }
                    Logger.LogInfo("View bobbing " + (next ? "disabled" : "enabled") + " from the mod menu.");
                }
            }
            catch (Exception e)
            {
                LogProblem("camera card", e);
            }
            finally
            {
                if (began)
                {
                    try
                    {
                        if (_endCard != null) _endCard.Invoke(null, null);
                        else GUILayout.EndVertical();
                        GUILayout.Space(10f);
                    }
                    catch (Exception e)
                    {
                        LogProblem("camera card end", e);
                    }
                }
            }
        }

        private void ResolveMenuWidgets(Type menuType)
        {
            if (_beginCard == null) _beginCard = AccessTools.DeclaredMethod(menuType, "BeginCard");
            if (_drawToggle == null) _drawToggle = AccessTools.DeclaredMethod(menuType, "DrawToggle");
            if (_endCard == null) _endCard = AccessTools.DeclaredMethod(menuType, "EndCard");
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

        /// <summary>
        /// The menu's widgets take localisation keys, so add ours to the mod's own string
        /// table. Values are [English, Russian], matching the mod's ModLanguage order.
        /// </summary>
        private void RegisterLocalisation()
        {
            if (_locKeysRegistered || _locStrings == null) return;
            var strings = _locStrings.GetValue(null) as IDictionary<string, string[]>;
            if (strings == null) return;
            if (!strings.ContainsKey(CardKey))
                strings[CardKey] = new[] { "Camera", "Камера" };
            if (!strings.ContainsKey(ToggleKey))
                strings[ToggleKey] = new[] { "Disable view bobbing", "Отключить покачивание камеры" };
            _locKeysRegistered = true;
        }

        private bool DrawFallbackToggle(bool current)
        {
            GUILayout.BeginHorizontal();
            GUILayout.Label(Text(ToggleKey), GUILayout.ExpandWidth(true));
            string state = current ? Text("Enabled") : Text("Disabled");
            bool clicked = GUILayout.Button(state, GUILayout.Width(88f), GUILayout.Height(34f));
            GUILayout.EndHorizontal();
            return clicked ? !current : current;
        }

        private static readonly Dictionary<string, string[]> FallbackText = new Dictionary<string, string[]>
        {
            { CardKey, new[] { "Camera", "Камера" } },
            { ToggleKey, new[] { "Disable view bobbing", "Отключить покачивание камеры" } },
            { "Enabled", new[] { "Enabled", "Включено" } },
            { "Disabled", new[] { "Disabled", "Выключено" } },
        };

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
                InvokeVoid(gameManager, "CursorController", new object[] { 1 });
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

                SceneManager.LoadScene(scene);
                _lastRestartAt = Time.unscaledTime;
                Logger.LogInfo("Instant restart: loaded '" + scene + "' directly " +
                               "(no loading screen, no menu, no intro).");
                return true;
            }
            catch (Exception e)
            {
                Logger.LogError("Instant restart failed, using the game's own restart instead: " + e.Message);
                return false;
            }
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

        private void InvokeVoid(object target, string methodName, object[] args)
        {
            if (target == null) return;
            try
            {
                MethodBase method = AccessTools.Method(target.GetType(), methodName);
                if (method == null) return;
                method.Invoke(target, args);
            }
            catch (Exception e)
            {
                LogProblem(methodName, e);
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
            /// <summary>Prefix on ModMenu.DrawAppearance: draw our card before it.</summary>
            public static void DrawSettingsCardPrefix(object __instance)
            {
                var p = Instance;
                if (p == null) return;
                try { p.DrawCameraCard(__instance); }
                catch { }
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
                if (!CanRestart(__instance)) return true;

                object manager = ReadField(__instance, "_manager");
                if (manager == null) manager = p.FindGameManager();
                if (manager == null) return true;

                if (p.DoInstantRestart(manager))
                {
                    __result = true;
                    return false;
                }
                return true;
            }

            /// <summary>Prefix on GameManager.RestartGame - the game's own restart button.</summary>
            public static bool RestartGamePrefix(object __instance)
            {
                var p = Instance;
                if (p == null || !p.InstantRestart.Value) return true;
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
