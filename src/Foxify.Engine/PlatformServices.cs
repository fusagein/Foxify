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
        await log("info", $"version 3.0.0, administrator: {Admin.IsElevated}");
        await log("info", $"TUN {s.TunEnabled}, system proxy {s.SetSystemProxy}, HTTP/2, mixed port {s.MixedPort}");

        if (connected) await log("info", "Local port check skipped while connected.");
        else
        {
            var listener = new TcpListener(IPAddress.Loopback, s.MixedPort);
            try { listener.Start(); await log("info", $"port {s.MixedPort}: free"); }
            catch { await log("warn", $"port {s.MixedPort}: unavailable or already in use"); }
            finally { listener.Stop(); }
        }
        await log("info", "Testing edge reachability directly; no exit IP is collected. DNS may use system resolver.");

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

    private static class Admin
    {
        public static bool IsElevated => OperatingSystem.IsWindows() &&
            new System.Security.Principal.WindowsPrincipal(System.Security.Principal.WindowsIdentity.GetCurrent())
                .IsInRole(System.Security.Principal.WindowsBuiltInRole.Administrator);
    }
}
