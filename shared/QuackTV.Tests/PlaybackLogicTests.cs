using QuackTV.Core.Playback;
using QuackTV.Core.Settings;

namespace QuackTV.Tests;

public class PlaybackLogicTests
{
    private static readonly DateTimeOffset Start = new(2026, 11, 28, 12, 0, 0, TimeSpan.Zero);

    [Theory]
    [InlineData("http://h/live/1.ts", false, true)]
    [InlineData("https://h/index.m3u8?t=1", false, true)]
    [InlineData("udp://@239.0.0.1:1234", false, true)]
    [InlineData("rtsp://h/cam", true, true)]
    [InlineData("http://h/films/a.mp4", false, false)] // a film that reached its end
    [InlineData("http://h/films/a.mkv?token=1", false, false)]
    [InlineData("http://h/films/a.mp4", true, true)]   // a film that broke off
    [InlineData(@"C:\videos\a.ts", true, false)]
    [InlineData("file:///C:/videos/a.ts", true, false)]
    public void Reconnects_streams_but_not_finished_recordings_or_local_files(string url, bool failed, bool expected) =>
        Assert.Equal(expected, ReconnectPolicy.Applies(url, failed));

    [Theory]
    [InlineData("http://h/live/1.flv", Core.Playlists.ChannelKind.Live, true)] // the playlist says so, whatever the address
    [InlineData("http://h/live/1.flv", Core.Playlists.ChannelKind.Radio, false)]
    [InlineData("http://h/1.ts", Core.Playlists.ChannelKind.Vod, false)]
    [InlineData(@"C:\videos\a.flv", Core.Playlists.ChannelKind.Live, false)]
    public void The_playlists_word_counts_before_the_address(string url, Core.Playlists.ChannelKind kind, bool expected) =>
        Assert.Equal(expected, ReconnectPolicy.Applies(url, failed: false, kind));

    [Fact]
    public void Backs_off_and_gives_up()
    {
        var policy = new ReconnectPolicy();
        policy.Playing(Start);
        var delays = Enumerable.Range(0, 6).Select(_ => policy.Next(Start)?.TotalSeconds).ToArray();
        Assert.Equal([1, 2, 4, 8, 8, null], delays);
    }

    [Fact]
    public void A_stream_that_keeps_dying_after_a_minute_is_given_up()
    {
        var policy = new ReconnectPolicy();
        var now = Start;
        var attempts = 0;
        for (; attempts < 20; attempts++)
        {
            policy.Playing(now);
            now = now.AddSeconds(60);
            if (policy.Next(now) is null) break;
        }
        Assert.Equal(5, attempts);
    }

    [Fact]
    public void A_stream_that_never_opened_is_tried_once_more_and_then_given_up()
    {
        var policy = new ReconnectPolicy();
        Assert.Equal(1, policy.Next(Start)!.Value.TotalSeconds);
        Assert.Null(policy.Next(Start.AddMinutes(1)));

        policy.Playing(Start);
        policy.Reset(); // another channel: what played before does not count for it
        Assert.NotNull(policy.Next(Start));
        Assert.Null(policy.Next(Start));
    }

    [Fact]
    public void Only_a_stream_that_stayed_up_earns_a_fresh_set_of_attempts()
    {
        var policy = new ReconnectPolicy();
        policy.Playing(Start);
        policy.Next(Start);
        policy.Next(Start);

        policy.Playing(Start);
        Assert.Equal(4, policy.Next(Start.AddSeconds(5))!.Value.TotalSeconds); // dropped again at once

        policy.Playing(Start);
        Assert.Equal(1, policy.Next(Start.AddMinutes(5))!.Value.TotalSeconds);
        Assert.Equal(1, policy.Attempt);
    }

    [Fact]
    public void A_given_up_channel_is_tried_later_for_ten_minutes()
    {
        var policy = new ReconnectPolicy();
        Assert.Equal(Enumerable.Repeat<double?>(30, 20).Append(null), Enumerable.Range(0, 21).Select(_ => policy.Later()?.TotalSeconds));
        policy.Reset();
        Assert.NotNull(policy.Later());
        for (var i = 0; i < 30; i++) policy.Later();

        // A moment of picture does not start the count again, or a stream that keeps dropping is retried all night.
        policy.Playing(Start);
        policy.Next(Start.AddSeconds(5));
        Assert.Null(policy.Later());
        // Two stable minutes do.
        policy.Playing(Start.AddSeconds(10));
        policy.Next(Start.AddSeconds(130));
        Assert.NotNull(policy.Later());
    }

    [Fact]
    public void A_playlist_is_refreshed_twice_for_a_choice_and_not_over_and_over()
    {
        var budget = new RefreshBudget();
        bool At(long playlist, int choice, int minutes) => budget.Allow(playlist, choice, Start.AddMinutes(minutes));

        Assert.True(At(1, 1, 0));
        Assert.False(At(1, 1, 4));
        Assert.True(At(1, 1, 5));
        Assert.False(At(1, 1, 30));
        Assert.False(At(1, 2, 19)); // another channel: a quarter of an hour after the latest download
        Assert.True(At(1, 2, 20));
        Assert.True(At(2, 2, 20)); // each playlist has its own
        Assert.True(At(1, 2, 25));
        Assert.False(At(1, 2, 84));
        Assert.True(At(1, 2, 85)); // the same channel, an hour later: a new pair
    }

    [Fact]
    public void Reads_the_track_list()
    {
        const string json = """
            [{"id":1,"type":"video","selected":true},
             {"id":1,"type":"audio","lang":"por","title":"Original","selected":true},
             {"id":2,"type":"audio","lang":"eng"},
             {"id":1,"type":"sub","codec":"dvb_subtitle"}]
            """;

        var tracks = MediaTrack.Parse(json);

        Assert.Equal([("audio", 1, "Original (por)", true), ("audio", 2, "eng", false), ("sub", 1, "Track 1", false)],
            tracks.Select(t => (t.Type, t.Id, t.Label, t.Selected)));
        Assert.Empty(MediaTrack.Parse(null));
        Assert.Empty(MediaTrack.Parse("not json"));
    }

    [Fact]
    public void Settings_round_trip_and_survive_a_damaged_file()
    {
        var dir = Directory.CreateTempSubdirectory("quacktv-set-").FullName;
        try
        {
            var path = Path.Combine(dir, "settings.json");
            Assert.Equal(100, AppSettings.Load(path).Volume);
            new AppSettings { Volume = 35, Muted = true, WindowWidth = 900, BufferSeconds = 5 }.Save(path);

            var loaded = AppSettings.Load(path);
            Assert.Equal((35d, true, 900d, 5), (loaded.Volume, loaded.Muted, loaded.WindowWidth, loaded.BufferSeconds));

            File.WriteAllText(path, "{ broken");
            Assert.Equal(100, AppSettings.Load(path).Volume);
        }
        finally { Directory.Delete(dir, true); }
    }
}
