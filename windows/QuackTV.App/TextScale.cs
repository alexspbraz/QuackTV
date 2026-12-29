using System.Windows;
using System.Windows.Media;

namespace QuackTV.App;

/// <summary>
/// The Windows "Text size" accessibility setting, which WPF ignores: the text areas are zoomed by it.
/// shortcut: read at start, capped at 150 % (more does not fit the smallest window), menus stay as they are;
/// add an own setting if that is not enough.
/// </summary>
public static class TextScale
{
    public static double Factor { get; } = Clamp(Microsoft.Win32.Registry.GetValue(
        @"HKEY_CURRENT_USER\Software\Microsoft\Accessibility", "TextScaleFactor", 100));

    public static double Clamp(object? percent) => percent is int value ? Math.Clamp(value / 100.0, 1, 1.5) : 1;

    public static void Apply(params FrameworkElement[] elements)
    {
        if (Factor == 1) return;
        foreach (var element in elements) element.LayoutTransform = new ScaleTransform(Factor, Factor);
    }

    /// <summary>A window size or minimum that still holds the zoomed content, as far as the screen allows.</summary>
    public static (double Width, double Height) Minimum(double width, double height) =>
        (Math.Min(width * Factor, SystemParameters.WorkArea.Width), Math.Min(height * Factor, SystemParameters.WorkArea.Height));

    /// <summary>A dialog: its content, and its fixed size as far as the screen allows.</summary>
    public static void Apply(Window window)
    {
        if (Factor == 1 || window.Content is not FrameworkElement content) return;
        Apply(content);
        var screen = SystemParameters.WorkArea;
        window.MinWidth = Math.Min(window.MinWidth * Factor, screen.Width);
        window.MinHeight = Math.Min(window.MinHeight * Factor, screen.Height);
        if (!double.IsNaN(window.Width)) window.Width = Math.Min(window.Width * Factor, screen.Width);
        if (!double.IsNaN(window.Height)) window.Height = Math.Min(window.Height * Factor, screen.Height);
    }
}
