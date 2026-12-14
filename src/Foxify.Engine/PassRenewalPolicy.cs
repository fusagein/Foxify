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
