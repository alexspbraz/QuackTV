using System.Text;
using QuackTV.Core.Epg;
using QuackTV.Core.Playlists;
using QuackTV.Core.Storage;
using QuackTV.Core.ViewModels;

namespace QuackTV.Tests;

public sealed class RefusedLoginTests
{
    private static async Task<(int Playlists, string? Refused)> Add(string login)
    {
        var dir = Directory.CreateTempSubdirectory().FullName;
        var library = new Library(Path.Combine(dir, "db"));
        var http = PlaylistService.CreateHttpClient();
        using var web = new WebFake(_ => (200, Encoding.UTF8.GetBytes(login), null));
        var model = new LibraryViewModel(library, new PlaylistService(library, http, dir), new EpgService(library, http, dir), _ => { });

        var refused = await model.SaveAsync(null, "X", XtreamAccount.From(web.Address, "me", "wrong")!.Source, 0);

        return (library.Playlists().Count, refused);
    }

    [Fact]
    public async Task A_new_login_the_provider_refuses_is_not_kept_and_says_why()
    {
        var (playlists, refused) = await Add("""{"user_info":{"auth":0}}""");
        Assert.Equal(0, playlists);
        Assert.Contains("refused the login", refused);
    }

    [Fact]
    public async Task Another_playlists_refusal_does_not_remove_a_new_one()
    {
        var dir = Directory.CreateTempSubdirectory().FullName;
        var library = new Library(Path.Combine(dir, "db"));
        var http = PlaylistService.CreateHttpClient();
        using var bad = new WebFake(_ => (200, Encoding.UTF8.GetBytes("""{"user_info":{"auth":0}}"""), null));
        using var answered = new ManualResetEventSlim();
        using var good = new WebFake(_ =>
        {
            answered.Wait(TimeSpan.FromSeconds(10));
            return (200, Encoding.UTF8.GetBytes("#EXTM3U\n#EXTINF:-1,A\nhttp://h/a\n"), null);
        });
        var old = library.AddPlaylist("Old", XtreamAccount.From(bad.Address, "me", "wrong")!.Source, 0);
        var model = new LibraryViewModel(library, new PlaylistService(library, http, dir), new EpgService(library, http, dir), _ => { });

        var adding = model.SaveAsync(null, "New", good.Address + "/l.m3u", 0);
        while (good.Requests.Count == 0 && !adding.IsCompleted && !model.Message.Contains("New")) await Task.Delay(10);
        Assert.NotNull(await model.RefreshAsync(old));
        answered.Set();

        Assert.Null(await adding);
        Assert.Equal(["Old", "New"], library.Playlists().Select(p => p.Name));
    }

    [Fact]
    public async Task A_new_login_that_fails_for_another_reason_stays_to_be_retried() =>
        Assert.Equal((1, null), await Add("not json"));
}
