using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.ApplicationLifetimes;
using Avalonia.Markup.Xaml;
using Avalonia.Media;
using Avalonia.Media.Imaging;
using Avalonia.Platform;
using Avalonia.Threading;
using Foxify.Engine;
using Foxify.UI.Hosting;

namespace Foxify.UI;

public partial class App : Application
{
    private AppBackend? _backend;
    private UiServer? _server;
    private TrayIcon? _tray;
    private MainWindow? _window;
    private bool _exiting;

    /// <summary>Set when the interface cannot run, so the window can explain why.</summary>
    public static string? StartupIssue { get; private set; }

    public AppBackend Backend => _backend ?? throw new InvalidOperationException("The engine is not ready.");

    public override void Initialize() => AvaloniaXamlLoader.Load(this);

    public override void OnFrameworkInitializationCompleted()
    {
        if (ApplicationLifetime is not IClassicDesktopStyleApplicationLifetime desktop)
        {
            base.OnFrameworkInitializationCompleted();
            return;
        }

        desktop.ShutdownMode = ShutdownMode.OnExplicitShutdown;

        AppBackend.AssetResolver = name => name switch
        {
            "core/sing-box.exe" => AssetLoader.Open(new Uri("avares://Foxify/Assets/Core/sing-box.exe")),
            "core/wintun.dll" => AssetLoader.Open(new Uri("avares://Foxify/Assets/Core/wintun.dll")),
            _ => null
        };

        _backend = new AppBackend();
        _server = new UiServer(new Dictionary<string, string> { ["flags"] = "Assets.Flags" });

        _window = new MainWindow();
        _window.Boot(_backend, _server.StartUri);

        desktop.MainWindow = _window;
        desktop.Exit += (_, _) => Shutdown();

        _window.Closing += (_, e) =>
        {
            if (_exiting) return;
            e.Cancel = true;
            HideToTray();
        };

        CreateTray();

        if (_backend.Store.Settings.ConnectOnLaunch)
            _ = Task.Run(async () => await _backend.ConnectAsync().ConfigureAwait(false));

        base.OnFrameworkInitializationCompleted();
    }

    private void CreateTray()
    {
        try
        {
            var icon = new WindowIcon(AssetLoader.Open(new Uri("avares://Foxify/Assets/foxy.ico")));
            var menu = new NativeMenu();

            var open = new NativeMenuItem("Open Foxify");
            open.Click += (_, _) => ShowWindow();
            menu.Add(open);
            menu.Add(new NativeMenuItemSeparator());

            var disconnect = new NativeMenuItem("Disconnect");
            disconnect.Click += (_, _) => _ = Task.Run(() => _backend?.DisconnectSafelyAsync());
            menu.Add(disconnect);

            var exit = new NativeMenuItem("Exit");
            exit.Click += (_, _) => ExitApplication();
            menu.Add(exit);

            _tray = new TrayIcon { Icon = icon, ToolTipText = "Foxify", Menu = menu, IsVisible = true };
            _tray.Clicked += (_, _) => ShowWindow();
            TrayIcon.SetIcons(this, new TrayIcons { _tray });
        }
        catch (Exception ex)
        {
            // No tray: the window must still be closable, so closing exits instead of hiding.
            StartupIssue ??= null;
            Debug.WriteLine("Tray unavailable: " + ex.Message);
            _tray = null;
        }
    }

    public void ShowWindow()
    {
        Dispatcher.UIThread.Post(() =>
        {
            if (_window is null) return;
            _window.Show();
            if (_window.WindowState == WindowState.Minimized) _window.WindowState = WindowState.Normal;
            _window.Activate();
        });
    }

    public void HideToTray()
    {
        if (_tray is null) { ExitApplication(); return; }
        _window?.Hide();
        if (_tray is not null)
        {
            var state = _backend?.State switch
            {
                ConnState.Connected => "connected",
                ConnState.Connecting => "connecting",
                _ => "disconnected"
            };
            _tray.ToolTipText = "Foxify — " + state;
        }
    }

    public void ExitApplication()
    {
        if (_exiting) return;
        _exiting = true;
        try { _backend?.Disconnect(); } catch { }
        try { _backend?.Usage.Flush(); } catch { }
        Shutdown();
    }

    private void Shutdown()
    {
        try { _server?.Dispose(); } catch { }
        try { _tray?.Dispose(); } catch { }
        try
        {
            if (ApplicationLifetime is IClassicDesktopStyleApplicationLifetime desktop)
                desktop.Shutdown(0);
        }
        catch { }
    }
}
