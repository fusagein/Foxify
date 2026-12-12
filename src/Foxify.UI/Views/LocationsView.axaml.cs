using System;
using Avalonia.Controls;
using Avalonia.Interactivity;
using Avalonia.Threading;
using Foxify.UI.ViewModels;

namespace Foxify.UI.Views;

public partial class LocationsView : UserControl
{
    private bool _autoLoaded;

    public LocationsView()
    {
        InitializeComponent();
        AttachedToVisualTree += (_, _) => OnShown();
    }

    /// <summary>
    /// The page is created once and hidden/shown by the shell, so "first shown" is the
    /// moment to mirror the engine's directory and, if the install has never fetched one,
    /// to fetch it. Without this the page stayed empty after a cold start.
    /// </summary>
    private void OnShown()
    {
        if (DataContext is not MainViewModel vm) return;
        vm.RebuildTiles();
        if (_autoLoaded || vm.Countries.Count > 0) return;
        _autoLoaded = true;
        // Let the frame paint the loading state before the request starts.
        Dispatcher.UIThread.Post(() => _ = vm.RefreshAsync(), DispatcherPriority.Background);
    }

    private void OnFilter(object? sender, RoutedEventArgs e)
    {
        if (DataContext is not MainViewModel vm) return;
        if (sender is RadioButton { Tag: string tag }) vm.CountryFilter = tag;
    }

    private void OnRefresh(object? sender, RoutedEventArgs e)
    {
        if (DataContext is MainViewModel vm) _ = vm.RefreshAsync();
    }

    private void OnTile(object? sender, RoutedEventArgs e)
    {
        if (DataContext is MainViewModel vm && sender is Button { Tag: CountryTile tile }) vm.SelectTile(tile);
    }
}
