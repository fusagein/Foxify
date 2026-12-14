// Foxify — a client for the Firefox VPN network.
// Copyright (C) 2026 fusagein
//
// This program is free software: you can redistribute it and/or modify it under the
// terms of the GNU General Public License as published by the Free Software Foundation,
// either version 3 of the License, or (at your option) any later version.
//
// This program is distributed in the hope that it will be useful, but WITHOUT ANY
// WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
// PARTICULAR PURPOSE. See the GNU General Public License for more details.
//
// You should have received a copy of the GNU General Public License along with this
// program. If not, see <https://www.gnu.org/licenses/>.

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
