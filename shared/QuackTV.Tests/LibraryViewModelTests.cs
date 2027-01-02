using System.IO;
using System.Text;
using Microsoft.Data.Sqlite;
using QuackTV.Core.ViewModels;
using QuackTV.Core.Epg;
using QuackTV.Core.Playlists;
using QuackTV.Core.Storage;

namespace QuackTV.Tests;

public sealed class LibraryViewModelTests : IDisposable
{
    private readonly string _dir = Directory.CreateTempSubdirectory("quacktv-vm-").FullName;
    private readonly Library _library;
    private readonly LibraryViewModel _model;
    private readonly List<ChannelEntry> _played = [];

    public LibraryViewModelTests()
    {
        _library = new Library(Path.Combine(_dir, "test.db"));
        var http = PlaylistService.CreateHttpClient();
        _model = new LibraryViewModel(_library, new PlaylistService(_library, http, _dir), new EpgService(_library, http, _dir), _played.Add);
    }

    public void Dispose()
    {
        _model.HistorySaved.Wait(TimeSpan.FromSeconds(10));
        TestFolder.Delete(_dir);
    }

    private string WriteList(string name, params string[] channels)
    {
        var path = Path.Combine(_dir, name + ".m3u");
        File.WriteAllText(path, string.Concat(channels.Select(c => $"#EXTINF:-1 group-title=\"G\",{c}\nhttp://host/{c}\n")));
        return path;
    }

    private string[] Shown => _model.Channels.Select(c => c.Name).ToArray();

    // Filter and playlist setters load in the background.
    private static async Task Until(Func<bool> condition)
    {
        for (var i = 0; i < 200 && !condition(); i++) await Task.Delay(20);
        Assert.True(condition());
    }

    private void Select(FilterKind kind) => _model.SelectedFilter = _model.Filters.First(f => f.Filter.Kind == kind);

    [Fact]
    public async Task Last_channel_goes_back_to_the_one_before_and_then_returns()
    {
        await _model.OpenPlaylistFileAsync(WriteList("tv", "one", "two", "three"));
        await Until(() => Shown.Length == 3);
        ChannelRow Row(string name) => _model.Channels.Single(c => c.Name == name);

        await _model.PlayLastChannelAsync(); // nothing before: nothing happens
        _model.Play(Row("one"));
        _model.Play(Row("two"));
        _model.Play(Row("two")); // the same one again is not a change

        await _model.PlayLastChannelAsync();
        await _model.PlayLastChannelAsync();

        Assert.Equal(["one", "two", "two", "one", "two"], _played.Select(c => c.Name));
    }

    [Fact]
    public async Task A_failed_channel_moves_to_its_other_versions_once_each()
    {
        await _model.OpenPlaylistFileAsync(WriteList("tv", "TVI", "TVI SD", "TVI HD", "TVI 24"));
        await Until(() => Shown.Length == 4);
        _model.Play(_model.Channels.Single(c => c.Name == "TVI"));

        while (await _model.PlayOtherVersionAsync(_played[^1]) is not null) { }

        // With nothing left, the playlist was refreshed and the chosen channel tried again.
        Assert.Equal(["TVI", "TVI HD", "TVI SD", "TVI"], _played.Select(c => c.Name));

        while (await _model.PlayOtherVersionAsync(_played[^1]) is not null) { }

        // Not refreshed a second time so soon: back to the chosen one, once, for the later retries to be on it.
        Assert.Equal(["TVI", "TVI HD", "TVI SD", "TVI", "TVI HD", "TVI SD", "TVI"], _played.Select(c => c.Name));
        Assert.Null(await _model.PlayOtherVersionAsync(_played[^1]));
        Assert.Equal(7, _played.Count);

        // Only what the user chose is history.
        await _model.HistorySaved;
        Assert.Equal(["TVI"], _library.Channels(_model.Playlists.Single().Id, ChannelFilter.Recent, null).Select(c => c.Name));
    }

    [Fact]
    public async Task With_other_versions_off_a_channel_that_cannot_be_fetched_still_refreshes()
    {
        await _model.OpenPlaylistFileAsync(WriteList("tv", "TVI", "TVI SD"));
        await Until(() => Shown.Length == 2);
        _model.Play(_model.Channels.Single(c => c.Name == "TVI"));
        var refreshed = false;

        Assert.Null(await _model.PlayOtherVersionAsync(_played[^1], refreshing: () => refreshed = true, otherVersions: false));

        Assert.True(refreshed);
        Assert.Equal(["TVI", "TVI"], _played.Select(c => c.Name));
    }

    [Fact]
    public async Task A_slow_refresh_is_not_lost_to_a_retry_that_fails_meanwhile()
    {
        using var hang = new ManualResetEventSlim();
        var asked = 0;
        using var web = new WebFake(_ =>
        {
            var again = Interlocked.Increment(ref asked) > 1;
            if (again) hang.Wait(TimeSpan.FromSeconds(20));
            var host = again ? "new-host" : "old-host";
            return (200, Encoding.UTF8.GetBytes($"#EXTM3U\n#EXTINF:-1,TVI\nhttp://{host}/1\n#EXTINF:-1,TVI HD\nhttp://{host}/2\n"), null);
        });
        await _model.SaveAsync(null, "tv", web.Address + "/list", 0);
        await Until(() => Shown.Length == 2);
        _model.Play(_model.Channels.Single(c => c.Name == "TVI"));
        await _model.PlayOtherVersionAsync(_played[^1]);

        var refreshing = _model.PlayOtherVersionAsync(_played[^1]);
        await Until(() => asked > 1);
        await _model.PlayOtherVersionAsync(_played[^1]); // the retry of the other version fails too
        Assert.Equal(2, _played.Count);
        hang.Set();
        await refreshing;

        Assert.Equal("http://new-host/1", _played[^1].Url);
    }

    [Fact]
    public async Task A_list_updated_meanwhile_is_used_when_no_refresh_is_allowed()
    {
        var list = WriteList("tv", "News");
        await _model.OpenPlaylistFileAsync(list);
        await Until(() => Shown.Length == 1);
        _model.Play(_model.Channels[0]);
        await _model.PlayOtherVersionAsync(_played[^1]); // uses up the refresh

        File.WriteAllText(list, "#EXTINF:-1,News\nhttp://new-host/News\n");
        await _model.RefreshAsync(_model.Playlists.Single().Id);
        await _model.PlayOtherVersionAsync(_played[^1], otherVersions: false);

        Assert.Equal("http://new-host/News", _played[^1].Url);
    }

    [Fact]
    public async Task A_playlist_deleted_during_its_refresh_is_not_played_again()
    {
        using var hang = new ManualResetEventSlim();
        var asked = 0;
        using var web = new WebFake(_ =>
        {
            if (Interlocked.Increment(ref asked) > 1) hang.Wait(TimeSpan.FromSeconds(20));
            return (200, Encoding.UTF8.GetBytes("#EXTM3U\n#EXTINF:-1,TVI\nhttp://host/1\n"), null);
        });
        await _model.SaveAsync(null, "tv", web.Address + "/list", 0);
        await Until(() => Shown.Length == 1);
        _model.Play(_model.Channels[0]);

        var refreshing = _model.PlayOtherVersionAsync(_played[^1]);
        await Until(() => asked > 1);
        await _model.RemoveAsync(_model.Playlists.Single());
        hang.Set();
        await refreshing;

        Assert.Single(_played);
    }

    [Fact]
    public async Task Deleting_the_playlist_of_the_channel_played_says_so()
    {
        await _model.OpenPlaylistFileAsync(WriteList("tv", "one"));
        await Until(() => Shown.Length == 1);
        _model.Play(_model.Channels[0]);
        await _model.OpenPlaylistFileAsync(WriteList("other", "two"));
        var gone = 0;
        _model.PlayingRemoved = () => gone++;

        await _model.RemoveAsync(_model.Playlists.Single(p => p.Name == "other"));
        Assert.Equal(0, gone);
        await _model.RemoveAsync(_model.Playlists.Single(p => p.Name == "tv"));
        Assert.Equal(1, gone);
    }

    [Fact]
    public async Task A_refresh_that_moves_the_channels_does_not_change_which_one_is_meant()
    {
        await _model.OpenPlaylistFileAsync(WriteList("tv", "one", "two", "three"));
        await Until(() => Shown.Length == 3);
        var before = _model.Channels[1];
        _model.Play(before);

        WriteList("tv", "new", "one", "two", "three"); // "one" now has the id that "two" had
        await _model.RefreshAsync(_model.Playlists.Single().Id);

        Assert.Equal("two", _model.SelectedChannel!.Name);
        _model.Zap(1);
        _model.Play(before); // a row from before, as in a click just as the list changes
        Assert.Equal(["two", "three", "two"], _played.Select(c => c.Name));
    }

    [Fact]
    public async Task A_stream_that_came_but_would_not_play_does_not_refresh_the_playlist()
    {
        await _model.OpenPlaylistFileAsync(WriteList("tv", "TVI", "Other"));
        await Until(() => Shown.Length == 2);
        _model.Play(_model.Channels[0]);
        var refreshed = false;

        await _model.PlayOtherVersionAsync(_played[^1], refreshing: () => refreshed = true, unreachable: false);
        Assert.False(refreshed);
        await _model.PlayOtherVersionAsync(_played[^1], refreshing: () => refreshed = true);
        Assert.True(refreshed);
    }

    [Fact]
    public async Task An_address_corrected_while_the_old_one_loads_is_used_at_once()
    {
        using var hang = new ManualResetEventSlim();
        using var web = new WebFake(path =>
        {
            if (path == "/wrong") hang.Wait(TimeSpan.FromSeconds(20));
            return (200, Encoding.UTF8.GetBytes($"#EXTM3U\n#EXTINF:-1,{path[1..]}\nhttp://host/1\n"), null);
        });
        using var good = new WebFake(path => (200, Encoding.UTF8.GetBytes($"#EXTM3U\n#EXTINF:-1,{path[1..]}\nhttp://host/1\n"), null));
        await _model.OpenPlaylistFileAsync(WriteList("before", "old")); // the one that was open
        var first = _model.SaveAsync(null, "tv", web.Address + "/wrong", 0);
        await Until(() => _model.Message == "Loading tv…");

        await _model.SaveAsync(_model.Playlists.Single(p => p.Name == "tv").Id, "tv", good.Address + "/right", 0);

        Assert.Equal(["right"], Shown);
        hang.Set();
        await first;
        Assert.Equal(("tv", "right"), (_model.SelectedPlaylist!.Name, Assert.Single(Shown)));
    }

    [Fact]
    public async Task A_new_playlist_that_fails_does_not_replace_the_open_one()
    {
        await _model.SaveAsync(null, "broken", Path.Combine(_dir, "none.m3u"), 0);
        Assert.Equal("broken", _model.SelectedPlaylist!.Name); // the only one
        await _model.OpenPlaylistFileAsync(WriteList("tv", "one"));
        Assert.Equal("tv", _model.SelectedPlaylist!.Name);

        await _model.SaveAsync(null, "broken too", Path.Combine(_dir, "none2.m3u"), 0);

        Assert.Equal("tv", _model.SelectedPlaylist!.Name);
        Assert.Equal(["one"], Shown);
        Assert.Contains("broken too", _model.Message); // why it failed
        Assert.Equal(3, _model.Playlists.Count);
    }

    [Fact]
    public async Task A_refresh_retries_at_the_new_address_unless_playback_was_left()
    {
        var list = WriteList("tv", "News");
        await _model.OpenPlaylistFileAsync(list);
        await Until(() => Shown.Length == 1);
        _model.Play(_model.Channels[0]);
        File.WriteAllText(list, "#EXTINF:-1,News\nhttp://new-host/News\n");

        await _model.PlayOtherVersionAsync(_played[^1]);
        Assert.Equal("http://new-host/News", _played[^1].Url);

        var playedBefore = _played.Count;
        await _model.PlayOtherVersionAsync(_played[^1], () => false);
        Assert.Equal(playedBefore, _played.Count);
    }

    [Fact]
    public async Task The_playing_channel_is_marked_through_a_reload_until_it_stops()
    {
        await _model.OpenPlaylistFileAsync(WriteList("tv", "one", "two"));
        await Until(() => Shown.Length == 2);
        string Marked() => string.Join(' ', _model.Channels.Where(c => c.IsPlaying).Select(c => $"{c.Name}: {c.Details}"));

        _model.Play(_model.Channels[1]);
        _model.PlayingKey = _played.Single().Key;
        Assert.Equal("two: Playing", Marked());

        await _model.RefreshAsync(_model.Playlists.Single().Id);
        Assert.Equal("two: Playing", Marked());

        // The same file under another name has the same keys, but nothing was chosen from it.
        await _model.OpenPlaylistFileAsync(WriteList("copy", "one", "two"));
        Assert.Equal("", Marked());

        _model.SelectedPlaylist = _model.Playlists[0];
        await _model.Loading;
        Assert.Equal("two: Playing", Marked());
        _model.PlayingKey = null;
        Assert.Equal("", Marked());
    }

    [Fact]
    public void A_playlist_as_text_does_not_give_its_address_away() =>
        Assert.Equal("My TV", new Playlist(1, "My TV", "http://me:secret@host/l.m3u", 0, null, null).ToString());

    [Fact]
    public async Task Opening_a_playlist_file_adds_it_once_and_reloads_it_without_losing_settings()
    {
        var path = WriteList("tv", "one");
        await _model.OpenPlaylistFileAsync(path);
        var added = Assert.Single(_model.Playlists);
        await _model.SaveAsync(added.Id, "My TV", path, 12);

        WriteList("tv", "one", "two");
        await _model.OpenPlaylistFileAsync(path);

        var playlist = Assert.Single(_model.Playlists);
        Assert.Equal(("My TV", 12), (playlist.Name, playlist.RefreshHours));
        Assert.Equal(["one", "two"], Shown);
    }

    [Fact]
    public async Task Favourite_hide_and_play_update_the_list()
    {
        await _model.OpenPlaylistFileAsync(WriteList("tv", "one", "two"));

        await _model.ToggleFavouriteAsync(_model.Channels[1]);
        await _model.ToggleHiddenAsync(_model.Channels[0]);
        Assert.Equal(["two"], Shown);
        Select(FilterKind.Favourites);
        await Until(() => Shown.SequenceEqual(["two"]));

        _model.Play(_model.Channels[0]);
        Assert.Equal("http://host/two", Assert.Single(_played).Url);

        await _model.SetGroupHiddenAsync("G", true);
        Assert.Empty(Shown);
        Assert.DoesNotContain(_model.Filters, f => f.Label == "G");
        Select(FilterKind.Hidden);
        await Until(() => Shown.Length == 2);
    }

    [Fact]
    public async Task The_guide_shows_on_rows_and_in_the_upcoming_list()
    {
        string At(int hours) => DateTimeOffset.UtcNow.AddHours(hours).ToString("yyyyMMddHHmmss", System.Globalization.CultureInfo.InvariantCulture) + " +0000";
        var guide = Path.Combine(_dir, "guide.xml");
        File.WriteAllText(guide, $"<tv><channel id=\"g1\"><display-name>one</display-name></channel>"
            + $"<programme channel=\"g1\" start=\"{At(-1)}\" stop=\"{At(1)}\"><title>On now</title></programme>"
            + $"<programme channel=\"g1\" start=\"{At(1)}\" stop=\"{At(2)}\"><title>Later</title></programme></tv>");

        await _model.SaveAsync(null, "tv", WriteList("tv", "one", "two"), 0, guide, 12);
        await Until(() => _model.Channels.Count == 2 && _model.Channels[0].Now is not null);

        Assert.Equal("On now", _model.Channels[0].Now!.Title);
        Assert.Null(_model.Channels[1].Now);
        _model.SelectedChannel = _model.Channels[0];
        await Until(() => _model.Upcoming.Count == 2);
        Assert.Equal("On now", _model.SelectedProgramme!.Title);

        await _model.SetMappingAsync(_model.Channels[1], "g1");
        Assert.Equal("On now", _model.Channels[1].Now!.Title);
    }

    [Fact]
    public async Task Zapping_wraps_round_and_numbers_prefer_the_playlists_own()
    {
        var path = Path.Combine(_dir, "numbers.m3u");
        File.WriteAllText(path, "#EXTINF:-1 tvg-chno=\"7\",seven\nhttp://host/7\n#EXTINF:-1,plain\nhttp://host/p\n#EXTINF:-1 tvg-chno=\"2\",two\nhttp://host/2\n");
        await _model.OpenPlaylistFileAsync(path);
        string Last() => _played[^1].Name;

        _model.Zap(1);
        Assert.Equal("seven", Last());
        _model.Zap(-1);
        Assert.Equal("two", Last());
        _model.Zap(1);
        Assert.Equal("seven", Last());
        Assert.Equal("seven", _model.SelectedChannel!.Name);

        _model.TypeDigit(2);
        _model.PlayNumber();
        Assert.Equal("two", Last()); // its tvg-chno, although "plain" is second in the list
        _model.TypeDigit(1);
        _model.PlayNumber();
        Assert.Equal("seven", Last()); // no channel numbered 1: the first in the list
        _model.TypeDigit(9);
        Assert.Equal("98", _model.TypeDigit(8));
        string? announced = null;
        _model.Announce = text => announced = text;
        _model.PlayNumber();
        Assert.Equal("No channel 98.", announced);
        Assert.Equal("No channel 98.", _model.Message);
    }

    [Fact]
    public async Task Live_tv_and_vod_are_browsed_apart_and_categories_can_be_edited()
    {
        var path = Path.Combine(_dir, "mixed.m3u");
        File.WriteAllText(path, "#EXTINF:-1 group-title=\"TV\",news\nhttp://host/news\n#EXTINF:-1 group-title=\"Films\",film\nhttp://host/movie/a\n");
        await _model.OpenPlaylistFileAsync(path);
        await Until(() => Shown.SequenceEqual(["news"]));
        Assert.Equal(Section.Live, _model.Section);
        Assert.Equal((true, false), (_model.HasVod, _model.HasRadio));
        Assert.DoesNotContain(_model.Filters, f => f.Label == "Films");

        _model.Section = Section.Vod;
        await Until(() => Shown.SequenceEqual(["film"]));

        await _model.RenameGroupAsync("Films", "Cinema");
        Assert.Contains(_model.Filters, f => f.Label == "Cinema");
        await _model.SetGroupsKindAsync(["Cinema"], ChannelKind.Radio);
        // the VOD tab has nothing left, so it goes and everything is shown
        Assert.Equal((false, true, Section.All), (_model.HasVod, _model.HasRadio, _model.Section));
        await Until(() => Shown.Length == 2);
        await _model.SetGroupsHiddenAsync(["TV", "Cinema"], true);
        Assert.Empty(Shown);
        Assert.Equal(2, _model.AllGroups().Count(g => g.Hidden));
        Assert.Equal((false, false), (_model.HasVod, _model.HasRadio));
    }

    [Fact]
    public async Task Removing_the_last_playlist_empties_everything()
    {
        await _model.OpenPlaylistFileAsync(WriteList("tv", "one"));

        await _model.RemoveAsync(_model.Playlists[0]);

        Assert.Empty(_model.Playlists);
        Assert.Empty(_model.Channels);
        Assert.True(_model.NoPlaylists);
        Assert.Equal("", _model.Message);
    }

    [Theory]
    [InlineData("RTP 1 HD", "R1")]
    [InlineData("PT: sic", "PS")]
    [InlineData("Ação", "A")]
    [InlineData("★ 🦆 Quack", "Q")]
    [InlineData("---", "")]
    [InlineData("", "")]
    public void A_channel_without_a_logo_has_initials(string name, string expected) =>
        Assert.Equal(expected, new ChannelRow(1, "k", name, "", false, false, null).Initials);

    [Fact]
    public async Task The_reason_a_first_load_failed_stays_until_it_is_tried_again()
    {
        var guide = Path.Combine(_dir, "guide.xml");
        File.WriteAllText(guide, $"<tv><programme channel=\"a\" start=\"{DateTime.UtcNow.AddHours(1):yyyyMMddHHmmss}\"><title>T</title></programme></tv>");
        var refreshing = new List<bool>();
        _model.PropertyChanged += (_, e) => { if (e.PropertyName == nameof(LibraryViewModel.IsRefreshing)) refreshing.Add(_model.IsRefreshing); };

        await _model.SaveAsync(null, "gone", Path.Combine(_dir, "gone.m3u"), 0, guide, 12); // its guide loads
        Assert.NotNull(_model.SelectedPlaylist!.EpgUpdated);
        Assert.Contains("not found", _model.Message);
        Assert.Contains(true, refreshing);
        Assert.False(_model.IsRefreshing);

        await _model.SaveAsync(_model.SelectedPlaylist.Id, "renamed", _model.SelectedPlaylist.Source, 0); // shows the list again
        Assert.Contains("not found", _model.Message);
        WriteList("gone", "one");
        await _model.RefreshAsync(_model.SelectedPlaylist!.Id);
        Assert.Equal("1 channel", _model.Message);
    }

    [Fact]
    public async Task A_failed_load_is_reported_and_keeps_the_channels()
    {
        var path = WriteList("tv", "one");
        await _model.OpenPlaylistFileAsync(path);

        File.Delete(path);
        await _model.RefreshAsync(_model.Playlists[0].Id);

        Assert.Equal(["one"], Shown);
        Assert.Contains("not found", _model.Message);
    }
}
