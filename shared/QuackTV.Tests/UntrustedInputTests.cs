using System.Text;
using QuackTV.Core.Playlists;
using QuackTV.Core.Settings;
using QuackTV.Core.Storage;

namespace QuackTV.Tests;

/// <summary>JSON may hold half a surrogate pair, which cannot be read as text. Only that text may be lost.</summary>
public sealed class UntrustedInputTests : IDisposable
{
    private readonly string _dir = Directory.CreateTempSubdirectory("quacktv-untrusted-").FullName;

    public void Dispose() => TestFolder.Delete(_dir);

    private string Write(string text)
    {
        var path = Path.Combine(_dir, Guid.NewGuid().ToString("N"));
        File.WriteAllText(path, text);
        return path;
    }

    [Fact]
    public void Playlist_headers_with_broken_text_are_skipped()
    {
        const string text = """
            #EXTINF:-1,A
            #EXTHTTP:{"Referer":"\ud800","\udc00":"x","User-Agent":"good"}
            http://h/a
            """;
        var channel = new M3uParser(UrlSource.RemotePlaylist, new Uri("http://h/l")).Parse(new MemoryStream(Encoding.UTF8.GetBytes(text))).Single();
        Assert.Equal((null, "good"), (channel.Referrer, channel.UserAgent));
    }

    [Fact]
    public void Xtream_answers_with_broken_text_are_read_around_it()
    {
        var account = new XtreamAccount("http://h", "u", "p");
        var films = XtreamReader.Films(account, [], Write("""
            [{"stream_id":1,"name":"\ud800"},{"stream_id":2,"name":"ok"},{"stream_id":3,"name":"hidden","\ud800aaaaaaaaaaaa":1}]
            """)).ToList();
        Assert.Equal("1", films[0].Name); // as when it has no name
        Assert.Equal("ok", films[1].Name);

        var show = """{"episodes":{"\ud800":[{"id":"7","title":"E"}]}}""";
        Assert.Equal(0, XtreamReader.Episodes(account, "9", "S", "", null, new MemoryStream(Encoding.UTF8.GetBytes(show))).Single().Season);
    }

    [Theory]
    [InlineData(10)]
    [InlineData(5000)]
    public void An_Xtream_list_that_is_blank_has_a_plain_message_or_is_empty(int blanks)
    {
        var file = Write(new string(' ', blanks));
        if (blanks < 4096) Assert.Empty(XtreamReader.List(file));
        else Assert.Equal("The server sent an unreadable answer.", Assert.Throws<InvalidDataException>(() => XtreamReader.List(file).ToList()).Message);
    }

    [Fact]
    public void A_backup_with_broken_text_restores_the_rest()
    {
        var library = new Library(Path.Combine(_dir, "t.db"));
        var settings = new AppSettings();
        var id = Assert.Single(Backup.Import(library, settings, """
            {"version":1,"playlists":[{"name":"\ud800","source":"http://h/l.m3u","favourites":["\ud800","aa"],"hiddenGroups":["\udc00","G"],
              "mappings":{"\ud800":"x","bb":"\ud800","cc":"one.pt"},
              "groupEdits":[{"source":"\ud800","name":"x"},{"source":"G","name":"H","kind":1}],"channelEdits":[{"source":"dd","kind":2}]}],
             "settings":{"accent":"\ud800","theme":"Light"}}
            """));
        Assert.Equal("h", library.Playlists().Single().Name);
        Assert.Equal(["AA"], library.FavouriteKeys(id));
        Assert.Equal(["G"], library.HiddenGroupNames(id));
        Assert.Equal([("CC", "one.pt")], library.ManualMappings(id));
        Assert.Equal([("G", "H", 1)], library.GroupEdits(id));
        Assert.Equal([("DD", null, 2)], library.ChannelEdits(id));
        Assert.Equal("Light", settings.Theme);
    }
}
