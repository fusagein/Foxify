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
using Avalonia;
using Avalonia.Controls;
using Avalonia.Input.Platform;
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

    /// <summary>
    /// Copies the complete log to the clipboard in one click, with the environment header
    /// the engine already puts on it (version, elevation, tunnel mode, adapters, exit IP).
    ///
    /// That header is the reason this copies <c>DumpLog()</c> rather than the visible rows:
    /// the rows are only what fit on screen and carry no machine details, so a pasted log
    /// could not answer "is this an elevated process on the offending adapter?". If the
    /// clipboard refuses — another program holding it open, or a remote session — the text
    /// is written to a file and Explorer is opened on it, so the button never fails silently.
    /// </summary>
    private async void OnCopyLog(object? sender, RoutedEventArgs e)
    {
        if (_vm is null) return;
        var text = _vm.Engine.DumpLog();
        var copied = false;
        try
        {
            var clipboard = TopLevel.GetTopLevel(this)?.Clipboard;
            if (clipboard is not null)
            {
                await clipboard.SetTextAsync(text);
                try { await clipboard.FlushAsync(); } catch { }
                copied = true;
            }
        }
        catch (Exception ex)
        {
            Trace.WriteLine("clipboard copy failed: " + ex.Message);
        }
        if (copied)
        {
            _vm.Engine.AddLog("info", "Log copied to the clipboard (" + text.Length + " characters).");
            await FlashCopyNoticeAsync("Copied to clipboard");
            return;
        }
        try
        {
            var dir = Path.Combine(_vm.Engine.Store.DataDir, "logs");
            Directory.CreateDirectory(dir);
            var file = Path.Combine(dir, $"foxify-{DateTime.Now:yyyyMMdd-HHmmss}.log");
            await File.WriteAllTextAsync(file, text);
            _vm.Engine.AddLog("warn", "The clipboard was busy, so the log was saved to " + file);
            Process.Start(new ProcessStartInfo("explorer.exe", $"/select,\"{file}\"") { UseShellExecute = true });
            await FlashCopyNoticeAsync("Saved to file");
        }
        catch (Exception ex)
        {
            _vm.Engine.AddLog("error", "Could not copy or save the log: " + ex.Message);
        }
    }

    private async Task FlashCopyNoticeAsync(string what)
    {
        CopyNotice.Text = what;
        CopyNotice.IsVisible = true;
        await Task.Delay(2200);
        CopyNotice.IsVisible = false;
    }
}
