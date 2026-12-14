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

using System.Text.RegularExpressions;
namespace Foxify.Engine;

public static class LogSeverity
{
    // Match the structured sing-box level token, not words in domains or error descriptions.
    private static readonly Regex CoreLevel = new(@"(?:^|\s)(TRACE|DEBUG|INFO|WARN|WARNING|ERROR|FATAL|PANIC)(?=\s|:|$)", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant | RegexOptions.Compiled);
    public static string FromCoreLine(string line)
    {
        var clean = Regex.Replace(line, @"\x1B\[[0-?]*[ -/]*[@-~]", "");
        var match = CoreLevel.Match(clean);
        return match.Success ? match.Groups[1].Value.ToUpperInvariant() switch
        {
            "WARN" or "WARNING" => "warn", "ERROR" or "FATAL" or "PANIC" => "error", _ => "info"
        } : "info";
    }
}
