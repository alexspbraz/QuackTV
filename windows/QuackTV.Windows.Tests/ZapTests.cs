using System.Diagnostics;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Windows.Threading;
using QuackTV.Core.Settings;
using QuackTV.Core.ViewModels;
using QuackTV.Core.Playlists;
using Xunit.Abstractions;

namespace QuackTV.Tests;

// An account may allow one stream at a time: quick channel changes must never hold two.
public sealed class ZapTests(ITestOutputHelper output) : IDisposable
{
    private readonly TcpListener _server = new(IPAddress.Loopback, 0);
    private readonly Stopwatch _clock = Stopwatch.StartNew();
    private readonly List<string> _log = [];
    private readonly List<string> _opened = [];
    private int _open, _peak;

    public void Dispose() => _server.Stop();

    private void Note(string line) { lock (_log) _log.Add($"{_clock.Elapsed.TotalSeconds,7:0.000} {line}"); }

    // An endless sound stream, so a connection stays open until the player closes it.
    private async Task Serve(byte[] sound)
    {
        while (true)
        {
            TcpClient client;
            try { client = await _server.AcceptTcpClientAsync(); }
            catch (Exception ex) when (ex is SocketException or ObjectDisposedException) { return; }
            _ = Task.Run(async () =>
            {
                using (client)
                {
                    var stream = client.GetStream();
                    var buffer = new byte[8192];
                    var read = await stream.ReadAsync(buffer);
                    var path = Encoding.ASCII.GetString(buffer, 0, read).Split(' ').ElementAtOrDefault(1) ?? "";
                    lock (_log) { _open++; _peak = Math.Max(_peak, _open); _opened.Add(path); }
                    Note($"open {path}, open now {_open}");
                    var gone = stream.ReadAsync(buffer).AsTask(); // completes when the player hangs up
                    try
                    {
                        await stream.WriteAsync(Encoding.ASCII.GetBytes("HTTP/1.1 200 OK\r\nContent-Type: audio/wav\r\nConnection: close\r\n\r\n"));
                        await stream.WriteAsync(sound.AsMemory(0, 200_000));
                        while (!gone.IsCompleted)
                        {
                            await stream.WriteAsync(sound.AsMemory(200_000, 4_000));
                            await Task.WhenAny(gone, Task.Delay(50));
                        }
                    }
                    catch (IOException) { }
                    lock (_log) _open--;
                    Note($"close {path}, open now {_open}");
                }
            });
        }
    }

    [Fact]
    public void Ten_quick_channel_changes_hold_one_stream_and_open_only_the_last() => OnUiThread(async () =>
    {
        var folder = Directory.CreateTempSubdirectory("quacktv-zap-").FullName;
        try
        {
            var wav = Path.Combine(folder, "a.wav");
            TestAudio.WriteSilence(wav, seconds: 30);
            _server.Start();
            _ = Serve(File.ReadAllBytes(wav));
            var root = $"http://127.0.0.1:{((IPEndPoint)_server.LocalEndpoint).Port}";

            using var player = new PlayerViewModel(() => 0, new AppSettings(), () => { }, () => { })
            {
                EngineOverrides = new Dictionary<string, string> { ["vo"] = "null", ["ao"] = "null" },
            };
            void Play(int i) => player.Play(new ChannelEntry($"Zap {i}", $"{root}/ch/{i}.wav"));

            Play(1);
            await Task.Delay(3000);
            for (var i = 2; i <= 11; i++)
            {
                Play(i);
                await Task.Delay(150);
            }
            await Task.Delay(4000);
            foreach (var line in _log) output.WriteLine(line);

            Assert.Equal(1, _peak);
            Assert.Equal(["/ch/1.wav", "/ch/11.wav"], _opened);
        }
        finally { TestFolder.Delete(folder); }
    });

    private static void OnUiThread(Func<Task> test)
    {
        Exception? failure = null;
        var thread = new Thread(() =>
        {
            SynchronizationContext.SetSynchronizationContext(new DispatcherSynchronizationContext(Dispatcher.CurrentDispatcher));
            var frame = new DispatcherFrame();
            Dispatcher.CurrentDispatcher.BeginInvoke(async () =>
            {
                try { await test(); }
                catch (Exception ex) { failure = ex; }
                finally { frame.Continue = false; }
            });
            Dispatcher.PushFrame(frame);
        });
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
        thread.Join();
        if (failure is not null) throw new Xunit.Sdk.XunitException(failure.ToString());
    }
}
