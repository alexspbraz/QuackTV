using System.ComponentModel;
using System.Windows;
using System.Windows.Input;
using System.Windows.Threading;

namespace QuackTV.App.Views;

public partial class OverlayWindow : Window
{
    private readonly DispatcherTimer _hide = new() { Interval = TimeSpan.FromSeconds(3) };
    private Point _lastMouse;
    private bool _tabbing; // the keyboard is walking the controls

    public OverlayWindow()
    {
        InitializeComponent();
        _hide.Tick += (_, _) =>
        {
            // Focus left behind by a mouse click does not count, or the bar would never hide.
            if (Bar.IsMouseOver || Bar.MenuOpen || _tabbing && Bar.IsKeyboardFocusWithin) return;
            _hide.Stop();
            Bar.Visibility = Visibility.Collapsed;
            Cursor = Cursors.None;
        };
        IsVisibleChanged += (_, _) =>
        {
            if (IsVisible) ShowControls();
            else _hide.Stop();
        };
        PreviewKeyDown += (_, e) =>
        {
            if (e.Key != Key.Tab) return;
            _tabbing = true;
            var wasHidden = Bar.Visibility != Visibility.Visible;
            ShowControls();
            if (!wasHidden && Bar.IsKeyboardFocusWithin) return;
            UpdateLayout();
            Bar.MoveFocus(new TraversalRequest(FocusNavigationDirection.First));
            e.Handled = true;
        };
        PreviewMouseDown += (_, _) => _tabbing = false;
        MouseMove += (_, e) =>
        {
            var position = e.GetPosition(this);
            if (position == _lastMouse) return; // WPF also raises this when content changes under a still mouse
            _lastMouse = position;
            _tabbing = false;
            ShowControls();
        };
    }

    // Buffering, reconnecting and the channel name must be seen even with the controls hidden.
    public void Follow(INotifyPropertyChanged player) => player.PropertyChanged += (_, e) =>
    {
        if (IsVisible && e.PropertyName is "Status" or "Title") ShowControls();
    };

    public void ShowControls()
    {
        Bar.Visibility = Visibility.Visible;
        Cursor = null;
        _hide.Stop();
        _hide.Start();
    }
}
