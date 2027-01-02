using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Windows.Threading;
using QuackTV.Core.Epg;
using QuackTV.Core.Playlists;
using QuackTV.Core.Settings;
using QuackTV.Core.Storage;
using QuackTV.Core.ViewModels;
using Xunit.Abstractions;

namespace QuackTV.Tests;

// Dead channels end to end: a local server, the real engine without picture or sound, wired as the window wires it.
public sealed class FailoverTests : IDisposable
{
    private readonly string _dir = Directory.CreateTempSubdirectory("quacktv-failover-").FullName;
    private readonly TcpListener _server = new(IPAddress.Loopback, 0);
    private readonly ITestOutputHelper _output;
    private readonly List<string> _requests = [];
    private volatile string _list = "";
    private readonly byte[] _sound;
    private string Root => $"http://127.0.0.1:{((IPEndPoint)_server.LocalEndpoint).Port}";

    public FailoverTests(ITestOutputHelper output)
    {
        _output = output;
        var wav = Path.Combine(_dir, "a.wav");
        TestAudio.WriteSilence(wav, seconds: 300);
        _sound = File.ReadAllBytes(wav);
        _server.Start();
        _ = Serve();
    }

    public void Dispose()
    {
        _server.Stop();
        TestFolder.Delete(_dir);
    }

    // /list.m3u is the playlist, paths under /good/ play, everything else is a dead channel.
    private async Task Serve()
    {
        while (true)
        {
            TcpClient client;
            try { client = await _server.AcceptTcpClientAsync(); }
            catch (Exception ex) when (ex is SocketException or ObjectDisposedException) { return; }
            _ = Task.Run(async () =>
            {
                using (client)
                    try
                    {
                        var stream = client.GetStream();
                        var buffer = new byte[8192];
                        var read = await stream.ReadAsync(buffer);
                        var path = Encoding.ASCII.GetString(buffer, 0, read).Split(' ').ElementAtOrDefault(1) ?? "";
                        lock (_requests) _requests.Add(path);
                        var body = path == "/list.m3u" ? Encoding.UTF8.GetBytes(_list) : path.StartsWith("/good/") ? _sound : null;
                        var head = $"HTTP/1.1 {(body is null ? "404 Not Found" : "200 OK")}\r\nContent-Length: {body?.Length ?? 0}\r\nConnection: close\r\n\r\n";
                        await stream.WriteAsync(Encoding.ASCII.GetBytes(head));
                        if (body is not null) await stream.WriteAsync(body);
                    }
                    catch (IOException) { } // the engine hangs up when it has what it wants
            });
        }
    }

    private string List(params (string Name, string Path)[] channels) =>
        "#EXTM3U\n" + string.Concat(channels.Select(c => $"#EXTINF:-1 group-title=\"G\",{c.Name}\n{Root}{c.Path}\n"));

    [Fact]
    public void A_dead_channel_moves_to_the_version_that_plays()
    {
        _list = List(("TVI", "/dead/tvi"), ("TVI HD", "/dead/hd"), ("TVI SD", "/good/sd"), ("TVI 24", "/good/news"));

        Watch("TVI", expected: "/good/sd", change: null);

        Assert.DoesNotContain("/good/news", _requests);
        Assert.Equal(1, _requests.Count(p => p == "/list.m3u")); // no refresh was needed
    }

    [Fact]
    public void With_every_version_dead_the_list_is_refreshed_and_the_new_address_plays()
    {
        _list = List(("TVI", "/dead/tvi"), ("TVI HD", "/dead/hd"));

        // The provider moves the channel while the app is failing on the old address.
        Watch("TVI", expected: "/good/moved", change: () => _list = List(("TVI", "/good/moved"), ("TVI HD", "/dead/hd")));

        Assert.Equal(2, _requests.Count(p => p == "/list.m3u"));
    }

    [Fact]
    public void A_refused_channel_comes_back_by_itself() => OnUiThread(async () =>
    {
        var refused = true;
        var asked = 0;
        using var web = new HttpListener();
        var probe = new TcpListener(IPAddress.Loopback, 0);
        probe.Start();
        var root = $"http://127.0.0.1:{((IPEndPoint)probe.LocalEndpoint).Port}";
        probe.Stop();
        web.Prefixes.Add(root + "/");
        web.Start();
        _ = Task.Run(async () =>
        {
            while (web.IsListening)
            {
                var context = await web.GetContextAsync();
                Interlocked.Increment(ref asked);
                context.Response.StatusCode = refused ? 403 : 200;
                if (!refused) context.Response.OutputStream.Write(_sound);
                context.Response.Close();
            }
        });
        using var player = new PlayerViewModel(() => 0, new AppSettings(), () => { }, () => { })
        {
            EngineOverrides = new Dictionary<string, string> { ["vo"] = "null", ["ao"] = "null" },
        };
        player.Play(new ChannelEntry("News", root + "/live") { Kind = ChannelKind.Live });
        await Until(() => player.HasNotice);
        refused = false;
        var before = asked;

        await Until(() => asked > before && !player.HasNotice);
    });

    [Fact]
    public void A_settings_change_is_respected_while_a_retry_waits() => OnUiThread(async () =>
    {
        var asked = 0;
        using var web = new HttpListener();
        var probe = new TcpListener(IPAddress.Loopback, 0);
        probe.Start();
        var root = $"http://127.0.0.1:{((IPEndPoint)probe.LocalEndpoint).Port}";
        probe.Stop();
        web.Prefixes.Add(root + "/");
        web.Start();
        _ = Task.Run(async () =>
        {
            while (web.IsListening)
            {
                var context = await web.GetContextAsync();
                Interlocked.Increment(ref asked);
                context.Response.StatusCode = 403;
                context.Response.Close();
            }
        });
        var settings = new AppSettings();
        using var player = new PlayerViewModel(() => 0, settings, () => { }, () => { })
        {
            EngineOverrides = new Dictionary<string, string> { ["vo"] = "null", ["ao"] = "null" },
        };
        player.Play(new ChannelEntry("News", root + "/live") { Kind = ChannelKind.Live });
        await Until(() => player.HasNotice);

        var before = asked;
        var since = DateTime.UtcNow;
        settings.Hwdec = "no"; // restarts the engine: the channel is tried again with it, not forgotten
        player.ApplySettings();
        await Until(() => asked > before);
        Assert.InRange((DateTime.UtcNow - since).TotalSeconds, 0, 15);
        await Until(() => player.HasNotice);

        settings.AutoReconnect = false;
        player.ApplySettings();
        before = asked;
        await Task.Delay(35_000);
        Assert.Equal(before, asked);
    });

    [Fact]
    public void A_channel_still_opening_is_given_up_with_its_playlist() => OnUiThread(async () =>
    {
        var silent = new TcpListener(IPAddress.Loopback, 0); // accepts and never answers
        silent.Start();
        using var player = new PlayerViewModel(() => 0, new AppSettings(), () => { }, () => { })
        {
            EngineOverrides = new Dictionary<string, string> { ["vo"] = "null", ["ao"] = "null" },
        };
        player.Play(new ChannelEntry("News", $"http://127.0.0.1:{((IPEndPoint)silent.LocalEndpoint).Port}/live") { Kind = ChannelKind.Live });
        await Task.Delay(1500);
        Assert.True(player.ShowPause);

        player.StopRetrying();

        Assert.False(player.ShowPause);
        silent.Stop();
    });

    private void Watch(string channel, string expected, Action? change) => OnUiThread(async () =>
    {
        var library = new Library(Path.Combine(_dir, "t.db"));
        var http = PlaylistService.CreateHttpClient();
        LibraryViewModel? model = null;
        using var player = new PlayerViewModel(() => 0, new AppSettings(), () => { }, () => { })
        {
            EngineOverrides = new Dictionary<string, string> { ["vo"] = "null", ["ao"] = "null" },
        };
        model = new LibraryViewModel(library, new PlaylistService(library, http, _dir), new EpgService(library, http, _dir), player.Play);
        player.PropertyChanged += (_, e) =>
        {
            if (e.PropertyName == nameof(PlayerViewModel.Status)) _output.WriteLine($"status: {player.Status}");
        };
        // The same as MainWindow.
        player.LiveChannelFailed = async failed =>
        {
            var session = player.Session;
            if (await model.PlayOtherVersionAsync(failed, () => player.Session == session && !player.Recovered,
                    () => { _output.WriteLine("status: refreshing"); }, player.Unreachable) is var (from, to))
                player.Switched(from, to);
            else if (player.Session == session) player.ShowFailure();
        };

        await model.SaveAsync(null, "tv", $"{Root}/list.m3u", 0);
        await Until(() => model.Channels.Count > 0);
        change?.Invoke();
        model.Play(model.Channels.Single(c => c.Name == channel));

        await Until(() => Requested(expected) && player.PlayingKey is not null);
        await Task.Delay(1500);
        foreach (var request in Requests()) _output.WriteLine($"asked: {request}");
        _output.WriteLine($"final: {player.Title} | {player.Status}");
        model.HistorySaved.Wait(TimeSpan.FromSeconds(10));
    });

    private bool Requested(string path) { lock (_requests) return _requests.Contains(path); }
    private string[] Requests() { lock (_requests) return [.. _requests]; }

    private static async Task Until(Func<bool> condition)
    {
        for (var i = 0; i < 1200 && !condition(); i++) await Task.Delay(50);
        Assert.True(condition());
    }

    private static void OnUiThread(Func<Task> test)
    {
        Exception? failure = null;
        var thread = new Thread(() =>
        {
            var dispatcher = Dispatcher.CurrentDispatcher;
            SynchronizationContext.SetSynchronizationContext(new DispatcherSynchronizationContext(dispatcher));
            dispatcher.BeginInvoke(async () =>
            {
                try { await test(); }
                catch (Exception ex) { failure = ex; }
                finally { dispatcher.InvokeShutdown(); }
            });
            Dispatcher.Run();
        });
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
        thread.Join();
        Assert.Null(failure);
    }
}
