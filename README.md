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

Foxify is a from-scratch Windows client for the Firefox VPN network. Everything you see is drawn by
Avalonia itself — real XAML views, custom-drawn controls, no HTML, no WebView, no bundled browser.
The engine is plain C# (Firefox Accounts → Guardian proxy pass → bundled sing-box core over HTTP/2 CONNECT)
and it owns every behaviour the interface exposes.

| | |
|---|---|
| **Interface** | native Avalonia 12 XAML views, custom-drawn controls, Inter + Tabler icon geometry |
| **Engine** | C# `net10.0` — accounts, kill switch, auto-reconnect, traffic accounting, sing-box supervisor |
| **Core** | `sing-box.exe` + `wintun.dll`, embedded in the executable and unpacked on first run |
| **Distribution** | one self-contained `Foxify.exe`, no installer, no runtime to install, no WebView2 |
| **Look** | near-black surfaces, one dark-orange accent, one accent colour, everything dark-only |

Every screenshot in this README is rendered from the shipping XAML by `tools/Foxify.Showcase`
in CI — if a screen fails to build or render, the build fails.

<div align="center">
<img src="docs/screenshots/01-connection.png" width="820" alt="Connection screen" />
</div>

<table>
<tr>
<td width="50%"><img src="docs/screenshots/02-locations.png" alt="Locations" /></td>
<td width="50%"><img src="docs/screenshots/03-activity.png" alt="Activity" /></td>
</tr>
<tr>
<td width="50%"><img src="docs/screenshots/04-settings.png" alt="Settings" /></td>
<td width="50%"><img src="docs/screenshots/05-account.png" alt="Account" /></td>
</tr>
</table>

## Features

- **One-click connect** with a state-aware power control (idle → connecting → connected / attention).
- **Locations** from Mozilla's live server directory, searchable, with favourites and TCP latency probing.
- **Activity** — today / week / month / all-time payload counted by the local core, plus a 14-day chart and the raw core log.
- **Kill switch** — real Windows Firewall rules that block all traffic except the local proxy, DHCP and
  (optionally) the LAN while the tunnel is up; rules are removed on disconnect, on exit and on repair,
  and a leftover marker file is cleaned up on the next launch.
- **Auto-reconnect** — re-dials with exponential backoff (2 → 30 s) when the core dies or the network
  changes, keeps the kill switch armed while doing it, and stays quiet when you disconnected on purpose.
- **Repair network** — drops firewall rules, restores the previous WinINET/WinHTTP proxy and flushes DNS
  in one action, exposed on the connection screen and in Settings.
- **Settings** for TUN, system proxy, local port, DoH resolver, MTU, LAN bypass, startup behaviour, kill
  switch and auto-reconnect.
- **Tray** — closing the window hides Foxify; the tray menu can reopen, disconnect or exit.
- **Single instance** — a second launch surfaces the running window instead of starting another engine.
- **Secrets stay local** — account tokens and the local proxy password are DPAPI-protected for the current Windows user.

## Install

Download the latest `Foxify.exe` from [Releases](https://github.com/fusagein/Foxify/releases/latest),
verify the published SHA-256, and run it.

Nothing else is required: Windows 10/11 x64 and nothing more. There is no WebView2, no browser engine,
no installer and no .NET runtime to install — the interface is native Avalonia, the runtime is bundled.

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
src/Foxify.Engine/     networking engine: accounts, Guardian, directory, kill switch, sing-box supervisor
src/Foxify.UI/         the interface: XAML views, theme tokens, custom controls, view-model (net10.0)
src/Foxify.App/        Windows shell: window chrome, tray, single instance, bundled core
tools/Foxify.Showcase/ headless renderer used by CI to produce docs/screenshots (no display needed)
tests/Foxify.Tests/    engine test runner (92 checks)
scripts/               fetch-core, publish
docs/screenshots/      the PNGs in this README, regenerated by CI
```

### How the interface talks to the engine

There is no bridge, no IPC and no serialisation: the views bind to a `MainViewModel` that wraps
`AppBackend` directly, and the engine raises `Changed` / `LogAdded` events which are marshalled to the
UI thread. Because `Foxify.UI` targets plain `net10.0` and owns no Windows API, the same screens can be
rendered headlessly on Linux — which is what CI does:

```bash
dotnet run --project tools/Foxify.Showcase -c Release -- docs/screenshots
```

That command builds the real views, boots the real engine in preview mode (no network, no sing-box) and
writes `01-connection.png` … `06-connecting.png`. It is a visual regression gate, not a mock-up.

## Limitations

Foxify is a small client for a specific upstream, not a general-purpose VPN suite.

- **The kill switch needs administrator rights.** It is implemented with `netsh advfirewall` rules; a
  non-elevated Foxify says so in Settings and logs a warning instead of pretending it is armed.
- **System proxy is not universal.** Apps that ignore the Windows proxy setting (some games, some CLI
  tools) bypass the tunnel; the kill switch is the mitigation for that.
- **TUN and DNS behaviour** are configured conservatively but have not been verified against a leak-testing methodology on real hardware.
- **UDP 443** is not tunnelled; optional QUIC blocking exists only as a troubleshooting switch and breaks some apps.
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

- [Avalonia](https://avaloniaui.net/) — native desktop UI toolkit (views, controls, rendering)
- [Tabler Icons](https://tabler.io/icons) — outline icon geometry (MIT)
- [Inter](https://rsms.me/inter/) — typeface (SIL OFL 1.1)
- [sing-box](https://sing-box.sagernet.org/) — tunnel core (GPL-3.0, bundled as a separate process)
- [Wintun](https://www.wintun.net/) — TUN driver (see its licence)

Foxify is not affiliated with Mozilla. “Firefox” and “Mozilla” are trademarks of the Mozilla Foundation.

## Licence

MIT — see [LICENSE](LICENSE). Third-party notices live in [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).
