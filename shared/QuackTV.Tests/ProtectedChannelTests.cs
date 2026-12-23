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
        public void Seek(double seconds) { }
        public void Stop() { }
        public event Action<ProtectedState>? State { add { } remove { } }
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
        Assert.Contains("can't play", player.Status);
        Assert.False(player.ShowPause);

        player.Stop.Execute(null);
        Assert.False(player.HasNotice);
    }
}
