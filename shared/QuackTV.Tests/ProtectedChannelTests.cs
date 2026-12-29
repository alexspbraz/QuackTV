using QuackTV.Core.ViewModels;
using QuackTV.Core.Playback;
using QuackTV.Core.Playlists;
using QuackTV.Core.Settings;

namespace QuackTV.Tests;

[Collection("Memory and timing")]
public class ProtectedChannelTests
{
    private sealed class FakeProtected : IProtectedPlayer
    {
        public int Plays;
        public void Play(DrmSettings drm, string url, double volume, bool muted) => Plays++;
        public void SetPaused(bool paused) { }
        public void SetVolume(double volume, bool muted) { }
        public void Seek(double seconds) => Sought.Add(seconds);
        public void Stop() { }
        public event Action<ProtectedState>? State;
        public readonly List<double> Sought = [];
        public void Say(ProtectedState state) => State?.Invoke(state);
    }

    [Fact]
    public void A_licensed_film_goes_on_where_it_was_left()
    {
        var licensed = new FakeProtected();
        var saved = new List<(double, double)>();
        using var player = new PlayerViewModel(() => 0, new AppSettings(), () => { }, () => { })
        {
            Protected = licensed, ResumeAt = _ => 1200, SaveResume = (_, position, duration) => saved.Add((position, duration)),
        };
        var film = new ChannelEntry("A", "https://h/a.mpd") { Key = "K", IsProtected = true, Kind = ChannelKind.Vod, Drm = new DrmSettings("widevine", "https://h/l") };

        player.Play(film);
        licensed.Say(new ProtectedState("playing")); // before the length is known
        licensed.Say(new ProtectedState("playing", 0, 5400));
        Assert.Equal([1200], licensed.Sought);
        Assert.Equal((1200, "Resumed at 20:00"), (player.Position, player.Status));

        licensed.Say(new ProtectedState("playing", 1300, 5400));
        licensed.Say(new ProtectedState("error", Code: "network"));
        Assert.Equal((1300, 5400), saved[^1]);
        Assert.Equal((player.Status, true), (player.NoticeTitle, player.CanRetry));

        player.Play(film);
        licensed.Say(new ProtectedState("playing", 0, 5400));
        licensed.Say(new ProtectedState("ended"));
        Assert.Equal((5400, 5400), saved[^1]);
    }

    [Fact]
    public void After_a_settings_change_a_licensed_channel_goes_back_to_its_own_player()
    {
        var wav = Path.Combine(Directory.CreateTempSubdirectory().FullName, "a.wav");
        TestAudio.WriteSilence(wav, seconds: 5);
        var settings = new AppSettings();
        var licensed = new FakeProtected();
        using var player = new PlayerViewModel(() => 0, settings, () => { }, () => { })
        {
            Protected = licensed, EngineOverrides = new Dictionary<string, string> { ["vo"] = "null", ["ao"] = "null" },
        };
        player.OpenAddress(wav); // the engine is running
        player.Play(new ChannelEntry("A", "https://h/a.mpd") { Key = "K", IsProtected = true, Drm = new DrmSettings("widevine", "https://h/l") });
        Assert.Equal("K", player.PlayingKey);

        settings.SubtitlePercent = 150;
        player.ApplySettings();

        Assert.Equal((2, true, "K"), (licensed.Plays, player.ShowProtected, player.PlayingKey));
        player.Stop.Execute(null);
        Assert.Null(player.PlayingKey);
    }

    [Fact]
    public void A_protected_channel_explains_itself_and_is_never_loaded()
    {
        // No window and no engine: choosing a protected channel must not need either.
        using var player = new PlayerViewModel(() => throw new InvalidOperationException("engine started"), new AppSettings(), () => { }, () => { });

        player.Play(new ChannelEntry("RTP 1", "http://h/a.mpd") { IsProtected = true });

        Assert.True(player.HasNotice);
        Assert.Equal("RTP 1 is protected (DRM)", player.NoticeTitle);
        Assert.Contains("license from your provider", player.NoticeText);
        Assert.False(player.CanRetry);
        Assert.Contains("can't play", player.Status);
        Assert.False(player.ShowPause);

        player.Stop.Execute(null);
        Assert.False(player.HasNotice);
    }
}
