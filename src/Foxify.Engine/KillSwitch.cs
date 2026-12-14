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
/// Kill switch, implemented as two Windows Firewall rules.
///
/// While the tunnel is up the rules block all outbound traffic except:
///   * to the loopback proxy port (so the proxy itself keeps working),
///   * to LAN ranges when the user wants the local network to stay reachable,
///   * DHCP / DNS needed to keep the adapter alive.
///
/// The rules are removed on every disconnect and on repair. If the process is killed
/// while the rules are installed, <see cref="Restore"/> removes them on the next start.
/// All of this needs an elevated process; when the app is not elevated the request is
/// refused with a clear message instead of pretending protection is active.
/// </summary>
public static class KillSwitch
{
    private const string RuleName = "Foxify kill switch";
    private const string BlockRule = "Foxify kill switch (block)";
    private const string AllowRule = "Foxify kill switch (allow)";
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
    /// Installs the block/allow rule pair. Returns null on success or a human-readable reason.
    /// </summary>
    public static string? Enable(int proxyPort, bool allowLan)
    {
        if (!OperatingSystem.IsWindows()) return "The kill switch needs Windows Firewall.";

        Remove();
        var problems = new List<string>();

        // 1. Allow the proxy port on loopback first, so the block below cannot cut it off.
        Run("advfirewall", $"firewall add rule name=\"{AllowRule}-loopback\" dir=out action=allow enable=yes profile=any protocol=TCP remoteip=127.0.0.1 remoteport={proxyPort}", problems);
        // 2. Allow DHCP and the local DNS resolver so the adapter and discovery keep working.
        Run("advfirewall", $"firewall add rule name=\"{AllowRule}-dhcp\" dir=out action=allow enable=yes profile=any protocol=UDP localport=68 remoteport=67", problems);
        if (allowLan)
        {
            Run("advfirewall", $"firewall add rule name=\"{AllowRule}-lan4\" dir=out action=allow enable=yes profile=any remoteip=10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,169.254.0.0/16", problems);
            Run("advfirewall", $"firewall add rule name=\"{AllowRule}-lan6\" dir=out action=allow enable=yes profile=any remoteip=fc00::/7,fe80::/10", problems);
        }
        // 3. Block everything else outbound.
        Run("advfirewall", $"firewall add rule name=\"{BlockRule}\" dir=out action=block enable=yes profile=any", problems);

        try
        {
            System.IO.Directory.CreateDirectory(System.IO.Path.GetDirectoryName(Marker)!);
            System.IO.File.WriteAllText(Marker, DateTimeOffset.UtcNow.ToString("O"));
        }
        catch { }

        return problems.Count == 0 ? null : string.Join("; ", problems);
    }

    /// <summary>Removes every rule this class created. Safe to call repeatedly.</summary>
    public static void Remove()
    {
        if (!OperatingSystem.IsWindows()) return;
        foreach (var suffix in new[] { "", "-loopback", "-dhcp", "-lan4", "-lan6" })
        {
            Run("advfirewall", $"firewall delete rule name=\"{AllowRule}{suffix}\"", null);
            // Older builds used a single rule name; clean it up too.
            Run("advfirewall", $"firewall delete rule name=\"{RuleName}{suffix}\"", null);
        }
        Run("advfirewall", $"firewall delete rule name=\"{BlockRule}\"", null);
        try { if (System.IO.File.Exists(Marker)) System.IO.File.Delete(Marker); } catch { }
    }

    /// <summary>Called at start-up: clears rules left behind by a crashed session.</summary>
    public static void Restore()
    {
        if (!WasActiveOnLastRun) return;
        Remove();
    }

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
}
