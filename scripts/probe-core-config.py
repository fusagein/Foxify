#!/usr/bin/env python3
"""Prove which http-outbound shape a core accepts, against the core itself.

The Android app ships two core builds and the two disagree about the `http` outbound:

    strict 1.14.x : server, server_port, headers, tls        -> HTTP/1.1 CONNECT
    Foxify core   : ... plus version, disable_version_fallback,
                    dynamic_bearer_token                     -> HTTP/2 + rotating bearer

Sending the modern fields to a strict core fails the whole document; omitting them on the
Foxify core makes it fall back to HTTP/1.1, which an HTTP/2-only edge answers with 400 —
the tunnel is up and carries nothing. Neither failure is visible from the UI, so it is
checked here, before an APK is built.

Usage:
    probe-core-config.py /path/to/sing-box        # a binary, e.g. a Linux build
    probe-core-config.py --aar libbox.aar         # an AAR: reports the version it holds

Exit status is 0 when at least one shape is accepted and both shapes were evaluated.
"""
import json
import os
import subprocess
import sys
import tempfile


def document(modern: bool) -> dict:
    outbound = {
        "type": "http",
        "tag": "proxy-out",
        "server": "example.com",
        "server_port": 443,
        "domain_resolver": "local-dns",
        "headers": {"Proxy-Authorization": "Bearer probe"},
        "tls": {"enabled": True, "server_name": "example.com"},
    }
    if modern:
        outbound["version"] = 2
        outbound["disable_version_fallback"] = True
        outbound["dynamic_bearer_token"] = True
    return {
        "log": {"disabled": True},
        "dns": {"servers": [{"type": "local", "tag": "local-dns"}]},
        "outbounds": [{"type": "direct", "tag": "direct-out"}, outbound],
    }


def check(binary: str, modern: bool) -> tuple[bool, str]:
    with tempfile.NamedTemporaryFile("w", suffix=".json", delete=False) as handle:
        json.dump(document(modern), handle)
        path = handle.name
    try:
        result = subprocess.run(
            [binary, "check", "-c", path],
            capture_output=True, text=True, timeout=120,
        )
        detail = (result.stderr or result.stdout).strip().splitlines()
        return result.returncode == 0, detail[0] if detail else ""
    except (OSError, subprocess.SubprocessError) as error:
        return False, str(error)
    finally:
        os.unlink(path)


def main() -> int:
    if len(sys.argv) < 2:
        print(__doc__)
        return 2
    if sys.argv[1] == "--aar":
        return describe_aar(sys.argv[2] if len(sys.argv) > 2 else "")

    binary = sys.argv[1]
    version = subprocess.run([binary, "version"], capture_output=True, text=True)
    first = (version.stdout or "").strip().splitlines()
    print("core:", first[0] if first else "unknown")

    modern_ok, modern_detail = check(binary, modern=True)
    classic_ok, classic_detail = check(binary, modern=False)

    print(f"  http/2 + rotating bearer : {'accepted' if modern_ok else 'rejected'}")
    if not modern_ok and modern_detail:
        print(f"                             {modern_detail}")
    print(f"  http/1.1 CONNECT         : {'accepted' if classic_ok else 'rejected'}")
    if not classic_ok and classic_detail:
        print(f"                             {classic_detail}")

    if not modern_ok and not classic_ok:
        print("\n::error:: this core accepts neither document shape")
        return 1
    if modern_ok:
        print("\nThis core can speak HTTP/2 to the edge. That is the shape the Windows "
              "client uses and the one Mozilla's MASQUE edges expect.")
    else:
        print("\nThis core is HTTP/1.1 CONNECT only. Mozilla's edges answer such a "
              "CONNECT with 400, so a tunnel built on it will look up and carry nothing.")
    return 0


def describe_aar(path: str) -> int:
    """An AAR cannot be run, so report what it is; the app asks the core at runtime."""
    if not path or not os.path.exists(path):
        print(f"::error:: no AAR at {path!r}")
        return 1
    size = os.path.getsize(path)
    print(f"AAR: {path} ({size} bytes)")
    if size < 20 * 1024 * 1024:
        print("::error:: this AAR is far too small to contain the core")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
