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

using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.Documents;
using Avalonia.Media;

namespace Foxify.UI.Controls;

/// <summary>
/// Original Tabler Icons outline geometry (MIT, https://github.com/tabler/tabler-icons),
/// stored as path data so icons are drawn by Avalonia itself — no font, no CDN, no WebView.
/// Stroke styling is applied by the control that owns the icon, so one path set works at
/// every size and colour.
/// </summary>
public static class Icons
{
    public static Geometry Power { get; } = Geometry.Parse("M7 6a7.75 7.75 0 1 0 10 0 M12 4l0 8");
    public static Geometry World { get; } = Geometry.Parse("M3 12a9 9 0 1 0 18 0a9 9 0 0 0 -18 0 M3.6 9h16.8 M3.6 15h16.8 M11.5 3a17 17 0 0 0 0 18 M12.5 3a17 17 0 0 1 0 18");
    public static Geometry Activity { get; } = Geometry.Parse("M3 12h4l3 8l4 -16l3 8h4");
    public static Geometry Adjustments { get; } = Geometry.Parse("M4 10a2 2 0 1 0 4 0a2 2 0 0 0 -4 0 M6 4v4 M6 12v8 M10 16a2 2 0 1 0 4 0a2 2 0 0 0 -4 0 M12 4v10 M12 18v2 M16 7a2 2 0 1 0 4 0a2 2 0 0 0 -4 0 M18 4v1 M18 9v11");
    public static Geometry User { get; } = Geometry.Parse("M12 7m-4 0a4 4 0 1 0 8 0a4 4 0 1 0 -8 0 M6 21v-2a4 4 0 0 1 4 -4h4a4 4 0 0 1 4 4v2");
    public static Geometry Search { get; } = Geometry.Parse("M10 10m-7 0a7 7 0 1 0 14 0a7 7 0 1 0 -14 0 M21 21l-6 -6");
    public static Geometry Refresh { get; } = Geometry.Parse("M20 11a8.1 8.1 0 0 0 -15.5 -2m-.5 -4v4h4 M4 13a8.1 8.1 0 0 0 15.5 2m.5 4v-4h-4");
    public static Geometry ChevronDown { get; } = Geometry.Parse("M6 9l6 6l6 -6");
    public static Geometry ChevronRight { get; } = Geometry.Parse("M9 6l6 6l-6 6");
    public static Geometry X { get; } = Geometry.Parse("M18 6l-12 12 M6 6l12 12");
    public static Geometry Minus { get; } = Geometry.Parse("M5 12h14");
    /// <summary>Maximise glyph: a 24-grid rectangle that sits like a system caption box.</summary>
    public static Geometry Square { get; } = Geometry.Parse("M5.5 5.5h13v13h-13z");
    public static Geometry ArrowUp { get; } = Geometry.Parse("M12 5l0 14 M18 11l-6 -6 M6 11l6 -6");
    public static Geometry ArrowDown { get; } = Geometry.Parse("M12 5l0 14 M18 13l-6 6 M6 13l6 6");
    public static Geometry ShieldCheck { get; } = Geometry.Parse("M11.46 20.846a12 12 0 0 1 -7.96 -14.846a12 12 0 0 0 8.5 -3a12 12 0 0 0 8.5 3a12 12 0 0 1 -.09 7.06 M15 19l2 2l4 -4");
    public static Geometry ShieldLock { get; } = Geometry.Parse("M12 3a12 12 0 0 0 8.5 3a12 12 0 0 1 -8.5 15a12 12 0 0 1 -8.5 -15a12 12 0 0 0 8.5 -3 M12 11v2a2 2 0 1 0 0 4a2 2 0 0 0 0 -4v-2");
    public static Geometry Bolt { get; } = Geometry.Parse("M13 3l0 7l6 0l-8 11l0 -7l-6 0l8 -11");
    public static Geometry Clock { get; } = Geometry.Parse("M12 12m-9 0a9 9 0 1 0 18 0a9 9 0 1 0 -18 0 M12 7v5l3 3");
    public static Geometry Wifi { get; } = Geometry.Parse("M12 18l.01 0 M9.172 15.172a4 4 0 0 1 5.656 0 M6.343 12.343a8 8 0 0 1 11.314 0 M3.515 9.515c4.686 -4.687 12.284 -4.687 17 0");
    public static Geometry Server { get; } = Geometry.Parse("M3 7a1 1 0 0 1 1 -1h16a1 1 0 0 1 1 1v2a1 1 0 0 1 -1 1h-16a1 1 0 0 1 -1 -1l0 -2 M3 15a1 1 0 0 1 1 -1h16a1 1 0 0 1 1 1v2a1 1 0 0 1 -1 1h-16a1 1 0 0 1 -1 -1l0 -2 M7 8l0 0 M7 16l0 0");
    public static Geometry BrandGithub { get; } = Geometry.Parse("M9 19c-4.3 1.4 -4.3 -2.5 -6 -3m12 5v-3.5c0 -1 .1 -1.4 -.5 -2c2.8 -.3 5.5 -1.4 5.5 -6a4.6 4.6 0 0 0 -1.3 -3.2a4.2 4.2 0 0 0 -.1 -3.2s-1.1 -.3 -3.5 1.3a12.3 12.3 0 0 0 -6.2 0c-2.4 -1.6 -3.5 -1.3 -3.5 -1.3a4.2 4.2 0 0 0 -.1 3.2a4.6 4.6 0 0 0 -1.3 3.2c0 4.6 2.7 5.7 5.5 6c-.6 .6 -.6 1.2 -.5 2v3.5");
    public static Geometry Code { get; } = Geometry.Parse("M7 8l-4 4l4 4 M17 8l4 4l-4 4 M14 4l-4 16");
    public static Geometry BrandFirefox { get; } = Geometry.Parse("M4.028 7.82a9 9 0 1 0 12.823 -3.4c-1.636 -1.02 -3.064 -1.02 -4.851 -1.02h-1.647 M4.914 9.485c-1.756 -1.569 -.805 -5.38 .109 -6.17c.086 .896 .585 1.208 1.111 1.685c.88 -.275 1.313 -.282 1.867 0c.82 -.91 1.694 -2.354 2.628 -2.093c-1.082 1.741 -.07 3.733 1.371 4.173c-.17 .975 -1.484 1.913 -2.76 2.686c-1.296 .938 -.722 1.85 0 2.234c.949 .506 3.611 -1 4.545 .354c-1.698 .102 -1.536 3.107 -3.983 2.727c2.523 .957 4.345 .462 5.458 -.34c1.965 -1.52 2.879 -3.542 2.879 -5.557c-.014 -1.398 .194 -2.695 -1.26 -4.75");
    public static Geometry Logout { get; } = Geometry.Parse("M14 8v-2a2 2 0 0 0 -2 -2h-7a2 2 0 0 0 -2 2v12a2 2 0 0 0 2 2h7a2 2 0 0 0 2 -2v-2 M9 12h12l-3 -3 M18 15l3 -3");
    public static Geometry Check { get; } = Geometry.Parse("M5 12l5 5l10 -10");
    public static Geometry CircleCheck { get; } = Geometry.Parse("M12 12m-9 0a9 9 0 1 0 18 0a9 9 0 1 0 -18 0 M9 12l2 2l4 -4");
    public static Geometry CircleX { get; } = Geometry.Parse("M12 12m-9 0a9 9 0 1 0 18 0a9 9 0 1 0 -18 0 M10 10l4 4 M14 10l-4 4");
    public static Geometry Download { get; } = Geometry.Parse("M4 17v2a2 2 0 0 0 2 2h12a2 2 0 0 0 2 -2v-2 M7 11l5 5l5 -5 M12 4l0 12");
    public static Geometry Upload { get; } = Geometry.Parse("M4 17v2a2 2 0 0 0 2 2h12a2 2 0 0 0 2 -2v-2 M7 9l5 -5l5 5 M12 4l0 12");
    public static Geometry Rocket { get; } = Geometry.Parse("M4 13a8 8 0 0 1 7 7a6 6 0 0 0 3 -5a9 9 0 0 0 6 -8a3 3 0 0 0 -3 -3a9 9 0 0 0 -8 6a6 6 0 0 0 -5 3 M7 14a6 6 0 0 0 -3 6a6 6 0 0 0 6 -3 M15 9a1 1 0 1 0 2 0a1 1 0 1 0 -2 0");
    public static Geometry Lock { get; } = Geometry.Parse("M5 11m0 2a2 2 0 0 1 2 -2h10a2 2 0 0 1 2 2v6a2 2 0 0 1 -2 2h-10a2 2 0 0 1 -2 -2z M10 11v-4a2 2 0 1 1 4 0v4");
    public static Geometry Copy { get; } = Geometry.Parse("M7 7m0 2.667a2.667 2.667 0 0 1 2.667 -2.667h8.666a2.667 2.667 0 0 1 2.667 2.667v8.666a2.667 2.667 0 0 1 -2.667 2.667h-8.666a2.667 2.667 0 0 1 -2.667 -2.667z M4.012 16.737a2.005 2.005 0 0 1 -1.012 -1.737v-10c0 -1.1 .9 -2 2 -2h10c.75 0 1.158 .385 1.5 1");
    public static Geometry Trash { get; } = Geometry.Parse("M4 7l16 0 M10 11l0 6 M14 11l0 6 M5 7l1 12a2 2 0 0 0 2 2h8a2 2 0 0 0 2 -2l1 -12 M9 7v-3a1 1 0 0 1 1 -1h4a1 1 0 0 1 1 1v3");
    public static Geometry InfoCircle { get; } = Geometry.Parse("M12 12m-9 0a9 9 0 1 0 18 0a9 9 0 1 0 -18 0 M12 9h.01 M11 12h1v4h1");
    public static Geometry AlertTriangle { get; } = Geometry.Parse("M12 9v4 M10.363 3.591l-8.106 13.534a1.914 1.914 0 0 0 1.636 2.871h16.214a1.914 1.914 0 0 0 1.636 -2.87l-8.106 -13.536a1.914 1.914 0 0 0 -3.274 0z M12 16h.01");
    public static Geometry Plug { get; } = Geometry.Parse("M7 12l5 5l-1.5 1.5a3.536 3.536 0 1 1 -5 -5l1.5 -1.5z M17 12l-5 -5l1.5 -1.5a3.536 3.536 0 1 1 5 5l-1.5 1.5z M3 21l2.5 -2.5 M18.5 5.5l2.5 -2.5 M10 11l-2 2 M13 14l-2 2");
    public static Geometry MapPin { get; } = Geometry.Parse("M12 11m-3 0a3 3 0 1 0 6 0a3 3 0 1 0 -6 0 M17.657 16.657l-4.243 4.243a2 2 0 0 1 -2.827 0l-4.244 -4.243a8 8 0 1 1 11.314 0z");
    public static Geometry Flag { get; } = Geometry.Parse("M5 5a5 5 0 0 1 7 0a5 5 0 0 0 5 0v9a5 5 0 0 1 -7 0a5 5 0 0 0 -5 0v-9z M5 21v-7");
    public static Geometry Stopwatch { get; } = Geometry.Parse("M12 13m-7 0a7 7 0 1 0 14 0a7 7 0 1 0 -14 0 M12 10l0 3l2 0 M9 2h6");
    public static Geometry ChartLine { get; } = Geometry.Parse("M4 19l16 0 M4 15l4 -6l4 2l4 -5l4 4");
    public static Geometry ListDetails { get; } = Geometry.Parse("M13 5h8 M13 9h5 M13 15h8 M13 19h5 M3 5a1 1 0 0 1 1 -1h4a1 1 0 0 1 1 1v4a1 1 0 0 1 -1 1h-4a1 1 0 0 1 -1 -1z M3 15a1 1 0 0 1 1 -1h4a1 1 0 0 1 1 1v4a1 1 0 0 1 -1 1h-4a1 1 0 0 1 -1 -1z");
    public static Geometry Key { get; } = Geometry.Parse("M10.5 13.5l4.5 4.5l2 -2l-1.5 -1.5l1.5 -1.5l-2 -2l-1 1l-4.5 -4.5a2.121 2.121 0 1 0 -3 3a2.121 2.121 0 0 0 3 3z M5.5 9.5l2 2");
    /// <summary>Restore glyph: the classic two overlapping squares.</summary>
    public static Geometry WindowRestore { get; } = Geometry.Parse("M8.5 8.5h10v10h-10z M5.5 15.5v-10h10");

    /// <summary>Builds a single-path icon that inherits Foreground and is stroked like Tabler.</summary>
    public static Avalonia.Controls.Shapes.Path Way(Geometry data, double size = 18, double thickness = 1.8)
    {
        var path = new Avalonia.Controls.Shapes.Path
        {
            Data = data,
            StrokeThickness = thickness,
            Stretch = Stretch.Uniform,
            StrokeLineCap = PenLineCap.Round,
            StrokeJoin = PenLineJoin.Round,
            Width = size,
            Height = size,
            HorizontalAlignment = Avalonia.Layout.HorizontalAlignment.Center,
            VerticalAlignment = Avalonia.Layout.VerticalAlignment.Center
        };
        return path;
    }
}
