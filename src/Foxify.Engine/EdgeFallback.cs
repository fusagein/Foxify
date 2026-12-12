using System;
using System.Collections.Generic;
using System.Linq;
using System.Threading.Tasks;

namespace Foxify.Engine;

/// <summary>Bounded sequential attempts, limited to candidates selected by the directory.</summary>
public static class EdgeFallback
{
    public static async Task<(Candidate Candidate, string Result)> TryAsync(
        IReadOnlyList<Candidate> candidates, bool enabled,
        Func<Candidate, Task<string?>> attempt, Action checkCancelled, Action<Candidate, int>? failed = null)
    {
        var count = Math.Min(candidates.Count, enabled ? 3 : 1);
        if (count == 0) throw new InvalidOperationException("No usable Mozilla server in this location.");
        for (var i = 0; i < count; i++)
        {
            checkCancelled();
            var result = await attempt(candidates[i]).ConfigureAwait(false);
            checkCancelled();
            if (result is not null) return (candidates[i], result);
            failed?.Invoke(candidates[i], i + 1);
        }
        throw new InvalidOperationException("Unable to verify the selected Mozilla proxy candidates. See Activity.");
    }
}
