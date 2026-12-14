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
using System.Diagnostics;
using System.IO;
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
        // A malformed upstream proxy would make every control-plane request fail with a
        // message that names neither the field nor the typo, so it is refused here and
        // the previous valid value is loaded back into the editor.
        if (!Foxify.Engine.SettingsValidation.ValidUpstreamProxy(vm.SettingsDraft.UpstreamProxy))
        {
            vm.Engine.AddLog("error",
                "Upstream proxy must look like http://host:port or socks5://host:port. Nothing was saved.");
            vm.LoadSettingsDraft();
            Sync();
            return;
        }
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

    /// <summary>
    /// One click from "proxy" to "whole machine", with the elevation path built in.
    /// </summary>
    private void OnFullTunnel(object? sender, RoutedEventArgs e)
    {
        if (Vm is not { } vm) return;
        var want = !vm.SettingsDraft.TunEnabled;
        if (!vm.Engine.TrySetTunnelMode(want))
        {
            // The engine logged why. Offer the only action that can change it, and leave
            // the stored settings alone so nothing half-applied survives a restart.
            vm.LoadSettingsDraft();
            Sync();
            return;
        }
        vm.LoadSettingsDraft();
        Sync();
    }

    private void OnRelaunchElevated(object? sender, RoutedEventArgs e)
    {
        if (Vm is not { } vm) return;
        if (vm.Engine.RelaunchElevated())
        {
            // The elevated copy is starting; the UAC prompt is the only thing left.
            (Avalonia.Application.Current?.ApplicationLifetime as
                Avalonia.Controls.ApplicationLifetimes.IClassicDesktopStyleApplicationLifetime)?.Shutdown();
        }
    }

    private async void OnSaveLog(object? sender, RoutedEventArgs e)
    {
        if (Vm is not { } vm) return;
        var dir = Path.Combine(vm.Engine.Store.DataDir, "logs");
        Directory.CreateDirectory(dir);
        var file = Path.Combine(dir, $"foxify-{DateTime.Now:yyyyMMdd-HHmmss}.log");
        try
        {
            await File.WriteAllTextAsync(file, vm.Engine.DumpLog());
            Process.Start(new ProcessStartInfo("explorer.exe", $"/select,\"{file}\"") { UseShellExecute = true });
        }
        catch (Exception ex)
        {
            vm.Engine.AddLog("error", "Could not write the log file: " + ex.Message);
        }
    }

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
