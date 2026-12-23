using System.Net;
using System.Net.Sockets;
using System.Text;
using QuackTV.Core.Playback;

namespace QuackTV.Tests;

/// <summary>
/// A channel address can itself return a playlist, which mpv expands without passing through UrlPolicy.
/// These pin down that a remote playlist cannot make mpv open local or pseudo-protocol sources.
/// </summary>
public class MpvPlaylistSafetyTests
{
    // Control: proves the server and mpv's playlist expansion work, so the refusals below mean something.
    [Fact]
    public async Task Remote_playlist_can_open_an_http_entry() => Assert.True(await Loads("list.m3u", "{origin}/a.wav"));

    [Theory]
    [InlineData("list.m3u", "{path}")]
    [InlineData("list.m3u", "{fileUrl}")]
    [InlineData("list.m3u", "lavfi://sine=duration=1")]
    [InlineData("list.m3u", "av://lavfi:sine=duration=1")]
    [InlineData("list.m3u", "edl://{path}")]
    [InlineData("hls.m3u8", "#EXT-X-TARGETDURATION:2\n#EXTINF:2,\n{fileUrl}\n#EXT-X-ENDLIST")]
    public async Task Remote_playlist_cannot_open_local_or_pseudo_sources(string name, string entry) =>
        Assert.False(await Loads(name, entry), $"mpv opened an entry from a remote playlist: {entry}");

    private const string Hls = "#EXT-X-TARGETDURATION:3\n#EXTINF:2,\n{segment}\n#EXT-X-ENDLIST";

    // The segment is the same file each time, so only where it is named can make the difference.
    [Theory]
    [InlineData("a.mp3", true)]
    [InlineData("{origin}/a.mp3", true)]
    [InlineData("{origin}/moved.mp3", true)] // redirected to /a.mp3
    [InlineData("file:{mp3}", false)]
    [InlineData("file://127.0.0.1/{share}", false)] // Windows would sign in to the share
    public async Task Remote_hls_opens_segments_over_the_network_only(string segment, bool opens)
    {
        Assert.Equal(opens, await Loads("hls.m3u8", Hls.Replace("{segment}", segment)));
        // The same stream behind a playlist that mpv expands by itself.
        Assert.Equal(opens, await Loads("list.m3u", "{origin}/hls.m3u8", Hls.Replace("{segment}", segment)));
    }

    [Fact]
    public async Task Remote_hls_with_an_encrypted_segment_opens() => Assert.True(await Loads("hls.m3u8",
        "#EXT-X-TARGETDURATION:3\n#EXT-X-KEY:METHOD=AES-128,URI=\"{origin}/key\",IV=0x00000000000000000000000000000000\n#EXTINF:2,\nsecret.mp3\n#EXT-X-ENDLIST"));

    [Fact]
    public async Task A_local_hls_file_still_opens_its_local_segments() => Assert.True(await Loads("", Hls.Replace("{segment}", "file:{mp3}"), local: true));

    private static async Task<bool> Loads(string name, string entry, string? hls = null, bool local = false)
    {
        var wav = Path.Combine(Path.GetTempPath(), $"quacktv-{Guid.NewGuid():N}.wav");
        TestAudio.WriteSilence(wav, seconds: 1);
        var mp3 = Path.ChangeExtension(wav, ".mp3").Replace('\\', '/');
        File.WriteAllBytes(mp3, Mp3());
        using var server = new TcpListener(IPAddress.Loopback, 0);
        server.Start();
        var origin = $"http://127.0.0.1:{((IPEndPoint)server.LocalEndpoint).Port}";
        string Fill(string text) => "#EXTM3U\n" + text.Replace("{path}", wav).Replace("{fileUrl}", new Uri(wav).AbsoluteUri).Replace("{origin}", origin)
            .Replace("{mp3}", mp3).Replace("{share}", $"{mp3[0]}${mp3[2..]}") + "\n";
        var body = Fill(entry);
        var playlist = Path.ChangeExtension(wav, ".m3u8");
        if (local) File.WriteAllText(playlist, body);
        var serving = Serve(server, body, File.ReadAllBytes(wav), hls is null ? body : Fill(hls));
        try
        {
            var loaded = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
            using var player = new MpvPlayer(0, new Dictionary<string, string> { ["vo"] = "null", ["ao"] = "null" });
            player.FileLoaded += () => loaded.TrySetResult(true);

            player.Load(local ? playlist : $"{origin}/{name}");

            var first = await Task.WhenAny(loaded.Task, Task.Delay(TimeSpan.FromSeconds(3)));
            return first == loaded.Task;
        }
        finally
        {
            server.Stop();
            await serving;
            File.Delete(wav);
            File.Delete(mp3);
            File.Delete(playlist);
        }
    }

    /// <summary>Two seconds of silence: frames whose content is all zeros.</summary>
    private static byte[] Mp3()
    {
        var frame = new byte[417];
        new byte[] { 0xFF, 0xFB, 0x90, 0x00 }.CopyTo(frame, 0);
        return [.. Enumerable.Repeat(frame, 77).SelectMany(f => f)];
    }

    private static byte[] Encrypted(byte[] data)
    {
        using var aes = System.Security.Cryptography.Aes.Create();
        aes.Key = new byte[16];
        return aes.EncryptCbc(data, new byte[16]);
    }

    private static async Task Serve(TcpListener server, string playlist, byte[] wav, string hls)
    {
        try
        {
            while (true)
            {
                using var client = await server.AcceptTcpClientAsync();
                var stream = client.GetStream();
                var request = new byte[4096];
                var read = await stream.ReadAsync(request);
                var path = Encoding.ASCII.GetString(request, 0, read).Split(' ').ElementAtOrDefault(1);
                var content = path switch
                {
                    "/a.wav" => wav,
                    "/a.mp3" => Mp3(),
                    "/key" => new byte[16],
                    "/secret.mp3" => Encrypted(Mp3()),
                    "/moved.mp3" => [],
                    "/hls.m3u8" => Encoding.UTF8.GetBytes(hls),
                    _ => Encoding.UTF8.GetBytes(playlist),
                };
                var status = path == "/moved.mp3" ? "302 Found\r\nLocation: /a.mp3" : "200 OK";
                var head = $"HTTP/1.1 {status}\r\nContent-Length: {content.Length}\r\nConnection: close\r\n\r\n";
                await stream.WriteAsync(Encoding.ASCII.GetBytes(head));
                await stream.WriteAsync(content);
            }
        }
        catch (Exception ex) when (ex is SocketException or ObjectDisposedException or IOException or InvalidOperationException)
        {
            // listener stopped, or mpv dropped the connection
        }
    }
}
