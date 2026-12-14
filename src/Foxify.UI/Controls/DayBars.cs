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
using Avalonia;
using Avalonia.Controls;
using Avalonia.Media;

namespace Foxify.UI.Controls;

/// <summary>Fourteen-day payload chart used by the Activity page.</summary>
public sealed class DayBars : Control
{
    private IReadOnlyList<(string label, long bytes)> _days = Array.Empty<(string, long)>();

    public static readonly StyledProperty<IBrush?> BarBrushProperty =
        AvaloniaProperty.Register<DayBars, IBrush?>(nameof(BarBrush));

    public IBrush? BarBrush
    {
        get => GetValue(BarBrushProperty);
        set => SetValue(BarBrushProperty, value);
    }

    public void SetDays(IReadOnlyList<(string label, long bytes)> days)
    {
        _days = days;
        InvalidateVisual();
    }

    public override void Render(DrawingContext context)
    {
        var width = Bounds.Width;
        var height = Bounds.Height;
        if (width <= 4 || height <= 4) return;

        const double labelHeight = 18;
        var chartHeight = height - labelHeight;
        var slot = width / Math.Max(1, _days.Count == 0 ? 14 : _days.Count);

        context.DrawLine(new Pen(new SolidColorBrush(Color.Parse("#1B1714")), 1),
            new Point(0, chartHeight + 0.5), new Point(width, chartHeight + 0.5));

        if (_days.Count == 0)
        {
            DrawText(context, "No traffic recorded yet", width / 2, chartHeight / 2, 11,
                new SolidColorBrush(Color.Parse("#6D635B")), true);
            return;
        }

        long peak = 1;
        foreach (var (_, bytes) in _days) peak = Math.Max(peak, bytes);

        var labelBrush = new SolidColorBrush(Color.Parse("#4C443D"));
        var emptyBrush = new SolidColorBrush(Color.Parse("#26201C"), 0.6);
        var barBrush = BarBrush ?? new SolidColorBrush(Color.Parse("#F97316"));

        for (var i = 0; i < _days.Count; i++)
        {
            var (label, bytes) = _days[i];
            var barWidth = Math.Min(26, slot * 0.52);
            var x = i * slot + (slot - barWidth) / 2;
            var ratio = bytes / (double)peak;
            var barHeight = Math.Max(bytes > 0 ? 4 : 2, ratio * (chartHeight - 12));
            var rect = new Rect(x, chartHeight - barHeight, barWidth, barHeight);
            var radius = Math.Min(4, barWidth / 2);

            if (bytes > 0)
            {
                var brush = new LinearGradientBrush
                {
                    StartPoint = new RelativePoint(0, 0, RelativeUnit.Relative),
                    EndPoint = new RelativePoint(0, 1, RelativeUnit.Relative),
                    GradientStops =
                    {
                        new GradientStop(((ISolidColorBrush)barBrush).Color, 0),
                        new GradientStop(Color.FromArgb(0x40, ((ISolidColorBrush)barBrush).Color.R,
                            ((ISolidColorBrush)barBrush).Color.G, ((ISolidColorBrush)barBrush).Color.B), 1)
                    }
                };
                context.DrawRectangle(brush, null, rect, radius, radius);
            }
            else
            {
                context.DrawRectangle(emptyBrush, null, rect, radius, radius);
            }

            DrawText(context, label, x + barWidth / 2, height - 5, 9, labelBrush, true);
        }
    }

    private static void DrawText(DrawingContext context, string text, double x, double baselineY, double size, IBrush brush, bool centered)
    {
        var formatted = new FormattedText(text, System.Globalization.CultureInfo.InvariantCulture,
            FlowDirection.LeftToRight, Typeface.Default, size, brush);
        var origin = centered ? new Point(x - formatted.Width / 2, baselineY - formatted.Height) : new Point(x, baselineY - formatted.Height);
        context.DrawText(formatted, origin);
    }
}
