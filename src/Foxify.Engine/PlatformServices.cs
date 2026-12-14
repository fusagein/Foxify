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
        await log("info", $"version 4.3.0, administrator: {Admin.IsElevated}");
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

        var direct = await ExitIpService.ProbeAsync(s.MixedPort, false);
        await log("info", "address without the tunnel: " + direct);
        if (connected)
        {
            var tunneled = await ExitIpService.ProbeAsync(s.MixedPort, true, s.LocalProxyUser, s.LocalProxyPassword);
            await log(tunneled == direct && direct != "Check failed" ? "error" : "info",
                "address through the tunnel: " + tunneled +
                (tunneled == direct && direct != "Check failed"
                    ? "  (identical to the direct address: traffic is NOT being tunneled)"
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
            var adapters = new List<string>();
            try
            {
                using var process = new System.Diagnostics.Process
                {
                    StartInfo = new System.Diagnostics.ProcessStartInfo("powershell", "-NoProfile -Command \"Get-NetAdapter | Where-Object Status -eq 'Up' | ForEach-Object { $_.Name + '|' + $_.InterfaceDescription }\"")
                    {
                        RedirectStandardOutput = true,
                        UseShellExecute = false,
                        CreateNoWindow = true
                    }
                };
                process.Start();
                var output = process.StandardOutput.ReadToEnd();
                process.WaitForExit(4000);
                adapters.AddRange(output.Split('\n', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries));
            }
            catch { }
            var wintun = adapters.FirstOrDefault(a => a.Contains("wintun", StringComparison.OrdinalIgnoreCase) ||
                                                     a.Contains("sing-box", StringComparison.OrdinalIgnoreCase) ||
                                                     a.Contains("Foxify", StringComparison.OrdinalIgnoreCase));
            yield return (wintun != null ? "info" : "warn",
                wintun != null
                    ? "tunnel adapter present: " + wintun
                    : "no tunnel adapter is up on this machine" + (tunEnabled ? " even though full tunnel is on — the core did not create it" : ""));
            yield return ("info", "adapters up: " + (adapters.Count == 0 ? "none readable" : string.Join("; ", adapters)));
        }
    }

    private static class Admin
    {
        public static bool IsElevated => OperatingSystem.IsWindows() &&
            new System.Security.Principal.WindowsPrincipal(System.Security.Principal.WindowsIdentity.GetCurrent())
                .IsInRole(System.Security.Principal.WindowsBuiltInRole.Administrator);
    }
}
