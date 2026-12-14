// Foxify — a client for the Firefox VPN network.
// Copyright (C) 2026 fusagein
//
// This program is free software: you can redistribute it and/or modify it under the
// terms of the GNU General Public License as published by the Free Software Foundation,
// either version 3 of the License, or (at your option) any later version.
//
// This program is distributed in the hope that it will be useful, but WITHOUT ANY
// WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
// PARTICULAR PURPOSE. See the GNU General Public License for more details.
//
// You should have received a copy of the GNU General Public License along with this
// program. If not, see <https://www.gnu.org/licenses/>.

using System;
using System.Threading.Tasks;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Interactivity;
using Avalonia.Media;
using Foxify.Engine;
using Foxify.UI.Controls;
using Foxify.UI.ViewModels;

namespace Foxify.UI.Views;

public partial class MainWindow : Window
{
    private MainViewModel? _vm;

    public MainWindow()
    {
        InitializeComponent();
        // The custom title bar is the real Windows caption (extended client area):
        // the system owns dragging, snapping, double-click and the work-area maths,
        // so the only thing left to do here is keep our own glyph and frame in sync.
        PropertyChanged += (_, e) =>
        {
            if (e.Property == WindowStateProperty) OnWindowStateChanged();
        };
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
        TopDot.Fill = Accent(_vm.AccentHex);
        TopState.Text = _vm.StateLabel.Length > 0
            ? char.ToUpperInvariant(_vm.StateLabel[0]) + _vm.StateLabel[1..].ToLowerInvariant()
            : "Idle";
        UpdateSettingsBadges();
    }

    /// <summary>
    /// Maximised, a rounded, bordered frame would show a seam against the screen edge,
    /// so the shell drops to a square, borderless surface and the caption glyph turns
    /// into "restore".
    /// </summary>
    private void OnWindowStateChanged()
    {
        var maximised = WindowState == WindowState.Maximized;
        Root.CornerRadius = new CornerRadius(maximised ? 0 : 10);
        Root.BorderThickness = new Thickness(maximised ? 0 : 1);
        MaximiseGlyph.Data = maximised ? Icons.WindowRestore : Icons.Square;
        MaximiseGlyph.Width = maximised ? 13 : 12;
        MaximiseGlyph.Height = maximised ? 13 : 12;
    }

    private void UpdateSettingsBadges()
    {
        // Settings are edited on a draft; badge the nav row when unsaved edits are pending.
        if (_vm is null) return;
    }

    // ---------------------------------------------------------------- window chrome
    private void OnTitleBarDoubleTapped(object? sender, TappedEventArgs e) => ToggleMaximise();

    private void OnMinimise(object? sender, RoutedEventArgs e) => WindowState = WindowState.Minimized;

    private void OnMaximise(object? sender, RoutedEventArgs e) => ToggleMaximise();

    private void ToggleMaximise() =>
        WindowState = WindowState == WindowState.Maximized ? WindowState.Normal : WindowState.Maximized;

    private void OnClose(object? sender, RoutedEventArgs e) => Close();
}
