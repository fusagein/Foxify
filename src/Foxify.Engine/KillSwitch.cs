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
using System.Diagnostics;

namespace Foxify.Engine;

/// <summary>
/// Kill switch, implemented with Windows Defender Firewall.
///
/// The first version of this class was wrong and is worth explaining, because the
/// mistake is easy to repeat: it added a handful of allow rules and then one
/// "block everything outbound" rule. Windows Firewall does not order rules; it has a
/// fixed precedence in which an explicit block rule always beats a conflicting allow
/// rule. So that broadcast block rule also blocked the loopback proxy, DHCP and the
/// tunnel's own connection to the edge — the kill switch did not protect the
/// connection, it killed it.
///
/// The correct shape is the one Microsoft documents: the profile's *default* outbound
/// action becomes Block, and everything that must still work gets an explicit allow
/// rule. An allow rule beats the default action; no broad block rule exists to beat
/// the allows.
///
/// What is allowed while the switch is armed:
///   * the sing-box core itself (the process that carries the tunnel) — by program path,
///     so a changed edge address does not break it;
///   * the loopback proxy port, so Firefox and anything else pointed at the local proxy
///     keeps working (and so the app's own verification request does too);
///   * the tunnel adapter, when full-tunnel mode is on — every application's packets
///     leave through that adapter and are carried by the core;
///   * DHCP, so the physical adapter keeps its lease;
///   * LAN ranges, only when the user asked to keep the local network reachable.
///
/// The profile defaults are recorded in a marker file before they are changed, and
/// written back on disconnect, on repair, on exit, and — through <see cref="Restore"/>
/// — on the next start after a crash. If the previous default was already Block (an
/// administrator's own policy), it stays Block.
///
/// All of this needs an elevated process; when the app is not elevated the request is
/// refused with a clear message instead of pretending protection is active.
/// </summary>
public static class KillSwitch
{
    private const string RulePrefix = "Foxify kill switch";
    // Older builds used these names; Remove() deletes them as well so an upgrade from a
    // broken version cleans up after itself.
    private const string LegacyAllow = "Foxify kill switch (allow)";
    private const string LegacyBlock = "Foxify kill switch (block)";
    private static readonly string Marker = System.IO.Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Foxify", "killswitch.active");

    public static bool IsElevated
    {
        get
        {
            if (!OperatingSystem.IsWindows()) return false;
            try
            {
                using var identity = System.Security.Principal.WindowsIdentity.GetCurrent();
                return new System.Security.Principal.WindowsPrincipal(identity)
                    .IsInRole(System.Security.Principal.WindowsBuiltInRole.Administrator);
            }
            catch { return false; }
        }
    }

    /// <summary>True when the marker file from a previous session still exists.</summary>
    public static bool WasActiveOnLastRun => OperatingSystem.IsWindows() && System.IO.File.Exists(Marker);

    public static bool IsActive => WasActiveOnLastRun;

    /// <summary>
    /// Arms the kill switch. Returns null on success or a human-readable reason.
    /// </summary>
    /// <param name="proxyPort">The local mixed proxy port that must stay reachable.</param>
    /// <param name="allowLan">Keep the local network reachable.</param>
    /// <param name="tunEnabled">Also allow traffic leaving through the tunnel adapter.</param>
    /// <param name="corePath">Full path of the tunnel core, if it is known.</param>
    public static string? Enable(int proxyPort, bool allowLan, bool tunEnabled = false, string? corePath = null)
    {
        if (!OperatingSystem.IsWindows()) return "The kill switch needs Windows Firewall.";

        // Never leave half of a previous arm behind: remove old rules but keep the marker's
        // recorded defaults, which is what Remove() would have restored.
        var saved = ReadMarker();
        DeleteRules();
        var problems = new List<string>();

        // 1. Allow the tunnel core to reach the edge. Without this the tunnel itself is
        //    blocked by the default action the moment it is set.
        if (!string.IsNullOrWhiteSpace(corePath) && System.IO.File.Exists(corePath))
        {
            Run("advfirewall", $"firewall add rule name=\"{RulePrefix} (core)\" dir=out action=allow enable=yes profile=any program=\"{corePath}\"", problems);
        }

        // 2. Allow the local proxy on loopback.
        Run("advfirewall", $"firewall add rule name=\"{RulePrefix} (loopback)\" dir=out action=allow enable=yes profile=any protocol=TCP remoteip=127.0.0.1 remoteport={proxyPort}", problems);

        // 3. Allow everything that leaves through the tunnel adapter. This is the whole
        //    point of full-tunnel mode: applications are not allowed on the physical
        //    interface, they are allowed on the adapter the core reads from.
        if (tunEnabled)
        {
            RunPowerShell(
                $"New-NetFirewallRule -DisplayName '{RulePrefix} (tunnel)' -Direction Outbound -Action Allow " +
                $"-InterfaceAlias '{CoreConfig.TunInterfaceName}' -Profile Any -Enabled True | Out-Null",
                problems);
        }

        // 4. DHCP keeps the physical adapter's lease alive.
        Run("advfirewall", $"firewall add rule name=\"{RulePrefix} (dhcp)\" dir=out action=allow enable=yes profile=any protocol=UDP localport=68 remoteport=67", problems);

        // 5. LAN, when the user wants the local network reachable.
        if (allowLan)
        {
            Run("advfirewall", $"firewall add rule name=\"{RulePrefix} (lan4)\" dir=out action=allow enable=yes profile=any remoteip=10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,169.254.0.0/16", problems);
            Run("advfirewall", $"firewall add rule name=\"{RulePrefix} (lan6)\" dir=out action=allow enable=yes profile=any remoteip=fc00::/7,fe80::/10", problems);
        }

        // 6. Record the current profile defaults, then flip them to Block. The allow rules
        //    above already exist, so there is no unprotected window and no window with the
        //    allows missing.
        if (saved.Count == 0) saved = ReadDefaults();
        if (saved.Count > 0) WriteMarker(saved);
        foreach (var profile in new[] { "Domain", "Private", "Public" })
        {
            RunPowerShell($"Set-NetFirewallProfile -Profile {profile} -DefaultOutboundAction Block", problems);
        }

        return problems.Count == 0 ? null : string.Join("; ", problems);
    }

    /// <summary>Removes every rule this class created and restores the profile defaults. Safe to call repeatedly.</summary>
    public static void Remove()
    {
        if (!OperatingSystem.IsWindows()) return;
        var saved = ReadMarker();
        DeleteRules();
        if (saved.Count > 0)
        {
            var problems = new List<string>();
            foreach (var (profile, action) in saved)
            {
                // Only ever restore an action we recognise; an unreadable marker must not
                // silently open the machine up wider than it was.
                if (action != "Allow" && action != "Block" && action != "NotConfigured") continue;
                RunPowerShell($"Set-NetFirewallProfile -Profile {profile} -DefaultOutboundAction {action}", problems);
            }
        }
        try { if (System.IO.File.Exists(Marker)) System.IO.File.Delete(Marker); } catch { }
    }

    /// <summary>Called at start-up: clears rules left behind by a crashed session.</summary>
    public static void Restore()
    {
        if (!WasActiveOnLastRun) return;
        Remove();
    }

    private static void DeleteRules()
    {
        foreach (var suffix in new[]
                 {
                     "", " (core)", " (loopback)", " (tunnel)", " (dhcp)", " (lan4)", " (lan6)",
                     "-loopback", "-dhcp", "-lan4", "-lan6"
                 })
        {
            Run("advfirewall", $"firewall delete rule name=\"{RulePrefix}{suffix}\"", null);
            Run("advfirewall", $"firewall delete rule name=\"{LegacyAllow}{suffix}\"", null);
        }
        Run("advfirewall", $"firewall delete rule name=\"{LegacyBlock}\"", null);
        RunPowerShell($"Get-NetFirewallRule -DisplayName '{RulePrefix}*' -ErrorAction SilentlyContinue | Remove-NetFirewallRule -ErrorAction SilentlyContinue", null);
    }

    // ---------------------------------------------------------------- marker

    private static Dictionary<string, string> ReadDefaults()
    {
        // Get-NetFirewallProfile prints one "Name|Action" pair per line.
        var output = PowerShell(
            "$ErrorActionPreference='Stop'; Get-NetFirewallProfile | ForEach-Object { $_.Name + '|' + $_.DefaultOutboundAction }");
        var result = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (var line in output.Split('\n', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
        {
            var parts = line.Split('|');
            if (parts.Length == 2 && parts[0].Length > 0 && parts[1].Length > 0) result[parts[0]] = parts[1];
        }
        return result;
    }

    private static Dictionary<string, string> ReadMarker()
    {
        var result = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        try
        {
            if (!System.IO.File.Exists(Marker)) return result;
            foreach (var line in System.IO.File.ReadAllLines(Marker))
            {
                var parts = line.Split('|');
                if (parts.Length == 2 && parts[0].Length > 0 && parts[1].Length > 0) result[parts[0]] = parts[1];
            }
        }
        catch { }
        return result;
    }

    private static void WriteMarker(Dictionary<string, string> defaults)
    {
        try
        {
            System.IO.Directory.CreateDirectory(System.IO.Path.GetDirectoryName(Marker)!);
            var lines = new List<string> { "# " + DateTimeOffset.UtcNow.ToString("O") };
            foreach (var pair in defaults) lines.Add(pair.Key + "|" + pair.Value);
            System.IO.File.WriteAllLines(Marker, lines);
        }
        catch { }
    }

    // ---------------------------------------------------------------- process helpers

    private static void Run(string exe, string arguments, List<string>? problems)
    {
        try
        {
            var psi = new ProcessStartInfo(exe)
            {
                Arguments = arguments,
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true
            };
            using var process = Process.Start(psi);
            if (process is null) { problems?.Add("netsh could not start"); return; }
            var output = process.StandardOutput.ReadToEnd() + process.StandardError.ReadToEnd();
            process.WaitForExit(8000);
            if (process.ExitCode != 0 && problems is not null && output.Length > 0)
                problems.Add(output.Trim().Split('\n')[0].Trim());
        }
        catch (Exception ex)
        {
            problems?.Add(ex.Message);
        }
    }

    private static void RunPowerShell(string script, List<string>? problems)
    {
        var output = PowerShell("$ErrorActionPreference='Stop'; " + script);
        if (problems is not null && output.StartsWith("ERROR:", StringComparison.Ordinal))
            problems.Add(output.Trim());
    }

    private static string PowerShell(string script)
    {
        try
        {
            var psi = new ProcessStartInfo("powershell")
            {
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true
            };
            // -EncodedCommand avoids every quoting problem between cmd, PowerShell and the
            // rule text: the script travels as base64 UTF-16LE.
            psi.ArgumentList.Add("-NoProfile");
            psi.ArgumentList.Add("-NonInteractive");
            psi.ArgumentList.Add("-EncodedCommand");
            psi.ArgumentList.Add(Convert.ToBase64String(System.Text.Encoding.Unicode.GetBytes(script)));
            using var process = Process.Start(psi);
            if (process is null) return "ERROR: powershell could not start";
            var stdout = process.StandardOutput.ReadToEnd();
            var stderr = process.StandardError.ReadToEnd();
            process.WaitForExit(12000);
            if (process.ExitCode != 0)
                return "ERROR: " + (stderr.Length > 0 ? stderr : stdout).Trim().Split('\n')[0].Trim();
            return stdout;
        }
        catch (Exception ex)
        {
            return "ERROR: " + ex.Message;
        }
    }
}
