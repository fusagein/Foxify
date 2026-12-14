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
using System.Net.Http;
using System.Threading;
using System.Threading.Tasks;
namespace Foxify.Engine;
public static class PassRenewalRecovery
{
    public static TimeSpan RetryDelay(int failures, Exception error)
    {
        var seconds = Math.Min(60, 5 * (1 << Math.Min(Math.Max(failures - 1, 0), 4)));
        if (error is GuardianRequestException { Status: 429 } limited)
            seconds = (int)Math.Clamp(limited.RetryAfter?.TotalSeconds ?? 60, 60, 600);
        return TimeSpan.FromSeconds(seconds);
    }
    public static bool IsPermanent(Exception error) => error is AccountSessionException or GuardianAuthorizationException;
    public static string SafeReason(Exception error)
    {
        if (error is GuardianRequestException g) return $"Guardian returned HTTP {g.Status}.";
        if (error is HttpRequestException h) return $"Network request failed ({h.HttpRequestError}).";
        if (error is TimeoutException or TaskCanceledException) return "The request timed out.";
        if (error is AccountSessionException) return "Firefox Account session expired or was revoked; sign in again.";
        if (error is GuardianAuthorizationException) return "Guardian rejected the account; sign in again or check account eligibility.";
        return "The proxy renewal or verification failed.";
    }
    public static async Task<T> RunAsync<T>(Func<CancellationToken, Task<T>> fetch, Func<T, CancellationToken, Task> apply,
        Action<Exception, int, TimeSpan> onRetry, Func<TimeSpan, CancellationToken, Task>? delay, CancellationToken ct)
    {
        int failures = 0;
        delay ??= (time, token) => Task.Delay(time, token);
        while (true)
        {
            ct.ThrowIfCancellationRequested();
            try { var value = await fetch(ct); ct.ThrowIfCancellationRequested(); await apply(value, ct); ct.ThrowIfCancellationRequested(); return value; }
            catch (OperationCanceledException) when (ct.IsCancellationRequested) { throw; }
            catch (Exception ex) when (!IsPermanent(ex))
            {
                ct.ThrowIfCancellationRequested(); var backoff = RetryDelay(++failures, ex);
                onRetry(ex, failures, backoff); await delay(backoff, ct);
            }
        }
    }
}
public sealed class AccountSessionException(string message) : Exception(message);
public sealed class GuardianAuthorizationException(string message) : Exception(message);
public sealed class GuardianRequestException(string message, int status, TimeSpan? retryAfter = null) : Exception(message)
{
    public int Status { get; } = status;
    public TimeSpan? RetryAfter { get; } = retryAfter;
}
