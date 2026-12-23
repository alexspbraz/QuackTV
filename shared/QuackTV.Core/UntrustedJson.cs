using System.Text.Json;

namespace QuackTV.Core;

/// <summary>
/// Reads JSON written by others. System.Text.Json accepts text that is not valid Unicode (a lone surrogate) and only
/// throws when it is read; here such text counts as missing.
/// </summary>
internal static class UntrustedJson
{
    /// <returns>Null when the element is not an object or has no such property.</returns>
    public static JsonElement? Property(JsonElement e, string name) =>
        // The lookup reads the names it passes, so a broken name beside the wanted one throws too.
        e.ValueKind == JsonValueKind.Object ? Try<JsonElement?>(() => e.TryGetProperty(name, out var v) ? v : null) : null;

    /// <returns>Null when the element is not usable text.</returns>
    public static string? String(JsonElement e) => e.ValueKind == JsonValueKind.String ? Try(e.GetString) : null;

    public static string? Name(JsonProperty property) => Try(() => property.Name);

    private static T? Try<T>(Func<T?> read)
    {
        try { return read(); }
        catch (InvalidOperationException) { return default; }
    }
}
