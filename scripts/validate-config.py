#!/usr/bin/env python3
"""Validate the config Foxify's CoreConfig.build() produces against the real sing-box core.

Why this exists
---------------
Android's Libbox.checkConfig only proves the document *decodes*. A field this core does
not know (the shipping bug: `version` on an http outbound) passes the Kotlin build and
then fails at start, which is the "Not protected" screen the user saw. This script:

  1. rebuilds the same document the app builds, for every settings combination;
  2. runs `sing-box check` on each one;
  3. starts each one against a stand-in inbound, so resolver and outbound construction
     are exercised too, and fails on any FATAL.

Run it whenever CoreConfig.kt changes:

    python3 scripts/validate-config.py /path/to/sing-box

CI does the same with the release binary, so a config regression cannot ship.
"""
import json
import subprocess
import sys
import tempfile
import os


def build(ipv6=True, bypass_lan=True, block_quic=False, dns_provider="mozilla",
          custom_doh="", pass_token="eyJ.abc.def", mtu=9000):
    """Mirror of CoreConfig.build(). Keep in step with the Kotlin by hand."""
    servers = [
        {"type": "local", "tag": "local-dns", "detour": "direct-out"},
        {"type": "udp", "tag": "tunnel-dns", "server": "172.19.0.2", "detour": "proxy-out"},
    ]
    doh = {"cloudflare": "https://1.1.1.1/dns-query",
           "quad9": "https://9.9.9.9/dns-query",
           "custom": custom_doh.strip()}.get(dns_provider)
    if doh and doh.startswith("https://"):
        host = doh[len("https://"):].split("/")[0].split(":")[0]
        if host:
            server = {"type": "https", "tag": "remote-dns", "server": host, "path": "/dns-query"}
            if any(c.isalpha() for c in host):
                server["domain_resolver"] = "local-dns"
            server["detour"] = "proxy-out"
            servers.append(server)

    rules = [{"protocol": "dns", "action": "hijack-dns"}, {"port": 53, "action": "hijack-dns"}]
    if bypass_lan:
        cidrs = ["10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16"]
        if ipv6:
            cidrs += ["fc00::/7", "fe80::/10"]
        rules.append({"ip_cidr": cidrs, "outbound": "direct-out"})
    if block_quic:
        rules.append({"network": "udp", "port": 443, "action": "reject"})
    if not ipv6:
        rules.append({"ip_version": 6, "action": "reject"})
    rules.append({"outbound": "proxy-out"})

    return {
        "log": {"level": "info", "timestamp": True},
        "dns": {"servers": servers,
                "final": "remote-dns" if len(servers) > 2 else "tunnel-dns",
                "disable_cache": False},
        "inbounds": [{
            "type": "tun", "tag": "tun-in", "mtu": mtu, "auto_route": False,
            "strict_route": False, "stack": "gvisor", "endpoint_independent_nat": True,
            "udp_timeout": "5m",
            "address": ["172.19.0.1/30"] + (["fdfe:dcba:9876::1/126"] if ipv6 else []),
            "dns_address": ["172.19.0.2"] + (["fdfe:dcba:9876::2"] if ipv6 else [])}],
        "outbounds": [
            {"type": "direct", "tag": "direct-out"},
            {"type": "http", "tag": "proxy-out", "server": "edge.example.net",
             "server_port": 443, "domain_resolver": "local-dns",
             "headers": {"Proxy-Authorization": "Bearer " + pass_token},
             "tls": {"enabled": True, "server_name": "edge.example.net"}}],
        "route": {"rules": rules, "final": "proxy-out",
                  "auto_detect_interface": True, "default_domain_resolver": "local-dns"},
        "experimental": {"cache_file": {"enabled": False}},
    }


COMBINATIONS = {
    "default": {},
    "no-ipv6": {"ipv6": False},
    "quic-block": {"block_quic": True},
    "cloudflare-doh": {"dns_provider": "cloudflare"},
    "quad9-doh": {"dns_provider": "quad9"},
    "custom-doh": {"dns_provider": "custom", "custom_doh": "https://dns.example.com/dns-query"},
    "all-optional-off": {"ipv6": False, "bypass_lan": False, "block_quic": True},
    "small-mtu": {"mtu": 1280},
    "no-lan-bypass": {"bypass_lan": False},
}


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        return 2
    core = sys.argv[1]
    failures = 0
    with tempfile.TemporaryDirectory() as work:
        for name, options in COMBINATIONS.items():
            document = build(**options)
            path = os.path.join(work, f"{name}.json")
            with open(path, "w") as handle:
                json.dump(document, handle, indent=2)

            check = subprocess.run([core, "check", "-c", path], capture_output=True, text=True)
            if check.returncode != 0:
                print(f"FAIL check {name}: {check.stderr.strip()[:200]}")
                failures += 1
                continue

            # A stand-in socks inbound exercises DNS, the resolver and the outbound
            # without needing a real TUN device.
            startable = dict(document)
            startable["inbounds"] = [{"type": "socks", "tag": "tun-in",
                                      "listen": "127.0.0.1", "listen_port": 0}]
            with open(path, "w") as handle:
                json.dump(startable, handle, indent=2)
            # The core runs until killed; a config is good if it stays up for a couple of
            # seconds without a FATAL. A timeout here is success, not failure.
            process = subprocess.Popen([core, "run", "-c", path],
                                       stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
            try:
                output, _ = process.communicate(timeout=3)
            except subprocess.TimeoutExpired:
                process.kill()
                output, _ = process.communicate()
            if "FATAL" in (output or ""):
                print(f"FAIL start {name}: {(output or '').strip()[:200]}")
                failures += 1
            else:
                print(f"ok   {name}")

    print(f"\n{len(COMBINATIONS) - failures}/{len(COMBINATIONS)} configurations accepted")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
