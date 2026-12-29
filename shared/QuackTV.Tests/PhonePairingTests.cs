using System.Net;
using QuackTV.Core.Net;

namespace QuackTV.Tests;

public class PhonePairingTests
{
    [Fact]
    public async Task Takes_one_login_with_any_characters_in_the_password()
    {
        var got = new TaskCompletionSource<Paired>();
        using var server = new PhonePairing(got.SetResult, address: System.Net.IPAddress.Loopback);
        using var http = new HttpClient { BaseAddress = new Uri($"http://127.0.0.1:{server.Port}/") };
        const string password = "a&b+c%d é";

        Assert.Equal(HttpStatusCode.NotFound, (await http.GetAsync("wrong")).StatusCode);
        Assert.Contains("<form", await http.GetStringAsync(server.Code));
        var refused = await http.PostAsync(server.Code, new FormUrlEncodedContent([new("link", @"\\server\share\list.m3u")]));
        Assert.Contains("role=alert", await refused.Content.ReadAsStringAsync());
        var large = await http.PostAsync(server.Code, new StringContent("link=" + new string('a', 20_000)));
        Assert.Equal(HttpStatusCode.RequestEntityTooLarge, large.StatusCode);
        var sent = await http.PostAsync(server.Code, new FormUrlEncodedContent([new("server", "host:80"), new("user", "me"), new("password", password)]));

        Assert.Equal(HttpStatusCode.OK, sent.StatusCode);
        Assert.Equal(new Paired(Server: "host:80", User: "me", Password: password), await got.Task.WaitAsync(TimeSpan.FromSeconds(5)));
    }

    [Fact]
    public async Task A_mistake_keeps_what_was_typed_except_anything_that_can_hold_a_password()
    {
        using var server = new PhonePairing(_ => { }, address: System.Net.IPAddress.Loopback);
        using var http = new HttpClient { BaseAddress = new Uri($"http://127.0.0.1:{server.Port}/") };
        async Task<string> Send(string body) =>
            await (await http.PostAsync(server.Code, new StringContent(body))).Content.ReadAsStringAsync();

        var page = await Send("server=host%3A80&user=%22%3E%3Cb%3Eme&password=&name=My+TV");
        Assert.Contains("<html lang=", page);
        Assert.Contains("value=\"host:80\"", page);
        Assert.Contains("value=\"My TV\"", page);
        Assert.Contains("value=\"&quot;&gt;&lt;b&gt;me\"", page);
        Assert.DoesNotContain("<b>", page);
        Assert.DoesNotContain("secret", await Send("user=&password=secret&server=http%3A%2F%2Fh%2Fget.php%3Fusername%3Dme%26password%3Dsecret"));
        Assert.DoesNotContain("secret", await Send("user=&password=secret&server=http%3A%2F%2Fme%3Asecret%40h"));
        Assert.DoesNotContain("secret", await Send("link=ftp%3A%2F%2Fh%2Fget.php%3Fpassword%3Dsecret"));
    }

    [Fact]
    public async Task Cannot_be_framed_or_sniffed()
    {
        using var server = new PhonePairing(_ => { }, address: System.Net.IPAddress.Loopback);
        using var http = new HttpClient();
        var reply = await http.GetAsync($"http://127.0.0.1:{server.Port}/{server.Code}");
        Assert.Equal("nosniff", reply.Headers.GetValues("X-Content-Type-Options").Single());
        Assert.Equal("frame-ancestors 'none'", reply.Headers.GetValues("Content-Security-Policy").Single());
    }

    [Fact]
    public async Task Says_when_wrong_codes_stopped_it()
    {
        var stopped = new TaskCompletionSource();
        using var server = new PhonePairing(_ => { }, () => stopped.TrySetResult(), System.Net.IPAddress.Loopback);
        using var http = new HttpClient();
        for (var i = 0; i < 19; i++) await http.GetAsync($"http://127.0.0.1:{server.Port}/wrong");
        Assert.False(stopped.Task.IsCompleted);
        try { await http.GetAsync($"http://127.0.0.1:{server.Port}/wrong"); } catch (HttpRequestException) { } // may be cut off
        await stopped.Task.WaitAsync(TimeSpan.FromSeconds(5));
    }

    [Theory]
    [InlineData("link=file%3A%2F%2F%2Fc%3A%2Fx.m3u")]
    [InlineData("link=C%3A%5Cx.m3u")]
    [InlineData("server=host&user=&password=p")]
    public void Refuses_what_is_not_a_web_address_or_a_whole_login(string body) => Assert.Null(PhonePairing.Parse(body));
}
