using System;
using System.Collections.Generic;
using System.Linq;
namespace Foxify.Engine;
public static class FavoriteLocations
{
    public static bool Contains(string saved, string code) => Parse(saved).Contains(code.Trim().ToUpperInvariant());
    public static string Toggle(string saved, string code)
    {
        code = code.Trim().ToUpperInvariant();
        if (code.Length is < 2 or > 3 || !code.All(c => c >= 'A' && c <= 'Z') || code == "REC") return saved;
        var set = Parse(saved);
        if (!set.Add(code)) set.Remove(code);
        return string.Join(",", set.OrderBy(x => x, StringComparer.Ordinal));
    }
    private static HashSet<string> Parse(string saved) => new((saved ?? "").Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries).Select(x => x.ToUpperInvariant()), StringComparer.Ordinal);
}
