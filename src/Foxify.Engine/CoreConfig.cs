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
        const string localTag = "local-dns";
        var remoteDoh = DohUrl(s.DnsProvider, s.CustomDoh);
        var dnsServers = new List<object?> { new Dictionary<string, object?> { ["type"] = "local", ["tag"] = localTag } };
        var finalDns = localTag;
        if (remoteDoh.Length > 0)
        {
            var (server, port, path) = SplitDoh(remoteDoh);
            if (server.Length > 0)
            {
                var entry = new Dictionary<string, object?> { ["type"] = "https", ["tag"] = "remote-dns", ["server"] = server };
                if (port is not (0 or 443)) entry["server_port"] = port;
                if (path.Length > 0 && path != "/dns-query") entry["path"] = path;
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
                ["auto_route"] = true, ["strict_route"] = true, ["dns_mode"] = "hijack"
            };
            var addresses = new List<string>();
            var dnsAddresses = new List<string>();
            if (HasIPv4(s.IpMode)) { addresses.Add("172.19.0.1/30"); dnsAddresses.Add("172.19.0.2"); }
            if (HasIPv6(s.IpMode)) { addresses.Add("fdfe:dcba:9876::1/126"); dnsAddresses.Add("fdfe:dcba:9876::2"); }
            tun["address"] = addresses;
            if (dnsAddresses.Count > 0) tun["dns_address"] = dnsAddresses;
            if (s.BypassLocalNetwork)
            {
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
            ["server_port"] = cand.Port, ["domain_resolver"] = localTag,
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
        var rules = new List<object?>
        {
            new Dictionary<string, object?> { ["protocol"] = "dns", ["action"] = "hijack-dns" },
            new Dictionary<string, object?> { ["port"] = 53, ["action"] = "hijack-dns" },
            new Dictionary<string, object?> { ["port"] = 853, ["action"] = "reject" }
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

    private static bool HasIPv4(string mode) => mode != "ipv6_only";
    private static bool HasIPv6(string mode) => mode != "ipv4_only";

    private static (string host, int port, string path) SplitDoh(string raw)
    {
        var uri = new Uri(raw.Trim(), UriKind.Absolute);
        return (uri.Host.Trim('[', ']'), uri.IsDefaultPort ? 0 : uri.Port, uri.AbsolutePath);
    }
}
