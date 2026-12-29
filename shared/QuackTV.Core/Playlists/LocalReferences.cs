using System.Text;
using System.Text.RegularExpressions;

namespace QuackTV.Core.Playlists;

/// <summary>
/// Files that name more files, which the engine opens without asking <see cref="UrlPolicy"/>. A downloaded one may name
/// a share, and Windows would sign in to it, so they are followed only when everything they name is on this computer.
/// </summary>
public static partial class LocalReferences
{
    private const int MaxText = 8 * 1024 * 1024, MaxFiles = 20_000;

    /// <summary>"C:\..." or "C:/...", also after "file:" or "file:///".</summary>
    [GeneratedRegex(@"^(file:(///)?)?[a-z]:[\\/]", RegexOptions.IgnoreCase)]
    private static partial Regex Drive();

    [GeneratedRegex("""URI=("[^"]*"|[^,]*)""", RegexOptions.IgnoreCase)]
    private static partial Regex UriAttribute();

    [GeneratedRegex("""(?<=^|[\r\n])[ \t]*FILE\s*("[^"\r\n]*|\S*)""", RegexOptions.IgnoreCase)]
    private static partial Regex CueFile();

    /// <summary>A saved HLS stream with all its parts on this computer.</summary>
    public static bool IsLocalHls(string address)
    {
        var path = PathOf(address);
        return Start(path).StartsWith("#EXTM3U", StringComparison.Ordinal) && StaysHere(path, []);
    }

    /// <summary>
    /// A video file with VobSub subtitles beside it: the engine opens the .sub itself. Only for real video
    /// containers, which name no other files; a list disguised as one does not start like this.
    /// </summary>
    public static bool HasVobSub(string address)
    {
        var path = PathOf(address);
        if (!HasIdx(path)) return false;
        var start = Start(path);
        return start.StartsWith("\u001aE\u00df\u00a3", StringComparison.Ordinal) // Matroska, WebM
            || start.StartsWith("RIFF", StringComparison.Ordinal) // AVI
            || start.StartsWith("0&\u00b2u", StringComparison.Ordinal) // WMV
            || start.Length > 188 && start[0] == 'G' && start[188] == 'G' // MPEG-TS
            || start.StartsWith("\0\0\u0001\u00ba", StringComparison.Ordinal) // MPEG
            || start.Length > 8 && start.AsSpan(4, 4).SequenceEqual("ftyp"); // MP4
    }

    // "Film.idx" and, as the engine also loads them, "Film.en.idx".
    private static bool HasIdx(string path)
    {
        try
        {
            var name = Path.GetFileNameWithoutExtension(path);
            return Directory.EnumerateFiles(Path.GetDirectoryName(path) is { Length: > 0 } folder ? folder : ".")
                .Select(Path.GetFileName)
                .Any(f => f!.EndsWith(".idx", StringComparison.OrdinalIgnoreCase) && f.StartsWith(name + ".", StringComparison.OrdinalIgnoreCase));
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException or ArgumentException) { return false; }
    }

    // Any part may be a playlist itself, so each one is looked at.
    private static bool StaysHere(string path, HashSet<string> seen)
    {
        if (!seen.Add(path)) return true;
        if (seen.Count > MaxFiles) return false;
        if (!Start(path).StartsWith("#EXTM3U", StringComparison.Ordinal)) return true;
        if (Read(path) is not { } text) return false;
        foreach (var line in text.Split('\n', '\r').Select(l => l.Trim()).Where(l => l.Length > 0))
            foreach (var name in line[0] != '#' ? [line] : UriAttribute().Matches(line).Select(m => m.Groups[1].Value.Trim('"')))
                if (!IsHere(name) || !StaysHere(Path.Combine(Path.GetDirectoryName(path)!, PathOf(name)), seen)) return false;
        return true;
    }

    /// <summary>One of mpv's own lists of files (EDL), or a cue sheet with a track elsewhere. mpv knows both by their first line.</summary>
    public static bool LeadsAway(string address) => LeadsAway(address, depth: 0);

    private static bool LeadsAway(string address, int depth)
    {
        var path = PathOf(address);
        var start = Start(path).TrimStart('\u00EF', '\u00BB', '\u00BF', ' ', '\t', '\r', '\n');
        if (start.StartsWith("# mpv EDL", StringComparison.OrdinalIgnoreCase) || start.StartsWith("mplayer EDL", StringComparison.OrdinalIgnoreCase)) return true;
        if (!path.EndsWith(".cue", StringComparison.OrdinalIgnoreCase)
            && !CueWords.Any(word => start.StartsWith(word, StringComparison.OrdinalIgnoreCase))) return false;
        if (depth == 4 || Read(path) is not { } text) return true;
        // A track may be a list itself.
        return CueFile().Matches(text).Select(m => m.Groups[1].Value.Trim('"'))
            .Any(name => !IsHere(name) || LeadsAway(Path.Combine(Path.GetDirectoryName(path) ?? "", PathOf(name)), depth + 1));
    }

    private static readonly string[] CueWords =
        ["CATALOG", "CDTEXTFILE", "FILE", "FLAGS", "INDEX", "ISRC", "PERFORMER", "POSTGAP", "PREGAP", "REM", "SONGWRITER", "TITLE", "TRACK"];

    // Relative, or with a drive letter. "\\server", "//server" and every address with a scheme are not.
    private static bool IsHere(string name) => Drive().IsMatch(name) || !name.Contains(':') && name.Length > 0 && name[0] is not ('\\' or '/');

    private static string PathOf(string address) =>
        !address.StartsWith("file:", StringComparison.OrdinalIgnoreCase) ? address
        : address.StartsWith("file://", StringComparison.OrdinalIgnoreCase) && Uri.TryCreate(address, UriKind.Absolute, out var uri) ? uri.LocalPath
        : address[5..];

    private static string Start(string path)
    {
        try
        {
            using var file = File.OpenRead(path);
            var start = new byte[1024];
            return Encoding.Latin1.GetString(start, 0, file.ReadAtLeast(start, start.Length, throwOnEndOfStream: false));
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException or ArgumentException or NotSupportedException) { return ""; }
    }

    /// <returns>Null for what cannot be judged: too long, unreadable, or in two bytes a letter.</returns>
    private static string? Read(string path)
    {
        try
        {
            if (new FileInfo(path).Length > MaxText) return null;
            var text = File.ReadAllText(path, new UTF8Encoding(false));
            return text.Contains('\0') ? null : text;
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException) { return null; }
    }
}
