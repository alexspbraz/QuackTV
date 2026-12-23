using QuackTV.Core.Epg;
using QuackTV.Core.Playlists;
using QuackTV.Core.Storage;

namespace QuackTV.Tests;

/// <summary>Favourites and recent channels start from the few marked keys; the answer must be what a full scan gives.</summary>
public sealed class MarkedListTests : IDisposable
{
    private readonly string _dir = Directory.CreateTempSubdirectory("quacktv-marked-").FullName;
    private readonly Library _library;
    private readonly long _id;
    private static readonly DateTimeOffset Now = DateTimeOffset.FromUnixTimeSeconds(1_800_000_000);

    public MarkedListTests()
    {
        _library = new Library(Path.Combine(_dir, "t.db"));
        var other = _library.AddPlaylist("Other", @"C:\b.m3u", 0);
        _id = _library.AddPlaylist("A", @"C:\a.m3u", 0);
        ChannelEntry[] channels =
        [
            New("one", "News"), New("two", "News"), New("one", "Copies"), // the same channel in two categories
            New("film", "Films", ChannelKind.Vod), New("secret", "News"), New("shop", "Shopping"), New("plain", "News"),
        ];
        foreach (var id in new[] { other, _id }) _library.ReplaceChannels(id, channels, () => null);
        foreach (var name in new[] { "shop", "film", "secret", "two", "one" })
        {
            _library.SetFavourite(_id, name, true);
            _library.AddHistory(_id, name);
        }
        _library.SetFavourite(other, "plain", true);
        _library.AddHistory(other, "plain");
        _library.SetHidden(_id, "secret", true);
        _library.SetGroupHidden(_id, "Shopping", true);
    }

    public void Dispose() => TestFolder.Delete(_dir);

    private static ChannelEntry New(string name, string group, ChannelKind kind = ChannelKind.Live) =>
        new(name, "http://h/" + name) { Group = group, Kind = kind, Key = name };

    private string Names(ChannelFilter filter, string? search = null, Section section = Section.All) =>
        string.Join(' ', _library.Channels(_id, filter, search, section).Select(c => $"{c.Name}/{c.Group}"));

    [Fact]
    public void Favourites_keep_their_order_without_what_is_hidden()
    {
        Assert.Equal("film/Films two/News one/News one/Copies", Names(ChannelFilter.Favourites));
        Assert.Equal("two/News one/News one/Copies", Names(ChannelFilter.Favourites, section: Section.Live));
        Assert.Equal("two/News", Names(ChannelFilter.Favourites, "TW"));
    }

    [Fact]
    public void Recent_is_newest_first_and_includes_what_is_hidden()
    {
        Assert.Equal("one/News one/Copies two/News secret/News film/Films shop/Shopping", Names(ChannelFilter.Recent));
        Assert.Equal("film/Films", Names(ChannelFilter.Recent, section: Section.Vod));
        Assert.Equal("secret/News", Names(ChannelFilter.Recent, "sec"));
    }

    [Fact]
    public void Moving_several_categories_at_once_is_like_moving_them_one_by_one()
    {
        _library.SetChannelKind(_id, "one", ChannelKind.Radio);
        _library.SetGroupsKind(_id, ["News", "Copies"], ChannelKind.Vod);
        Assert.Equal("one two one film plain", string.Join(' ',
            _library.Channels(_id, ChannelFilter.All, null, Section.Vod).Select(c => c.Name)));
    }

    [Fact]
    public void Without_guide_channels_automatic_pairs_go_and_the_users_own_stay_and_count()
    {
        object[] guide = [new EpgChannel("two", ["two"], null), new Programme("two", Now.ToUnixTimeSeconds(), 0, "P", null, null, null, null)];
        _library.ReplaceGuide(_id, guide, Now.AddDays(-1), Now.AddDays(1), sources: ["a"]);
        _library.SetMapping(_id, "film", "two");
        Assert.Equal(2, _library.Rematch(_id));

        // The guide is replaced by one that names no channels.
        _library.ReplaceGuide(_id, [new Programme("x", Now.ToUnixTimeSeconds(), 0, "P", null, null, null, null)], Now.AddDays(-1), Now.AddDays(1), sources: ["b"]);
        _library.FinishGuide(_id, ["b"], removeUnlisted: true, imported: true);
        Assert.Equal(1, _library.Rematch(_id));
        Assert.Equal([("film", "two")], _library.ManualMappings(_id));
    }

    [Fact]
    public void Stored_times_out_of_range_do_not_break_the_guide()
    {
        const long Year9999 = 253_402_300_799;
        object[] guide =
        [
            new EpgChannel("two", ["two"], null),
            new Programme("two", Now.ToUnixTimeSeconds() - 60, Year9999, "Endless", null, null, null, null),
        ];
        _library.ReplaceGuide(_id, guide, Now.AddDays(-1), Now.AddDays(1));
        _library.Rematch(_id);
        _library.GuideOffsetHours = 12;
        var at = Now.AddHours(12);

        Assert.Equal("Endless", _library.OnAir(_id, at)["two"].Title);
        Assert.Equal("Endless", _library.Upcoming(_id, "two", at, 5).Single().Title);
        Assert.Equal("Endless", _library.Schedule(_id, "two", at, at.AddHours(1)).Single().Title);
        Assert.Equal("Endless", _library.SearchProgrammes(_id, "endless", at).Single().Airing.Title);
    }
}
