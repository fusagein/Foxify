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

/// <summary>A small filled line chart for live throughput. Redraws only its own surface.</summary>
public sealed class Sparkline : Control
{
    private readonly List<(double down, double up)> _samples = new();
    private const int Capacity = 60;
    private double _peak = 1;

    public static readonly StyledProperty<IBrush?> DownBrushProperty =
        AvaloniaProperty.Register<Sparkline, IBrush?>(nameof(DownBrush));

    public static readonly StyledProperty<IBrush?> UpBrushProperty =
        AvaloniaProperty.Register<Sparkline, IBrush?>(nameof(UpBrush));

    public IBrush? DownBrush
    {
        get => GetValue(DownBrushProperty);
        set => SetValue(DownBrushProperty, value);
    }

    public IBrush? UpBrush
    {
        get => GetValue(UpBrushProperty);
        set => SetValue(UpBrushProperty, value);
    }

    public double Peak => _peak;

    public void Push(double down, double up)
    {
        _samples.Add((Math.Max(0, down), Math.Max(0, up)));
        if (_samples.Count > Capacity) _samples.RemoveAt(0);
        _peak = 1;
        foreach (var (d, u) in _samples) _peak = Math.Max(_peak, Math.Max(d, u));
        InvalidateVisual();
    }

    public void Reset()
    {
        _samples.Clear();
        _peak = 1;
        InvalidateVisual();
    }

    public override void Render(DrawingContext context)
    {
        var bounds = Bounds;
        var width = bounds.Width;
        var height = bounds.Height;
        if (width <= 2 || height <= 2) return;

        var pen = new Pen(new SolidColorBrush(Color.Parse("#2A231E")), 1);
        context.DrawLine(pen, new Point(0, height - 0.5), new Point(width, height - 0.5));

        if (_samples.Count < 2)
        {
            var hint = new FormattedText("Waiting for live traffic", System.Globalization.CultureInfo.InvariantCulture,
                FlowDirection.LeftToRight, Typeface.Default, 10.5, new SolidColorBrush(Color.Parse("#4C443D")));
            context.DrawText(hint, new Point((width - hint.Width) / 2, (height - hint.Height) / 2));
            return;
        }

        var stepX = width / (Capacity - 1);
        var offset = (Capacity - _samples.Count) * stepX;

        DrawSeries(context, true, offset, stepX, width, height);
        DrawSeries(context, false, offset, stepX, width, height);
    }

    private void DrawSeries(DrawingContext context, bool download, double offset, double stepX, double width, double height)
    {
        var geometry = new StreamGeometry();
        using (var ctx = geometry.Open())
        {
            ctx.BeginFigure(new Point(offset, height), true);
            for (var i = 0; i < _samples.Count; i++)
            {
                var sample = download ? _samples[i].down : _samples[i].up;
                var x = offset + i * stepX;
                var y = height - 3 - sample / _peak * (height - 10);
                ctx.LineTo(new Point(x, y));
            }
            ctx.LineTo(new Point(offset + (_samples.Count - 1) * stepX, height));
            ctx.EndFigure(true);
        }

        if (download)
        {
            var fill = new LinearGradientBrush
            {
                StartPoint = new RelativePoint(0, 0, RelativeUnit.Relative),
                EndPoint = new RelativePoint(0, 1, RelativeUnit.Relative),
                GradientStops =
                {
                    new GradientStop(Color.Parse("#3DF97316"), 0),
                    new GradientStop(Color.Parse("#00F97316"), 1)
                }
            };
            context.DrawGeometry(fill, null, geometry);
        }

        var line = new StreamGeometry();
        using (var ctx = line.Open())
        {
            ctx.BeginFigure(new Point(offset, height - 3 - (_samples.Count > 0 ? (download ? _samples[0].down : _samples[0].up) : 0) / _peak * (height - 10)), false);
            for (var i = 0; i < _samples.Count; i++)
            {
                var sample = download ? _samples[i].down : _samples[i].up;
                ctx.LineTo(new Point(offset + i * stepX, height - 3 - sample / _peak * (height - 10)));
            }
            ctx.EndFigure(false);
        }

        var stroke = new Pen((download ? DownBrush : UpBrush) ?? Brushes.Orange, 1.6)
        {
            LineJoin = PenLineJoin.Round,
            LineCap = PenLineCap.Round
        };
        context.DrawGeometry(null, stroke, line);
    }
}
