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
using System.Diagnostics;
using System.Net;
using System.Net.Http;
using System.Net.Sockets;
using System.Text.Json;
using System.Threading.Tasks;
using Microsoft.Win32;

namespace Foxify.Engine;

/// <summary>Windows system-proxy control (registry + WinINet refresh).</summary>
public static class SystemProxy
{
    private const string Key = @"Software\Microsoft\Windows\CurrentVersion\Internet Settings";

    public static bool Enabled
    {
        get
        {
            if (!OperatingSystem.IsWindows()) return false;
            try
            {
                using var k = Registry.CurrentUser.OpenSubKey(Key);
                return k?.GetValue("ProxyEnable") is int i && i != 0;
            }
            catch { return false; }
        }
    }

    public static void Set(int port)
    {
        if (!OperatingSystem.IsWindows()) return;
        try
        {
            using var k = Registry.CurrentUser.CreateSubKey(Key, true);
            k?.SetValue("ProxyEnable", 1, RegistryValueKind.DWord);
            k?.SetValue("ProxyServer", $"127.0.0.1:{port}", RegistryValueKind.String);
            k?.SetValue("ProxyOverride", "localhost;127.*;10.*;172.16.*;192.168.*;<local>", RegistryValueKind.String);
            Refresh();
        }
        catch { }
    }

    public static void Clear()
    {
        if (!OperatingSystem.IsWindows()) return;
        try
        {
            using var k = Registry.CurrentUser.CreateSubKey(Key, true);
            k?.SetValue("ProxyEnable", 0, RegistryValueKind.DWord);
            Refresh();
        }
        catch { }
    }

    private static void Refresh()
    {
        // WinINet option flags: INTERNET_OPTION_SETTINGS_CHANGED (39), REFRESH (37)
        try { Native.InternetSetOption(IntPtr.Zero, 39, IntPtr.Zero, 0); } catch { }
        try { Native.InternetSetOption(IntPtr.Zero, 37, IntPtr.Zero, 0); } catch { }
    }

    private static class Native
    {
        [System.Runtime.InteropServices.DllImport("wininet.dll", SetLastError = true)]
        internal static extern bool InternetSetOption(IntPtr hInternet, int dwOption, IntPtr lpBuffer, int dwBufferLength);
    }
}

public static class ExitIpService
{
    // Each request uses the local proxy when throughTunnel is true; it never falls back to direct.
    public static async Task<string> ProbeAsync(int localProxyPort, bool throughTunnel, string user = "", string password = "")
    {
        using var handler = new HttpClientHandler();
        if (throughTunnel) handler.Proxy = new WebProxy($"http://127.0.0.1:{localProxyPort}") { Credentials = user.Length > 0 ? new NetworkCredential(user, password) : null };
        else handler.UseProxy = false;
        using var http = new HttpClient(handler) { Timeout = TimeSpan.FromSeconds(12) };
        foreach (var endpoint in new[] { "https://ipinfo.io/json", "https://api.ipify.org?format=json" })
        {
            try
            {
                var result = ParseIpResponse(await http.GetStringAsync(endpoint));
                if (result != "Check failed") return result;
            }
            catch { /* Try the next verifier through the same proxy. */ }
        }
        return "Check failed";
    }
    public static string ParseIpResponse(string json)
    {
        try
        {
            using var doc = JsonDocument.Parse(json);
            var ip = doc.RootElement.TryGetProperty("ip", out var v) ? v.GetString() ?? "" : "";
            var country = doc.RootElement.TryGetProperty("country", out var c) ? c.GetString() ?? "" : "";
            if (!IPAddress.TryParse(ip, out _)) return "Check failed";
            return country.Length is 2 ? ip + " · " + country : ip;
        }
        catch { return "Check failed"; }
    }

}

public static class Diagnostics
{
    public static async Task RunAsync(Settings s, bool signedIn, ServerDirectory directory, bool connected,
        Func<string, string, Task> log)
    {
        await log("info", "--- connection test ---");
        await log("info", $"version {AppInfo.Version}, administrator: {Admin.IsElevated}");
        await log("info", $"TUN {s.TunEnabled}, system proxy {s.SetSystemProxy}, HTTP/2, mixed port {s.MixedPort}");

        if (connected) await log("info", "Local port check skipped while connected.");
        else
        {
            var listener = new TcpListener(IPAddress.Loopback, s.MixedPort);
            try { listener.Start(); await log("info", $"port {s.MixedPort}: free"); }
            catch { await log("warn", $"port {s.MixedPort}: unavailable or already in use"); }
            finally { listener.Stop(); }
        }
        /*
         * The question the user actually asks is not "what is the latency" but "am I
         * tunneled". These two lines answer it with evidence: the route table (which
         * decides whether other programs are covered) and the public address as the
         * internet sees it, twice — direct, then through the tunnel. When the two match,
         * traffic is not going through the tunnel, whatever the interface says.
         */
        foreach (var line in TunnelEvidence.RouteReport(s.TunEnabled)) await log(line.Level, line.Message);

        // With full tunnel on, *every* socket leaves through the adapter, including the
        // one this probe opens without a proxy: there is no longer a "direct" path to
        // compare against. Saying so is more useful than printing two equal addresses
        // and then accusing the tunnel of not working.
        var direct = await ExitIpService.ProbeAsync(s.MixedPort, false);
        if (s.TunEnabled && connected)
            await log("info", "address with no proxy set (still routed through the tunnel adapter, so it should match the next line): " + direct);
        else
            await log("info", "address without the tunnel: " + direct);
        if (connected)
        {
            var tunneled = await ExitIpService.ProbeAsync(s.MixedPort, true, s.LocalProxyUser, s.LocalProxyPassword);
            var identical = tunneled == direct && direct != "Check failed";
            var identicalMeansLeak = identical && !s.TunEnabled;
            await log(identicalMeansLeak ? "error" : "info",
                "address through the local proxy: " + tunneled +
                (identicalMeansLeak
                    ? "  (identical to the direct address: traffic is NOT being tunneled)"
                    : identical && s.TunEnabled
                        ? "  (same address, as expected: both paths cross the tunnel)"
                        : ""));
        }
        else await log("info", "the tunnel is down, so there is nothing to compare it against yet");

        await log("info", "Testing edge reachability directly; DNS may use system resolver.");

        var cand = await directory.PickAsync(s.CountryCode, s.CityCode);
        if (cand is null) await log("error", "no candidate edge in the server directory");
        else
        {
            await log("info", $"edge candidate: {cand.Host}:{cand.Port} ({cand.CountryCode})");
            var ms = await Latency.TcpAsync(cand.Host, cand.Port);
            await log(ms >= 0 ? "info" : "error", ms >= 0 ? $"edge latency: {ms} ms" : "edge unreachable");
        }
        if (!signedIn) await log("warn", "not signed in — skipping the Firefox Account checks");
        await log("info", "--- test finished ---");
    }

    /// <summary>What the operating system itself says about routing, not what we wish.</summary>
    public static class TunnelEvidence
    {
        public static IEnumerable<(string Level, string Message)> RouteReport(bool tunEnabled)
        {
            if (!OperatingSystem.IsWindows())
            {
                yield return ("warn", "route evidence is a Windows check; nothing to read here");
                yield break;
            }

            // One PowerShell call returns everything the report needs. Adapter presence
            // proves nothing — a stale adapter from a killed session is still listed — so
            // the interesting line is the default route and the metric that decides which
            // adapter wins: sing-tun installs 0.0.0.0/0 on the adapter with metric 0, and
            // on Windows a physical interface that also has metric 0 can beat it.
            // The effective metric of a default route is RouteMetric + the interface's
            // InterfaceMetric, and that sum is what decides which adapter wins. sing-tun
            // sets the adapter's InterfaceMetric to 0 and adds 0.0.0.0/0 with RouteMetric
            // 0, so a physical adapter whose sum is also 0 ties — and ties are broken by
            // interface index, not in the tunnel's favour. The report therefore prints the
            // sum, not the route metric alone.
            var script = @"
$ErrorActionPreference='SilentlyContinue'
$ifMetric = @{}
Get-NetIPInterface -AddressFamily IPv4 | ForEach-Object { $ifMetric[$_.ifIndex] = $_.InterfaceMetric }
Get-NetAdapter | Where-Object Status -eq 'Up' | ForEach-Object { 'ADAPTER|' + $_.Name + '|' + $_.InterfaceDescription + '|' + $_.ifIndex }
Get-NetRoute -DestinationPrefix '0.0.0.0/0' | ForEach-Object { 'ROUTE4|' + $_.InterfaceAlias + '|' + $_.InterfaceIndex + '|' + $_.RouteMetric + '|' + $_.NextHop + '|' + $ifMetric[[int]$_.InterfaceIndex] }
Get-NetIPInterface -AddressFamily IPv4 | Where-Object { $_.InterfaceAlias -eq '{TUN}' } | ForEach-Object { 'IFACE4|' + $_.InterfaceAlias + '|' + $_.InterfaceMetric + '|' + $_.Forwarding }
Get-DnsClientServerAddress -AddressFamily IPv4 | Where-Object { $_.InterfaceAlias -eq '{TUN}' } | ForEach-Object { 'DNS4|' + ($_.ServerAddresses -join ',') }
".Replace("{TUN}", CoreConfig.TunInterfaceName);
            var lines = RunPowerShell(script, 6000);

            var adapters = new List<string>();
            var routes = new List<(string Alias, int IfIndex, int Metric, string Hop)>();
            var iface = "";
            var dns = "";
            foreach (var line in lines)
            {
                var p = line.Split('|');
                if (p.Length < 2) continue;
                switch (p[0])
                {
                    case "ADAPTER":
                        adapters.Add(p.Length >= 3 ? p[1] + " (" + p[2] + ")" : p[1]);
                        break;
                    case "ROUTE4":
                        if (p.Length >= 5 && int.TryParse(p[3], out var routeMetric) && int.TryParse(p[2], out var idx))
                        {
                            var ifaceMetric = p.Length >= 6 && int.TryParse(p[5], out var im) ? im : 0;
                            routes.Add((p[1], idx, routeMetric + ifaceMetric, p[4]));
                        }
                        break;
                    case "IFACE4":
                        if (p.Length >= 4) iface = $"{p[1]} interface metric {p[2]}, forwarding {p[3]}";
                        break;
                    case "DNS4":
                        if (p.Length >= 2) dns = p[1];
                        break;
                }
            }

            var hasTunRoute = routes.Any(r => string.Equals(r.Alias, CoreConfig.TunInterfaceName, StringComparison.OrdinalIgnoreCase));
            var tunRoute = routes.FirstOrDefault(r => string.Equals(r.Alias, CoreConfig.TunInterfaceName, StringComparison.OrdinalIgnoreCase));
            var tunUp = adapters.Any(a => a.StartsWith(CoreConfig.TunInterfaceName + " (", StringComparison.OrdinalIgnoreCase));
            yield return (tunUp ? "info" : "warn",
                tunUp
                    ? $"tunnel adapter \"{CoreConfig.TunInterfaceName}\" is up" +
                      (iface.Length > 0 ? $" ({iface})" : "") +
                      (dns.Length > 0 ? $", DNS {dns}" : ", no DNS server set on it")
                    : $"no adapter named \"{CoreConfig.TunInterfaceName}\" is up" +
                      (tunEnabled ? " even though full tunnel is on — the core did not create it" : ""));

            if (hasTunRoute)
                yield return ("info", $"default route 0.0.0.0/0 via \"{tunRoute.Alias}\" with effective metric {tunRoute.Metric}");
            else if (tunEnabled)
                yield return ("error", "no default route points at the tunnel adapter — other programs are not being captured");

            if (routes.Count > 1)
            {
                var ordered = routes.OrderBy(r => r.Metric).ThenBy(r => r.IfIndex).ToList();
                var winner = ordered[0];
                var tunWins = string.Equals(winner.Alias, CoreConfig.TunInterfaceName, StringComparison.OrdinalIgnoreCase);
                yield return (hasTunRoute && !tunWins ? "error" : "info",
                    "default-route competition: " + string.Join("; ", ordered.Select(r => r.Alias + " = " + r.Metric)) +
                    (hasTunRoute && !tunWins
                        ? $"; \"{winner.Alias}\" wins, so traffic leaves through the physical adapter instead of the tunnel"
                        : ""));
            }

            yield return ("info", "adapters up: " + (adapters.Count == 0 ? "none readable" : string.Join("; ", adapters)));
        }

        private static List<string> RunPowerShell(string script, int timeoutMs)
        {
            var lines = new List<string>();
            try
            {
                var psi = new System.Diagnostics.ProcessStartInfo("powershell")
                {
                    UseShellExecute = false, CreateNoWindow = true,
                    RedirectStandardOutput = true, RedirectStandardError = true
                };
                psi.ArgumentList.Add("-NoProfile");
                psi.ArgumentList.Add("-NonInteractive");
                psi.ArgumentList.Add("-EncodedCommand");
                psi.ArgumentList.Add(Convert.ToBase64String(System.Text.Encoding.Unicode.GetBytes(script)));
                using var process = System.Diagnostics.Process.Start(psi);
                if (process is null) return lines;
                var output = process.StandardOutput.ReadToEnd();
                process.WaitForExit(timeoutMs);
                lines.AddRange(output.Split('\n', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries));
            }
            catch { }
            return lines;
        }
    }

    private static class Admin
    {
        public static bool IsElevated => OperatingSystem.IsWindows() &&
            new System.Security.Principal.WindowsPrincipal(System.Security.Principal.WindowsIdentity.GetCurrent())
                .IsInRole(System.Security.Principal.WindowsBuiltInRole.Administrator);
    }
}
