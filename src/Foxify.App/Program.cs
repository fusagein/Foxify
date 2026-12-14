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
using System.Threading;
using Avalonia;

namespace Foxify.UI;

internal static class Program
{
    private const string SingleInstanceMutex = "Foxify.Desktop.SingleInstance";
    private const string ActivationEvent = "Foxify.Desktop.ShowWindow";

    [STAThread]
    public static void Main(string[] args)
    {
        using var gate = new Mutex(false, SingleInstanceMutex);
        bool owned;
        try { owned = gate.WaitOne(0); }
        catch (AbandonedMutexException) { owned = true; }

        if (!owned)
        {
            // Ask the running instance to surface its window, then leave quietly.
            for (var attempt = 0; attempt < 20; attempt++)
            {
                try
                {
                    using var handle = EventWaitHandle.OpenExisting(ActivationEvent);
                    handle.Set();
                    return;
                }
                catch (WaitHandleCannotBeOpenedException) { Thread.Sleep(50); }
                catch { return; }
            }
            return;
        }

        try
        {
            using var activation = new EventWaitHandle(false, EventResetMode.AutoReset, ActivationEvent);
            var listener = new Thread(() =>
            {
                while (true)
                {
                    activation.WaitOne();
                    if (Application.Current is App app) app.ShowWindow();
                }
            }) { IsBackground = true, Name = "Foxify.Activation" };
            listener.Start();

            BuildAvaloniaApp().StartWithClassicDesktopLifetime(args);
        }
        finally
        {
            gate.ReleaseMutex();
        }
    }

    public static AppBuilder BuildAvaloniaApp() =>
        AppBuilder.Configure<App>()
            .UsePlatformDetect()
            .LogToTrace();
}
