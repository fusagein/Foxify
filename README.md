<div align="center">

<img src="docs/brand/foxify-mark.png" width="96" alt="Foxify logo" />

# Foxify

**A minimal Windows desktop client for the Firefox VPN network.**

Sing-box core · Firefox Account sign-in · system proxy and TUN · one self-contained `Foxify.exe`

[![build](https://github.com/fusagein/Foxify/actions/workflows/build.yml/badge.svg)](https://github.com/fusagein/Foxify/actions/workflows/build.yml)
[![release](https://img.shields.io/github/v/release/fusagein/Foxify?display_name=tag&sort=semver)](https://github.com/fusagein/Foxify/releases/latest)
[![license](https://img.shields.io/badge/license-MIT-1f1a16)](LICENSE)
[![.NET](https://img.shields.io/badge/.NET-10-512BD4)](https://dotnet.microsoft.com/)
[![platform](https://img.shields.io/badge/platform-Windows%2010%2F11-0078D4)](https://www.microsoft.com/windows)

</div>

> [!WARNING]
> **Beta, and honest about it.** There is **no kill switch**, traffic outside the proxy is not
> captured, and TUN/DNS/leak behaviour has not been independently audited. Do not treat Foxify as
> anonymity software without your own review. See [Limitations](#limitations).

---

## What it is

Foxify is a from-scratch rebuild of my Windows VPN client. The visual layer, the bridge and the
window chrome are new; the network engine is the same code that has been running in the previous
builds (Firefox Accounts → Guardian proxy pass → bundled sing-box core over HTTP/2 CONNECT).

| | |
|---|---|
| **Interface** | HTML/CSS/JS rendered by the Edge WebView2 engine inside an Avalonia window |
| **Engine** | C# `net10.0` — no reflection hacks, no WebView-driven network code |
| **Core** | `sing-box.exe` + `wintun.dll`, embedded in the executable and unpacked on first run |
| **Distribution** | one self-contained `Foxify.exe`, no installer, no runtime to install |
| **Look** | near-black surfaces, one dark-orange accent, Inter, Tabler Icons outline |

<div align="center">
<img src="docs/screenshots/01-connection.png" width="820" alt="Connection screen" />
</div>

<table>
<tr>
<td width="50%"><img src="docs/screenshots/03-locations.png" alt="Locations" /></td>
<td width="50%"><img src="docs/screenshots/04-activity.png" alt="Activity" /></td>
</tr>
<tr>
<td width="50%"><img src="docs/screenshots/05-settings.png" alt="Settings" /></td>
<td width="50%"><img src="docs/screenshots/02-connected.png" alt="Connected" /></td>
</tr>
</table>

## Features

- **One-click connect** with a state-aware power control (idle → connecting → connected / attention).
- **Locations** from Mozilla's live server directory, searchable, with favourites and TCP latency probing.
- **Activity** — today / week / month / all-time payload counted by the local core, plus a 14-day chart and the raw core log.
- **Settings** for TUN, system proxy, local port, DoH resolver, IP family, MTU, LAN bypass, startup behaviour.
- **Tray** — closing the window hides Foxify; the tray menu can reopen, disconnect or exit.
- **Single instance** — a second launch surfaces the running window instead of starting another engine.
- **Secrets stay local** — account tokens and the local proxy password are DPAPI-protected for the current Windows user.

## Install

Download the latest `Foxify.exe` from [Releases](https://github.com/fusagein/Foxify/releases/latest),
verify the published SHA-256, and run it.

Nothing else is required on a current Windows 10/11 install. Foxify renders its interface with the
**Microsoft Edge WebView2 runtime**, which ships with Windows; if it is missing (stripped or offline
images) the app tells you and links to the Evergreen installer instead of failing silently.

## Build from source

Requirements: **.NET 10 SDK**, Windows for the desktop app (the engine alone also builds on Linux/macOS).

```powershell
git clone https://github.com/fusagein/Foxify
cd Foxify

# 1. pull the bundled VPN core from the "core" release (not stored in git)
./scripts/fetch-core.ps1

# 2. engine tests
dotnet run --project tests/Foxify.Tests/Foxify.Tests.csproj -c Release

# 3. one self-contained executable
dotnet publish src/Foxify.App/Foxify.App.csproj -c Release -r win-x64 `
  --self-contained true -p:PublishSingleFile=true `
  -p:EnableCompressionInSingleFile=true -o artifacts/win-x64
```

On Linux/macOS the same steps work with `scripts/fetch-core.sh` and `scripts/publish-win.sh`
(cross-compiling a Windows executable works; the app itself only runs on Windows).

### Repository layout

```
src/Foxify.Engine/     networking engine: accounts, Guardian, directory, sing-box supervisor, settings store
src/Foxify.App/        Avalonia shell: window, title bar, WebView host, JSON bridge, tray
ui/src/                the interface itself (index.html, app.css, app.js, icons.js)
ui/tools/              Playwright script that renders interface snapshots in CI
tests/Foxify.Tests/    engine test runner (78 checks)
scripts/               fetch-core, publish
docs/                  screenshots and design notes
```

### How the interface talks to the engine

The page is served from memory over a loopback-only `TcpListener` under a per-session path token,
so no interface files are written to disk and nothing is exposed beyond `127.0.0.1`. Every action is
one JSON envelope; replies come back as `{ id, value }` and the engine pushes state on named channels.

```
page ──postMessage({ id, action, payload })──▶ NativeWebViewHost ──▶ AppBridge ──▶ AppBackend
page ◀──window.__foxify.emit({ channel, payload })─────── AppBridge ◀── engine events
```

The web layer never touches the network: the tunnel, the accounts API and the core are engine-side only.

## Limitations

Foxify is a small client for a specific upstream, not a general-purpose VPN suite.

- **No kill switch.** If the tunnel dies, traffic that was not captured by the proxy continues directly.
- **System proxy is not universal.** Apps that ignore the Windows proxy setting (some games, some CLI tools) bypass the tunnel.
- **TUN and DNS behaviour** are configured conservatively but have not been verified against a leak-testing methodology on real hardware.
- **UDP 443** is not tunnelled; optional QUIC blocking exists only as a troubleshooting switch and breaks some apps.
- **Kill switch, Wi-Fi auto-connect and reconnect-after-drop are not implemented** — the UI says so rather than pretending.
- A Firefox Account with an active VPN subscription is required to obtain proxy passes.

## Privacy

- Communication is only with `accounts.firefox.com` (sign-in), `vpn.mozilla.org` (proxy passes, entitlement),
  `firefox.settings.services.mozilla.com` (server directory), the configured DoH resolver, and the exit-IP
  check services used by *Check exit IP*.
- No telemetry, no analytics, no crash reporting.
- Local data lives in `%APPDATA%\Foxify`: `settings.json`, DPAPI-protected token files and `usage.json`.

## Changelog

See [CHANGELOG.md](CHANGELOG.md) for what changed in each release.

## Credits

- [Avalonia](https://avaloniaui.net/) — desktop shell and window chrome
- [Microsoft Edge WebView2](https://learn.microsoft.com/microsoft-edge/webview2/) — interface host
- [Tabler Icons](https://tabler.io/icons) — outline icon geometry (MIT)
- [Inter](https://rsms.me/inter/) — typeface (SIL OFL 1.1)
- [sing-box](https://sing-box.sagernet.org/) — tunnel core (GPL-3.0, bundled as a separate process)
- [Wintun](https://www.wintun.net/) — TUN driver (see its licence)

Foxify is not affiliated with Mozilla. “Firefox” and “Mozilla” are trademarks of the Mozilla Foundation.

## Licence

MIT — see [LICENSE](LICENSE). Third-party notices live in [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).
