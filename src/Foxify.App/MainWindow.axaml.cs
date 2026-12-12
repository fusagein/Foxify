using System;
using System.Diagnostics;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.Primitives;
using Avalonia.Input;
using Avalonia.Interactivity;
using Avalonia.Media;
using Avalonia.Threading;
using Foxify.Engine;
using Foxify.UI.Hosting;

namespace Foxify.UI;

public partial class MainWindow : Window
{
    private AppBackend? _backend;
    private AppBridge? _bridge;
    private NativeWebViewHost? _host;

    public MainWindow()
    {
        InitializeComponent();
    }

    /// <summary>Starts the embedded interface; falls back to an explanation if WebView2 is unusable.</summary>
    public void Boot(AppBackend backend, Uri startUri)
    {
        _backend = backend;
        try
        {
            _host = new NativeWebViewHost(this);
            _bridge = new AppBridge(backend, this, json => _host.Push(json), () => (Application.Current as App)?.ExitApplication(), () => _host.DragFromPage());
            _host.MessageReceived += async body =>
            {
                var reply = await _bridge.HandleAsync(body).ConfigureAwait(false);
                await Dispatcher.UIThread.InvokeAsync(() => _host.Reply(reply));
            };
            RootBorder.Child = _host.Control;
            _host.Navigate(startUri, backend.Store.DataDir);
        }
        catch (Exception ex)
        {
            ShowFallback(ex);
        }
    }

    private void ShowFallback(Exception ex)
    {
        FallbackText.IsVisible = true;
        FallbackText.Text =
            "Foxify could not start its interface.\n\n" +
            "The app renders its UI with the Microsoft Edge WebView2 runtime, which ships with " +
            "Windows 10/11 but can be missing on stripped-down or offline images.\n\n" +
            "Install the Evergreen WebView2 Runtime from microsoft.com/microsoft-edge/webview2, " +
            "then start Foxify again.\n\n" +
            "Details: " + ex.Message;
        Debug.WriteLine(ex);
    }

    private void OnTitleBarPressed(object? sender, PointerPressedEventArgs e)
    {
        if (e.GetCurrentPoint(this).Properties.IsLeftButtonPressed)
        {
            // WebView2 swallows drag on its own surface, so dragging is handled by the page's
            // title strip through the bridge; this path covers the empty native area.
            if (e.ClickCount == 2) { ToggleMaximize(); return; }
        }
    }

    private void OnTitleBarDoubleTapped(object? sender, TappedEventArgs e) => ToggleMaximize();

    private void ToggleMaximize() =>
        WindowState = WindowState == WindowState.Maximized ? WindowState.Normal : WindowState.Maximized;

    private void OnMinimize(object? sender, RoutedEventArgs e) => WindowState = WindowState.Minimized;

    private void OnMaximize(object? sender, RoutedEventArgs e) => ToggleMaximize();

    private void OnClose(object? sender, RoutedEventArgs e) => Close();

    protected override void OnClosed(EventArgs e)
    {
        _bridge?.Dispose();
        _host?.Dispose();
        base.OnClosed(e);
    }
}
