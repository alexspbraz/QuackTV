using System.Windows.Shapes;
using System.Windows.Media;
using System.Windows.Automation;
using QuackTV.Core;
using QuackTV.Core.Localization;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Controls;
using Microsoft.Win32;
using QuackTV.Core.ViewModels;
using QuackTV.Core.Logging;
using QuackTV.Core.Playback;
using QuackTV.Core.Settings;

namespace QuackTV.App.Views;

public partial class SettingsWindow : Window
{
    private readonly AppSettings _settings;
    private readonly AppPaths _paths;
    private readonly PlayerViewModel _player;
    private readonly LibraryViewModel? _library;

    public SettingsWindow(AppSettings settings, AppPaths paths, PlayerViewModel player, LibraryViewModel? library)
    {
        InitializeComponent();
        TextScale.Apply(this);
        (_settings, _paths, _player, _library) = (settings, paths, player, library);
        HistoryButton.IsEnabled = ExportButton.IsEnabled = RestoreButton.IsEnabled = library is not null;

        HwdecBox.SelectedValue = settings.Hwdec;
        Fill(AdapterBox, L.T("Chosen by Windows"), GraphicsCards().Select(n => new Choice<string>(n, n)), settings.Adapter);
        Fill(AudioBox, L.T("Windows default"), AudioDevices.List().Select(d => new Choice<string>(d.Key, d.Value)), settings.AudioDevice);
        Choose(BufferBox, settings.BufferSeconds, s => L.F("{0} seconds", s));
        AudioLanguageBox.Text = settings.AudioLanguage;
        SubtitleLanguageBox.Text = settings.SubtitleLanguage;
        SubtitlesOffBox.IsChecked = settings.SubtitlesOff;
        // Each language is named in itself, so it can be found from any other.
        LanguageBox.ItemsSource = L.Available().Select(l => new Choice<string>(l.Name, l.Code))
            .Prepend(new Choice<string>("English", L.English))
            .Prepend(new Choice<string>(L.T("Same as Windows"), "System")).ToList();
        LanguageBox.SelectedValue = settings.Language;
        ThemeBox.SelectedValue = settings.Theme;
        AddAccents(settings.Accent);
        PaintSwatches();
        // Tried out at once; the main window puts the saved look back if this is cancelled.
        ThemeBox.SelectionChanged += (_, _) => Preview();
        foreach (var button in AccentPanel.Children.OfType<RadioButton>()) button.Checked += (_, _) => Preview();
        LogosBox.IsChecked = settings.ShowLogos;
        StartupBox.IsChecked = AutoStart.Enabled;
        PlayLastBox.IsChecked = settings.PlayLastOnStart;
        FullscreenBox.IsChecked = settings.StartFullscreen;
        TopmostBox.IsChecked = settings.AlwaysOnTop;
        UpdatesBox.IsChecked = settings.CheckForUpdates;
        ReconnectBox.IsChecked = settings.AutoReconnect;
        SwitchBox.IsChecked = settings.SwitchVersions;
        CertificatesBox.IsChecked = settings.VerifyCertificates;
        SortBox.IsChecked = settings.SortByName;
        Choose(SizeBox, new[] { 75, 100, 125, 150, 200 }, settings.SubtitlePercent, v => $"{v} %");
        Choose(OffsetBox, Enumerable.Range(-12, 25), settings.GuideOffsetHours, v => L.F("{0} h", v > 0 ? $"+{v}" : $"{v}"));
    }

    private void AddAccents(string current)
    {
        var names = new Dictionary<string, string>
        {
            ["Gold"] = L.T("Gold"), ["Blue"] = L.T("Blue"), ["Green"] = L.T("Green"),
            ["Teal"] = L.T("Teal"), ["Purple"] = L.T("Purple"), ["Pink"] = L.T("Pink"),
        };
        foreach (var name in AppSettings.Accents.Keys)
        {
            var content = new StackPanel { Orientation = Orientation.Horizontal };
            content.Children.Add(new Ellipse { Width = 16, Height = 16, Margin = new Thickness(0, 0, 6, 0) });
            content.Children.Add(new TextBlock { Text = names[name] });
            var button = new RadioButton { GroupName = "Accent", Tag = name, Content = content, IsChecked = name == current, MinWidth = 90, Margin = new Thickness(0, 0, 8, 0) };
            AutomationProperties.SetName(button, names[name]);
            AccentPanel.Children.Add(button);
        }
        if (!AppSettings.Accents.ContainsKey(current)) ((RadioButton)AccentPanel.Children[0]).IsChecked = true;
    }

    private string ChosenTheme => ThemeBox.SelectedValue as string ?? "Dark";
    private string ChosenAccent => AccentPanel.Children.OfType<RadioButton>().FirstOrDefault(b => b.IsChecked == true)?.Tag as string ?? "Gold";

    private void Preview()
    {
        ((App)Application.Current).ApplyTheme(ChosenTheme, ChosenAccent);
        PaintSwatches();
    }

    // Each swatch is the shade the chosen theme will use.
    private void PaintSwatches()
    {
        var light = App.IsLight(ChosenTheme);
        foreach (var button in AccentPanel.Children.OfType<RadioButton>())
        {
            var (dark, lightShade) = AppSettings.Accents[(string)button.Tag];
            ((Ellipse)((StackPanel)button.Content).Children[0]).Fill = (Brush)new BrushConverter().ConvertFromString(light ? lightShade : dark)!;
        }
    }

    /// <summary>
    /// Selects a value of a list written in XAML, its Tags in rising order. One that is not offered here, as from an
    /// Android backup, is added, so saving does not silently change it.
    /// </summary>
    internal static void Choose(ComboBox box, int current, Func<int, string> label)
    {
        var items = box.Items.Cast<ComboBoxItem>().Select(i => int.Parse((string)i.Tag)).ToList();
        if (!items.Contains(current))
            box.Items.Insert(items.Count(v => v < current), new ComboBoxItem { Tag = current.ToString(), Content = label(current) });
        box.SelectedValue = current.ToString();
    }

    private static void Choose(ComboBox box, IEnumerable<int> values, int current, Func<int, string> label)
    {
        box.ItemsSource = values.Append(current).Distinct().Order().Select(v => new Choice<int>(label(v), v)).ToList();
        box.SelectedValue = current;
    }

    // The text of an item is what a screen reader says; DisplayMemberPath only changes what is drawn.
    internal sealed record Choice<T>(string Key, T Value)
    {
        public override string ToString() => Key;
    }

    private static void Fill(ComboBox box, string automatic, IEnumerable<Choice<string>> choices, string current)
    {
        var items = choices.Prepend(new Choice<string>(automatic, "")).ToList();
        // A device that is unplugged today stays selectable, so saving does not silently forget it.
        if (items.All(i => i.Value != current)) items.Add(new Choice<string>(L.F("{0} (not found)", current), current));
        box.ItemsSource = items;
        box.SelectedValue = current;
    }

    private void OnSave(object sender, RoutedEventArgs e)
    {
        _settings.Hwdec = HwdecBox.SelectedValue as string ?? "auto-safe";
        _settings.Adapter = AdapterBox.SelectedValue as string ?? "";
        _settings.AudioDevice = AudioBox.SelectedValue as string ?? "";
        _player.BufferSeconds = int.Parse(BufferBox.SelectedValue as string ?? "0");
        _settings.AudioLanguage = AppSettings.LanguageList(AudioLanguageBox.Text);
        _settings.SubtitleLanguage = AppSettings.LanguageList(SubtitleLanguageBox.Text);
        _settings.SubtitlesOff = SubtitlesOffBox.IsChecked == true;
        _settings.Language = LanguageBox.SelectedValue as string ?? "System";
        _settings.Theme = ChosenTheme;
        _settings.Accent = ChosenAccent;
        _settings.ShowLogos = LogosBox.IsChecked == true;
        AutoStart.Enabled = StartupBox.IsChecked == true;
        _settings.PlayLastOnStart = PlayLastBox.IsChecked == true;
        _settings.StartFullscreen = FullscreenBox.IsChecked == true;
        _settings.AlwaysOnTop = TopmostBox.IsChecked == true;
        _settings.CheckForUpdates = UpdatesBox.IsChecked == true;
        _settings.AutoReconnect = ReconnectBox.IsChecked == true;
        _settings.SwitchVersions = SwitchBox.IsChecked == true;
        _settings.VerifyCertificates = CertificatesBox.IsChecked == true;
        _settings.SortByName = SortBox.IsChecked == true;
        _settings.SubtitlePercent = SizeBox.SelectedValue is int size ? size : 100;
        _settings.GuideOffsetHours = OffsetBox.SelectedValue is int offset ? offset : 0;
        DialogResult = true;
    }

    /// <summary>True after a restore: the settings in memory are newer than what this window shows.</summary>
    public bool Restored { get; private set; }

    private async void OnExport(object sender, RoutedEventArgs e)
    {
        var dialog = new SaveFileDialog { FileName = "quacktv-backup.json", Filter = "JSON|*.json" };
        if (_library is null || dialog.ShowDialog(this) != true) return;
        try
        {
            await File.WriteAllTextAsync(dialog.FileName, await _library.ExportBackupAsync(_settings, AddressesBox.IsChecked == true));
            Result.Text = L.T("Backup saved.");
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException)
        {
            Result.Text = ex.Message;
        }
    }

    private async void OnRestore(object sender, RoutedEventArgs e)
    {
        if (_library is null) return;
        IsEnabled = false;
        _restoring = true;
        try
        {
            if (!await RestoreAsync(this, _library, _settings)) return;
            _restoring = false; // or the close below would be refused
            Restored = true;
            DialogResult = true;
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException or InvalidDataException)
        {
            Result.Text = ex.Message;
        }
        finally
        {
            _restoring = false;
            IsEnabled = true;
        }
    }

    private bool _restoring;

    // IsEnabled does not cover the title bar: closing now would lose the restored settings.
    protected override void OnClosing(CancelEventArgs e)
    {
        e.Cancel = _restoring;
        base.OnClosing(e);
    }

    /// <summary>Asks for a backup, restores it and says what came back.</summary>
    /// <returns>False if no file was chosen.</returns>
    public static async Task<bool> RestoreAsync(Window owner, LibraryViewModel library, AppSettings settings)
    {
        var dialog = new OpenFileDialog { Filter = $"JSON|*.json|{L.T("All files")}|*.*" };
        if (dialog.ShowDialog(owner) != true) return false;
        if (new FileInfo(dialog.FileName).Length > 8 * 1024 * 1024) throw new InvalidDataException(L.T("This is not a QuackTV backup."));
        var summary = await library.ImportBackupAsync(await File.ReadAllTextAsync(dialog.FileName), settings);
        MessageBox.Show(owner, summary, "QuackTV");
        return true;
    }

    private void OnOpenData(object sender, RoutedEventArgs e) => OpenFolder(_paths.Data);
    private void OnOpenLogs(object sender, RoutedEventArgs e) => OpenFolder(_paths.LogFolder);

    private void OpenFolder(string folder)
    {
        Directory.CreateDirectory(folder);
        Process.Start(new ProcessStartInfo(folder) { UseShellExecute = true });
    }

    private void OnCopyDiagnostics(object sender, RoutedEventArgs e)
    {
        var text = string.Join(Environment.NewLine,
            $"QuackTV {App.Version}",
            $"Windows {Environment.OSVersion.Version}, .NET {Environment.Version}",
            $"graphics: {string.Join("; ", GraphicsCards())}",
            _player.Diagnostics(),
            $"hardware decoding: {_settings.Hwdec}, theme {_settings.Theme}, buffer {_settings.BufferSeconds}");
        try
        {
            Clipboard.SetText(Redactor.Redact(text));
            Result.Text = L.T("Copied.");
        }
        catch (COMException)
        {
            Result.Text = L.T("The clipboard is in use by another program. Try again.");
        }
    }

    private void OnClearLogos(object sender, RoutedEventArgs e) => Result.Text = L.F("Cached logos removed: {0}", _paths.ClearLogos());

    private async void OnClearHistory(object sender, RoutedEventArgs e)
    {
        if (_library is null || MessageBox.Show(this, L.T("Forget the channels you watched and the places where you stopped in films?"), L.T("Clear watch history"),
                MessageBoxButton.YesNo, MessageBoxImage.Question, MessageBoxResult.No) != MessageBoxResult.Yes) return;
        await _library.ForgetHistoryAsync();
        Result.Text = L.T("Watch history cleared.");
    }

    private static IReadOnlyList<string> GraphicsCards()
    {
        var names = new List<string>();
        var device = new DisplayDevice { Size = Marshal.SizeOf<DisplayDevice>() };
        for (var i = 0u; EnumDisplayDevices(null, i, ref device, 0); i++)
            if (!names.Contains(device.Description)) names.Add(device.Description);
        return names;
    }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct DisplayDevice
    {
        public int Size;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 32)] public string Name;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 128)] public string Description;
        public int Flags;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 128)] public string Id;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 128)] public string Key;
    }

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    private static extern bool EnumDisplayDevices(string? device, uint index, ref DisplayDevice info, uint flags);
}
