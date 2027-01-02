using QuackTV.Core.Playlists;

namespace QuackTV.Core.Playback;

/// <summary>mpv does not reconnect a live stream by itself; this decides whether and when to load it again.</summary>
public sealed class ReconnectPolicy
{
    private static readonly int[] DelaySeconds = [1, 2, 4, 8, 8];
    private static readonly TimeSpan StableAfter = TimeSpan.FromMinutes(2);
    private static readonly string[] Recordings = [".mp4", ".mkv", ".avi", ".mov", ".webm", ".wmv", ".flv", ".mpg", ".mpeg", ".m4v", ".mp3"];
    private DateTimeOffset? _playingSince;

    /// <summary>A stream that never opened is tried once more; one that played and dropped gets every attempt.</summary>
    public int Limit => Played ? DelaySeconds.Length : 1;
    /// <summary>The picked stream has opened at least once.</summary>
    public bool Played { get; private set; }
    public int Attempt { get; private set; }

    /// <param name="failed">True for an error, false for a normal end of stream.</param>
    /// <param name="kind">What the playlist says it is; the address decides only for the rest.</param>
    public static bool Applies(string url, bool failed, ChannelKind? kind = null)
    {
        var sep = url.IndexOf("://", StringComparison.Ordinal);
        if (sep < 0 || url.StartsWith("file:", StringComparison.OrdinalIgnoreCase)) return false;
        // A live channel has no real end. A film does: do not start it over when it finishes.
        var path = url.Split('?', '#')[0];
        return failed || kind == ChannelKind.Live
            || kind != ChannelKind.Vod && !Recordings.Any(e => path.EndsWith(e, StringComparison.OrdinalIgnoreCase));
    }

    private int _late;

    /// <summary>After giving up: a channel refused for a few minutes comes back without anyone pressing anything.</summary>
    /// <returns>30 seconds, for ten minutes, then null.</returns>
    public TimeSpan? Later() => _late++ < 20 ? TimeSpan.FromSeconds(30) : null;

    /// <summary>For a channel the user picked.</summary>
    public void Reset()
    {
        Attempt = 0;
        _late = 0;
        Played = false;
        _playingSince = null;
    }

    public void Playing(DateTimeOffset now) => (Played, _playingSince) = (true, _playingSince ?? now);

    /// <returns>How long to wait before the next attempt, or null to give up.</returns>
    public TimeSpan? Next(DateTimeOffset now)
    {
        // Only a stream that held for two minutes starts over: one that keeps dying sooner is given up.
        if (_playingSince is { } since && now - since >= StableAfter) (Attempt, _late) = (0, 0);
        _playingSince = null;
        return Attempt < Limit ? TimeSpan.FromSeconds(DelaySeconds[Attempt++]) : null;
    }
}

/// <summary>
/// When a channel that cannot be fetched may download its playlist again: at once, and once more five minutes later in
/// case the list was mended meanwhile. The same choice of the user's gets no more for an hour, and a new choice waits a
/// quarter of an hour: with the network or the provider down everything fails, and downloading over and over can get an
/// account blocked.
/// </summary>
public sealed class RefreshBudget
{
    private readonly Dictionary<long, (int Choice, DateTimeOffset Last, bool Again)> _spent = [];

    public bool Allow(long playlistId, int choice, DateTimeOffset now)
    {
        var known = _spent.TryGetValue(playlistId, out var s);
        var since = known ? now - s.Last : TimeSpan.MaxValue;
        if (known && s.Choice == choice && since < TimeSpan.FromHours(1))
        {
            if (s.Again || since < TimeSpan.FromMinutes(5)) return false;
            _spent[playlistId] = (choice, now, true);
            return true;
        }
        if (since < TimeSpan.FromMinutes(15)) return false;
        _spent[playlistId] = (choice, now, false);
        return true;
    }
}
