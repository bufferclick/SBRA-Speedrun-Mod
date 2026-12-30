using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Text;
using UnityEngine;

namespace SbraSpeedrunExtras
{
    /// <summary>
    /// Drives an external ffmpeg process to capture the game window, and keeps the newest few
    /// run clips on disk.
    ///
    /// Why an external process: Unity cannot encode video. There is no H.264/HEVC encoder in the
    /// engine, and the only in-engine way to get frames out (ReadPixels into a Texture2D) costs
    /// about 8 MB of RGBA per 1080p frame, so 60 fps would push ~500 MB/s through managed memory
    /// and starve the game before a single byte was encoded. A separate ffmpeg process does the
    /// capture and encoding on its own threads, which is also what OBS/ShadowPlay do.
    ///
    /// Memory is kept down deliberately, without dropping visible quality:
    ///   -gdigrab with -i title=&lt;window&gt; grabs only the window rectangle, not the desktop
    ///    (no full-screen staging buffer, no scaling buffer).
    ///   --tune zerolatency -preset veryfast: no lookahead, so x264 keeps ~1 frame in flight
    ///    instead of the ~2-3 s of frames the medium/default presets queue.
    ///   --profile high -crf &lt;configurable, default 19&gt;: visually lossless for game content;
    ///    quality does not depend on the preset, only speed and memory do.
    ///   --pix_fmt yuv420p + no -vf scale: one conversion, no resize copy.
    ///   --max_muxing_queue_size 512 and -f mp4 -movflags +faststart: bounds the muxer buffer.
    ///   --no -map -vn/-dn, -hide_banner -loglevel error -nostats: nothing extra parsed/buffered.
    ///   --x264 params: -rc-lookahead 0 -ref 2 -mbtree 0 cut the encoder's reference/lookahead
    ///    pools, which is the bulk of ffmpeg's RSS for a 1080p60 job.
    /// </summary>
    internal sealed class RunRecorder
    {
        private Process _process;
        private string _currentFile;
        private float _startedAtRealtime;
        private bool _stopping;

        public string LastError;
        public string Folder;

        public bool IsRecording { get { return _process != null && !_stopping; } }

        public RunRecorder(string folder)
        {
            Folder = folder;
        }

        // ------------------------------------------------------------------ recording

        /// <summary>
        /// Starts a new clip. Any clip still open is finalised first, so pressing the restart
        /// key both saves the finished run and begins recording the next one.
        /// </summary>
        public void StartNewRun(string ffmpegPath, string windowTitle, string audioDevice,
                                int fps, int crf, int maxSeconds, string tag)
        {
            StopCurrent();

            if (string.IsNullOrEmpty(ffmpegPath) || !File.Exists(ffmpegPath))
            {
                LastError = "ffmpeg.exe was not found at '" + ffmpegPath + "'";
                return;
            }
            if (string.IsNullOrEmpty(windowTitle))
            {
                LastError = "no window title configured";
                return;
            }

            try
            {
                Directory.CreateDirectory(Folder);
                string name = "run-" + DateTime.Now.ToString("yyyyMMdd-HHmmss", CultureInfo.InvariantCulture);
                if (!string.IsNullOrEmpty(tag)) name += "-" + Sanitise(tag);
                name += ".part.mp4";
                _currentFile = Path.Combine(Folder, name);

                string arguments = BuildArguments(windowTitle, audioDevice, fps, crf, maxSeconds, _currentFile);

                ProcessStartInfo info = new ProcessStartInfo
                {
                    FileName = ffmpegPath,
                    Arguments = arguments,
                    UseShellExecute = false,
                    RedirectStandardInput = true,     // so the clip is closed with 'q' and stays valid
                    RedirectStandardError = true,     // to pick up the one error line we care about
                    CreateNoWindow = true,
                    WorkingDirectory = Path.GetDirectoryName(ffmpegPath) ?? Directory.GetCurrentDirectory()
                };

                _process = new Process { StartInfo = info, EnableRaisingEvents = true };
                _process.ErrorDataReceived += OnErrorLine;
                _process.Exited += (s, e) => { /* handled by StopCurrent / polling */ };
                _process.Start();
                _process.BeginErrorReadLine();
                _startedAtRealtime = UnityEngine.Time.realtimeSinceStartup;
                _stopping = false;
                LastError = null;
            }
            catch (Exception e)
            {
                LastError = "could not start ffmpeg: " + e.Message;
                _process = null;
                _currentFile = null;
            }
        }

        private string BuildArguments(string windowTitle, string audioDevice, int fps,
                                      int crf, int maxSeconds, string target)
        {
            if (fps <= 0 || fps > 240) fps = 60;

            StringBuilder sb = new StringBuilder();
            sb.Append("-hide_banner -loglevel error -nostats -y ");
            sb.Append("-f gdigrab -framerate ").Append(fps)
              .Append(" -draw_mouse 0 -offset_x 0 -offset_y 0 ");
            sb.Append("-i title=\"").Append(Escape(windowTitle)).Append("\" ");

            bool withAudio = !string.IsNullOrEmpty(audioDevice);
            if (withAudio)
            {
                sb.Append("-f dshow -i audio=\"").Append(Escape(audioDevice)).Append("\" ");
            }

            sb.Append("-c:v libx264 -preset veryfast -tune zerolatency -profile:v high ");
            sb.Append("-crf ").Append(crf.ToString(CultureInfo.InvariantCulture)).Append(" ");
            sb.Append("-pix_fmt yuv420p -g ").Append(fps * 2).Append(" ");
            sb.Append("-x264-params rc-lookahead=0:ref=2:mbtree=0:keyint=").Append(fps * 2).Append(":min-keyint=").Append(fps).Append(" ");
            sb.Append(withAudio ? "-c:a aac -b:a 128k -shortest " : "-an ");
            sb.Append("-f mp4 -movflags +faststart -max_muxing_queue_size 512 ");
            if (maxSeconds > 0) sb.Append("-t ").Append(maxSeconds).Append(" ");
            sb.Append("\"").Append(Escape(target)).Append("\"");
            return sb.ToString();
        }

        private static string Escape(string value)
        {
            return value == null ? string.Empty : value.Replace("\"", "\\\"");
        }

        private static string Sanitise(string value)
        {
            StringBuilder sb = new StringBuilder();
            foreach (char c in value)
            {
                if (char.IsLetterOrDigit(c) || c == '-' || c == '_' || c == '.') sb.Append(c);
                else if (sb.Length > 0 && sb[sb.Length - 1] != '-') sb.Append('-');
            }
            return sb.ToString();
        }

        private void OnErrorLine(object sender, DataReceivedEventArgs e)
        {
            if (string.IsNullOrEmpty(e.Data)) return;
            // ffmpeg only prints on trouble at -loglevel error, so keep the last such line.
            LastError = e.Data;
        }

        /// <summary>
        /// Closes the clip. ffmpeg is asked to quit over stdin, which makes it write the mp4
        /// index; killing it instead would leave an unplayable file.
        /// </summary>
        public string StopCurrent()
        {
            Process process = _process;
            string file = _currentFile;
            _process = null;
            _currentFile = null;

            if (process == null) return null;
            _stopping = true;

            try
            {
                if (!process.HasExited)
                {
                    try { process.StandardInput.Write("q"); process.StandardInput.Flush(); } catch { }
                    if (!process.WaitForExit(4000))
                    {
                        try { process.Kill(); } catch { }
                        try { process.WaitForExit(2000); } catch { }
                    }
                }
            }
            catch (Exception e)
            {
                LastError = "closing ffmpeg failed: " + e.Message;
            }
            finally
            {
                try { process.Dispose(); } catch { }
            }

            if (string.IsNullOrEmpty(file) || !File.Exists(file)) return null;

            // rename to a friendly name that carries the run length
            double seconds = UnityEngine.Time.realtimeSinceStartup - _startedAtRealtime;
            string final = Path.Combine(Path.GetDirectoryName(file),
                                        Path.GetFileNameWithoutExtension(Path.GetFileNameWithoutExtension(file)) +
                                        "_" + FormatLength(seconds) + ".mp4");
            try
            {
                if (File.Exists(final)) File.Delete(final);
                File.Move(file, final);
                return final;
            }
            catch (Exception e)
            {
                LastError = "could not rename the clip: " + e.Message;
                return file;
            }
        }

        public static string FormatLength(double seconds)
        {
            if (seconds < 0) seconds = 0;
            int total = (int)Math.Round(seconds);
            int m = total / 60, s = total % 60;
            return m.ToString(CultureInfo.InvariantCulture) + "m" +
                   s.ToString("00", CultureInfo.InvariantCulture) + "s";
        }

        // ---------------------------------------------------------------------- files

        /// <summary>Newest first. Includes half-written .part.mp4 files so they are never lost.</summary>
        public List<RunClip> ListClips()
        {
            List<RunClip> clips = new List<RunClip>();
            try
            {
                if (!Directory.Exists(Folder)) return clips;
                foreach (string file in Directory.GetFiles(Folder, "*.mp4", SearchOption.TopDirectoryOnly))
                {
                    try
                    {
                        FileInfo info = new FileInfo(file);
                        if (!info.Exists) continue;
                        RunClip clip = new RunClip();
                        clip.Path = file;
                        clip.Name = info.Name;
                        clip.Bytes = info.Length;
                        clip.Modified = info.LastWriteTime;
                        clip.Protected = File.Exists(Path.ChangeExtension(file, ".keep")) ||
                                        File.Exists(file + ".keep");
                        clips.Add(clip);
                    }
                    catch { }
                }
                clips.Sort(delegate (RunClip a, RunClip b) { return b.Modified.CompareTo(a.Modified); });
            }
            catch (Exception e)
            {
                LastError = "could not list the runs folder: " + e.Message;
            }
            return clips;
        }

        /// <summary>
        /// Keeps the newest <paramref name="keep"/> unprotected clips; clips marked "keep" stay
        /// until the player releases them.
        /// </summary>
        public int Rotate(int keep)
        {
            if (keep < 1) keep = 1;
            int removed = 0;
            List<RunClip> clips = ListClips();
            int seen = 0;
            foreach (RunClip clip in clips)
            {
                if (clip.Path == _currentFile) continue;             // the clip being recorded now
                if (clip.Protected) continue;
                if (seen >= keep)
                {
                    try
                    {
                        File.Delete(clip.Path);
                        RemoveMarker(clip.Path);
                        removed++;
                    }
                    catch { }
                }
                seen++;
            }
            return removed;
        }

        public void SetProtected(string path, bool on)
        {
            try
            {
                string marker = path + ".keep";
                if (on && !File.Exists(marker)) File.WriteAllText(marker, "kept by the mod menu");
                else if (!on && File.Exists(marker)) File.Delete(marker);
            }
            catch (Exception e) { LastError = e.Message; }
        }

        private static void RemoveMarker(string path)
        {
            try
            {
                string marker = path + ".keep";
                if (File.Exists(marker)) File.Delete(marker);
            }
            catch { }
        }

        public void Delete(string path)
        {
            if (string.IsNullOrEmpty(path) || path == _currentFile) return;
            try { File.Delete(path); } catch (Exception e) { LastError = e.Message; return; }
            RemoveMarker(path);
        }

        public void Shutdown()
        {
            StopCurrent();
        }
    }

    internal sealed class RunClip
    {
        public string Path;
        public string Name;
        public long Bytes;
        public DateTime Modified;
        public bool Protected;

        public string SizeText
        {
            get
            {
                double mb = Bytes / (1024.0 * 1024.0);
                if (mb >= 1024) return (mb / 1024.0).ToString("0.0", CultureInfo.InvariantCulture) + " GB";
                if (mb >= 1) return mb.ToString("0.0", CultureInfo.InvariantCulture) + " MB";
                return (Bytes / 1024.0).ToString("0", CultureInfo.InvariantCulture) + " KB";
            }
        }

        public string DateText
        {
            get { return Modified.ToString("yyyy-MM-dd HH:mm", CultureInfo.InvariantCulture); }
        }
    }
}
