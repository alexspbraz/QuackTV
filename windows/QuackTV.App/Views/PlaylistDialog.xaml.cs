using QuackTV.Core.Epg;
using QuackTV.Core.Localization;
using QuackTV.Core.Playback;
using System.IO;
using System.Windows;
using Microsoft.Win32;
using QuackTV.Core.Playlists;
using QuackTV.Core.Storage;

namespace QuackTV.App.Views;

public partial class PlaylistDialog : Window
{
    /// <param name="refused">Why the provider turned down <paramref name="existing"/>, which is then what was typed, not a stored playlist.</param>
    public PlaylistDialog(Playlist? existing, DrmSettings? drm = null, string? refused = null)
    {
        InitializeComponent();
        TextScale.Apply(this);
        SystemBox.SelectedValue = drm?.System ?? "";
        LicenseBox.Text = drm?.License ?? "";
        HeadersBox.Text = drm?.Headers.ReplaceLineEndings() ?? "";
        DrmSection.IsExpanded = drm is not null;
        MaxHeight = SystemParameters.WorkArea.Height;
        MoreOptions.IsExpanded = existing is not null && refused is null || drm is not null;
        Title = existing is null || refused is not null ? L.T("Add playlist") : L.T("Edit playlist");
        NameBox.Text = existing?.Name ?? "";
        PhoneButton.Visibility = existing is null || refused is not null ? Visibility.Visible : Visibility.Collapsed;
        if (XtreamAccount.Parse(existing?.Source ?? "") is { } account)
        {
            XtreamChoice.IsChecked = true;
            (ServerBox.Text, UserBox.Text, PasswordBox.Password) = (account.Server, account.User, account.Password);
        }
        else SourceBox.Text = existing?.Source ?? "";
        SettingsWindow.Choose(RefreshBox, existing?.RefreshHours ?? 24, h => L.F("Every {0} hours", h));
        EpgBox.Text = existing?.EpgOverride ?? "";
        SettingsWindow.Choose(EpgHoursBox, existing?.EpgHours ?? 12, h => L.F("Every {0} hours", h));
        Loaded += (_, _) => (XtreamChoice.IsChecked == true && refused is not null ? ServerBox : existing is null || refused is not null ? SourceBox : NameBox).Focus();
        // Chosen by the user, so move on to the first field that appeared.
        XtreamChoice.Click += (_, _) => Dispatcher.BeginInvoke(() => ServerBox.Focus());
        // Last: filling the form must not clear it. After that, any correction does.
        Error.Text = refused ?? "";
        foreach (var box in new[] { SourceBox, ServerBox, UserBox, EpgBox, LicenseBox, HeadersBox })
            box.TextChanged += (_, _) => Error.Text = "";
        PasswordBox.PasswordChanged += (_, _) => Error.Text = "";
        M3uChoice.Checked += (_, _) => Error.Text = "";
        XtreamChoice.Checked += (_, _) => Error.Text = "";
    }

    public string PlaylistName { get; private set; } = "";
    public string Source { get; private set; } = "";
    public int RefreshHours { get; private set; }
    public string EpgAddress { get; private set; } = "";
    public int EpgHours { get; private set; }
    public DrmSettings? Drm { get; private set; }

    // The window is as tall as its content: grow both ways, so the buttons stay on the screen.
    private void OnGrown(object sender, SizeChangedEventArgs e)
    {
        if (IsLoaded) Top = Math.Max(SystemParameters.VirtualScreenTop, Top - (e.NewSize.Height - e.PreviousSize.Height) / 2);
    }

    // An error about a field inside a closed section would point at nothing.
    private void FailInOptions(string message)
    {
        MoreOptions.IsExpanded = true;
        Error.Text = message;
    }

    private void OnKind(object sender, RoutedEventArgs e)
    {
        if (XtreamPanel is null) return; // while the window is still being built
        var xtream = XtreamChoice.IsChecked == true;
        XtreamPanel.Visibility = xtream ? Visibility.Visible : Visibility.Collapsed;
        M3uPanel.Visibility = xtream ? Visibility.Collapsed : Visibility.Visible;
    }

    private void OnPhone(object sender, RoutedEventArgs e)
    {
        var dialog = new PhoneDialog { Owner = this };
        if (dialog.ShowDialog() != true || dialog.Result is not { } got) return;
        if (got.Link.Length == 0) XtreamChoice.IsChecked = true;
        else M3uChoice.IsChecked = true;
        (SourceBox.Text, ServerBox.Text, UserBox.Text, PasswordBox.Password, NameBox.Text) = (got.Link, got.Server, got.User, got.Password, got.Name);
        OnSave(sender, e);
    }

    private void OnBrowse(object sender, RoutedEventArgs e)
    {
        var dialog = new OpenFileDialog { Filter = $"{L.T("Playlists")}|*.m3u;*.m3u8|{L.T("All files")}|*.*" };
        if (dialog.ShowDialog(this) == true) SourceBox.Text = dialog.FileName;
    }

    private void OnBrowseGuide(object sender, RoutedEventArgs e)
    {
        var dialog = new OpenFileDialog { Filter = $"{L.T("XMLTV guides")}|*.xml;*.gz;*.xz|{L.T("All files")}|*.*" };
        if (dialog.ShowDialog(this) == true) // added on a line of its own
            EpgBox.Text = EpgBox.Text.Trim().Length == 0 ? dialog.FileName : EpgBox.Text.TrimEnd() + Environment.NewLine + dialog.FileName;
    }

    private void OnSave(object sender, RoutedEventArgs e)
    {
        if (XtreamChoice.IsChecked == true)
        {
            if (XtreamAccount.From(ServerBox.Text, UserBox.Text.Trim(), PasswordBox.Password) is not { } account)
            {
                Error.Text = L.T("Enter the server, username and password.");
                return;
            }
            Source = account.Source;
        }
        else
        {
            Source = SourceBox.Text.Trim().Trim('"');
            var valid = PlaylistService.IsRemote(Source)
                ? Uri.TryCreate(Source, UriKind.Absolute, out _)
                : Path.IsPathFullyQualified(Source) && File.Exists(Source);
            if (!valid)
            {
                Error.Text = L.T("Enter an http or https address, or choose an existing file.");
                return;
            }
        }
        Drm = null;
        if (SystemBox.SelectedValue is string { Length: > 0 } system)
        {
            var drm = new DrmSettings(system, LicenseBox.Text.Trim(), HeadersBox.Text.Trim().ReplaceLineEndings("\n"));
            if (drm.Problem() is { } problem)
            {
                DrmSection.IsExpanded = true;
                FailInOptions(problem);
                return;
            }
            Drm = drm;
        }
        EpgAddress = EpgBox.Text.Trim().Trim('"').ReplaceLineEndings("\n");
        var guides = GuideList.Split(EpgAddress, int.MaxValue);
        if (guides.Count > GuideList.Max)
        {
            FailInOptions(L.F("Use at most {0} guide addresses.", GuideList.Max));
            return;
        }
        if (!guides.All(g => PlaylistService.IsRemote(g)
                ? Uri.TryCreate(g, UriKind.Absolute, out _)
                : Path.IsPathFullyQualified(g) && File.Exists(g)))
        {
            FailInOptions(L.T("Each guide must be an http or https address, or an existing file."));
            return;
        }
        EpgHours = int.Parse((string?)EpgHoursBox.SelectedValue ?? "12");
        PlaylistName = NameBox.Text.Trim();
        if (PlaylistName.Length == 0)
            PlaylistName = PlaylistService.IsRemote(Source) ? new Uri(Source).Host : Path.GetFileNameWithoutExtension(Source);
        RefreshHours = int.Parse((string?)RefreshBox.SelectedValue ?? "0");
        DialogResult = true;
    }
}
