# Changelog

All notable changes to Foxify. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/)
and the project uses [semantic versioning](https://semver.org/).

## [Unreleased]

### Licence

- **The project licence is now the GNU General Public License v3.0 (or later).** `LICENSE` is
  the unmodified GPL-3.0 text (so GitHub detects it as GPL-3.0) and `NOTICE.md` carries the
  copyright and warranty notice. Every source
  file (C# and Kotlin) opens with the standard GPL notice, the licence is shipped inside the
  Windows build (`Assets/LICENSE.txt`, embedded in `Foxify.exe`) and inside every APK
  (`assets/LICENSE.txt`), the Settings footer and the Android About screen say GPL-3.0, and
  the README, `THIRD-PARTY-NOTICES.md`, `android/README.md` and the csproj `Copyright` field
  match. On Windows the licence is also written to `%APPDATA%\Foxify\LICENSE.txt` on first
  launch, so it is readable without unpacking the executable. Third-party components keep their own licences (Avalonia MIT, Tabler Icons MIT,
  Inter OFL-1.1, sing-box GPL-3.0, Wintun).

## [4.3.0] — 2026-12-14

Works on the networks this kind of client is most needed on, and says the truth when it cannot.

### Both clients

- **HTTP 451 from the token endpoint is Mozilla's region block, not a bug.** `vpn.mozilla.org`
  answers `unavailable_in_region` to Iranian addresses while Mozilla's Fastly MASQUE edges stay
  directly reachable. The token request is retried on the doubled-slash path, and the error
  message names the block and what to do about it instead of "HTTP 451".
- **Upstream proxy for the control plane only** (Settings → *Restricted networks*): an
  `http://` or `socks5://host:port` used for sign-in, the server directory and the token
  request — never for your traffic. Validated on save with an inline warning; malformed values
  are refused before they are stored.

### Android

- **Fixed "connected, zero traffic".** `PlatformInterface.localDNSTransport()` returned null, so
  sing-box's `type: local` DNS server fell back to `127.0.0.1:53` — the tunnel's own hijack —
  and no name, including the edge hostname, ever resolved. `LocalResolver` now implements
  `LocalDNSTransport` with `DnsResolver.rawQuery` on the underlying network (API 29+, raw
  answers; API 26–28 `Network.getAllByName`), the shape the official Android client uses.
- **Fixed the default-interface monitor pointing at the VPN itself.** While the tunnel is up,
  `ConnectivityManager.activeNetwork` *is* the VPN network; the core's interface monitor and the
  platform resolver now watch the physical network (`UnderlyingNetwork`), registered at app
  start. Added `CHANGE_NETWORK_STATE`.
- **Fragment TLS handshake / Fragment TLS records** toggles on the edge outbound.
- **`ipv4_only` DNS strategy when IPv6 is off**; default DNS is DoH through the tunnel
  (Cloudflare), not the system resolver.
- Diagnostics shows where `type: local` DNS queries leave (physical interface and its resolvers).

### Windows

- Same 451 retry and message, same upstream-proxy setting (validated in Settings, used by
  the Firefox Accounts and Guardian HTTP clients, reloaded when settings are saved).
- Six new engine checks: upstream validation, the region-block message, proxy parsing.

## [4.1.0] — 2026-12-12

The 4.0.0 build made two things obvious in use: the window was two windows stacked on top of each
other, and several features were furniture. Both are fixed here.

### Interface — rebuilt without a browser

- **No WebView2, no HTML, no loopback HTTP server.** The interface is native Avalonia XAML
  (`src/Foxify.UI`): real views, real controls, real text. The `Avalonia.Controls.WebView` package,
  the `ui/` folder, the JSON bridge and the in-memory web server are gone.
- **Fixed the double title bar.** One custom chrome row inside the same window; drag, minimise,
  maximise and close all work on it.
- **Fixed the empty window.** The connection screen stretches with the window instead of rendering at
  a fixed size, so there is no dead area under the content.
- **Fixed stale traffic numbers.** Download/upload/session counters and both charts are driven only
  while the tunnel is up; disconnecting zeroes them instead of leaving the last sampled rate on screen.
- **New look** — custom-drawn power control with a connecting halo, dark-orange design tokens, Inter,
  and Tabler icon geometry drawn as vector paths.
- **New layout** — sidebar navigation (Connection / Locations / Activity / Settings / Account), a live
  status chip in the title bar and a one-click toggle in the sidebar footer.

### Engine — features that actually do something

- **Kill switch** (`KillSwitch.cs`): `netsh advfirewall` rules that block every route except the local
  proxy and DHCP, plus an allow rule; a marker file makes them recoverable after a crash, and they are
  removed on disconnect, on exit and on repair. Requires elevation and says so when it is missing.
- **Auto-reconnect** (`ConnectivityMonitor.cs` + `AppBackend`): exponential backoff (2 → 30 s) after an
  unexpected core exit, on network loss and on network change; keeps the kill switch armed while
  reconnecting and never re-dials after a deliberate disconnect.
- **Repair network**: removes firewall rules, restores the previous WinINET and WinHTTP proxy and
  flushes the DNS cache.
- **Real sign-in in the UI**: password sign-in plus the e-mail / authenticator code step, with the
  engine's errors shown where they happen.
- `AppBackend` is `IDisposable` and releases the watcher, the preview timer and the firewall rules.

### Tests and CI

- 92 engine checks (was 78): kill-switch marker and refusal paths, connectivity monitor, settings
  round-trip and flag-code mapping.
- The `interface snapshots` job no longer runs Playwright against HTML. It builds the real views and
  renders them headlessly with `tools/Foxify.Showcase`, failing the build if any screen throws.

### Known limitations

- The kill switch needs administrator rights; without them Foxify refuses to claim it is armed.
- TUN, DNS and leak behaviour are configured conservatively but have not been independently audited.
- The packaged executable is built by CI on Windows and has not been executed by the maintainer in this
  environment; behaviour against a live Firefox VPN subscription is unverified here.

## [4.0.0] — 2026-12-12

The rebuild. Everything the user sees is new; the network engine is the same code that powered
the previous builds, moved into its own project and re-tested.

### Added

- **New shell** — an Avalonia 12 window with a custom title bar, tray icon, single-instance
  activation and a WebView2-hosted interface served from memory over loopback.
- **New interface** — near-black surfaces with a single dark-orange accent, Inter type, original
  Tabler outline icons, and a motion system built on transform/opacity transitions only.
- **Connection screen** — state-aware power control (idle → connecting → connected / attention),
  square download/upload boxes, live throughput sparkline, safety summary.
- **Locations** — searchable country/city list from Mozilla's live directory, favourites,
  TCP latency probing, per-row ping badges.
- **Activity** — today / week / month / all-time payload from the local core, a 14-day chart,
  and the raw core log with copy-to-clipboard.
- **Settings** — grouped, collapsible sections for tunnel mode, DNS, IP family, MTU, LAN bypass,
  startup behaviour and the user agent.
- **`Foxify.Engine`** project (`net10.0`) with the accounts, Guardian, directory, core supervisor,
  usage tracker and settings store — buildable and testable without a UI.
- **CI** — Windows runner runs the engine tests, publishes the single-file executable and renders
  interface snapshots; tag pushes attach `Foxify.exe` + SHA-256 to a GitHub release.

### Changed

- The interface is embedded as resources and served over a tokenised loopback listener, so the
  distribution stays one file and no HTML is written to disk.
- The sing-box core and wintun driver are fetched from the `core` release by
  `scripts/fetch-core.(ps1|sh)` instead of being committed, keeping clones small.
- Data directory renamed from `%APPDATA%\Foxify-Beta` to `%APPDATA%\Foxify`.
- Secrets (session token, local proxy password) remain DPAPI-protected for the current user.

### Removed

- Light theme, the experimental dock/nav experiments, and the unused dashboard artwork.
- `Avalonia.Diagnostics`, which has no 12.x package and broke clean restores.

### Known limitations

- No kill switch. Traffic outside the proxy is not captured.
- TUN, DNS and leak behaviour have not been independently audited on real hardware.
- UDP 443 is not tunnelled; QUIC blocking is a troubleshooting switch only.
