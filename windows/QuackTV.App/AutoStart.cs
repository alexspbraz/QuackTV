using Microsoft.Win32;

namespace QuackTV.App;

/// <summary>
/// Whether Windows opens QuackTV at sign-in. The registry entry is the only record: it is not a setting, so that
/// restoring a backup can never switch it on.
/// </summary>
public static class AutoStart
{
    private const string Run = @"Software\Microsoft\Windows\CurrentVersion\Run", Name = "QuackTV";

    public static bool Enabled
    {
        get
        {
            using var key = Registry.CurrentUser.OpenSubKey(Run);
            return key?.GetValue(Name) is not null;
        }
        set
        {
            using var key = Registry.CurrentUser.CreateSubKey(Run);
            if (value) key.SetValue(Name, $"\"{Environment.ProcessPath}\""); // rewritten on every save, so a moved copy is found
            else key.DeleteValue(Name, throwOnMissingValue: false);
        }
    }
}
