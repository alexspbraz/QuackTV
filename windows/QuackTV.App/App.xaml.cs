using QuackTV.Core;
using QuackTV.Core.ViewModels;
using QuackTV.Core.Localization;
using System.Globalization;
using System.IO;
using System.Windows.Markup;
using System.Windows.Media;
using System.Windows;
using QuackTV.App.Controls;
using QuackTV.App.Views;
using QuackTV.Core.Epg;
using QuackTV.Core.Logging;
using QuackTV.Core.Settings;
using QuackTV.Core.Net;
using QuackTV.Core.Playlists;
using QuackTV.Core.Storage;

namespace QuackTV.App;

public partial class App : Application
{
    // Composition root. An optional first argument is a file or stream address to open.
    protected override void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);
        // An unexpected failure in a click handler (disk full, locked database) is reported, not fatal.
        DispatcherUnhandledException += (_, args) =>
        {
            Log.Error($"unexpected: {args.Exception}");
            MessageBox.Show(L.F("Something went wrong: {0}", args.Exception.Message), "QuackTV", MessageBoxButton.OK, MessageBoxImage.Warning);
            args.Handled = true;
        };
        try
        {
            var data = AppPaths.DataDirectory();
            Directory.CreateDirectory(data);
            // The player takes web addresses and full paths; "video.mp4" typed beside the file means this one.
            var open = e.Args.FirstOrDefault() is { } first && File.Exists(first) ? Path.GetFullPath(first) : e.Args.FirstOrDefault();
            // Before the log and the library: a second copy must not touch the folder.
            if ((_instance = SingleInstance.TryClaim(data)) is null)
            {
                if (SingleInstance.Send(data, open ?? "")) { Shutdown(); return; }
                Thread.Sleep(2000); // the first may have been closing
                if ((_instance = SingleInstance.TryClaim(data)) is null)
                {
                    ApplyLanguage(AppSettings.Load(Path.Combine(data, "settings.json")).Language);
                    MessageBox.Show(L.T("QuackTV is already running."), "QuackTV");
                    Shutdown();
                    return;
                }
            }
            var logs = Path.Combine(data, "logs");
            Log.Target = new FileLog(logs);
            Log.Info($"QuackTV {Version} starting, Windows {Environment.OSVersion.Version}, .NET {Environment.Version}");
            AppDomain.CurrentDomain.UnhandledException += (_, args) => Log.Error($"crash: {args.ExceptionObject}");
            var settings = AppSettings.Load(Path.Combine(data, "settings.json"));
            ApplyLanguage(settings.Language);
            ApplyTheme(settings.Theme, settings.Accent);
            SystemParameters.StaticPropertyChanged += (_, args) =>
            {
                // Later: WPF swaps the Fluent dictionary on the same notification.
                if (args.PropertyName == nameof(SystemParameters.HighContrast))
                    Dispatcher.BeginInvoke(() => ApplyTheme(_look.Theme, _look.Accent));
            };
            // Another contrast theme leaves HighContrast on; only the colours change.
            Microsoft.Win32.SystemEvents.UserPreferenceChanged += (_, args) =>
            {
                if (args.Category == Microsoft.Win32.UserPreferenceCategory.Color && SystemParameters.HighContrast)
                    Dispatcher.BeginInvoke(() => ApplyTheme(_look.Theme, _look.Accent));
            };
            var library = new Library(Path.Combine(data, "quacktv.db"))
            {
                SortByName = settings.SortByName,
                GuideOffsetHours = settings.GuideOffsetHours,
            };
            var http = Downloader.CreateHttpClient();
            var temp = Path.Combine(data, "temp");
            AppPaths.RemoveLeftovers(temp);
            var logos = new LogoCache(http, Path.Combine(data, "logos"));
            _ = Task.Run(() => logos.Trim());
            Logo.Cache = settings.ShowLogos ? logos : null;
            UiPlatform.Current = new WpfUiPlatform();
            MainWindow = new MainWindow(library, new PlaylistService(library, http, temp), new EpgService(library, http, temp),
                settings, new AppPaths(data, logos), open);
            MainWindow.Show();
            var window = (MainWindow)MainWindow;
            _instance.Listen(argument => Dispatcher.BeginInvoke(() => window.Receive(argument)));
        }
        catch (Exception ex)
        {
            Log.Error($"startup: {ex}");
            MessageBox.Show(L.F("QuackTV could not start: {0}", ex.Message), "QuackTV", MessageBoxButton.OK, MessageBoxImage.Error);
            Shutdown(1);
        }
    }

    private SingleInstance? _instance;

    public void StopListening() => _instance?.StopListening();

    public static string Version => typeof(App).Assembly.GetName().Version?.ToString(3) ?? "?";

    private static CultureInfo CultureFor(string code)
    {
        try { return CultureInfo.GetCultureInfo(code == L.English ? "en-GB" : code); }
        catch (CultureNotFoundException) { return CultureInfo.CurrentCulture; } // an unusual file name
    }

    // Chosen at start only: views read their text once. A chosen language also sets how dates and numbers look.
    private static void ApplyLanguage(string language)
    {
        var chosen = L.Use(language);
        var culture = language == "System" ? CultureInfo.CurrentCulture : CultureFor(chosen);
        CultureInfo.CurrentCulture = CultureInfo.DefaultThreadCurrentCulture = culture;
        // XAML formats dates in bindings with the element's language, which is not the thread's culture by default.
        FrameworkElement.LanguageProperty.OverrideMetadata(typeof(FrameworkElement),
            new FrameworkPropertyMetadata(XmlLanguage.GetLanguage(culture.IetfLanguageTag)));
    }

    public static bool IsLight(string theme) => theme == "Light" || (theme == "System" &&
        Microsoft.Win32.Registry.GetValue(@"HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize",
            "AppsUseLightTheme", 0) is 1);

    private readonly List<object> _accented = [];

    private (string Theme, string Accent) _look = ("Dark", "Gold");

    // Fluent paints rows and controls with system colours in high contrast, so our text must too.
    // Read each time: another contrast theme has other colours.
    private static Dictionary<string, Color> HighContrastRows() => new()
    {
        ["ListBoxItemForeground"] = SystemColors.WindowTextColor,
        ["ListBoxItemSelectedForegroundThemeBrush"] = SystemColors.HighlightTextColor,
        ["ListBoxItemSelectedBackgroundThemeBrush"] = SystemColors.HighlightColor,
        ["ListBoxItemSelectedBackgroundPointerOverThemeBrush"] = SystemColors.HighlightColor,
        ["ListBoxItemUnselectedBackgroundPointerOverThemeBrush"] = Colors.Transparent,
    };

    /// <summary>Light or dark and the accent colour; open windows follow at once.</summary>
    public void ApplyTheme(string theme, string accent)
    {
        _look = (theme, accent);
        var light = IsLight(theme);
#pragma warning disable WPF0001 // the Fluent theme is still marked experimental
        ThemeMode = light ? ThemeMode.Light : ThemeMode.Dark;
#pragma warning restore WPF0001
        var colours = Resources.MergedDictionaries.SelectMany(Flatten).First(d => d.Source?.OriginalString is { } source &&
            (source.EndsWith("Dark.xaml", StringComparison.OrdinalIgnoreCase) || source.EndsWith("Light.xaml", StringComparison.OrdinalIgnoreCase) ||
             source.EndsWith("HighContrast.xaml", StringComparison.OrdinalIgnoreCase)) &&
            !source.Contains("Fluent", StringComparison.OrdinalIgnoreCase));
        var contrast = SystemParameters.HighContrast;
        colours.Source = new Uri($"pack://application:,,,/QuackTV;component/Themes/{(contrast ? "HighContrast" : light ? "Light" : "Dark")}.xaml");
        // The other theme may colour different controls.
        foreach (var key in _accented) Resources.Remove(key);
        _accented.Clear();
        Resources.Remove("AccentBrush");
        if (contrast)
            foreach (var (key, color) in HighContrastRows())
            {
                Resources[key] = new SolidColorBrush(color);
                _accented.Add(key);
            }
        else ApplyAccent(accent, light);
        foreach (Window window in Windows) Redraw(window);

        static IEnumerable<ResourceDictionary> Flatten(ResourceDictionary d) => d.MergedDictionaries.SelectMany(Flatten).Prepend(d);
    }

    // The Fluent controls paint with shades of the Windows accent. Every brush that uses one is overridden here:
    // direct entries win over the merged dictionaries.
    private void ApplyAccent(string name, bool light)
    {
        var shades = AppSettings.Accents.GetValueOrDefault(name, AppSettings.Accents["Gold"]);
        var accent = (Color)ColorConverter.ConvertFromString(light ? shades.Light : shades.Dark);
        Resources["AccentBrush"] = new SolidColorBrush(accent);
        var windows = new[] { SystemColors.AccentColor, SystemColors.AccentColorLight1, SystemColors.AccentColorLight2, SystemColors.AccentColorLight3,
            SystemColors.AccentColorDark1, SystemColors.AccentColorDark2, SystemColors.AccentColorDark3 }.Select(c => (c.R, c.G, c.B)).ToHashSet();
        foreach (var fluent in Resources.MergedDictionaries.Where(d => d.Source?.OriginalString.Contains("Fluent", StringComparison.OrdinalIgnoreCase) == true))
            foreach (var key in fluent.Keys)
                // The focused text box underline is a gradient with one accent stop.
                if (fluent[key] is LinearGradientBrush gradient && gradient.GradientStops.Any(stop => windows.Contains((stop.Color.R, stop.Color.G, stop.Color.B))))
                {
                    var copy = gradient.Clone();
                    foreach (var stop in copy.GradientStops)
                        if (windows.Contains((stop.Color.R, stop.Color.G, stop.Color.B))) stop.Color = accent;
                    Resources[key] = copy;
                    _accented.Add(key);
                }
                else if (fluent[key] is SolidColorBrush brush && windows.Contains((brush.Color.R, brush.Color.G, brush.Color.B)))
                {
                    // A selected row keeps its own text colours, so it only gets a tint.
                    var tint = key is string row && row.StartsWith("ListBoxItem", StringComparison.Ordinal) ? 0.45 : 1;
                    Resources[key] = new SolidColorBrush(accent) { Opacity = tint * brush.Opacity * brush.Color.A / 255 };
                    _accented.Add(key);
                }
    }

    // Controls that paint themselves (the guide timeline) look colours up only when drawing.
    private static void Redraw(DependencyObject parent)
    {
        (parent as UIElement)?.InvalidateVisual();
        for (var i = 0; i < VisualTreeHelper.GetChildrenCount(parent); i++) Redraw(VisualTreeHelper.GetChild(parent, i));
    }
}
