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
using Avalonia.VisualTree;
using Avalonia.Media;
using Avalonia.Threading;
using Foxify.Engine;
using Foxify.UI.Controls;
using Foxify.UI.ViewModels;

namespace Foxify.UI.Views;

public partial class ConnectionView : UserControl
{
    private MainViewModel? _vm;
    private DispatcherTimer? _sparkTimer;

    public ConnectionView()
    {
        InitializeComponent();
        _ready = true;
        Power.Pressed += (_, _) => OnPrimary(Power, null!);
        _sparkTimer = new DispatcherTimer(TimeSpan.FromMilliseconds(900), DispatcherPriority.Background, (_, _) => SampleSpark());
        _sparkTimer.Start();
        DetachedFromVisualTree += (_, _) => { _sparkTimer?.Stop(); _sparkTimer = null; };
    }


    private bool _ready;

    protected override void OnDataContextChanged(EventArgs e)
    {
        base.OnDataContextChanged(e);
        if (_vm is not null) _vm.ChangedForView -= Apply;
        _vm = DataContext as MainViewModel;
        if (_vm is not null)
        {
            _vm.ChangedForView += Apply;
            Apply();
        }
    }

    private void Apply()
    {
        if (!_ready) return;
        if (_vm is null) return;

        var accent = Brush.Parse(_vm.AccentHex);
        StateDot.Fill = accent;
        // A null Background would fall back to the button style; clearing it keeps the
        // style-driven accent gradient in place for the idle/connected states.
        if (_vm.IsConnecting)
        {
            Primary.Background = Brush.Parse("#2A1A0C");
            Primary.BorderBrush = Brush.Parse("#4A2E12");
        }
        else
        {
            Primary.ClearValue(Button.BackgroundProperty);
            Primary.ClearValue(Button.BorderBrushProperty);
        }
        Primary.Foreground = _vm.IsConnecting ? Brush.Parse("#FF9D5C") : Brush.Parse("#1A0D05");
        PrimaryText.Text = _vm.PrimaryLabel;
        PrimaryText.Foreground = _vm.IsConnecting ? Brush.Parse("#FF9D5C") : Brush.Parse("#1A0D05");
        PrimaryIcon.Foreground = PrimaryText.Foreground;

        var hasFlag = _vm.LocationFlag.Length > 0;
        DestinationFlag.IsVisible = hasFlag;
        DestinationGlobe.IsVisible = !hasFlag;

        var disconnected = _vm.IsIdle || _vm.IsError;
        DownText.Foreground = disconnected ? Brush.Parse("#6D635B") : Brush.Parse("#F4EFE9");
        UpText.Foreground = disconnected ? Brush.Parse("#6D635B") : Brush.Parse("#F4EFE9");
        SessionText.Foreground = disconnected ? Brush.Parse("#6D635B") : Brush.Parse("#A89A8D");
        if (disconnected) Spark.Reset();

        KillDot.Fill = _vm.KillSwitchOn
            ? (_vm.KillSwitchActive ? Brush.Parse("#37D399") : Brush.Parse("#EAB308"))
            : Brush.Parse("#6D635B");
        AutoDot.Fill = _vm.AutoReconnectOn ? Brush.Parse("#37D399") : Brush.Parse("#6D635B");
        AutoChip.IsVisible = true;
        KillChip.IsVisible = true;
    }

    private void SampleSpark()
    {
        if (_vm is null) return;
        if (!_vm.IsConnected)
        {
            Spark.Reset();
            return;
        }
        Spark.Push(_vm.Engine.Traffic.RxRate, _vm.Engine.Traffic.TxRate);
    }

    private async void OnPrimary(object? sender, Avalonia.Interactivity.RoutedEventArgs e)
    {
        if (_vm is null) return;
        await _vm.ToggleConnectionAsync();
    }

    private void OnOpenLocations(object? sender, Avalonia.Interactivity.RoutedEventArgs e)
    {
        if (this.FindAncestorOfType<MainWindow>() is { } window) window.SelectSection("locations");
    }

    private void OnRepair(object? sender, Avalonia.Interactivity.RoutedEventArgs e) => _vm?.Engine.RepairNetwork();

    private void OnCheckIp(object? sender, Avalonia.Interactivity.RoutedEventArgs e)
    {
        if (_vm is null) return;
        _ = Task.Run(() => _vm.Engine.CheckExitIpAsync());
    }
}
