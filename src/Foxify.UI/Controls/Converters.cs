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
using System.Globalization;
using Avalonia.Data.Converters;
using Avalonia.Media;

namespace Foxify.UI.Controls;

/// <summary>Selected-vs-idle brushes for the location tiles.</summary>
public sealed class SelectedBrushConverter : IValueConverter
{
    public static readonly SelectedBrushConverter Background = new("#1E1409", "#131110");
    public static readonly SelectedBrushConverter Border = new("#5A2F14", "#23201D");

    private readonly IBrush _selected;
    private readonly IBrush _idle;

    public SelectedBrushConverter(string selected, string idle)
    {
        _selected = new SolidColorBrush(Color.Parse(selected));
        _idle = new SolidColorBrush(Color.Parse(idle));
    }

    public object? Convert(object? value, Type targetType, object? parameter, CultureInfo culture) =>
        value is true ? _selected : _idle;

    public object? ConvertBack(object? value, Type targetType, object? parameter, CultureInfo culture) =>
        throw new NotSupportedException();
}

/// <summary>
/// Resolves an "avares://" flag path into a bitmap lazily and caches it, so a list of
/// 200+ locations loads each flag once. Returns null for unknown codes, which lets the
/// view fall back to the globe glyph.
/// </summary>
public sealed class FlagConverter : IValueConverter
{
    public static readonly FlagConverter Instance = new();
    private readonly Dictionary<string, Avalonia.Media.Imaging.Bitmap?> _cache = new(StringComparer.Ordinal);

    public object? Convert(object? value, Type targetType, object? parameter, CultureInfo culture)
    {
        if (value is not string path || path.Length == 0) return null;
        lock (_cache)
        {
            if (_cache.TryGetValue(path, out var cached)) return cached;
            Avalonia.Media.Imaging.Bitmap? bitmap = null;
            try
            {
                using var stream = Avalonia.Platform.AssetLoader.Open(new Uri(path));
                bitmap = new Avalonia.Media.Imaging.Bitmap(stream);
            }
            catch { bitmap = null; }
            _cache[path] = bitmap;
            return bitmap;
        }
    }

    public object? ConvertBack(object? value, Type targetType, object? parameter, CultureInfo culture) =>
        throw new NotSupportedException();
}

/// <summary>Level colour for a log line.</summary>
public sealed class LogLevelBrushConverter : IValueConverter
{
    public static readonly LogLevelBrushConverter Instance = new();

    public object? Convert(object? value, Type targetType, object? parameter, CultureInfo culture) => (value as string) switch
    {
        "error" => new SolidColorBrush(Color.Parse("#F87171")),
        "warn" => new SolidColorBrush(Color.Parse("#EAB308")),
        "success" => new SolidColorBrush(Color.Parse("#37D399")),
        _ => new SolidColorBrush(Color.Parse("#6D635B"))
    };

    public object? ConvertBack(object? value, Type targetType, object? parameter, CultureInfo culture) =>
        throw new NotSupportedException();
}
