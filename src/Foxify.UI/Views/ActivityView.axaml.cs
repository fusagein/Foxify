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
using Avalonia;
using Avalonia.Controls;
using Avalonia.Interactivity;
using Avalonia.Media;
using Avalonia.Threading;
using Foxify.UI.ViewModels;

namespace Foxify.UI.Views;

public partial class ActivityView : UserControl
{
    private MainViewModel? _vm;
    private DispatcherTimer? _timer;

    public ActivityView()
    {
        InitializeComponent();
        _ready = true;
        _timer = new DispatcherTimer(TimeSpan.FromMilliseconds(700), DispatcherPriority.Background, (_, _) => Sample());
        _timer.Start();
        DetachedFromVisualTree += (_, _) => { _timer?.Stop(); _timer = null; };
    }


    private bool _ready;

    protected override void OnDataContextChanged(EventArgs e)
    {
        base.OnDataContextChanged(e);
        if (_vm is not null) _vm.ChangedForView -= Apply;
        _vm = DataContext as MainViewModel;
        if (_vm is not null) _vm.ChangedForView += Apply;
        Apply();
    }

    private void Apply()
    {
        if (!_ready) return;
        if (_vm is null) return;
        var idle = _vm.IsIdle || _vm.IsError;
        var live = idle ? Brush.Parse("#6D635B") : Brush.Parse("#F4EFE9");
        LiveDown.Foreground = live;
        LiveUp.Foreground = live;
        LiveSession.Foreground = idle ? Brush.Parse("#6D635B") : Brush.Parse("#A89A8D");
        if (idle) BigSpark.Reset();
        Bars.SetDays(_vm.Days);
    }

    private void Sample()
    {
        if (_vm is null) return;
        if (!_vm.IsConnected) { BigSpark.Reset(); return; }
        BigSpark.Push(_vm.Engine.Traffic.RxRate, _vm.Engine.Traffic.TxRate);
    }

    private void OnClear(object? sender, RoutedEventArgs e)
    {
        if (_vm is null) return;
        _vm.Logs.Clear();
    }
}
