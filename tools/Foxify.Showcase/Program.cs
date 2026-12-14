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
using System.Collections.Generic;
using System.IO;
using System.Threading;
using System.Threading.Tasks;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Headless;
using Avalonia.Media;
using Avalonia.Media.Imaging;
using Avalonia.Platform;
using Avalonia.Markup.Xaml;
using Avalonia.Styling;
using Avalonia.Themes.Fluent;
using Avalonia.Threading;
using Foxify.Engine;
using Foxify.UI.Views;

namespace Foxify.Showcase;

/// <summary>
/// Renders the shipped interface to PNG without a display server. The views, styles,
/// fonts and view-model are the production ones — only the engine runs in preview mode
/// (no network, no sing-box), so the output is what a real user sees minus live traffic.
/// </summary>
internal static class Program
{
    private const int Width = 1120;
    private const int Height = 812;

    [STAThread]
    public static int Main(string[] args)
    {
        var output = args.Length > 0 ? args[0] : "docs/screenshots";
        Directory.CreateDirectory(output);

        AppBuilder.Configure<ShowcaseApp>()
            .UseSkia()
            // The windows job renders with the custom caption; the Linux CI job has no
            // Win32 backend, so it falls back to plain client-area drawing.
            .UsePlatformDetect()
            .UseHeadless(new AvaloniaHeadlessPlatformOptions { UseHeadlessDrawing = OperatingSystem.IsWindows() })
            .SetupWithoutStarting();

        var failures = 0;
        foreach (var (name, section, prepare) in Shots)
        {
            try
            {
                Render(output, name, section, prepare);
                Console.WriteLine($"rendered {name}");
            }
            catch (Exception ex)
            {
                failures++;
                Console.WriteLine($"FAILED {name}: {ex}");
            }
        }

        Console.WriteLine(failures == 0 ? "showcase: all screens rendered" : $"showcase: {failures} screen(s) failed");
        return failures == 0 ? 0 : 1;
    }

    private static readonly (string name, string section, Action<AppBackend>? prepare)[] Shots =
    {
        ("01-connection", "connection", null),
        ("02-locations", "locations", Seed),
        ("03-activity", "activity", null),
        ("04-settings", "settings", null),
        ("05-account", "account", null),
        ("06-connecting", "connection", backend => { _ = backend.ConnectAsync(); })
    };

    private static void Seed(AppBackend backend) => backend.Directory.SeedDemoDirectory();

    private static void Render(string output, string name, string section, Action<AppBackend>? prepare)
    {
        var dataDir = Path.Combine(Path.GetTempPath(), "foxify-showcase-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(dataDir);
        Environment.SetEnvironmentVariable("XDG_CONFIG_HOME", dataDir);

        using var backend = new AppBackend();
        prepare?.Invoke(backend);

        var window = new MainWindow { Width = Width, Height = Height };
        window.Boot(backend);
        window.SelectSection(section);
        window.Show();

        // Let bindings, timers and any preview state settle before capturing.
        for (var i = 0; i < 24; i++)
        {
            Dispatcher.UIThread.RunJobs();
            Thread.Sleep(20);
        }

        window.Measure(new Size(Width, Height));
        window.Arrange(new Rect(0, 0, Width, Height));
        Dispatcher.UIThread.RunJobs();

        using var bitmap = new RenderTargetBitmap(new PixelSize(Width, Height), new Vector(96, 96));
        bitmap.Render(window);
        using (var file = File.Create(Path.Combine(output, name + ".png")))
        {
            // PngEncoderOptions is the non-obsolete overload in Avalonia 12.
            bitmap.Save(file, new Avalonia.Media.Imaging.PngBitmapEncoderOptions());
        }
        window.Close();

        try { Directory.Delete(dataDir, true); } catch { }
    }
}

public sealed class ShowcaseApp : Application
{
    public override void Initialize()
    {
        Styles.Add(new FluentTheme());
        Resources.MergedDictionaries.Add(
            (ResourceDictionary)AvaloniaXamlLoader.Load(new Uri("avares://Foxify.UI/Theme/Tokens.axaml")));
        Styles.Add((IStyle)AvaloniaXamlLoader.Load(new Uri("avares://Foxify.UI/Theme/Controls.axaml")));
    }
}
