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
using System.Text.Json;

namespace Foxify.Engine;

/// <summary>Builds the sing-box configuration document (port of SingBoxConfigBuilder).</summary>
public static class CoreConfig
{
    public const string ControllerSecret = "foxyvpn";
    public const string RecommendedCode = "REC";
    /// <summary>
    /// The Windows adapter's name. Fixed on purpose: the diagnostics, the cleanup after a
    /// crashed session and the user all look for one name.
    /// </summary>
    public const string TunInterfaceName = "Foxify";

    private static readonly string[] LocalNetworks = { "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16" };
    private static readonly string[] LocalNetworks6 = { "fc00::/7", "fe80::/10" };

    public static string Build(Settings s, Candidate cand, string pass, int ctrlPort, bool enableClash = true, string? controllerSecret = null)
    {
        if (ctrlPort <= 0) ctrlPort = 9095;
        if (cand.Host.Length == 0 || cand.Port is < 1 or > 65535) throw new Exception("Invalid MASQUE edge address.");
        if (pass.Length == 0) throw new Exception("A proxy pass is required.");
        if (!SettingsValidation.ValidDoh(s.CustomDoh) || (s.DnsProvider == "custom" && string.IsNullOrWhiteSpace(s.CustomDoh))) throw new Exception("Enter a valid HTTPS DoH URL without query, user info or fragment.");

        var root = new Dictionary<string, object?>
        {
            ["log"] = new Dictionary<string, object?> { ["level"] = "info", ["timestamp"] = true },
            ["certificate"] = new Dictionary<string, object?> { ["store"] = "mozilla" }
        };

        // DNS
        //
        // Two resolvers, and each has a job that cannot be swapped for the other:
        //
        //  * local-dns  — the host's own resolver. It is what resolves the *edge* hostname
        //                 (proxy-out.domain_resolver), so it must leave through the physical
        //                 interface and never through the tunnel that is still starting.
        //                 `detour: direct-out` plus the route-level `auto_detect_interface`
        //                 give it the same socket binding the edge dial gets.
        //  * remote-dns — DoH through the tunnel (detour: proxy-out). This is the resolver
        //                 ordinary names use, so a poisoned local resolver cannot answer
        //                 them, and the ISP only sees an HTTPS stream to the edge.
        const string localTag = "local-dns";
        var remoteDoh = DohUrl(s.DnsProvider, s.CustomDoh);
        if (s.TunEnabled && remoteDoh.Length == 0)
        {
            // Full tunnel + "System" DNS is a dead end, and it is worth saying why: the
            // TUN's hijack mode points the adapter's resolver at the core's own address
            // (172.19.0.2), and on Windows the core's `local` resolver reads that adapter
            // as a system interface — so the final resolver would be the core asking
            // itself, which the core's own TUN-loop guard refuses. A DoH resolver carried
            // by the tunnel is the only final resolver that cannot loop. It substitutes a
            // provider rather than failing the connection, and the choice is logged.
            remoteDoh = "https://8.8.8.8/dns-query";
        }
        var dnsServers = new List<object?>
        {
            new Dictionary<string, object?> { ["type"] = "local", ["tag"] = localTag, ["detour"] = "direct-out" }
        };
        var finalDns = localTag;
        if (remoteDoh.Length > 0)
        {
            var (server, port, path) = SplitDoh(remoteDoh);
            if (server.Length > 0)
            {
                var entry = new Dictionary<string, object?> { ["type"] = "https", ["tag"] = "remote-dns", ["server"] = server };
                if (port is not (0 or 443)) entry["server_port"] = port;
                if (path.Length > 0 && path != "/dns-query") entry["path"] = path;
                // A DoH server given by name needs its address before it can be dialled,
                // and it must not be resolved through the tunnel it is there to serve.
                if (!System.Net.IPAddress.TryParse(server, out _)) entry["domain_resolver"] = localTag;
                entry["detour"] = "proxy-out";
                dnsServers.Add(entry);
                finalDns = "remote-dns";
            }
        }
        var dns = new Dictionary<string, object?>
        {
            ["servers"] = dnsServers, ["final"] = finalDns, ["disable_cache"] = false
        };
        var strategy = DnsStrategy(s.IpMode);
        if (strategy.Length > 0) dns["strategy"] = strategy;
        root["dns"] = dns;

        // Inbounds
        var inbounds = new List<object?>();
        if (s.TunEnabled)
        {
            var tun = new Dictionary<string, object?>
            {
                ["type"] = "tun", ["tag"] = "tun-in", ["mtu"] = s.Mtu,
                // A named adapter makes the tunnel a known object: the routing table, the
                // firewall rules and the diagnostics all refer to one stable name, and a
                // stale adapter from a killed session can be found and cleaned up.
                ["interface_name"] = TunInterfaceName,
                ["auto_route"] = true,
                ["strict_route"] = true,
                // "hijack" makes the core own DNS on the adapter, three things at once:
                //   * the adapter's own DNS server is set to the address right after the
                //     first address below (172.19.0.2 / fdfe:dcba:9876::2), so Windows
                //     sends lookups there instead of to the router;
                //   * packets addressed to that address are answered by the core directly
                //     (`dnsHijackAddress` in the TUN inbound), without needing a rule;
                //   * strict_route installs a Windows filter (WFP) that blocks port 53
                //     leaving through any other interface, so a program that hard-codes
                //     8.8.8.8 cannot leak a lookup to the ISP.
                // `dns_address` is deliberately NOT set: the core derives it from
                // `address`, and it only arms the address-based hijack while the field is
                // absent. Setting it silently disables that path.
                ["dns_mode"] = "hijack",
                // `stack` is deliberately not set: the 1.14-series default ("go") is the
                // built-in stack, and pinning `gvisor` only produces a deprecation warning
                // and a dependency the shipped core may not even carry.
                ["udp_timeout"] = "5m"
            };
            var addresses = new List<string>();
            if (HasIPv4(s.IpMode)) addresses.Add("172.19.0.1/30");
            if (HasIPv6(s.IpMode)) addresses.Add("fdfe:dcba:9876::1/126");
            tun["address"] = addresses;
            if (s.BypassLocalNetwork)
            {
                // Keeps the LAN, the router and the DHCP/APIPA ranges off the adapter.
                var excluded = new List<string>(LocalNetworks);
                if (HasIPv6(s.IpMode)) excluded.AddRange(LocalNetworks6);
                tun["route_exclude_address"] = excluded;
            }
            inbounds.Add(tun);
        }
        var mixed = new Dictionary<string, object?>
        {
            ["type"] = "mixed", ["tag"] = "mixed-in", ["listen"] = "127.0.0.1",
            ["listen_port"] = s.MixedPort, ["reuse_addr"] = true
        };
        if (s.LocalProxyUser.Length > 0 && s.LocalProxyPassword.Length > 0)
            mixed["users"] = new List<object?> { new Dictionary<string, object?> { ["username"] = s.LocalProxyUser, ["password"] = s.LocalProxyPassword } };
        inbounds.Add(mixed);
        root["inbounds"] = inbounds;

        // Outbounds
        var outbounds = new List<object?> { new Dictionary<string, object?> { ["type"] = "direct", ["tag"] = "direct-out" } };
        // Standard HTTP/2 CONNECT to the selected Mozilla directory endpoint.
        // No custom stream limit, TLS fingerprint, or HTTP version downgrade.
        var node = new Dictionary<string, object?>
        {
            ["type"] = "http", ["tag"] = "proxy-out", ["server"] = cand.Host,
            ["server_port"] = cand.Port,
            // The edge name is resolved by the host resolver, and over IPv4 whenever the
            // host has IPv4 at all: with TUN + strict_route and no IPv6 address on the
            // adapter the core's own IPv6 path is unreliable (the filter that blocks
            // port 53 also drops IPv6 neighbour discovery on Windows), and IPv6-only
            // edge dials would then hang instead of failing over.
            ["domain_resolver"] = HasIPv4(s.IpMode)
                ? new Dictionary<string, object?> { ["server"] = localTag, ["strategy"] = "ipv4_only" }
                : (object)localTag,
            ["version"] = 2, ["disable_version_fallback"] = true, ["dynamic_bearer_token"] = true,
            ["headers"] = new Dictionary<string, object?> { ["Proxy-Authorization"] = "Bearer " + pass },
            ["tls"] = new Dictionary<string, object?> { ["enabled"] = true, ["server_name"] = cand.Host }
        };
        if (s.FragmentOnDpi)
        {
            // The bundled Go TLS implementation splits ClientHello writes at the SNI.
            var tls = (Dictionary<string, object?>)node["tls"]!;
            tls["fragment"] = true;
        }
        outbounds.Add(node);
        root["outbounds"] = outbounds;

        // Routing
        //
        // Order matters, and it is the order the core's own documentation uses:
        //  1. sniff       — under a TUN the destination is only an IP; sniffing recovers the
        //                   protocol and (for TLS/HTTP) the domain from the first packet.
        //  2. DNS hijack  — anything that is protocol dns, or heads to port 53, is answered
        //                   by the core's DNS module instead of being dialled out.
        //  3. TUN loop    — a packet whose destination IS the tunnel's own subnet must die
        //                   here. Without this rule, `direct-out` on Windows re-injects it
        //                   into the same adapter and the core spins on its own traffic.
        //  4. LAN bypass, QUIC/ip-family refusals, then everything else through the edge.
        var rules = new List<object?>
        {
            new Dictionary<string, object?> { ["action"] = "sniff", ["timeout"] = "300ms" },
            new Dictionary<string, object?> { ["protocol"] = "dns", ["action"] = "hijack-dns" },
            new Dictionary<string, object?> { ["port"] = 53, ["action"] = "hijack-dns" },
            new Dictionary<string, object?> { ["port"] = 853, ["action"] = "reject" },
            new Dictionary<string, object?> { ["ip_cidr"] = TunLoopRanges(s.IpMode), ["action"] = "reject" }
        };
        if (s.BypassLocalNetwork)
        {
            var bypass = new List<string>(LocalNetworks);
            if (HasIPv6(s.IpMode)) bypass.AddRange(LocalNetworks6);
            rules.Add(new Dictionary<string, object?> { ["ip_cidr"] = bypass, ["outbound"] = "direct-out" });
        }
        // Opt-in QUIC troubleshooting: preserve DNS hijack and LAN bypass precedence,
        // reject UDP/443 within the core rather than silently routing it directly.
        if (s.BlockQuic443) rules.Add(new Dictionary<string, object?> { ["network"] = "udp", ["port"] = 443, ["action"] = "reject" });
        if (!HasIPv6(s.IpMode)) rules.Add(new Dictionary<string, object?> { ["ip_version"] = 6, ["action"] = "reject" });
        if (!HasIPv4(s.IpMode)) rules.Add(new Dictionary<string, object?> { ["ip_version"] = 4, ["action"] = "reject" });
        rules.Add(new Dictionary<string, object?> { ["outbound"] = "proxy-out" });
        root["route"] = new Dictionary<string, object?>
        {
            ["rules"] = rules, ["final"] = "proxy-out", ["auto_detect_interface"] = true,
            ["find_process"] = false, ["default_domain_resolver"] = localTag
        };

        var experimental = new Dictionary<string, object?>
        { ["cache_file"] = new Dictionary<string, object?> { ["enabled"] = false } };
        if (enableClash)
            experimental["clash_api"] = new Dictionary<string, object?>
            {
                ["external_controller"] = $"127.0.0.1:{ctrlPort}",
                ["secret"] = controllerSecret ?? ControllerSecret, ["default_mode"] = "Rule"
            };
        root["experimental"] = experimental;

        return JsonSerializer.Serialize(root, new JsonSerializerOptions { WriteIndented = true });
    }

    /// <summary>True when full tunnel is about to substitute a DoH provider for the chosen option.</summary>
    public static bool UsesFallbackDoh(Settings s) => s.TunEnabled && DohUrl(s.DnsProvider, s.CustomDoh).Length == 0;

    private static string DohUrl(string provider, string custom) => provider switch
    {
        "google" => "https://8.8.8.8/dns-query",
        "cloudflare" => "https://1.1.1.1/dns-query",
        "quad9" => "https://9.9.9.9/dns-query",
        "custom" => custom.Trim(),
        _ => ""
    };

    private static string DnsStrategy(string mode) => mode switch
    {
        "prefer_ipv4" or "prefer_ipv6" or "ipv4_only" or "ipv6_only" => mode,
        _ => ""
    };

    /// <summary>
    /// The tunnel's own prefixes. A packet addressed into them has nowhere to go: it came
    /// out of the adapter and would go straight back into it, so the core refuses it.
    /// </summary>
    private static List<string> TunLoopRanges(string mode)
    {
        var ranges = new List<string>();
        if (HasIPv4(mode)) ranges.Add("172.19.0.0/30");
        if (HasIPv6(mode)) ranges.Add("fdfe:dcba:9876::/126");
        return ranges;
    }

    private static bool HasIPv4(string mode) => mode != "ipv6_only";
    private static bool HasIPv6(string mode) => mode != "ipv4_only";

    private static (string host, int port, string path) SplitDoh(string raw)
    {
        var uri = new Uri(raw.Trim(), UriKind.Absolute);
        return (uri.Host.Trim('[', ']'), uri.IsDefaultPort ? 0 : uri.Port, uri.AbsolutePath);
    }
}
