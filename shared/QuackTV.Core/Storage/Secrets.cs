using System.Security.Cryptography;
using System.Text;

namespace QuackTV.Core.Storage;

/// <summary>Encrypts playlist and guide addresses, which often embed the account password.</summary>
internal sealed class Secrets
{
    // DPAPI, current user.
    public string Protect(string text) =>
        Convert.ToBase64String(ProtectedData.Protect(Encoding.UTF8.GetBytes(text), null, DataProtectionScope.CurrentUser));

    /// <returns>Empty when the value was encrypted elsewhere: the user has to enter the address again.</returns>
    public string Reveal(string stored)
    {
        try
        {
            return Encoding.UTF8.GetString(ProtectedData.Unprotect(Convert.FromBase64String(stored), null, DataProtectionScope.CurrentUser));
        }
        catch (Exception ex) when (ex is CryptographicException or FormatException)
        {
            return "";
        }
    }
}
