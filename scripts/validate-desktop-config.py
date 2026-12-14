#!/usr/bin/env python3
"""Validate the document Foxify's desktop CoreConfig.Build() produces against a real core.

Why this exists
---------------
`scripts/validate-config.py` mirrors the *Android* builder. The desktop builder is a
different document — it adds `interface_name`, `route_exclude_address`, a sniff rule,
the TUN-loop reject and the DoH `domain_resolver` — and until now nothing checked it
against a core before shipping. A single unknown or misplaced field makes `run` fail at
startup, and the symptom reaches the user as "connecting failed" with no hint why.

What is checked
---------------
  1. the exact document, for every settings combination, through `sing-box check`;
  2. then `sing-box run` with the TUN inbound replaced by a socks inbound, so the DNS
     module, the resolver and the outbound are actually constructed on a Linux runner
     (no TUN device or administrator rights needed), and a FATAL fails the build.

Fork-only fields
----------------
The Foxify core accepts three `http` outbound fields upstream 1.14.x rejects:
`version`, `disable_version_fallback`, `dynamic_bearer_token`. They are stripped only
for this check; the app itself always sends them.

Usage:
    python3 scripts/validate-desktop-config.py /path/to/sing-box
"""
import json
import os
import subprocess
import sys
import tempfile

FORK_ONLY_HTTP_FIELDS = ("version", "disable_version_fallback", "dynamic_bearer_token")

LOCAL_NETWORKS = ["10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16"]
LOCAL_NETWORKS6 = ["fc00::/7", "fe80::/10"]


def build(ip_mode="dual_stack", bypass_lan=True, block_quic=False, dns_provider="google",
          custom_doh="", fragment=False, tun=True, mtu=1280):
    """Mirror of src/Foxify.Engine/CoreConfig.cs. Keep in step with the C# by hand."""
    has_v4 = ip_mode != "ipv6_only"
    has_v6 = ip_mode != "ipv4_only"

    doh = {"google": "https://8.8.8.8/dns-query",
           "cloudflare": "https://1.1.1.1/dns-query",
           "quad9": "https://9.9.9.9/dns-query",
           "custom": custom_doh.strip()}.get(dns_provider, "")
    if tun and not doh.startswith("https://"):
        # Mirror of the C# fallback: full tunnel + a DNS option with no DoH URL would make
        # the core's `local` resolver read the TUN adapter as a system interface.
        doh = "https://8.8.8.8/dns-query"
    servers = [{"type": "local", "tag": "local-dns", "detour": "direct-out"}]
    if doh.startswith("https://"):
        hostport = doh[len("https://"):].split("/")[0]
        path = "/" + doh[len("https://") + len(hostport):].lstrip("/")
        host, port = hostport, 0
        if hostport.count(":") == 1 and not hostport.startswith("["):
            host, _, raw_port = hostport.partition(":")
            port = int(raw_port) if raw_port.isdigit() else 0
        if host:
            server = {"type": "https", "tag": "remote-dns", "server": host}
            if port not in (0, 443):
                server["server_port"] = port
            if path not in ("", "/", "/dns-query"):
                server["path"] = path
            if any(c.isalpha() for c in host):
                server["domain_resolver"] = "local-dns"
            server["detour"] = "proxy-out"
            servers.append(server)

    dns = {"servers": servers,
           "final": "remote-dns" if len(servers) > 1 else "local-dns",
           "disable_cache": False}
    if ip_mode in ("prefer_ipv4", "prefer_ipv6", "ipv4_only", "ipv6_only"):
        dns["strategy"] = ip_mode

    inbounds = []
    if tun:
        addresses = []
        if has_v4:
            addresses.append("172.19.0.1/30")
        if has_v6:
            addresses.append("fdfe:dcba:9876::1/126")
        entry = {"type": "tun", "tag": "tun-in", "mtu": mtu,
                 "interface_name": "Foxify",
                 "auto_route": True, "strict_route": True, "dns_mode": "hijack",
                 "udp_timeout": "5m", "address": addresses}
        # dns_address is deliberately absent: the core derives it from `address` and only
        # arms the by-address DNS hijack while the field is unset.
        if bypass_lan:
            excluded = list(LOCAL_NETWORKS)
            if has_v6:
                excluded += LOCAL_NETWORKS6
            entry["route_exclude_address"] = excluded
        inbounds.append(entry)
    inbounds.append({"type": "mixed", "tag": "mixed-in", "listen": "127.0.0.1",
                     "listen_port": 1080, "reuse_addr": True})

    loop = []
    if has_v4:
        loop.append("172.19.0.0/30")
    if has_v6:
        loop.append("fdfe:dcba:9876::/126")
    rules = [
        {"action": "sniff", "timeout": "300ms"},
        {"protocol": "dns", "action": "hijack-dns"},
        {"port": 53, "action": "hijack-dns"},
        {"port": 853, "action": "reject"},
        {"ip_cidr": loop, "action": "reject"},
    ]
    if bypass_lan:
        bypass = list(LOCAL_NETWORKS)
        if has_v6:
            bypass += LOCAL_NETWORKS6
        rules.append({"ip_cidr": bypass, "outbound": "direct-out"})
    if block_quic:
        rules.append({"network": "udp", "port": 443, "action": "reject"})
    if not has_v6:
        rules.append({"ip_version": 6, "action": "reject"})
    if not has_v4:
        rules.append({"ip_version": 4, "action": "reject"})
    rules.append({"outbound": "proxy-out"})

    tls = {"enabled": True, "server_name": "edge.example.net"}
    if fragment:
        tls["fragment"] = True
    outbound = {
        "type": "http", "tag": "proxy-out", "server": "edge.example.net",
        "server_port": 443,
        "domain_resolver": ({"server": "local-dns", "strategy": "ipv4_only"}
                            if has_v4 else "local-dns"),
        "version": 2, "disable_version_fallback": True, "dynamic_bearer_token": True,
        "headers": {"Proxy-Authorization": "Bearer eyJ.abc.def"},
        "tls": tls,
    }

    return {
        "log": {"level": "info", "timestamp": True},
        "certificate": {"store": "mozilla"},
        "dns": dns,
        "inbounds": inbounds,
        "outbounds": [{"type": "direct", "tag": "direct-out"}, outbound],
        "route": {"rules": rules, "final": "proxy-out", "auto_detect_interface": True,
                  "find_process": False, "default_domain_resolver": "local-dns"},
        "experimental": {"cache_file": {"enabled": False}},
    }


def upstream_compatible(document):
    copy = json.loads(json.dumps(document))
    for outbound in copy["outbounds"]:
        for field in FORK_ONLY_HTTP_FIELDS:
            outbound.pop(field, None)
    return copy


COMBINATIONS = {
    "tun-dual-stack": {},
    "tun-ipv4-only": {"ip_mode": "ipv4_only"},
    "tun-ipv6-only": {"ip_mode": "ipv6_only"},
    "tun-prefer-ipv4": {"ip_mode": "prefer_ipv4"},
    "tun-quic-block": {"block_quic": True},
    "tun-no-lan-bypass": {"bypass_lan": False},
    "tun-ipv4-only-no-lan": {"ip_mode": "ipv4_only", "bypass_lan": False, "block_quic": True},
    "tun-google-doh": {"dns_provider": "google"},
    "tun-cloudflare-doh": {"dns_provider": "cloudflare"},
    "tun-quad9-doh": {"dns_provider": "quad9"},
    "tun-custom-doh": {"dns_provider": "custom", "custom_doh": "https://dns.example.com/dns-query"},
    "tun-custom-doh-port-path": {"dns_provider": "custom",
                                  "custom_doh": "https://dns.example.com:8443/resolve"},
    "tun-system-dns": {"dns_provider": "system"},
    "tun-small-mtu": {"mtu": 1200},
    "tun-fragment": {"fragment": True},
    "proxy-dual-stack": {"tun": False},
    "proxy-ipv4-only": {"tun": False, "ip_mode": "ipv4_only"},
    "proxy-cloudflare-doh": {"tun": False, "dns_provider": "cloudflare"},
}


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        return 2
    core = sys.argv[1]
    failures = 0
    with tempfile.TemporaryDirectory() as work:
        for name, options in COMBINATIONS.items():
            document = upstream_compatible(build(**options))
            path = os.path.join(work, f"{name}.json")
            with open(path, "w") as handle:
                json.dump(document, handle, indent=2)

            check = subprocess.run([core, "check", "-c", path], capture_output=True, text=True)
            if check.returncode != 0:
                print(f"FAIL check {name}: {check.stderr.strip()[:300]}")
                failures += 1
                continue

            # Replace the TUN inbound with a socks one: the route rules, DNS module and
            # outbound still get built and the core stays up if they are consistent.
            startable = json.loads(json.dumps(document))
            startable["inbounds"] = [{"type": "socks", "tag": "socks-in",
                                      "listen": "127.0.0.1", "listen_port": 0}]
            startable["route"]["auto_detect_interface"] = False
            with open(path, "w") as handle:
                json.dump(startable, handle, indent=2)
            process = subprocess.Popen([core, "run", "-c", path],
                                       stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
            try:
                output, _ = process.communicate(timeout=3)
            except subprocess.TimeoutExpired:
                process.kill()
                output, _ = process.communicate()
            if "FATAL" in (output or ""):
                print(f"FAIL start {name}: {(output or '').strip()[:300]}")
                failures += 1
            else:
                print(f"ok   {name}")

    print(f"\n{len(COMBINATIONS) - failures}/{len(COMBINATIONS)} configurations accepted")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
