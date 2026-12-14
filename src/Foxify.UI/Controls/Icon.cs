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
using Avalonia.Controls.Primitives;
using Avalonia.Media;

namespace Foxify.UI.Controls;

/// <summary>
/// A stroke icon rendered from Tabler path geometry. Foreground is inherited, so an icon
/// follows whatever colour its container sets — exactly like the rest of the type.
/// </summary>
public sealed class Icon : TemplatedControl
{
    public static readonly StyledProperty<Geometry?> DataProperty =
        AvaloniaProperty.Register<Icon, Geometry?>(nameof(Data));

    public static readonly StyledProperty<double> SizeProperty =
        AvaloniaProperty.Register<Icon, double>(nameof(Size), 18d);

    public static readonly StyledProperty<double> ThicknessProperty =
        AvaloniaProperty.Register<Icon, double>(nameof(Thickness), 1.8d);

    static Icon()
    {
        AffectsRender<Icon>(DataProperty, SizeProperty, ThicknessProperty);
        AffectsMeasure<Icon>(SizeProperty);
    }

    public Geometry? Data
    {
        get => GetValue(DataProperty);
        set => SetValue(DataProperty, value);
    }

    public double Size
    {
        get => GetValue(SizeProperty);
        set => SetValue(SizeProperty, value);
    }

    public double Thickness
    {
        get => GetValue(ThicknessProperty);
        set => SetValue(ThicknessProperty, value);
    }

    protected override Size MeasureOverride(Size availableSize) => new(Size, Size);

    public override void Render(DrawingContext context)
    {
        var geometry = Data;
        if (geometry is null) return;

        // A horizontal rule (the caption's minus) has zero height, so the guard must not
        // be "both axes present" — it is only "something to draw".
        var bounds = geometry.Bounds;
        if (bounds.Width <= 0 && bounds.Height <= 0) return;

        var scale = Size / 24d;
        using (context.PushTransform(Matrix.CreateScale(scale, scale)))
        {
            var pen = new Pen(Foreground ?? Brushes.White, Thickness / scale)
            {
                LineCap = PenLineCap.Round,
                LineJoin = PenLineJoin.Round
            };
            context.DrawGeometry(null, pen, geometry);
        }
    }
}
