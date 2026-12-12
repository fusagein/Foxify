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
