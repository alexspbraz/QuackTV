using System.Net;
using System.Net.Sockets;
using System.Text;
using QuackTV.Core.Playback;
using QuackTV.Core.Playlists;
using QuackTV.Core.Settings;
using QuackTV.Core.ViewModels;

namespace QuackTV.Tests;

/// <summary>A film whose connection breaks goes on where it was. The real engine, against a server that closes early.</summary>
[Collection("Memory and timing")]
public class BrokenFilmTests
{
    private const int Length = 600, Rate = 16000; // seconds, and bytes for each

    [Fact]
    public async Task A_film_cut_off_early_is_tried_again_from_there()
    {
        // The whole film is announced and 304 s arrive; the next two attempts are refused, then all is well.
        using var film = new Film(304);
        var (player, saved) = Player(resumeAt: 300);
        using (player)
        {
            player.Play(film.Channel);
            await Until(() => player.Status.StartsWith("Reconnecting", StringComparison.Ordinal));
            (film.Seconds, film.Requests) = (-1, 0);
            await Until(() => film.Requests >= 2);
            film.Seconds = Length;
            await Until(() => player.CanSeek);

            Assert.InRange(player.Position, 301, 320);
            Assert.StartsWith("Resumed at 5:0", player.Status);
            lock (saved) Assert.All(saved, s => Assert.InRange(s.Position, 301, 320));
            lock (saved) Assert.NotEmpty(saved);
        }
    }

    [Fact]
    public async Task A_first_open_that_fails_keeps_the_saved_place()
    {
        using var film = new Film(-1);
        var (player, saved) = Player(resumeAt: 302);
        using (player)
        {
            player.Play(film.Channel);
            await Until(() => player.Status.StartsWith("Reconnecting", StringComparison.Ordinal));
            film.Seconds = Length;
            await Until(() => player.CanSeek);

            Assert.InRange(player.Position, 301, 320);
            lock (saved) Assert.All(saved, s => Assert.True(s.Position > 300));
        }
    }

    [Fact]
    public async Task A_server_that_closes_twice_at_once_does_not_cost_the_place()
    {
        using var film = new Film(302); // hardly more than what is asked for
        var (player, saved) = Player(resumeAt: 301);
        using (player)
        {
            player.Play(film.Channel);
            for (var attempt = 1; attempt <= 2; attempt++) await Until(() => player.Status.Contains($"attempt {attempt} "));
            film.Seconds = Length;
            await Until(() => player.CanSeek && player.Position > 303);

            lock (saved) Assert.All(saved, s => Assert.InRange(s.Position, 300, 320));
        }
    }

    [Fact]
    public async Task A_film_with_a_wrong_length_is_tried_twice_more_and_then_has_ended()
    {
        // The header says 600 s; the server never has more than 304 s to give.
        using var film = new Film(304);
        var (player, saved) = Player(resumeAt: 300);
        using (player)
        {
            player.Play(film.Channel);
            await Until(() => player.Status == "Stream ended");
            var requests = film.Requests;
            lock (saved) Assert.Equal([false, false, true], saved.Select(s => s.Position == s.Duration)); // cut off, then finished

            await Task.Delay(2500);
            Assert.Equal(("Stream ended", requests), (player.Status, film.Requests));
            Assert.False(player.HasNotice); // it finished: nothing to try again
        }
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)] // the window looks for another version first, and finds none
    public async Task A_channel_given_up_on_says_so_and_can_be_tried_again(bool otherVersions)
    {
        using var server = new Film(-1);
        var (player, _) = Player(resumeAt: 0);
        using (player)
        {
            var failed = 0;
            if (otherVersions) player.LiveChannelFailed = _ => failed++;
            player.Play(server.Channel with { Kind = ChannelKind.Live });
            await Until(() => player.HasNotice || failed > 0);
            if (otherVersions)
            {
                Assert.False(player.HasNotice);
                Assert.True(player.Unreachable);
                player.Announce("Refreshing the playlist…");
                player.ShowFailure();
            }

            Assert.Equal(("Can't reach this stream.", "Can't reach this stream.", true), (player.Status, player.NoticeTitle, player.CanRetry));
            Assert.Contains("provider may be down", player.NoticeText);

            player.PlayPause.Execute(null);
            Assert.Equal((false, true), (player.HasNotice, player.ShowPause));
            player.ShowFailure(); // too late: it is being tried again
            Assert.False(player.HasNotice);
        }
    }

    private static (PlayerViewModel Player, List<(double Position, double Duration)> Saved) Player(double resumeAt)
    {
        var saved = new List<(double, double)>();
        TestPlatform.Turns = new object();
        try
        {
            return (new PlayerViewModel(() => 0, new AppSettings(), () => { }, () => { })
            {
                // Without the network library's own retries, which only make the end come later.
                EngineOverrides = new Dictionary<string, string> { ["vo"] = "null", ["ao"] = "null", ["stream-lavf-o"] = "" },
                ResumeAt = _ => resumeAt,
                SaveResume = (_, position, duration) => { lock (saved) saved.Add((position, duration)); },
            }, saved);
        }
        finally { TestPlatform.Turns = null; }
    }

    private static async Task Until(Func<bool> condition)
    {
        for (var i = 0; i < 400 && !condition(); i++) await Task.Delay(50);
        Assert.True(condition());
    }

    /// <summary>Serves a silent sound file with ranges.</summary>
    private sealed class Film : IDisposable
    {
        private readonly TcpListener _listener = new(IPAddress.Loopback, 0);
        private readonly byte[] _file;
        private int _requests;

        /// <summary>How much of the film the server has, or -1 to hang up on everyone.</summary>
        public volatile int Seconds;
        public int Requests { get => _requests; set => _requests = value; }
        public ChannelEntry Channel { get; }

        public Film(int seconds)
        {
            Seconds = seconds;
            var path = Path.GetTempFileName();
            TestAudio.WriteSilence(path, Length);
            _file = File.ReadAllBytes(path);
            File.Delete(path);
            _listener.Start();
            Channel = new ChannelEntry("Film", $"http://127.0.0.1:{((IPEndPoint)_listener.LocalEndpoint).Port}/film.wav") { Kind = ChannelKind.Vod };
            _ = Task.Run(Serve);
        }

        private async Task Serve()
        {
            while (true)
            {
                try
                {
                    using var client = await _listener.AcceptTcpClientAsync();
                    var stream = client.GetStream();
                    var buffer = new byte[4096];
                    var request = Encoding.ASCII.GetString(buffer, 0, await stream.ReadAsync(buffer));
                    Interlocked.Increment(ref _requests);
                    var seconds = Seconds;
                    if (seconds < 0) continue;
                    var range = request.Split("Range: bytes=").ElementAtOrDefault(1);
                    var from = range is null ? 0 : int.Parse(range.Split('-')[0]);
                    var status = range is null ? "200 OK" : $"206 Partial Content\r\nContent-Range: bytes {from}-{_file.Length - 1}/{_file.Length}";
                    await stream.WriteAsync(Encoding.ASCII.GetBytes(
                        $"HTTP/1.1 {status}\r\nAccept-Ranges: bytes\r\nContent-Type: audio/wav\r\nContent-Length: {_file.Length - from}\r\nConnection: close\r\n\r\n"));
                    var end = Math.Min(_file.Length, seconds * Rate);
                    if (end > from) await stream.WriteAsync(_file.AsMemory(from, end - from));
                }
                catch (IOException) { } // the engine went elsewhere in the file
                catch (Exception ex) when (ex is SocketException or ObjectDisposedException or InvalidOperationException) { return; }
            }
        }

        public void Dispose() => _listener.Stop();
    }
}
