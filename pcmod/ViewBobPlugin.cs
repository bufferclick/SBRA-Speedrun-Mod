using System;
using System.Collections.Generic;
using System.Reflection;
using BepInEx;
using BepInEx.Configuration;
using UnityEngine;

namespace SbraViewBob
{
    /// <summary>
    /// PC counterpart of the mobile mod's "Disable view bobbing" toggle.
    /// FP_Head.LateUpdate reads HeadBob.BobHeight / BobSideMovement /
    /// BobSwayAngle every frame, so zeroing those amplitudes stops walk
    /// bobbing without touching the camera rig.
    /// Toggle with the configured key (default B) or the config entry.
    /// </summary>
    [BepInPlugin("sbra.viewbob", "SBRA View Bobbing Toggle", "1.0.0")]
    public class ViewBobPlugin : BaseUnityPlugin
    {
        private ConfigEntry<bool> _disable;
        private ConfigEntry<KeyboardShortcut> _key;
        private readonly Dictionary<int, float[]> _saved = new Dictionary<int, float[]>();
        private float _noticeUntil;
        private string _notice = "";
        private Type _headBobType;
        private FieldInfo _fHeight;
        private FieldInfo _fSide;
        private FieldInfo _fSway;

        private void Awake()
        {
            _disable = Config.Bind("ViewBob", "DisableViewBobbing", false,
                "Disable walk view-bobbing (zeroes HeadBob amplitudes).");
            _key = Config.Bind("ViewBob", "ToggleKey", new KeyboardShortcut(KeyCode.B),
                "Toggle view-bobbing disable at runtime.");
            ResolveType();
        }

        private void ResolveType()
        {
            try
            {
                Assembly gameAsm = null;
                foreach (var asm in AppDomain.CurrentDomain.GetAssemblies())
                {
                    if (asm.GetName().Name == "Assembly-CSharp") { gameAsm = asm; break; }
                }
                if (gameAsm == null) return;
                _headBobType = gameAsm.GetType("LinkedSquad.PlayerControls.HeadBob");
                if (_headBobType == null) return;
                _fHeight = GetField("BobHeight");
                _fSide = GetField("BobSideMovement");
                _fSway = GetField("BobSwayAngle");
            }
            catch (Exception e)
            {
                Logger.LogError("ViewBob type resolve failed: " + e.Message);
            }
        }

        private FieldInfo GetField(string name)
        {
            return _headBobType.GetField(name,
                BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic);
        }

        private static float GetF(FieldInfo f, object o)
        {
            try { return f != null ? (float)f.GetValue(o) : 0f; }
            catch { return 0f; }
        }

        private static void SetF(FieldInfo f, object o, float v)
        {
            try { if (f != null) f.SetValue(o, v); }
            catch { }
        }

        private void Update()
        {
            if (_headBobType == null)
            {
                ResolveType();
                if (_headBobType == null) return;
            }

            if (_key.Value.IsDown())
            {
                _disable.Value = !_disable.Value;
                Config.Save();
                _notice = _disable.Value ? "View bobbing: OFF" : "View bobbing: ON";
                _noticeUntil = Time.realtimeSinceStartup + 2f;
                Logger.LogInfo(_notice);
            }

            var objs = UnityEngine.Object.FindObjectsOfType(_headBobType);
            if (_disable.Value)
            {
                foreach (var o in objs)
                {
                    int id = o.GetInstanceID();
                    float[] s;
                    if (!_saved.TryGetValue(id, out s))
                    {
                        s = new[] { GetF(_fHeight, o), GetF(_fSide, o), GetF(_fSway, o) };
                        _saved[id] = s;
                    }
                    SetF(_fHeight, o, 0f);
                    SetF(_fSide, o, 0f);
                    SetF(_fSway, o, 0f);
                }
            }
            else if (_saved.Count > 0)
            {
                foreach (var o in objs)
                {
                    float[] s;
                    if (_saved.TryGetValue(o.GetInstanceID(), out s))
                    {
                        SetF(_fHeight, o, s[0]);
                        SetF(_fSide, o, s[1]);
                        SetF(_fSway, o, s[2]);
                    }
                }
                _saved.Clear();
            }
        }

        private void OnGUI()
        {
            if (Time.realtimeSinceStartup < _noticeUntil && _notice.Length > 0)
            {
                var style = new GUIStyle(GUI.skin.label)
                {
                    fontSize = 18,
                    fontStyle = FontStyle.Bold
                };
                style.normal.textColor = Color.white;
                GUI.Label(new Rect(16, 16, 420, 30), _notice, style);
            }
        }
    }
}
