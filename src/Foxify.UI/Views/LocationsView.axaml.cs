using System;
using Avalonia.Controls;
using Avalonia.Interactivity;
using Foxify.UI.ViewModels;

namespace Foxify.UI.Views;

public partial class LocationsView : UserControl
{
    public LocationsView()
    {
        InitializeComponent();
        AttachedToVisualTree += (_, _) =>
        {
            if (DataContext is MainViewModel vm && vm.Countries.Count == 0) vm.RebuildTiles();
        };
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
