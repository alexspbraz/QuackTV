using QuackTV.Core.Net;
using System.Net;

namespace QuackTV.Tests;

public class RedirectAndCacheTests
{
    private sealed class Stub(Func<HttpRequestMessage, HttpResponseMessage> answer) : HttpMessageHandler
    {
        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancel)
        {
            var response = answer(request);
            response.RequestMessage = request;
            return Task.FromResult(response);
        }
    }

    private static HttpResponseMessage Redirect(string to)
    {
        var response = new HttpResponseMessage(HttpStatusCode.Found);
        response.Headers.Location = new Uri(to, UriKind.RelativeOrAbsolute);
        return response;
    }

    [Fact]
    public async Task Follows_https_to_http_and_relative_redirects()
    {
        var folder = Directory.CreateTempSubdirectory().FullName;
        var http = new HttpClient(new Stub(r => r.RequestUri!.AbsoluteUri switch
        {
            "https://host/a" => Redirect("http://other/b"),
            "http://other/b" => Redirect("/c"),
            "http://other/c" => new HttpResponseMessage { Content = new StringContent("list") },
            _ => new HttpResponseMessage(HttpStatusCode.NotFound),
        }));
        var file = Path.Combine(folder, "out");

        var result = await Downloader.ToFileAsync(http, "https://host/a", file, 100);

        Assert.Equal("http://other/c", result.FinalAddress.AbsoluteUri);
        Assert.Equal("list", File.ReadAllText(file));
    }

    [Fact]
    public async Task A_redirect_to_no_address_is_an_ordinary_failure()
    {
        var folder = Directory.CreateTempSubdirectory().FullName;
        var http = new HttpClient(new Stub(_ =>
        {
            var response = new HttpResponseMessage(HttpStatusCode.Found);
            response.Headers.TryAddWithoutValidation("Location", "//");
            return response;
        }));
        await Assert.ThrowsAsync<IOException>(() => Downloader.ToFileAsync(http, "https://host/a", Path.Combine(folder, "out"), 100));
    }

    [Fact]
    public async Task A_login_in_the_address_is_sent_to_its_own_server_only()
    {
        var folder = Directory.CreateTempSubdirectory().FullName;
        var sent = new List<string>();
        var http = new HttpClient(new Stub(request =>
        {
            sent.Add($"{request.RequestUri!.Host}{request.RequestUri.AbsolutePath} {request.Headers.Authorization}");
            return request.RequestUri.AbsolutePath switch
            {
                "/a" => Redirect("/b"),
                "/b" => Redirect("http://other/c"),
                "/c" => Redirect("http://host/d"),
                _ => new HttpResponseMessage { Content = new StringContent("list") },
            };
        }));

        var result = await Downloader.ToFileAsync(http, "http://me:p%40ss:w@host/a", Path.Combine(folder, "out"), 100);

        var login = "Basic " + Convert.ToBase64String("me:p@ss:w"u8);
        Assert.Equal([$"host/a {login}", $"host/b {login}", "other/c ", "host/d "], sent);
        Assert.Equal("http://host/d", result.FinalAddress.AbsoluteUri);
        // Channel addresses are worked out from this one, and favourites from those, so the login stays in it.
        var direct = await Downloader.ToFileAsync(http, "http://me:pw@host/list", Path.Combine(folder, "out"), 100);
        Assert.Equal("me:pw", direct.FinalAddress.UserInfo);
    }

    [Theory]
    [InlineData("file:///etc/passwd")]
    [InlineData("https://host/loop")]
    public async Task Refuses_redirects_to_files_and_endless_loops(string location)
    {
        var folder = Directory.CreateTempSubdirectory().FullName;
        var http = new HttpClient(new Stub(_ => Redirect(location)));
        await Assert.ThrowsAsync<IOException>(() =>
            Downloader.ToFileAsync(http, "https://host/loop", Path.Combine(folder, "out"), 100));
    }

    [Fact]
    public void Trim_removes_old_partial_files_then_the_oldest_logos()
    {
        var folder = Directory.CreateTempSubdirectory().FullName;
        string Make(string name, int size, int hoursAgo)
        {
            var path = Path.Combine(folder, name);
            File.WriteAllBytes(path, new byte[size]);
            File.SetLastWriteTimeUtc(path, DateTime.UtcNow.AddHours(-hoursAgo));
            return path;
        }
        var stale = Make("a.part", 10, 2);
        var fresh = Make("b.part", 10, 0);
        var oldest = Make("1", 100, 30);
        var newer = Make("2", 100, 20);

        new LogoCache(new HttpClient(), folder).Trim(150);

        Assert.False(File.Exists(stale));
        Assert.True(File.Exists(fresh));
        Assert.False(File.Exists(oldest));
        Assert.True(File.Exists(newer));
    }
}
