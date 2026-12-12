# Security policy

## Reporting a vulnerability

Please **do not** open a public issue for security problems. Use GitHub's private reporting:

<https://github.com/fusagein/Foxify/security/advisories/new>

Include the version (Settings → About shows it), the Windows build, and the steps that reproduce
the issue. Expect an acknowledgement within a few days.

## Threat model in brief

Foxify is a local client that talks to Mozilla-operated endpoints on your behalf:

- Sign-in credentials go to `accounts.firefox.com` and are never stored; the returned session
  token is written to disk only after DPAPI protection for the current Windows user.
- The Guardian proxy pass is held in memory and, when persisted, DPAPI-protected.
- The interface is served from memory on `127.0.0.1` under a random per-session path token, and
  the page has no network access of its own — all traffic decisions are made by the engine.
- The sing-box control API is bound to loopback with a random per-run bearer token.

Out of scope: traffic analysis by your network or exit node, behaviour of third-party services,
and anything that requires an attacker to already have code execution as your Windows user.
