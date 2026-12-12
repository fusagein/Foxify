using Avalonia;
using Avalonia.Controls;
using Avalonia.Media;
using Avalonia.Styling;

namespace Foxify.UI.Controls;

/// <summary>
/// Tiny helpers that keep XAML readable: a class-driven state attribute on a root panel,
/// so styling can react to "connected" / "connecting" / "error" without binding converters.
/// </summary>
public static class StateStyles
{
    public static readonly AttachedProperty<string> ModeProperty =
        AvaloniaProperty.RegisterAttached<Control, string>("Mode", typeof(StateStyles), "");

    public static void SetMode(Control control, string value) => control.SetValue(ModeProperty, value);
    public static string GetMode(Control control) => control.GetValue(ModeProperty);

    public static IBrush Brush(string hex) => new SolidColorBrush(Color.Parse(hex));
    public static IBrush Brush(string hex, double alpha) => new SolidColorBrush(Color.Parse(hex), alpha);
}

/// <summary>Formats byte counts for the stat boxes and the activity page.</summary>
public static class ByteFormat
{
    private static readonly string[] Units = { "B", "KB", "MB", "GB", "TB", "PB" };

    public static (string value, string unit) Split(double bytes)
    {
        var value = Math.Max(0, bytes);
        var index = 0;
        while (value >= 1024 && index < Units.Length - 1)
        {
            value /= 1024;
            index++;
        }
        var digits = value >= 100 ? "0" : value >= 10 ? "0.#" : "0.##";
        return (value.ToString(digits, System.Globalization.CultureInfo.InvariantCulture), Units[index]);
    }

    public static string Text(double bytes)
    {
        var (value, unit) = Split(bytes);
        return value + " " + unit;
    }

    public static string Rate(double bytesPerSecond) => Text(bytesPerSecond) + "/s";

    public static string Clock(TimeSpan span)
    {
        var total = Math.Max(0, (long)span.TotalSeconds);
        var hours = total / 3600;
        var minutes = total % 3600 / 60;
        var seconds = total % 60;
        return hours > 0 ? $"{hours}:{minutes:00}:{seconds:00}" : $"{minutes}:{seconds:00}";
    }
}
