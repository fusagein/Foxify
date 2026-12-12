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
