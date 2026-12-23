using QuackTV.Core.Settings;
using QuackTV.Core.Storage;

namespace QuackTV.Tests;

public sealed class ThemeTests : IDisposable
{
    private readonly string _dir = Directory.CreateTempSubdirectory("quacktv-theme-").FullName;

    public void Dispose() => TestFolder.Delete(_dir);

    [Fact]
    public void Theme_and_accent_survive_a_backup_and_unknown_values_are_ignored()
    {
        var library = new Library(Path.Combine(_dir, "t.db"));
        var json = Backup.Export(library, new AppSettings { Theme = "System", Accent = "Teal" }, includeAddresses: false);
        var restored = new AppSettings();
        Backup.Import(library, restored, json);
        Assert.Equal(("System", "Teal"), (restored.Theme, restored.Accent));

        Backup.Import(library, restored, """{"version":1,"playlists":[],"settings":{"light":true,"theme":"Neon","accent":"Mud"}}""");
        Assert.Equal(("Light", "Teal"), (restored.Theme, restored.Accent));
    }
}
