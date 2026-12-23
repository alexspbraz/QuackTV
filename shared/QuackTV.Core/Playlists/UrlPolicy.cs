using System.Text.RegularExpressions;

namespace QuackTV.Core.Playlists;

/// <summary>Where an address came from, which decides how far it is trusted.</summary>
public enum UrlSource { Typed, LocalPlaylist, RemotePlaylist }

/// <summary>Gate for every address handed to the player: mpv also understands edl://, lavfi://, memory:// and friends.</summary>
public static partial class UrlPolicy
{
    private static readonly HashSet<string> Network = new(StringComparer.OrdinalIgnoreCase)
        { "http", "https", "rtsp", "rtmp", "rtmps", "udp", "rtp", "mms" };

    /// <summary>"C:\..." or "file:///C:/...": a drive letter, so never a UNC share (which leaks Windows credentials).</summary>
    [GeneratedRegex(@"^(file:///)?[a-z]:[\\/]", RegexOptions.IgnoreCase)]
    private static partial Regex DrivePath();

    /// <summary>"/..." or "file:///...": one leading slash, so never "//server/share".</summary>

    public static bool IsAllowed(string? url, UrlSource source = UrlSource.Typed)
    {
        if (string.IsNullOrWhiteSpace(url) || url.Any(char.IsControl)) return false;
        var sep = url.IndexOf("://", StringComparison.Ordinal);
        if (sep >= 0)
        {
            var scheme = url[..sep];
            if (Network.Contains(scheme)) return url.Length > sep + 3;
            if (!scheme.Equals("file", StringComparison.OrdinalIgnoreCase)) return false;
        }
        return source switch
        {
            UrlSource.Typed => sep >= 0 || Path.IsPathFullyQualified(url),
            UrlSource.LocalPlaylist => DrivePath().IsMatch(url),
            _ => false,
        };
    }

    /// <summary>A file on this computer, of the two kinds <see cref="IsAllowed"/> lets through.</summary>
    public static bool IsLocal(string url) => !url.Contains("://") || url.StartsWith("file://", StringComparison.OrdinalIgnoreCase);
}
