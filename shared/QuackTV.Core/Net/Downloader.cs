using QuackTV.Core.Localization;
using QuackTV.Core.Logging;
using System.Net;
using System.Net.Http.Headers;
using System.Text;

namespace QuackTV.Core.Net;

public sealed record DownloadResult(bool NotModified, Uri FinalAddress, string? ETag, DateTimeOffset? LastModified);

/// <summary>Shared by playlists and guides. Error messages never contain the address.</summary>
public static class Downloader
{
    private static readonly TimeSpan Timeout = TimeSpan.FromMinutes(5);

    public static HttpClient CreateHttpClient()
    {
        var client = new HttpClient(new SocketsHttpHandler { AutomaticDecompression = DecompressionMethods.All, AllowAutoRedirect = false })
        {
            Timeout = TimeSpan.FromSeconds(30), // until the response headers; the body has its own limit
        };
        client.DefaultRequestHeaders.UserAgent.ParseAdd("QuackTV/1.0");
        return client;
    }

    public static bool IsRemote(string source) =>
        source.StartsWith("http://", StringComparison.OrdinalIgnoreCase) ||
        source.StartsWith("https://", StringComparison.OrdinalIgnoreCase);

    // "https://user:password@host/...", which HttpClient ignores.
    private static AuthenticationHeaderValue? BasicLogin(Uri uri) => uri.UserInfo.Length == 0 ? null
        : new("Basic", Convert.ToBase64String(Encoding.UTF8.GetBytes(
            string.Join(':', uri.UserInfo.Split(':', 2).Append("").Take(2).Select(Uri.UnescapeDataString)))));

    /// <summary>
    /// Windows installs a root certificate only when its own TLS meets it, and the engine reads only installed ones. This
    /// meets the servers of a stream, redirects included, without opening the stream: HEAD has no body and carries no login.
    /// </summary>
    // shortcut: servers named only inside an HLS playlist are not met; read the playlist here if that turns up.
    public static async Task MeetServersAsync(string address, string? userAgent)
    {
        using var http = CreateHttpClient();
        using var limit = new CancellationTokenSource(TimeSpan.FromSeconds(10)); // less than the player waits before it gives up
        try
        {
            for (var hops = 0; hops < 5 && IsRemote(address) && Uri.TryCreate(address, UriKind.Absolute, out var uri); hops++)
            {
                using var request = new HttpRequestMessage(HttpMethod.Head, uri);
                if (!string.IsNullOrEmpty(userAgent))
                {
                    request.Headers.UserAgent.Clear();
                    request.Headers.TryAddWithoutValidation("User-Agent", userAgent);
                }
                using var answer = await http.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, limit.Token).ConfigureAwait(false);
                if ((int)answer.StatusCode is not (301 or 302 or 303 or 307 or 308) || answer.Headers.Location is not { } next) return;
                address = Uri.TryCreate(uri, next, out var absolute) ? absolute.AbsoluteUri : "";
            }
        }
        catch (Exception ex) // of any kind: the player tries again and then says what is wrong
        {
            Log.Warn($"certificate check with Windows: {(ex as HttpRequestException)?.HttpRequestError.ToString() ?? ex.GetType().Name}");
        }
    }

    /// <summary>Saves to a file. With an ETag or date from last time, an unchanged resource is not downloaded again.</summary>
    public static async Task<DownloadResult> ToFileAsync(HttpClient http, string address, string file, long maxBytes,
        string? etag = null, DateTimeOffset? modifiedSince = null, CancellationToken cancel = default)
    {
        if (!Uri.TryCreate(address, UriKind.Absolute, out var uri)) throw new InvalidDataException(L.T("The address is not valid."));

        var first = uri;
        var login = BasicLogin(uri);
        using var limit = CancellationTokenSource.CreateLinkedTokenSource(cancel);
        limit.CancelAfter(Timeout);
        try
        {
            // Followed here: .NET refuses https -> http, which IPTV providers do.
            HttpResponseMessage answer;
            for (var hops = 0; ; hops++)
            {
                using var request = new HttpRequestMessage(HttpMethod.Get, uri);
                if (etag is not null) request.Headers.TryAddWithoutValidation("If-None-Match", etag);
                request.Headers.IfModifiedSince = modifiedSince;
                request.Headers.Authorization = login;
                answer = await http.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, limit.Token).ConfigureAwait(false);
                if ((int)answer.StatusCode is not (301 or 302 or 303 or 307 or 308) || answer.Headers.Location is not { } location) break;
                var usable = Uri.TryCreate(uri, location, out var next);
                answer.Dispose();
                // Only to another web address, and not for ever.
                if (!usable || !IsRemote(next!.AbsoluteUri) || hops == 10)
                    throw new IOException(L.F("The server answered {0} {1}.", 302, "Redirect"));
                uri = next;
                // The login is for the server it was typed for, and does not come back once left out.
                if ((uri.Scheme, uri.Host, uri.Port) != (first.Scheme, first.Host, first.Port)) login = null;
            }
            using var response = answer;
            var final = response.RequestMessage?.RequestUri ?? uri;
            if (response.StatusCode == HttpStatusCode.NotModified) return new DownloadResult(true, final, etag, modifiedSince);
            if (!response.IsSuccessStatusCode)
                throw new IOException(L.F("The server answered {0} {1}.", (int)response.StatusCode, response.ReasonPhrase));

            Directory.CreateDirectory(Path.GetDirectoryName(file)!);
            await using var body = await response.Content.ReadAsStreamAsync(limit.Token).ConfigureAwait(false);
            await using var output = File.Create(file);
            var buffer = new byte[81920];
            long total = 0;
            int read;
            while ((read = await body.ReadAsync(buffer, limit.Token).ConfigureAwait(false)) > 0)
            {
                if ((total += read) > maxBytes) throw new InvalidDataException(L.T("The download is too large."));
                await output.WriteAsync(buffer.AsMemory(0, read), limit.Token).ConfigureAwait(false);
            }
            return new DownloadResult(false, final, response.Headers.ETag?.ToString(), response.Content.Headers.LastModified);
        }
        catch (HttpRequestException ex)
        {
            Log.Warn($"download failed: {ex.HttpRequestError}");
            throw new IOException(L.T("Could not reach the server. Check the address and your connection."));
        }
        catch (OperationCanceledException) when (!cancel.IsCancellationRequested)
        {
            throw new IOException(L.T("The server took too long to respond."));
        }
    }
}
