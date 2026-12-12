using System;
using System.Diagnostics;
using System.Threading.Tasks;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Interactivity;
using Avalonia.Media;
using Foxify.Engine;
using Foxify.UI.ViewModels;

namespace Foxify.UI.Views;

public partial class MainWindow : Window
{
    private MainViewModel? _vm;

    public MainWindow()
    {
        InitializeComponent();
    }


    /// <summary>Binds the window to a live engine and shows first paint.</summary>
    public void Boot(AppBackend backend)
    {
        _vm = new MainViewModel(backend);
        DataContext = _vm;
        _vm.ChangedForView += UpdateChrome;
        _vm.LoadSettingsDraft();
        // The engine may already hold a cached directory (or a fresh one after a refresh);
        // mirror it into the tile list before the first paint.
        backend.RefreshRows();
        _vm.RebuildTiles();
        UpdateChrome();
        UpdateSettingsBadges();
    }

    public void SelectSection(string tag)
    {
        if (_vm is null) return;
        _vm.Section = tag;
        PageConnection.IsVisible = tag == "connection";
        PageLocations.IsVisible = tag == "locations";
        PageActivity.IsVisible = tag == "activity";
        PageSettings.IsVisible = tag == "settings";
        PageAccount.IsVisible = tag == "account";

        NavConnection.IsChecked = tag == "connection";
        foreach (var nav in new[] { "locations", "activity", "settings", "account" })
        {
            if (this.FindControl<RadioButton>("Nav" + char.ToUpperInvariant(nav[0]) + nav[1..]) is { } button)
                button.IsChecked = tag == nav;
        }
    }

    private void OnNav(object? sender, RoutedEventArgs e)
    {
        if (sender is RadioButton { Tag: string tag }) SelectSection(tag);
    }

    private static IBrush Accent(string hex) => new SolidColorBrush(Color.Parse(hex));

    private void UpdateChrome()
    {
        if (_vm is null) return;
        var accent = Accent(_vm.AccentHex);
        TopDot.Fill = accent;
        TopState.Text = _vm.StateLabel.Length > 0
            ? char.ToUpperInvariant(_vm.StateLabel[0]) + _vm.StateLabel[1..].ToLowerInvariant()
            : "Idle";
        QuickDot.Fill = accent;
        QuickText.Text = _vm.IsConnected ? _vm.LocationName : _vm.StateLabel.ToLowerInvariant();
        QuickLabel.Text = _vm.IsConnected || _vm.IsConnecting ? "Disconnect" : "Connect";
        UpdateSettingsBadges();
    }

    private void UpdateSettingsBadges()
    {
        // Settings are edited on a draft; badge the nav row when unsaved edits are pending.
        if (_vm is null) return;
    }

    private async void OnQuickToggle(object? sender, RoutedEventArgs e)
    {
        if (_vm is not null) await _vm.ToggleConnectionAsync();
    }

    private void OnOpenGitHub(object? sender, RoutedEventArgs e)
    {
        try { Process.Start(new ProcessStartInfo("https://github.com/fusagein/Foxify") { UseShellExecute = true }); }
        catch { }
    }

    // ---------------------------------------------------------------- window chrome
    private void OnTitleBarPressed(object? sender, PointerPressedEventArgs e)
    {
        if (e.GetCurrentPoint(this).Properties.IsLeftButtonPressed) BeginMoveDrag(e);
    }

    private void OnMinimise(object? sender, RoutedEventArgs e) => WindowState = WindowState.Minimized;

    private void OnMaximise(object? sender, RoutedEventArgs e) =>
        WindowState = WindowState == WindowState.Maximized ? WindowState.Normal : WindowState.Maximized;

    private void OnClose(object? sender, RoutedEventArgs e) => Close();
}
