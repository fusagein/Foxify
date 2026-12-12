using System;
namespace Foxify.Engine;
public static class SettingsValidation
{
    // Accept ordinary, Persian and Arabic-Indic numerals, but never signs,
    // punctuation, empty text or values outside the supported core ranges.
    public static bool TryInteger(string? text, int min, int max, out int value)
    {
        value = 0;
        if (string.IsNullOrWhiteSpace(text)) return false;
        long n = 0;
        foreach (var c in text.Trim())
        {
            int digit = c >= '0' && c <= '9' ? c - '0' :
                c >= '\u06f0' && c <= '\u06f9' ? c - '\u06f0' :
                c >= '\u0660' && c <= '\u0669' ? c - '\u0660' : -1;
            if (digit < 0) return false;
            n = n * 10 + digit;
            if (n > max) return false;
        }
        if (n < min) return false;
        value = (int)n;
        return true;
    }
    public static bool ValidDoh(string value) => string.IsNullOrEmpty(value) ||
        (Uri.TryCreate(value, UriKind.Absolute, out var uri) && uri.Scheme == Uri.UriSchemeHttps &&
         !string.IsNullOrEmpty(uri.Host) && string.IsNullOrEmpty(uri.UserInfo) &&
         string.IsNullOrEmpty(uri.Query) && string.IsNullOrEmpty(uri.Fragment));
    public static bool HasSystemProxyAuthConflict(Settings s) => s.SetSystemProxy && !string.IsNullOrEmpty(s.LocalProxyUser);
    public static bool IncompleteProxyAuth(Settings s) => (s.LocalProxyUser.Length == 0) != (s.LocalProxyPassword.Length == 0);
}
