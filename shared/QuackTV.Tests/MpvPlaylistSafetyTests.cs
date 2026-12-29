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

    [Theory]
    [InlineData("list.edl", "# mpv EDL v0\n" + Unc + "\n")]
    [InlineData("list.edl", "# mpv EDL v0\n{mp3}\n")]
    [InlineData("list.cue", "FILE \"" + Unc + "\" MP3\n  TRACK 01 AUDIO\n    INDEX 01 00:00:00\n")]
    public async Task A_remote_list_of_the_engines_own_kinds_opens_nothing_here(string name, string content) =>
        Assert.False(await Loads(name, content, header: ""));

    [Theory]
    [InlineData(".zip", "a.mp3", null, true)]
    [InlineData(".zip", "x.edl", "# mpv EDL v0\n" + Unc + "\n", false)]
    [InlineData(".mp4", "x.edl", "# mpv EDL v0\n" + Unc + "\n", false)]
    [InlineData(".zip", "x.cue", "FILE \"" + Unc + "\" MP3\n  TRACK 01 AUDIO\n    INDEX 01 00:00:00\n", false)]
    [InlineData(".zip", "x.m3u", "#EXTM3U\n" + Unc + "\n", false)]
    public async Task A_zip_file_plays_but_cannot_lead_to_a_share(string extension, string name, string? list, bool opens)
    {
        var mp3 = Path.ChangeExtension(Path.GetTempFileName(), ".mp3");
        File.WriteAllBytes(mp3, Mp3());
        var zip = Path.Combine(Path.GetTempPath(), $"quacktv {Guid.NewGuid():N}{extension}");
        using (var archive = System.IO.Compression.ZipFile.Open(zip, System.IO.Compression.ZipArchiveMode.Create))
        using (var entry = archive.CreateEntry(name).Open())
            entry.Write(list is null ? Mp3() : Encoding.UTF8.GetBytes(list.Replace("{share}", $"{mp3[0]}${mp3[2..].Replace('\\', '/')}")));
        try { Assert.Equal(opens, await LoadsFile(zip)); }
        finally { File.Delete(zip); }
    }

    // The share is this computer's own, so it always answers: what is refused below is refused by the player.
    private const string Unc = @"\\127.0.0.1\{share}";

    [Fact]
    public async Task A_file_on_a_share_that_the_user_opened_plays() => Assert.True(await LoadsFile("{unc}"));

    [Theory]
    [InlineData(".m3u", "#EXTM3U\n{mp3}", true)] // control
    [InlineData(".mp4", "#EXTM3U\na.mp3", true)] // beside it
    [InlineData(".mp4", "#EXTM3U\n" + Unc, false)]
    [InlineData(".mp4", "#EXTM3U\nfile://127.0.0.1/{share}", false)]
    [InlineData(".mp4", "[playlist]\nFile1=" + Unc, false)]
    [InlineData(".mp4", "# mpv EDL v0\n" + Unc, false)]
    [InlineData(".mp4", "ffconcat version 1.0\nfile '//127.0.0.1/{share}'", false)]
    [InlineData(".cue", "FILE \"" + Unc + "\" MP3\n  TRACK 01 AUDIO\n    INDEX 01 00:00:00\n", false)]
    [InlineData(".cue", "FILE \"a.mp3\" MP3\n  TRACK 01 AUDIO\n    INDEX 01 00:00:00\n", true)]
    [InlineData(".cue", "FILE \"inner.edl\" MP3\n  TRACK 01 AUDIO\n    INDEX 01 00:00:00\n", false)] // which names the share
    [InlineData(".cue", "# mpv EDL v0\n" + Unc + "\nFILE \"a.mp3\" MP3\n", false)]
    [InlineData(".m3u8", "#EXTM3U\n#EXT-X-TARGETDURATION:3\n#EXTINF:2,\na.mp3\n#EXT-X-ENDLIST", true)]
    [InlineData(".m3u8", "#EXTM3U\n#EXT-X-TARGETDURATION:3\n#EXTINF:2,\n" + Unc + "\n#EXT-X-ENDLIST", false)]
    [InlineData(".m3u8", "#EXTM3U\n#EXT-X-TARGETDURATION:3\n#EXTINF:2,\nfile://127.0.0.1/{share}\n#EXT-X-ENDLIST", false)]
    [InlineData(".m3u8", "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\ninner.m3u8", false)] // which names the share
    public async Task A_local_file_cannot_send_the_player_to_a_share(string extension, string content, bool opens) =>
        Assert.Equal(opens, await LoadsFile("{file}", extension, content));

    [Theory]
    [InlineData("a.ts", true)]
    [InlineData("parts/a.ts", true)]
    [InlineData(@"C:\films\a.ts", true)]
    [InlineData("file:///C:/films/a.ts", true)]
    [InlineData("#EXT-X-KEY:METHOD=AES-128,URI=\"key\"\na.ts", true)]
    [InlineData("#EXT-X-MAP:URI=\"//server/share/a\"\na.ts", false)]
    [InlineData("#EXT-X-MEDIA:TYPE=AUDIO,uri=\\\\server\\share\\a,NAME=\"x\"\na.ts", false)]
    [InlineData("a.ts\n  \\\\server\\share\\a.ts", false)]
    [InlineData("file://server/share/a.ts", false)]
    [InlineData("file:\\\\server\\share\\a.ts", false)]
    [InlineData("https://h/next.m3u8", false)] // could name anything in its turn
    public void A_saved_stream_is_followed_only_when_all_its_parts_are_here(string lines, bool local)
    {
        var file = Path.Combine(Path.GetTempPath(), $"quacktv-{Guid.NewGuid():N}.m3u8");
        File.WriteAllText(file, "#EXTM3U\n#EXT-X-TARGETDURATION:3\n" + lines + "\n");
        try { Assert.Equal(local, QuackTV.Core.Playlists.LocalReferences.IsLocalHls(file)); }
        finally { File.Delete(file); }
    }

    private static async Task<bool> LoadsFile(string open, string extension = ".m3u", string content = "")
    {
        var dir = Directory.CreateTempSubdirectory("quacktv-share-").FullName;
        try
        {
            var mp3 = Path.Combine(dir, "a.mp3").Replace('\\', '/');
            File.WriteAllBytes(mp3, Mp3());
            var share = $"{mp3[0]}${mp3[2..]}";
            var file = Path.Combine(dir, "opened" + extension);
            string Fill(string text) => text.Replace("{unc}", Unc.Replace("{share}", share.Replace('/', '\\'))).Replace("{file}", file)
                .Replace("{share}", share).Replace("{mp3}", mp3);
            File.WriteAllText(file, Fill(content));
            File.WriteAllText(Path.Combine(dir, "inner.m3u8"), Fill("#EXTM3U\n#EXT-X-TARGETDURATION:3\n#EXTINF:2,\nfile://127.0.0.1/{share}\n#EXT-X-ENDLIST"));
            File.WriteAllText(Path.Combine(dir, "inner.edl"), Fill("# mpv EDL v0\n" + Unc + "\n"));
            var loaded = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
            using var player = new MpvPlayer(0, new Dictionary<string, string> { ["vo"] = "null", ["ao"] = "null" });
            player.FileLoaded += () => loaded.TrySetResult(true);
            player.Load(Fill(open));
            return await Task.WhenAny(loaded.Task, Task.Delay(TimeSpan.FromSeconds(3))) == loaded.Task;
        }
        finally { TestFolder.Delete(dir); }
    }

    private static async Task<bool> Loads(string name, string entry, string? hls = null, bool local = false, string header = "#EXTM3U\n")
    {
        var wav = Path.Combine(Path.GetTempPath(), $"quacktv-{Guid.NewGuid():N}.wav");
        TestAudio.WriteSilence(wav, seconds: 1);
        var mp3 = Path.ChangeExtension(wav, ".mp3").Replace('\\', '/');
        File.WriteAllBytes(mp3, Mp3());
        using var server = new TcpListener(IPAddress.Loopback, 0);
        server.Start();
        var origin = $"http://127.0.0.1:{((IPEndPoint)server.LocalEndpoint).Port}";
        string Fill(string text) => header + text.Replace("{path}", wav).Replace("{fileUrl}", new Uri(wav).AbsoluteUri).Replace("{origin}", origin)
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
