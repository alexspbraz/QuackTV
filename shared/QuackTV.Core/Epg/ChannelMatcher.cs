using System.Text;
using System.Text.RegularExpressions;

namespace QuackTV.Core.Epg;

public sealed record MatchChannel(string Key, string? TvgId, string? TvgName, string Name);

/// <summary>Pairs playlist channels with guide channels: exact tvg-id first, then the cleaned-up name.</summary>
public static partial class ChannelMatcher
{
    private static readonly HashSet<string> Quality =
        ["hd", "fhd", "uhd", "sd", "4k", "hevc", "h264", "h265", "raw", "fullhd", "1080p", "720p", "576p", "480p"];

    /// <returns>Channel key to guide channel id, only for channels that matched.</returns>
    public static Dictionary<string, string> Match(IEnumerable<MatchChannel> channels, IEnumerable<EpgChannel> guide)
    {
        var byId = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        var byName = new Dictionary<string, List<string>>();
        foreach (var g in guide)
        {
            byId.TryAdd(g.Id, g.Id);
            foreach (var name in g.Names.Select(Clean).Where(n => n.Length > 0).Distinct())
            {
                if (!byName.TryGetValue(name, out var ids)) byName[name] = ids = [];
                ids.Add(g.Id);
            }
        }

        var result = new Dictionary<string, string>();
        foreach (var c in channels)
        {
            var id = c.TvgId is not null && byId.TryGetValue(c.TvgId, out var exact) ? exact
                : ByName(c.TvgName, c.TvgId, byName) ?? ByName(c.Name, c.TvgId, byName);
            if (id is not null) result[c.Key] = id;
        }
        return result;
    }

    private static string? ByName(string? name, string? tvgId, Dictionary<string, List<string>> byName)
    {
        if (name is null || !byName.TryGetValue(Clean(name), out var candidates)) return null;
        var country = Country(tvgId);
        if (country is null) return candidates[0];
        // Namesakes in other countries have other schedules.
        return candidates.FirstOrDefault(id => Country(id) == country) ?? candidates.FirstOrDefault(id => Country(id) is null);
    }

    private static string? Country(string? id) =>
        id is { Length: > 3 } && id[^3] == '.' && char.IsAsciiLetter(id[^2]) && char.IsAsciiLetter(id[^1])
            ? id[^2..].ToLowerInvariant() : null;

    /// <summary>
    /// Says which names are one channel in different qualities: "TVI", "TVI HD" and "TVI 4K" share a key. A country
    /// prefix stays in it, so "PT: Sports 1" is not "UK: Sports 1". Rank is the order to try them in: HD first, then
    /// untagged, SD, and 4K last because it needs the most from the connection. Word is what to search for.
    /// </summary>
    public static (string Key, int Rank, string Word) Version(string name)
    {
        // Unlike Clean, brackets only separate here: "(UK)" or "(+1)" makes it another channel.
        var text = TextFold.Fold(name).Trim();
        var prefix = Prefix().Match(text).Value;
        var tokens = Separators().Split(text[prefix.Length..].Replace("+", " plus ")).Where(t => t.Length > 0 && t is not ("backup" or "geo")).ToList();
        var rest = tokens.Where(t => !Quality.Contains(t)).ToList();
        var rank = tokens.Any(t => t is "4k" or "uhd") ? 3
            : tokens.Any(t => t is "sd" or "576p" or "480p") ? 2
            : tokens.Any(t => t is "hd" or "fhd" or "fullhd" or "1080p" or "720p") ? 0 : 1;
        var country = string.Concat(prefix.Where(char.IsLetter));
        return (rest.Count == 0 ? "" : country + ":" + string.Concat(rest), rank,
            rest.Where(t => t != "plus").MaxBy(t => t.Length) ?? "");
    }

    /// <summary>"PT: SIC Notícias FHD [Geo]" becomes "sicnoticias".</summary>
    private static string Clean(string name)
    {
        var text = Prefix().Replace(Bracketed().Replace(TextFold.Fold(name), " ").Trim(), "");
        var result = new StringBuilder();
        // "+1" is a different schedule, not a quality tag, so the plus survives.
        foreach (var token in Separators().Split(text.Replace("+", " plus ")))
            if (!Quality.Contains(token)) result.Append(token);
        return result.ToString();
    }

    [GeneratedRegex(@"\[[^\]]*\]|\([^)]*\)")]
    private static partial Regex Bracketed();

    // "uk:", "|us|", "pt - "
    [GeneratedRegex(@"^(\|[a-z]{2,3}\|\s*|[a-z]{2,3}\s*[:|]\s*|[a-z]{2}\s+-\s+)")]
    private static partial Regex Prefix();

    [GeneratedRegex(@"[^\p{L}\p{Nd}]+")]
    private static partial Regex Separators();
}
