using System.Windows;
using System.Windows.Automation.Peers;
using System.Windows.Threading;

namespace QuackTV.App.Controls;

/// <summary>
/// Has a screen reader say a text when it changes; WPF does not do that for AutomationProperties.LiveSetting alone.
/// Bind <c>Live.Text</c> to the element's own text and set LiveSetting on it.
/// </summary>
public static class Live
{
    public static readonly DependencyProperty TextProperty = DependencyProperty.RegisterAttached(
        "Text", typeof(string), typeof(Live), new PropertyMetadata("", OnTextChanged));

    public static void SetText(UIElement element, string value) => element.SetValue(TextProperty, value);
    public static string GetText(UIElement element) => (string)element.GetValue(TextProperty);

    private static void OnTextChanged(DependencyObject d, DependencyPropertyChangedEventArgs e)
    {
        if (string.IsNullOrEmpty(e.NewValue as string)) return;
        // Later: the element, or its window, may only be shown because of this text.
        d.Dispatcher.BeginInvoke(DispatcherPriority.Loaded, () =>
        {
            // A hidden copy (the window's control bar while in fullscreen) must not say it a second time.
            if (d is UIElement { IsVisible: true } shown)
                UIElementAutomationPeer.CreatePeerForElement(shown)?.RaiseAutomationEvent(AutomationEvents.LiveRegionChanged);
        });
    }
}
