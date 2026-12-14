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
using System.Text.Json.Serialization;

namespace Foxify.Engine;

public enum ConnState { Disconnected, Connecting, Connected, Error }

public sealed class Settings
{
    // Once-only reset of experimental transport-derived network defaults from older builds.
    public int ConnectionSettingsVersion { get; set; }
    public string UserAgent { get; set; } = "MozillaVPN/2.24.0 (sys:windows 10.0)";
    public int Mtu { get; set; } = 1280;
    public string IpMode { get; set; } = "dual_stack";
    public int MixedPort { get; set; } = 1080;
    public bool FragmentOnDpi { get; set; }
    // Optional compatibility experiment; never route rejected UDP directly.
    public bool BlockQuic443 { get; set; }
    public bool TryAlternateEdges { get; set; } = true;
    public bool ConnectOnLaunch { get; set; }
    public bool TunEnabled { get; set; }
    public bool SetSystemProxy { get; set; } = true;
    public string LocalProxyUser { get; set; } = "";
    public string LocalProxyPassword { get; set; } = "";
    public string DnsProvider { get; set; } = "google";
    public string CustomDoh { get; set; } = "";
    /// <summary>
    /// Optional upstream proxy for the control plane only: <c>http://host:port</c>,
    /// <c>socks5://host:port</c>, or an empty string for direct.
    ///
    /// Mozilla answers an Iranian IP on vpn.mozilla.org with HTTP 451
    /// (<c>unavailable_in_region</c>) while the MASQUE edges are reachable directly. The
    /// Windows client used to disable the system proxy for control-plane traffic with no
    /// way to override it; this is that override. The tunnel itself never uses it.
    /// </summary>
    public string UpstreamProxy { get; set; } = "";
    public bool BypassLocalNetwork { get; set; } = true;
    /// <summary>Block all traffic except the proxy while the tunnel is up (Windows Firewall).</summary>
    public bool KillSwitch { get; set; }
    /// <summary>Reconnect when the local network comes back or the core dies unexpectedly.</summary>
    public bool AutoReconnect { get; set; } = true;
    public string Theme { get; set; } = "dark";
    public string FavoriteCountries { get; set; } = "";
    public string CountryCode { get; set; } = "REC";
    public string CityCode { get; set; } = "";
    public string ServerHost { get; set; } = "";
    public int ServerPort { get; set; }

    public Settings Clone() => (Settings)MemberwiseClone();
}

public sealed class AuthData
{
    public string AccessToken { get; set; } = "";
    public string RefreshToken { get; set; } = "";
    public long ExpiresAt { get; set; }
    public string Email { get; set; } = "";
    public string Uid { get; set; } = "";
    public bool Unlimited { get; set; }
    public long QuotaMax { get; set; }
    public long QuotaLeft { get; set; }
}

public sealed class VpnProtocol
{
    public string Name { get; set; } = "";
    public string Host { get; set; } = "";
    public int Port { get; set; }
}

public sealed class VpnServer
{
    public string Hostname { get; set; } = "";
    public int Port { get; set; }
    public bool Quarantined { get; set; }
    public List<VpnProtocol> Protocols { get; set; } = new();
}

public sealed class VpnCity
{
    public string Name { get; set; } = "";
    public string Code { get; set; } = "";
    public List<VpnServer> Servers { get; set; } = new();
}

public sealed class VpnCountry
{
    public string Name { get; set; } = "";
    public string Code { get; set; } = "";
    public List<VpnCity> Cities { get; set; } = new();
}

public sealed class Candidate
{
    public string Host { get; set; } = "";
    public int Port { get; set; }
    public string CountryCode { get; set; } = "";
    public string CountryName { get; set; } = "";
    public string CityCode { get; set; } = "";
    public string CityName { get; set; } = "";
}

public sealed class ProxyPass
{
    public string Token { get; set; } = "";
    public long ExpiresAt { get; set; }
}

public sealed class Entitlement
{
    public long MaxBytes { get; set; }
    public bool LimitedBandwidth { get; set; }
    public long QuotaRemaining { get; set; }
    public bool HasQuota { get; set; }
}

/// <summary>
/// Version of the running assembly, read from the file the build stamped rather than a
/// string typed into the diagnostics. The hardware literal "4.3.0" that used to be there
/// was wrong in every release after it and made bug reports ambiguous.
/// </summary>
public static class AppInfo
{
    public static string Version
    {
        get
        {
            var v = typeof(AppInfo).Assembly.GetName().Version;
            return v is null ? "unknown" : v.ToString(3);
        }
    }
}

public sealed class LogEntry
{
    public string Time { get; set; } = "";
    /// <summary>Full timestamp with the date, used by the export/copy paths.</summary>
    public string Timestamp { get; set; } = "";
    public string Level { get; set; } = "info";
    public string Message { get; set; } = "";
}

public sealed class TrafficSnapshot
{
    public long RxRate { get; set; }
    public long TxRate { get; set; }
    public long ConnectedSeconds { get; set; }
    public long TotalDownload { get; set; }
    public long TotalUpload { get; set; }
}

public sealed class ServerRow
{
    public string Id { get; set; } = "";
    public string Name { get; set; } = "";
    public string Sub { get; set; } = "";
    public string Code { get; set; } = "";
    public string Ping { get; set; } = "";
    public string CountryCode { get; set; } = "";
    public string CityCode { get; set; } = "";
    public bool IsAuto { get; set; }
    public bool IsCity { get; set; }
    public int Nodes { get; set; }
}

public sealed class VerificationRequiredException(string method) : Exception(
    method == "totp"
        ? "This account uses two-step authentication – enter the 6-digit code."
        : "Firefox sent a confirmation code to your e-mail – enter it to finish signing in.")
{
    public string Method { get; } = method;
}

public sealed class ApiException(string message, int status = 0, int errno = 0) : Exception(message)
{
    public int Status { get; } = status;
    public int Errno { get; } = errno;
}
