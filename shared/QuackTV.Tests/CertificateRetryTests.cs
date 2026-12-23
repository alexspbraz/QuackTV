using System.Net;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using QuackTV.Core.Settings;
using QuackTV.Core.ViewModels;

namespace QuackTV.Tests;

/// <summary>An http address that redirects to a server whose certificate nobody trusts.</summary>
[Collection("Memory and timing")]
public sealed class CertificateRetryTests : IDisposable
{
    private readonly TcpListener _http = new(IPAddress.Loopback, 0), _https = new(IPAddress.Loopback, 0);
    private readonly List<string> _asked = [];
    private int _secureRequests;

    public CertificateRetryTests()
    {
        _http.Start();
        _https.Start();
        _ = Redirect();
        _ = Secure();
    }

    public void Dispose()
    {
        _http.Stop();
        _https.Stop();
    }

    private static int Port(TcpListener server) => ((IPEndPoint)server.LocalEndpoint).Port;

    private async Task Redirect()
    {
        while (true)
        {
            try
            {
                using var client = await _http.AcceptTcpClientAsync();
                var buffer = new byte[4096];
                var request = Encoding.ASCII.GetString(buffer, 0, await client.GetStream().ReadAsync(buffer));
                lock (_asked) _asked.Add(request.Split(' ')[0] + (request.Contains("Authorization") ? " with login" : ""));
                await client.GetStream().WriteAsync(Encoding.ASCII.GetBytes(
                    $"HTTP/1.1 302 Found\r\nLocation: https://127.0.0.1:{Port(_https)}/live.ts\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"));
            }
            catch (IOException) { } // the client went away
            catch (Exception ex) when (ex is SocketException or ObjectDisposedException or InvalidOperationException) { return; }
        }
    }

    private async Task Secure()
    {
        using var key = RSA.Create(2048);
        using var made = new CertificateRequest("CN=127.0.0.1", key, HashAlgorithmName.SHA256, RSASignaturePadding.Pkcs1)
            .CreateSelfSigned(DateTimeOffset.UtcNow.AddDays(-1), DateTimeOffset.UtcNow.AddDays(1));
        using var certificate = X509CertificateLoader.LoadPkcs12(made.Export(X509ContentType.Pfx), null);
        while (true)
        {
            try
            {
                using var client = await _https.AcceptTcpClientAsync();
                using var tls = new SslStream(client.GetStream());
                await tls.AuthenticateAsServerAsync(certificate);
                if (await tls.ReadAsync(new byte[4096]) > 0) Interlocked.Increment(ref _secureRequests);
            }
            catch (Exception ex) when (ex is IOException or System.Security.Authentication.AuthenticationException) { } // refused, as it should be
            catch (Exception ex) when (ex is SocketException or ObjectDisposedException or InvalidOperationException) { return; }
        }
    }

    [Fact]
    public async Task A_refused_certificate_is_tried_once_more_after_windows_met_the_server_and_never_accepted()
    {
        TestPlatform.Turns = new object();
        PlayerViewModel player;
        try
        {
            player = new PlayerViewModel(() => 0, new AppSettings(), () => { }, () => { })
            {
                EngineOverrides = new Dictionary<string, string> { ["vo"] = "null", ["ao"] = "null" },
            };
        }
        finally { TestPlatform.Turns = null; }
        using (player)
        {
            player.OpenAddress($"http://me:secret@127.0.0.1:{Port(_http)}/live.ts");

            for (var i = 0; i < 300 && !player.Status.Contains("certificate was refused"); i++) await Task.Delay(100);

            Assert.Contains("certificate was refused", player.Status);
            await Task.Delay(1500); // and it stays at that
            lock (_asked) Assert.Equal(["GET", "HEAD", "GET"], _asked.Select(a => a.Split(' ')[0]));
            lock (_asked) Assert.DoesNotContain("HEAD with login", _asked);
            Assert.Equal(0, _secureRequests);
        }
    }
}
