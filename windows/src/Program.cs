using System;
using System.IO;
using System.Threading;
using System.Windows.Forms;

namespace OpenLessDock
{
    internal static class Program
    {
        private const string MutexName = @"Local\OpenLessDock_v1";

        [STAThread]
        private static void Main(string[] args)
        {
            string cliCommand = ParseCliCommand(args);

            bool created;
            using (var mutex = new Mutex(true, MutexName, out created))
            {
                if (!created)
                {
                    string forward = string.IsNullOrEmpty(cliCommand) ? "settings" : cliCommand;
                    IpcChannel.SendCommand(forward);
                    return;
                }

                if (cliCommand == "quit")
                    return;

                NativeInput.SetProcessDPIAware();
                Application.EnableVisualStyles();
                Application.SetCompatibleTextRenderingDefault(false);

                DockConfig cfg = ConfigStore.Load();
                Strings.SetPreference(cfg.Language);

                if (cliCommand == "hide")
                    cfg.Enabled = false;
                else if (cliCommand == "show")
                    cfg.Enabled = true;
                else if (cliCommand == "collapse")
                    cfg.Collapsed = true;
                else if (cliCommand == "expand")
                    cfg.Collapsed = false;

                var bridge = new OpenLessBridge();
                var dock = new DockForm(cfg, bridge);
                var stopEvent = new ManualResetEvent(false);

                IpcChannel.StartServer(delegate(string cmd)
                {
                    dock.HandleExternalCommand(cmd);
                }, stopEvent);

                FileSystemWatcher watcher = StartConfigWatcher(dock);

                if (cliCommand == "settings")
                {
                    dock.OpenSettings();
                }

                try
                {
                    var ctx = new DockAppContext(dock);
                    Application.Run(ctx);
                }
                finally
                {
                    stopEvent.Set();
                    if (watcher != null) watcher.Dispose();
                    stopEvent.Dispose();
                }
            }
        }

        private sealed class DockAppContext : ApplicationContext
        {
            public DockAppContext(DockForm dock)
            {
                dock.FormClosed += delegate { ExitThread(); };
            }
        }

        private static string ParseCliCommand(string[] args)
        {
            if (args == null) return "";
            for (int i = 0; i < args.Length; i++)
            {
                string a = (args[i] ?? "").Trim().ToLowerInvariant();
                if (a == "--settings" || a == "-s") return "settings";
                if (a == "--toggle" || a == "-t") return "toggle";
                if (a == "--toggle-pill") return "toggle-pill";
                if (a == "--show-pill") return "show-pill";
                if (a == "--hide-pill") return "hide-pill";
                if (a == "--show") return "show";
                if (a == "--hide") return "hide";
                if (a == "--collapse") return "collapse";
                if (a == "--expand") return "expand";
                if (a == "--reload") return "reload";
                if (a == "--quit" || a == "--exit") return "quit";
            }
            return "";
        }

        private static FileSystemWatcher StartConfigWatcher(DockForm dock)
        {
            try
            {
                if (!Directory.Exists(ConfigStore.DataDir))
                    Directory.CreateDirectory(ConfigStore.DataDir);

                var watcher = new FileSystemWatcher(ConfigStore.DataDir, "config.json");
                watcher.NotifyFilter = NotifyFilters.LastWrite | NotifyFilters.Size | NotifyFilters.FileName;
                watcher.Changed += delegate { dock.ReloadConfigFromDisk(); };
                watcher.Created += delegate { dock.ReloadConfigFromDisk(); };
                watcher.Renamed += delegate { dock.ReloadConfigFromDisk(); };
                watcher.EnableRaisingEvents = true;
                return watcher;
            }
            catch
            {
                return null;
            }
        }
    }
}
