using System.Windows;
using System.Windows.Controls;
using QuackTV.App.Views;
using QuackTV.Core.Storage;

namespace QuackTV.Tests;

/// <summary>XAML mistakes (a missing resource, a bad property) only show up when a view is built.</summary>
public class ViewLoadTests
{
    private static QuackTV.Core.ViewModels.TimelineViewModel Timeline()
    {
        var path = Path.Combine(Path.GetTempPath(), $"quacktv-view-{Guid.NewGuid():N}.db");
        return new(new Library(path), 1, [], _ => { });
    }

    private static QuackTV.Core.AppPaths Paths()
    {
        var dir = Path.Combine(Path.GetTempPath(), "quacktv-view");
        return new(dir, new QuackTV.Core.Net.LogoCache(new System.Net.Http.HttpClient(), Path.Combine(dir, "logos")));
    }

    private static QuackTV.Core.ViewModels.LibraryViewModel Model()
    {
        var path = Path.Combine(Path.GetTempPath(), $"quacktv-view-{Guid.NewGuid():N}.db");
        var library = new Library(path);
        var http = new System.Net.Http.HttpClient();
        return new(library, new QuackTV.Core.Playlists.PlaylistService(library, http, Path.GetTempPath()),
            new QuackTV.Core.Epg.EpgService(library, http, Path.GetTempPath()), _ => { });
    }

    private static void Settle(UIElement element)
    {
        element.Measure(new Size(900, 600));
        System.Windows.Threading.Dispatcher.CurrentDispatcher.Invoke(() => { }, System.Windows.Threading.DispatcherPriority.ContextIdle);
    }

    [Fact]
    public void Every_view_builds_with_the_application_resources()
    {
        Exception? failure = null;
        var thread = new Thread(() =>
        {
            try
            {
                var app = new QuackTV.App.App();
                app.InitializeComponent();
                var guide = new[] { new GuideChannel("a.pt", "Alpha"), new GuideChannel("b.pt", "Beta") };
                var windows = new Window[]
                {
                    new PlaylistDialog(null),
                    new PlaylistDialog(new Playlist(1, "A", @"C:\a.m3u", 6, null, null)),
                    new EpgMapDialog("A", guide),
                    new OverlayWindow(),
                    new NamePrompt("t", "q", "v", ["a"]),
                    new CategoryDialog(Model()),
                    new SettingsWindow(new QuackTV.Core.Settings.AppSettings(), Paths(),
                        new QuackTV.Core.ViewModels.PlayerViewModel(() => 0, new QuackTV.Core.Settings.AppSettings(), () => { }, () => { }), null),
                    new TimelineWindow(Timeline(), null),
                    new ReminderDialog("A starts now on B", () => { }),
                    new RemindersWindow(Model().Reminders),
                    new PlaylistDialog(new Playlist(2, "B", "https://host/b.m3u", 0, null, null),
                        new QuackTV.Core.Playback.DrmSettings("widevine", "https://host/license", "A: b")),
                };
                foreach (var element in windows.Select(w => (FrameworkElement)w.Content)
                             .Concat([(FrameworkElement)new PhoneDialog().Content, new LibraryPanel(), new GuidePanel(), new ControlBar()]))
                {
                    element.Measure(new Size(900, 600));
                    element.Arrange(new Rect(0, 0, 900, 600));
                }
                var player = new QuackTV.Core.ViewModels.PlayerViewModel(() => 0, new QuackTV.Core.Settings.AppSettings(), () => { }, () => { });
                var menu = ControlBar.BuildOptions(player);
                Assert.Equal(["Last channel", "Audio track", "Subtitles", "Picture", "Speed", "Network buffer", "Sleep timer", "Stream information"],
                    menu.Items.OfType<MenuItem>().Select(i => (string)i.Header));
                Assert.Equal("widevine", ((ComboBox)windows[^1].FindName("SystemBox")).SelectedValue);
                Assert.Equal("https://host/license", ((TextBox)windows[^1].FindName("LicenseBox")).Text);
                Assert.Equal("24", ((ComboBox)windows[0].FindName("RefreshBox")).SelectedValue);
                Assert.Equal("6", ((ComboBox)windows[1].FindName("RefreshBox")).SelectedValue);
                // A form the provider refused comes back filled in, and is still a new playlist.
                var again = new PlaylistDialog(new Playlist(0, "", "https://host/c.m3u", 12, null, null, "https://host/g.xml"), null, "refused");
                Assert.Equal(("Add playlist", "refused", "https://host/c.m3u", "https://host/g.xml", "12"), (again.Title, ((TextBlock)again.FindName("Error")).Text,
                    ((TextBox)again.FindName("SourceBox")).Text, ((TextBox)again.FindName("EpgBox")).Text, ((ComboBox)again.FindName("RefreshBox")).SelectedValue));
                Assert.Equal(Visibility.Visible, ((Button)again.FindName("PhoneButton")).Visibility);
                // Values only an Android backup brings are shown, and so kept when saving.
                var android = new PlaylistDialog(new Playlist(3, "C", "https://host/d.m3u", 72, null, null, EpgHours: 48));
                Assert.Equal(("72", "Every 72 hours", "48"), (((ComboBox)android.FindName("RefreshBox")).SelectedValue,
                    ((ComboBoxItem)((ComboBox)android.FindName("RefreshBox")).SelectedItem).Content, ((ComboBox)android.FindName("EpgHoursBox")).SelectedValue));
                var buffer = (ComboBox)new SettingsWindow(new QuackTV.Core.Settings.AppSettings { BufferSeconds = 20 }, Paths(), player, null).FindName("BufferBox");
                Assert.Equal(("20", 4), (buffer.SelectedValue, buffer.SelectedIndex));
                Assert.NotNull(app.TryFindResource("AccentButtonStyle")); // looked up by name, so a miss would go unnoticed
                // Templates are only checked (trigger targets, resources) once something is built from them.
                var panel = new LibraryPanel();
                foreach (var list in new[] { "FilterList", "ChannelList", "PosterList" })
                    Assert.NotNull(((ListBox)panel.FindName(list)).ItemTemplate.LoadContent());
                Assert.NotNull(((ListBox)windows[7].FindName("Results")).ItemTemplate.LoadContent());
                Assert.NotNull(((ListBox)new GuidePanel().FindName("Programmes")).ItemTemplate.LoadContent());
                Assert.Equal(11, new ResourceDictionary { Source = new Uri("pack://application:,,,/QuackTV;component/Themes/HighContrast.xaml") }.Count);
                // A playlist that never loaded says so, with a way to fix it.
                var failed = Model();
                failed.SaveAsync(null, "Gone", Path.Combine(Path.GetTempPath(), "quacktv-none.m3u"), 0).GetAwaiter().GetResult();
                var shown = (StackPanel)panel.FindName("FailedPanel");
                panel.DataContext = failed;
                Settle(panel);
                Assert.Equal(Visibility.Visible, shown.Visibility);
                panel.DataContext = Model();
                Settle(panel);
                Assert.Equal(Visibility.Collapsed, shown.Visibility);
                // The main window, and what it shows in place of a picture that failed.
                var library = new Library(Path.Combine(Path.GetTempPath(), $"quacktv-view-{Guid.NewGuid():N}.db"));
                var http = new System.Net.Http.HttpClient();
                var main = new MainWindow(library, new QuackTV.Core.Playlists.PlaylistService(library, http, Path.GetTempPath()),
                    new QuackTV.Core.Epg.EpgService(library, http, Path.GetTempPath()), new QuackTV.Core.Settings.AppSettings(), Paths(), null);
                var broken = new QuackTV.Core.ViewModels.PlayerViewModel(() => throw new InvalidOperationException("no engine"), new QuackTV.Core.Settings.AppSettings(), () => { }, () => { });
                main.DataContext = broken;
                var notice = (Border)main.FindName("Notice");
                Settle((UIElement)main.Content);
                Assert.Equal(Visibility.Collapsed, notice.Visibility);
                broken.OpenAddress("http://127.0.0.1:1/a");
                Settle((UIElement)main.Content);
                Assert.Equal(Visibility.Visible, notice.Visibility);
                var retry = ((StackPanel)((ScrollViewer)notice.Child).Content).Children.OfType<Button>().Single();
                Assert.Equal((Visibility.Visible, broken.PlayPause), (retry.Visibility, retry.Command));
                // Nothing selected in the guide: a screen reader must not be told about it in WPF's words.
                var spoken = ((StackPanel)((ScrollViewer)((DockPanel)((DockPanel)windows[7].Content).Children[1]).Children[1]).Content).Children[0];
                Settle((UIElement)windows[7].Content);
                Assert.DoesNotContain("UnsetValue", QuackTV.App.Controls.Live.GetText(spoken) + System.Windows.Automation.AutomationProperties.GetName(spoken));
                var search = (TextBox)windows[2].FindName("SearchBox");
                search.Text = "bet";
                Assert.Single(((ListBox)windows[2].FindName("Channels")).Items);
            }
            catch (Exception ex)
            {
                failure = ex;
            }
        });
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
        thread.Join();
        Assert.Null(failure);
    }
}
