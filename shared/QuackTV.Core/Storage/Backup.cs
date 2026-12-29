using System.Text.Json;
using System.Text.Json.Nodes;
using QuackTV.Core.Epg;
using QuackTV.Core.Localization;
using QuackTV.Core.Playlists;
using QuackTV.Core.Settings;

namespace QuackTV.Core.Storage;

/// <summary>
/// The user's setup as JSON, in the Android app's format (version 1) so a backup moves between both apps.
/// Channels and guides are downloaded again, so they are not included.
/// </summary>
public static class Backup
{
    private const int MaxLength = 8 * 1024 * 1024;

    public static string Export(Library library, AppSettings settings, bool includeAddresses)
    {
        var playlists = new JsonArray();
        foreach (var p in library.Playlists())
        {
            var entry = new JsonObject { ["name"] = p.Name, ["refreshHours"] = p.RefreshHours, ["epgHours"] = p.EpgHours };
            if (includeAddresses)
            {
                entry["source"] = p.Source;
                entry["epg"] = p.EpgOverride ?? "";
            }
            entry["favourites"] = Strings(library.FavouriteKeys(p.Id));
            entry["hidden"] = Strings(library.HiddenKeys(p.Id));
            entry["hiddenGroups"] = Strings(library.HiddenGroupNames(p.Id));
            entry["mappings"] = new JsonObject(library.ManualMappings(p.Id).Select(m => KeyValuePair.Create(m.Key, (JsonNode?)m.XmltvId)));
            entry["groupEdits"] = Edits(library.GroupEdits(p.Id));
            entry["channelEdits"] = Edits(library.ChannelEdits(p.Id));
            playlists.Add(entry);
        }
        var root = new JsonObject
        {
            ["version"] = 1,
            ["playlists"] = playlists,
            ["settings"] = new JsonObject
            {
                ["buffer"] = settings.BufferSeconds, ["reconnect"] = settings.AutoReconnect,
                ["switchVersions"] = settings.SwitchVersions,
                ["subtitleLanguage"] = settings.SubtitleLanguage, ["audioLanguage"] = settings.AudioLanguage, ["subtitleSize"] = settings.SubtitlePercent,
                ["light"] = settings.Theme == "Light", ["theme"] = settings.Theme, ["accent"] = settings.Accent, ["logos"] = settings.ShowLogos, ["posterGrid"] = settings.PosterGrid, ["sortByName"] = settings.SortByName,
                ["startOnLast"] = settings.PlayLastOnStart, ["guideOffset"] = settings.GuideOffsetHours,
                ["language"] = settings.Language == "System" ? "" : settings.Language,
            },
        };
        return root.ToJsonString(new JsonSerializerOptions { WriteIndented = true });

        static JsonArray Strings(IEnumerable<string> values) => new(values.Select(v => (JsonNode?)v).ToArray());
        static JsonArray Edits(IEnumerable<(string Source, string? Name, int? Kind)> edits) => new(edits.Select(e =>
            (JsonNode?)new JsonObject { ["source"] = e.Source, ["name"] = e.Name, ["kind"] = e.Kind }).ToArray());
    }

    /// <returns>The ids of the playlists added or updated.</returns>
    public static IReadOnlyList<long> Import(Library library, AppSettings settings, string json) =>
        Import(library, settings, json, out _, out _);

    /// <summary>
    /// Adds the playlists of a backup and applies its settings. The file is untrusted: only web addresses are added.
    /// A playlist already here (same address, or same name when the backup has no usable address) gets the
    /// backup's favourites, hidden items, guide choices and edits.
    /// </summary>
    /// <param name="updated">How many of the returned playlists were already here.</param>
    /// <param name="skipped">Entries with nothing to attach them to: no address, and no playlist of that name.</param>
    /// <returns>The ids of the playlists added or updated.</returns>
    public static IReadOnlyList<long> Import(Library library, AppSettings settings, string json, out int updated, out int skipped)
    {
        (updated, skipped) = (0, 0);
        var notBackup = new InvalidDataException(L.T("This is not a QuackTV backup."));
        if (json.Length > MaxLength) throw notBackup;
        JsonDocument document;
        try { document = JsonDocument.Parse(json); }
        catch (JsonException) { throw notBackup; }

        using (document)
        {
            var root = document.RootElement;
            if (root.ValueKind != JsonValueKind.Object || Number(root, "version") != 1
                || UntrustedJson.Property(root, "playlists") is not { ValueKind: JsonValueKind.Array } playlists) throw notBackup;

            var added = new List<long>();
            foreach (var entry in playlists.EnumerateArray().Where(e => e.ValueKind == JsonValueKind.Object).Take(100))
            {
                var source = Text(entry, "source") ?? "";
                var existing = Web(source)
                    ? library.Playlists().FirstOrDefault(p => p.Source == source)
                    // Two logins at one provider share its name: each entry takes the next one.
                    : library.Playlists().FirstOrDefault(p => !added.Contains(p.Id) && p.Name.Equals(Text(entry, "name"), StringComparison.OrdinalIgnoreCase));
                if (existing is null && !Web(source))
                {
                    skipped++;
                    continue;
                }
                long id;
                if (existing is not null)
                {
                    if (added.Contains(existing.Id)) continue; // two entries for one playlist: the first wins
                    id = existing.Id;
                    updated++;
                }
                else
                {
                    var name = Text(entry, "name") is { Length: > 0 } given ? given : new Uri(source).Host;
                    id = library.AddPlaylist(name, source, Math.Clamp(Number(entry, "refreshHours") ?? 24, 0, 168));
                    // Several guides, one a line. Only web addresses are taken; the text is kept as typed if all are.
                    var epg = Text(entry, "epg")?.Trim();
                    var guides = GuideList.Split(epg);
                    var web = guides.Where(Web).ToArray();
                    library.SetGuideSettings(id, web.Length == 0 ? null : web.Length == guides.Count ? epg : string.Join('\n', web), Math.Clamp(Number(entry, "epgHours") ?? 12, 0, 168));
                }

                // Android writes channel keys in lower case, this app in upper case.
                library.RestoreChoices(id, Strings(entry, "favourites").Select(k => k.ToUpperInvariant()),
                    Strings(entry, "hidden").Select(k => k.ToUpperInvariant()), Strings(entry, "hiddenGroups"), Mappings(entry),
                    Edits(entry, "groupEdits"), Edits(entry, "channelEdits").Select(e => e with { Source = e.Source.ToUpperInvariant() }));
                added.Add(id);
            }

            if (UntrustedJson.Property(root, "settings") is { ValueKind: JsonValueKind.Object } s) Apply(s, settings);
            return added;
        }
    }

    private static void Apply(JsonElement s, AppSettings settings)
    {
        if (Number(s, "buffer") is { } buffer) settings.BufferSeconds = Math.Clamp(buffer, 0, 60);
        if (Flag(s, "reconnect") is { } reconnect) settings.AutoReconnect = reconnect;
        if (Flag(s, "switchVersions") is { } switching) settings.SwitchVersions = switching;
        if (Text(s, "subtitleLanguage") is { } subtitles) settings.SubtitleLanguage = AppSettings.LanguageList(subtitles);
        if (Text(s, "audioLanguage") is { } audio) settings.AudioLanguage = AppSettings.LanguageList(audio);
        if (Number(s, "subtitleSize") is { } size) settings.SubtitlePercent = Math.Clamp(size, 50, 300);
        if (Flag(s, "light") is { } light) settings.Theme = light ? "Light" : "Dark";
        if (Text(s, "theme") is "Dark" or "Light" or "System") settings.Theme = Text(s, "theme")!; // older backups only have "light"
        if (Text(s, "accent") is { } accent && AppSettings.Accents.ContainsKey(accent)) settings.Accent = accent;
        if (Flag(s, "logos") is { } logos) settings.ShowLogos = logos;
        if (Flag(s, "posterGrid") is { } grid) settings.PosterGrid = grid;
        if (Flag(s, "sortByName") is { } byName) settings.SortByName = byName;
        if (Flag(s, "startOnLast") is { } last) settings.PlayLastOnStart = last;
        if (Number(s, "guideOffset") is { } offset) settings.GuideOffsetHours = Math.Clamp(offset, -12, 12);
        if (Text(s, "language") is { } language) settings.Language = language.Length == 0 ? "System" : language;
    }

    private static bool Web(string address) => PlaylistService.IsRemote(address) && Uri.TryCreate(address, UriKind.Absolute, out _)
        && !address.Any(char.IsControl);

    private static string? Text(JsonElement e, string name) =>
        UntrustedJson.Property(e, name) is { } v ? UntrustedJson.String(v) : null;

    private static int? Number(JsonElement e, string name) =>
        UntrustedJson.Property(e, name) is { ValueKind: JsonValueKind.Number } v && v.TryGetInt32(out var n) ? n : null;

    private static bool? Flag(JsonElement e, string name) =>
        UntrustedJson.Property(e, name) is { ValueKind: JsonValueKind.True or JsonValueKind.False } v ? v.GetBoolean() : null;

    private static IEnumerable<JsonElement> Items(JsonElement e, string name) =>
        UntrustedJson.Property(e, name) is { ValueKind: JsonValueKind.Array } list ? list.EnumerateArray() : [];

    private static IEnumerable<string> Strings(JsonElement e, string name) => Items(e, name).Select(UntrustedJson.String).OfType<string>();

    private static IEnumerable<(string Key, string XmltvId)> Mappings(JsonElement e)
    {
        if (UntrustedJson.Property(e, "mappings") is not { ValueKind: JsonValueKind.Object } mappings) yield break;
        foreach (var m in mappings.EnumerateObject())
            if (UntrustedJson.Name(m) is { } key && UntrustedJson.String(m.Value) is { } guide) yield return (key.ToUpperInvariant(), guide);
    }

    private static IEnumerable<(string Source, string? Name, int? Kind)> Edits(JsonElement e, string name)
    {
        foreach (var edit in Items(e, name))
            if (Text(edit, "source") is { } source)
                yield return (source, Text(edit, "name"), Number(edit, "kind") is >= 0 and <= 2 and var kind ? kind : null);
    }
}
