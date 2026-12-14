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
using Avalonia.Input;
using Avalonia.Media;
using Avalonia.Threading;
using Avalonia.Interactivity;
using Foxify.Engine;

namespace Foxify.UI.Controls;

/// <summary>
/// The connect control. Everything is drawn directly by Avalonia (no template, no
/// raster assets): concentric rings, a dashed halo that only spins while connecting,
/// a state-aware core with the power glyph, and a ripple on every press.
/// </summary>
public sealed class PowerButton : Control
{
    private static readonly Color IdleCore = Color.Parse("#2A1A0C");
    private static readonly Color IdleCoreEdge = Color.Parse("#3A2410");
    private static readonly Color IdleGlyph = Color.Parse("#FF9D5C");
    private static readonly Color ConnectedCore = Color.Parse("#23B981");
    private static readonly Color ConnectedCore2 = Color.Parse("#0F7A53");
    private static readonly Color ConnectedGlyph = Color.Parse("#07231A");
    private static readonly Color BusyCore = Color.Parse("#F97316");
    private static readonly Color BusyCore2 = Color.Parse("#B4400B");
    private static readonly Color BusyGlyph = Color.Parse("#1A0D05");
    private static readonly Color ErrorCore = Color.Parse("#5A201C");

    private static readonly Geometry Glyph = Icons.Power;

    private readonly DispatcherTimer _animation;
    private double _haloAngle;
    private readonly List<(DateTime started, Point origin)> _ripples = new();

    /// <summary>Raised on click/tap; the view starts or stops the tunnel in response.</summary>
    public event EventHandler? Pressed;

    public static readonly StyledProperty<ConnState> StateProperty =
        AvaloniaProperty.Register<PowerButton, ConnState>(nameof(State));


    public ConnState State
    {
        get => GetValue(StateProperty);
        set => SetValue(StateProperty, value);
    }

    public PowerButton()
    {
        Width = 196;
        Height = 196;
        Cursor = new Cursor(StandardCursorType.Hand);
        _animation = new DispatcherTimer(TimeSpan.FromMilliseconds(33), DispatcherPriority.Render, (_, _) => Advance());
        _animation.Start();
        DetachedFromVisualTree += (_, _) => _animation.Stop();
        AttachedToVisualTree += (_, _) => _animation.Start();
    }

    protected override void OnPropertyChanged(AvaloniaPropertyChangedEventArgs change)
    {
        base.OnPropertyChanged(change);
        if (change.Property == StateProperty || change.Property == IsPointerOverProperty) InvalidateVisual();
    }

    private void Advance()
    {
        var busy = State == ConnState.Connecting;
        if (busy) _haloAngle = (_haloAngle + 3.2) % 360;

        var changed = busy || _ripples.Count > 0;
        if (_ripples.Count > 0)
        {
            var now = DateTime.UtcNow;
            _ripples.RemoveAll(r => (now - r.started).TotalMilliseconds > 900);
        }

        if (changed) InvalidateVisual();
    }

    protected override void OnPointerPressed(PointerPressedEventArgs e)
    {
        base.OnPointerPressed(e);
        _ripples.Add((DateTime.UtcNow, e.GetPosition(this)));
        InvalidateVisual();
        Pressed?.Invoke(this, EventArgs.Empty);
        e.Handled = true;
    }

    public override void Render(DrawingContext context)
    {
        if (Bounds.Width <= 4 || Bounds.Height <= 4) return;

        var center = new Point(Bounds.Width / 2, Bounds.Height / 2);
        var isBusy = State == ConnState.Connecting;
        var isConnected = State == ConnState.Connected;
        var isError = State == ConnState.Error;
        var accent = isConnected ? Color.Parse("#37D399")
            : isError ? Color.Parse("#EF4444")
            : Color.Parse("#F97316");

        // ---- outer rings
        DrawRing(context, center, 92, Color.Parse("#231D19"), 1);
        DrawRing(context, center, 74, isConnected ? Color.Parse("#1B3A2F") : Color.Parse("#241C16"), 1);
        DrawRing(context, center, 55, isConnected ? Color.Parse("#37D39933") : Color.Parse("#2B211A"), 1);

        // ---- dashed halo (only while connecting)
        if (isBusy)
        {
            using (context.PushTransform(Matrix.CreateTranslation(-center.X, -center.Y) * Matrix.CreateRotation(_haloAngle * Math.PI / 180) * Matrix.CreateTranslation(center.X, center.Y)))
            {
                var pen = new Pen(new SolidColorBrush(accent, 0.55), 1.2)
                {
                    DashStyle = new DashStyle(new double[] { 2, 6 }, 0)
                };
                context.DrawEllipse(null, pen, center, 100, 100);
            }
        }

        // ---- glow behind the core
        var glow = new RadialGradientBrush
        {
            Center = new RelativePoint(0.5, 0.5, RelativeUnit.Relative),
            GradientOrigin = new RelativePoint(0.5, 0.5, RelativeUnit.Relative),
            RadiusX = new RelativeScalar(0.5, RelativeUnit.Relative),
            RadiusY = new RelativeScalar(0.5, RelativeUnit.Relative),
            GradientStops =
            {
                new GradientStop(Color.FromArgb(isConnected ? (byte)90 : (byte)60, accent.R, accent.G, accent.B), 0),
                new GradientStop(Color.FromArgb(0, accent.R, accent.G, accent.B), 1)
            }
        };
        context.DrawEllipse(glow, null, center, 54, 54);

        // ---- core
        var coreRadius = 33.0 * (IsPointerOver ? 1.05 : 1.0);
        var core = new RadialGradientBrush
        {
            Center = new RelativePoint(0.5, 0.36, RelativeUnit.Relative),
            GradientOrigin = new RelativePoint(0.5, 0.32, RelativeUnit.Relative),
            RadiusX = new RelativeScalar(0.62, RelativeUnit.Relative),
            RadiusY = new RelativeScalar(0.62, RelativeUnit.Relative),
            GradientStops = isConnected
                ? new GradientStops { new(ConnectedCore, 0), new(ConnectedCore2, 1) }
                : isBusy
                    ? new GradientStops { new(BusyCore, 0), new(BusyCore2, 1) }
                    : isError
                        ? new GradientStops { new(ErrorCore, 0), new(Color.Parse("#2A100E"), 1) }
                        : new GradientStops { new(IdleCoreEdge, 0), new(IdleCore, 1) }
        };
        var corePen = new Pen(new SolidColorBrush(accent, isConnected || isBusy ? 0.55 : 0.35), 1.2);
        context.DrawEllipse(core, corePen, center, coreRadius, coreRadius);

        // ---- power glyph
        var glyphColor = isConnected ? ConnectedGlyph : isBusy ? BusyGlyph : isError ? Color.Parse("#FFD9D9") : IdleGlyph;
        using (context.PushTransform(Matrix.CreateTranslation(center.X - 13, center.Y - 13)))
        {
            var glyphPen = new Pen(new SolidColorBrush(glyphColor), 1.9)
            {
                LineCap = PenLineCap.Round,
                LineJoin = PenLineJoin.Round
            };
            context.DrawGeometry(null, glyphPen, Glyph);
        }

        // ---- ripple
        var now = DateTime.UtcNow;
        foreach (var (started, origin) in _ripples)
        {
            var progress = Math.Clamp((now - started).TotalMilliseconds / 900.0, 0, 1);
            var radius = coreRadius + progress * 60;
            var pen = new Pen(new SolidColorBrush(accent, 0.5 * (1 - progress)), 1.4);
            context.DrawEllipse(null, pen, origin, radius, radius);
        }
    }

    private static void DrawRing(DrawingContext context, Point center, double radius, Color color, double thickness) =>
        context.DrawEllipse(null, new Pen(new SolidColorBrush(color), thickness), center, radius, radius);
}
