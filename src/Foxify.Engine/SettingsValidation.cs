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
    /// <summary>
    /// Parses an upstream proxy address. Returns true for empty text (direct), or for
    /// <c>http://host:port</c> / <c>socks5://host:port</c> / bare <c>host:port</c>.
    /// </summary>
    public static bool TryUpstreamProxy(string? text, out Uri? uri)
    {
        uri = null;
        if (string.IsNullOrWhiteSpace(text)) return true;
        var raw = text.Trim();
        if (!raw.Contains("://")) raw = "http://" + raw;
        if (!Uri.TryCreate(raw, UriKind.Absolute, out var parsed)) return false;
        if (parsed.Scheme is not ("http" or "https" or "socks5")) return false;
        if (string.IsNullOrEmpty(parsed.Host)) return false;
        if (parsed.Port is < 1 or > 65535) return false;
        if (!string.IsNullOrEmpty(parsed.UserInfo) || !string.IsNullOrEmpty(parsed.Query)) return false;
        uri = parsed;
        return true;
    }
    public static bool ValidUpstreamProxy(string? text) => TryUpstreamProxy(text, out _);
    public static bool HasSystemProxyAuthConflict(Settings s) => s.SetSystemProxy && !string.IsNullOrEmpty(s.LocalProxyUser);
    public static bool IncompleteProxyAuth(Settings s) => (s.LocalProxyUser.Length == 0) != (s.LocalProxyPassword.Length == 0);
}
