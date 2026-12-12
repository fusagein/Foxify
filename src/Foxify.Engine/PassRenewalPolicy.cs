using System;
namespace Foxify.Engine;
public static class PassRenewalPolicy
{
    public static TimeSpan UntilRenewal(long expiry, DateTimeOffset now, bool tun)
    {
        if (expiry <= 0) return TimeSpan.FromSeconds(360);
        var seconds = (double)expiry - now.ToUnixTimeSeconds() - (tun ? 0 : 120);
        return TimeSpan.FromSeconds(Math.Clamp(seconds, 5, 86400));
    }
    public static bool IsRejectedProxyPass(string message) =>
        message.Contains("outbound/http[proxy-out]", StringComparison.OrdinalIgnoreCase) &&
        message.Contains("unexpected status: 401", StringComparison.OrdinalIgnoreCase);
}
