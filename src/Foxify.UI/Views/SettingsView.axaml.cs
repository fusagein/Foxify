using System;
using System.Diagnostics;
using System.Threading.Tasks;
using Avalonia.Controls;
using Avalonia.Interactivity;
using Foxify.UI.ViewModels;

namespace Foxify.UI.Views;

public partial class SettingsView : UserControl
{
    private bool _syncing;

    public SettingsView()
    {
        InitializeComponent();
        _ready = true;
        AttachedToVisualTree += (_, _) => Sync();
    }


    private bool _ready;

    private MainViewModel? Vm => DataContext as MainViewModel;

    private void Sync()
    {
        if (!_ready) return;
        if (Vm is not { } vm) return;
        _syncing = true;
        try
        {
            ElevationNotice.IsVisible = !vm.Engine.IsElevated && vm.SettingsDraft.KillSwitch;
            var index = 0;
            for (var i = 0; i < DnsBox.ItemCount; i++)
            {
                if (DnsBox.Items[i] is ComboBoxItem { Tag: string tag } && tag == vm.SettingsDraft.DnsProvider) index = i;
            }
            DnsBox.SelectedIndex = index;
        }
        finally { _syncing = false; }
    }

    private void OnDnsChanged(object? sender, SelectionChangedEventArgs e)
    {
        if (_syncing || Vm is not { } vm) return;
        if (DnsBox.SelectedItem is ComboBoxItem { Tag: string tag }) vm.ApplySettings(s => s.DnsProvider = tag);
    }

    private void OnSave(object? sender, RoutedEventArgs e)
    {
        if (Vm is not { } vm) return;
        vm.SaveSettingsNow();
        ElevationNotice.IsVisible = !vm.Engine.IsElevated && vm.SettingsDraft.KillSwitch;
    }

    private void OnReset(object? sender, RoutedEventArgs e)
    {
        if (Vm is not { } vm) return;
        vm.LoadSettingsDraft();
        Sync();
    }

    private void OnRepair(object? sender, RoutedEventArgs e) => Vm?.Engine.RepairNetwork();

    private void OnDiagnostics(object? sender, RoutedEventArgs e)
    {
        if (Vm is not { } vm) return;
        _ = Task.Run(() => vm.Engine.RunDiagnosticsAsync());
    }

    private void OnOpenDataFolder(object? sender, RoutedEventArgs e)
    {
        if (Vm is not { } vm) return;
        try { Process.Start(new ProcessStartInfo("explorer.exe", vm.Engine.Store.DataDir) { UseShellExecute = true }); }
        catch { }
    }
}
