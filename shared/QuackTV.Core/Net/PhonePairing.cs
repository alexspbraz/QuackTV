using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using QuackTV.Core.Localization;
using QuackTV.Core.Playlists;

namespace QuackTV.Core.Net;

/// <summary>What the phone sent: either <paramref name="Link"/>, or the three parts of an Xtream login.</summary>
public sealed record Paired(string Link = "", string Server = "", string User = "", string Password = "", string Name = "");

/// <summary>
/// "Add from phone": a short-lived web page on the home network that takes one playlist or login. The same rules as
/// Android's PairingServer. Only whoever has the code in the address can send, and it stops after one playlist.
/// Not HttpListener: that needs administrator rights to listen for other devices.
/// </summary>
public sealed class PhonePairing : IDisposable
{
    private const string Letters = "abcdefghjkmnpqrstuvwxyz23456789"; // none that are read as another
    private const int MaxHead = 8192, MaxBody = 16384, MaxWrong = 20;
    private static string Wanted => L.T("Enter an http(s) link, or the server, username and password.");

    private readonly TcpListener _listener;
    private readonly CancellationTokenSource _stop = new();
    private readonly SemaphoreSlim _slots = new(8);
    private readonly Action<Paired> _received;
    private readonly Action? _stopped;
    private int _done, _wrong;

    /// <param name="received">Called once, from a background thread.</param>
    /// <param name="stopped">Called from a background thread when too many wrong codes ended it.</param>
    /// <param name="address">Where to listen; the home network's address when left out, so a VPN cannot reach it.</param>
    public PhonePairing(Action<Paired> received, Action? stopped = null, IPAddress? address = null)
    {
        _listener = new(address ?? (LocalAddress() is { } home ? IPAddress.Parse(home) : IPAddress.Any), 0);
        _received = received;
        _stopped = stopped;
        _listener.Start();
        Port = ((IPEndPoint)_listener.LocalEndpoint).Port;
        _ = AcceptAsync();
    }

    public string Code { get; } = RandomNumberGenerator.GetString(Letters, 6);
    public int Port { get; }

    public void Dispose()
    {
        _stop.Cancel();
        _listener.Stop();
    }

    private async Task AcceptAsync()
    {
        try
        {
            while (!_stop.IsCancellationRequested)
            {
                var client = await _listener.AcceptTcpClientAsync(_stop.Token).ConfigureAwait(false);
                // Browsers open spare connections and leave them silent: each is answered on its own, with a time limit.
                if (_slots.Wait(0)) _ = AnswerAsync(client);
                else client.Dispose();
            }
        }
        catch (Exception ex) when (ex is OperationCanceledException or SocketException or ObjectDisposedException) { }
    }

    private async Task AnswerAsync(TcpClient client)
    {
        try
        {
            using var limit = new CancellationTokenSource(TimeSpan.FromSeconds(10));
            using var owned = client;
            var stream = client.GetStream();
            var head = await HeadAsync(stream, limit.Token).ConfigureAwait(false);
            var request = head?[0].Split(' ');
            if (request is null || request.Length < 2) return;

            Task Reply(string status, string html) => SendAsync(stream, status, html, limit.Token);

            if (request[1] != "/" + Code)
            {
                // A wrong guess at the code; browsers also ask for an icon.
                if (request[1] != "/favicon.ico" && Interlocked.Increment(ref _wrong) >= MaxWrong)
                {
                    Dispose();
                    _stopped?.Invoke();
                }
                await Reply("404 Not Found", Gone()).ConfigureAwait(false);
                return;
            }
            if (Volatile.Read(ref _done) != 0) { await Reply("410 Gone", Gone()).ConfigureAwait(false); return; }
            if (request[0] == "GET") { await Reply("200 OK", Form()).ConfigureAwait(false); return; }
            if (request[0] != "POST") { await Reply("405 Method Not Allowed", "").ConfigureAwait(false); return; }

            var header = head!.FirstOrDefault(h => h.StartsWith("content-length:", StringComparison.OrdinalIgnoreCase));
            if (!int.TryParse(header?[15..].Trim(), out var length) || length < 1 || length > MaxBody)
            {
                await Reply("413 Content Too Large", "").ConfigureAwait(false);
                return;
            }
            var body = new byte[length];
            await stream.ReadExactlyAsync(body, limit.Token).ConfigureAwait(false);
            var sent = Encoding.UTF8.GetString(body);
            if (Parse(sent) is not { } paired)
            {
                await Reply("200 OK", Form(Wanted, Values(sent))).ConfigureAwait(false);
                return;
            }
            if (Interlocked.Exchange(ref _done, 1) != 0) { await Reply("410 Gone", Gone()).ConfigureAwait(false); return; }
            await Reply("200 OK", Page($"<p>{Escape(L.T("Sent. Look at the screen with QuackTV."))}</p>")).ConfigureAwait(false);
            Dispose();
            _received(paired);
        }
        catch (Exception ex) when (ex is IOException or SocketException or OperationCanceledException or ObjectDisposedException) { }
        finally { _slots.Release(); }
    }

    /// <summary>The request line and headers, or null if there are too many of them or the connection ends first.</summary>
    private static async Task<string[]?> HeadAsync(Stream stream, CancellationToken cancel)
    {
        var head = new List<byte>();
        var one = new byte[1];
        var newlines = 0;
        while (newlines < 2)
        {
            if (head.Count >= MaxHead || await stream.ReadAsync(one, cancel).ConfigureAwait(false) == 0) return null;
            head.Add(one[0]);
            if (one[0] == '\n') newlines++;
            else if (one[0] != '\r') newlines = 0;
        }
        return Encoding.Latin1.GetString([.. head]).Trim().Split('\n', StringSplitOptions.TrimEntries);
    }

    private static async Task SendAsync(Stream stream, string status, string html, CancellationToken cancel)
    {
        var body = Encoding.UTF8.GetBytes(html);
        var head = $"HTTP/1.1 {status}\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: {body.Length}\r\n" +
                   "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\n" +
                   "Content-Security-Policy: frame-ancestors 'none'\r\nConnection: close\r\n\r\n";
        await stream.WriteAsync(Encoding.ASCII.GetBytes(head), cancel).ConfigureAwait(false);
        await stream.WriteAsync(body, cancel).ConfigureAwait(false);
        await stream.FlushAsync(cancel).ConfigureAwait(false);
    }

    private static string Escape(string text) => WebUtility.HtmlEncode(text);

    private static string Page(string content) =>
        $"<!doctype html><html lang=\"{Escape(L.Code)}\">" +
        "<meta charset=utf-8><meta name=viewport content=\"width=device-width,initial-scale=1\"><meta name=theme-color content=#101114><title>QuackTV</title>" +
        "<style>html{background:#101114;color:#F2F3F5;color-scheme:dark}body{font:17px/1.45 system-ui,sans-serif;max-width:30em;margin:auto;padding:1em}h1{font-size:1.3em;margin:.4em 0 .8em}p,fieldset,form>label{margin:0 0 1em;padding:1em;border:0;border-radius:12px;background:#1A1C21}fieldset{min-width:0}legend{float:left;padding:0;margin-bottom:.8em;font-weight:600}label{display:block;clear:both;color:#A0A5B1}label+label{margin-top:1em}input,button{font:inherit;box-sizing:border-box;width:100%;min-height:3em;border-radius:8px}input{margin-top:.3em;padding:.6em .8em;background:#101114;color:#F2F3F5;border:1px solid #757B88}button{border:0;background:#FFC83D;color:#101114;font-weight:600;cursor:pointer}:focus-visible{outline:3px solid #FFC83D;outline-offset:2px}[role=alert]{color:#FF8A80}</style>" +
        "<h1>QuackTV</h1>" + content;

    private static string Gone() => Page($"<p role=alert>{Escape(L.T("Code expired or wrong. Look at the screen with QuackTV."))}</p>");

    /// <param name="sent">Fills the fields again after a mistake, but nothing that can hold a password goes back over the network.</param>
    private static string Form(string problem = "", Dictionary<string, string>? sent = null)
    {
        static string Field(string name, string label, string type = "text", string mode = "text", string value = "", string more = "") =>
            $"<label>{Escape(label)}<input name={name} type={type} value=\"{Escape(value)}\"{more} inputmode={mode} autocapitalize=none autocorrect=off autocomplete=off spellcheck=false></label>";
        string Sent(string key) => sent?.GetValueOrDefault(key) ?? "";
        var server = Sent("server").Split('?')[0];
        if (server.Contains('@')) server = ""; // a pasted link can hold the login
        return Page(
            (problem.Length == 0 ? "" : $"<p role=alert>{Escape(problem)}</p>") +
            // The browser checks the link before sending, so a mistake in it does not lose it.
            "<form method=post>" + Field("link", L.T("M3U address"), "url", "url", more: $" pattern=\"[Hh][Tt][Tt][Pp][Ss]?://\\S+\" title=\"{Escape(Wanted)}\"") +
            $"<fieldset><legend>{Escape(L.T("Or an Xtream login:"))}</legend>" +
            Field("server", L.T("Server"), mode: "url", value: server) + Field("user", L.T("Username"), value: Sent("user")) + Field("password", L.T("Password"), "password") + "</fieldset>" +
            Field("name", L.T("Name (optional)"), value: Sent("name")) + $"<button>{Escape(L.T("Send"))}</button></form>");
    }

    private static Dictionary<string, string> Values(string body)
    {
        var values = new Dictionary<string, string>(StringComparer.Ordinal);
        foreach (var pair in body.Split('&'))
            if (pair.IndexOf('=') is > 0 and var at) values[pair[..at]] = WebUtility.UrlDecode(pair[(at + 1)..]);
        return values;
    }

    /// <summary>Only web addresses: nothing sent over the network may name a file or a share on this computer.</summary>
    public static Paired? Parse(string body)
    {
        var values = Values(body);
        string Value(string key) => values.GetValueOrDefault(key, "");

        var name = Value("name").Trim();
        var link = Value("link").Trim();
        if (link.Length > 0)
        {
            var web = (link.StartsWith("http://", StringComparison.OrdinalIgnoreCase) || link.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
                      && !link.Any(c => char.IsWhiteSpace(c) || char.IsControl(c)) && Uri.TryCreate(link, UriKind.Absolute, out _);
            return web ? new Paired(Link: link, Name: name) : null;
        }
        var (server, user, password) = (Value("server").Trim(), Value("user").Trim(), Value("password"));
        return XtreamAccount.From(server, user, password) is null ? null : new Paired(Server: server, User: user, Password: password, Name: name);
    }

    /// <summary>This computer's address on the home network, or null. Not a VPN or a virtual machine's adapter.</summary>
    public static string? LocalAddress()
    {
        var adapters = NetworkInterface.GetAllNetworkInterfaces()
            .Where(n => n.OperationalStatus == OperationalStatus.Up
                        && n.NetworkInterfaceType is not (NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel or NetworkInterfaceType.Ppp)
                        && !n.Description.Contains("Virtual", StringComparison.OrdinalIgnoreCase)
                        && !n.Description.Contains("VPN", StringComparison.OrdinalIgnoreCase));
        return adapters.Select(n => n.GetIPProperties())
            .Where(p => p.GatewayAddresses.Any(g => g.Address.AddressFamily == AddressFamily.InterNetwork && !g.Address.Equals(IPAddress.Any)))
            .SelectMany(p => p.UnicastAddresses)
            .FirstOrDefault(a => a.Address.AddressFamily == AddressFamily.InterNetwork)?.Address.ToString();
    }
}
